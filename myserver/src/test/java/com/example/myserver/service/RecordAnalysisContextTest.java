package com.example.myserver.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.example.myserver.domain.exercise.ExerciseCategory;
import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.domain.member.Member;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.dto.chat.tool.RecordAnalysisToolResult;
import com.example.myserver.repository.ExerciseRecordRepository;
import com.example.myserver.repository.FoodRecordRepository;
import com.example.myserver.repository.WeightRecordRepository;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

/** Mock repositories only: contextual samples never replace complete SQL aggregates. */
class RecordAnalysisContextTest {
    private static final LocalDate START = LocalDate.of(2026, 10, 19);
    private static final LocalDate END = START.plusDays(6);
    private final MemberService members = mock(MemberService.class);
    private final FoodRecordRepository foods = mock(FoodRecordRepository.class);
    private final ExerciseRecordRepository exercises = mock(ExerciseRecordRepository.class);
    private final WeightRecordRepository weights = mock(WeightRecordRepository.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-10-31T00:00:00Z"), ZoneOffset.UTC);
    private final RecordAnalysisService service = new RecordAnalysisService(members, foods, exercises, weights, clock);
    private Member member;

    @BeforeEach void member() {
        member = new Member("private-owner@example.com", "unused-secret", "비공개 회원명", Gender.FEMALE, 30,
                new BigDecimal("165"), new BigDecimal("60"), 1800, ActivityLevel.MODERATE);
        ReflectionTestUtils.setField(member, "id", 7L);
        when(members.require(7L)).thenReturn(member);
    }

    @Test void sparseContextCarriesNamesMealsAndExerciseWithoutInventingMissingDays() throws Exception {
        current(2, 1);
        var foodRows = List.of(food(START, MealType.LUNCH, "  국밥\n한 그릇  "), food(START, MealType.LUNCH, "김치"));
        var exerciseRows = List.of(exercise(END, "실내 자전거", ExerciseCategory.CARDIO, 30, 180));
        when(foods.findDiningObservations(7L, START, END, PageRequest.of(0, 40)))
                .thenReturn(foodRows);
        when(exercises.findDiningObservations(7L, START, END, PageRequest.of(0, 20)))
                .thenReturn(exerciseRows);
        var meal = meal(MealType.LUNCH, 1, 2);
        when(foods.aggregateAnalysisMeals(7L, START, END)).thenReturn(List.of(meal));

        var result = service.get(7L, START, END); var context = result.context();
        assertThat(context.foodObservationCount()).isEqualTo(2);
        assertThat(context.exerciseObservationCount()).isEqualTo(1);
        assertThat(context.foodObservationsTruncated()).isFalse();
        assertThat(context.exerciseObservationsTruncated()).isFalse();
        assertThat(context.foodObservations()).extracting(RecordAnalysisToolResult.FoodObservation::name)
                .containsExactly("국밥 한 그릇", "김치");
        assertThat(context.foodObservations().get(0).mealType()).isEqualTo("LUNCH");
        assertThat(context.exerciseObservations().get(0).category()).isEqualTo("CARDIO");
        assertThat(context.exerciseObservations().get(0).durationMinutes()).isEqualTo(30);
        assertThat(context.exerciseObservations().get(0).caloriesBurned()).isEqualTo(180);
        assertThat(context.meals()).singleElement().satisfies(value -> {
            assertThat(value.mealType()).isEqualTo("LUNCH"); assertThat(value.recordedDays()).isEqualTo(1);
            assertThat(value.recordCount()).isEqualTo(2); assertThat(value.protein()).isEqualByComparingTo("25");
        });
        assertThat(result.days().get(1).consumedCalories()).isNull();
        assertThat(result.days().get(1).exerciseMinutes()).isNull();
        String encoded = JsonMapper.builder().addModule(new JavaTimeModule()).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build().writeValueAsString(result);
        assertThat(encoded).doesNotContain("private-owner@example.com", "unused-secret", "비공개 회원명", "memberId", "foodMasterId");
        assertThatThrownBy(() -> context.foodObservations().clear()).isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> context.meals().clear()).isInstanceOf(UnsupportedOperationException.class);
        verify(foods, never()).save(any()); verify(exercises, never()).save(any()); verify(weights, never()).save(any());
    }

