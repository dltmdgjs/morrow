package com.example.myserver.dto.ai;

import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.dto.health.HealthSummaryResponse;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Internal, bounded input model for AI health feedback generation.
 * This type is deliberately separate from the public AI feedback API response.
 */
public record AiHealthContext(
        ProfileContext profile,
        HealthSummaryResponse currentPeriod,
        HealthSummaryResponse previousPeriod,
        PeriodComparison comparison,
        List<DailyHealthSnapshot> dailyTrend,
        MealPattern mealPattern,
        ExercisePattern exercisePattern) {

    public AiHealthContext {
        dailyTrend = List.copyOf(dailyTrend);
    }

    public record ProfileContext(
            boolean profileCompleted,
            Gender gender,
            Integer age,
            BigDecimal height,
            BigDecimal currentPeriodLatestWeight,
            BigDecimal goalWeight,
            Integer dailyCalorieGoal,
            ActivityLevel activityLevel) {}

    public record PeriodComparison(
            BigDecimal currentMinusPreviousWeightChangeKg,
            BigDecimal currentMinusPreviousAverageCaloriesPerRecordedDayKcal,
            BigDecimal currentMinusPreviousFoodRecordCompletionRatePercentagePoints,
            int currentMinusPreviousExerciseDays,
            long currentMinusPreviousExerciseMinutes,
            long currentMinusPreviousExerciseCaloriesBurned) {}

    public record DailyHealthSnapshot(
            LocalDate date,
            BigDecimal weight,
            Long calories,
            BigDecimal carbohydrate,
            BigDecimal protein,
            BigDecimal fat,
            Long exerciseMinutes,
            Long exerciseCaloriesBurned,
            boolean foodRecorded,
            boolean weightRecorded,
            boolean exerciseRecorded) {}

    public record MealPattern(
            int breakfastRecordedDays,
            int lunchRecordedDays,
            int dinnerRecordedDays,
            int snackRecordedDays,
            List<FoodFrequency> frequentFoods) {

        public MealPattern {
            frequentFoods = List.copyOf(frequentFoods);
        }
    }

    public record FoodFrequency(String foodName, long count) {}

    public record ExercisePattern(List<ExerciseTypeSummary> exerciseTypes) {

        public ExercisePattern {
            exerciseTypes = List.copyOf(exerciseTypes);
        }
    }

    public record ExerciseTypeSummary(
            String exerciseName,
            long count,
            long totalMinutes,
            long totalCaloriesBurned) {}
}
