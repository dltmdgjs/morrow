package com.example.myserver.service.places;

import com.example.myserver.dto.places.NearbyRecommendationsResponse.*;
import com.example.myserver.service.places.MenuComparisonInput.*;
import com.example.myserver.service.places.OfficialMenuCatalogProperties.Entry;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class MenuSelectionContractTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test void everyIssuedSelectorRestoresOneValidTupleForTheIndependentExistingValidator() throws Exception {
        var input = input(); var contract = MenuSelectionContract.create(input);
        var schema = json.readTree(contract.schema(json));
        var codes = schema.at("/properties/selections/items/properties/selectionId/enum");
        assertThat(codes).extracting(JsonNode::asText).containsExactly(
                "M0_R_PREVIOUS_DAY_PROTEIN_PLAN", "M0_R_ACTIVITY_CALORIE_PLAN", "M1_R_PREVIOUS_DAY_VARIETY", "M2_R_INFORMATION_LIMITED");
        assertThat(schema.at("/properties/selections/items/properties").size()).isEqualTo(1);
        assertThat(schema.at("/properties/selections/items/additionalProperties").asBoolean()).isFalse();
        assertThat(schema.toString()).doesNotContain("PRIVATE", "어제", "오늘", "latitude", "sourceUrl", "evidenceIds", "optionId", "focus");
        for (var code : codes) {
            String expanded = contract.expand(select(code.asText()), json);
            var rank = validate(expanded, input).get(0);
            assertThat(rank.explanation()).isNotNull();
            assertThat(json.readTree(expanded).path("selections").get(0).size()).isEqualTo(4);
        }
    }

    @Test void yesterdayProteinSelectorRestoresAllFourFactsAndPreservesSeparateDayArithmeticAndCautions() throws Exception {
        var input = input();
        String expanded = MenuSelectionContract.create(input).expand(select("M0_R_PREVIOUS_DAY_PROTEIN_PLAN"), json);
        var row = json.readTree(expanded).path("selections").get(0);
        assertThat(row.path("focus").asText()).isEqualTo("PROTEIN");
        assertThat(row.path("evidenceIds")).extracting(JsonNode::asText)
                .containsExactly("C_COMPOSITION", "C_PREVIOUS_DAY", "C_PROTEIN_PLAN", "M0_PROTEIN");
        var explanation = validate(expanded, input).get(0).explanation();
        assertThat(explanation.type()).isEqualTo("PREVIOUS_DAY_PROTEIN_PLAN");
        assertThat(explanation.summary()).contains("어제와 오늘").doesNotContain("kcal", "35", "50");
        assertThat(explanation.details()).anyMatch(value -> value.contains("35 g") && value.contains("어제"))
                .anyMatch(value -> value.contains("20 g에서 50 g"))
                .anyMatch(value -> value.contains("어제") && value.contains("45분") && value.contains("280 kcal"));
        assertThat(explanation.tradeoffs()).anyMatch(value -> value.contains("오늘 섭취량에 더하거나 보충해야 할 양으로 계산하지"));
    }

    @Test void limitedSelectorsExistOnlyForOptionsWithoutARecomputedRelationshipAndNeverInventNutrition() throws Exception {
        var input = input(); var contract = MenuSelectionContract.create(input);
        var codes = json.readTree(contract.schema(json)).at("/properties/selections/items/properties/selectionId/enum");
        assertThat(codes).extracting(JsonNode::asText).doesNotContain("M0_R_INFORMATION_LIMITED", "M1_R_INFORMATION_LIMITED");
        assertClosed(() -> contract.expand(select("M0_R_INFORMATION_LIMITED"), json), DiningAiDiagnostics.Reason.RATIONALE_REFERENCE);
        String expanded = contract.expand(select("M2_R_INFORMATION_LIMITED"), json);
        var row = json.readTree(expanded).path("selections").get(0);
        assertThat(row.path("rationaleId").isNull()).isTrue();
        assertThat(row.path("focus").asText()).isEqualTo("MENU_NAME");
        assertThat(row.path("evidenceIds")).extracting(JsonNode::asText).containsExactly("C_GOAL", "M2_NAME");
        var rank = validate(expanded, input).get(0);
        assertThat(rank.explanation().type()).isEqualTo("INFORMATION_LIMITED");
        assertThat(rank.comparisonBasis()).isEqualTo("MENU_NAME");
        assertThat(input.menus().get(2).calories()).isNull();
        assertThat(input.menus().get(2).protein()).isNull();
    }

    @Test void emptySelectionsRemainAValidOutcomeAndSelectionOrderIsTheModelsOrder() throws Exception {
        var input = input(); var contract = MenuSelectionContract.create(input);
        assertThat(validate(contract.expand("{\"selections\":[]}", json), input)).isEmpty();
        String output = "{\"selections\":[{\"selectionId\":\"M1_R_PREVIOUS_DAY_VARIETY\"},"
                + "{\"selectionId\":\"M0_R_PREVIOUS_DAY_PROTEIN_PLAN\"}]}";
        assertThat(validate(contract.expand(output, json), input)).extracting(value -> value.explanation().type())
                .containsExactly("PREVIOUS_DAY_VARIETY", "PREVIOUS_DAY_PROTEIN_PLAN");
    }

    @Test void malformedEnvelopesExtraFieldsDuplicateKeysAndForeignOrDuplicateOptionsStillFailClosed() {
        var contract = MenuSelectionContract.create(input());
        for (var output : List.of(
                "{\"selections\":[],\"extra\":\"PRIVATE_EXTRA\"}",
                "{\"selections\":[{\"selectionId\":null}]}",
                "{\"selections\":[{\"selectionId\":\"M0_R_PREVIOUS_DAY_PROTEIN_PLAN\",\"optionId\":\"M1\"}]}",
                "{\"selections\":[{\"optionId\":\"M0\",\"focus\":\"CALORIES\",\"evidenceIds\":[],\"rationaleId\":null}]}"))
            assertClosed(() -> contract.expand(output, json), DiningAiDiagnostics.Reason.RESPONSE_SHAPE);
        for (var output : List.of(
                "{\"selections\":[],\"selections\":[]}",
                "{\"selections\":[{\"selectionId\":\"M0_R_PREVIOUS_DAY_PROTEIN_PLAN\",\"selectionId\":\"M1_R_PREVIOUS_DAY_VARIETY\"}]}",
                "{\"selections\":[]}{}", "PRIVATE_NOT_JSON"))
            assertClosed(() -> contract.expand(output, json), DiningAiDiagnostics.Reason.RESPONSE_FORMAT);
        assertClosed(() -> contract.expand(select("M99_R_PREVIOUS_DAY_PROTEIN_PLAN"), json), DiningAiDiagnostics.Reason.RATIONALE_REFERENCE);
        assertClosed(() -> contract.expand("{\"selections\":[{\"selectionId\":\"M0_R_PREVIOUS_DAY_PROTEIN_PLAN\"},"
                + "{\"selectionId\":\"M0_R_ACTIVITY_CALORIE_PLAN\"}]}", json), DiningAiDiagnostics.Reason.OPTION_REFERENCE);
        assertClosed(() -> contract.expand("{\"selections\":[{},{},{},{}]}", json), DiningAiDiagnostics.Reason.SELECTION_COUNT);
    }

    @Test void forgedStaleReorderedOrUnownedInputSnapshotsAreRejectedBeforeAnySelectorCanBeIssued() {
        var original = input();
        var reversed = new ArrayList<>(original.rationaleChoices()); Collections.reverse(reversed);
        var forged = new ArrayList<>(original.rationaleChoices()); var first = forged.get(0);
        forged.set(0, new RationaleChoice(first.rationaleId(), first.optionId(), first.type(), List.of("C_GOAL", "M0_NAME"), null));
        for (var choices : List.of(List.<RationaleChoice>of(), reversed, forged)) {
            var changed = new MenuComparisonInput(original.savedDailyCalorieGoal(), original.today(), original.recent(),
                    original.menus(), original.evidence(), original.recordContext(), original.weightGoalDirection(), choices);
            assertInvalidInput(changed);
        }
        var evidence = new ArrayList<>(original.evidence());
        evidence.add(new Evidence("M0_PRIVATE_FOREIGN", "M1", "PRIVATE_INPUT"));
        assertInvalidInput(new MenuComparisonInput(original.savedDailyCalorieGoal(), original.today(), original.recent(),
                original.menus(), evidence, original.recordContext(), original.weightGoalDirection(), original.rationaleChoices()));
        evidence = new ArrayList<>(original.evidence()); evidence.add(evidence.get(0));
        assertInvalidInput(new MenuComparisonInput(original.savedDailyCalorieGoal(), original.today(), original.recent(),
                original.menus(), evidence, original.recordContext(), original.weightGoalDirection(), original.rationaleChoices()));
    }

    @Test void ordinaryManualComparisonUsesCompactSelectionsWithoutAddingTheConsentedRecordContext() throws Exception {
        var menu = entries().get(0); String ref = OfficialMenuCatalog.comparisonRef(menu);
        var input = MenuComparisonService.input(List.of(ref), Map.of(ref, menu), MenuComparisonServiceTest.context(true, 4, "READY"));
        assertThat(input.recordContext()).isNull();
        assertThat(input.rationaleChoices()).extracting(RationaleChoice::type).containsExactly("CALORIE_PLAN_FIT");
        String output = MenuSelectionContract.create(input).expand(select("M0_R_CALORIE_PLAN_FIT"), json);
        var rank = MenuComparisonService.validate(output, input, List.of(ref), Map.of(ref, menu), json).get(0);
        assertThat(rank.explanation().type()).isEqualTo("CALORIE_PLAN_FIT");
        assertThat(rank.explanation().details()).noneMatch(value -> value.contains("어제") || value.contains("운동"));
        assertThat(json.writeValueAsString(input)).doesNotContain("recordContext", "memberId", "latitude", "PRIVATE");
    }

    private List<com.example.myserver.dto.places.MenuComparisonResponse.Ranking> validate(String output, MenuComparisonInput input) throws Exception {
        var entries = entries(); var refs = entries.stream().map(OfficialMenuCatalog::comparisonRef).toList();
        var resolved = new LinkedHashMap<String, Entry>();
        for (int index = 0; index < entries.size(); index++) resolved.put(refs.get(index), entries.get(index));
        return MenuComparisonService.validate(output, input, refs, resolved, json);
    }

    private static String select(String code) { return "{\"selections\":[{\"selectionId\":\"" + code + "\"}]}"; }

    private static MenuComparisonInput input() {
        var evidence = new ArrayList<Evidence>();
        for (var context : List.of("C_GOAL", "C_TODAY", "C_COMPOSITION", "C_FOODS", "C_EXERCISES", "C_PREVIOUS_DAY"))
            evidence.add(new Evidence(context, "", "검증용 합성 관찰"));
        var entries = entries(); var menus = new ArrayList<Menu>();
        for (int index = 0; index < entries.size(); index++) {
            String id = "M" + index; var entry = entries.get(index); boolean numeric = index == 0;
            menus.add(new Menu(id, entry.name(), entry.portion(), entry.calories(), entry.carbohydrate(), entry.protein(), entry.fat(),
                    numeric ? "NUTRITION_AVAILABLE" : "NAME_ONLY"));
            evidence.add(new Evidence(id + "_NAME", id, "검증용 확인 메뉴명"));
            if (numeric) for (var suffix : List.of("PORTION", "CALORIES", "PROTEIN", "MACROS"))
                evidence.add(new Evidence(id + "_" + suffix, id, "검증용 공개 수치"));
        }
        var previous = new PreviousDayContext(true, 1, 650L, new BigDecimal("75"), new BigDecimal("35"), new BigDecimal("23"),
                true, 1, 45L, 280L, List.of(new FoodObservation(1, "DINNER", "어제 확인 음식")), false,
                List.of(new ExerciseObservation(1, "합성 어제 운동", 45, 280, "CARDIO")), false);
        var context = new DiningRecordContext(new DailyTargets("SAVED_GOAL_50_20_30", 2000, new BigDecimal("250"), new BigDecimal("100"), new BigDecimal("66.7")),
                List.of(new FoodObservation(0, "LUNCH", "어제 확인 음식")), 1, false,
                List.of(new ExerciseObservation(0, "합성 오늘 운동", 30, 150, "CARDIO")), 1, false, List.of(), previous);
        return MenuRecommendationRationales.enrich(new MenuComparisonInput(2000,
                new RecordSummary(true, 1, 700L, new BigDecimal("80"), new BigDecimal("20"), new BigDecimal("20")),
                new RecentSummary(7, 0, null, null, null, null), menus, evidence, context, "LOSE"));
    }

    private static List<Entry> entries() {
        var day = LocalDate.of(2026, 10, 4);
        return List.of(MenuComparisonServiceTest.menu("numeric", "합성 표준 메뉴", "1 portion", "KNOWN", false),
                new Entry("own-branch", "names", "다른 확인 메뉴", null, "https://menus.example.com/names", day, day.plusDays(7),
                        null, null, null, null, "UNKNOWN", null, false),
                new Entry("own-branch", "same", "어제 확인 음식", null, "https://menus.example.com/same", day, day.plusDays(7),
                        null, null, null, null, "UNKNOWN", null, false));
    }

    private static void assertInvalidInput(MenuComparisonInput input) {
        assertThatThrownBy(() -> MenuSelectionContract.create(input)).isInstanceOfSatisfying(DiningAiDiagnostics.Failure.class,
                failure -> assertThat(failure.reason).isEqualTo(DiningAiDiagnostics.Reason.INVALID_INPUT))
                .hasMessage("Menu comparison unavailable").hasNoCause();
    }
    private static void assertClosed(Throwing action, DiningAiDiagnostics.Reason expected) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(DiningAiDiagnostics.ValidationFailure.class,
                failure -> assertThat(failure.reason).isEqualTo(expected)).hasMessage("Unverified menu comparison").hasNoCause();
    }
    @FunctionalInterface private interface Throwing { void run() throws Exception; }
}
