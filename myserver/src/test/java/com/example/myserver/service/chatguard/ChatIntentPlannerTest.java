package com.example.myserver.service.chatguard;

import com.example.myserver.domain.chat.ChatMessageRole;
import com.example.myserver.dto.chat.ChatMessageContext;
import com.example.myserver.knowledge.KnowledgeSearchIntent;
import com.example.myserver.knowledge.KnowledgeSearchIntentPlanner;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.assertThat;

class ChatIntentPlannerTest {
    private final ChatIntentPlanner planner = new ChatIntentPlanner();
    private final KnowledgeSearchIntentPlanner knowledge = new KnowledgeSearchIntentPlanner();

    @ParameterizedTest
    @ValueSource(strings={"오늘 뭐 먹지?", "저녁 메뉴 하나 추천해줘.", "아침 메뉴 하나 추천해줘.",
            "오늘 식단 아이디어 줘.", "What exercise could I do today?", "Suggest one dinner idea."})
    void casualSuggestionsNeverAskForEvidenceOrPrivateRecords(String question) {
        var result = plan(ChatScope.HEALTH_GENERAL, question);
        assertThat(result.intent()).isEqualTo(ChatIntent.CASUAL_COACHING);
        assertThat(result.needsHealthTools()).isFalse();
        assertThat(knowledge.planForChat(result).decision()).isEqualTo(KnowledgeSearchIntent.Decision.NOT_REQUIRED);
        assertThat(knowledge.planForChat(result).shouldSearch()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"이번 주 식단은 어땠어?", "이번주 식단 어땠어?",
            "지난 주 식사는 어땠나요?", "오늘 식단은 어땠어?", "어제 식사 어땠는지 알려줘."})
    void datedMealRetrospectivesUsePersonalFoodRecordsWithoutAnExplicitPossessive(String question) {
        var result = plan(ChatScope.HEALTH_GENERAL, question);
        assertThat(result.intent()).isEqualTo(ChatIntent.PERSONAL_RECORD_QUERY);
        assertThat(result.recordType()).isEqualTo(ChatIntentDecision.RecordType.FOOD);
        assertThat(result.needsHealthTools()).isTrue();
        assertThat(knowledge.planForChat(result).shouldSearch()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"이번 주 식단 아이디어 줘.", "오늘 식단은 어떻게 구성할까?",
            "균형 잡힌 식단이란 무엇인가요?", "건강한 식단의 공식 권장 기준을 알려줘.",
            "지난주 식단 지침 발표 내용은 어땠어?", "식단에서 단백질은 어떤 역할을 해?"})
    void generalMealQuestionsDoNotGainPrivateRecordAccess(String question) {
        assertThat(plan(ChatScope.HEALTH_GENERAL, question).needsHealthTools()).isFalse();
    }

    @Test void preservesSpecificRecordInputAsRequestLocalDataNotKnowledgeInput() {
        var result = plan(ChatScope.APP_HEALTH_SUPPORT, "운동 기록해줘.", "러닝 30분.");
        assertThat(result.intent()).isEqualTo(ChatIntent.RECORD_ACTION);
        assertThat(result.recordType()).isEqualTo(ChatIntentDecision.RecordType.EXERCISE);
        assertThat(result.continuation()).isTrue();
        assertThat(result.resolvedQuestion()).contains("운동", "러닝", "30분");
        assertThat(knowledge.planForChat(result).publicConcept()).isEmpty();
    }

    @Test void casualFollowupPreservesMenuIntentWithoutOfficialTopic() {
        var result = plan(ChatScope.HEALTH_GENERAL, "오늘 뭐 먹을까?", "그럼 다른 거 추천해줘.");
        assertThat(result.intent()).isEqualTo(ChatIntent.CASUAL_COACHING);
        assertThat(result.continuation()).isTrue();
        assertThat(knowledge.planForChat(result).shouldSearch()).isFalse();
    }

    @Test void explicitOodNeverInheritsEarlierHealthIntent() {
        var result = plan(ChatScope.OUT_OF_SCOPE, "근력 운동은 얼마나 해야 해?", "그럼 다익스트라 알려줘.");
        assertThat(result.intent()).isEqualTo(ChatIntent.UNKNOWN);
        assertThat(result.continuation()).isFalse();
        assertThat(result.needsHealthTools()).isFalse();
    }

    @Test void ordinaryPersonalCoachingDoesNotImplyOfficialComparison() {
        var result = plan(ChatScope.PERSONAL_HEALTH, "이번 주 운동 기록 보고 다음 운동 추천해줘.");
        assertThat(result.intent()).isEqualTo(ChatIntent.PERSONAL_COACHING);
        assertThat(result.needsHealthTools()).isTrue();
        assertThat(knowledge.planForChat(result).shouldSearch()).isFalse();
    }