    @Test void mealTotalsKeepPartiallyUnknownNutrientsNullInsteadOfZero() {
        current(2, 0); var meal = meal(MealType.DINNER, 1, 2);
        when(meal.getProteinCount()).thenReturn(1L);
        when(foods.aggregateAnalysisMeals(7L, START, END)).thenReturn(List.of(meal));
        var result = service.get(7L, START, END).context().meals().get(0);
        assertThat(result.calories()).isEqualTo(700L);
        assertThat(result.protein()).isNull();
        assertThat(result.fat()).isEqualByComparingTo("15");
    }

    @Test void recentSamplesAreBoundedNamedAndExplicitlyIncompleteWhileTotalsStayComplete() {
        current(400, 200);
        String longName = "가".repeat(100);
        var foodRows = IntStream.range(0, 40).mapToObj(n -> food(END, MealType.SNACK, longName)).toList();
        var exerciseRows = IntStream.range(0, 20).mapToObj(n -> exercise(END, longName, null, null, null)).toList();
        when(foods.findDiningObservations(7L, START, END, PageRequest.of(0, 40)))
                .thenReturn(foodRows);
        when(exercises.findDiningObservations(7L, START, END, PageRequest.of(0, 20)))
                .thenReturn(exerciseRows);
        var result = service.get(7L, START, END); var context = result.context();
        assertThat(context.foodObservations()).hasSize(40).allSatisfy(value -> assertThat(value.name()).hasSize(80));
        assertThat(context.exerciseObservations()).hasSize(20).allSatisfy(value -> {
            assertThat(value.name()).hasSize(80); assertThat(value.durationMinutes()).isNull();
            assertThat(value.caloriesBurned()).isNull(); assertThat(value.category()).isNull();
        });
        assertThat(context.foodObservationCount()).isEqualTo(400); assertThat(context.foodObservationsTruncated()).isTrue();
        assertThat(context.exerciseObservationCount()).isEqualTo(200); assertThat(context.exerciseObservationsTruncated()).isTrue();
        assertThat(result.totals().foodRecordCount()).isEqualTo(400);
        assertThat(result.totals().consumedCalories()).isEqualTo(700L);
        verify(foods).findDiningObservations(7L, START, END, PageRequest.of(0, 40));
        verify(exercises).findDiningObservations(7L, START, END, PageRequest.of(0, 20));
    }

