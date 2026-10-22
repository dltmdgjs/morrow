package com.example.myserver.service.places;

import com.example.myserver.dto.places.NearbyRecommendationsResponse.MealDirection;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.MealGuidance;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.Personalization;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.FutureTask;
import java.util.concurrent.SynchronousQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

/** Own-data only, 15-minute account/snapshot cache. Google data never enters this service/cache. */
@Service
public class MealGuidanceService {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final Duration CACHE_TTL = Duration.ofMinutes(15);
    private static final int MAX_CACHE_ENTRIES = 256;
    private static final List<String> LIMITATIONS = List.of(
            "기록은 일부일 수 있어요. 기록이 없는 날을 섭취 0으로 계산하지 않아요.",
            "식당 유형은 탐색 기준이에요. 실제 메뉴·조리법·분량·영양정보는 매장에서 확인해 주세요.",
            "끼니 생략이나 알레르기·질환에 대한 안전성을 판단하지 않아요.");
    private final MealGuidanceGenerator generator;
    private final ObjectMapper json;
    private final Clock clock;
    private final boolean enabled;
    private final Duration timeout;
    private final ExecutorService executor = new ThreadPoolExecutor(2, 2, 0, TimeUnit.MILLISECONDS, new SynchronousQueue<>(), task -> {
        Thread thread = new Thread(task, "meal-guidance"); thread.setDaemon(true); return thread;
    });
    private final Map<Key, Cached> cache = new LinkedHashMap<>();
    private final Map<Key, FutureTask<MealGuidance>> pending = new LinkedHashMap<>();

