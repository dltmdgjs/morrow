package com.example.myserver.service;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.domain.member.Member;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.dto.chat.tool.RecordAnalysisToolResult.WeightContext;
import com.example.myserver.dto.chat.tool.RecordAnalysisToolResult.WeightObservation;
import com.example.myserver.repository.ExerciseRecordRepository;
import com.example.myserver.repository.FoodRecordRepository;
import com.example.myserver.repository.WeightRecordRepository;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

/** Period weight changes use measured endpoints, never inferred daily values or a pre-period baseline. */
class RecordAnalysisWeightContextTest {
    private static final LocalDate START = LocalDate.of(2026, 10, 1);
    private static final LocalDate END = START.plusDays(24);
    private static final PageRequest BOUND = PageRequest.of(0, 32);
    private final MemberService members = mock(MemberService.class);
    private final FoodRecordRepository foods = mock(FoodRecordRepository.class);
    private final ExerciseRecordRepository exercises = mock(ExerciseRecordRepository.class);
    private final WeightRecordRepository weights = mock(WeightRecordRepository.class);
    private final RecordAnalysisService service = new RecordAnalysisService(members, foods, exercises, weights,
            Clock.fixed(Instant.parse("2026-10-31T00:00:00Z"), ZoneOffset.UTC));
    private Member member;

    @BeforeEach void member() {
        member = new Member("weight-fixture@example.invalid", "unused", "가상 기록", Gender.FEMALE, 31,
                new BigDecimal("167"), new BigDecimal("67"), 1900, ActivityLevel.LIGHT);
        ReflectionTestUtils.setField(member, "id", 7L);
        when(members.require(7L)).thenReturn(member);
    }

    @Test void datedMeasuredEndpointsProvideSignedChangeAndDistanceToTheSameCurrentGoal() {
        var first = row(START.plusDays(2), "72.40");
        var middle = row(START.plusDays(11), "71.90");
        var last = row(END.minusDays(1), "71.20");
        history(first, middle, last);
        var context = service.get(7L, START, END).context().weight();
        assertThat(context.currentWeight()).isEqualByComparingTo("71.2");
        assertThat(context.recordedDate()).isEqualTo(END.minusDays(1));
        assertThat(context.goalDirection()).isEqualTo("LOSS");
        assertThat(context.observations()).extracting(WeightObservation::date)
                .containsExactly(first.getDate(), middle.getDate(), last.getDate());
        assertThat(context.trend()).satisfies(trend -> {
            assertThat(trend.firstDate()).isEqualTo(START.plusDays(2));
            assertThat(trend.lastDate()).isEqualTo(END.minusDays(1));
            assertThat(trend.firstWeight()).isEqualByComparingTo("72.4");
            assertThat(trend.lastWeight()).isEqualByComparingTo("71.2");
            assertThat(trend.change()).isEqualByComparingTo("-1.20");
            assertThat(trend.recordedDays()).isEqualTo(3);
            assertThat(trend.goalWeight()).isEqualByComparingTo("67");
            assertThat(trend.goalProgress()).isEqualTo("TOWARD");
        });
        assertThatThrownBy(() -> context.observations().clear()).isInstanceOf(UnsupportedOperationException.class);
        verify(weights).findByMemberIdAndDateBetweenOrderByDateAsc(7L, START, END, BOUND);
        verify(weights, never()).save(any()); verify(weights, never()).delete(any());
    }

    @Test void increasingWeightCanApproachAGainGoalAndDecreasingWeightCanMoveAwayFromIt() {
        ReflectionTestUtils.setField(member, "goalWeight", new BigDecimal("75"));
        history(row(START, "70"), row(END, "71.3"));
        var approaching = service.get(7L, START, END).context().weight();
        assertThat(approaching.goalDirection()).isEqualTo("GAIN");
        assertThat(approaching.trend().change()).isEqualByComparingTo("1.3");
        assertThat(approaching.trend().goalProgress()).isEqualTo("TOWARD");
        history(row(START, "71.3"), row(END, "70"));
        var away = service.get(7L, START, END).context().weight();
        assertThat(away.trend().change()).isEqualByComparingTo("-1.3");
        assertThat(away.trend().goalProgress()).isEqualTo("AWAY");
    }

    @Test void anUnchangedWeightAndCrossingTheGoalAtEqualDistanceAreNotInventedAsProgress() {
        history(row(START, "69.5"), row(END, "69.50"));
        var unchanged = service.get(7L, START, END).context().weight().trend();
        assertThat(unchanged.change()).isEqualByComparingTo("0");
        assertThat(unchanged.goalProgress()).isEqualTo("UNCHANGED");
        history(row(START, "68"), row(END, "66"));
        var crossed = service.get(7L, START, END).context().weight().trend();
        assertThat(crossed.change()).isEqualByComparingTo("-2");
        assertThat(crossed.goalProgress()).isEqualTo("UNCHANGED");
        history(row(START, "67"), row(END, "68"));
        assertThat(service.get(7L, START, END).context().weight().trend().goalProgress()).isEqualTo("AWAY");
    }

    @Test void reachingTheCurrentGoalKeepsMaintainDirectionAndMeasuredProgress() {
        history(row(START, "68.2"), row(END, "67"));
        var context = service.get(7L, START, END).context().weight();
        assertThat(context.goalDirection()).isEqualTo("MAINTAIN");
        assertThat(context.trend().goalProgress()).isEqualTo("TOWARD");
    }

