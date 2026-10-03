package com.example.myserver.service;

import com.example.myserver.domain.exercise.ExerciseRecord;
import com.example.myserver.domain.food.FoodRecord;
import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.domain.member.Member;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.dto.ai.AiHealthContext;
import com.example.myserver.repository.ExerciseRecordRepository;
import com.example.myserver.repository.FoodRecordRepository;
import com.example.myserver.repository.WeightRecordRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AiHealthContextServiceTest {
    private static final Long MEMBER_ID = 42L;
    private static final LocalDate PREVIOUS_START = LocalDate.of(2026, 7, 30);
    private static final LocalDate PREVIOUS_END = LocalDate.of(2026, 8, 5);
    private static final LocalDate CURRENT_START = LocalDate.of(2026, 8, 6);
    private static final LocalDate CURRENT_END = LocalDate.of(2026, 8, 12);
    private static final Clock CLOCK = Clock.fixed(
            Instant.parse("2026-08-12T03:00:00Z"),
            ZoneId.of("Asia/Seoul"));

    @Mock MemberService members;
    @Mock WeightRecordRepository weights;
    @Mock FoodRecordRepository foods;
    @Mock ExerciseRecordRepository exercises;

    private Member member;
    private AiHealthContextService service;

    @BeforeEach
    void setUp() {
        member = completedMember();
        HealthSummaryService summaries = new HealthSummaryService(members, weights, foods, exercises);
        service = new AiHealthContextService(members, summaries, weights, foods, exercises, CLOCK);
        when(members.require(MEMBER_ID)).thenReturn(member);
    }

    @Test
    void buildsNonOverlappingPeriodsAndComparisonsFromOneFourteenDayBatch() {
        when(weights.findByMemberIdAndDateBetweenOrderByDateAsc(
                        MEMBER_ID, PREVIOUS_START, CURRENT_END))
                .thenReturn(List.of(
                        weight(PREVIOUS_START, "80"),
                        weight(PREVIOUS_END, "79"),
                        weight(CURRENT_START, "79"),
                        weight(CURRENT_END, "77")));
        when(foods.findByMemberIdAndDateBetweenOrderByDateAscIdAsc(
                        MEMBER_ID, PREVIOUS_START, CURRENT_END))
                .thenReturn(List.of(
                        food(PREVIOUS_START, MealType.BREAKFAST, "이전 식사", 1000, "100", "50", "20"),
                        food(CURRENT_START, MealType.BREAKFAST, "현재 식사", 800, "80", "40", "10")));
        when(exercises.findByMemberIdAndDateBetweenOrderByDateAscIdAsc(
                        MEMBER_ID, PREVIOUS_START, CURRENT_END))
                .thenReturn(List.of(
                        exercise(PREVIOUS_START, "걷기", 60, 400),
                        exercise(CURRENT_START, "걷기", 30, 200),
                        exercise(CURRENT_END, "달리기", 40, 300)));

        AiHealthContext result = service.create(MEMBER_ID);

        assertThat(result.currentPeriod().period().startDate()).isEqualTo(CURRENT_START);
        assertThat(result.currentPeriod().period().endDate()).isEqualTo(CURRENT_END);
        assertThat(result.previousPeriod().period().startDate()).isEqualTo(PREVIOUS_START);
        assertThat(result.previousPeriod().period().endDate()).isEqualTo(PREVIOUS_END);
        assertThat(result.previousPeriod().period().endDate())
                .isEqualTo(result.currentPeriod().period().startDate().minusDays(1));
        assertThat(result.comparison().currentMinusPreviousWeightChangeKg())
                .isEqualByComparingTo("-1");
        assertThat(result.comparison().currentMinusPreviousAverageCaloriesPerRecordedDayKcal())
                .isEqualByComparingTo("-200");
        assertThat(result.comparison().currentMinusPreviousFoodRecordCompletionRatePercentagePoints())
                .isEqualByComparingTo("0");
        assertThat(result.comparison().currentMinusPreviousExerciseDays()).isEqualTo(1);
        assertThat(result.comparison().currentMinusPreviousExerciseMinutes()).isEqualTo(10);
        assertThat(result.comparison().currentMinusPreviousExerciseCaloriesBurned()).isEqualTo(100);
        assertThat(result.profile().currentPeriodLatestWeight()).isEqualByComparingTo("77");

        verify(members).require(MEMBER_ID);
        verify(weights).findByMemberIdAndDateBetweenOrderByDateAsc(
                MEMBER_ID, PREVIOUS_START, CURRENT_END);
        verify(foods).findByMemberIdAndDateBetweenOrderByDateAscIdAsc(
                MEMBER_ID, PREVIOUS_START, CURRENT_END);
        verify(exercises).findByMemberIdAndDateBetweenOrderByDateAscIdAsc(
                MEMBER_ID, PREVIOUS_START, CURRENT_END);
    }

    @Test
    void dailyTrendIsAscendingAggregatesSameDayAndDistinguishesMissingFromRecordedZero() {
        stubEmptyWeights();
        when(foods.findByMemberIdAndDateBetweenOrderByDateAscIdAsc(
                        MEMBER_ID, PREVIOUS_START, CURRENT_END))
                .thenReturn(List.of(
                        food(CURRENT_START, MealType.BREAKFAST, "물", 0, "0", "0", "0"),
                        food(CURRENT_START, MealType.LUNCH, "채소", 150, "10.5", "3.5", "2")));
        when(exercises.findByMemberIdAndDateBetweenOrderByDateAscIdAsc(
                        MEMBER_ID, PREVIOUS_START, CURRENT_END))
                .thenReturn(List.of(
                        exercise(CURRENT_START, "걷기", 20, 0),
                        exercise(CURRENT_START, "스트레칭", 10, 30)));

        List<AiHealthContext.DailyHealthSnapshot> trend = service.create(MEMBER_ID).dailyTrend();

        assertThat(trend).hasSize(7);
        assertThat(trend).extracting(AiHealthContext.DailyHealthSnapshot::date)
                .containsExactly(
                        CURRENT_START,
                        CURRENT_START.plusDays(1),
                        CURRENT_START.plusDays(2),
                        CURRENT_START.plusDays(3),
                        CURRENT_START.plusDays(4),
                        CURRENT_START.plusDays(5),
                        CURRENT_END);

        var recorded = trend.get(0);
        assertThat(recorded.foodRecorded()).isTrue();
        assertThat(recorded.calories()).isEqualTo(150L);
        assertThat(recorded.carbohydrate()).isEqualByComparingTo("10.5");
        assertThat(recorded.protein()).isEqualByComparingTo("3.5");
        assertThat(recorded.fat()).isEqualByComparingTo("2");
        assertThat(recorded.exerciseRecorded()).isTrue();
        assertThat(recorded.exerciseMinutes()).isEqualTo(30L);
        assertThat(recorded.exerciseCaloriesBurned()).isEqualTo(30L);

        var missing = trend.get(1);
        assertThat(missing.foodRecorded()).isFalse();
        assertThat(missing.calories()).isNull();
        assertThat(missing.carbohydrate()).isNull();
        assertThat(missing.exerciseRecorded()).isFalse();
        assertThat(missing.exerciseMinutes()).isNull();
        assertThat(missing.exerciseCaloriesBurned()).isNull();
    }

    @Test
    void dailyTrendMapsOneWeightPerDateAndMarksOtherDatesMissing() {
        when(weights.findByMemberIdAndDateBetweenOrderByDateAsc(
                        MEMBER_ID, PREVIOUS_START, CURRENT_END))
                .thenReturn(List.of(weight(CURRENT_START.plusDays(2), "68.4")));
        stubEmptyFoods();
        stubEmptyExercises();

        List<AiHealthContext.DailyHealthSnapshot> trend = service.create(MEMBER_ID).dailyTrend();

        assertThat(trend.get(2).weight()).isEqualByComparingTo("68.4");
        assertThat(trend.get(2).weightRecorded()).isTrue();
        assertThat(trend.get(1).weight()).isNull();
        assertThat(trend.get(1).weightRecorded()).isFalse();
    }

    @Test
    void mealPatternCountsDistinctMealDaysNormalizesNamesAndCapsAtTen() {
        stubEmptyWeights();
        stubEmptyExercises();
        List<FoodRecord> records = new ArrayList<>();
        records.add(food(CURRENT_START, MealType.BREAKFAST, "  Egg  ", 10, "1", "1", "1"));
        records.add(food(CURRENT_START, MealType.BREAKFAST, "egg", 10, "1", "1", "1"));
        records.add(food(CURRENT_START.plusDays(1), MealType.BREAKFAST, "EGG", 10, "1", "1", "1"));
        records.add(food(CURRENT_START, MealType.LUNCH, "김치\n찌개", 10, "1", "1", "1"));
        records.add(food(CURRENT_START, MealType.DINNER, "저녁", 10, "1", "1", "1"));
        records.add(food(CURRENT_START, MealType.SNACK, "간식", 10, "1", "1", "1"));
        for (int i = 0; i < 10; i++) {
            records.add(food(
                    CURRENT_START.plusDays(i % 7),
                    MealType.LUNCH,
                    "음식" + i,
                    10,
                    "1",
                    "1",
                    "1"));
        }
        when(foods.findByMemberIdAndDateBetweenOrderByDateAscIdAsc(
                        MEMBER_ID, PREVIOUS_START, CURRENT_END))
                .thenReturn(records);

        AiHealthContext.MealPattern pattern = service.create(MEMBER_ID).mealPattern();

        assertThat(pattern.breakfastRecordedDays()).isEqualTo(2);
        assertThat(pattern.lunchRecordedDays()).isEqualTo(7);
        assertThat(pattern.dinnerRecordedDays()).isEqualTo(1);
        assertThat(pattern.snackRecordedDays()).isEqualTo(1);
        assertThat(pattern.frequentFoods()).hasSize(10);
        assertThat(pattern.frequentFoods().get(0).foodName()).isEqualTo("Egg");
        assertThat(pattern.frequentFoods().get(0).count()).isEqualTo(3);
        assertThat(pattern.frequentFoods()).anySatisfy(food ->
                assertThat(food.foodName()).isEqualTo("김치 찌개"));
    }

    @Test
    void exercisePatternNormalizesOnlyCaseAndWhitespaceAggregatesAndCapsAtTen() {
        stubEmptyWeights();
        stubEmptyFoods();
        List<ExerciseRecord> records = new ArrayList<>();
        records.add(exercise(CURRENT_START, " Walking ", 30, 100));
        records.add(exercise(CURRENT_START.plusDays(1), "walking", 40, 120));
        records.add(exercise(CURRENT_START.plusDays(2), "산책", 20, 60));
        for (int i = 0; i < 10; i++) {
            records.add(exercise(CURRENT_START.plusDays(i % 7), "운동" + i, 10, 10));
        }
        when(exercises.findByMemberIdAndDateBetweenOrderByDateAscIdAsc(
                        MEMBER_ID, PREVIOUS_START, CURRENT_END))
                .thenReturn(records);

        AiHealthContext.ExercisePattern pattern = service.create(MEMBER_ID).exercisePattern();

        assertThat(pattern.exerciseTypes()).hasSize(10);
        assertThat(pattern.exerciseTypes().get(0).exerciseName()).isEqualTo("Walking");
        assertThat(pattern.exerciseTypes().get(0).count()).isEqualTo(2);
        assertThat(pattern.exerciseTypes().get(0).totalMinutes()).isEqualTo(70);
        assertThat(pattern.exerciseTypes().get(0).totalCaloriesBurned()).isEqualTo(220);
        assertThat(pattern.exerciseTypes()).anySatisfy(exercise ->
                assertThat(exercise.exerciseName()).isEqualTo("산책"));
    }

    @Test
    void exercisePatternGroupsCatalogRecordsByStableMasterId() {
        stubEmptyWeights();
        stubEmptyFoods();
        ExerciseRecord first = catalogExercise(CURRENT_START, 6L, "러닝", 30, 250);
        ExerciseRecord second = catalogExercise(
                CURRENT_END, 6L, "러닝(저장 당시 이름)", 45, 375);
        when(exercises.findByMemberIdAndDateBetweenOrderByDateAscIdAsc(
                        MEMBER_ID, PREVIOUS_START, CURRENT_END))
                .thenReturn(List.of(first, second));

        AiHealthContext.ExercisePattern pattern = service.create(MEMBER_ID).exercisePattern();

        assertThat(pattern.exerciseTypes()).singleElement().satisfies(exercise -> {
            assertThat(exercise.exerciseName()).isEqualTo("러닝");
            assertThat(exercise.count()).isEqualTo(2);
            assertThat(exercise.totalMinutes()).isEqualTo(75);
            assertThat(exercise.totalCaloriesBurned()).isEqualTo(625);
        });
    }

    @Test
    void exercisePatternDoesNotInferCatalogAndLegacyRecordsAreTheSameExercise() {
        stubEmptyWeights();
        stubEmptyFoods();
        ExerciseRecord catalog = catalogExercise(CURRENT_START, 6L, "러닝", 30, 250);
        ExerciseRecord legacy = exercise(CURRENT_END, "러닝", 20, 150);
        when(exercises.findByMemberIdAndDateBetweenOrderByDateAscIdAsc(
                        MEMBER_ID, PREVIOUS_START, CURRENT_END))
                .thenReturn(List.of(catalog, legacy));

        AiHealthContext.ExercisePattern pattern = service.create(MEMBER_ID).exercisePattern();

        assertThat(pattern.exerciseTypes()).hasSize(2).allSatisfy(exercise -> {
            assertThat(exercise.exerciseName()).isEqualTo("러닝");
            assertThat(exercise.count()).isEqualTo(1);
        });
        assertThat(pattern.exerciseTypes())
                .extracting(AiHealthContext.ExerciseTypeSummary::totalMinutes)
                .containsExactlyInAnyOrder(30L, 20L);
    }

    @Test
    void missingPreviousMeasurementsKeepNullableComparisonsMissing() {
        when(weights.findByMemberIdAndDateBetweenOrderByDateAsc(
                        MEMBER_ID, PREVIOUS_START, CURRENT_END))
                .thenReturn(List.of(
                        weight(CURRENT_START, "69"),
                        weight(CURRENT_END, "68")));
        when(foods.findByMemberIdAndDateBetweenOrderByDateAscIdAsc(
                        MEMBER_ID, PREVIOUS_START, CURRENT_END))
                .thenReturn(List.of(
                        food(CURRENT_START, MealType.BREAKFAST, "현재 식사", 900, "1", "1", "1")));
        stubEmptyExercises();

        AiHealthContext.PeriodComparison comparison = service.create(MEMBER_ID).comparison();

        assertThat(comparison.currentMinusPreviousWeightChangeKg()).isNull();
        assertThat(comparison.currentMinusPreviousAverageCaloriesPerRecordedDayKcal()).isNull();
        assertThat(comparison.currentMinusPreviousFoodRecordCompletionRatePercentagePoints())
                .isEqualByComparingTo("14.3");
    }

    @Test
    void incompleteProfileMasksSchemaPlaceholdersButKeepsRealRecentWeight() {
        member = new Member("new@example.com", "encoded", "신규회원");
        when(members.require(MEMBER_ID)).thenReturn(member);
        when(weights.findByMemberIdAndDateBetweenOrderByDateAsc(
                        MEMBER_ID, PREVIOUS_START, CURRENT_END))
                .thenReturn(List.of(weight(CURRENT_END, "70.5")));
        stubEmptyFoods();
        stubEmptyExercises();

        AiHealthContext.ProfileContext profile = service.create(MEMBER_ID).profile();

        assertThat(profile.profileCompleted()).isFalse();
        assertThat(profile.gender()).isNull();
        assertThat(profile.age()).isNull();
        assertThat(profile.height()).isNull();
        assertThat(profile.goalWeight()).isNull();
        assertThat(profile.dailyCalorieGoal()).isNull();
        assertThat(profile.activityLevel()).isNull();
        assertThat(profile.currentPeriodLatestWeight()).isEqualByComparingTo("70.5");
    }

    @Test
    void labelsAreSanitizedAndCappedAtSixtyCodePoints() {
        stubEmptyWeights();
        stubEmptyExercises();
        String longName = "가".repeat(30) + "\n\t\u0000" + "나".repeat(40);
        when(foods.findByMemberIdAndDateBetweenOrderByDateAscIdAsc(
                        MEMBER_ID, PREVIOUS_START, CURRENT_END))
                .thenReturn(List.of(
                        food(CURRENT_START, MealType.BREAKFAST, longName, 10, "1", "1", "1")));

        String label = service.create(MEMBER_ID).mealPattern().frequentFoods().get(0).foodName();

        assertThat(label).doesNotContain("\n", "\t", "\u0000");
        assertThat(label.codePointCount(0, label.length())).isEqualTo(60);
    }

    @Test
    void labelsThatBecomeIdenticalAtTheCapAreAggregatedAsOneVisibleGroup() {
        stubEmptyWeights();
        String prefix = "가".repeat(60);
        when(foods.findByMemberIdAndDateBetweenOrderByDateAscIdAsc(
                        MEMBER_ID, PREVIOUS_START, CURRENT_END))
                .thenReturn(List.of(
                        food(CURRENT_START, MealType.BREAKFAST, prefix + "A", 10, "1", "1", "1"),
                        food(CURRENT_END, MealType.LUNCH, prefix + "B", 10, "1", "1", "1")));
        when(exercises.findByMemberIdAndDateBetweenOrderByDateAscIdAsc(
                        MEMBER_ID, PREVIOUS_START, CURRENT_END))
                .thenReturn(List.of(
                        exercise(CURRENT_START, prefix + "A", 10, 20),
                        exercise(CURRENT_END, prefix + "B", 30, 40)));

        AiHealthContext context = service.create(MEMBER_ID);

        assertThat(context.mealPattern().frequentFoods()).singleElement().satisfies(food -> {
            assertThat(food.foodName()).isEqualTo(prefix);
            assertThat(food.count()).isEqualTo(2);
        });
        assertThat(context.exercisePattern().exerciseTypes()).singleElement().satisfies(exercise -> {
            assertThat(exercise.exerciseName()).isEqualTo(prefix);
            assertThat(exercise.count()).isEqualTo(2);
            assertThat(exercise.totalMinutes()).isEqualTo(40);
            assertThat(exercise.totalCaloriesBurned()).isEqualTo(60);
        });
    }

    private void stubEmptyWeights() {
        when(weights.findByMemberIdAndDateBetweenOrderByDateAsc(
                        MEMBER_ID, PREVIOUS_START, CURRENT_END))
                .thenReturn(List.of());
    }

    private void stubEmptyFoods() {
        when(foods.findByMemberIdAndDateBetweenOrderByDateAscIdAsc(
                        MEMBER_ID, PREVIOUS_START, CURRENT_END))
                .thenReturn(List.of());
    }

    private void stubEmptyExercises() {
        when(exercises.findByMemberIdAndDateBetweenOrderByDateAscIdAsc(
                        MEMBER_ID, PREVIOUS_START, CURRENT_END))
                .thenReturn(List.of());
    }

    private Member completedMember() {
        return new Member(
                "context@example.com",
                "encoded",
                "컨텍스트 회원",
                Gender.FEMALE,
                30,
                new BigDecimal("165"),
                new BigDecimal("65"),
                2000,
                ActivityLevel.MODERATE);
    }

    private WeightRecord weight(LocalDate date, String value) {
        return new WeightRecord(member, date, new BigDecimal(value));
    }

    private FoodRecord food(
            LocalDate date,
            MealType mealType,
            String name,
            int calories,
            String carbohydrate,
            String protein,
            String fat) {
        return new FoodRecord(
                member,
                date,
                mealType,
                name,
                BigDecimal.ONE,
                calories,
                new BigDecimal(carbohydrate),
                new BigDecimal(protein),
                new BigDecimal(fat));
    }

    private ExerciseRecord exercise(LocalDate date, String name, int duration, int calories) {
        return new ExerciseRecord(member, date, name, duration, calories);
    }

    private ExerciseRecord catalogExercise(
            LocalDate date,
            long exerciseMasterId,
            String name,
            int duration,
            int calories) {
        ExerciseRecord record = mock(ExerciseRecord.class);
        when(record.getDate()).thenReturn(date);
        when(record.getExerciseMasterId()).thenReturn(exerciseMasterId);
        when(record.getExerciseName()).thenReturn(name);
        when(record.getDuration()).thenReturn(duration);
        when(record.getCaloriesBurned()).thenReturn(calories);
        return record;
    }
}
