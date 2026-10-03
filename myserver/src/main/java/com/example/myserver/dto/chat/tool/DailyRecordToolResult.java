package com.example.myserver.dto.chat.tool;

import com.example.myserver.domain.food.MealType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record DailyRecordToolResult(
        LocalDate date,
        BigDecimal weight,
        NutritionFact nutrition,
        ExerciseSummaryFact exercise,
        int foodRecordCount,
        int foodReturnedCount,
        boolean foodTruncated,
        List<FoodFact> foods,
        int exerciseRecordCount,
        int exerciseReturnedCount,
        boolean exerciseTruncated,
        List<ExerciseFact> exercises) {

    public DailyRecordToolResult {
        foods = List.copyOf(foods);
        exercises = List.copyOf(exercises);
    }

    public record NutritionFact(
            int totalCalories,
            BigDecimal carbohydrate,
            BigDecimal protein,
            BigDecimal fat) {}

    public record ExerciseSummaryFact(
            int totalCaloriesBurned,
            int totalDurationMinutes) {}

    public record FoodFact(
            MealType mealType,
            String foodName,
            Integer calories,
            BigDecimal carbohydrate,
            BigDecimal protein,
            BigDecimal fat) {}

    public record ExerciseFact(
            String exerciseName,
            Integer durationMinutes,
            Integer caloriesBurned) {}
}
