package com.example.myserver.service.places;

import com.example.myserver.dto.places.MenuComparisonRequest;
import com.example.myserver.dto.places.MenuComparisonResponse;
import com.example.myserver.dto.places.NearbyRecommendationsResponse.Personalization;
import com.example.myserver.exception.ApiException;
import com.example.myserver.service.places.OfficialMenuCatalogProperties.Entry;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** Separate, read-only comparison purpose. Never depends on Places or sends its content to a model. */
@Service
public class MenuComparisonService {
    private final OfficialMenuCatalog catalog;
    private final PersonalDiningContextService contexts;
    private final MenuComparisonGenerator generator;
    private final ObjectMapper json;
    private final boolean enabled;
    private final Semaphore inFlight = new Semaphore(2);

    public MenuComparisonService(OfficialMenuCatalog catalog, PersonalDiningContextService contexts,
            MenuComparisonGenerator generator, ObjectMapper json, @Value("${app.ai.dining.enabled:false}") boolean enabled) {
        this.catalog = catalog; this.contexts = contexts; this.generator = generator; this.json = json; this.enabled = enabled;
    }

    public MenuComparisonResponse compare(Long memberId, MenuComparisonRequest request) {
        List<String> refs = request.menuRefs();
        if (request.consentVersion() == null || request.consentVersion() != 1 || refs == null || refs.isEmpty()
                || refs.size() > 60 || refs.stream().anyMatch(ref -> ref == null || !ref.matches("[0-9a-f]{64}"))
                || new HashSet<>(refs).size() != refs.size())
            throw new ApiException(HttpStatus.BAD_REQUEST, "메뉴 비교 요청을 확인해 주세요.");
        if (!enabled) return MenuComparisonResponse.empty("UNAVAILABLE", refs.size());
        Map<String, Entry> resolved = catalog.comparisonEntries(refs);
        // A changed/expired/unapproved ref is not silently replaced with another product or stale source.
        if (resolved.size() != refs.size()) return MenuComparisonResponse.empty("NO_ELIGIBLE_MENUS", refs.size());
        List<String> eligible = refs.stream().filter(ref -> eligible(resolved.get(ref))).sorted().toList();
        if (eligible.isEmpty()) return MenuComparisonResponse.empty("NO_ELIGIBLE_MENUS", refs.size());
        Personalization context = contexts.create(memberId); // Transaction ends before provider I/O.
        if (!"READY".equals(context.status())) return MenuComparisonResponse.empty("REVIEW_REQUIRED", refs.size());
        MenuComparisonInput input = input(eligible, resolved, context);
        if (!inFlight.tryAcquire()) return MenuComparisonResponse.empty("UNAVAILABLE", refs.size());
        try {
            if (json.writeValueAsBytes(input).length > 131072) return MenuComparisonResponse.empty("UNAVAILABLE", refs.size());
            String output = generator.generate(input); // At most one bounded provider attempt; no repair loop.
            List<MenuComparisonResponse.Ranking> rankings = validate(output, input, eligible, resolved);
            // A source can expire while the model is running. Revalidate facts before publishing a selection.
            if (catalog.comparisonEntries(refs).size() != refs.size())
                return MenuComparisonResponse.empty("NO_ELIGIBLE_MENUS", refs.size());
            return rankings.isEmpty() ? MenuComparisonResponse.empty("NO_USEFUL_SELECTION", refs.size())
                    : new MenuComparisonResponse("COMPARED", "OPENAI", refs.size(), eligible.size(), rankings);
        } catch (Exception unavailable) {
            // No provider errors, prompts, records or model text in logs, DB, chat history or responses.
            return MenuComparisonResponse.empty("UNAVAILABLE", refs.size());
        } finally { inFlight.release(); }
    }

    private static boolean eligible(Entry menu) {
        // Source approval, exact branch mapping and freshness are enforced by the catalog, not by nutrition availability.
        return menu != null && !menu.developmentPreview();
    }

    private static boolean nutritionComparable(Entry menu) {
        return "KNOWN".equals(menu.portionStatus()) && menu.portion() != null && !menu.portion().isBlank()
                && (menu.calories() != null || menu.carbohydrate() != null || menu.protein() != null || menu.fat() != null);
    }

