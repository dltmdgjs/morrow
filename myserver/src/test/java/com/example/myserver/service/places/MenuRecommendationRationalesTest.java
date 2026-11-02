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
        assertThat(a.summary()).contains("20 g", "30 g", "50 g", "100 g", "단백질을 보탤 수 있는");
        assertThat(b.summary()).contains("55 g", "85 g").isNotEqualTo(a.summary());
        assertThat(a.summary()).doesNotContain("부족증", "필수", "회복", "허용");
        assertThat(a.tradeoffs()).anyMatch(value -> value.contains("섭취 가능량") && value.contains("뜻하지는 않아요"));
    }

    @Test void changedGoalChangesCalorieRelationWithoutGoalDivisionOrLowestCalorieScoring() {
        var original = input(true, "20", 700L, false, true, "30", "500");
        var lower = MenuRecommendationRationales.enrich(new MenuComparisonInput(1000, original.today(), original.recent(),
                original.menus(), original.evidence(), original.recordContext(), original.weightGoalDirection()));
        assertThat(original.rationaleChoices()).anyMatch(value -> value.type().equals("CALORIE_PLAN_FIT"));
        assertThat(lower.rationaleChoices()).noneMatch(value -> value.type().equals("CALORIE_PLAN_FIT"));
        assertThat(render(original, "CALORIE_PLAN_FIT", "CALORIES").summary()).contains("1200 kcal", "2000 kcal", "하루 목표를 넘지 않는");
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
        assertThat(result.summary()).contains("‘합성 운동’ 30분", "예상 소모량은 약 150 kcal", "섭취 목표를 늘리기보다는",
                "합성 메뉴’ 메뉴를", "20 g에서 50 g", "하루 목표 100 g");
        assertThat(result.tradeoffs()).anyMatch(value -> value.contains("소모량은 섭취 목표에 더하지 않았"));
        assertThat(result.summary()).doesNotContain("5000", "회복", "근육", "운동 후 꼭", "계획 목표", "공개 단백질");
        assertThat(active.rationaleChoices()).filteredOn(value -> value.type().equals("ACTIVITY_PROTEIN_PLAN"))
                .singleElement().satisfies(value -> assertThat(value.requiredEvidenceIds()).hasSize(4).contains("C_EXERCISES"));
        assertThat(input(false, null, null, true, true, "30", "500").rationaleChoices()).isEmpty();
        assertThat(input(true, "100", 1900L, true, true, "30", "500").rationaleChoices())
                .noneMatch(value -> value.type().contains("PROTEIN") || value.type().contains("CALORIE"));
    }

    @Test void exerciseCalorieRelationUsesRecordedBurnWithoutIncreasingTheSavedGoal() {
        var active = input(true, "20", 700L, true, true, "30", "500");
        var result = render(active, "ACTIVITY_CALORIE_PLAN", "CALORIES");
        assertThat(result.summary()).contains("‘합성 운동’ 30분", "약 150 kcal", "운동 소모량을 섭취 목표에 더하지 않고",
                "열량 500 kcal", "700 kcal에서 1200 kcal", "목표는 2000 kcal");
        assertThat(result.summary()).doesNotContain("2150", "1350", "추가로 먹어도", "운동 후 꼭", "공개 열량");
        assertThat(active.rationaleChoices()).filteredOn(value -> value.type().equals("ACTIVITY_CALORIE_PLAN"))
                .singleElement().satisfies(value -> assertThat(value.requiredEvidenceIds())
                        .containsExactly("C_TODAY", "C_GOAL", "M0_CALORIES", "C_EXERCISES"));
        var calorieOnly = input(true, null, 700L, true, true, null, "500");
        assertThat(calorieOnly.rationaleChoices()).anyMatch(value -> value.type().equals("ACTIVITY_CALORIE_PLAN"));
        assertThat(render(calorieOnly, "ACTIVITY_CALORIE_PLAN", "CALORIES").summary()).contains("1200 kcal");
    }

    @Test void differentExerciseNameDurationAndRecordedBurnChangeTheConcreteExplanation() {
        var original = input(true, "20", 700L, true, true, "30", "500");
        var changed = withExercises(original, List.of(new ExerciseObservation(0, "스트레칭", 12, 32, "FLEXIBILITY")), true);
        var first = render(original, "ACTIVITY_PROTEIN_PLAN", "PROTEIN");
        var next = render(changed, "ACTIVITY_PROTEIN_PLAN", "PROTEIN");
        assertThat(next.summary()).contains("‘스트레칭’ 12분", "약 32 kcal", "20 g에서 50 g")
                .doesNotContain("합성 운동", "150 kcal").isNotEqualTo(first.summary());
        assertThat(next.summary()).doesNotContain("근력", "유산소", "회복", "필요량", "근육");
    }

    @Test void unrecordedBurnIsNotZeroAndRecordedZeroIsNotAnEstimate() {
        var original = input(true, "20", 700L, true, true, "30", "500");
        var missing = withExercises(original, List.of(new ExerciseObservation(0, "걷기", 10, null, null)), true);
        var negative = withExercises(original, List.of(new ExerciseObservation(0, "걷기", 10, -5, null)), true);
        var zero = withExercises(original, List.of(new ExerciseObservation(0, "걷기", 10, 0, null)), true);
        for (var input : List.of(missing, negative)) {
            var summary = render(input, "ACTIVITY_CALORIE_PLAN", "CALORIES").summary();
            assertThat(summary).contains("‘걷기’ 10분", "소모 칼로리는 기록되지 않았어요", "1200 kcal")
                    .doesNotContain("약 0", "0 kcal로", "-5 kcal");
        }
        assertThat(render(zero, "ACTIVITY_PROTEIN_PLAN", "PROTEIN").summary())
                .contains("소모량은 0 kcal로 기록돼 있어요").doesNotContain("약 0", "기록되지 않았");
    }

    @Test void onlyTheFirstValidTodayExerciseInTheExposedFourCanGroundTheExplanation() {
        var original = input(true, "20", 700L, true, true, "30", "500");
        var records = new ArrayList<ExerciseObservation>();
        records.add(null);
        records.add(new ExerciseObservation(2, "어제 운동", 60, 400, null));
        records.add(new ExerciseObservation(0, "\n\u200B ", 30, 200, null));
        records.add(new ExerciseObservation(0, "이름만 있는 운동", 0, 50, null));
        records.add(new ExerciseObservation(0, "시간 없는 운동", null, 50, null));
        records.add(new ExerciseObservation(0, " \n첫\t운동\u200B ", 15, 70, null));
        for (int i = 2; i <= 5; i++) records.add(new ExerciseObservation(0, "다른 운동 " + i, 30 * i, 100 * i, null));
        var input = withExercises(original, records, true);
        var explanation = render(input, "ACTIVITY_PROTEIN_PLAN", "PROTEIN");
        assertThat(explanation.summary()).contains("‘첫 운동’ 15분", "약 70 kcal")
                .doesNotContain("어제 운동", "다른 운동", "150분", "670 kcal");
        assertThat(explanation.tradeoffs()).anyMatch(value -> value.contains("중 한 건"));
        var oldOnly = withExercises(original, List.of(new ExerciseObservation(1, "이전 운동", 30, 150, null)), true);
        assertThat(oldOnly.rationaleChoices()).noneMatch(value -> value.type().startsWith("ACTIVITY_"));
        assertThat(render(oldOnly, "PROTEIN_PLAN_PROGRESS", "PROTEIN").summary()).doesNotContain("이전 운동");
    }

    @Test void activityRelationRequiresMatchingSuppliedEvidenceAndTheCorrectFocus() {
        var original = input(true, "20", 700L, true, true, "30", "500");
        var noEvidence = withExercises(original, original.recordContext().exerciseRecords(), false);
        assertThat(noEvidence.rationaleChoices()).noneMatch(value -> value.type().startsWith("ACTIVITY_"));
        var choice = original.rationaleChoices().stream().filter(value -> value.type().equals("ACTIVITY_CALORIE_PLAN")).findFirst().orElseThrow();
        assertThatThrownBy(() -> MenuRecommendationRationales.validateAndRender(original, "M0", "CALORIES", choice.rationaleId(),
                Set.of("C_TODAY", "C_GOAL", "M0_CALORIES"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MenuRecommendationRationales.validateAndRender(original, "M0", "PROTEIN", choice.rationaleId(),
                Set.copyOf(choice.requiredEvidenceIds()))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> MenuRecommendationRationales.validateAndRender(original, "M0", "CALORIES", "M1_R_ACTIVITY_CALORIE_PLAN",
                Set.copyOf(choice.requiredEvidenceIds()))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void untrustedNamesAreBoundedAndCannotBreakKoreanMenuParticlesOrSummaryLimits() {
        var original = input(true, "20", 700L, true, true, "30", "500");
        var active = withExercises(original, List.of(new ExerciseObservation(0, "운동".repeat(100), Integer.MAX_VALUE, Integer.MAX_VALUE, null)), true);
        var menu = active.menus().get(0);
        var longMenu = new Menu(menu.optionId(), "닭".repeat(100), menu.portion(), menu.calories(), menu.carbohydrate(), menu.protein(),
                menu.fat(), menu.comparisonMode(), menu.menuScope());
        var bounded = MenuRecommendationRationales.enrich(new MenuComparisonInput(active.savedDailyCalorieGoal(), active.today(), active.recent(),
                List.of(longMenu), active.evidence(), active.recordContext(), active.weightGoalDirection()));
        var summary = render(bounded, "ACTIVITY_PROTEIN_PLAN", "PROTEIN").summary();
        assertThat(summary).contains("…’ 메뉴를", "2147483647분", "약 2147483647 kcal").hasSizeLessThanOrEqualTo(500);
        assertThat(render(original, "ACTIVITY_PROTEIN_PLAN", "PROTEIN").summary()).contains("‘합성 메뉴’ 메뉴를").doesNotContain("‘합성 메뉴’를");
    }

    @Test void nameOnlyAlternativeMakesNoIngredientNutritionOrWholeHistoryClaim() {
        var nameOnly = input(true, "20", 700L, false, false, null, null);
        var relation = render(nameOnly, "NAME_VARIETY", "MENU_VARIETY");
        assertThat(relation.summary()).contains("기록에 있는 ‘합성 기록 음식’", "이름이 다른 ‘합성 메뉴’", "대안");
        assertThat(relation.summary()).doesNotContain("단백질", "재료", "최근 먹지", "균형 잡힌", "채소");
        assertThat(relation.tradeoffs()).anyMatch(value -> value.contains("재료나 영양 구성이 다른지는 확인되지 않았어요"));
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
        assertThat(limited.explanation().summary()).contains("구체적인 근거는 부족");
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

    private static MenuComparisonInput withExercises(MenuComparisonInput source, List<ExerciseObservation> exercises, boolean includeEvidence) {
        var original = source.recordContext();
        var context = new DiningRecordContext(original.targets(), original.foodRecords(), original.foodRecordCount(), original.foodDetailsTruncated(),
                exercises, exercises.size(), true, original.todayMealTotals());
        var evidence = new ArrayList<>(source.evidence());
        evidence.removeIf(value -> value.id().equals("C_EXERCISES"));
        if (includeEvidence) evidence.add(new Evidence("C_EXERCISES", "", "검증용 운동 관찰 자료"));
        return MenuRecommendationRationales.enrich(new MenuComparisonInput(source.savedDailyCalorieGoal(), source.today(), source.recent(),
                source.menus(), List.copyOf(evidence), context, source.weightGoalDirection()));
    }

    private static MenuComparisonInput input(boolean recorded, String protein, Long calories, boolean exercise,
            boolean portion, String menuProtein, String menuCalories) {
        var facts = new ArrayList<Evidence>();
        facts.add(new Evidence("C_GOAL", "", "저장 목표")); facts.add(new Evidence("C_TODAY", "", "오늘 기록"));
        if (recorded) {
            facts.add(new Evidence("C_COMPOSITION", "", "오늘 영양 기록")); facts.add(new Evidence("C_FOODS", "", "합성 기록 음식"));
        }
        if (exercise) facts.add(new Evidence("C_EXERCISES", "", "합성 운동 30분 (기록된 예상 소모량 150 kcal)"));
        facts.add(new Evidence("M0_NAME", "M0", "합성 메뉴"));
        if (portion) {
            facts.add(new Evidence("M0_PORTION", "M0", "1 portion"));
            if (menuProtein != null) facts.add(new Evidence("M0_PROTEIN", "M0", "공개 단백질"));
            if (menuCalories != null) facts.add(new Evidence("M0_CALORIES", "M0", "공개 열량"));
            facts.add(new Evidence("M0_MACROS", "M0", "공개 영양"));
        }
        var details = new DiningRecordContext(new DailyTargets("SAVED_GOAL_50_20_30", 2000, new BigDecimal("250"),
                new BigDecimal("100"), new BigDecimal("66.7")), recorded ? List.of(new FoodObservation(0, "LUNCH", "합성 기록 음식")) : List.of(),
                recorded ? 1 : 0, true, exercise ? List.of(new ExerciseObservation(0, "합성 운동", 30, 150, "CARDIO")) : List.of(),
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
