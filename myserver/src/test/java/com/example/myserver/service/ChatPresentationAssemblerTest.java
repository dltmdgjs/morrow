package com.example.myserver.service;

import com.example.myserver.domain.food.FoodUnit;
import com.example.myserver.dto.ai.AiHealthContext;
import com.example.myserver.dto.chat.ChatPresentationResponse;
import com.example.myserver.dto.chat.tool.AiChatToolDateRangeRequest;
import com.example.myserver.dto.chat.tool.DailyRecordToolResult;
import com.example.myserver.dto.chat.tool.ExerciseRecordsToolResult;
import com.example.myserver.dto.chat.tool.FoodRecordsToolResult;
import com.example.myserver.dto.chat.tool.HealthSummaryToolResult;
import com.example.myserver.dto.food.FoodMasterSearchResponse;
import com.example.myserver.dto.health.HealthSummaryResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;

class ChatPresentationAssemblerTest {
    private static final LocalDate DAY = LocalDate.of(2026, 10, 9);
    private final ObjectMapper mapper = JsonMapper.builder().findAndAddModules().build();
    private final FoodMasterService foods = mock(FoodMasterService.class);
    private final AiHealthDataToolService healthData = mock(AiHealthDataToolService.class);
    private ChatPresentationAssembler assembler;

    @BeforeEach
    void setup() { assembler = new ChatPresentationAssembler(mapper, foods, healthData); }

    @Test
    void profileOrUnsupportedToolAloneNeverDisclosesPersonalPresentation() throws Exception {
        var attempt = assembler.newAttempt(7L, context(true, 2_000));
        assertThat(attempt.presentation()).isNull();
        attempt.accept("searchHealthKnowledge", json(daily(DAY, 1, 500, 20, 1, 100)));
        assertThat(attempt.presentation()).isNull();
        verifyNoInteractions(foods, healthData);
    }

    @Test
    void dailyEmptyRecordsAreUnknownNotZeroAndPlanGoalsMatchHome() throws Exception {
        var attempt = assembler.newAttempt(7L, context(true, 2_000));
        attempt.accept("getDailyRecord", json(daily(DAY, 0, 0, 0, 0, 0)));
        var block = attempt.presentation().blocks().get(0);
        assertThat(block.startDate()).isEqualTo(DAY.toString());
        assertThat(block.endDate()).isEqualTo(DAY.toString());
        assertThat(block.consumed()).isEqualTo(new ChatPresentationResponse.Nutrition(null, null, null, null));
        assertThat(block.targets()).isEqualTo(new ChatPresentationResponse.Nutrition(2000d, 250d, 100d, 66.7d));
    }

    @Test
    void explicitZeroFoodRecordKeepsZeroRatherThanTreatingItAsMissing() throws Exception {
        var attempt = assembler.newAttempt(7L, context(true, 2_000));
        attempt.accept("getDailyRecord", json(daily(DAY, 1, 0, 0, 0, 0)));
        assertThat(attempt.presentation().blocks().get(0).consumed().calories()).isZero();
    }

    @Test
    void unfinishedProfileDoesNotInventTargets() throws Exception {
        var attempt = assembler.newAttempt(7L, context(false, 2_000));
        attempt.accept("getDailyRecord", json(daily(DAY, 1, 500, 20, 0, 0)));
        assertThat(attempt.presentation().blocks().get(0).targets()).isNull();
    }