    @Autowired
    public MealGuidanceService(MealGuidanceGenerator generator, ObjectMapper json, Clock clock,
            @Value("${app.ai.dining-guidance.enabled:false}") boolean enabled,
            @Value("${app.ai.dining-guidance.timeout:5s}") Duration timeout) {
        if (timeout == null || timeout.isZero() || timeout.isNegative() || timeout.compareTo(Duration.ofSeconds(5)) > 0)
            throw new IllegalArgumentException("Meal guidance timeout must be within five seconds");
        this.generator = generator; this.json = json.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION)
                .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
        this.clock = clock; this.enabled = enabled; this.timeout = timeout;
    }

    public MealGuidance generate(Long memberId, Integer consentVersion, Personalization context) {
        if (!enabled) return unavailable("DISABLED");
        if (!Integer.valueOf(1).equals(consentVersion) && !Integer.valueOf(2).equals(consentVersion))
            return unavailable("NOT_CONSENTED");
        if (!"READY".equals(context.status())) return unavailable("INSUFFICIENT_RECORDS");
        MealGuidanceInput input = input(context, Integer.valueOf(2).equals(consentVersion));
        Key key = key(memberId, input);
        FutureTask<MealGuidance> work;
        boolean start = false;
        synchronized (cache) {
            Instant now = clock.instant();
            cache.entrySet().removeIf(entry -> !entry.getValue().expiresAt().isAfter(now));
            Cached cached = cache.get(key);
            if (cached != null) return cached.guidance();
            work = pending.get(key);
            if (work == null) {
                work = new FutureTask<>(() -> {
                    String output;
                    try { output = generator.generate(input); }
                    catch (Exception failed) {
                        DiningAiDiagnostics.record(DiningAiDiagnostics.Operation.MEAL_GUIDANCE, DiningAiDiagnostics.reason(failed));
                        return unavailable("UNAVAILABLE");
                    }
                    try { return parse(output, input); }
                    catch (Exception invalid) {
                        DiningAiDiagnostics.record(DiningAiDiagnostics.Operation.MEAL_GUIDANCE, DiningAiDiagnostics.Reason.VALIDATION);
                        return unavailable("UNAVAILABLE");
                    }
                });
                pending.put(key, work); start = true;
            }
        }
        if (start) {
            try { executor.execute(work); }
            catch (java.util.concurrent.RejectedExecutionException busy) { work.cancel(false); }
        }
        MealGuidance result;
        try { result = work.get(timeout.toMillis(), TimeUnit.MILLISECONDS); }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt(); work.cancel(true);
            DiningAiDiagnostics.record(DiningAiDiagnostics.Operation.MEAL_GUIDANCE, DiningAiDiagnostics.Reason.INTERRUPTED);
            result = unavailable("UNAVAILABLE");
        } catch (Exception failed) {
            work.cancel(true); DiningAiDiagnostics.record(DiningAiDiagnostics.Operation.MEAL_GUIDANCE, DiningAiDiagnostics.reason(failed));
            result = unavailable("UNAVAILABLE");
        }
        synchronized (cache) {
            // A failure is reused briefly as well, so radius/refresh cannot silently retry external AI.
            if (!cache.containsKey(key)) {
                while (cache.size() >= MAX_CACHE_ENTRIES) cache.remove(cache.keySet().iterator().next());
                cache.put(key, new Cached(result, clock.instant().plus(CACHE_TTL)));
            }
            pending.remove(key, work);
            return cache.get(key).guidance();
        }
    }

    public static List<String> searchTypes(MealGuidance guidance) {
        if (guidance == null || !"READY".equals(guidance.status())) return List.of();
        return guidance.directions().stream().map(direction -> MealGuidanceDirections.ALL.get(direction.id()))
                .filter(java.util.Objects::nonNull).flatMap(direction -> direction.searchTypes().stream()).distinct().toList();
    }

    static MealGuidanceInput input(Personalization context) {
        return input(context, false);
    }

    static MealGuidanceInput input(Personalization context, boolean detailedConsent) {
        var today = context.today(); var recent = context.recent();
        String weightDirection = "UNKNOWN";
        if (context.latestWeight() != null && context.goalWeight() != null) {
            int direction = context.goalWeight().compareTo(context.latestWeight());
            weightDirection = direction < 0 ? "LOSE" : direction > 0 ? "GAIN" : "MAINTAIN";
        }
        List<MealGuidanceInput.Evidence> evidence = new ArrayList<>();
        if (context.dailyCalorieGoal() != null) evidence.add(new MealGuidanceInput.Evidence("SAVED_GOAL",
                "저장한 하루 목표는 " + context.dailyCalorieGoal() + " kcal예요. 끼니별 허용량은 아니에요."));
        if (today.foodRecorded()) evidence.add(new MealGuidanceInput.Evidence("TODAY_FOOD",
                "오늘 음식 " + today.foodRecordCount() + "건이 기록되어 있어요."
                        + (today.calories() == null ? " 열량은 확인되지 않았어요." : " 기록 열량은 " + today.calories() + " kcal예요.")
                        + " 실제 섭취 전체를 뜻하지는 않아요."));
        if (recent.foodRecordedDays() > 0) evidence.add(new MealGuidanceInput.Evidence("RECENT_FOOD",
                "최근 7일 중 " + recent.foodRecordedDays() + "일의 음식 기록이 있어요."
                        + (recent.averageCaloriesPerRecordedDay() == null ? "" : " 기록한 날 평균은 " + label(recent.averageCaloriesPerRecordedDay()) + " kcal예요.")
                        + " 무기록일은 평균에서 제외했어요."));
        if (today.exerciseRecorded()) evidence.add(new MealGuidanceInput.Evidence("TODAY_EXERCISE",
                "오늘 운동 기록이 있어요" + (today.exerciseMinutes() == null ? "." : " · " + today.exerciseMinutes() + "분이에요.")));
        if (recent.exerciseRecordedDays() > 0) evidence.add(new MealGuidanceInput.Evidence("RECENT_EXERCISE",
                "최근 7일 중 " + recent.exerciseRecordedDays() + "일 · " + recent.exerciseMinutes() + "분의 운동 기록이 있어요."));
        if (!"UNKNOWN".equals(weightDirection)) evidence.add(new MealGuidanceInput.Evidence(
                "LOSE".equals(weightDirection) ? "WEIGHT_LOSS_GOAL" : "GAIN".equals(weightDirection) ? "WEIGHT_GAIN_GOAL" : "WEIGHT_MAINTAIN_GOAL",
                "LOSE".equals(weightDirection) ? "현재 기록보다 낮은 목표 체중을 저장했어요."
                        : "GAIN".equals(weightDirection) ? "현재 기록보다 높은 목표 체중을 저장했어요." : "현재 기록과 같은 목표 체중을 저장했어요."));
        var details = detailedConsent ? context.diningRecordContext() : null;
        if (details != null) {
            String previousDay = PreviousDayDiningEvidence.describe(details.previousDay());
            if (previousDay != null) evidence.add(new MealGuidanceInput.Evidence("PREVIOUS_DAY", previousDay));
            if (!details.foodRecords().isEmpty()) evidence.add(new MealGuidanceInput.Evidence("RECENT_FOOD",
                    "최근 기록한 음식: " + details.foodRecords().stream().limit(6)
                            .map(food -> food.foodName()).distinct().collect(java.util.stream.Collectors.joining(" · "))
                            + ". 일부 기록만 참고하며 실제 섭취 전체를 뜻하지 않아요."));
            var exercises = details.exerciseRecords().stream().filter(exercise -> exercise.daysAgo() == 0).toList();
            if (!exercises.isEmpty()) evidence.add(new MealGuidanceInput.Evidence("TODAY_EXERCISE",
                    "오늘 기록한 운동: " + exercises.stream().limit(4)
                            .map(exercise -> exercise.exerciseName() + " " + exercise.durationMinutes() + "분")
                            .collect(java.util.stream.Collectors.joining(" · ")) + ". 기록 소모량은 추정치이며 추가 섭취 허용량이 아니에요."));
            // Replace, rather than duplicate, aggregate evidence IDs with the richer owned-data text.
            Map<String, MealGuidanceInput.Evidence> unique = new LinkedHashMap<>();
            evidence.forEach(value -> unique.put(value.id(), value)); evidence = new ArrayList<>(unique.values());
        }
        return new MealGuidanceInput(context.dailyCalorieGoal(), new MealGuidanceInput.Today(today.foodRecorded(), today.foodRecordCount(),
                today.calories(), normalize(today.carbohydrate()), normalize(today.protein()), normalize(today.fat()), today.exerciseRecorded(), today.exerciseMinutes()),
                new MealGuidanceInput.Recent(7, recent.foodRecordedDays(), normalize(recent.averageCaloriesPerRecordedDay()),
                        normalize(recent.averageCarbohydratePerRecordedDay()), normalize(recent.averageProteinPerRecordedDay()),
                        normalize(recent.averageFatPerRecordedDay()), recent.exerciseRecordedDays(), recent.exerciseMinutes()), weightDirection, List.copyOf(evidence), details);
    }

    private MealGuidance parse(String response, MealGuidanceInput input) throws Exception {
        if (response == null || response.length() > 12000) throw new IllegalArgumentException("Invalid guidance");
        JsonNode root = json.readTree(response);
        if (root == null || !root.isObject() || root.size() != 1 || !root.path("directions").isArray()
                || root.path("directions").size() > 2) throw new IllegalArgumentException("Invalid directions");
        // The provider is explicitly allowed to make no defensible selection. This is not an outage.
        if (root.path("directions").isEmpty()) return unavailable("INSUFFICIENT_RECORDS");
        Map<String, String> evidence = new LinkedHashMap<>();
        input.evidence().forEach(value -> evidence.put(value.id(), value.description()));
        List<MealDirection> selected = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (JsonNode value : root.path("directions")) {
            if (!value.isObject() || value.size() != 2 || !value.path("directionId").isTextual()
                    || !value.path("evidenceIds").isArray() || value.path("evidenceIds").isEmpty()
                    || value.path("evidenceIds").size() > 4) throw new IllegalArgumentException("Invalid evidence");
            var direction = MealGuidanceDirections.ALL.get(value.path("directionId").textValue());
            if (direction == null || !seen.add(direction.id())) throw new IllegalArgumentException("Invalid direction");
            Set<String> evidenceIds = new HashSet<>(); List<String> reasons = new ArrayList<>();
            for (JsonNode id : value.path("evidenceIds")) {
                if (!id.isTextual() || !evidence.containsKey(id.textValue()) || !evidenceIds.add(id.textValue()))
                    throw new IllegalArgumentException("Invalid evidence");
                reasons.add(evidence.get(id.textValue()));
            }
            if (evidenceIds.stream().noneMatch(direction.relevantEvidence()::contains)) throw new IllegalArgumentException("Unrelated evidence");
            selected.add(new MealDirection(direction.id(), direction.title(), String.join(" ", reasons)));
        }
        return new MealGuidance("READY", "이번 식사 선택", String.join(" · ", selected.stream().map(MealDirection::title).toList()),
                List.copyOf(selected), LIMITATIONS);
    }

    private Key key(Long memberId, MealGuidanceInput input) {
        try {
            String hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(input)));
            return new Key(memberId, LocalDate.ofInstant(clock.instant(), SEOUL), hash);
        } catch (Exception ignored) { throw new IllegalStateException("Cannot create guidance snapshot"); }
    }
    private static BigDecimal normalize(BigDecimal value) { return value == null ? null : value.stripTrailingZeros(); }
    private static String label(BigDecimal value) { return normalize(value).toPlainString(); }
    public static MealGuidance unavailable(String status) {
        String summary = switch (status) {
            case "NOT_CONSENTED" -> "동의하면 내 목표와 기록으로 식사 선택 방향을 볼 수 있어요.";
            case "INSUFFICIENT_RECORDS" -> "식사 선택 방향을 제안할 기록이 아직 충분하지 않아요. 일반 식당 검색은 계속 이용할 수 있어요.";
            case "DISABLED" -> "사진·거리·평점을 참고해 식당을 살펴보세요.";
            default -> "식사 선택 방향을 지금 가져오지 못했어요. 식당 검색은 계속 이용할 수 있어요.";
        };
        return new MealGuidance(status, "이번 식사 선택", summary, List.of(), LIMITATIONS);
    }
    @PreDestroy public void close() { executor.shutdownNow(); }
    private record Key(Long memberId, LocalDate seoulDate, String snapshotHash) {}
    private record Cached(MealGuidance guidance, Instant expiresAt) {}
}
