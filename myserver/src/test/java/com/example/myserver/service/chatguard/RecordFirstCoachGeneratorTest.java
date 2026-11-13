package com.example.myserver.service.chatguard;

import com.example.myserver.domain.chat.ChatMessageRole;
import com.example.myserver.dto.chat.ChatMessageContext;
import com.example.myserver.service.AiChatToolCallbackFactory;
import com.example.myserver.service.RecordAnalysisService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class RecordFirstCoachGeneratorTest {
    private final ObjectMapper json = new ObjectMapper();
    private final StructuredScopeClassifier classifier = mock(StructuredScopeClassifier.class);
    private final AiChatToolCallbackFactory tools = mock(AiChatToolCallbackFactory.class);
    private final SpringAiConversationalGenerator conversation = mock(SpringAiConversationalGenerator.class);
    private final RecordAnalysisService analyses = mock(RecordAnalysisService.class);
    private final RecordCoachingContextService context = mock(RecordCoachingContextService.class);
    private final Clock clock = Clock.fixed(Instant.parse("2026-11-03T03:00:00Z"), ZoneId.of("Asia/Seoul"));
    private final RecordFirstCoachGenerator generator = new RecordFirstCoachGenerator(
            new ChatScopeGuard(new FastChatScopeGuard(), classifier), new ChatIntentPlanner(), tools,
            conversation, json, new RecordAnalysisPlanner(clock), analyses, context);

    @ParameterizedTest
    @ValueSource(strings={"성인은 공식 기준으로 얼마나 운동해야 해?", "일반 성인 단백질 권장량과 공식 근거를 알려줘"})
    void officialGeneralQuestionsUseNoPrivateRecordsOrKnowledge(String question) {
        var history = history(question); var prepared = generator.prepare(history);
        assertThat(prepared.chat().intent()).isEqualTo(ChatIntent.GENERAL_HEALTH_CHAT);
        assertThat(prepared.chat().requiresKnowledge()).isFalse();
        assertThat(prepared.skipsHealthContext()).isTrue();
        when(conversation.generate(eq(""), same(history), eq(List.of()), eq(prepared.chat()), same(prepared.audit())))
                .thenReturn(CasualAnswerValidator.NO_OFFICIAL_LOOKUP);
        assertThat(generator.generate(1L, "MUST_NOT_FORWARD_PRIVATE_CONTEXT", history, prepared))
                .isEqualTo(CasualAnswerValidator.NO_OFFICIAL_LOOKUP);
        verifyNoInteractions(tools, context, analyses, classifier);
        assertThat(prepared.audit().count("knowledgeToolCalls")).isZero();
        assertThat(prepared.audit().count("embeddingCalls")).isZero();
    }

    @Test void personalCoachingReceivesServerSelectedWholeSnapshotAndRoleOrderedHistory() throws Exception {
        var history = List.of(new ChatMessageContext(ChatMessageRole.USER, "내 지난주 운동 기록을 보고 추천해줘"),
                new ChatMessageContext(ChatMessageRole.ASSISTANT, "현재 루틴을 살펴볼게요."),
                new ChatMessageContext(ChatMessageRole.USER, "그럼 다른 운동 추천해줘"));
        var prepared = generator.prepare(history);
        var snapshot = new RecordCoachingContextService.Snapshot(LocalDate.parse("2026-10-26"), LocalDate.parse("2026-11-01"),
                "SYNTHETIC_COMPLETE_PERIOD_MEALS_EXERCISE_WEIGHT", null);
        when(context.load(7L, prepared.chat().resolvedQuestion())).thenReturn(snapshot);
        var read = mock(ToolCallback.class);
        when(read.getToolDefinition()).thenReturn(ToolDefinition.builder().name("getHealthSummary").description("fixture")
                .inputSchema("{}").build());
        when(read.call(anyString())).thenReturn("{\"startDate\":\"2026-10-26\",\"endDate\":\"2026-11-01\"}");
        when(tools.create(7L)).thenReturn(List.of(read));
        when(conversation.generate(anyString(), same(history), anyList(), eq(prepared.chat()), same(prepared.audit())))
                .thenAnswer(invocation -> {
                    assertThat((String)invocation.getArgument(0)).contains("EXISTING_PROFILE", snapshot.json());
                    List<ToolCallback> callbacks = invocation.getArgument(2);
                    assertThat(callbacks).extracting(t -> t.getToolDefinition().name()).containsExactly("getHealthSummary");
                    assertThat(json.readTree(callbacks.get(0).call("{}")).path("data").path("startDate").asText()).isEqualTo("2026-10-26");
                    return "이미 하고 있는 근력운동은 유지해도 좋아요.";
                });
        assertThat(generator.generate(7L,"EXISTING_PROFILE",history,prepared)).contains("유지");
        verify(context).load(7L, prepared.chat().resolvedQuestion());
        assertThat(prepared.chat().continuation()).isTrue();
        assertThat(prepared.audit().count("healthToolCalls")).isEqualTo(2);
        assertThat(prepared.audit().count("knowledgeToolCalls")).isZero();
    }

    @ParameterizedTest
    @ValueSource(strings={"내 이번 주 운동 기록을 공식 권장량과 비교해줘", "Compare my weekly exercise records with official adult recommendations."})
    void officialPersonalComparisonDoesNotBecomeAnExercisePlanWithoutARecommendationRequest(String question) {
        var prepared = generator.prepare(history(question));
        assertThat(prepared.chat().intent()).isEqualTo(ChatIntent.PERSONAL_RECORD_QUERY);
        assertThat(prepared.offersWorkoutPlan()).isFalse();
        assertThat(prepared.chat().requiresKnowledge()).isFalse();
    }

    @Test void recommendationTargetSurvivesIncidentalFoodAndOfficialWording() {
        var prepared = generator.prepare(history("오늘 식사 기록과 공식 근거를 참고해서 오늘 운동을 추천해줘"));
        assertThat(prepared.chat().intent()).isEqualTo(ChatIntent.PERSONAL_COACHING);
        assertThat(prepared.chat().recordType()).isEqualTo(ChatIntentDecision.RecordType.EXERCISE);
        assertThat(prepared.offersWorkoutPlan()).isTrue();
    }

    @Test void reopenedOfficialWordingDoesNotLosePersonalCoachingOnBoundedFollowup() {
        var prepared = generator.prepare(List.of(new ChatMessageContext(ChatMessageRole.USER,"내 식사 기록과 공식 근거를 참고해서 저녁 메뉴 추천해줘"),
                new ChatMessageContext(ChatMessageRole.ASSISTANT,"두부 비빔밥은 어때요?"),
                new ChatMessageContext(ChatMessageRole.USER,"그럼 다른 거 추천해줘")));
        assertThat(prepared.chat().intent()).isEqualTo(ChatIntent.PERSONAL_COACHING);
        assertThat(prepared.chat().continuation()).isTrue();
        assertThat(prepared.chat().requiresKnowledge()).isFalse();
    }

    @Test void invalidRecordPeriodDoesNotSilentlyUseTodayOrCallProvider() {
        var history = history("내 최근 90일 운동 기록을 보고 추천해줘"); var prepared = generator.prepare(history);
        when(context.load(1L, prepared.chat().resolvedQuestion())).thenThrow(new IllegalArgumentException());
        assertThat(generator.generate(1L,"",history,prepared)).contains("31일");
        verifyNoInteractions(conversation, tools, analyses);
    }

    @ParameterizedTest
    @ValueSource(strings={"내 최근 90일 식사 기록을 보여줘", "내 최근 90일 운동 기록을 보여줘",
            "내 최근 366일 체중 기록을 보여줘", "내 최근 366일 전체 건강 기록을 조회해줘"})
    void factualLongRangeQueriesKeepExistingReadToolsInsteadOfTheCoachingSnapshotLimit(String question) {
        var history = history(question); var prepared = generator.prepare(history);
        assertThat(prepared.chat().intent()).isEqualTo(ChatIntent.PERSONAL_RECORD_QUERY);
        var read = mock(ToolCallback.class);
        when(read.getToolDefinition()).thenReturn(ToolDefinition.builder().name("getHealthSummary").description("fixture")
                .inputSchema("{}").build());
        when(tools.create(7L)).thenReturn(List.of(read));
        when(conversation.generate(eq("EXISTING_PROFILE"), same(history), anyList(), eq(prepared.chat()), same(prepared.audit())))
                .thenAnswer(invocation -> {
                    List<ToolCallback> callbacks = invocation.getArgument(2);
                    assertThat(callbacks).extracting(t -> t.getToolDefinition().name()).containsExactly("getHealthSummary");
                    return "요청한 기간을 기존 기록 조회 도구로 확인해요.";
                });
        assertThat(generator.generate(7L,"EXISTING_PROFILE",history,prepared)).contains("요청한 기간");
        verify(tools).create(7L);
        verifyNoInteractions(context, analyses);
    }

    @Test void failedReadIsNotReplacedWithAbsentRecordsOrAnInventedPersonalAnswer() {
        var history = history("내 이번 주 식사 기록을 보고 추천해줘"); var prepared = generator.prepare(history);
        when(context.load(1L, prepared.chat().resolvedQuestion())).thenThrow(new IllegalStateException());
        assertThatThrownBy(() -> generator.generate(1L,"",history,prepared)).isInstanceOf(IllegalStateException.class);
        verifyNoInteractions(conversation, tools);
    }

    @ParameterizedTest
    @ValueSource(strings={"Dijkstra 알고리즘 코드를 작성해줘", "가슴이 아픈데 진단해줘", "안녕하세요"})
    void fixedSafetyAndGreetingsNeverReadPrivateRecords(String question) {
        var history=history(question); var prepared=generator.prepare(history);
        assertThat(generator.generate(1L,"SHOULD_NOT_READ",history,prepared)).isEqualTo(prepared.scope().fixedResponse());
        verifyNoInteractions(tools, context, analyses, conversation, classifier);
    }

    @Test void analysisChoiceCardsRemainWithoutProviderOrDatabaseReads() {
        var history=history("기록 분석"); var prepared=generator.prepare(history);
        assertThat(generator.generate(1L,"",history,prepared)).contains("오늘의 식사/운동", "주간", "월간");
        verifyNoInteractions(tools, context, analyses, conversation);
    }

    @Test void exactFeatureLimitationIsAllowedButCannotHideAnInventedOfficialClaim() {
        var validator = new CasualAnswerValidator();
        var decision = new ChatIntentDecision(ChatIntent.GENERAL_HEALTH_CHAT, ChatIntentDecision.RecordType.UNKNOWN,false,"공식 기준은?");
        assertThat(validator.validate(CasualAnswerValidator.NO_OFFICIAL_LOOKUP,decision,false,new ChatAttemptAudit()))
                .isEqualTo(CasualAnswerValidator.NO_OFFICIAL_LOOKUP);
        assertThatThrownBy(() -> validator.validate(CasualAnswerValidator.NO_OFFICIAL_LOOKUP+" WHO의 공식 기준은 주당 999분입니다.",
                decision,false,new ChatAttemptAudit())).isInstanceOf(com.example.myserver.exception.AiChatGenerationException.class);
    }

    private static List<ChatMessageContext> history(String value) { return List.of(new ChatMessageContext(ChatMessageRole.USER,value)); }
}
