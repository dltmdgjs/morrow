package com.example.myserver.service;

import com.example.myserver.domain.chat.ChatMessageRole;
import com.example.myserver.domain.chat.ChatResponseStatus;
import com.example.myserver.domain.food.FoodRecord;
import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.member.Member;
import com.example.myserver.dto.chat.*;
import com.example.myserver.knowledge.HealthKnowledgeRetriever;
import com.example.myserver.knowledge.KnowledgeSearchIntentPlanner;
import com.example.myserver.repository.ExerciseRecordRepository;
import com.example.myserver.repository.FoodRecordRepository;
import com.example.myserver.repository.WeightRecordRepository;
import com.example.myserver.service.chatguard.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.data.domain.PageRequest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Real routing/context/tool services with local repositories and provider doubles only. */
class AiChatRecommendedQuestionStreamingTest {
    private static final long MEMBER_ID = 7L;
    private static final String REQUEST_ID = "550e8400-e29b-41d4-a716-446655440042";
    private static final LocalDate MONDAY = LocalDate.of(2026, 9, 28);
    private static final Clock CLOCK = Clock.fixed(
            Instant.parse("2026-09-28T03:00:00Z"), ZoneId.of("Asia/Seoul"));
    private final MemberService members = mock(MemberService.class);
    private final WeightRecordRepository weights = mock(WeightRecordRepository.class);
    private final FoodRecordRepository foods = mock(FoodRecordRepository.class);
    private final ExerciseRecordRepository exercises = mock(ExerciseRecordRepository.class);
    private final AiChatPersistenceService persistence = mock(AiChatPersistenceService.class);
    private final StructuredScopeClassifier classifier = mock(StructuredScopeClassifier.class);
    private final HealthKnowledgeRetriever knowledge = mock(HealthKnowledgeRetriever.class);
    private final SpringAiGroundedDraftGenerator grounded = mock(SpringAiGroundedDraftGenerator.class);
    private final SpringAiConversationalGenerator conversation = mock(SpringAiConversationalGenerator.class);
    private final ObjectMapper mapper = new ObjectMapper().findAndRegisterModules();
    private final HealthSummaryService summaries = new HealthSummaryService(members, weights, foods, exercises);
    private final AiHealthContextService contexts = spy(
            new AiHealthContextService(members, summaries, weights, foods, exercises, CLOCK));
    private final AiHealthDataToolService healthData = new AiHealthDataToolService(
            weights, foods, exercises, mock(DailyRecordService.class), summaries, CLOCK);
    private final AiCoachGuardedGenerator generator = new AiCoachGuardedGenerator(
            new ChatScopeGuard(new FastChatScopeGuard(), classifier), new KnowledgeSearchIntentPlanner(),
            new AiChatToolCallbackFactory(healthData, knowledge), new ReviewedKnowledgeCatalog(),
            grounded, new GroundedAnswerValidator(mapper), mapper, new ChatIntentPlanner(), conversation);
    private final AiChatStreamingService service = new AiChatStreamingService(
            persistence, contexts, new AiHealthContextMapper(), generator, Runnable::run, Duration.ofSeconds(5));

    @Test
    void advertisedWeeklyDietQuestionLoadsCurrentContextAndOffersMemberBoundFoodRead() throws Exception {
        String question = "이번 주 식단은 어땠어?";
        Member member = new Member("fixture@example.test", "unused", "Fixture");
        FoodRecord sundayFood = food(member, MONDAY.minusDays(1), "이전 주 식사", 900);
        FoodRecord mondayFood = food(member, MONDAY, "이번 주 식사", 1146);
        LocalDate batchStart = MONDAY.minusDays(13);
        when(members.require(MEMBER_ID)).thenReturn(member);
        when(foods.findByMemberIdAndDateBetweenOrderByDateAscIdAsc(MEMBER_ID, batchStart, MONDAY))
                .thenReturn(List.of(sundayFood, mondayFood));
        when(foods.countByMemberIdAndDateBetween(MEMBER_ID, MONDAY, MONDAY)).thenReturn(1L);
        when(foods.findByMemberIdAndDateBetweenOrderByDateAscIdAsc(
                MEMBER_ID, MONDAY, MONDAY, PageRequest.of(0, 200))).thenReturn(List.of(mondayFood));
        String answer = "이번 주는 오늘까지 식단 1건, 1146kcal가 기록되어 있어요.";
        when(conversation.generate(anyString(), anyList(), anyList(), any(), any())).thenAnswer(invocation -> {
            String context = invocation.getArgument(0);
            ChatIntentDecision decision = invocation.getArgument(3);
            List<ToolCallback> callbacks = invocation.getArgument(2);
            assertThat(decision.intent()).isEqualTo(ChatIntent.PERSONAL_RECORD_QUERY);
            assertThat(decision.recordType()).isEqualTo(ChatIntentDecision.RecordType.FOOD);
            assertThat(context).contains("2026-09-28", "1146kcal", "이전 주 식사");
            assertThat(callbacks).extracting(t -> t.getToolDefinition().name())
                    .containsExactly("getFoodRecords", "getDailyRecord", "getHealthSummary");
            var result = mapper.readTree(callbacks.get(0).call(
                    "{\"startDate\":\"2026-09-28\",\"endDate\":\"2026-09-28\"}"));
            assertThat(result.path("data").path("recordCount").asInt()).isOne();
            assertThat(result.path("data").path("records").get(0).path("calories").asInt()).isEqualTo(1146);
            assertThat(result.toString()).contains("이번 주 식사").doesNotContain("이전 주 식사");
            return answer;
        });

        TestSink sink = send(question, answer);

        verify(contexts).create(MEMBER_ID);
        verify(foods).findByMemberIdAndDateBetweenOrderByDateAscIdAsc(MEMBER_ID, batchStart, MONDAY);
        verify(foods).findByMemberIdAndDateBetweenOrderByDateAscIdAsc(
                MEMBER_ID, MONDAY, MONDAY, PageRequest.of(0, 200));
        verifyNoInteractions(classifier, knowledge, grounded);
        assertThat(sink.failed).isNull();
        assertThat(sink.completed).isNotNull();
        assertThat(String.join("", sink.deltas)).isEqualTo(answer);
    }

