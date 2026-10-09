package com.example.myserver.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import com.example.myserver.domain.member.Member;
import com.example.myserver.exception.MemberNotFoundException;
import com.example.myserver.repository.ExerciseRecordRepository;
import com.example.myserver.repository.FoodRecordRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

class RecordAnalysisServiceTest {
    private static final LocalDate START = LocalDate.of(2026, 10, 1);
    private final MemberService members = mock(MemberService.class);
    private final FoodRecordRepository foods = mock(FoodRecordRepository.class);
    private final ExerciseRecordRepository exercises = mock(ExerciseRecordRepository.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-10-31T00:00:00Z"), ZoneOffset.UTC);
    private final RecordAnalysisService service = new RecordAnalysisService(members, foods, exercises, clock);

    @BeforeEach void member() {
        when(members.require(7L)).thenReturn(new Member("analysis@example.com", "unused", "회원"));
    }

    @Test void emptyDaysPreserveMissingMeasurementsAndNeverExposePlaceholderProfile() {
        var result = service.get(7L, START, START.plusDays(6));
        assertThat(result.totalDays()).isEqualTo(7);
        assertThat(result.days()).hasSize(7).allSatisfy(day -> {
            assertThat(day.foodRecordCount()).isZero();
            assertThat(day.exerciseRecordCount()).isZero();
            assertThat(day.consumedCalories()).isNull();
            assertThat(day.carbohydrate()).isNull();
            assertThat(day.protein()).isNull();
            assertThat(day.fat()).isNull();
            assertThat(day.exerciseMinutes()).isNull();
            assertThat(day.burnedCalories()).isNull();
        });
        assertThat(result.totals().foodRecordedDays()).isZero();
        assertThat(result.totals().exerciseRecordedDays()).isZero();
        assertThat(result.totals().consumedCalories()).isNull();
        assertThat(result.totals().exerciseMinutes()).isNull();
        assertThat(result.totals().burnedCalories()).isNull();
        assertThat(result.profile().profileCompleted()).isFalse();
        assertThat(result.profile().gender()).isNull();
        assertThat(result.profile().age()).isNull();
        assertThat(result.profile().height()).isNull();
        assertThat(result.profile().dailyCalorieGoal()).isNull();
        assertThat(result.profile().goalWeight()).isNull();
        assertThat(result.profile().activityLevel()).isNull();
        assertThatThrownBy(() -> result.days().clear()).isInstanceOf(UnsupportedOperationException.class);
    }

    @Test void anyMissingMeasurementInvalidatesOnlyThatFieldAtDailyAndPeriodLevels() {
        var completeFood = food(START, 2, 2, 100L, 2, "10", 2, "4", 2, "2");
        var partialFood = food(START.plusDays(1), 3, 2, 90L, 3, "30", 2, "5", 3, "6");
        when(foods.aggregateAnalysisDays(7L, START, START.plusDays(2))).thenReturn(List.of(completeFood, partialFood));
        var completeExercise = exercise(START, 2, 2, 60L, 2, 400L);
        var partialExercise = exercise(START.plusDays(2), 3, 2, 40L, 3, 500L);
        when(exercises.aggregateAnalysisDays(7L, START, START.plusDays(2)))
                .thenReturn(List.of(completeExercise, partialExercise));

        var result = service.get(7L, START, START.plusDays(2));
        assertThat(result.days().get(1).consumedCalories()).isNull();
        assertThat(result.days().get(1).protein()).isNull();
        assertThat(result.days().get(1).carbohydrate()).isEqualByComparingTo("30");
        assertThat(result.days().get(1).fat()).isEqualByComparingTo("6");
        assertThat(result.days().get(2).exerciseMinutes()).isNull();
        assertThat(result.days().get(2).burnedCalories()).isEqualTo(500L);
        assertThat(result.totals().foodRecordCount()).isEqualTo(5);
        assertThat(result.totals().exerciseRecordCount()).isEqualTo(5);
        assertThat(result.totals().foodRecordedDays()).isEqualTo(2);
        assertThat(result.totals().exerciseRecordedDays()).isEqualTo(2);
        assertThat(result.totals().consumedCalories()).isNull();
        assertThat(result.totals().protein()).isNull();
        assertThat(result.totals().exerciseMinutes()).isNull();
        assertThat(result.totals().carbohydrate()).isEqualByComparingTo("40");
        assertThat(result.totals().fat()).isEqualByComparingTo("8");
        assertThat(result.totals().burnedCalories()).isEqualTo(900L);
    }

    @Test void observedZeroIsKeptAndUnrecordedDaysDoNotMakeRecordedTotalsMissing() {
        var zeroFood = food(START, 1, 1, 0L, 1, "0", 1, "0", 1, "0");
        var zeroExercise = exercise(START, 1, 1, 0L, 1, 0L);
        when(foods.aggregateAnalysisDays(7L, START, START.plusDays(1)))
                .thenReturn(List.of(zeroFood));
        when(exercises.aggregateAnalysisDays(7L, START, START.plusDays(1)))
                .thenReturn(List.of(zeroExercise));
        var result = service.get(7L, START, START.plusDays(1));
        assertThat(result.days().get(0).consumedCalories()).isZero();
        assertThat(result.days().get(0).exerciseMinutes()).isZero();
        assertThat(result.days().get(0).burnedCalories()).isZero();
        assertThat(result.days().get(1).consumedCalories()).isNull();
        assertThat(result.days().get(1).exerciseMinutes()).isNull();
        assertThat(result.totals().consumedCalories()).isZero();
        assertThat(result.totals().carbohydrate()).isZero();
        assertThat(result.totals().exerciseMinutes()).isZero();
        assertThat(result.totals().burnedCalories()).isZero();
        assertThat(result.totals().foodRecordedDays()).isEqualTo(1);
        assertThat(result.totals().exerciseRecordedDays()).isEqualTo(1);
    }

    @Test void rejectsInvalidIdentityAndNullReversedOrOverThirtyOneDayRangesBeforeReading() {
        assertThatThrownBy(() -> service.get(null, START, START)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.get(0L, START, START)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.get(7L, null, START)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.get(7L, START, null)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.get(7L, START, START.minusDays(1))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.get(7L, START.minusDays(31), START)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.get(7L, LocalDate.of(2026, 11, 1), LocalDate.of(2026, 11, 1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.get(7L, LocalDate.of(2026, 10, 31), LocalDate.of(2026, 11, 1)))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(foods, exercises);
        verify(members, never()).require(any());
    }

    @Test void aFailedReadDoesNotProduceAnEmptyOrPartiallySuccessfulSnapshot() {
        when(foods.aggregateAnalysisDays(7L, START, START)).thenThrow(new IllegalStateException("offline fixture"));
        assertThatThrownBy(() -> service.get(7L, START, START)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(exercises);
    }

    @Test void aMissingMemberCannotReadEitherRecordSource() {
        when(members.require(99L)).thenThrow(new MemberNotFoundException());
        assertThatThrownBy(() -> service.get(99L, START, START)).isInstanceOf(MemberNotFoundException.class);
        verifyNoInteractions(foods, exercises);
    }

    @Test void invalidOutOfRangeOrDuplicateRowsFailClosed() {
        var outside = food(START.minusDays(1), 1, 1, 10L, 1, "1", 1, "1", 1, "1");
        when(foods.aggregateAnalysisDays(7L, START, START)).thenReturn(List.of(outside));
        assertThatThrownBy(() -> service.get(7L, START, START)).isInstanceOf(IllegalStateException.class);
        var duplicate = food(START, 1, 1, 10L, 1, "1", 1, "1", 1, "1");
        when(foods.aggregateAnalysisDays(7L, START, START)).thenReturn(List.of(duplicate, duplicate));
        assertThatThrownBy(() -> service.get(7L, START, START)).isInstanceOf(IllegalStateException.class);
    }

    @Test void serviceEntryPointIsReadOnly() throws Exception {
        var transaction = RecordAnalysisService.class.getMethod("get", Long.class, LocalDate.class, LocalDate.class)
                .getAnnotation(Transactional.class);
        assertThat(transaction).isNotNull();
        assertThat(transaction.readOnly()).isTrue();
    }

    @Test void allUnpublishedValuesStayUnknownEvenWhenSqlCouldOtherwiseProduceZero() {
        var unpublishedFood = food(START, 2, 0, 0L, 0, "0", 0, "0", 0, "0");
        var unpublishedExercise = exercise(START, 2, 0, 0L, 0, 0L);
        when(foods.aggregateAnalysisDays(7L, START, START))
                .thenReturn(List.of(unpublishedFood));
        when(exercises.aggregateAnalysisDays(7L, START, START))
                .thenReturn(List.of(unpublishedExercise));
        var result = service.get(7L, START, START);
        assertThat(result.days().get(0).foodRecordCount()).isEqualTo(2);
        assertThat(result.days().get(0).exerciseRecordCount()).isEqualTo(2);
        assertThat(result.days().get(0).consumedCalories()).isNull();
        assertThat(result.days().get(0).carbohydrate()).isNull();
        assertThat(result.days().get(0).protein()).isNull();
        assertThat(result.days().get(0).fat()).isNull();
        assertThat(result.days().get(0).exerciseMinutes()).isNull();
        assertThat(result.days().get(0).burnedCalories()).isNull();
        assertThat(result.totals().consumedCalories()).isNull();
        assertThat(result.totals().carbohydrate()).isNull();
        assertThat(result.totals().protein()).isNull();
        assertThat(result.totals().fat()).isNull();
        assertThat(result.totals().exerciseMinutes()).isNull();
        assertThat(result.totals().burnedCalories()).isNull();
        assertThat(result.totals().foodRecordedDays()).isEqualTo(1);
        assertThat(result.totals().exerciseRecordedDays()).isEqualTo(1);
    }

    @Test void futureValidationUsesSeoulDateEvenWithAUtcClock() {
        var afterMidnight = new RecordAnalysisService(members, foods, exercises,
                Clock.fixed(Instant.parse("2026-10-31T15:01:00Z"), ZoneOffset.UTC));
        LocalDate seoulToday = LocalDate.of(2026, 11, 1);
        assertThat(afterMidnight.get(7L, seoulToday, seoulToday).startDate()).isEqualTo(seoulToday);
        assertThatThrownBy(() -> afterMidnight.get(7L, seoulToday, seoulToday.plusDays(1)))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static FoodRecordRepository.RecordAnalysisDailyTotals food(LocalDate date, long records,
            long caloriesCount, Long calories, long carbCount, String carb, long proteinCount,
            String protein, long fatCount, String fat) {
        var row = mock(FoodRecordRepository.RecordAnalysisDailyTotals.class);
        when(row.getDate()).thenReturn(date);
        when(row.getRecordCount()).thenReturn(records);
        when(row.getCaloriesCount()).thenReturn(caloriesCount);
        when(row.getCalories()).thenReturn(calories);
        when(row.getCarbohydrateCount()).thenReturn(carbCount);
        when(row.getCarbohydrate()).thenReturn(new BigDecimal(carb));
        when(row.getProteinCount()).thenReturn(proteinCount);
        when(row.getProtein()).thenReturn(new BigDecimal(protein));
        when(row.getFatCount()).thenReturn(fatCount);
        when(row.getFat()).thenReturn(new BigDecimal(fat));
        return row;
    }

    private static ExerciseRecordRepository.RecordAnalysisDailyTotals exercise(LocalDate date,
            long records, long minutesCount, Long minutes, long caloriesCount, Long calories) {
        var row = mock(ExerciseRecordRepository.RecordAnalysisDailyTotals.class);
        when(row.getDate()).thenReturn(date);
        when(row.getRecordCount()).thenReturn(records);
        when(row.getMinutesCount()).thenReturn(minutesCount);
        when(row.getMinutes()).thenReturn(minutes);
        when(row.getCaloriesBurnedCount()).thenReturn(caloriesCount);
        when(row.getCaloriesBurned()).thenReturn(calories);
        return row;
    }
}