    @Test
    void periodIncludesMissingDatesAndSumsActualFoodAndExerciseRecords() throws Exception {
        var attempt = assembler.newAttempt(7L, context(true, 2_000));
        attempt.accept("getFoodRecords", json(new FoodRecordsToolResult(DAY.minusDays(2), DAY, 2, 2, false,
                List.of(food(DAY.minusDays(2), 300, "20", "10", "5"), food(DAY.minusDays(2), 200, "30", "5", "7")))));
        attempt.accept("getExerciseRecords", json(new ExerciseRecordsToolResult(DAY.minusDays(2), DAY, 1, 1, false,
                List.of(new ExerciseRecordsToolResult.ExerciseFact(DAY, "걷기", 30, 100)))));
        var points = attempt.presentation().blocks().get(0).points();
        assertThat(points).hasSize(3);
        assertThat(points.get(0).consumedCalories()).isEqualTo(500d);
        assertThat(points.get(0).carbohydrate()).isEqualTo(50d);
        assertThat(points.get(1).foodRecorded()).isFalse();
        assertThat(points.get(1).consumedCalories()).isNull();
        assertThat(points.get(1).burnedCalories()).isNull();
        assertThat(points.get(2).burnedCalories()).isEqualTo(100d);
        assertThat(points.get(2).exerciseRecorded()).isTrue();
    }

    @Test
    void partialMacroRecordsRemainUnknownInsteadOfPartialSumOrZero() throws Exception {
        var attempt = assembler.newAttempt(7L, context(true, 2_000));
        attempt.accept("getFoodRecords", json(new FoodRecordsToolResult(DAY, DAY, 2, 2, false,
                List.of(food(DAY, 300, null, "10", "5"), food(DAY, 200, "30", "5", "7")))));
        var nutrition = attempt.presentation().blocks().get(0).consumed();
        assertThat(nutrition.calories()).isEqualTo(500d);
        assertThat(nutrition.carbohydrate()).isNull();
        assertThat(nutrition.protein()).isEqualTo(15d);
    }

    @Test
    void truncatedRecordsAreNotMisrepresentedAsCompleteTotals() throws Exception {
        var attempt = assembler.newAttempt(7L, context(true, 2_000));
        attempt.accept("getFoodRecords", json(new FoodRecordsToolResult(DAY.minusDays(1), DAY, 201, 1, true,
                List.of(food(DAY, 300, "20", "10", "5")))));
        assertThat(attempt.presentation()).isNull();
    }

    @Test
    void historicalSummaryReadsExactMemberAndRangeNotCurrentRollingContext() throws Exception {
        LocalDate pastStart = DAY.minusMonths(2), pastEnd = pastStart.plusDays(2);
        var request = new AiChatToolDateRangeRequest(pastStart.toString(), pastEnd.toString());
        when(healthData.getFoodRecords(7L, request)).thenReturn(new FoodRecordsToolResult(pastStart, pastEnd, 1, 1, false,
                List.of(food(pastEnd, 700, "60", "40", "10"))));
        when(healthData.getExerciseRecords(7L, request)).thenReturn(new ExerciseRecordsToolResult(pastStart, pastEnd, 0, 0, false, List.of()));
        var attempt = assembler.newAttempt(7L, context(true, 2_000));
        String source = json(summary(pastStart, pastEnd));
        attempt.accept("getHealthSummary", source);
        attempt.accept("getHealthSummary", source);
        var trend = attempt.presentation().blocks().get(0);
        assertThat(trend.startDate()).isEqualTo(pastStart.toString());
        assertThat(trend.points().get(2).consumedCalories()).isEqualTo(700d);
        assertThat(trend.points().get(0).consumedCalories()).isNull();
        verify(healthData, times(1)).getFoodRecords(7L, request);
        verify(healthData, times(1)).getExerciseRecords(7L, request);
    }

    @Test
    void overlyLongSummaryDoesNotQueryOrCompressDatesIntoFalseValues() throws Exception {
        var attempt = assembler.newAttempt(7L, context(true, 2_000));
        attempt.accept("getHealthSummary", json(summary(DAY.minusDays(31), DAY)));
        assertThat(attempt.presentation()).isNull();
        verifyNoInteractions(healthData);
    }

    @Test
    void summaryLoadFailureKeepsTextFallbackInsteadOfEmptyDecorativeGraph() throws Exception {
        var attempt = assembler.newAttempt(7L, context(true, 2_000));
        when(healthData.getFoodRecords(any(), any())).thenThrow(new IllegalStateException("unavailable"));
        when(healthData.getExerciseRecords(any(), any())).thenThrow(new IllegalStateException("unavailable"));
        attempt.accept("getHealthSummary", json(summary(DAY.minusDays(2), DAY)));
        assertThat(attempt.presentation()).isNull();
    }

