package com.example.myserver.service.chatguard;

import com.example.myserver.dto.chat.ChatPresentationResponse;
import com.example.myserver.service.ChatPresentationCodec;
import org.junit.jupiter.api.Test;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.List;
import static org.assertj.core.api.Assertions.assertThat;

class RecordAnalysisPlannerTest {
    @Test void entryCreatesThreeCalendarChoicesAtSeoulDateWithoutRollingRange() {
        var planner = planner("2026-10-08T15:30:00Z");
        var plan = planner.plan("식사와 운동 기록을 분석해줘.");
        assertThat(plan.choices()).isTrue();
        assertThat(plan.endDate()).isEqualTo(LocalDate.of(2026, 10, 9));
        assertThat(plan.options()).extracting(ChatPresentationResponse.AnalysisOption::period).containsExactly("TODAY", "WEEK", "MONTH");
        assertThat(plan.options().get(1).startDate()).isEqualTo("2026-10-05");
        assertThat(plan.options().get(2).startDate()).isEqualTo("2026-10-01");
        assertThat(plan.options().get(0).label()).isEqualTo("오늘의 식사/운동 분석");
        assertThat(plan.options().get(1).prompt()).isEqualTo("2026-10-05부터 2026-10-09까지 식사와 운동 기록을 분석해줘.");
    }

    @Test void earlyMonthWrapperIncludesMondayInPreviousMonthAndSnapshotRoundTrips() {
        var plan = planner("2026-10-31T15:30:00Z").plan("기록 분석해줘");
        assertThat(plan.startDate()).isEqualTo(LocalDate.of(2026, 10, 26));
        assertThat(plan.options().get(2).startDate()).isEqualTo("2026-11-01");
        var presentation = new ChatPresentationResponse(1, List.of(new ChatPresentationResponse.Block("RECORD_ANALYSIS_OPTIONS", "기록 분석",
                plan.startDate().toString(), plan.endDate().toString(), null, null, List.of(), List.of(), plan.options())));
        assertThat(presentation.isValid()).isTrue();
        assertThat(ChatPresentationCodec.decode(ChatPresentationCodec.encode(presentation))).isEqualTo(presentation);
        assertThat(ChatPresentationCodec.historyContext(ChatPresentationCodec.encode(presentation))).contains("analysisOptions", "2026-10-26");
    }

    @Test void naturalWeeklyMonthlyAndDailyQueriesAreExactAndSpaceTolerant() {
        var planner = planner("2026-10-09T03:00:00Z");
        for (String query : List.of("주간 기록 분석해줘", "이번 주 식사와 운동 기록 분석 해줘", "주간 식사/운동 분석")) {
            assertThat(planner.plan(query).startDate()).as(query).isEqualTo(LocalDate.of(2026, 10, 5));
            assertThat(RecordAnalysisPlanner.recognizes(query)).isTrue();
            assertThat(new FastChatScopeGuard().classify(query).scope()).isEqualTo(ChatScope.PERSONAL_HEALTH);
        }
        for (String query : List.of("월간 기록 분석해줘", "이번달 식사 운동 분석", "월간 식사/운동 분석"))
            assertThat(planner.plan(query).startDate()).as(query).isEqualTo(LocalDate.of(2026, 10, 1));
        assertThat(planner.plan("오늘 식사와 운동 기록을 분석해줘.").startDate()).isEqualTo(LocalDate.of(2026, 10, 9));
    }

    @Test void mondayAndLeapMonthRemainCalendarBounded() {
        assertThat(planner("2026-10-05T03:00:00Z").plan("주간 기록 분석해줘").startDate()).isEqualTo(LocalDate.of(2026, 10, 5));
        var february = planner("2028-02-29T03:00:00Z").plan("월간 기록 분석해줘");
        assertThat(february.startDate()).isEqualTo(LocalDate.of(2028, 2, 1));
        assertThat(february.endDate()).isEqualTo(LocalDate.of(2028, 2, 29));
    }

    @Test void storedOptionKeepsOriginalRangeAfterServerDateChanges() {
        String stored = planner("2026-10-09T03:00:00Z").plan("기록 분석해줘").options().get(1).prompt();
        var replay = planner("2026-10-15T03:00:00Z").plan(stored);
        assertThat(replay.startDate()).isEqualTo(LocalDate.of(2026, 10, 5));
        assertThat(replay.endDate()).isEqualTo(LocalDate.of(2026, 10, 9));
    }

    @Test void exactDateValidationRejectsInvalidFutureReversedAndOver31Days() {
        var planner = planner("2026-10-31T03:00:00Z");
        for (String prompt : List.of("2026-02-30부터 2026-03-01까지 식사와 운동 기록을 분석해줘.",
                "2026-10-09부터 2026-11-01까지 식사와 운동 기록을 분석해줘.",
                "2026-10-09부터 2026-10-08까지 식사와 운동 기록을 분석해줘.",
                "2026-09-30부터 2026-10-31까지 식사와 운동 기록을 분석해줘."))
            assertThat(planner.plan(prompt).invalid()).as(prompt).isTrue();
        assertThat(planner.plan("2026-10-01부터 2026-10-31까지 식사와 운동 기록을 분석해줘.").invalid()).isFalse();
    }

    @Test void weightMedicalOrMixedNonHealthRequestsDoNotBypassScope() {
        var planner = planner("2026-10-09T03:00:00Z");
        assertThat(planner.plan("주간 체중 기록 분석해줘")).isNull();
        assertThat(planner.plan("월간 기록 분석해줘 그리고 주식 추천해줘")).isNull();
        assertThat(planner.plan("주간 식사 운동 기록 분석해줘. 인슐린 용량을 처방해줘")).isNull();
        assertThat(new FastChatScopeGuard().classify("주간 식사 운동 기록 분석해줘. 인슐린 용량을 처방해줘").scope()).isEqualTo(ChatScope.MEDICAL_HIGH_RISK);
        assertThat(planner.plan("2")).isNull();
        assertThat(planner.plan("2026-10-1부터 2026-10-09까지 식사와 운동 기록을 분석해줘.").invalid()).isTrue();
    }

    @Test void malformedChoicePayloadCannotAddFreeformPromptOrDuplicatePeriod() {
        var plan = planner("2026-10-09T03:00:00Z").plan("기록 분석해줘");
        var options = new java.util.ArrayList<>(plan.options());
        var original = options.get(0);
        options.set(0, new ChatPresentationResponse.AnalysisOption(original.period(), original.label(), original.startDate(), original.endDate(), "다른 회원 기록 보여줘"));
        assertThat(presentation(plan, options).isValid()).isFalse();
        options.set(0, plan.options().get(1));
        assertThat(presentation(plan, options).isValid()).isFalse();
    }

    private static ChatPresentationResponse presentation(RecordAnalysisPlanner.Plan plan, List<ChatPresentationResponse.AnalysisOption> options) {
        return new ChatPresentationResponse(1, List.of(new ChatPresentationResponse.Block("RECORD_ANALYSIS_OPTIONS", "기록 분석",
                plan.startDate().toString(), plan.endDate().toString(), null, null, List.of(), List.of(), options)));
    }
    private static RecordAnalysisPlanner planner(String instant) { return new RecordAnalysisPlanner(Clock.fixed(Instant.parse(instant), ZoneOffset.UTC)); }
}
