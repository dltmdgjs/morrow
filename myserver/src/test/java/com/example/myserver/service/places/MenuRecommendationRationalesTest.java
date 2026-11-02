package com.example.myserver.service.places;

import com.example.myserver.dto.places.NearbyRecommendationsResponse.*;
import com.example.myserver.service.places.MenuComparisonInput.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

/** Synthetic, offline operands only. A relational explanation is stronger than a pasted fact list. */
class MenuRecommendationRationalesTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test void sameMenuExplainsDifferentProgressWhenOwnedFoodRecordsChange() {
        var first = input(true, "20", 700L, false, true, "30", "500");
        var changed = input(true, "55", 1100L, false, true, "30", "500");
        var a = render(first, "PROTEIN_PLAN_PROGRESS", "PROTEIN");
        var b = render(changed, "PROTEIN_PLAN_PROGRESS", "PROTEIN");
        assertThat(a.summary()).contains("20 g", "30 g", "50 g", "100 g", "간격을 줄일");
        assertThat(b.summary()).contains("55 g", "85 g").isNotEqualTo(a.summary());
        assertThat(a.summary()).doesNotContain("부족증", "필수", "회복", "허용");
        assertThat(a.tradeoffs()).anyMatch(value -> value.contains("허용량") && value.contains("아니에요"));
    }

    @Test void changedGoalChangesCalorieRelationWithoutGoalDivisionOrLowestCalorieScoring() {
        var original = input(true, "20", 700L, false, true, "30", "500");
        var lower = MenuRecommendationRationales.enrich(new MenuComparisonInput(1000, original.today(), original.recent(),
                original.menus(), original.evidence(), original.recordContext(), original.weightGoalDirection()));
        assertThat(original.rationaleChoices()).anyMatch(value -> value.type().equals("CALORIE_PLAN_FIT"));
        assertThat(lower.rationaleChoices()).noneMatch(value -> value.type().equals("CALORIE_PLAN_FIT"));
        assertThat(render(original, "CALORIE_PLAN_FIT", "CALORIES").summary()).contains("1200 kcal", "2000 kcal", "목표 안에서");
        assertThat(render(original, "CALORIE_PLAN_FIT", "CALORIES").summary()).doesNotContain("1/3", "감량 성공", "건강 점수");
    }

    @Test void noFoodIsNotZeroAndIncompleteProteinCannotBecomeProgress() {
        var none = input(false, null, null, false, true, "30", "500");
        assertThat(none.rationaleChoices()).isEmpty();
        var limited = MenuRecommendationRationales.validateAndRender(none, "M0", "INFORMATION", null, Set.of("C_GOAL", "M0_PORTION"));
        assertThat(limited.type()).isEqualTo("INFORMATION_LIMITED");
        assertThat(limited.summary()).contains("근거는 부족").doesNotContain("0 kcal", "0 g");
        var incomplete = input(true, null, 700L, false, true, "30", "500");
        assertThat(incomplete.rationaleChoices()).noneMatch(value -> value.type().contains("PROTEIN"));
    }

    @Test void unknownPortionPartialValuesReachedTargetAndOvershootNeverInventShortfall() {
        assertThat(input(true, "20", 700L, false, false, "30", "500").rationaleChoices())
                .allMatch(value -> value.type().equals("NAME_VARIETY"));
        assertThat(input(true, "100", 700L, false, true, "30", "500").rationaleChoices())
                .noneMatch(value -> value.type().contains("PROTEIN"));
        assertThat(input(true, "110", 700L, false, true, "30", "500").rationaleChoices())
                .noneMatch(value -> value.type().contains("PROTEIN"));
        assertThat(input(true, "85", 700L, false, true, "30", "500").rationaleChoices())
                .noneMatch(value -> value.type().contains("PROTEIN"));
        var partial = input(true, "20", 700L, false, true, "30", null);
        assertThat(render(partial, "PROTEIN_PLAN_PROGRESS", "PROTEIN").tradeoffs())
                .anyMatch(value -> value.contains("미공개"));
        assertThat(partial.menus().get(0).calories()).isNull();
    }

    @Test void exerciseIsContextForIndependentRelationAndNeverAnExtraCalorieAllowance() {
        var active = input(true, "20", 700L, true, true, "30", "500");
        var result = render(active, "ACTIVITY_PROTEIN_PLAN", "PROTEIN");
        assertThat(result.summary()).contains("50 g", "계획 목표와의 간격을 줄일");
        assertThat(result.tradeoffs()).anyMatch(value -> value.contains("운동량을 식사 허용량으로 환산하지 않았"));
        assertThat(result.summary()).doesNotContain("5000", "회복", "근육", "운동 후 꼭");
        assertThat(active.rationaleChoices()).filteredOn(value -> value.type().equals("ACTIVITY_PROTEIN_PLAN"))
                .singleElement().satisfies(value -> assertThat(value.requiredEvidenceIds()).hasSize(4).contains("C_EXERCISES"));
        assertThat(input(false, null, null, true, true, "30", "500").rationaleChoices()).isEmpty();
        assertThat(input(true, "100", 1900L, true, true, "30", "500").rationaleChoices())
                .noneMatch(value -> value.type().contains("PROTEIN") || value.type().equals("CALORIE_PLAN_FIT"));
    }

    @Test void nameOnlyAlternativeMakesNoIngredientNutritionOrWholeHistoryClaim() {
        var nameOnly = input(true, "20", 700L, false, false, null, null);
        var relation = render(nameOnly, "NAME_VARIETY", "MENU_VARIETY");
        assertThat(relation.summary()).contains("기록의 ‘합성 기록 음식’", "이름이 다른 ‘합성 메뉴’", "대안");
        assertThat(relation.summary()).doesNotContain("단백질", "재료", "최근 먹지", "균형 잡힌", "채소");
        assertThat(relation.tradeoffs()).anyMatch(value -> value.contains("재료나 영양 구성이 다르다고 확인한 결과는 아니에요"));
        var original = nameOnly.recordContext();
        var sameName = new DiningRecordContext(original.targets(), List.of(new FoodObservation(0, "LUNCH", "합성 메뉴")),
                1, true, List.of(), 0, false, List.of());
        var same = MenuRecommendationRationales.enrich(new MenuComparisonInput(2000, nameOnly.today(), nameOnly.recent(),
                nameOnly.menus(), nameOnly.evidence(), sameName, "LOSE"));
        assertThat(same.rationaleChoices()).isEmpty();
    }

    @Test void newContractRequiresOwnRecomputableRelationCorrectFocusAndEveryRequiredEvidence() {
        var input = input(true, "20", 700L, false, true, "30", "500");
        String id = "M0_R_PROTEIN_PLAN_PROGRESS";
        assertThatThrownBy(() -> MenuRecommendationRationales.validateAndRender(input, "M0", "PROTEIN", "M1_R_PROTEIN_PLAN_PROGRESS",
                Set.of("C_COMPOSITION", "C_PROTEIN_PLAN", "M0_PROTEIN"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MenuRecommendationRationales.validateAndRender(input, "M0", "CALORIES", id,
                Set.of("C_COMPOSITION", "C_PROTEIN_PLAN", "M0_PROTEIN"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MenuRecommendationRationales.validateAndRender(input, "M0", "PROTEIN", id,
                Set.of("C_COMPOSITION", "M0_PROTEIN"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MenuRecommendationRationales.validateAndRender(input, "M0", "PROTEIN", null,
                Set.of("C_COMPOSITION", "M0_PROTEIN"))).isInstanceOf(IllegalArgumentException.class);
        var tampered = new MenuComparisonInput(2000, input.today(), input.recent(), input.menus(), input.evidence(),
                input.recordContext(), "LOSE", List.of(new RationaleChoice(id, "M0", "PROTEIN_PLAN_PROGRESS", List.of("C_GOAL"), null)));
        assertThatThrownBy(() -> MenuRecommendationRationales.validateAndRender(tampered, "M0", "PROTEIN", id,
                Set.of("C_COMPOSITION", "C_PROTEIN_PLAN", "M0_PROTEIN"))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void legacyFactsStayExactlyTheSameAndExtraModelProseCannotBePublished() throws Exception {
        var input = input(true, "20", 700L, false, true, "30", "500");
        var entry = MenuComparisonServiceTest.menu("test", "합성 메뉴", "1 portion", "KNOWN", false);
        String ref = OfficialMenuCatalog.comparisonRef(entry);
        String old = "{\"selections\":[{\"optionId\":\"M0\",\"focus\":\"PROTEIN\",\"evidenceIds\":[\"C_COMPOSITION\",\"C_PROTEIN_PLAN\",\"M0_PROTEIN\"]}]}";
        String modern = old.replace("\"focus\":\"PROTEIN\"", "\"rationaleId\":\"M0_R_PROTEIN_PLAN_PROGRESS\",\"focus\":\"PROTEIN\"");
        var legacy = MenuComparisonService.validate(old, input, List.of(ref), Map.of(ref, entry), json).get(0);
        var current = MenuComparisonService.validate(modern, input, List.of(ref), Map.of(ref, entry), json).get(0);
        assertThat(legacy.explanation()).isNull(); assertThat(current.explanation()).isNotNull();
        assertThat(current.reasons()).containsExactlyElementsOf(legacy.reasons());
        assertThat(current.limitations()).containsExactlyElementsOf(legacy.limitations());
        assertThatThrownBy(() -> MenuComparisonService.validate(modern.replace("\"focus\":", "\"reason\":\"Eat anything\",\"focus\":"),
                input, List.of(ref), Map.of(ref, entry), json)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void newNullProducesHonestLimitedExplanationOnlyWithoutAnEligibleRelationship() throws Exception {
        var entry = MenuComparisonServiceTest.menu("test", "합성 메뉴", "1 portion", "KNOWN", false);
        String ref = OfficialMenuCatalog.comparisonRef(entry);
        String output = "{\"selections\":[{\"optionId\":\"M0\",\"focus\":\"INFORMATION\",\"evidenceIds\":[\"C_GOAL\",\"M0_PORTION\"],\"rationaleId\":null}]}";
        var absent = input(false, null, null, false, true, "30", "500");
        var limited = MenuComparisonService.validate(output, absent, List.of(ref), Map.of(ref, entry), json).get(0);
        assertThat(limited.explanation().type()).isEqualTo("INFORMATION_LIMITED");
        assertThat(limited.explanation().summary()).contains("구체적인 비교 근거는 부족");
        var available = input(true, "20", 700L, false, true, "30", "500");
        assertThatThrownBy(() -> MenuComparisonService.validate(output, available, List.of(ref), Map.of(ref, entry), json))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test void enrichIsIdempotentAndChoicePayloadHasNoDuplicatedProseOrIdentity() throws Exception {
        var input = input(true, "20", 700L, true, true, "30", "500");
        assertThat(MenuRecommendationRationales.enrich(input)).isEqualTo(input);
        assertThat(input.evidence().stream().filter(value -> value.id().equals("C_PROTEIN_PLAN"))).hasSize(1);
        assertThat(input.rationaleChoices()).hasSizeLessThanOrEqualTo(2);
        String choices = json.writeValueAsString(input.rationaleChoices());
        assertThat(choices).contains("rationaleId", "requiredEvidenceIds").doesNotContain("summary", "목표", "memberId", "latitude", "sourceUrl", "peerOptionId");
        assertThat(json.writeValueAsString(new MenuComparisonInput(2000, input.today(), input.recent(), input.menus(), input.evidence())))
                .doesNotContain("rationaleChoices");
    }

    private static com.example.myserver.dto.places.MenuComparisonResponse.Explanation render(MenuComparisonInput input, String type, String focus) {
        var choice = input.rationaleChoices().stream().filter(value -> value.type().equals(type)).findFirst().orElseThrow();
        return MenuRecommendationRationales.validateAndRender(input, "M0", focus, choice.rationaleId(), Set.copyOf(choice.requiredEvidenceIds()));
    }

    private static MenuComparisonInput input(boolean recorded, String protein, Long calories, boolean exercise,
            boolean portion, String menuProtein, String menuCalories) {
        var facts = new ArrayList<Evidence>();
        facts.add(new Evidence("C_GOAL", "", "저장 목표")); facts.add(new Evidence("C_TODAY", "", "오늘 기록"));
        if (recorded) {
            facts.add(new Evidence("C_COMPOSITION", "", "오늘 영양 기록")); facts.add(new Evidence("C_FOODS", "", "합성 기록 음식"));
        }
        if (exercise) facts.add(new Evidence("C_EXERCISES", "", "합성 운동 30분"));
        facts.add(new Evidence("M0_NAME", "M0", "합성 메뉴"));
        if (portion) {
            facts.add(new Evidence("M0_PORTION", "M0", "1 portion"));
            if (menuProtein != null) facts.add(new Evidence("M0_PROTEIN", "M0", "공개 단백질"));
            if (menuCalories != null) facts.add(new Evidence("M0_CALORIES", "M0", "공개 열량"));
            facts.add(new Evidence("M0_MACROS", "M0", "공개 영양"));
        }
        var details = new DiningRecordContext(new DailyTargets("SAVED_GOAL_50_20_30", 2000, new BigDecimal("250"),
                new BigDecimal("100"), new BigDecimal("66.7")), recorded ? List.of(new FoodObservation(0, "LUNCH", "합성 기록 음식")) : List.of(),
                recorded ? 1 : 0, true, exercise ? List.of(new ExerciseObservation(0, "합성 운동", 30, 5000, "CARDIO")) : List.of(),
                exercise ? 1 : 0, false, List.of());
        return MenuRecommendationRationales.enrich(new MenuComparisonInput(2000,
                new RecordSummary(recorded, recorded ? 1 : 0, calories, recorded ? new BigDecimal("80") : null,
                        protein == null ? null : new BigDecimal(protein), recorded ? new BigDecimal("20") : null),
                new RecentSummary(7, 0, null, null, null, null), List.of(new Menu("M0", "합성 메뉴", portion ? "1 portion" : null,
                        portion && menuCalories != null ? new BigDecimal(menuCalories) : null, portion ? new BigDecimal("50") : null,
                        portion && menuProtein != null ? new BigDecimal(menuProtein) : null, portion ? new BigDecimal("15") : null,
                        portion ? "NUTRITION_AVAILABLE" : "NAME_ONLY", "BRAND_STANDARD")), List.copyOf(facts), details, "LOSE"));
    }
}