    @Test
    void full31DayFoodRangeLoadsCompanionExerciseOnceAndKeepsAllDatedPoints() throws Exception {
        LocalDate start = DAY.minusDays(30);
        var request = new AiChatToolDateRangeRequest(start.toString(), DAY.toString());
        when(healthData.getExerciseRecords(7L, request)).thenReturn(new ExerciseRecordsToolResult(start, DAY, 1, 1, false,
                List.of(new ExerciseRecordsToolResult.ExerciseFact(DAY, "달리기", 20, 200))));
        String foodResult = json(new FoodRecordsToolResult(start, DAY, 1, 1, false,
                List.of(food(DAY, 600, "50", "20", "10"))));
        var attempt = assembler.newAttempt(7L, context(true, 2_000));
        attempt.accept("getFoodRecords", foodResult);
        attempt.accept("getFoodRecords", foodResult);
        var points = attempt.presentation().blocks().get(0).points();
        assertThat(points).hasSize(31);
        assertThat(points.get(0).date()).isEqualTo(start.toString());
        assertThat(points.get(30).date()).isEqualTo(DAY.toString());
        assertThat(points.get(30).burnedCalories()).isEqualTo(200d);
        verify(healthData, times(1)).getExerciseRecords(7L, request);
    }

    @Test
    void failedCompanionReadKeepsFoodValuesAndUnknownExerciseRatherThanZero() throws Exception {
        when(healthData.getExerciseRecords(any(), any())).thenThrow(new IllegalStateException("unavailable"));
        var attempt = assembler.newAttempt(7L, context(true, 2_000));
        attempt.accept("getFoodRecords", json(new FoodRecordsToolResult(DAY.minusDays(1), DAY, 1, 1, false,
                List.of(food(DAY, 600, "50", "20", "10")))));
        var point = attempt.presentation().blocks().get(0).points().get(1);
        assertThat(point.consumedCalories()).isEqualTo(600d);
        assertThat(point.burnedCalories()).isNull();
        assertThat(point.exerciseRecorded()).isFalse();
    }

    @Test
    void mealNutritionCalculationMatchesTwoDecimalServerPreviewAndPortionConstraint() {
        when(foods.search("음식", 5)).thenReturn(List.of(new FoodMasterSearchResponse(27L, "검증된 음식", new BigDecimal("150"), FoodUnit.G,
                new BigDecimal("150"), new BigDecimal("101"), new BigDecimal("33"), BigDecimal.TEN, BigDecimal.ONE, true)));
        var attempt = assembler.newAttempt(7L, context(true, 2_000));
        attempt.searchMealCandidates("음식");
        assertThat(attempt.selectMeals(List.of(new ChatPresentationAssembler.MealSelection(27L, 1d, "분량 확인")))
                .get(0).nutrition().calories()).isEqualTo(0.67d);
        assertThat(attempt.selectMeals(List.of(new ChatPresentationAssembler.MealSelection(27L, 1.001d, "소수3자리")))).isEmpty();
        assertThat(attempt.selectMeals(List.of(new ChatPresentationAssembler.MealSelection(27L, 2_001d, "입력범위초과")))).isEmpty();
    }

    @Test
    void malformedAndOutOfRangeToolRowsAreIgnored() throws Exception {
        var attempt = assembler.newAttempt(7L, context(true, 2_000));
        attempt.accept("getDailyRecord", "not-json");
        attempt.accept("getFoodRecords", json(new FoodRecordsToolResult(DAY.minusDays(1), DAY, 1, 1, false,
                List.of(food(DAY.plusDays(1), 500, "40", "20", "10")))));
        assertThat(attempt.presentation()).isNull();
    }

