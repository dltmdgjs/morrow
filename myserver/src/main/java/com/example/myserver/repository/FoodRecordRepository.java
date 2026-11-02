package com.example.myserver.repository;
import com.example.myserver.domain.food.*;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import java.time.LocalDate;
import java.util.*;
public interface FoodRecordRepository extends JpaRepository<FoodRecord,Long> {
 List<FoodRecord> findByMemberIdAndDateOrderByIdAsc(Long memberId, LocalDate date);
 List<FoodRecord> findByMemberIdAndDateAndMealTypeOrderByIdAsc(Long memberId, LocalDate date, MealType mealType);
 List<FoodRecord> findByMemberIdAndDateBetweenOrderByDateAscIdAsc(Long memberId, LocalDate start, LocalDate end);
 List<FoodRecord> findByMemberIdAndDateBetweenOrderByDateAscIdAsc(
         Long memberId, LocalDate start, LocalDate end, Pageable pageable);
 long countByMemberIdAndDateBetween(Long memberId, LocalDate start, LocalDate end);
 Optional<FoodRecord> findByIdAndMemberId(Long id, Long memberId);
 @org.springframework.data.jpa.repository.Query("select f.date as date, count(f) as recordCount, sum(f.calories) as calories, sum(f.carbohydrate) as carbohydrate, sum(f.protein) as protein, sum(f.fat) as fat from FoodRecord f where f.member.id = :memberId and f.date between :start and :end group by f.date order by f.date")
 List<DailyTotals> aggregateDays(@org.springframework.data.repository.query.Param("memberId") Long memberId,
         @org.springframework.data.repository.query.Param("start") LocalDate start,
         @org.springframework.data.repository.query.Param("end") LocalDate end);
 interface DailyTotals {
  LocalDate getDate(); long getRecordCount(); Long getCalories();
  java.math.BigDecimal getCarbohydrate(); java.math.BigDecimal getProtein(); java.math.BigDecimal getFat();
 }
 @org.springframework.data.jpa.repository.Query("select f.date as date, count(f) as recordCount, sum(f.calories) as calories, count(f.calories) as caloriesCount, sum(f.carbohydrate) as carbohydrate, count(f.carbohydrate) as carbohydrateCount, sum(f.protein) as protein, count(f.protein) as proteinCount, sum(f.fat) as fat, count(f.fat) as fatCount from FoodRecord f where f.member.id = :memberId and f.date between :start and :end group by f.date order by f.date")
 List<RecordAnalysisDailyTotals> aggregateAnalysisDays(@org.springframework.data.repository.query.Param("memberId") Long memberId,
         @org.springframework.data.repository.query.Param("start") LocalDate start,
         @org.springframework.data.repository.query.Param("end") LocalDate end);
 interface RecordAnalysisDailyTotals extends DailyTotals {
  long getCaloriesCount(); long getCarbohydrateCount(); long getProteinCount(); long getFatCount();
 }
 @org.springframework.data.jpa.repository.Query("select f.date as date, f.mealType as mealType, f.foodName as foodName from FoodRecord f where f.member.id = :memberId and f.date between :start and :end order by f.date desc, f.id desc")
 List<DiningFoodObservation> findDiningObservations(@org.springframework.data.repository.query.Param("memberId") Long memberId,
         @org.springframework.data.repository.query.Param("start") LocalDate start,
         @org.springframework.data.repository.query.Param("end") LocalDate end, Pageable pageable);
 interface DiningFoodObservation {
  LocalDate getDate(); MealType getMealType(); String getFoodName();
 }
 @org.springframework.data.jpa.repository.Query("select f.mealType as mealType, count(f) as recordCount, sum(f.calories) as calories, count(f.calories) as caloriesCount, sum(f.carbohydrate) as carbohydrate, count(f.carbohydrate) as carbohydrateCount, sum(f.protein) as protein, count(f.protein) as proteinCount, sum(f.fat) as fat, count(f.fat) as fatCount from FoodRecord f where f.member.id = :memberId and f.date = :date group by f.mealType order by f.mealType")
 List<DiningMealTotals> aggregateDiningMeals(@org.springframework.data.repository.query.Param("memberId") Long memberId,
         @org.springframework.data.repository.query.Param("date") LocalDate date);
 interface DiningMealTotals {
  MealType getMealType(); long getRecordCount(); Long getCalories(); long getCaloriesCount();
  java.math.BigDecimal getCarbohydrate(); long getCarbohydrateCount();
  java.math.BigDecimal getProtein(); long getProteinCount(); java.math.BigDecimal getFat(); long getFatCount();
 }
 @org.springframework.data.jpa.repository.Query("select f.mealType as mealType, count(distinct f.date) as recordedDays, count(f) as recordCount, sum(f.calories) as calories, count(f.calories) as caloriesCount, sum(f.carbohydrate) as carbohydrate, count(f.carbohydrate) as carbohydrateCount, sum(f.protein) as protein, count(f.protein) as proteinCount, sum(f.fat) as fat, count(f.fat) as fatCount from FoodRecord f where f.member.id = :memberId and f.date between :start and :end group by f.mealType order by f.mealType")
 List<RecordAnalysisMealTotals> aggregateAnalysisMeals(@org.springframework.data.repository.query.Param("memberId") Long memberId,
         @org.springframework.data.repository.query.Param("start") LocalDate start,
         @org.springframework.data.repository.query.Param("end") LocalDate end);
 interface RecordAnalysisMealTotals extends DiningMealTotals { long getRecordedDays(); }
}
