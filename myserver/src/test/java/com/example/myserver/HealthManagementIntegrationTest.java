package com.example.myserver;

import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.member.*;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.dto.exercise.ExerciseRecordRequest;
import com.example.myserver.dto.food.FoodRecordRequest;
import com.example.myserver.dto.member.MemberRequest;
import com.example.myserver.dto.member.MemberProfileRequest;
import com.example.myserver.dto.weight.WeightRecordRequest;
import com.example.myserver.exception.RecordNotFoundException;
import com.example.myserver.repository.WeightRecordRepository;
import com.example.myserver.service.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;
import java.math.BigDecimal;
import java.time.LocalDate;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest @Transactional
class HealthManagementIntegrationTest {
 @Autowired MemberService members; @Autowired WeightRecordService weights; @Autowired FoodRecordService foods;
 @Autowired ExerciseRecordService exercises; @Autowired DailyRecordService daily; @Autowired StatisticsService statistics;
 @Autowired WeightRecordRepository weightRepository;
 Long memberId; LocalDate day=LocalDate.of(2026,8,7);
 @BeforeEach void member(){memberId=members.create(new MemberRequest("user@example.com","password","홍길동",Gender.MALE,30,new BigDecimal("175.0"),new BigDecimal("65.0"),2000,ActivityLevel.MODERATE)).id();}
 @Test void memberCreateAndGet(){var result=members.get(memberId);assertThat(result.email()).isEqualTo("user@example.com");assertThat(result.currentWeight()).isNull();}
 @Test void deletingWeightRemovesDailyAndTrendMeasurementAndUpdatesPreviousDifference(){var first=weights.save(memberId,new WeightRecordRequest(day.minusDays(1),new BigDecimal("70")));var removed=weights.save(memberId,new WeightRecordRequest(day,new BigDecimal("69")));weights.save(memberId,new WeightRecordRequest(day.plusDays(1),new BigDecimal("68")));weights.delete(memberId,removed.id());assertThat(daily.get(memberId,day).weight()).isNull();assertThat(statistics.get(memberId,day,day).weights()).isEmpty();assertThat(weights.getDate(memberId,day.plusDays(1)).orElseThrow().differenceFromPrevious()).isEqualByComparingTo("-2");assertThat(weights.getPrevious(memberId,day.plusDays(1)).id()).isEqualTo(first.id());}
 @Test void weightDeleteChecksMemberOwnership(){var weight=weights.save(memberId,new WeightRecordRequest(day,new BigDecimal("70")));var other=members.create(new MemberRequest("weight-other@example.com","password","다른회원",Gender.FEMALE,25,new BigDecimal("160"),new BigDecimal("55"),1800,ActivityLevel.LIGHT)).id();assertThatThrownBy(()->weights.delete(other,weight.id())).isInstanceOf(RecordNotFoundException.class);assertThat(weights.getDate(memberId,day)).isPresent();}
 @Test void foodCrud(){var saved=foods.create(memberId,food("계란",140,new BigDecimal("12")));var updated=foods.update(memberId,saved.id(),food("닭가슴살",200,new BigDecimal("30")));assertThat(updated.foodName()).isEqualTo("닭가슴살");foods.delete(memberId,saved.id());assertThat(foods.date(memberId,day,null)).isEmpty();}
 @Test void exerciseCrud(){var saved=exercises.create(memberId,exercise("걷기",30,150));var updated=exercises.update(memberId,saved.id(),exercise("달리기",20,250));assertThat(updated.caloriesBurned()).isEqualTo(250);exercises.delete(memberId,saved.id());assertThat(exercises.date(memberId,day)).isEmpty();}
 @Test void weightUpsertUpdateAndPreviousDifference(){var first=weights.save(memberId,new WeightRecordRequest(day.minusDays(1),new BigDecimal("70.0")));var today=weights.save(memberId,new WeightRecordRequest(day,new BigDecimal("69.5")));weights.save(memberId,new WeightRecordRequest(day,new BigDecimal("69.2")));assertThat(weightRepository.count()).isEqualTo(2);assertThat(weights.getDate(memberId,day).orElseThrow().differenceFromPrevious()).isEqualByComparingTo("-0.8");assertThat(weights.getPrevious(memberId,day).id()).isEqualTo(first.id());var changed=weights.update(memberId,today.id(),new WeightRecordRequest(day,new BigDecimal("69.0")));assertThat(changed.weight()).isEqualByComparingTo("69.0");}
 @Test void dailyRecordAggregatesAndAllowsMissingWeight(){foods.create(memberId,food("계란",140,new BigDecimal("12")));foods.create(memberId,food("밥",300,new BigDecimal("6")));exercises.create(memberId,exercise("걷기",30,150));exercises.create(memberId,exercise("자전거",20,200));var r=daily.get(memberId,day);assertThat(r.weight()).isNull();assertThat(r.nutritionSummary().totalCalories()).isEqualTo(440);assertThat(r.nutritionSummary().protein()).isEqualByComparingTo("18");assertThat(r.exerciseSummary().totalCaloriesBurned()).isEqualTo(350);assertThat(r.exerciseSummary().totalDuration()).isEqualTo(50);}
 @Test void statisticsAggregatesByDateAndAveragesRecordedDays(){weights.save(memberId,new WeightRecordRequest(day,new BigDecimal("69.5")));foods.create(memberId,food("A",100,new BigDecimal("10")));foods.create(memberId,food("B",200,new BigDecimal("20")));foods.create(memberId,new FoodRecordRequest(day.plusDays(1),MealType.LUNCH,"C",BigDecimal.ONE,300,BigDecimal.ONE,new BigDecimal("30"),BigDecimal.ONE));exercises.create(memberId,exercise("걷기",30,150));var r=statistics.get(memberId,day,day.plusDays(2));assertThat(r.weights()).hasSize(1);assertThat(r.dailyCaloriesIntake()).extracting(x->x.value()).containsExactly(300,300,0);assertThat(r.dailyCaloriesBurned()).extracting(x->x.value()).containsExactly(150,0,0);assertThat(r.nutrientAverages().protein()).isEqualByComparingTo("30.00");}
 @Test void emptyStatisticsReturnsZeroSeriesWithoutFailure(){var r=statistics.get(memberId,day.minusDays(6),day);assertThat(r.weights()).isEmpty();assertThat(r.dailyCaloriesIntake()).hasSize(7).allMatch(x->x.value()==0);assertThat(r.dailyCaloriesBurned()).hasSize(7).allMatch(x->x.value()==0);assertThat(r.nutrientAverages().carbohydrate()).isEqualByComparingTo(BigDecimal.ZERO);}
 @Test void dailyRecordsKeepTodayYesterdayAndWeekAgoSeparated(){LocalDate today=day;LocalDate yesterday=day.minusDays(1);LocalDate weekAgo=day.minusDays(7);foods.create(memberId,new FoodRecordRequest(today,MealType.BREAKFAST,"오늘",BigDecimal.ONE,300,BigDecimal.ONE,BigDecimal.ONE,BigDecimal.ONE));foods.create(memberId,new FoodRecordRequest(yesterday,MealType.LUNCH,"어제",BigDecimal.ONE,200,BigDecimal.ONE,BigDecimal.ONE,BigDecimal.ONE));foods.create(memberId,new FoodRecordRequest(weekAgo,MealType.DINNER,"일주일 전",BigDecimal.ONE,100,BigDecimal.ONE,BigDecimal.ONE,BigDecimal.ONE));assertThat(daily.get(memberId,today).foods()).extracting(x->x.foodName()).containsExactly("오늘");assertThat(daily.get(memberId,yesterday).foods()).extracting(x->x.foodName()).containsExactly("어제");assertThat(daily.get(memberId,weekAgo).foods()).extracting(x->x.foodName()).containsExactly("일주일 전");}
 @Test void repeatedProfileSetupUpsertsOnlyOneWeightForToday(){var first=new MemberProfileRequest("홍길동",Gender.MALE,30,new BigDecimal("175"),new BigDecimal("70.5"),new BigDecimal("65"),2000,ActivityLevel.MODERATE);var second=new MemberProfileRequest("홍길동",Gender.MALE,30,new BigDecimal("175"),new BigDecimal("69.8"),new BigDecimal("65"),2000,ActivityLevel.LIGHT);members.updateProfile(memberId,first);members.updateProfile(memberId,second);assertThat(weightRepository.findByMemberIdAndDate(memberId,LocalDate.now())).get().extracting(WeightRecord::getWeight).isEqualTo(new BigDecimal("69.8"));assertThat(weightRepository.count()).isEqualTo(1);assertThat(members.get(memberId).activityLevel()).isEqualTo(ActivityLevel.LIGHT);}
 @Test void recordOwnershipIsChecked(){var saved=foods.create(memberId,food("A",10,BigDecimal.ONE));var other=members.create(new MemberRequest("other@example.com","password","다른회원",Gender.FEMALE,25,new BigDecimal("160"),new BigDecimal("55"),1800,ActivityLevel.LIGHT)).id();assertThatThrownBy(()->foods.delete(other,saved.id())).isInstanceOf(RecordNotFoundException.class);}
 private FoodRecordRequest food(String name,int calories,BigDecimal protein){return new FoodRecordRequest(day,MealType.BREAKFAST,name,BigDecimal.ONE,calories,new BigDecimal("2"),protein,new BigDecimal("3"));}
 private ExerciseRecordRequest exercise(String name,int duration,int calories){return new ExerciseRecordRequest(day,name,duration,calories);}
}
