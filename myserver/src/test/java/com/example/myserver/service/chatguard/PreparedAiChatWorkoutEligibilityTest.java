package com.example.myserver.service.chatguard;

import com.example.myserver.knowledge.KnowledgeSearchIntent;
import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.assertThat;

/** Date eligibility only. No clock, provider, repository or app record is queried. */
class PreparedAiChatWorkoutEligibilityTest {
    @ParameterizedTest
    @ValueSource(strings = {"운동 추천해줘", "오늘 운동 추천해줘", "지금 할 운동 추천",
            "이번 주 기록을 참고해서 오늘 운동 추천해줘", "지난주 운동 기록을 보고 오늘 운동 추천",
            "어제 운동 기록을 참고해서 오늘 운동 추천해줘", "2026-10-01 기록을 참고해서 오늘 운동 추천",
            "내일 운동 추천해줘\n그럼 오늘 운동은?"})
    void todaysWorkoutCanUsePastRecordsWithoutInheritingTheirDates(String question) {
        assertThat(prepared(question).offersWorkoutPlan()).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"내일 운동 추천해줘", "모레 운동 추천", "다음 주 운동 추천", "이번 주 운동 루틴 추천",
            "어제 할 운동 추천", "주말 운동 추천", "금요일 운동 추천", "2026-10-10 운동 추천",
            "10월 11일 운동 추천", "3일 뒤 운동 추천", "recommend tomorrow's workout", "next week exercise recommendations",
            "오늘 기록을 참고해서 내일 운동 추천", "내일 운동 추천해줘\n걷기로 추천해줘"})
    void explicitlyNonTodayOrCalendarDatedPlansNeverReceiveATodaysCreationAction(String question) {
        assertThat(prepared(question).offersWorkoutPlan()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"이번 주 운동 기록을 참고해서 오늘 운동 추천해줘", "지난주 운동 기록을 보고 오늘 운동 추천",
            "어제 운동 기록을 참고해서 오늘 운동 추천해줘", "최근 7일 기록을 기반으로 오늘 운동 추천"})
    void historicalReferencePreservesTheExplicitPeriodReadForTodaysRecommendation(String question) {
        assertThat(PreparedAiChat.workoutUsesHistoricalRecords(question)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"오늘 건강 목표와 기록으로 오늘 운동 추천해줘", "내 기록으로 운동 추천해줘",
            "오늘 할 운동", "이번 주 운동 루틴 추천", "주말 운동 추천"})
    void ordinaryTodayOrCalendarRequestDoesNotInventAnExplicitHistoricalRecordReference(String question) {
        assertThat(PreparedAiChat.workoutUsesHistoricalRecords(question)).isFalse();
    }

    private PreparedAiChat prepared(String question) {
        var scope = new ScopeDecision(ChatScope.PERSONAL_HEALTH, ScopeDecision.Source.FAST_RULE,
                ScopeDecision.ReasonCode.PERSONAL_RECORDS, 0, 0, 0);
        var intent = new KnowledgeSearchIntent(KnowledgeSearchIntent.Decision.NOT_REQUIRED, null, List.of(),
                KnowledgeSearchIntent.Reason.GENERAL_CHAT_NOT_REQUIRED);
        return new PreparedAiChat(scope, intent, new ChatAttemptAudit(),
                new ChatIntentDecision(ChatIntent.PERSONAL_COACHING, ChatIntentDecision.RecordType.EXERCISE, false, question));
    }
}
