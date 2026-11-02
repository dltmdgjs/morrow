package com.example.myserver.dto.chat.tool;

import com.example.myserver.dto.ai.AiHealthContext;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Exact, member-bound recorded totals. Missing measurements are null, never inferred zero. */
public record RecordAnalysisToolResult(
        LocalDate startDate,
        LocalDate endDate,
        int totalDays,
        AiHealthContext.ProfileContext profile,
        List<Day> days,
        Totals totals,
        AnalysisContext context) {
    /** Retain the original aggregate-only contract for stored fixtures and older callers. */
    public RecordAnalysisToolResult(LocalDate startDate, LocalDate endDate, int totalDays,
            AiHealthContext.ProfileContext profile, List<Day> days, Totals totals) {
        this(startDate, endDate, totalDays, profile, days, totals, null);
    }
    public RecordAnalysisToolResult {
        days = List.copyOf(days);
    }

    public record Day(
            LocalDate date,
            long foodRecordCount,
            long exerciseRecordCount,
            Long consumedCalories,
            BigDecimal carbohydrate,
            BigDecimal protein,
            BigDecimal fat,
            Long exerciseMinutes,
            Long burnedCalories) {}

    public record Totals(
            long foodRecordCount,
            long exerciseRecordCount,
            Long consumedCalories,
            BigDecimal carbohydrate,
            BigDecimal protein,
            BigDecimal fat,
            Long exerciseMinutes,
            Long burnedCalories,
            int foodRecordedDays,
            int exerciseRecordedDays) {}

    /** Bounded observations are examples, never a complete list of what the member ate or did. */
    public record AnalysisContext(
            List<FoodObservation> foodObservations,
            long foodObservationCount,
            boolean foodObservationsTruncated,
            List<ExerciseObservation> exerciseObservations,
            long exerciseObservationCount,
            boolean exerciseObservationsTruncated,
            List<MealSummary> meals,
            Comparison previousPeriod,
            WeightContext weight) {
        public AnalysisContext {
            foodObservations = List.copyOf(foodObservations);
            exerciseObservations = List.copyOf(exerciseObservations);
            meals = List.copyOf(meals);
        }
    }

    public record FoodObservation(LocalDate date, String mealType, String name) {}
    public record ExerciseObservation(LocalDate date, String name, String category,
            Integer durationMinutes, Integer caloriesBurned) {}
    /** Complete period aggregates grouped by meal type, not per-meal recommendations. */
    public record MealSummary(String mealType, int recordedDays, long recordCount,
            Long calories, BigDecimal carbohydrate, BigDecimal protein, BigDecimal fat) {}
    /** The immediately preceding period with exactly the same number of calendar days. */
    public record Comparison(LocalDate startDate, LocalDate endDate, int totalDays, Totals totals) {}
    /** Actual selected-period observations only; gaps are not interpolated or treated as zero. */
    public record WeightContext(BigDecimal currentWeight, LocalDate recordedDate, String goalDirection,
            List<WeightObservation> observations, WeightTrend trend) {
        public WeightContext(BigDecimal currentWeight, LocalDate recordedDate, String goalDirection) {
            this(currentWeight, recordedDate, goalDirection, List.of(), null);
        }
        public WeightContext {
            observations = observations == null ? List.of() : List.copyOf(observations);
        }
    }
    public record WeightObservation(LocalDate date, BigDecimal weight) {}
    /** Endpoint arithmetic, not a claim about fat loss or the cause of a weight change. */
    public record WeightTrend(LocalDate firstDate, BigDecimal firstWeight, LocalDate lastDate,
            BigDecimal lastWeight, int recordedDays, BigDecimal change, BigDecimal goalWeight,
            String goalProgress) {}
}
