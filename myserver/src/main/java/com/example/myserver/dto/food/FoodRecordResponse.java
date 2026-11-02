package com.example.myserver.dto.food;
import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.food.FoodUnit;
import java.math.BigDecimal;
import java.time.LocalDate;
import com.example.myserver.dto.record.RecordFeedbackResponse;
import com.fasterxml.jackson.annotation.JsonInclude;
public record FoodRecordResponse(Long id,LocalDate date,MealType mealType,String foodName,BigDecimal amount,Integer calories,BigDecimal carbohydrate,BigDecimal protein,BigDecimal fat,Long foodMasterId,FoodUnit amountUnit,
        @JsonInclude(JsonInclude.Include.NON_NULL) RecordFeedbackResponse recordFeedback) {
 public FoodRecordResponse(Long id,LocalDate date,MealType mealType,String foodName,BigDecimal amount,Integer calories,BigDecimal carbohydrate,BigDecimal protein,BigDecimal fat,Long foodMasterId,FoodUnit amountUnit){this(id,date,mealType,foodName,amount,calories,carbohydrate,protein,fat,foodMasterId,amountUnit,null);}
 public FoodRecordResponse withRecordFeedback(RecordFeedbackResponse feedback){return new FoodRecordResponse(id,date,mealType,foodName,amount,calories,carbohydrate,protein,fat,foodMasterId,amountUnit,feedback);}
}