    @Test
    void ordinaryMealSuggestionStreamsWithoutLoadingAnyPrivateRecords() {
        String answer = "다양한 채소와 두부를 곁들인 식사는 어때요?";
        when(conversation.generate(anyString(), anyList(), anyList(), any(), any())).thenAnswer(invocation -> {
            assertThat((String) invocation.getArgument(0)).isEmpty();
            assertThat((List<ToolCallback>) invocation.getArgument(2)).isEmpty();
            assertThat(((ChatIntentDecision) invocation.getArgument(3)).intent()).isEqualTo(ChatIntent.CASUAL_COACHING);
            return answer;
        });

        TestSink sink = send("이번 주 식단 아이디어 줘.", answer);

        verify(contexts, never()).create(anyLong());
        verifyNoInteractions(members, weights, foods, exercises, classifier, knowledge, grounded);
        assertThat(sink.failed).isNull();
        assertThat(sink.completed).isNotNull();
        assertThat(String.join("", sink.deltas)).isEqualTo(answer);
    }

    private TestSink send(String question, String answer) {
        var pending = message(10L, ChatMessageRole.USER, question, ChatResponseStatus.PENDING);
        var prepared = new AiChatPersistenceService.PreparedChat(1L, pending,
                List.of(new ChatMessageContext(ChatMessageRole.USER, question)), null,
                AiChatPersistenceService.ClaimDisposition.GENERATE, "attempt-1", true);
        when(persistence.prepareSend(MEMBER_ID, question, REQUEST_ID)).thenReturn(prepared);
        when(persistence.completeAttempt(MEMBER_ID, 1L, 10L, "attempt-1", answer)).thenReturn(
                new AiChatPersistenceService.PersistedOutcome(new ChatSendResponse(
                        message(10L, ChatMessageRole.USER, question, ChatResponseStatus.SUCCEEDED),
                        message(20L, ChatMessageRole.ASSISTANT, answer, null))));
        TestSink sink = new TestSink();
        service.send(MEMBER_ID, new ChatMessageRequest(question, REQUEST_ID), sink);
        return sink;
    }

    private static FoodRecord food(Member member, LocalDate date, String name, int calories) {
        return new FoodRecord(member, date, MealType.LUNCH, name, BigDecimal.ONE, calories,
                BigDecimal.TEN, BigDecimal.TEN, BigDecimal.ONE);
    }

    private static ChatMessageResponse message(long id, ChatMessageRole role, String content, ChatResponseStatus status) {
        return new ChatMessageResponse(id, role, content, role == ChatMessageRole.USER ? REQUEST_ID : null,
                status, LocalDateTime.of(2026, 9, 28, 12, 0));
    }

    private static class TestSink implements AiChatStreamEventSink {
        final List<String> deltas = new CopyOnWriteArrayList<>();
        volatile ChatStreamCompletedEvent completed;
        volatile ChatStreamFailedEvent failed;
        @Override public void accepted(ChatStreamAcceptedEvent event) {}
        @Override public void delta(ChatStreamDeltaEvent event) { deltas.add(event.delta()); }
        @Override public void completed(ChatStreamCompletedEvent event) { completed = event; }
        @Override public void failed(ChatStreamFailedEvent event) { failed = event; }
        @Override public void complete() {}
    }
}
