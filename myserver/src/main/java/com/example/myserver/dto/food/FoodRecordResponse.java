package com.example.myserver.dto.food;
import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.food.FoodUnit;
import java.math.BigDecimal;
import java.time.LocalDate;
public record FoodRecordResponse(Long id,LocalDate date,MealType mealType,String foodName,BigDecimal amount,Integer calories,BigDecimal carbohydrate,BigDecimal protein,BigDecimal fat,Long foodMasterId,FoodUnit amountUnit) {}
