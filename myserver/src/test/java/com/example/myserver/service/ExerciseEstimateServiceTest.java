package com.example.myserver.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import com.example.myserver.domain.exercise.ExerciseCategory;
import com.example.myserver.domain.exercise.ExerciseInputType;
import com.example.myserver.domain.exercise.ExerciseMaster;
import com.example.myserver.domain.member.Member;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.dto.exercise.ExerciseBodyWeightSource;
import com.example.myserver.dto.exercise.ExerciseMasterRecordRequest;
import com.example.myserver.exception.ExerciseWeightRequiredException;
import com.example.myserver.repository.WeightRecordRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

/** Pure unit tests: no Spring context, database, or external service. */
@ExtendWith(MockitoExtension.class)
class ExerciseEstimateServiceTest {
    private static final Long MEMBER_ID = 11L;
    private static final Long MASTER_ID = 101L;
    private static final LocalDate DATE = LocalDate.of(2026, 9, 16);
    private static final LocalDate TODAY = DATE.plusDays(3);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    // At midnight in Seoul it is still the previous calendar day in UTC.
    private static final Clock CLOCK = Clock.fixed(TODAY.atStartOfDay(SEOUL).toInstant(), SEOUL);

    @Mock MemberService members;
    @Mock ExerciseMasterService masters;
    @Mock WeightRecordRepository weights;
    @Mock Member member;
    private ExerciseEstimateService estimates;

    @BeforeEach
    void setUp() {
        estimates = new ExerciseEstimateService(
                members, masters, weights, new ExerciseCalorieCalculationService(), CLOCK);
        when(members.require(MEMBER_ID)).thenReturn(member);
        when(masters.requireActive(MASTER_ID)).thenReturn(new ExerciseMaster(
                MASTER_ID, "러닝", "러닝", ExerciseCategory.CARDIO,
                new BigDecimal("8.5"), ExerciseInputType.DURATION, true));
    }

    @Test
    void sameDayMeasurementKeepsExistingCalculationAndReportsItsDate() {
        when(weights.findFirstByMemberIdAndDateLessThanEqualOrderByDateDesc(MEMBER_ID, DATE))
                .thenReturn(Optional.of(measurement(DATE, "77.5")));

        var result = estimates.estimate(MEMBER_ID, request(DATE));

        assertThat(result.bodyWeightUsed()).isEqualByComparingTo("77.5");
        assertThat(result.estimatedCalories()).isEqualTo(346);
        assertThat(result.bodyWeightRecordedDate()).isEqualTo(DATE);
        assertThat(result.bodyWeightSource()).isEqualTo(ExerciseBodyWeightSource.SAME_DAY);
        verify(weights, never()).findFirstByMemberIdAndDateAfterAndDateLessThanEqualOrderByDateAsc(
                anyLong(), any(), any());
    }

    @Test
    void existingPreviousMeasurementAlwaysWinsWithoutReadingLaterRecords() {
        when(weights.findFirstByMemberIdAndDateLessThanEqualOrderByDateDesc(MEMBER_ID, DATE))
                .thenReturn(Optional.of(measurement(DATE.minusDays(20), "70")));

        var result = estimates.estimate(MEMBER_ID, request(DATE));

        assertThat(result.bodyWeightUsed()).isEqualByComparingTo("70");
        assertThat(result.bodyWeightRecordedDate()).isEqualTo(DATE.minusDays(20));
        assertThat(result.bodyWeightSource()).isEqualTo(ExerciseBodyWeightSource.PREVIOUS_RECORD);
        verify(weights, never()).findFirstByMemberIdAndDateAfterAndDateLessThanEqualOrderByDateAsc(
                anyLong(), any(), any());
    }