    @Test
    void mealChoiceOnlyUsesOfferedCatalogIdsAndServingWeightScaledAgainstNutritionBasis() throws Exception {
        when(foods.search("햄버거", 5)).thenReturn(List.of(candidate(21L, FoodUnit.G, "250", "40")));
        var attempt = assembler.newAttempt(7L, context(true, 2_000));
        attempt.accept("getDailyRecord", json(daily(DAY, 1, 500, 20, 0, 0)));
        attempt.searchMealCandidates("햄버거");
        var selected = attempt.selectMeals(List.of(new ChatPresentationAssembler.MealSelection(999L, 100d, "unoffered"),
                new ChatPresentationAssembler.MealSelection(21L, null, "한 끼 <script>분량</script> 확인")));
        assertThat(selected).hasSize(1);
        assertThat(selected.get(0).amount()).isEqualTo(250d);
        assertThat(selected.get(0).unit()).isEqualTo("g");
        assertThat(selected.get(0).nutrition().calories()).isEqualTo(750d);
        assertThat(selected.get(0).nutrition().carbohydrate()).isEqualTo(100d);
        assertThat(selected.get(0).reason()).doesNotContain("<", ">", "\n");
        assertThat(attempt.presentation().blocks()).hasSize(2);
        verifyNoInteractions(healthData);
    }

    @Test
    void partialCatalogNutritionIsNotFilledWithZeroAndMlIsNotConvertedToGrams() {
        when(foods.search("두유", 5)).thenReturn(List.of(candidate(23L, FoodUnit.ML, "200", null)));
        var attempt = assembler.newAttempt(7L, context(true, 2_000));
        attempt.searchMealCandidates("두유");
        var selected = attempt.selectMeals(List.of(new ChatPresentationAssembler.MealSelection(23L, 150d, null)));
        assertThat(selected.get(0).unit()).isEqualTo("ml");
        assertThat(selected.get(0).nutrition().calories()).isEqualTo(450d);
        assertThat(selected.get(0).nutrition().carbohydrate()).isNull();
        assertThat(attempt.presentation()).isNull(); // A public catalog lookup alone is not a private-record read.
    }

    @Test
    void invalidDuplicateAndExcessiveMealPortionsAreDiscardedAndSearchIsBounded() {
        when(foods.search("음식", 5)).thenReturn(List.of(candidate(24L, FoodUnit.G, "100", "40")));
        var attempt = assembler.newAttempt(7L, context(true, 2_000));
        for (int i = 0; i < 5; i++) attempt.searchMealCandidates("음식");
        verify(foods, times(3)).search("음식", 5);
        assertThat(attempt.selectMeals(List.of(new ChatPresentationAssembler.MealSelection(24L, Double.NaN, "bad")))).isEmpty();
        assertThat(attempt.selectMeals(List.of(new ChatPresentationAssembler.MealSelection(24L, 2100d, "too much")))).isEmpty();
        assertThat(attempt.selectMeals(List.of(new ChatPresentationAssembler.MealSelection(24L, 100d, "first"),
                new ChatPresentationAssembler.MealSelection(24L, 100d, "duplicate")))).hasSize(1);
    }

    @Test
    void yesterdayAnalysisDoesNotBecomeTodaysMealDateOrIntake() throws Exception {
        when(foods.search("음식", 5)).thenReturn(List.of(candidate(31L, FoodUnit.G, "150", "40")));
        var attempt = assembler.newAttempt(7L, context(true, 2_000));
        attempt.accept("getDailyRecord", json(daily(DAY.minusDays(1), 1, 900, 50, 0, 0)));
        attempt.searchMealCandidates("음식");
        attempt.selectMeals(List.of(new ChatPresentationAssembler.MealSelection(31L, 150d, "오늘 다음 식사 후보")));
        var blocks = attempt.presentation().blocks();
        assertThat(blocks.get(0).startDate()).isEqualTo(DAY.minusDays(1).toString());
        assertThat(blocks.get(0).consumed().calories()).isEqualTo(900d);
        var meal = blocks.get(1);
        assertThat(meal.type()).isEqualTo("MEAL_OPTIONS");
        assertThat(meal.startDate()).isEqualTo(DAY.toString());
        assertThat(meal.endDate()).isEqualTo(DAY.toString());
        assertThat(meal.consumed()).isEqualTo(new ChatPresentationResponse.Nutrition(null, null, null, null));
    }