    @Test void aFullMonthWithMaximumNameSamplesStaysInsideTheProviderCharacterBudget() throws Exception {
        LocalDate end = START.plusDays(12), start = end.minusDays(30);
        var foodDays = IntStream.range(0, 31).mapToObj(n -> foodDay(start.plusDays(n), 10, 2000L)).toList();
        var exerciseDays = IntStream.range(0, 31).mapToObj(n -> exerciseDay(start.plusDays(n), 2)).toList();
        when(foods.aggregateAnalysisDays(7L, start, end)).thenReturn(foodDays);
        when(exercises.aggregateAnalysisDays(7L, start, end)).thenReturn(exerciseDays);
        String name = "한".repeat(80);
        var foodRows = IntStream.range(0, 40).mapToObj(n -> food(end, MealType.DINNER, name)).toList();
        var exerciseRows = IntStream.range(0, 20).mapToObj(n -> exercise(end, name, ExerciseCategory.STRENGTH, 30, 180)).toList();
        var mealRows = List.of(meal(MealType.BREAKFAST, 31, 80), meal(MealType.LUNCH, 31, 80),
                meal(MealType.DINNER, 31, 80), meal(MealType.SNACK, 31, 70));
        when(foods.findDiningObservations(7L, start, end, PageRequest.of(0, 40)))
                .thenReturn(foodRows);
        when(exercises.findDiningObservations(7L, start, end, PageRequest.of(0, 20)))
                .thenReturn(exerciseRows);
        when(foods.aggregateAnalysisMeals(7L, start, end)).thenReturn(mealRows);
        var weightRows = IntStream.range(0, 31).mapToObj(n -> new WeightRecord(member,
                start.plusDays(n), new BigDecimal("64.2"))).toList();
        when(weights.findByMemberIdAndDateBetweenOrderByDateAsc(7L, start, end, PageRequest.of(0, 32)))
                .thenReturn(weightRows);
        when(weights.findFirstByMemberIdAndDateLessThanEqualOrderByDateDesc(7L, end))
                .thenReturn(Optional.of(weightRows.get(30)));
        var result = service.get(7L, start, end);
        String encoded = JsonMapper.builder().addModule(new JavaTimeModule()).disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS).build().writeValueAsString(result);
        assertThat(encoded.length()).isLessThan(32_000);
        assertThat(result.context().meals()).hasSize(4);
        assertThat(result.days()).hasSize(31); assertThat(result.totals().foodRecordCount()).isEqualTo(310);
        assertThat(result.context().weight().observations()).hasSize(31);
        assertThat(result.context().weight().trend().recordedDays()).isEqualTo(31);
    }

    @Test void comparisonUsesImmediatelyPrecedingSameLengthRangeAndIndependentCoverage() {
        current(2, 0);
        var previous = foodDay(START.minusDays(5), 3, 900L);
        when(foods.aggregateAnalysisDays(7L, START.minusDays(7), START.minusDays(1)))
                .thenReturn(List.of(previous));
        var result = service.get(7L, START, END); var comparison = result.context().previousPeriod();
        assertThat(comparison.startDate()).isEqualTo(START.minusDays(7));
        assertThat(comparison.endDate()).isEqualTo(START.minusDays(1)); assertThat(comparison.totalDays()).isEqualTo(7);
        assertThat(comparison.totals().foodRecordedDays()).isEqualTo(1);
        assertThat(comparison.totals().foodRecordCount()).isEqualTo(3);
        assertThat(comparison.totals().consumedCalories()).isEqualTo(900L);
        assertThat(comparison.totals().exerciseRecordedDays()).isZero();
        assertThat(comparison.totals().burnedCalories()).isNull();
        verify(foods).aggregateAnalysisDays(7L, START.minusDays(7), START.minusDays(1));
        verify(exercises).aggregateAnalysisDays(7L, START.minusDays(7), START.minusDays(1));
    }

    @Test void monthToDateComparisonIsNotSilentlyThePreviousCalendarMonth() {
        LocalDate start = LocalDate.of(2026, 10, 1), end = start.plusDays(24);
        var previous = service.get(7L, start, end).context().previousPeriod();
        assertThat(previous.startDate()).isEqualTo(LocalDate.of(2026, 9, 6));
        assertThat(previous.endDate()).isEqualTo(LocalDate.of(2026, 9, 30));
        assertThat(previous.totalDays()).isEqualTo(25);
        assertThat(previous.totals().consumedCalories()).isNull();
    }

    @Test void weightIsScopedAsOfTheRangeEndAndGoalDirectionDoesNotInventAnInitialWeight() {
        when(weights.findFirstByMemberIdAndDateLessThanEqualOrderByDateDesc(7L, END))
                .thenReturn(Optional.of(new WeightRecord(member, END, new BigDecimal("64.2"))));
        var result = service.get(7L, START, END);
        assertThat(result.context().weight().currentWeight()).isEqualByComparingTo("64.2");
        assertThat(result.context().weight().recordedDate()).isEqualTo(END);
        assertThat(result.context().weight().goalDirection()).isEqualTo("LOSS");
        assertThat(result.profile().currentPeriodLatestWeight()).isEqualByComparingTo("64.2");
        verify(weights).findFirstByMemberIdAndDateLessThanEqualOrderByDateDesc(7L, END);
        when(weights.findFirstByMemberIdAndDateLessThanEqualOrderByDateDesc(7L, END)).thenReturn(Optional.empty());
        var absent = service.get(7L, START, END);
        assertThat(absent.context().weight().currentWeight()).isNull();
        assertThat(absent.context().weight().goalDirection()).isEqualTo("UNKNOWN");
    }

    @Test void aPrePeriodWeightIsDatedButDoesNotMasqueradeAsAWithinPeriodMeasurement() {
        when(weights.findFirstByMemberIdAndDateLessThanEqualOrderByDateDesc(7L, END))
                .thenReturn(Optional.of(new WeightRecord(member, START.minusDays(30), new BigDecimal("55"))));
        var result = service.get(7L, START, END);
        assertThat(result.profile().currentPeriodLatestWeight()).isNull();
        assertThat(result.context().weight().recordedDate()).isEqualTo(START.minusDays(30));
        assertThat(result.context().weight().goalDirection()).isEqualTo("GAIN");
    }

    @Test void otherMembersOrFutureWeightsAreRejectedEvenIfARepositoryReturnsInvalidData() {
        Member other = new Member("other@example.com", "unused", "other"); ReflectionTestUtils.setField(other, "id", 8L);
        when(weights.findFirstByMemberIdAndDateLessThanEqualOrderByDateDesc(7L, END))
                .thenReturn(Optional.of(new WeightRecord(other, END, new BigDecimal("60"))));
        assertThatThrownBy(() -> service.get(7L, START, END)).isInstanceOf(IllegalStateException.class);
        when(weights.findFirstByMemberIdAndDateLessThanEqualOrderByDateDesc(7L, END))
                .thenReturn(Optional.of(new WeightRecord(member, END.plusDays(1), new BigDecimal("60"))));
        assertThatThrownBy(() -> service.get(7L, START, END)).isInstanceOf(IllegalStateException.class);
    }

    @Test void outsideDatesBlankNamesAndImpossibleSampleCountsFailClosed() {
        current(1, 0);
        var outside = food(START.minusDays(1), MealType.LUNCH, "음식");
        var blank = food(START, MealType.LUNCH, " \n\t ");
        var impossible = List.of(food(START, MealType.LUNCH, "음식"), food(START, MealType.LUNCH, "추가"));
        when(foods.findDiningObservations(7L, START, END, PageRequest.of(0, 40)))
                .thenReturn(List.of(outside));
        assertThatThrownBy(() -> service.get(7L, START, END)).isInstanceOf(IllegalStateException.class);
        when(foods.findDiningObservations(7L, START, END, PageRequest.of(0, 40)))
                .thenReturn(List.of(blank));
        assertThatThrownBy(() -> service.get(7L, START, END)).isInstanceOf(IllegalStateException.class);
        when(foods.findDiningObservations(7L, START, END, PageRequest.of(0, 40)))
                .thenReturn(impossible);
        assertThatThrownBy(() -> service.get(7L, START, END)).isInstanceOf(IllegalStateException.class);
    }

    @Test void malformedOrDuplicateMealGroupsDoNotCreateAHealthyLookingPartialContext() {
        current(2, 0); var row = meal(MealType.DINNER, 1, 2);
        var invalid = meal(MealType.DINNER, 8, 2);
        when(foods.aggregateAnalysisMeals(7L, START, END)).thenReturn(List.of(row, row));
        assertThatThrownBy(() -> service.get(7L, START, END)).isInstanceOf(IllegalStateException.class);
        when(foods.aggregateAnalysisMeals(7L, START, END)).thenReturn(List.of(invalid));
        assertThatThrownBy(() -> service.get(7L, START, END)).isInstanceOf(IllegalStateException.class);
    }

    @Test void emptyContextAndLegacyConstructorRemainReadableAndReadOnly() {
        var result = service.get(7L, START, END);
        assertThat(result.context().foodObservations()).isEmpty(); assertThat(result.context().meals()).isEmpty();
        assertThat(result.context().foodObservationsTruncated()).isFalse();
        assertThat(result.context().exerciseObservationsTruncated()).isFalse();
        assertThat(result.context().previousPeriod().totals().foodRecordedDays()).isZero();
        var old = new RecordAnalysisToolResult(result.startDate(), result.endDate(), result.totalDays(), result.profile(), result.days(), result.totals());
        assertThat(old.context()).isNull();
        verify(foods, never()).save(any()); verify(exercises, never()).save(any()); verify(weights, never()).delete(any());
    }

    private void current(long foodCount, long exerciseCount) {
        List<FoodRecordRepository.RecordAnalysisDailyTotals> foodRows = foodCount == 0 ? List.of() : List.of(foodDay(START, foodCount, 700L));
        List<ExerciseRecordRepository.RecordAnalysisDailyTotals> exerciseRows = exerciseCount == 0 ? List.of() : List.of(exerciseDay(END, exerciseCount));
        when(foods.aggregateAnalysisDays(7L, START, END)).thenReturn(foodRows);
        when(exercises.aggregateAnalysisDays(7L, START, END)).thenReturn(exerciseRows);
    }
    private static FoodRecordRepository.RecordAnalysisDailyTotals foodDay(LocalDate date, long count, long calories) {
        var row = mock(FoodRecordRepository.RecordAnalysisDailyTotals.class);
        when(row.getDate()).thenReturn(date); when(row.getRecordCount()).thenReturn(count);
        when(row.getCaloriesCount()).thenReturn(count); when(row.getCalories()).thenReturn(calories);
        when(row.getCarbohydrateCount()).thenReturn(count); when(row.getCarbohydrate()).thenReturn(new BigDecimal("80"));
        when(row.getProteinCount()).thenReturn(count); when(row.getProtein()).thenReturn(new BigDecimal("25"));
        when(row.getFatCount()).thenReturn(count); when(row.getFat()).thenReturn(new BigDecimal("15")); return row;
    }
    private static ExerciseRecordRepository.RecordAnalysisDailyTotals exerciseDay(LocalDate date, long count) {
        var row = mock(ExerciseRecordRepository.RecordAnalysisDailyTotals.class);
        when(row.getDate()).thenReturn(date); when(row.getRecordCount()).thenReturn(count);
        when(row.getMinutesCount()).thenReturn(count); when(row.getMinutes()).thenReturn(30L);
        when(row.getCaloriesBurnedCount()).thenReturn(count); when(row.getCaloriesBurned()).thenReturn(180L); return row;
    }
    private static FoodRecordRepository.DiningFoodObservation food(LocalDate date, MealType meal, String name) {
        var row = mock(FoodRecordRepository.DiningFoodObservation.class);
        when(row.getDate()).thenReturn(date); when(row.getMealType()).thenReturn(meal); when(row.getFoodName()).thenReturn(name); return row;
    }
    private static ExerciseRecordRepository.DiningExerciseObservation exercise(LocalDate date, String name, ExerciseCategory category, Integer minutes, Integer calories) {
        var row = mock(ExerciseRecordRepository.DiningExerciseObservation.class);
        when(row.getDate()).thenReturn(date); when(row.getExerciseName()).thenReturn(name); when(row.getCategory()).thenReturn(category);
        when(row.getDurationMinutes()).thenReturn(minutes); when(row.getCaloriesBurned()).thenReturn(calories); return row;
    }
    private static FoodRecordRepository.RecordAnalysisMealTotals meal(MealType meal, long days, long count) {
        var row = mock(FoodRecordRepository.RecordAnalysisMealTotals.class);
        when(row.getMealType()).thenReturn(meal); when(row.getRecordedDays()).thenReturn(days); when(row.getRecordCount()).thenReturn(count);
        when(row.getCaloriesCount()).thenReturn(count); when(row.getCalories()).thenReturn(700L);
        when(row.getCarbohydrateCount()).thenReturn(count); when(row.getCarbohydrate()).thenReturn(new BigDecimal("80"));
        when(row.getProteinCount()).thenReturn(count); when(row.getProtein()).thenReturn(new BigDecimal("25"));
        when(row.getFatCount()).thenReturn(count); when(row.getFat()).thenReturn(new BigDecimal("15")); return row;
    }
}