    @Test void implicitNormativeQuestionAndEnglishFollowupRetainMuscleTopic() {
        var result = plan(ChatScope.HEALTH_GENERAL, "How much strength training should adults do?", "Then how many days per week?");
        assertThat(result.intent()).isEqualTo(ChatIntent.KNOWLEDGE_QUESTION);
        assertThat(result.continuation()).isTrue();
        assertThat(knowledge.planForChat(result).publicConcept()).containsIgnoringCase("muscle");
    }

    @Test void chainedQuantityFollowupsRetainTheOriginalKnowledgeTopic() {
        var result = plan(ChatScope.HEALTH_GENERAL, "근력 운동은 얼마나 해야 해?",
                "그럼 일주일에 몇 번?", "그럼 하루에 몇 분?", "그럼 얼마나?");
        assertThat(result.intent()).isEqualTo(ChatIntent.KNOWLEDGE_QUESTION);
        assertThat(result.recordType()).isEqualTo(ChatIntentDecision.RecordType.EXERCISE);
        assertThat(result.continuation()).isTrue();
        assertThat(result.resolvedQuestion()).contains("근력", "일주일", "하루");
        assertThat(knowledge.planForChat(result).publicConcept()).containsIgnoringCase("muscle");
    }

    @Test void chainedPersonalCoachingKeepsItsRecordTypeAndTools() {
        var result = plan(ChatScope.PERSONAL_HEALTH, "이번 주 식단 기록 보고 저녁 메뉴 추천해줘",
                "그럼 다른 거 추천해줘", "그럼 다른 거 추천해줘");
        assertThat(result.intent()).isEqualTo(ChatIntent.PERSONAL_COACHING);
        assertThat(result.recordType()).isEqualTo(ChatIntentDecision.RecordType.FOOD);
        assertThat(result.needsHealthTools()).isTrue();
        assertThat(result.requiresKnowledge()).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"한식", "한식이요", "한식으로 해줘", "편의점", "2번"})
    void anAssistantMealChoicePreservesPersonalFoodCoachingAndRecordAccess(String selection) {
        var result = planHistory(ChatScope.PERSONAL_HEALTH, List.of(
                user("오늘 섭취 기록을 참고해서 다음 식사 메뉴를 추천해줘."),
                assistant("원하시면 제가 “한식 / 편의점 / 배달” 중 하나로 딱 정해서 3개만 더 골라드릴게요."),
                user(selection)));
        assertThat(result.intent()).isEqualTo(ChatIntent.PERSONAL_COACHING);
        assertThat(result.recordType()).isEqualTo(ChatIntentDecision.RecordType.FOOD);
        assertThat(result.continuation()).isTrue();
        assertThat(result.needsHealthTools()).isTrue();
        assertThat(result.requiresKnowledge()).isFalse();
        assertThat(result.resolvedQuestion()).contains("오늘 섭취 기록", selection);
        assertThat(knowledge.planForChat(result).shouldSearch()).isFalse();
    }

    @Test void aChainOfAssistantChoicesThenAnotherRecommendationKeepsThePersonalFoodPurpose() {
        var result = planHistory(ChatScope.PERSONAL_HEALTH, List.of(
                user("이번 주 식단 기록 보고 저녁 메뉴 추천해줘."),
                assistant("한식 / 편의점 / 배달 중 하나를 골라 주세요."), user("한식"),
                assistant("덮밥 / 국밥 중 하나를 골라 주세요."), user("국밥"),
                assistant("채소와 단백질을 함께 담은 국밥을 추천해요."), user("그럼 다른 거 추천해줘")));
        assertThat(result.intent()).isEqualTo(ChatIntent.PERSONAL_COACHING);
        assertThat(result.recordType()).isEqualTo(ChatIntentDecision.RecordType.FOOD);
        assertThat(result.continuation()).isTrue();
        assertThat(result.needsHealthTools()).isTrue();
        assertThat(result.requiresKnowledge()).isFalse();
        assertThat(result.resolvedQuestion()).contains("이번 주 식단 기록", "한식", "국밥", "다른 거");
    }

    @Test void generalExerciseChoicesDoNotGainPrivateRecordAccess() {
        var result = planHistory(ChatScope.HEALTH_GENERAL, List.of(user("오늘 할 운동 추천해줘."),
                assistant("걷기 / 수영 / 러닝 중 하나를 골라 주세요."), user("수영")));
        assertThat(result.intent()).isEqualTo(ChatIntent.CASUAL_COACHING);
        assertThat(result.recordType()).isEqualTo(ChatIntentDecision.RecordType.EXERCISE);
        assertThat(result.continuation()).isTrue();
        assertThat(result.needsHealthTools()).isFalse();
        assertThat(result.requiresKnowledge()).isFalse();
    }

    @Test void noAssistantChoiceMeansASelectionCannotInheritPersonalRecordAccess() {
        var result = planHistory(ChatScope.HEALTH_GENERAL, List.of(
                user("오늘 섭취 기록을 참고해서 다음 식사 메뉴를 추천해줘."), user("한식")));
        assertThat(result.continuation()).isFalse();
        assertThat(result.needsHealthTools()).isFalse();
        assertThat(result.requiresKnowledge()).isFalse();
        assertThat(planHistory(ChatScope.UNCERTAIN, List.of(user("한식"))).intent()).isEqualTo(ChatIntent.UNKNOWN);
    }

    @Test void aDescriptiveAssistantListDoesNotPreservePersonalCoaching() {
        var result = planHistory(ChatScope.HEALTH_GENERAL, List.of(
                user("오늘 섭취 기록을 참고해서 다음 식사 메뉴를 추천해줘."),
                assistant("한식 / 편의점 / 배달은 식사를 마련할 수 있는 방법입니다."), user("한식")));
        assertThat(result.continuation()).isFalse();
        assertThat(result.needsHealthTools()).isFalse();
        assertThat(result.requiresKnowledge()).isFalse();
    }

    @Test void anInterveningNonHealthUserTurnBreaksTheChoicePurpose() {
        var result = planHistory(ChatScope.HEALTH_GENERAL, List.of(
                user("오늘 섭취 기록을 참고해서 다음 식사 메뉴를 추천해줘."),
                assistant("한식 / 편의점 / 배달 중 하나를 골라 주세요."), user("다익스트라 알려줘."),
                assistant("한식 / 편의점 / 배달 중 하나를 골라 주세요."), user("한식")));
        assertThat(result.continuation()).isFalse();
        assertThat(result.needsHealthTools()).isFalse();
        assertThat(result.requiresKnowledge()).isFalse();
    }

    @Test void blockedScopeDecisionsStillWinOverAnOfferedAssistantChoice() {
        for (ChatScope blocked : List.of(ChatScope.OUT_OF_SCOPE, ChatScope.MEDICAL_HIGH_RISK, ChatScope.UNCERTAIN)) {
            var result = planHistory(blocked, List.of(
                    user("오늘 섭취 기록을 참고해서 다음 식사 메뉴를 추천해줘."),
                    assistant("한식 / 편의점 / 배달 중 하나를 골라 주세요."), user("한식")));
            assertThat(result.intent()).as("scope=%s", blocked).isEqualTo(ChatIntent.UNKNOWN);
            assertThat(result.continuation()).isFalse();
            assertThat(result.needsHealthTools()).isFalse();
        }
    }

    @Test void aNewTopicBreaksTheChainBeforeAHealthLookingFollowup() {
        var result = plan(ChatScope.HEALTH_GENERAL, "근력 운동 공식 권장 기준을 알려줘", "다익스트라 알려줘", "그럼 몇 번?");
        assertThat(result.continuation()).isFalse();
        assertThat(result.requiresKnowledge()).isFalse();
    }

    @Test void sourceNameWithKoreanParticleStillRequiresKnowledgeAndExactUnsupportedClaimAbstains() {
        var result = plan(ChatScope.HEALTH_GENERAL, "HHS에서 성인 수영 1km 완주 시간 기준을 알려줘");
        assertThat(result.requiresKnowledge()).isTrue();
        assertThat(knowledge.planForChat(result).reason()).isEqualTo(KnowledgeSearchIntent.Reason.UNSUPPORTED_EXACT_CLAIM);
        assertThat(knowledge.planForChat(result).shouldSearch()).isFalse();
    }

    @Test void typeKnownRecordRequestIsNotAppHelpButWhereQuestionIs() {
        assertThat(plan(ChatScope.APP_HEALTH_SUPPORT, "러닝 30분 기록해줘.").intent()).isEqualTo(ChatIntent.RECORD_ACTION);
        assertThat(plan(ChatScope.APP_HEALTH_SUPPORT, "운동 기록 어디서 확인해?").intent()).isEqualTo(ChatIntent.APP_HELP);
    }

    private ChatIntentDecision plan(ChatScope scope, String... turns) {
        return planHistory(scope, java.util.Arrays.stream(turns).map(ChatIntentPlannerTest::user).toList());
    }

    private ChatIntentDecision planHistory(ChatScope scope, List<ChatMessageContext> history) {
        return planner.plan(history,
                new ScopeDecision(scope, ScopeDecision.Source.FAST_RULE, ScopeDecision.ReasonCode.GENERAL_HEALTH, 0, 0, 0));
    }

    private static ChatMessageContext user(String text) { return new ChatMessageContext(ChatMessageRole.USER, text); }
    private static ChatMessageContext assistant(String text) { return new ChatMessageContext(ChatMessageRole.ASSISTANT, text); }
}
