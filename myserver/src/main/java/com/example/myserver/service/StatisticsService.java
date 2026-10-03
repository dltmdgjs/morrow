package com.example.myserver.service;
import com.example.myserver.dto.statistics.StatisticsResponse;
import com.example.myserver.repository.*;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.math.*;
import java.time.LocalDate;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class StatisticsService {
 private final MemberService members;private final WeightRecordRepository weights;private final FoodRecordRepository foods;private final ExerciseRecordRepository exercises;
 public StatisticsService(MemberService members,WeightRecordRepository weights,FoodRecordRepository foods,ExerciseRecordRepository exercises){this.members=members;this.weights=weights;this.foods=foods;this.exercises=exercises;}
 @Transactional(readOnly=true) public StatisticsResponse get(Long mid,LocalDate start,LocalDate end){
  members.require(mid);WeightRecordService.checkRange(start,end);var fs=foods.findByMemberIdAndDateBetweenOrderByDateAscIdAsc(mid,start,end);var es=exercises.findByMemberIdAndDateBetweenOrderByDateAscIdAsc(mid,start,end);
  Map<LocalDate,Integer> intake=fs.stream().collect(Collectors.groupingBy(x->x.getDate(),TreeMap::new,Collectors.summingInt(x->x.getCalories())));
  Map<LocalDate,Integer> burned=es.stream().collect(Collectors.groupingBy(x->x.getDate(),TreeMap::new,Collectors.summingInt(x->x.getCaloriesBurned())));
  var intakePoints=start.datesUntil(end.plusDays(1)).map(d->new StatisticsResponse.DailyValue(d,intake.getOrDefault(d,0))).toList();
  var burnedPoints=start.datesUntil(end.plusDays(1)).map(d->new StatisticsResponse.DailyValue(d,burned.getOrDefault(d,0))).toList();
  long foodDays=fs.stream().map(x->x.getDate()).distinct().count();
  BigDecimal divisor=BigDecimal.valueOf(foodDays==0?1:foodDays);
  BigDecimal carb=fs.stream().map(x->x.getCarbohydrate()).reduce(BigDecimal.ZERO,BigDecimal::add).divide(divisor,2,RoundingMode.HALF_UP);
  BigDecimal protein=fs.stream().map(x->x.getProtein()).reduce(BigDecimal.ZERO,BigDecimal::add).divide(divisor,2,RoundingMode.HALF_UP);
  BigDecimal fat=fs.stream().map(x->x.getFat()).reduce(BigDecimal.ZERO,BigDecimal::add).divide(divisor,2,RoundingMode.HALF_UP);
  var weightPoints=weights.findByMemberIdAndDateBetweenOrderByDateAsc(mid,start,end).stream().map(x->new StatisticsResponse.WeightPoint(x.getDate(),x.getWeight())).toList();
  return new StatisticsResponse(start,end,weightPoints,intakePoints,burnedPoints,new StatisticsResponse.NutrientAverages(carb,protein,fat));
 }
}
