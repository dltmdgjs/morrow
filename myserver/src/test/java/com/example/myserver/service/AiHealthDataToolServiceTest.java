package com.example.myserver.service;

import com.example.myserver.domain.exercise.ExerciseRecord;
import com.example.myserver.domain.food.FoodRecord;
import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.member.Member;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.dto.chat.tool.AiChatToolDateRangeRequest;
import com.example.myserver.dto.chat.tool.AiChatToolDateRequest;
import com.example.myserver.dto.exercise.ExerciseRecordResponse;
import com.example.myserver.dto.food.FoodRecordResponse;
import com.example.myserver.dto.health.HealthSummaryResponse;
import com.example.myserver.dto.health.WeightTrend;
import com.example.myserver.dto.record.DailyRecordResponse;
import com.example.myserver.dto.weight.WeightRecordResponse;
import com.example.myserver.repository.ExerciseRecordRepository;
import com.example.myserver.repository.FoodRecordRepository;
import com.example.myserver.repository.WeightRecordRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Pageable;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AiHealthDataToolServiceTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 8, 23);

    private WeightRecordRepository weights;
    private FoodRecordRepository foods;
    private ExerciseRecordRepository exercises;
    private DailyRecordService dailyRecords;
    private HealthSummaryService healthSummaries;
    private AiHealthDataToolService service;
    private Member member;

    @BeforeEach
    void setUp() {
        weights = mock(WeightRecordRepository.class);
        foods = mock(FoodRecordRepository.class);
        exercises = mock(ExerciseRecordRepository.class);
        dailyRecords = mock(DailyRecordService.class);
        healthSummaries = mock(HealthSummaryService.class);
        Clock clock = Clock.fixed(
                Instant.parse("2026-08-23T00:00:00Z"), ZoneId.of("Asia/Seoul"));
        service = new AiHealthDataToolService(
                weights, foods, exercises, dailyRecords, healthSummaries, clock);
        member = new Member("tool-unit@example.com", "encoded", "Tool 회원");
    }

    @Test
    void weightHistoryUsesOneBoundedQueryAndReturnsFactsOnly() {
        LocalDate start = TODAY.minusDays(2);
        when(weights.findByMemberIdAndDateBetweenOrderByDateAsc(
                eq(7L), eq(start), eq(TODAY), any(Pageable.class)))
                .thenReturn(List.of(
                        new WeightRecord(member, start, decimal("72.30")),
                        new WeightRecord(member, TODAY, decimal("70.10"))));

        var result = service.getWeightHistory(
                7L, range(start, TODAY));

        assertThat(result.recordCount()).isEqualTo(2);
        assertThat(result.returnedCount()).isEqualTo(2);
        assertThat(result.truncated()).isFalse();
        assertThat(result.firstWeight()).isEqualByComparingTo("72.30");
        assertThat(result.latestWeight()).isEqualByComparingTo("70.10");
        assertThat(result.change()).isEqualByComparingTo("-2.20");
        assertThat(result.records()).extracting(record -> record.date())
                .containsExactly(start, TODAY);
        verify(weights).findByMemberIdAndDateBetweenOrderByDateAsc(
                eq(7L), eq(start), eq(TODAY),
                org.mockito.ArgumentMatchers.argThat(
                        pageable -> pageable.getPageSize()
                                == AiHealthDataToolService.MAX_WEIGHT_RECORDS + 1));
        verify(weights, never()).findFirstByMemberIdAndDateBeforeOrderByDateDesc(
                anyLong(), any(LocalDate.class));
    }

    @Test
    void foodAndExerciseReturnExactCountAndTruncationMetadata() {
        LocalDate start = TODAY.minusDays(6);
        FoodRecord food = new FoodRecord(
                member, start, MealType.LUNCH, "김밥", BigDecimal.ONE,
                520, decimal("75"), decimal("16"), decimal("14"));
        ExerciseRecord exercise = new ExerciseRecord(member, TODAY, "러닝", 30, 344);
        when(foods.countByMemberIdAndDateBetween(7L, start, TODAY)).thenReturn(250L);
        when(foods.findByMemberIdAndDateBetweenOrderByDateAscIdAsc(
                eq(7L), eq(start), eq(TODAY), any(Pageable.class)))
                .thenReturn(List.of(food));
        when(exercises.countByMemberIdAndDateBetween(7L, start, TODAY)).thenReturn(220L);
        when(exercises.findByMemberIdAndDateBetweenOrderByDateAscIdAsc(
                eq(7L), eq(start), eq(TODAY), any(Pageable.class)))
                .thenReturn(List.of(exercise));

        var foodResult = service.getFoodRecords(7L, range(start, TODAY));
        var exerciseResult = service.getExerciseRecords(7L, range(start, TODAY));

        assertThat(foodResult.recordCount()).isEqualTo(250L);
        assertThat(foodResult.returnedCount()).isOne();
        assertThat(foodResult.truncated()).isTrue();
        assertThat(foodResult.records()).singleElement().satisfies(record -> {
            assertThat(record.foodName()).isEqualTo("김밥");
            assertThat(record.calories()).isEqualTo(520);
        });
        assertThat(exerciseResult.recordCount()).isEqualTo(220L);
        assertThat(exerciseResult.returnedCount()).isOne();
        assertThat(exerciseResult.truncated()).isTrue();
        assertThat(exerciseResult.records()).singleElement().satisfies(record -> {
            assertThat(record.exerciseName()).isEqualTo("러닝");
            assertThat(record.durationMinutes()).isEqualTo(30);
            assertThat(record.caloriesBurned()).isEqualTo(344);
        });
        verify(foods).findByMemberIdAndDateBetweenOrderByDateAscIdAsc(
                eq(7L), eq(start), eq(TODAY),
                org.mockito.ArgumentMatchers.argThat(
                        pageable -> pageable.getPageSize()
                                == AiHealthDataToolService.MAX_FOOD_RECORDS));
        verify(exercises).findByMemberIdAndDateBetweenOrderByDateAscIdAsc(
                eq(7L), eq(start), eq(TODAY),
                org.mockito.ArgumentMatchers.argThat(
                        pageable -> pageable.getPageSize()
                                == AiHealthDataToolService.MAX_EXERCISE_RECORDS));
    }

    @Test
    void dailyRecordReusesExistingPolicyButRemovesInternalIdsAndSnapshots() {
        DailyRecordResponse source = new DailyRecordResponse(
                TODAY,
                new WeightRecordResponse(91L, TODAY, decimal("70.20"), decimal("-0.30")),
                new DailyRecordResponse.NutritionSummary(
                        520, decimal("75"), decimal("16"), decimal("14")),
                new DailyRecordResponse.ExerciseSummary(344, 30),
                List.of(new FoodRecordResponse(
                        92L, TODAY, MealType.LUNCH, "김밥", BigDecimal.ONE,
                        520, decimal("75"), decimal("16"), decimal("14"),
                        1001L, null)),
                List.of(new ExerciseRecordResponse(
                        93L, TODAY, "러닝", 30, 344,
                        2001L, decimal("8.00"), decimal("70.20"))));
        when(dailyRecords.get(7L, TODAY)).thenReturn(source);

        var result = service.getDailyRecord(
                7L, new AiChatToolDateRequest(TODAY.toString()));

        assertThat(result.weight()).isEqualByComparingTo("70.20");
        assertThat(result.nutrition().totalCalories()).isEqualTo(520);
        assertThat(result.exercise().totalCaloriesBurned()).isEqualTo(344);
        assertThat(result.foodRecordCount()).isOne();
        assertThat(result.foodReturnedCount()).isOne();
        assertThat(result.foodTruncated()).isFalse();
        assertThat(result.foods()).singleElement()
                .extracting(record -> record.foodName()).isEqualTo("김밥");
        assertThat(result.exerciseRecordCount()).isOne();
        assertThat(result.exerciseReturnedCount()).isOne();
        assertThat(result.exerciseTruncated()).isFalse();
        assertThat(result.exercises()).singleElement()
                .extracting(record -> record.exerciseName()).isEqualTo("러닝");
        verify(dailyRecords).get(7L, TODAY);
    }

    @Test
    void healthSummaryDelegatesToExistingSummaryServiceWithoutRecalculation() {
        LocalDate start = TODAY.minusDays(6);
        HealthSummaryResponse source = summary(start, TODAY);
        when(healthSummaries.get(7L, start, TODAY)).thenReturn(source);

        var result = service.getHealthSummary(7L, range(start, TODAY));

        assertThat(result.period()).isSameAs(source.period());
        assertThat(result.weight()).isSameAs(source.weight());
        assertThat(result.nutrition()).isSameAs(source.nutrition());
        assertThat(result.exercise()).isSameAs(source.exercise());
        assertThat(result.recordSummary()).isSameAs(source.recordSummary());
        verify(healthSummaries).get(7L, start, TODAY);
    }

    @Test
    void dateValidationIsIsoInclusiveBoundedAndRejectsFutureDates() {
        LocalDate allowedWeightStart = TODAY.minusDays(365);
        when(weights.findByMemberIdAndDateBetweenOrderByDateAsc(
                eq(7L), eq(allowedWeightStart), eq(TODAY), any(Pageable.class)))
                .thenReturn(List.of());
        service.getWeightHistory(7L, range(allowedWeightStart, TODAY));

        assertThatThrownBy(() -> service.getWeightHistory(
                7L, range(TODAY.minusDays(366), TODAY)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("366일");
        assertThatThrownBy(() -> service.getFoodRecords(
                7L, range(TODAY.minusDays(90), TODAY)))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("90일");
        assertThatThrownBy(() -> service.getExerciseRecords(
                7L, new AiChatToolDateRangeRequest("2026/08/01", TODAY.toString())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("yyyy-MM-dd");
        assertThatThrownBy(() -> service.getHealthSummary(
                7L, range(TODAY, TODAY.minusDays(1))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("늦을 수 없습니다");
        assertThatThrownBy(() -> service.getDailyRecord(
                7L, new AiChatToolDateRequest(TODAY.plusDays(1).toString())))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("미래");
        verify(foods, never()).countByMemberIdAndDateBetween(
                anyLong(), any(LocalDate.class), any(LocalDate.class));
        verify(exercises, never()).countByMemberIdAndDateBetween(
                anyLong(), any(LocalDate.class), any(LocalDate.class));
    }

    @Test
    void currentPeriodRangeClampsOnlyItsFutureEndToToday() {
        LocalDate start = TODAY.minusDays(7);
        when(foods.findByMemberIdAndDateBetweenOrderByDateAscIdAsc(
                eq(7L), eq(start), eq(TODAY), any(Pageable.class)))
                .thenReturn(List.of());

        var result = service.getFoodRecords(
                7L, range(start, TODAY.plusDays(8)));

        assertThat(result.startDate()).isEqualTo(start);
        assertThat(result.endDate()).isEqualTo(TODAY);
        verify(foods).countByMemberIdAndDateBetween(7L, start, TODAY);
        verify(foods).findByMemberIdAndDateBetweenOrderByDateAscIdAsc(
                eq(7L), eq(start), eq(TODAY), any(Pageable.class));
        assertThatThrownBy(() -> service.getFoodRecords(
                7L, range(TODAY.plusDays(1), TODAY.plusDays(8))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("미래");
    }

    @Test
    void everyPublicToolMethodDeclaresReadOnlyTransaction() throws Exception {
        for (Method method : List.of(
                method("getWeightHistory", AiChatToolDateRangeRequest.class),
                method("getFoodRecords", AiChatToolDateRangeRequest.class),
                method("getExerciseRecords", AiChatToolDateRangeRequest.class),
                method("getDailyRecord", AiChatToolDateRequest.class),
                method("getHealthSummary", AiChatToolDateRangeRequest.class))) {
            Transactional transactional = method.getAnnotation(Transactional.class);
            assertThat(transactional).isNotNull();
            assertThat(transactional.readOnly()).isTrue();
        }
    }

    private Method method(String name, Class<?> requestType) throws Exception {
        return AiHealthDataToolService.class.getMethod(name, Long.class, requestType);
    }

    private AiChatToolDateRangeRequest range(LocalDate start, LocalDate end) {
        return new AiChatToolDateRangeRequest(start.toString(), end.toString());
    }

    private static BigDecimal decimal(String value) {
        return new BigDecimal(value);
    }

    private static HealthSummaryResponse summary(LocalDate start, LocalDate end) {
        return new HealthSummaryResponse(
                new HealthSummaryResponse.Period(start, end, 7),
                new HealthSummaryResponse.WeightSummary(
                        decimal("71"), decimal("70"), decimal("-1"), null, null,
                        WeightTrend.DOWN),
                new HealthSummaryResponse.NutritionSummary(
                        decimal("100"), decimal("200"), null, null,
                        decimal("10"), decimal("20"), decimal("5")),
                new HealthSummaryResponse.ExerciseSummary(
                        2, 3, 60, decimal("30"), 500),
                new HealthSummaryResponse.RecordSummary(
                        2, 2, 2, decimal("28.6"), decimal("28.6")));
    }
}
