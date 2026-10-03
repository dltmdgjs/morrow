package com.example.myserver.dto.record;
import com.example.myserver.dto.food.FoodRecordResponse;
import com.example.myserver.dto.exercise.ExerciseRecordResponse;
import com.example.myserver.dto.weight.WeightRecordResponse;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
public record DailyRecordResponse(LocalDate date,WeightRecordResponse weight,NutritionSummary nutritionSummary,ExerciseSummary exerciseSummary,List<FoodRecordResponse> foods,List<ExerciseRecordResponse> exercises) {
 public record NutritionSummary(int totalCalories,BigDecimal carbohydrate,BigDecimal protein,BigDecimal fat) {}
 public record ExerciseSummary(int totalCaloriesBurned,int totalDuration) {}
}
