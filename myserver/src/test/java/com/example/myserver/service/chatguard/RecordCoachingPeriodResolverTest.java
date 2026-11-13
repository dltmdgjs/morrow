package com.example.myserver.service.chatguard;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.*;

class RecordCoachingPeriodResolverTest {
    private final RecordCoachingPeriodResolver periods = new RecordCoachingPeriodResolver(
            Clock.fixed(Instant.parse("2026-11-02T16:30:00Z"), ZoneOffset.UTC)); // Seoul November 3

    static Stream<Arguments> selectedPeriods() {
        return Stream.of(
                Arguments.of("내 기록 보고 식사 추천해줘", "2026-10-28", "2026-11-03"),
                Arguments.of("", "2026-10-28", "2026-11-03"),
                Arguments.of("오늘 식사 기록을 보고 추천해줘", "2026-11-03", "2026-11-03"),
                Arguments.of("어제 기록", "2026-11-02", "2026-11-02"),
                Arguments.of("어제와 오늘 기록을 참고해줘", "2026-11-02", "2026-11-03"),
                Arguments.of("그제 식사 기록", "2026-11-01", "2026-11-01"),
                Arguments.of("이번 주 기록", "2026-11-02", "2026-11-03"),
                Arguments.of("주간 식사 기록", "2026-11-02", "2026-11-03"),
                Arguments.of("지난주 기록을 바탕으로 오늘 운동 추천해줘", "2026-10-26", "2026-11-01"),
                Arguments.of("이번 달 기록", "2026-11-01", "2026-11-03"),
                Arguments.of("지난 달 기록", "2026-10-01", "2026-10-31"),
                Arguments.of("최근 14일 식사와 운동 기록", "2026-10-21", "2026-11-03"),
                Arguments.of("최근 4주 기록", "2026-10-07", "2026-11-03"),
                Arguments.of("2026-10-05~2026-11-01 기록", "2026-10-05", "2026-11-01"),
                Arguments.of("2026-10-05부터 2026-11-01까지 기록", "2026-10-05", "2026-11-01"),
                Arguments.of("2026-10-31 기록", "2026-10-31", "2026-10-31"),
                Arguments.of("my last week records", "2026-10-26", "2026-11-01"),
                Arguments.of("use the past 7 days records", "2026-10-28", "2026-11-03"),
                Arguments.of("last month food records", "2026-10-01", "2026-10-31"),
                Arguments.of("2026-10-01 through 2026-10-31 food records", "2026-10-01", "2026-10-31"),
                Arguments.of("지난주 기록\n그럼 다른 운동은?", "2026-10-26", "2026-11-01"),
                Arguments.of("지난주 기록\n그럼 오늘 기록은?", "2026-11-03", "2026-11-03"),
                Arguments.of("최근 7일 기록\n그럼 지난달 기록을 봐줘", "2026-10-01", "2026-10-31"),
                Arguments.of("내일 운동을 추천해줘", "2026-10-28", "2026-11-03"),
                Arguments.of("오늘 기록으로 내일 운동 추천", "2026-11-03", "2026-11-03"));
    }

    @ParameterizedTest @MethodSource("selectedPeriods")
    void selectsBoundedSeoulCalendarPeriod(String question, String start, String end) {
        var period = periods.resolve(question);
        assertThat(period.startDate()).isEqualTo(LocalDate.parse(start));
        assertThat(period.endDate()).isEqualTo(LocalDate.parse(end));
    }

    @ParameterizedTest @ValueSource(strings = {
            "2026-11-04 기록", "2026-10-01부터 2026-11-01까지 기록", "2026-11-02~2026-11-01 기록",
            "2026-02-30 기록", "최근 32일 기록", "최근 0일 기록", "최근 5주 기록", "지난 2개월 기록",
            "지난 9999999999999999999999일 기록", "내일 기록을 확인해줘", "다음주 운동 기록",
            "2026-10-01~2026-10-05와 2026-10-10~2026-10-15 기록", "2026-10-01 2026-10-31 기록"
    })
    void rejectsFutureInvalidAmbiguousOrUnboundedReadsInsteadOfChangingTheRequestedPeriod(String question) {
        assertThatThrownBy(() -> periods.resolve(question)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void nullIsDefaultAndOversizedHistoryIsRejected() {
        assertThat(periods.resolve(null).startDate()).isEqualTo(LocalDate.of(2026, 10, 28));
        assertThatThrownBy(() -> periods.resolve("기록".repeat(9_000))).isInstanceOf(IllegalArgumentException.class);
    }

    @Test void previousCalendarMonthAndWeekCrossYearAndLeapBoundaries() {
        var january = new RecordCoachingPeriodResolver(Clock.fixed(Instant.parse("2026-12-31T15:30:00Z"), ZoneOffset.UTC));
        assertThat(january.resolve("지난달 기록")).isEqualTo(new RecordCoachingPeriodResolver.Period(
                LocalDate.of(2026, 12, 1), LocalDate.of(2026, 12, 31)));
        var march = new RecordCoachingPeriodResolver(Clock.fixed(Instant.parse("2028-03-01T00:00:00Z"), ZoneOffset.UTC));
        assertThat(march.resolve("지난달 기록")).isEqualTo(new RecordCoachingPeriodResolver.Period(
                LocalDate.of(2028, 2, 1), LocalDate.of(2028, 2, 29)));
        var monday = new RecordCoachingPeriodResolver(Clock.fixed(Instant.parse("2026-11-01T15:30:00Z"), ZoneOffset.UTC));
        assertThat(monday.resolve("이번주 기록")).isEqualTo(new RecordCoachingPeriodResolver.Period(
                LocalDate.of(2026, 11, 2), LocalDate.of(2026, 11, 2)));
    }
}