    @Test
    void LastQueriedHistoricalDateDoesNotReplaceAlreadyReadTodayIntake() throws Exception {
        when(foods.search("음식", 5)).thenReturn(List.of(candidate(32L, FoodUnit.G, "150", "40")));
        var attempt = assembler.newAttempt(7L, context(true, 2_000));
        attempt.accept("getDailyRecord", json(daily(DAY, 1, 479, 20, 0, 0)));
        attempt.accept("getDailyRecord", json(daily(DAY.minusDays(1), 1, 900, 50, 0, 0)));
        attempt.searchMealCandidates("음식");
        attempt.selectMeals(List.of(new ChatPresentationAssembler.MealSelection(32L, 150d, "오늘 다음 식사 후보")));
        var meal = attempt.presentation().blocks().get(1);
        assertThat(meal.startDate()).isEqualTo(DAY.toString());
        assertThat(meal.consumed().calories()).isEqualTo(479d);
    }

    @Test
    void MissingServerCurrentDateOmitsMealCardInsteadOfFallingBackToQueriedDate() throws Exception {
        when(foods.search("음식", 5)).thenReturn(List.of(candidate(33L, FoodUnit.G, "150", "40")));
        var attempt = assembler.newAttempt(7L, null);
        attempt.accept("getDailyRecord", json(daily(DAY.minusDays(1), 1, 900, 50, 0, 0)));
        attempt.searchMealCandidates("음식");
        attempt.selectMeals(List.of(new ChatPresentationAssembler.MealSelection(33L, 150d, "다음 식사 후보")));
        assertThat(attempt.presentation().blocks()).hasSize(1);
        assertThat(attempt.presentation().blocks().get(0).type()).isEqualTo("NUTRIENT_PROGRESS");
    }

    private String json(Object value) throws Exception { return mapper.writeValueAsString(value); }
    private static AiHealthContext context(boolean completed, Integer goal) {
        return new AiHealthContext(new AiHealthContext.ProfileContext(completed, null, null, null, null, null, goal, null),
                new HealthSummaryResponse(new HealthSummaryResponse.Period(DAY.minusDays(6), DAY, 7), null, null, null, null),
                null, null, List.of(), null, null);
    }
    private static DailyRecordToolResult daily(LocalDate day, int foodCount, int calories, int carbs, int exerciseCount, int burned) {
        return new DailyRecordToolResult(day, null, new DailyRecordToolResult.NutritionFact(calories, BigDecimal.valueOf(carbs), BigDecimal.TEN, BigDecimal.ONE),
                new DailyRecordToolResult.ExerciseSummaryFact(burned, 30), foodCount, 0, false, List.of(), exerciseCount, 0, false, List.of());
    }
    private static FoodRecordsToolResult.FoodFact food(LocalDate day, int calories, String carbs, String protein, String fat) {
        return new FoodRecordsToolResult.FoodFact(day, null, "검증된 음식", calories, decimal(carbs), decimal(protein), decimal(fat));
    }
    private static HealthSummaryToolResult summary(LocalDate start, LocalDate end) {
        return new HealthSummaryToolResult(new HealthSummaryResponse.Period(start, end, end.toEpochDay() - start.toEpochDay() + 1), null, null, null, null);
    }
    private static FoodMasterSearchResponse candidate(long id, FoodUnit unit, String serving, String carbs) {
        return new FoodMasterSearchResponse(id, "검증된 음식", new BigDecimal("100"), unit, decimal(serving), new BigDecimal("300"),
                decimal(carbs), new BigDecimal("20"), new BigDecimal("5"), carbs != null);
    }
    private static BigDecimal decimal(String value) { return value == null ? null : new BigDecimal(value); }
}
