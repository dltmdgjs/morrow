package com.example.myserver.dto.statistics;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
public record StatisticsResponse(LocalDate startDate,LocalDate endDate,List<WeightPoint> weights,List<DailyValue> dailyCaloriesIntake,List<DailyValue> dailyCaloriesBurned,NutrientAverages nutrientAverages) {
 public record WeightPoint(LocalDate date,BigDecimal weight) {}
 public record DailyValue(LocalDate date,int value) {}
 public record NutrientAverages(BigDecimal carbohydrate,BigDecimal protein,BigDecimal fat) {}
}
