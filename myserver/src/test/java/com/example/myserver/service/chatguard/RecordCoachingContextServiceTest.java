package com.example.myserver.service.chatguard;

import com.example.myserver.dto.ai.AiHealthContext;
import com.example.myserver.dto.chat.tool.RecordAnalysisToolResult;
import com.example.myserver.dto.chat.tool.RecordAnalysisToolResult.*;
import com.example.myserver.service.RecordAnalysisService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class RecordCoachingContextServiceTest {
    private final RecordAnalysisService analyses = mock(RecordAnalysisService.class);
    private final ObjectMapper mapper = new ObjectMapper();
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-02T16:00:00Z"), ZoneOffset.UTC);
    private final RecordCoachingContextService service = new RecordCoachingContextService(analyses, clock, mapper);

    @Test void usesTheAuthenticatedMemberAndOneSelectedReadBeforeGeneration() throws Exception {
        var start = LocalDate.of(2026, 10, 28); var end = LocalDate.of(2026, 11, 3);
        var records = fixture(start, end, "두부 비빔밥");
        when(analyses.get(42L, start, end)).thenReturn(records);
        var snapshot = service.load(42L, "내 기록으로 다음 식사 추천해줘");
        assertThat(snapshot.startDate()).isEqualTo(start);
        assertThat(snapshot.endDate()).isEqualTo(end);
        assertThat(snapshot.records()).isSameAs(records);
        var data = mapper.readTree(snapshot.json());
        assertThat(data.path("source").asText()).isEqualTo("SERVER_CONFIRMED_APP_RECORDS");
        assertThat(data.path("currentDate").asText()).isEqualTo("2026-11-03");
        assertThat(data.path("timezone").asText()).isEqualTo("Asia/Seoul");
        assertThat(data.path("selectedPeriod").path("startDate").asText()).isEqualTo("2026-10-28");
        assertThat(snapshot.json()).doesNotContain("memberId", "password", "email");
        verify(analyses).get(42L, start, end); verifyNoMoreInteractions(analyses);
    }

    @Test void preservesNamedObservationsGoalsWeightPreviousPeriodAndUnknownNutrients() throws Exception {
        var start = LocalDate.of(2026, 10, 5); var end = LocalDate.of(2026, 11, 1);
        when(analyses.get(7L, start, end)).thenReturn(fixture(start, end, "두부 비빔밥"));
        var snapshot = service.load(7L, "2026-10-05~2026-11-01 기록으로 운동과 식사 추천");
        var records = mapper.readTree(snapshot.json()).path("records");
        assertThat(records.path("profile").path("goalWeight").decimalValue()).isEqualByComparingTo("68");
        assertThat(records.path("context").path("foodObservations").get(0).path("name").asText()).isEqualTo("두부 비빔밥");
        assertThat(records.path("context").path("exerciseObservations").get(0).path("name").asText()).isEqualTo("맨몸 스쿼트");
        assertThat(records.path("context").path("foodObservationsTruncated").asBoolean()).isTrue();
        assertThat(records.path("context").path("foodObservationCount").asLong()).isEqualTo(112);
        assertThat(records.path("context").path("weight").path("observations")).hasSize(28);
        assertThat(records.path("context").path("previousPeriod").path("startDate").asText()).isEqualTo("2026-09-07");
        assertThat(records.path("totals").path("fat").isNull()).isTrue();
        assertThat(snapshot.json()).contains("Missing records and null nutrients are unknown", "bounded examples");
        assertThat(snapshot.json().length()).isLessThan(RecordCoachingContextService.MAX_JSON_CHARACTERS);
        assertThat(snapshot.toString()).doesNotContain("비빔밥", "스쿼트", "71.5", "68");
    }

    @Test void invalidMemberOrRangeDoesNotReadAnything() {
        assertThatThrownBy(() -> service.load(null, "오늘 기록")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.load(0L, "오늘 기록")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.load(3L, "최근 90일 기록")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> service.load(3L, "2026-11-04 기록")).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(analyses);
    }

    @Test void rejectsStaleWrongPeriodOrMissingResultInsteadOfUsingItForPersonalization() {
        var today = LocalDate.of(2026, 11, 3);
        when(analyses.get(3L, today, today)).thenReturn(fixture(today.minusDays(1), today.minusDays(1), "다른 날짜"));
        assertThatThrownBy(() -> service.load(3L, "오늘 기록")).isInstanceOf(IllegalStateException.class);
        when(analyses.get(3L, today, today)).thenReturn(null);
        assertThatThrownBy(() -> service.load(3L, "오늘 기록")).isInstanceOf(IllegalStateException.class);
    }

    @Test void failsClosedInsteadOfSilentlyTruncatingAHealthPayload() {
        var today = LocalDate.of(2026, 11, 3);
        when(analyses.get(3L, today, today)).thenReturn(fixture(today, today, "음식".repeat(25_000)));
        assertThatThrownBy(() -> service.load(3L, "오늘 기록")).isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining("음식음식");
    }

    @Test void noRecordAndNoProfileStayUnknownWithoutInventingMissingData() throws Exception {
        var today = LocalDate.of(2026, 11, 3);
        var empty = new RecordAnalysisToolResult(today, today, 1, null,
                List.of(new Day(today, 0, 0, null, null, null, null, null, null)),
                new Totals(0, 0, null, null, null, null, null, null, 0, 0));
        when(analyses.get(3L, today, today)).thenReturn(empty);
        var data = mapper.readTree(service.load(3L, "오늘 기록").json()).path("records");
        assertThat(data.path("profile").isNull()).isTrue();
        assertThat(data.path("context").isNull()).isTrue();
        assertThat(data.path("days").get(0).path("consumedCalories").isNull()).isTrue();
        assertThat(data.path("totals").path("consumedCalories").isNull()).isTrue();
    }

    private static RecordAnalysisToolResult fixture(LocalDate start, LocalDate end, String foodName) {
        int count = Math.toIntExact(java.time.temporal.ChronoUnit.DAYS.between(start, end) + 1);
        var totals = new Totals(112, 18, 54946L, new BigDecimal("7019"), new BigDecimal("2438"), null, 490L, 2020L, count, Math.min(count, 17));
        var profile = new AiHealthContext.ProfileContext(true, null, 32, new BigDecimal("170"),
                new BigDecimal("71.5"), new BigDecimal("68"), 2000, null);
        var observations = IntStream.range(0, count).mapToObj(i -> new WeightObservation(start.plusDays(i),
                new BigDecimal("72.4").subtract(new BigDecimal("0.9").multiply(new BigDecimal(i)).divide(new BigDecimal(Math.max(1, count-1)), 3, java.math.RoundingMode.HALF_UP)))).toList();
        var weight = new WeightContext(new BigDecimal("71.5"), end, "LOSS", observations,
                new WeightTrend(start, new BigDecimal("72.4"), end, new BigDecimal("71.5"), count,
                        new BigDecimal("-0.9"), new BigDecimal("68"), "TOWARD"));
        var context = new AnalysisContext(List.of(new FoodObservation(start, "DINNER", foodName)), 112, true,
                List.of(new ExerciseObservation(end, "맨몸 스쿼트", "STRENGTH", 20, 90)), 18, true,
                List.of(new MealSummary("DINNER", count, 28, 20000L, null, null, null)),
                new Comparison(start.minusDays(count), start.minusDays(1), count, totals), weight);
        return new RecordAnalysisToolResult(start, end, count, profile, List.of(), totals, context);
    }
}
