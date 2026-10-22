package com.example.myserver;

import com.example.myserver.domain.exercise.ExerciseCategory;
import com.example.myserver.domain.exercise.ExerciseInputType;
import com.example.myserver.domain.exercise.ExerciseMaster;
import com.example.myserver.domain.exercise.ExerciseRecord;
import com.example.myserver.domain.food.FoodRecord;
import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.domain.member.Member;
import com.example.myserver.repository.ExerciseMasterRepository;
import com.example.myserver.repository.ExerciseRecordRepository;
import com.example.myserver.repository.FoodRecordRepository;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.service.places.PersonalDiningContextService;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;

/** Synthetic H2 fixtures only. No Google, AI, live account or durable record writes. */
@SpringBootTest
@Transactional
class PersonalDiningRecordContextIntegrationTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 15);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    @Autowired PersonalDiningContextService contexts;
    @Autowired MemberRepository members;
    @Autowired FoodRecordRepository foods;
    @Autowired ExerciseRecordRepository exercises;
    @Autowired ExerciseMasterRepository masters;
    @Autowired EntityManager entities;
    @MockitoBean Clock clock;

    @BeforeEach void fixedDate() {
        when(clock.getZone()).thenReturn(SEOUL);
        when(clock.instant()).thenReturn(TODAY.atTime(12, 0).atZone(SEOUL).toInstant());
    }

    @Test void namesAndMealTypesAreLimitedToOwnSevenDaysWithoutInventingTimesOrManualCategories() {
        Member owner = member(2000), other = member(1800);
        food(owner, TODAY.minusDays(6), MealType.DINNER, "6일 전 밥", 100);
        food(owner, TODAY, MealType.BREAKFAST, "계란", 200);
        food(owner, TODAY, MealType.LUNCH, "비빔밥", 300);
        food(owner, TODAY.minusDays(7), MealType.LUNCH, "범위 밖 음식", 900);
        food(owner, TODAY.plusDays(1), MealType.LUNCH, "미래 음식", 900);
        food(other, TODAY, MealType.LUNCH, "다른 회원 음식", 900);
        exercises.save(new ExerciseRecord(owner, TODAY.minusDays(6), "6일 전 걷기", 15, 50));
        exercises.save(new ExerciseRecord(owner, TODAY, "직접 기록 러닝", 30, 333));
        exercises.save(new ExerciseRecord(owner, TODAY.plusDays(1), "미래 운동", 99, 999));
        exercises.save(new ExerciseRecord(other, TODAY, "다른 회원 운동", 99, 999));

        var context = contexts.createForMenuDiscovery(owner.getId()).diningRecordContext();
        assertThat(context.foodRecordCount()).isEqualTo(3);
        assertThat(context.foodDetailsTruncated()).isFalse();
        assertThat(context.foodRecords()).extracting(value -> value.foodName()).containsExactly("비빔밥", "계란", "6일 전 밥");
        assertThat(context.foodRecords()).extracting(value -> value.daysAgo()).containsExactly(0, 0, 6);
        assertThat(context.foodRecords()).extracting(value -> value.mealType()).containsExactly("LUNCH", "BREAKFAST", "DINNER");
        assertThat(context.exerciseRecordCount()).isEqualTo(2);
        assertThat(context.exerciseDetailsTruncated()).isFalse();
        assertThat(context.exerciseRecords()).extracting(value -> value.exerciseName()).containsExactly("직접 기록 러닝", "6일 전 걷기");
        assertThat(context.exerciseRecords()).extracting(value -> value.durationMinutes()).containsExactly(30, 15);
        assertThat(context.exerciseRecords()).extracting(value -> value.caloriesBurned()).containsExactly(333, 50);
        assertThat(context.exerciseRecords()).allMatch(value -> value.category() == null);
        assertThat(context.todayMealTotals()).extracting(value -> value.mealType()).containsExactlyInAnyOrder("BREAKFAST", "LUNCH");
        assertThat(context.todayMealTotals()).extracting(value -> value.calories()).containsExactlyInAnyOrder(200L, 300L);
        assertThat(contexts.create(owner.getId()).diningRecordContext()).isNull();
    }

    @Test void latestDetailCapsDoNotTruncateWholeDayNutritionOrExerciseTotals() {
        Member owner = member(2000);
        for (int index = 0; index < 25; index++) food(owner, TODAY, MealType.LUNCH, "음식 " + index, 100);
        for (int index = 0; index < 15; index++) exercises.save(new ExerciseRecord(owner, TODAY, "운동 " + index, 10, 50));
        var snapshot = contexts.createForMenuDiscovery(owner.getId());
        var context = snapshot.diningRecordContext();
        assertThat(context.foodRecords()).hasSize(20);
        assertThat(context.foodRecords().get(0).foodName()).isEqualTo("음식 24");
        assertThat(context.foodRecords().get(19).foodName()).isEqualTo("음식 5");
        assertThat(context.foodRecordCount()).isEqualTo(25);
        assertThat(context.foodDetailsTruncated()).isTrue();
        assertThat(context.exerciseRecords()).hasSize(12);
        assertThat(context.exerciseRecords().get(0).exerciseName()).isEqualTo("운동 14");
        assertThat(context.exerciseRecords().get(11).exerciseName()).isEqualTo("운동 3");
        assertThat(context.exerciseRecordCount()).isEqualTo(15);
        assertThat(context.exerciseDetailsTruncated()).isTrue();
        assertThat(snapshot.today().foodRecordCount()).isEqualTo(25);
        assertThat(snapshot.today().calories()).isEqualTo(2500);
        assertThat(snapshot.today().exerciseMinutes()).isEqualTo(150);
        assertThat(context.todayMealTotals()).singleElement().satisfies(meal -> {
            assertThat(meal.recordCount()).isEqualTo(25);
            assertThat(meal.calories()).isEqualTo(2500);
            assertThat(meal.protein()).isEqualByComparingTo("250");
        });
    }

    @Test void catalogCategoryIsReadOnlyAndSnapshotCaloriesAreNotRecalculated() {
        Member owner = member(2000);
        var master = masters.save(new ExerciseMaster(908172635L, "합성 근력", "합성근력", ExerciseCategory.STRENGTH,
                new BigDecimal("9"), ExerciseInputType.DURATION, true));
        var saved = exercises.save(new ExerciseRecord(owner, TODAY, master, 20, new BigDecimal("3"), new BigDecimal("70"), 123));
        entities.flush(); entities.clear();
        var observed = contexts.createForMenuDiscovery(owner.getId()).diningRecordContext().exerciseRecords().get(0);
        assertThat(observed.category()).isEqualTo("STRENGTH");
        assertThat(observed.caloriesBurned()).isEqualTo(123);
        assertThat(observed.durationMinutes()).isEqualTo(20);
        assertThat(exercises.findById(saved.getId()).orElseThrow().getMetSnapshot()).isEqualByComparingTo("3");
        assertThat(masters.findById(master.getId()).orElseThrow().getMet()).isEqualByComparingTo("9");
    }

    @Test void previousDayGetsCompleteOwnTotalsAndSeparateBoundedDetailsEvenWhenTodayFillsRecentCaps() {
        Member owner = member(2000), other = member(1800);
        for (int index = 0; index < 25; index++) food(owner, TODAY, MealType.LUNCH, "오늘 음식 " + index, 100);
        for (int index = 0; index < 15; index++) exercises.save(new ExerciseRecord(owner, TODAY, "오늘 운동 " + index, 10, 50));
        for (int index = 0; index < 6; index++) {
            food(owner, TODAY.minusDays(1), MealType.DINNER, "어제 음식 " + index, 120);
            exercises.save(new ExerciseRecord(owner, TODAY.minusDays(1), "어제 운동 " + index, 12, 40));
        }
        food(owner, TODAY.minusDays(2), MealType.LUNCH, "그저께 음식", 900);
        food(other, TODAY.minusDays(1), MealType.LUNCH, "다른 회원 음식", 900);
        exercises.save(new ExerciseRecord(owner, TODAY.minusDays(2), "그저께 운동", 99, 999));
        exercises.save(new ExerciseRecord(other, TODAY.minusDays(1), "다른 회원 운동", 99, 999));
        entities.flush(); entities.clear();

        var snapshot = contexts.createForMenuDiscovery(owner.getId());
        var context = snapshot.diningRecordContext();
        var previous = context.previousDay();
        assertThat(context.foodRecords()).hasSize(20).allMatch(value -> value.daysAgo() == 0);
        assertThat(context.exerciseRecords()).hasSize(12).allMatch(value -> value.daysAgo() == 0);
        assertThat(previous.foodRecorded()).isTrue();
        assertThat(previous.foodRecordCount()).isEqualTo(6);
        assertThat(previous.calories()).isEqualTo(720);
        assertThat(previous.carbohydrate()).isEqualByComparingTo("120");
        assertThat(previous.protein()).isEqualByComparingTo("60");
        assertThat(previous.fat()).isEqualByComparingTo("30");
        assertThat(previous.foodRecords()).hasSize(4).allMatch(value -> value.daysAgo() == 1);
        assertThat(previous.foodRecords()).extracting(value -> value.foodName())
                .containsExactly("어제 음식 5", "어제 음식 4", "어제 음식 3", "어제 음식 2");
        assertThat(previous.foodDetailsTruncated()).isTrue();
        assertThat(previous.exerciseRecorded()).isTrue();
        assertThat(previous.exerciseRecordCount()).isEqualTo(6);
        assertThat(previous.exerciseMinutes()).isEqualTo(72);
        assertThat(previous.caloriesBurned()).isEqualTo(240);
        assertThat(previous.exerciseRecords()).hasSize(4).allMatch(value -> value.daysAgo() == 1);
        assertThat(previous.exerciseRecords()).extracting(value -> value.exerciseName())
                .containsExactly("어제 운동 5", "어제 운동 4", "어제 운동 3", "어제 운동 2");
        assertThat(previous.exerciseRecords()).allMatch(value -> value.category() == null);
        assertThat(previous.exerciseDetailsTruncated()).isTrue();
        assertThat(snapshot.today().calories()).isEqualTo(2500);
        assertThat(snapshot.today().exerciseMinutes()).isEqualTo(150);
    }

    @Test void savedCaloriePlanTargetsAreNotRecomputedFromProfileAndUnknownRecordsStayUnknown() {
        Member owner = member(2000);
        var snapshot = contexts.createForMenuDiscovery(owner.getId());
        var context = snapshot.diningRecordContext();
        assertThat(context.targets().basis()).isEqualTo("SAVED_CALORIE_GOAL_PLAN");
        assertThat(context.targets().calories()).isEqualTo(2000);
        assertThat(context.targets().carbohydrateGrams()).isEqualByComparingTo("250.0");
        assertThat(context.targets().proteinGrams()).isEqualByComparingTo("100.0");
        assertThat(context.targets().fatGrams()).isEqualByComparingTo("66.7");
        assertThat(context.foodRecords()).isEmpty();
        assertThat(context.exerciseRecords()).isEmpty();
        assertThat(context.todayMealTotals()).isEmpty();
        assertThat(snapshot.today().calories()).isNull();
        assertThat(snapshot.recent().averageProteinPerRecordedDay()).isNull();
        assertThat(contexts.createForMenuDiscovery(member(300).getId()).diningRecordContext().targets()).isNull();
        Member incomplete = members.save(new Member("incomplete-" + UUID.randomUUID() + "@example.invalid", "fixture", "Fixture"));
        assertThat(contexts.createForMenuDiscovery(incomplete.getId()).diningRecordContext().targets()).isNull();
    }

    @Test void namesAreBoundedWithoutChangingStoredNamesOrSplittingSupplementaryCharacters() {
        Member owner = member(2000);
        String longName = "밥".repeat(40) + "🍚".repeat(50);
        var original = food(owner, TODAY, MealType.LUNCH, longName, 100);
        var controlled = food(owner, TODAY, MealType.DINNER, "계란\n\u202E밥", 100);
        var context = contexts.createForMenuDiscovery(owner.getId()).diningRecordContext();
        assertThat(context.foodRecords().get(0).foodName()).isEqualTo("계란  밥");
        String bounded = context.foodRecords().get(1).foodName();
        assertThat(bounded.codePointCount(0, bounded.length())).isEqualTo(80);
        assertThat(bounded).endsWith("🍚");
        entities.flush(); entities.clear();
        assertThat(foods.findById(original.getId()).orElseThrow().getFoodName()).isEqualTo(longName);
        assertThat(foods.findById(controlled.getId()).orElseThrow().getFoodName()).isEqualTo("계란\n\u202E밥");
    }

    @Test void snapshotReadsNeverChangeExistingRecordsOrMemberGoal() {
        Member owner = member(2210);
        var food = food(owner, TODAY, MealType.SNACK, "기존 음식", 345);
        var exercise = exercises.save(new ExerciseRecord(owner, TODAY, "기존 운동", 17, 89));
        entities.flush(); entities.clear();
        long memberCount = members.count(), foodCount = foods.count(), exerciseCount = exercises.count(), masterCount = masters.count();
        var first = contexts.createForMenuDiscovery(owner.getId());
        var second = contexts.createForMenuDiscovery(owner.getId());
        assertThat(second).isEqualTo(first);
        entities.flush(); entities.clear();
        assertThat(members.count()).isEqualTo(memberCount);
        assertThat(foods.count()).isEqualTo(foodCount);
        assertThat(exercises.count()).isEqualTo(exerciseCount);
        assertThat(masters.count()).isEqualTo(masterCount);
        assertThat(members.findById(owner.getId()).orElseThrow().getDailyCalorieGoal()).isEqualTo(2210);
        var foodAfter = foods.findById(food.getId()).orElseThrow();
        assertThat(foodAfter.getFoodName()).isEqualTo("기존 음식");
        assertThat(foodAfter.getMealType()).isEqualTo(MealType.SNACK);
        assertThat(foodAfter.getCalories()).isEqualTo(345);
        assertThat(foodAfter.getAmount()).isEqualByComparingTo("100");
        var exerciseAfter = exercises.findById(exercise.getId()).orElseThrow();
        assertThat(exerciseAfter.getExerciseName()).isEqualTo("기존 운동");
        assertThat(exerciseAfter.getDuration()).isEqualTo(17);
        assertThat(exerciseAfter.getCaloriesBurned()).isEqualTo(89);
    }

    private Member member(int calories) {
        return members.save(new Member("dining-context-" + UUID.randomUUID() + "@example.invalid", "fixture", "Fixture",
                Gender.MALE, 30, new BigDecimal("175"), new BigDecimal("65"), calories, ActivityLevel.MODERATE));
    }
    private FoodRecord food(Member owner, LocalDate day, MealType meal, String name, int calories) {
        return foods.save(new FoodRecord(owner, day, meal, name, new BigDecimal("100"), calories,
                new BigDecimal("20"), new BigDecimal("10"), new BigDecimal("5")));
    }
}
