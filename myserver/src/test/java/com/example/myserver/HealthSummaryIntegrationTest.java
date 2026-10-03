package com.example.myserver;

import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.dto.exercise.ExerciseRecordRequest;
import com.example.myserver.dto.food.FoodRecordRequest;
import com.example.myserver.dto.health.WeightTrend;
import com.example.myserver.dto.member.MemberCreateRequest;
import com.example.myserver.dto.member.MemberRequest;
import com.example.myserver.dto.weight.WeightRecordRequest;
import com.example.myserver.exception.MemberNotFoundException;
import com.example.myserver.service.ExerciseRecordService;
import com.example.myserver.service.FoodRecordService;
import com.example.myserver.service.HealthSummaryService;
import com.example.myserver.service.MemberService;
import com.example.myserver.service.WeightRecordService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class HealthSummaryIntegrationTest {

    private static final LocalDate START = LocalDate.of(2026, 8, 2);
    private static final LocalDate END = LocalDate.of(2026, 8, 8);

    @Autowired HealthSummaryService summaries;
    @Autowired MemberService members;
    @Autowired WeightRecordService weights;
    @Autowired FoodRecordService foods;
    @Autowired ExerciseRecordService exercises;
    @Autowired MockMvc mvc;

    private Long memberId;

    @BeforeEach
    void createMember() {
        memberId = members.create(new MemberRequest(
                "summary@example.com", "password", "요약회원", Gender.FEMALE, 30,
                new BigDecimal("165.0"), new BigDecimal("65.0"), 2000,
                ActivityLevel.MODERATE)).id();
    }

    @Test
    void periodIncludesBothDates() {
        var result = summaries.get(memberId, START, END);
        assertThat(result.period().startDate()).isEqualTo(START);
        assertThat(result.period().endDate()).isEqualTo(END);
        assertThat(result.period().totalDays()).isEqualTo(7);
    }

    @Test
    void decreasingWeightIsDown() {
        weight(START, "69.0");
        weight(END, "68.3");
        var result = summaries.get(memberId, START, END).weight();
        assertThat(result.startWeight()).isEqualByComparingTo("69.0");
        assertThat(result.latestWeight()).isEqualByComparingTo("68.3");
        assertThat(result.change()).isEqualByComparingTo("-0.7");
        assertThat(result.trend()).isEqualTo(WeightTrend.DOWN);
    }

    @Test
    void increasingWeightIsUp() {
        weight(START, "60.0");
        weight(END, "60.5");
        assertThat(summaries.get(memberId, START, END).weight().trend()).isEqualTo(WeightTrend.UP);
    }

    @Test
    void changeBelowPointTwoKilogramsIsStable() {
        weight(START, "60.00");
        weight(END, "60.19");
        assertThat(summaries.get(memberId, START, END).weight().trend()).isEqualTo(WeightTrend.STABLE);
    }

    @Test
    void exactPointTwoKilogramsUsesDirection() {
        weight(START, "60.00");
        weight(END, "60.20");
        assertThat(summaries.get(memberId, START, END).weight().trend()).isEqualTo(WeightTrend.UP);
    }

    @Test
    void noWeightUsesNullValuesAndInsufficientTrend() {
        var result = summaries.get(memberId, START, END).weight();
        assertThat(result.startWeight()).isNull();
        assertThat(result.latestWeight()).isNull();
        assertThat(result.change()).isNull();
        assertThat(result.differenceFromGoal()).isNull();
        assertThat(result.trend()).isEqualTo(WeightTrend.INSUFFICIENT_DATA);
    }

    @Test
    void oneWeightKeepsMeasurementButHasNoChange() {
        weight(END, "68.0");
        var result = summaries.get(memberId, START, END).weight();
        assertThat(result.startWeight()).isEqualByComparingTo("68.0");
        assertThat(result.latestWeight()).isEqualByComparingTo("68.0");
        assertThat(result.change()).isNull();
        assertThat(result.trend()).isEqualTo(WeightTrend.INSUFFICIENT_DATA);
    }

    @Test
    void differenceFromGoalIsSignedLatestMinusGoal() {
        weight(END, "60.0");
        assertThat(summaries.get(memberId, START, END).weight().differenceFromGoal())
                .isEqualByComparingTo("-5.0");
    }

    @Test
    void caloriesExposePeriodAndRecordedDayDenominators() {
        food(START, "아침", 100, "10", "5", "2");
        food(START, "점심", 200, "20", "10", "4");
        food(START.plusDays(1), "저녁", 300, "30", "15", "6");
        var result = summaries.get(memberId, START, END).nutrition();
        assertThat(result.averageCaloriesPerPeriodDay()).isEqualByComparingTo("85.7");
        assertThat(result.averageCaloriesPerRecordedDay()).isEqualByComparingTo("300.0");
    }

    @Test
    void nutrientsUseDistinctFoodRecordedDaysAsDenominator() {
        food(START, "A", 100, "10", "5", "2");
        food(START, "B", 200, "20", "10", "4");
        food(START.plusDays(1), "C", 300, "30", "15", "6");
        var result = summaries.get(memberId, START, END).nutrition();
        assertThat(result.averageCarbohydratePerRecordedDay()).isEqualByComparingTo("30.0");
        assertThat(result.averageProteinPerRecordedDay()).isEqualByComparingTo("15.0");
        assertThat(result.averageFatPerRecordedDay()).isEqualByComparingTo("6.0");
    }

    @Test
    void noFoodUsesNullAveragesInsteadOfZero() {
        var result = summaries.get(memberId, START, END).nutrition();
        assertThat(result.averageCaloriesPerPeriodDay()).isNull();
        assertThat(result.averageCaloriesPerRecordedDay()).isNull();
        assertThat(result.averageCarbohydratePerRecordedDay()).isNull();
        assertThat(result.averageProteinPerRecordedDay()).isNull();
        assertThat(result.averageFatPerRecordedDay()).isNull();
        assertThat(result.averageCalorieDifferenceFromGoalPerRecordedDay()).isNull();
    }

    @Test
    void calorieDifferenceIsRecordedDayAverageMinusGoal() {
        food(START, "식사", 1800, "1", "1", "1");
        assertThat(summaries.get(memberId, START, END).nutrition()
                .averageCalorieDifferenceFromGoalPerRecordedDay()).isEqualByComparingTo("-200.0");
    }

    @Test
    void multipleExercisesOnOneDateCountAsOneExerciseDay() {
        exercise(START, "걷기", 30, 100);
        exercise(START, "근력", 20, 80);
        exercise(START.plusDays(2), "달리기", 40, 250);
        var result = summaries.get(memberId, START, END).exercise();
        assertThat(result.exerciseDays()).isEqualTo(2);
        assertThat(result.totalExerciseCount()).isEqualTo(3);
    }

    @Test
    void exerciseTotalsAndDailyAverageAreCalculated() {
        exercise(START, "걷기", 30, 100);
        exercise(START, "근력", 20, 80);
        exercise(START.plusDays(2), "달리기", 40, 250);
        var result = summaries.get(memberId, START, END).exercise();
        assertThat(result.totalMinutes()).isEqualTo(90);
        assertThat(result.averageMinutesPerExerciseDay()).isEqualByComparingTo("45.0");
        assertThat(result.totalCaloriesBurned()).isEqualTo(430);
    }

    @Test
    void noExerciseUsesZeroCountsAndNullAverage() {
        var result = summaries.get(memberId, START, END).exercise();
        assertThat(result.exerciseDays()).isZero();
        assertThat(result.totalExerciseCount()).isZero();
        assertThat(result.totalMinutes()).isZero();
        assertThat(result.totalCaloriesBurned()).isZero();
        assertThat(result.averageMinutesPerExerciseDay()).isNull();
    }

    @Test
    void recordDaysAndSevenDayCompletionRatesAreRoundedHalfUp() {
        for (int i = 0; i < 6; i++) food(START.plusDays(i), "식사" + i, 100, "1", "1", "1");
        for (int i = 0; i < 5; i++) weight(START.plusDays(i), "70.0");
        for (int i = 0; i < 4; i++) exercise(START.plusDays(i), "운동" + i, 10, 10);
        var result = summaries.get(memberId, START, END).recordSummary();
        assertThat(result.foodRecordedDays()).isEqualTo(6);
        assertThat(result.weightRecordedDays()).isEqualTo(5);
        assertThat(result.exerciseRecordedDays()).isEqualTo(4);
        assertThat(result.foodRecordCompletionRate()).isEqualByComparingTo("85.7");
        assertThat(result.weightRecordCompletionRate()).isEqualByComparingTo("71.4");
    }

    @Test
    void oneDayPeriodSupportsOneHundredPercentRates() {
        food(END, "식사", 100, "1", "1", "1");
        weight(END, "70");
        var result = summaries.get(memberId, END, END);
        assertThat(result.period().totalDays()).isEqualTo(1);
        assertThat(result.recordSummary().foodRecordCompletionRate()).isEqualByComparingTo("100.0");
        assertThat(result.recordSummary().weightRecordCompletionRate()).isEqualByComparingTo("100.0");
    }

    @Test
    void thirtyDayPeriodRoundsOneRecordedDayToThreePointThreePercent() {
        LocalDate start = END.minusDays(29);
        food(END, "식사", 100, "1", "1", "1");
        var result = summaries.get(memberId, start, END);
        assertThat(result.period().totalDays()).isEqualTo(30);
        assertThat(result.recordSummary().foodRecordCompletionRate()).isEqualByComparingTo("3.3");
    }

    @Test
    void completelyEmptyPeriodKeepsGoalsButMarksMeasurementsMissing() {
        var result = summaries.get(memberId, START, END);
        assertThat(result.weight().goalWeight()).isEqualByComparingTo("65.0");
        assertThat(result.nutrition().dailyCalorieGoal()).isEqualTo(2000);
        assertThat(result.weight().latestWeight()).isNull();
        assertThat(result.nutrition().averageCaloriesPerRecordedDay()).isNull();
        assertThat(result.recordSummary().foodRecordedDays()).isZero();
        assertThat(result.recordSummary().weightRecordedDays()).isZero();
        assertThat(result.recordSummary().exerciseRecordedDays()).isZero();
    }

    @Test
    void recordsFromAnotherMemberAreExcluded() {
        Long other = members.create(new MemberRequest(
                "other-summary@example.com", "password", "다른회원", Gender.MALE, 31,
                new BigDecimal("175"), new BigDecimal("75"), 2500,
                ActivityLevel.ACTIVE)).id();
        weights.save(other, new WeightRecordRequest(END, new BigDecimal("80")));
        foods.create(other, new FoodRecordRequest(END, MealType.LUNCH, "다른 음식",
                BigDecimal.ONE, 999, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE));
        exercises.create(other, new ExerciseRecordRequest(END, "다른 운동", 99, 999));

        var result = summaries.get(memberId, START, END);
        assertThat(result.weight().latestWeight()).isNull();
        assertThat(result.recordSummary().foodRecordedDays()).isZero();
        assertThat(result.exercise().totalExerciseCount()).isZero();
        assertThat(result.exercise().totalCaloriesBurned()).isZero();
    }

    @Test
    void incompleteProfileMasksSchemaCompatibilityGoals() {
        Long incomplete = members.create(new MemberCreateRequest(
                "incomplete-summary@example.com", "1234", "미완료회원")).id();
        var result = summaries.get(incomplete, START, END);
        assertThat(result.weight().goalWeight()).isNull();
        assertThat(result.weight().differenceFromGoal()).isNull();
        assertThat(result.nutrition().dailyCalorieGoal()).isNull();
    }

    @Test
    void invalidRangeIsRejected() {
        assertThatThrownBy(() -> summaries.get(memberId, END, START))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("startDate");
    }

    @Test
    void missingMemberIsRejected() {
        assertThatThrownBy(() -> summaries.get(Long.MAX_VALUE, START, END))
                .isInstanceOf(MemberNotFoundException.class);
    }

    @Test
    void httpEndpointReturnsStructuredSummary() throws Exception {
        weight(START, "69.0");
        weight(END, "68.3");
        food(END, "식사", 960, "130", "52", "22");
        exercise(END, "걷기", 45, 220);

        mvc.perform(get("/api/members/{memberId}/health-summary", memberId)
                        .with(asMember(memberId))
                        .queryParam("startDate", START.toString())
                        .queryParam("endDate", END.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.period.totalDays").value(7))
                .andExpect(jsonPath("$.weight.change").value(-0.7))
                .andExpect(jsonPath("$.weight.trend").value("DOWN"))
                .andExpect(jsonPath("$.nutrition.averageCaloriesPerRecordedDay").value(960.0))
                .andExpect(jsonPath("$.exercise.totalMinutes").value(45))
                .andExpect(jsonPath("$.exercise.totalCaloriesBurned").value(220))
                .andExpect(jsonPath("$.record.foodRecordCompletionRate").value(14.3));
    }

    @Test
    void httpEndpointReturnsBadRequestForReversedRange() throws Exception {
        mvc.perform(get("/api/members/{memberId}/health-summary", memberId)
                        .with(asMember(memberId))
                        .queryParam("startDate", END.toString())
                        .queryParam("endDate", START.toString()))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value(org.hamcrest.Matchers.containsString("startDate")));
    }

    @Test
    void httpEndpointReturnsNotFoundForMissingMember() throws Exception {
        mvc.perform(get("/api/members/{memberId}/health-summary", Long.MAX_VALUE)
                        .with(asMember(Long.MAX_VALUE))
                        .queryParam("startDate", START.toString())
                        .queryParam("endDate", END.toString()))
                .andExpect(status().isNotFound());
    }

    private void weight(LocalDate date, String value) {
        weights.save(memberId, new WeightRecordRequest(date, new BigDecimal(value)));
    }

    private void food(LocalDate date, String name, int calories, String carbohydrate,
                      String protein, String fat) {
        foods.create(memberId, new FoodRecordRequest(date, MealType.BREAKFAST, name,
                BigDecimal.ONE, calories, new BigDecimal(carbohydrate),
                new BigDecimal(protein), new BigDecimal(fat)));
    }

    private void exercise(LocalDate date, String name, int duration, int calories) {
        exercises.create(memberId, new ExerciseRecordRequest(date, name, duration, calories));
    }
}
