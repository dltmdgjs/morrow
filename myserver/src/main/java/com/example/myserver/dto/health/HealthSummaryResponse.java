package com.example.myserver.dto.health;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.math.BigDecimal;
import java.time.LocalDate;

public record HealthSummaryResponse(
        Period period,
        WeightSummary weight,
        NutritionSummary nutrition,
        ExerciseSummary exercise,
        @JsonProperty("record") RecordSummary recordSummary) {

    public record Period(
            LocalDate startDate,
            LocalDate endDate,
            long totalDays) {}

    public record WeightSummary(
            BigDecimal startWeight,
            BigDecimal latestWeight,
            BigDecimal change,
            BigDecimal goalWeight,
            BigDecimal differenceFromGoal,
            WeightTrend trend) {}

    public record NutritionSummary(
            BigDecimal averageCaloriesPerPeriodDay,
            BigDecimal averageCaloriesPerRecordedDay,
            Integer dailyCalorieGoal,
            BigDecimal averageCalorieDifferenceFromGoalPerRecordedDay,
            BigDecimal averageCarbohydratePerRecordedDay,
            BigDecimal averageProteinPerRecordedDay,
            BigDecimal averageFatPerRecordedDay) {}

    public record ExerciseSummary(
            int exerciseDays,
            int totalExerciseCount,
            long totalMinutes,
            BigDecimal averageMinutesPerExerciseDay,
            long totalCaloriesBurned) {}

    public record RecordSummary(
            int foodRecordedDays,
            int weightRecordedDays,
            int exerciseRecordedDays,
            BigDecimal foodRecordCompletionRate,
            BigDecimal weightRecordCompletionRate) {}
}