    static MenuComparisonInput input(List<String> refs, Map<String, Entry> resolved, Personalization context) {
        var today = context.today(); var recent = context.recent();
        boolean todayRecorded = today.foodRecorded();
        var observed = new MenuComparisonInput.RecordSummary(todayRecorded, todayRecorded ? today.foodRecordCount() : 0,
                todayRecorded ? today.calories() : null, todayRecorded ? today.carbohydrate() : null,
                todayRecorded ? today.protein() : null, todayRecorded ? today.fat() : null);
        boolean enoughRecent = recent.foodRecordedDays() >= 3;
        var history = new MenuComparisonInput.RecentSummary(recent.days(), recent.foodRecordedDays(),
                enoughRecent ? recent.averageCaloriesPerRecordedDay() : null,
                enoughRecent ? recent.averageCarbohydratePerRecordedDay() : null,
                enoughRecent ? recent.averageProteinPerRecordedDay() : null,
                enoughRecent ? recent.averageFatPerRecordedDay() : null);
        List<MenuComparisonInput.Evidence> evidence = new ArrayList<>();
        evidence.add(new MenuComparisonInput.Evidence("C_GOAL", "", "저장한 하루 목표는 " + context.dailyCalorieGoal() + " kcal예요. 한 끼의 섭취 제한은 아니에요."));
        evidence.add(new MenuComparisonInput.Evidence("C_TODAY", "", todayRecorded && today.calories() != null
                ? "오늘 입력한 음식 기록은 " + today.calories() + " kcal예요. 입력하지 않은 식사는 포함되지 않아요."
                : todayRecorded ? "오늘 음식 기록은 있지만 열량이 확인되지 않았어요."
                : "오늘 음식 기록이 없어요. 실제 섭취량이 0이라는 뜻은 아니에요."));
        if (enoughRecent && recent.averageCaloriesPerRecordedDay() != null)
            evidence.add(new MenuComparisonInput.Evidence("C_RECENT", "", "최근 " + recent.days() + "일 중 " + recent.foodRecordedDays()
                    + "일의 기록을 참고했어요. 기록한 날의 평균은 " + label(recent.averageCaloriesPerRecordedDay()) + " kcal이며 무기록일은 제외했어요."));
        List<MenuComparisonInput.Menu> menus = new ArrayList<>();
        for (int index = 0; index < refs.size(); index++) {
            String id = "M" + index; Entry menu = resolved.get(refs.get(index));
            boolean quantitative = nutritionComparable(menu);
            // Unknown portions cannot support quantitative comparisons even when a source reports some numbers.
            menus.add(new MenuComparisonInput.Menu(id, menu.name(), menu.portion(), quantitative ? menu.calories() : null,
                    quantitative ? menu.carbohydrate() : null, quantitative ? menu.protein() : null,
                    quantitative ? menu.fat() : null, quantitative ? "NUTRITION_AVAILABLE" : "NAME_ONLY", menu.menuScope()));
            evidence.add(new MenuComparisonInput.Evidence(id + "_NAME", id, ("BRAND_STANDARD".equals(menu.menuScope())
                    ? "브랜드 공식 표준 메뉴명은 ‘" : "확인된 메뉴명은 ‘") + menu.name()
                    + "’이에요. " + ("BRAND_STANDARD".equals(menu.menuScope()) ? "지점 별로 메뉴가 상이할 수 있습니다. " : "")
                    + "실제 재료와 조리 방법은 주문 전에 확인해 주세요."));
            if (!quantitative) continue;
            evidence.add(new MenuComparisonInput.Evidence(id + "_PORTION", id, "공식 ‘" + menu.portion() + "’ 기준 정보예요. 현재 판매 여부는 식당에서 확인해 주세요."));
            if (menu.calories() != null) evidence.add(new MenuComparisonInput.Evidence(id + "_CALORIES", id,
                    "이 메뉴의 공개 열량은 " + label(menu.calories()) + " kcal예요."));
            if (menu.protein() != null) evidence.add(new MenuComparisonInput.Evidence(id + "_PROTEIN", id,
                    "이 메뉴의 공개 단백질은 " + label(menu.protein()) + " g이에요."));
            if (menu.carbohydrate() != null && menu.protein() != null && menu.fat() != null)
                evidence.add(new MenuComparisonInput.Evidence(id + "_MACROS", id, "공개 영양정보는 탄수화물 " + label(menu.carbohydrate())
                        + " g · 단백질 " + label(menu.protein()) + " g · 지방 " + label(menu.fat()) + " g이에요."));
            if (todayRecorded && today.calories() != null && menu.calories() != null)
                evidence.add(new MenuComparisonInput.Evidence(id + "_WITH_TODAY", id, "오늘 입력한 기록에 이 메뉴의 공식 열량을 더하면 "
                        + label(BigDecimal.valueOf(today.calories()).add(menu.calories())) + " kcal예요. 실제 하루 전체 섭취량이나 남은 식사 허용량은 아니에요."));
        }
        return MenuRecommendationRationales.enrich(new MenuComparisonInput(context.dailyCalorieGoal(), observed, history,
                List.copyOf(menus), List.copyOf(evidence)));
    }

