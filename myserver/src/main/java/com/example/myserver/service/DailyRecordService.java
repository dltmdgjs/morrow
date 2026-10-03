package com.example.myserver.service;
import com.example.myserver.dto.record.DailyRecordResponse;
import com.example.myserver.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.LocalDate;

@Service
public class DailyRecordService {
 private static final BigDecimal ZERO=BigDecimal.ZERO;
 private final MemberService members;private final WeightRecordRepository weights;private final FoodRecordRepository foods;private final ExerciseRecordRepository exercises;private final WeightRecordService weightService;
 public DailyRecordService(MemberService members,WeightRecordRepository weights,FoodRecordRepository foods,ExerciseRecordRepository exercises,WeightRecordService weightService){this.members=members;this.weights=weights;this.foods=foods;this.exercises=exercises;this.weightService=weightService;}
 @Transactional(readOnly=true) public DailyRecordResponse get(Long mid,LocalDate date){
  members.require(mid);var fs=foods.findByMemberIdAndDateOrderByIdAsc(mid,date);var es=exercises.findByMemberIdAndDateOrderByIdAsc(mid,date);
  int calories=fs.stream().mapToInt(x->x.getCalories()).sum();
  var carb=fs.stream().map(x->x.getCarbohydrate()).reduce(ZERO,BigDecimal::add);var protein=fs.stream().map(x->x.getProtein()).reduce(ZERO,BigDecimal::add);var fat=fs.stream().map(x->x.getFat()).reduce(ZERO,BigDecimal::add);
  int burned=es.stream().mapToInt(x->x.getCaloriesBurned()).sum(),duration=es.stream().mapToInt(x->x.getDuration()).sum();
  var weight=weights.findByMemberIdAndDate(mid,date).map(weightService::response).orElse(null);
  return new DailyRecordResponse(date,weight,new DailyRecordResponse.NutritionSummary(calories,carb,protein,fat),new DailyRecordResponse.ExerciseSummary(burned,duration),fs.stream().map(DtoMapper::food).toList(),es.stream().map(DtoMapper::exercise).toList());
 }
}