    @Test void unavailableOrIncompleteGoalsDoNotInventTargetProgressButKeepMeasuredChange() {
        history(row(START, "72.4"), row(END, "71.2"));
        for (BigDecimal goal : Arrays.asList(null, BigDecimal.ZERO, new BigDecimal("-1"))) {
            ReflectionTestUtils.setField(member, "goalWeight", goal);
            var context = service.get(7L, START, END).context().weight();
            assertThat(context.trend().change()).isEqualByComparingTo("-1.2");
            assertThat(context.trend().goalWeight()).isNull();
            assertThat(context.trend().goalProgress()).isEqualTo("UNKNOWN");
            assertThat(context.goalDirection()).isEqualTo("UNKNOWN");
        }
        ReflectionTestUtils.setField(member, "goalWeight", new BigDecimal("67"));
        ReflectionTestUtils.setField(member, "profileCompleted", false);
        assertThat(service.get(7L, START, END).context().weight().trend().goalProgress()).isEqualTo("UNKNOWN");
    }

    @Test void zeroOrOneInPeriodMeasurementCannotProduceATrendEvenWithOlderWeight() {
        when(weights.findFirstByMemberIdAndDateLessThanEqualOrderByDateDesc(7L, END))
                .thenReturn(Optional.of(row(START.minusDays(1), "72.5")));
        var older = service.get(7L, START, END).context().weight();
        assertThat(older.observations()).isEmpty(); assertThat(older.trend()).isNull();
        assertThat(older.recordedDate()).isEqualTo(START.minusDays(1));
        history(row(END.minusDays(3), "71.8"));
        var single = service.get(7L, START, END).context().weight();
        assertThat(single.observations()).hasSize(1); assertThat(single.trend()).isNull();
        assertThat(single.currentWeight()).isEqualByComparingTo("71.8");
    }

    @Test void everyActualMonthDayCanBeReturnedWithoutPaddingMissingMeasurements() {
        LocalDate monthEnd = START.plusDays(30);
        var rows = IntStream.range(0, 31).mapToObj(index -> row(START.plusDays(index), "70.5")).toList();
        when(weights.findByMemberIdAndDateBetweenOrderByDateAsc(7L, START, monthEnd, BOUND)).thenReturn(rows);
        when(weights.findFirstByMemberIdAndDateLessThanEqualOrderByDateDesc(7L, monthEnd))
                .thenReturn(Optional.of(rows.get(30)));
        var context = service.get(7L, START, monthEnd).context().weight();
        assertThat(context.observations()).hasSize(31);
        assertThat(context.trend().recordedDays()).isEqualTo(31);
    }

    @Test void foreignNullNonpositiveOutsideOrFutureHistoryRowsFailTheWholeRead() {
        Member other = new Member("other@example.invalid", "unused", "다른 가상 계정");
        ReflectionTestUtils.setField(other, "id", 8L);
        var invalidRows = Arrays.asList(
                (WeightRecord) null,
                new WeightRecord(other, START, new BigDecimal("70")),
                new WeightRecord(null, START, new BigDecimal("70")),
                new WeightRecord(member, null, new BigDecimal("70")),
                new WeightRecord(member, START, null),
                row(START, "0"), row(START, "-1"), row(START.minusDays(1), "70"), row(END.plusDays(1), "70"));
        for (WeightRecord invalid : invalidRows) {
            when(weights.findByMemberIdAndDateBetweenOrderByDateAsc(7L, START, END, BOUND))
                    .thenReturn(Arrays.asList(invalid));
            assertThatThrownBy(() -> service.get(7L, START, END)).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test void duplicatesReversedDatesOrMoreRowsThanCalendarDaysAreRejected() {
        var first = row(START, "72"); var last = row(END, "71");
        for (List<WeightRecord> invalid : List.of(List.of(first, first), List.of(last, first),
                IntStream.range(0, 26).mapToObj(index -> first).toList())) {
            when(weights.findByMemberIdAndDateBetweenOrderByDateAsc(7L, START, END, BOUND)).thenReturn(invalid);
            assertThatThrownBy(() -> service.get(7L, START, END)).isInstanceOf(IllegalStateException.class);
        }
    }

    @Test void failedWeightHistoryQueryIsNotDowngradedToNoWeightData() {
        when(weights.findByMemberIdAndDateBetweenOrderByDateAsc(7L, START, END, BOUND))
                .thenThrow(new IllegalStateException("synthetic unavailable repository"));
        assertThatThrownBy(() -> service.get(7L, START, END)).isInstanceOf(IllegalStateException.class);
    }

    @Test void legacyWeightContextAndMutableSourceListsRemainCompatibleAndImmutable() {
        var legacy = new WeightContext(new BigDecimal("70"), END, "LOSS");
        assertThat(legacy.observations()).isEmpty(); assertThat(legacy.trend()).isNull();
        var source = new ArrayList<>(List.of(new WeightObservation(END, new BigDecimal("70"))));
        var copy = new WeightContext(new BigDecimal("70"), END, "LOSS", source, null);
        source.clear(); assertThat(copy.observations()).hasSize(1);
    }

    private WeightRecord row(LocalDate date, String value) {
        return new WeightRecord(member, date, new BigDecimal(value));
    }

    private void history(WeightRecord... rows) {
        when(weights.findByMemberIdAndDateBetweenOrderByDateAsc(7L, START, END, BOUND))
                .thenReturn(List.of(rows));
        when(weights.findFirstByMemberIdAndDateLessThanEqualOrderByDateDesc(7L, END))
                .thenReturn(rows.length == 0 ? Optional.empty() : Optional.of(rows[rows.length - 1]));
    }
}