    @Test
    void missingPreviousMeasurementUsesBoundedEarliestLaterMeasurement() {
        when(weights.findFirstByMemberIdAndDateAfterAndDateLessThanEqualOrderByDateAsc(
                MEMBER_ID, DATE, TODAY)).thenReturn(Optional.of(measurement(DATE.plusDays(1), "70")));

        var result = estimates.estimate(MEMBER_ID, request(DATE));

        assertThat(result.bodyWeightUsed()).isEqualByComparingTo("70");
        assertThat(result.estimatedCalories()).isEqualTo(312);
        assertThat(result.bodyWeightRecordedDate()).isEqualTo(DATE.plusDays(1));
        assertThat(result.bodyWeightSource()).isEqualTo(ExerciseBodyWeightSource.NEXT_RECORD);
        verify(weights).findFirstByMemberIdAndDateAfterAndDateLessThanEqualOrderByDateAsc(
                MEMBER_ID, DATE, TODAY);
    }

    @Test
    void todayIsIncludedAsLaterMeasurementUsingInjectedClockZone() {
        when(weights.findFirstByMemberIdAndDateAfterAndDateLessThanEqualOrderByDateAsc(
                MEMBER_ID, DATE, TODAY)).thenReturn(Optional.of(measurement(TODAY, "71")));

        var result = estimates.estimate(MEMBER_ID, request(DATE));

        assertThat(result.bodyWeightRecordedDate()).isEqualTo(TODAY);
        assertThat(result.bodyWeightSource()).isEqualTo(ExerciseBodyWeightSource.NEXT_RECORD);
        verify(weights).findFirstByMemberIdAndDateAfterAndDateLessThanEqualOrderByDateAsc(
                MEMBER_ID, DATE, TODAY);
    }

    @Test
    void noUsableMeasurementThrowsOnlyDedicatedWeightRequiredError() {
        assertThatThrownBy(() -> estimates.estimate(MEMBER_ID, request(DATE)))
                .isInstanceOfSatisfying(ExerciseWeightRequiredException.class, error -> {
                    assertThat(error.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(error.getMessage()).contains("체중 기록");
                    assertThat(ExerciseWeightRequiredException.CODE).isEqualTo("EXERCISE_WEIGHT_REQUIRED");
                });
        verify(weights).findFirstByMemberIdAndDateLessThanEqualOrderByDateDesc(MEMBER_ID, DATE);
        verify(weights).findFirstByMemberIdAndDateAfterAndDateLessThanEqualOrderByDateAsc(
                MEMBER_ID, DATE, TODAY);
        verifyNoMoreInteractions(weights);
    }

    @Test
    void laterLookupNeverRequestsDatesBeyondTodayOrAnotherMember() {
        assertThatThrownBy(() -> estimates.resolve(MEMBER_ID, request(TODAY)))
                .isInstanceOf(ExerciseWeightRequiredException.class);

        verify(weights).findFirstByMemberIdAndDateLessThanEqualOrderByDateDesc(MEMBER_ID, TODAY);
        verify(weights).findFirstByMemberIdAndDateAfterAndDateLessThanEqualOrderByDateAsc(
                MEMBER_ID, TODAY, TODAY);
        verifyNoMoreInteractions(weights);
    }

    @Test
    void sharedResolveReturnsSameWeightAndProvenanceUsedByRecordCreateAndUpdate() {
        when(weights.findFirstByMemberIdAndDateAfterAndDateLessThanEqualOrderByDateAsc(
                MEMBER_ID, DATE, TODAY)).thenReturn(Optional.of(measurement(DATE.plusDays(2), "70")));

        var result = estimates.resolve(MEMBER_ID, request(DATE));

        assertThat(result.member()).isSameAs(member);
        assertThat(result.master().getId()).isEqualTo(MASTER_ID);
        assertThat(result.durationMinutes()).isEqualTo(30);
        assertThat(result.bodyWeightUsed()).isEqualByComparingTo("70");
        assertThat(result.estimatedCalories()).isEqualTo(312);
        assertThat(result.bodyWeightRecordedDate()).isEqualTo(DATE.plusDays(2));
        assertThat(result.bodyWeightSource()).isEqualTo(ExerciseBodyWeightSource.NEXT_RECORD);
    }

    private WeightRecord measurement(LocalDate date, String weight) {
        return new WeightRecord(member, date, new BigDecimal(weight));
    }

    private static ExerciseMasterRecordRequest request(LocalDate date) {
        return new ExerciseMasterRecordRequest(date, MASTER_ID, 30);
    }
}
