package com.example.myserver.service.places;

import com.example.myserver.dto.places.MenuComparisonResponse;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.Personalization;
import com.example.myserver.dto.places.NearbyRestaurantsResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** v2-only own-record/official-menu comparison. No Google content enters the model or cache. */
@Service
public class AutomaticMenuPersonalizationService {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private final OfficialMenuCatalog catalog;
    private final MenuComparisonGenerator generator;
    private final ObjectMapper json;
    private final Clock clock;
    private final boolean enabled;
    private final Duration timeout;
    private final Map<Key, Cached> cache = new LinkedHashMap<>();
    private final Map<Key, FutureTask<MenuComparisonResponse>> pending = new HashMap<>();
    private final ExecutorService workers = new ThreadPoolExecutor(2, 2, 0, TimeUnit.MILLISECONDS,
            new SynchronousQueue<>(), task -> { Thread t = new Thread(task, "automatic-menu-choice"); t.setDaemon(true); return t; });

    public AutomaticMenuPersonalizationService(OfficialMenuCatalog catalog, MenuComparisonGenerator generator,
            ObjectMapper json, Clock clock,
            @Value("${app.ai.dining-record-menu.enabled:false}") boolean enabled,
            @Value("${app.ai.dining-record-menu.timeout:5s}") Duration timeout) {
        if (timeout == null || timeout.isNegative() || timeout.isZero() || timeout.compareTo(Duration.ofSeconds(5)) > 0)
            throw new IllegalArgumentException("Automatic menu timeout must be within five seconds");
        this.catalog = catalog; this.generator = generator; this.json = json; this.clock = clock;
        this.enabled = enabled; this.timeout = timeout;
    }