    List<MenuComparisonResponse.Ranking> validate(String output, MenuComparisonInput input, List<String> refs,
            Map<String, Entry> resolved) throws java.io.IOException {
        return validate(output, input, refs, resolved, json);
    }

    static List<MenuComparisonResponse.Ranking> validate(String output, MenuComparisonInput input, List<String> refs,
            Map<String, Entry> resolved, ObjectMapper json) throws java.io.IOException {
        if (output == null || output.isBlank() || output.length() > 12000) invalid();
        JsonNode root;
        try (var parser = json.getFactory().createParser(output)) {
            parser.enable(com.fasterxml.jackson.core.JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
            root = json.readTree(parser);
            if (parser.nextToken() != null) invalid();
        } catch (com.fasterxml.jackson.core.JsonProcessingException invalidJson) {
            throw DiningAiDiagnostics.validation(DiningAiDiagnostics.Reason.RESPONSE_FORMAT);
        }
        exactFields(root, Set.of("selections"));
        JsonNode selections = root.get("selections");
        if (!selections.isArray() || selections.size() > Math.min(3, refs.size())) invalid(DiningAiDiagnostics.Reason.SELECTION_COUNT);
        // The model is allowed not to force a recommendation. Keep strict shape validation
        // above, but do not label a valid empty selection as a provider outage.
        if (selections.isEmpty()) return List.of();
        Map<String, MenuComparisonInput.Evidence> facts = new HashMap<>();
        for (var fact : input.evidence()) facts.put(fact.id(), fact);
        Set<String> selected = new HashSet<>(); List<MenuComparisonResponse.Ranking> rankings = new ArrayList<>();
        for (JsonNode selection : selections) {
            boolean relationshipContract = selection != null && selection.isObject() && selection.has("rationaleId");
            exactFields(selection, relationshipContract ? Set.of("optionId", "evidenceIds", "focus", "rationaleId")
                    : Set.of("optionId", "evidenceIds", "focus"));
            String id = string(selection.get("optionId")), focus = string(selection.get("focus"));
            if (!id.matches("M[0-9]{1,2}") || !selected.add(id)) invalid(DiningAiDiagnostics.Reason.OPTION_REFERENCE);
            int index = Integer.parseInt(id.substring(1));
            if (index >= refs.size()) invalid(DiningAiDiagnostics.Reason.OPTION_REFERENCE);
            JsonNode ids = selection.get("evidenceIds");
            if (!ids.isArray() || ids.size() < 2 || ids.size() > 4) invalid(DiningAiDiagnostics.Reason.EVIDENCE_COUNT);
            boolean own = false, personal = false; Set<String> used = new HashSet<>(); List<String> reasons = new ArrayList<>();
            String required = switch (focus) {
                case "MENU_NAME", "MENU_VARIETY", "EXERCISE_MEAL" -> id + "_NAME";
                case "INFORMATION" -> id + "_PORTION";
                case "CALORIES" -> id + "_CALORIES";
                case "PROTEIN" -> id + "_PROTEIN";
                case "COMPOSITION" -> id + "_MACROS";
                default -> throw DiningAiDiagnostics.validation(DiningAiDiagnostics.Reason.UNSUPPORTED_FOCUS);
            };
            Entry menu = resolved.get(refs.get(index));
            boolean qualitative = Set.of("MENU_NAME", "MENU_VARIETY", "EXERCISE_MEAL").contains(focus);
            if (!nutritionComparable(menu) && !qualitative) invalid(DiningAiDiagnostics.Reason.NUTRITION_REQUIRED);
            if (Set.of("MENU_VARIETY", "EXERCISE_MEAL").contains(focus) && input.recordContext() == null) invalid(DiningAiDiagnostics.Reason.RECORD_CONTEXT_REQUIRED);
            reasons.add(switch (focus) {
                case "MENU_NAME" -> "확인된 메뉴명과 기록을 참고한 선택지예요. 영양 수치를 비교한 결과는 아니에요.";
                case "MENU_VARIETY" -> "최근 기록한 음식과 확인된 메뉴명을 함께 살펴본 선택지예요. 영양 수치를 비교한 결과는 아니에요.";
                case "EXERCISE_MEAL" -> "오늘 운동 기록과 확인된 메뉴명을 함께 참고한 선택지예요. 영양 수치를 비교한 결과는 아니에요.";
                case "CALORIES" -> "공개 열량과 기록을 함께 살펴볼 메뉴로 골랐어요.";
                case "PROTEIN" -> "공개 단백질 정보와 기록을 함께 살펴볼 메뉴로 골랐어요.";
                case "COMPOSITION" -> "공개 영양 구성과 기록을 함께 살펴볼 메뉴로 골랐어요.";
                default -> "확인된 메뉴 정보와 기록을 함께 살펴볼 선택지예요.";
            });
            for (JsonNode value : ids) {
                String factId = string(value); var fact = facts.get(factId);
                if (fact == null || !used.add(factId) || !fact.optionId().isEmpty() && !fact.optionId().equals(id)) invalid(DiningAiDiagnostics.Reason.EVIDENCE_REFERENCE);
                if (qualitative && !fact.optionId().isEmpty() && !factId.equals(id + "_NAME")) invalid(DiningAiDiagnostics.Reason.QUALITATIVE_EVIDENCE);
                own |= fact.optionId().equals(id); personal |= fact.optionId().isEmpty(); reasons.add(fact.text());
            }
            if (!own || !personal || !used.contains(required)) invalid(DiningAiDiagnostics.Reason.FOCUS_REQUIREMENT);
            if ("MENU_VARIETY".equals(focus) && !used.contains("C_FOODS") && !used.contains("C_PREVIOUS_DAY")
                    || "EXERCISE_MEAL".equals(focus) && !used.contains("C_EXERCISES")) invalid(DiningAiDiagnostics.Reason.FOCUS_REQUIREMENT);
            MenuComparisonResponse.Explanation explanation = null;
            if (relationshipContract) {
                JsonNode rationale = selection.get("rationaleId");
                if (!rationale.isNull() && !rationale.isTextual()) invalid();
                explanation = MenuRecommendationRationales.validateAndRender(input, id, focus,
                        rationale.isNull() ? null : rationale.asText(), used);
            }
            List<String> limitations = new ArrayList<>(List.of("입력한 기록과 공개 메뉴 정보를 비교한 선택지이며 식사 처방은 아니에요."));
            if ("BRAND_STANDARD".equals(menu.menuScope()))
                limitations.add("브랜드 공식 표준 메뉴를 참고했으며 이 지점의 판매 여부를 확인한 결과는 아닙니다. 지점 별로 메뉴가 상이할 수 있습니다.");
            if (qualitative)
                limitations.add("메뉴명 기준 참고예요. 열량·탄단지·분량·알레르기 안전성을 메뉴명만으로 판단하지 않았어요.");
            else if (menu.calories() == null || menu.carbohydrate() == null || menu.protein() == null || menu.fat() == null)
                limitations.add("일부 영양정보는 공개되지 않았어요. 미공개 값은 추정하지 않았어요.");
            rankings.add(new MenuComparisonResponse.Ranking(refs.get(index), List.copyOf(reasons), List.copyOf(limitations),
                    qualitative ? "MENU_NAME" : "NUTRITION", explanation));
        }
        return List.copyOf(rankings);
    }
    private static void exactFields(JsonNode node, Set<String> expected) {
        if (node == null || !node.isObject() || node.size() != expected.size()) invalid();
        node.fieldNames().forEachRemaining(name -> { if (!expected.contains(name)) invalid(); });
    }
    private static String string(JsonNode node) { if (node == null || !node.isTextual()) invalid(); return node.asText(); }
    private static String label(BigDecimal number) { return number.stripTrailingZeros().toPlainString(); }
    private static void invalid() { throw DiningAiDiagnostics.validation(DiningAiDiagnostics.Reason.RESPONSE_SHAPE); }
    private static void invalid(DiningAiDiagnostics.Reason reason) { throw DiningAiDiagnostics.validation(reason); }
}
