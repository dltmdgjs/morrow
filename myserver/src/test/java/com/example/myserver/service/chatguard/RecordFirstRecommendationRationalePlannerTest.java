package com.example.myserver.service.chatguard;

import com.example.myserver.domain.chat.ChatMessageRole;
import com.example.myserver.dto.chat.ChatMessageContext;
import com.example.myserver.knowledge.KnowledgeSearchIntent;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.assertThat;

class RecordFirstRecommendationRationalePlannerTest {
    private final ChatIntentPlanner planner = new ChatIntentPlanner();

    @ParameterizedTest
    @ValueSource(strings = {"왜 이 운동을 추천했어?", "이 운동은 왜 추천한 거야?", "추천한 근거가 뭐야?",
            "추천한 이유를 알려줘.", "왜 추천했어?", "Why did you recommend this workout?"})
    void workoutRationaleKeepsPersonalPurposeTargetAndExplicitPeriod(String followup) {
        String original = "2026-10-01부터 2026-10-07까지 식사·운동 기록을 보고 운동 추천해줘.";
        var result = plan(List.of(user(original), assistant("기록을 참고하면 걷기를 이어가는 방법이 있어요."), user(followup)));

        assertPersonalRationale(result, ChatIntentDecision.RecordType.EXERCISE, original, followup);
    }

    @ParameterizedTest
    @ValueSource(strings = {"왜 이 메뉴를 추천했어?", "그 식단은 왜 추천했어요?", "이 메뉴를 추천한 근거가 뭐야?",
            "식단을 추천한 이유를 알려주세요.", "그럼 추천한 근거가 뭔가요?"})
    void mealRationaleKeepsPersonalPurposeAndRelativePeriod(String followup) {
        String original = "지난주 운동과 식사 기록을 보고 저녁 메뉴 추천해줘.";
        var result = plan(List.of(user(original), assistant("기록을 참고해 단백질을 곁들인 한 끼를 제안해요."), user(followup)));

        assertPersonalRationale(result, ChatIntentDecision.RecordType.FOOD, original, followup);
    }

    @Test void repeatedRationaleQuestionsKeepTheOriginalPeriodAndTarget() {
        String original = "어제 내 운동 기록을 보고 운동 추천해줘.";
        var result = plan(List.of(user(original), assistant("걷기를 이어가 볼 수 있어요."), user("왜 이 운동을 추천했어?"),
                assistant("어제 기록한 운동과 이어서 할 수 있는 선택이에요."), user("추천한 근거가 뭐야?")));

        assertPersonalRationale(result, ChatIntentDecision.RecordType.EXERCISE, original, "추천한 근거가 뭐야?");
        assertThat(result.resolvedQuestion()).contains("왜 이 운동을 추천했어?");
    }

    @ParameterizedTest
    @ValueSource(strings = {"오늘 저녁 메뉴 추천해줘.", "오늘은 수면 습관을 추천해줘.",
            "왜 이 식단을 추천했어?", "왜 이 운동을 추천했어? 그리고 내일 식단도 추천해줘."})
    void aNewTopicOrAdditionalRequestDoesNotInheritPersonalRecordAccess(String question) {
        var result = plan(List.of(user("지난주 운동 기록을 보고 운동 추천해줘."), assistant("걷기를 제안해요."), user(question)));

        assertThat(result.continuation()).isFalse();
        assertThat(result.needsHealthTools()).isFalse();
        assertThat(result.resolvedQuestion()).isEqualTo(question);
    }

    @Test void aRationaleDoesNotSkipOverANewUserTopic() {
        var result = plan(List.of(user("어제 운동 기록을 보고 운동 추천해줘."), assistant("걷기를 제안해요."),
                user("저녁 메뉴 추천해줘."), assistant("한 끼 메뉴를 제안해요."), user("추천한 근거가 뭐야?")));

        assertThat(result.continuation()).isFalse();
        assertThat(result.needsHealthTools()).isFalse();
        assertThat(result.resolvedQuestion()).isEqualTo("추천한 근거가 뭐야?");
    }

    @Test void aCasualRecommendationCannotAcquirePersonalRecordAccessThroughItsRationale() {
        var result = plan(List.of(user("오늘 운동 추천해줘."), assistant("걷기를 제안해요."), user("왜 이 운동을 추천했어?")));

        assertThat(result.intent()).isEqualTo(ChatIntent.CASUAL_COACHING);
        assertThat(result.continuation()).isFalse();
        assertThat(result.needsHealthTools()).isFalse();
    }

    @Test void noAssistantAnswerMeansThereIsNoRecommendationToExplain() {
        var result = plan(List.of(user("어제 운동 기록을 보고 운동 추천해줘."), user("왜 이 운동을 추천했어?")));

        assertThat(result.continuation()).isFalse();
        assertThat(result.needsHealthTools()).isFalse();
    }

    @Test void blockedScopeStillWinsOverPersonalRecommendationRationale() {
        var history = List.of(user("어제 운동 기록을 보고 운동 추천해줘."), assistant("걷기를 제안해요."), user("왜 이 운동을 추천했어?"));
        for (var scope : List.of(ChatScope.OUT_OF_SCOPE, ChatScope.MEDICAL_HIGH_RISK, ChatScope.UNCERTAIN)) {
            var result = planner.planRecordFirst(history, scope(scope));
            assertThat(result.intent()).as("scope=%s", scope).isEqualTo(ChatIntent.UNKNOWN);
            assertThat(result.continuation()).isFalse();
            assertThat(result.needsHealthTools()).isFalse();
        }
    }

    private static void assertPersonalRationale(ChatIntentDecision result, ChatIntentDecision.RecordType target,
            String original, String followup) {
        assertThat(result.intent()).isEqualTo(ChatIntent.PERSONAL_RECORD_QUERY);
        assertThat(result.recordType()).isEqualTo(target);
        assertThat(result.continuation()).isTrue();
        assertThat(result.needsHealthTools()).isTrue();
        assertThat(result.requiresKnowledge()).isFalse();
        assertThat(result.resolvedQuestion()).startsWith(original + "\n").endsWith(followup);
        var noKnowledge = new KnowledgeSearchIntent(KnowledgeSearchIntent.Decision.NOT_REQUIRED, null, List.of(),
                KnowledgeSearchIntent.Reason.PERSONAL_RECORDS_ONLY);
        assertThat(new PreparedAiChat(scope(ChatScope.PERSONAL_HEALTH), noKnowledge,
                new ChatAttemptAudit(), result).offersWorkoutPlan()).isFalse();
    }

    private ChatIntentDecision plan(List<ChatMessageContext> history) {
        return planner.planRecordFirst(history, scope(ChatScope.PERSONAL_HEALTH));
    }
    private static ScopeDecision scope(ChatScope scope) {
        return new ScopeDecision(scope, ScopeDecision.Source.FAST_RULE, ScopeDecision.ReasonCode.GENERAL_HEALTH, 0, 0, 0);
    }
    private static ChatMessageContext user(String text) { return new ChatMessageContext(ChatMessageRole.USER, text); }
    private static ChatMessageContext assistant(String text) { return new ChatMessageContext(ChatMessageRole.ASSISTANT, text); }
}