    public MenuComparisonResponse compare(Long memberId, Integer consentVersion, Personalization context,
            NearbyRestaurantsResponse places) {
        if (!enabled) return MenuComparisonResponse.empty("DISABLED", 0);
        if (!Integer.valueOf(2).equals(consentVersion)) return MenuComparisonResponse.empty("NOT_CONSENTED", 0);
        if (!"READY".equals(context.status()) || context.diningRecordContext() == null)
            return MenuComparisonResponse.empty("REVIEW_REQUIRED", 0);
        // Exact branch or explicit official standard scope is resolved locally; restaurant names
        // never enter the model. A standard scope is not evidence of actual branch availability.
        List<List<String>> branches = places.restaurants().stream().limit(40)
                .map(place -> OfficialMenuCatalog.menusFor(catalog, place.placeId(), place.name()).stream()
                        .filter(menu -> place.placeId().equals(menu.placeId()) && !menu.developmentPreview())
                        .sorted(Comparator.comparing(OfficialMenuCatalogProperties.Entry::menuId))
                        .map(OfficialMenuCatalog::comparisonRef).toList()).toList();
        Set<String> candidates = new LinkedHashSet<>();
        // Round-robin avoids one large franchise exhausting the bounded pool. Identical own menu
        // facts across branches share one ref, so the model does not rank duplicate restaurant rows.
        for (int position = 0; candidates.size() < 60; position++) {
            boolean found = false;
            for (var branch : branches) if (position < branch.size()) {
                found = true; candidates.add(branch.get(position)); if (candidates.size() == 60) break;
            }
            if (!found) break;
        }
        List<String> refs = candidates.stream().sorted().toList();
        if (refs.isEmpty()) return MenuComparisonResponse.empty("NO_ELIGIBLE_MENUS", 0);
        var resolved = catalog.comparisonEntries(refs);
        if (resolved.size() != refs.size()) return MenuComparisonResponse.empty("NO_ELIGIBLE_MENUS", refs.size());
        MenuComparisonInput input = input(refs, resolved, context);
        Key key;
        try {
            byte[] payload = json.writeValueAsBytes(input);
            if (payload.length > 131072) return MenuComparisonResponse.empty("UNAVAILABLE", refs.size());
            String snapshot = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(payload));
            key = new Key(memberId, LocalDate.ofInstant(clock.instant(), SEOUL), snapshot, List.copyOf(refs));
        } catch (Exception ignored) { return MenuComparisonResponse.empty("UNAVAILABLE", refs.size()); }
        FutureTask<MenuComparisonResponse> work; boolean start = false;
        synchronized (cache) {
            cache.entrySet().removeIf(entry -> !entry.getValue().expiresAt().isAfter(clock.instant()));
            Cached known = cache.get(key);
            if (known != null) return known.result();
            work = pending.get(key);
            if (work == null) {
                work = new FutureTask<>(() -> {
                    String output;
                    try {
                        output = generator.generate(input);
                    } catch (Exception failed) {
                        DiningAiDiagnostics.record(DiningAiDiagnostics.Operation.AUTOMATIC_MENU, DiningAiDiagnostics.reason(failed));
                        return MenuComparisonResponse.empty("UNAVAILABLE", refs.size());
                    }
                    try {
                        var ranks = MenuComparisonService.validate(output, input, refs, resolved, json);
                        if (catalog.comparisonEntries(refs).size() != refs.size())
                            return MenuComparisonResponse.empty("NO_ELIGIBLE_MENUS", refs.size());
                        return ranks.isEmpty() ? MenuComparisonResponse.empty("NO_USEFUL_SELECTION", refs.size())
                                : new MenuComparisonResponse("COMPARED", "OPENAI", refs.size(), refs.size(), ranks);
                    } catch (Exception invalid) {
                        DiningAiDiagnostics.record(DiningAiDiagnostics.Operation.AUTOMATIC_MENU,
                                invalid instanceof DiningAiDiagnostics.ValidationFailure safe ? safe.reason : DiningAiDiagnostics.Reason.VALIDATION);
                        return MenuComparisonResponse.empty("UNAVAILABLE", refs.size());
                    }
                });
                pending.put(key, work); start = true;
            }
        }
        if (start) try { workers.execute(work); } catch (RejectedExecutionException busy) { work.cancel(false); }
        MenuComparisonResponse result;
        try { result = work.get(timeout.toMillis(), TimeUnit.MILLISECONDS); }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt(); work.cancel(true);
            DiningAiDiagnostics.record(DiningAiDiagnostics.Operation.AUTOMATIC_MENU, DiningAiDiagnostics.Reason.INTERRUPTED);
            result = MenuComparisonResponse.empty("UNAVAILABLE", refs.size());
        } catch (Exception failed) {
            work.cancel(true); DiningAiDiagnostics.record(DiningAiDiagnostics.Operation.AUTOMATIC_MENU, DiningAiDiagnostics.reason(failed));
            result = MenuComparisonResponse.empty("UNAVAILABLE", refs.size());
        }
        synchronized (cache) {
            while (cache.size() >= 256 && !cache.containsKey(key)) cache.remove(cache.keySet().iterator().next());
            cache.putIfAbsent(key, new Cached(result, clock.instant().plus(Duration.ofMinutes(15))));
            pending.remove(key, work); return cache.get(key).result();
        }
    }

    /**
     * Reuse the one existing supplemental-search budget when fewer than two independent reviewed
     * menu scopes were found. Several branches or menu items of one franchise are still one scope.
     * This inspects local literal applicability only; it never guesses menu facts or calls the model.
     */
    boolean needsMenuDiscovery(Integer consentVersion, Personalization context, NearbyRestaurantsResponse places) {
        if (!enabled || !Integer.valueOf(2).equals(consentVersion) || !"READY".equals(context.status())
                || context.diningRecordContext() == null) return false;
        Set<String> scopes = new HashSet<>();
        for (var place : places.restaurants()) {
            for (var menu : OfficialMenuCatalog.menusFor(catalog, place.placeId(), place.name())) {
                if (!place.placeId().equals(menu.placeId()) || menu.developmentPreview()
                        || context.asOfDate().isBefore(menu.checkedAt()) || context.asOfDate().isAfter(menu.expiresAt())
                        || OfficialMenuCatalog.comparisonRef(menu) == null) continue;
                String scope;
                if ("BRAND_STANDARD".equals(menu.menuScope())) {
                    if (menu.brandId() == null || menu.brandId().isBlank()) continue;
                    scope = "BRAND:" + menu.brandId();
                } else scope = "BRANCH:" + place.placeId();
                scopes.add(scope);
                if (scopes.size() >= 2) return false;
            }
        }
        return true;
    }

    static MenuComparisonInput input(List<String> refs, Map<String, OfficialMenuCatalogProperties.Entry> resolved,
            Personalization context) {
        var base = MenuComparisonService.input(refs, resolved, context);
        var details = context.diningRecordContext();
        List<MenuComparisonInput.Evidence> evidence = new ArrayList<>(base.evidence());
        if (context.today().foodRecorded()) evidence.add(new MenuComparisonInput.Evidence("C_COMPOSITION", "",
                "오늘 기록한 영양소: 탄수화물 " + value(context.today().carbohydrate()) + " · 단백질 "
                        + value(context.today().protein()) + " · 지방 " + value(context.today().fat()) + ". 일부 기록일 수 있어요."));
        if (!details.foodRecords().isEmpty()) evidence.add(new MenuComparisonInput.Evidence("C_FOODS", "",
                "최근 기록한 음식: " + details.foodRecords().stream().limit(6).map(food -> food.foodName())
                        .distinct().collect(java.util.stream.Collectors.joining(" · ")) + ". 기록되지 않은 식사는 포함하지 않아요."));
        var exercises = details.exerciseRecords().stream().filter(java.util.Objects::nonNull)
                .filter(exercise -> exercise.daysAgo() == 0
                && exercise.exerciseName() != null && !exercise.exerciseName().replaceAll("[\\p{Cc}\\p{Cf}]", " ").isBlank()
                && exercise.durationMinutes() != null && exercise.durationMinutes() > 0).limit(4).toList();
        if (!exercises.isEmpty()) evidence.add(new MenuComparisonInput.Evidence("C_EXERCISES", "",
                "오늘 기록한 운동 일부: " + exercises.stream()
                        .map(exercise -> exercise.exerciseName() + " " + exercise.durationMinutes() + "분"
                                + (exercise.caloriesBurned() != null && exercise.caloriesBurned() >= 0
                                    ? " (기록된 예상 소모량 " + exercise.caloriesBurned() + " kcal)"
                                    : " (소모 칼로리 미기록)"))
                        .collect(java.util.stream.Collectors.joining(" · ")) + ". 소모량은 추정치이며 추가 섭취 허용량이 아니에요."));
        String previousDay = PreviousDayDiningEvidence.describe(details.previousDay());
        if (previousDay != null) evidence.add(new MenuComparisonInput.Evidence("C_PREVIOUS_DAY", "", previousDay));
        String direction = MealGuidanceService.input(context).weightGoalDirection();
        if (!"UNKNOWN".equals(direction)) evidence.add(new MenuComparisonInput.Evidence("C_WEIGHT_GOAL", "",
                "체중 목표 방향: " + switch (direction) { case "LOSE" -> "감량"; case "GAIN" -> "증량"; default -> "유지"; }
                        + ". 특정 식당의 건강 적합성을 뜻하지 않아요."));
        return MenuRecommendationRationales.enrich(new MenuComparisonInput(base.savedDailyCalorieGoal(), base.today(), base.recent(), base.menus(),
                List.copyOf(evidence), details, direction));
    }
    private static String value(java.math.BigDecimal value) { return value == null ? "미확인" : value.stripTrailingZeros().toPlainString() + "g"; }
    @PreDestroy public void close() { workers.shutdownNow(); }
    private record Key(Long memberId, LocalDate seoulDate, String snapshot, List<String> ownMenuRefs) {}
    private record Cached(MenuComparisonResponse result, Instant expiresAt) {}
}
