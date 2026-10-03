package com.example.myserver.service;
import com.example.myserver.domain.food.FoodRecord;
import com.example.myserver.domain.exercise.ExerciseRecord;
import com.example.myserver.dto.food.FoodRecordResponse;
import com.example.myserver.dto.exercise.ExerciseRecordResponse;
final class DtoMapper {
 private DtoMapper(){}
 static FoodRecordResponse food(FoodRecord r){return new FoodRecordResponse(r.getId(),r.getDate(),r.getMealType(),r.getFoodName(),r.getAmount(),r.getCalories(),r.getCarbohydrate(),r.getProtein(),r.getFat(),r.getFoodMaster()==null?null:r.getFoodMaster().getId(),r.getAmountUnit());}
 static ExerciseRecordResponse exercise(ExerciseRecord r){return new ExerciseRecordResponse(r.getId(),r.getDate(),r.getExerciseName(),r.getDuration(),r.getCaloriesBurned(),r.getExerciseMasterId(),r.getMetSnapshot(),r.getBodyWeightUsed());}
}
