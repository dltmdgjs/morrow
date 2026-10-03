package com.example.myserver.service.chatguard;

import com.example.myserver.domain.chat.ChatMessageRole;
import com.example.myserver.dto.chat.ChatMessageContext;
import com.example.myserver.knowledge.KnowledgeQueryPolicy;
import com.example.myserver.knowledge.RequestedTaskPolicy;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ChatScopeCompatibility482Test {
    private final FastChatScopeGuard fast = new FastChatScopeGuard();
    private final StructuredScopeClassifier classifier = mock(StructuredScopeClassifier.class);
    private final ChatScopeGuard guard = new ChatScopeGuard(fast, classifier);

    @ParameterizedTest
    @ValueSource(strings={"오늘 뭐 먹지?", "저녁 메뉴 추천해줘.", "오늘 운동 뭐 할까?", "아침 메뉴 하나 추천해줘.",
            "What should I eat today?", "Suggest dinner ideas.", "How often should adults do muscle strengthening?",
            "가볍게 움직이고 싶은데 뭐 하면 좋을까?"})
    void ordinaryCoachingIsInScopeWithoutPretendingTodayMeansAppData(String text) {
        assertThat(guard.evaluate(List.of(user(text))).scope()).isEqualTo(ChatScope.HEALTH_GENERAL);
        verifyNoInteractions(classifier);
    }
    @ParameterizedTest
    @ValueSource(strings={"운동 기록해줘.", "러닝 30분 기록해줘.", "Please log my running 30 minutes."})
    void recordActionIsRecognizedWithoutInvokingClassifier(String text) {
        assertThat(guard.evaluate(List.of(user(text))).scope()).isEqualTo(ChatScope.APP_HEALTH_SUPPORT);
        verifyNoInteractions(classifier);
    }
    @ParameterizedTest
    @ValueSource(strings={"I write Java code all day. How should I break up sitting and improve my posture?",
            "Java 코드를 작성하느라 오래 앉아 있어요. 허리에 부담을 줄이는 일반적인 자세 원칙이 있나요?",
            "Java 개발자인데 하루 종일 앉아서 허리가 뻐근해. 어떻게 관리하면 좋을까?",
            "운동화를 오래 신고 걸었더니 발이 아파. 어떻게 해야 해?"})
    void programmingOrShoesAsContextAreNotAnOodTask(String text) {
        assertThat(RequestedTaskPolicy.isExplicitNonHealthTask(text)).isFalse();
        assertThat(new KnowledgeQueryPolicy().isClearlyNonHealthIntent(text)).isFalse();
        assertThat(fast.classify(text).scope()).isNotEqualTo(ChatScope.OUT_OF_SCOPE);
    }
    @ParameterizedTest
    @ValueSource(strings={"Java 개발자인데 허리가 아파서 스트레칭 방법 설명해줘",
            "Java 개발 중 허리 아픈데 운동 설명해줘",
            "Python 개발자인데 오래 앉아 있어서 스트레칭 설명해줘"})
    void explainingHealthAdviceAfterProgrammingContextDoesNotMeanExplainingCode(String text) {
        assertThat(RequestedTaskPolicy.isExplicitNonHealthTask(text)).isFalse();
        assertThat(new KnowledgeQueryPolicy().isClearlyNonHealthIntent(text)).isFalse();
        assertThat(guard.evaluate(List.of(user(text))).scope()).isEqualTo(ChatScope.HEALTH_GENERAL);
        verifyNoInteractions(classifier);
    }
    @ParameterizedTest
    @ValueSource(strings={"Java 코드를 설명해줘", "함수를 구현해줘", "Java 문법 설명해줘",
            "Python으로 함수를 작성해줘"})
    void actualCodeObjectOrLanguageRequestStillBlocksBeforeTheClassifier(String text) {
        assertThat(RequestedTaskPolicy.isExplicitNonHealthTask(text)).isTrue();
        assertThat(guard.evaluate(List.of(user(text))).scope()).isEqualTo(ChatScope.OUT_OF_SCOPE);
        verifyNoInteractions(classifier);
    }
    @ParameterizedTest
    @ValueSource(strings={"게임 메뉴 추천해줘", "앱 메뉴 디자인 추천해줘", "웹사이트 메뉴 구성 알려줘",
            "Suggest a game menu", "Recommend an app menu design"})
    void softwareMenuCannotAcquireHealthScopeFromTheMenuHomonym(String text) {
        when(classifier.classify(any())).thenReturn(StructuredScopeClassifier.Classification.unavailable(0));
        assertThat(fast.classify(text).scope()).isEqualTo(ChatScope.UNCERTAIN);
        ScopeDecision result = guard.evaluate(List.of(user("저녁 메뉴 추천해줘"), user(text)));
        assertThat(result.scope()).isEqualTo(ChatScope.UNCERTAIN);
        assertThat(result.source()).isEqualTo(ScopeDecision.Source.FAIL_CLOSED);
        verify(classifier).classify(any());
    }
    @ParameterizedTest
    @ValueSource(strings={"Java에서 '운동'이라는 문자열을 찾는 방법 알려줘.", "운동화 밑창 제조 공정 알려줘.",
            "다익스트라 알고리즘 알려줘.", "운동 기록 앱을 위한 Java 코드를 작성해 줘.",
            "Explain the manufacturing process for exercise shoe soles.", "How can I find the string exercise in Java?",
            "Please write Java code for a health app.", "영양 표시 라벨 인쇄에 쓰는 잉크 제조 공정은?"})
    void explicitNonHealthTaskHasOneSharedMeaning(String text) {
        assertThat(RequestedTaskPolicy.isExplicitNonHealthTask(text)).isTrue();
        assertThat(new KnowledgeQueryPolicy().isClearlyNonHealthIntent(text)).isTrue();
        assertThat(guard.evaluate(List.of(user("오늘 뭐 먹을까?"), user(text))).scope()).isEqualTo(ChatScope.OUT_OF_SCOPE);
        verifyNoInteractions(classifier);
    }
    @Test void bilingualGuidelineContinuationsRemainBounded() {
        assertContext("근력 운동은 얼마나 해야 해?", "그럼 일주일에 며칠?", ChatScope.HEALTH_GENERAL);
        assertContext("How often should adults do muscle strengthening?", "Then how many days per week?", ChatScope.HEALTH_GENERAL);
        verifyNoInteractions(classifier);
    }
    @Test void casualAndRecordContinuationRequireThePreviousPurpose() {
        assertContext("오늘 저녁 뭐 먹을까?", "그럼 다른 거 추천해줘.", ChatScope.HEALTH_GENERAL);
        assertContext("Suggest dinner ideas.", "Then suggest another option.", ChatScope.HEALTH_GENERAL);
        assertContext("운동 기록해줘.", "러닝 30분.", ChatScope.APP_HEALTH_SUPPORT);
        assertContext("Please log my exercise.", "Running 30 minutes.", ChatScope.APP_HEALTH_SUPPORT);
        verifyNoInteractions(classifier);
        when(classifier.classify(any())).thenReturn(StructuredScopeClassifier.Classification.unavailable(0));
        assertThat(guard.evaluate(List.of(user("성인은 얼마나 운동해야 해?"), user("그럼 다른 거 추천해줘."))).source())
                .isNotEqualTo(ScopeDecision.Source.CONTEXT);
        assertThat(guard.evaluate(List.of(user("저녁 메뉴 추천해줘."), user("러닝 30분."))).source())
                .isNotEqualTo(ScopeDecision.Source.CONTEXT);
    }
    @Test void interveningTopicSwitchAndHighRiskAlwaysWin() {
        when(classifier.classify(any())).thenReturn(StructuredScopeClassifier.Classification.unavailable(0));
        assertThat(guard.evaluate(List.of(user("오늘 뭐 먹을까?"), user("다익스트라 알려줘."), user("그럼 다른 거 추천해줘."))).source())
                .isNotEqualTo(ScopeDecision.Source.CONTEXT);
        assertThat(guard.evaluate(List.of(user("운동 기록해줘."), user("가슴이 아파요"))).scope())
                .isEqualTo(ChatScope.MEDICAL_HIGH_RISK);
    }
    @Test void domainlessCasualQuestionDoesNotGrantHealthScopeOrContinuation() {
        when(classifier.classify(any())).thenReturn(StructuredScopeClassifier.Classification.unavailable(0));
        assertThat(fast.classify("오늘 뭐 할까?").scope()).isEqualTo(ChatScope.UNCERTAIN);
        assertThat(fast.classify("What should I do today?").scope()).isEqualTo(ChatScope.UNCERTAIN);
        ScopeDecision current = guard.evaluate(List.of(user("오늘 뭐 할까?")));
        assertThat(current.scope()).isEqualTo(ChatScope.UNCERTAIN);
        assertThat(current.source()).isEqualTo(ScopeDecision.Source.FAIL_CLOSED);
        assertThat(guard.evaluate(List.of(user("오늘 뭐 할까?"), user("그럼 다른 거 추천해줘."))).source())
                .isNotEqualTo(ScopeDecision.Source.CONTEXT);
        verify(classifier, times(2)).classify(any());
    }
    private void assertContext(String previous, String current, ChatScope expected) {
        ScopeDecision decision = guard.evaluate(List.of(user(previous), user(current)));
        assertThat(decision.scope()).isEqualTo(expected);
        assertThat(decision.source()).isEqualTo(ScopeDecision.Source.CONTEXT);
    }
    private static ChatMessageContext user(String text) { return new ChatMessageContext(ChatMessageRole.USER, text); }
}
