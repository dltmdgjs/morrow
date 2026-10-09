package com.example.myserver.service;

import com.example.myserver.domain.chat.ChatMessageRole;
import com.example.myserver.domain.chat.ChatResponseStatus;
import com.example.myserver.dto.ai.AiHealthContext;
import com.example.myserver.dto.chat.*;
import com.example.myserver.exception.AiChatProviderUnavailableException;
import com.example.myserver.exception.AiChatReplyException;
import com.example.myserver.knowledge.*;
import com.example.myserver.service.chatguard.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static com.example.myserver.support.ChatPresentationFixtures.daily;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Wiring tests use no provider, network, paid API, or user database. */
class ChatPresentationOrchestrationTest {
    private static final String REQUEST = "550e8400-e29b-41d4-a716-446655440066";
    private static final String QUESTION = "오늘 식사 기록 분석";

    @Test void synchronousGuardedGenerationPersistsTheAttemptSnapshotWithTheText() {
        Fixture f = new Fixture(true);
        when(f.attempt.presentation()).thenReturn(daily(479.0));
        when(f.generator.generate(eq(7L), eq("context"), eq(f.prepared.history()), any(PreparedAiChat.class)))
                .thenReturn(" 기록된 섭취량을 확인했어요. ");
        when(f.persistence.completeAttempt(7L, 1L, 10L, "lease", "기록된 섭취량을 확인했어요.", daily(479.0)))
                .thenReturn(success("기록된 섭취량을 확인했어요.", daily(479.0)));

        var result = f.service.send(7L, new ChatMessageRequest(QUESTION, REQUEST));

        assertThat(result.response().assistantMessage().presentation()).isEqualTo(daily(479.0));
        var captured = ArgumentCaptor.forClass(PreparedAiChat.class);
        verify(f.generator).generate(eq(7L), eq("context"), eq(f.prepared.history()), captured.capture());
        assertThat(captured.getValue().presentationAttempt()).isSameAs(f.attempt);
        verify(f.presentations).newAttempt(7L, f.context);
        verify(f.persistence).completeAttempt(7L, 1L, 10L, "lease", "기록된 섭취량을 확인했어요.", daily(479.0));
        verify(f.persistence, never()).completeAttempt(any(), any(), any(), any(), any());
    }

    @Test void nonGuardedLegacyProviderRetainsFiveArgumentTextOnlyPersistence() {
        Fixture f = new Fixture(false);
        when(f.generator.generate(7L, "context", f.prepared.history())).thenReturn("텍스트 답변");
        when(f.persistence.completeAttempt(7L, 1L, 10L, "lease", "텍스트 답변"))
                .thenReturn(success("텍스트 답변", null));

        assertThat(f.service.send(7L, new ChatMessageRequest(QUESTION, REQUEST)).response().assistantMessage().presentation()).isNull();

        verifyNoInteractions(f.presentations, f.attempt);
        verify(f.persistence).completeAttempt(7L, 1L, 10L, "lease", "텍스트 답변");
        verify(f.persistence, never()).completeAttempt(any(), any(), any(), any(), any(), any());
    }

    @Test void guardedReplyWithNoRelevantActualReadRetainsTextOnlyPersistence() {
        Fixture f = new Fixture(true);
        when(f.attempt.presentation()).thenReturn(null);
        when(f.generator.generate(eq(7L), eq("context"), eq(f.prepared.history()), any(PreparedAiChat.class))).thenReturn("텍스트 답변");
        when(f.persistence.completeAttempt(7L, 1L, 10L, "lease", "텍스트 답변")).thenReturn(success("텍스트 답변", null));

        assertThat(f.service.send(7L, new ChatMessageRequest(QUESTION, REQUEST)).response().assistantMessage().presentation()).isNull();

        verify(f.persistence).completeAttempt(7L, 1L, 10L, "lease", "텍스트 답변");
        verify(f.persistence, never()).completeAttempt(any(), any(), any(), any(), any(), any());
    }

    @Test void synchronousProviderFailureCannotPersistAPresentationOrAssistant() {
        Fixture f = new Fixture(true);
        when(f.attempt.presentation()).thenReturn(daily(479.0));
        when(f.generator.generate(eq(7L), eq("context"), eq(f.prepared.history()), any(PreparedAiChat.class)))
                .thenThrow(new AiChatProviderUnavailableException());
        when(f.persistence.failAttempt(7L, 1L, 10L, "lease")).thenReturn(failed());

        assertThatThrownBy(() -> f.service.send(7L, new ChatMessageRequest(QUESTION, REQUEST))).isInstanceOf(AiChatReplyException.class);

        verify(f.persistence).failAttempt(7L, 1L, 10L, "lease");
        verify(f.persistence, never()).completeAttempt(any(), any(), any(), any(), any());
        verify(f.persistence, never()).completeAttempt(any(), any(), any(), any(), any(), any());
    }

    @Test void fixedOutOfScopeReplyNeverConstructsAPrivateVisualAttempt() {
        Fixture f = new Fixture(true);
        var blocked = policy(ChatScope.OUT_OF_SCOPE, ChatIntent.GENERAL_HEALTH_CHAT);
        when(((AiChatPreflight) f.generator).prepare(f.prepared.history())).thenReturn(blocked);
        when(f.generator.generate(eq(7L), eq(""), eq(f.prepared.history()), same(blocked))).thenReturn("범위 밖 질문이에요.");
        when(f.persistence.completeAttempt(7L, 1L, 10L, "lease", "범위 밖 질문이에요.")).thenReturn(success("범위 밖 질문이에요.", null));

        f.service.send(7L, new ChatMessageRequest(QUESTION, REQUEST));

        verifyNoInteractions(f.health, f.mapper, f.presentations, f.attempt);
    }

    @Test void brokenOptionalSnapshotFallsBackToTextWithoutMarkingTheValidReplyFailed() {
        Fixture f = new Fixture(true);
        when(f.attempt.presentation()).thenThrow(new IllegalArgumentException("malformed optional visual"));
        when(f.generator.generate(eq(7L), eq("context"), eq(f.prepared.history()), any(PreparedAiChat.class))).thenReturn("정상 답변");
        when(f.persistence.completeAttempt(7L, 1L, 10L, "lease", "정상 답변")).thenReturn(success("정상 답변", null));

        assertThat(f.service.send(7L, new ChatMessageRequest(QUESTION, REQUEST)).response().assistantMessage().content()).isEqualTo("정상 답변");

        verify(f.persistence, never()).failAttempt(any(), any(), any(), any());
        verify(f.persistence).completeAttempt(7L, 1L, 10L, "lease", "정상 답변");
    }

    @Test void streamingKeepsExactDeltaConcatenationAndPersistsTheSameAttemptSnapshot() {
        Fixture f = new Fixture(true); Sink sink = new Sink();
        when(f.attempt.presentation()).thenReturn(daily(479.0));
        when(f.streamingGenerator.stream(eq(7L), eq("context"), eq(f.prepared.history()), any(PreparedAiChat.class)))
                .thenReturn(Flux.just(" 최근", " 기록 "));
        when(f.persistence.completeAttempt(7L, 1L, 10L, "lease", " 최근 기록 ", daily(479.0)))
                .thenReturn(success(" 최근 기록 ", daily(479.0)));

        f.streaming.send(7L, new ChatMessageRequest(QUESTION, REQUEST), sink);

        assertThat(sink.events).containsExactly("accepted", "delta", "delta", "completed", "close");
        assertThat(String.join("", sink.deltas)).isEqualTo(" 최근 기록 ");
        assertThat(sink.completed.assistantMessage().content()).isEqualTo(" 최근 기록 ");
        assertThat(sink.completed.assistantMessage().presentation()).isEqualTo(daily(479.0));
        verify(f.persistence).completeAttempt(7L, 1L, 10L, "lease", " 최근 기록 ", daily(479.0));
        verify(f.persistence, never()).completeAttempt(any(), any(), any(), any(), any());
    }

    @Test void partialStreamFailureDiscardsTheSnapshotAndDoesNotCompleteAnAssistant() {
        Fixture f = new Fixture(true); Sink sink = new Sink();
        when(f.attempt.presentation()).thenReturn(daily(479.0));
        when(f.streamingGenerator.stream(eq(7L), eq("context"), eq(f.prepared.history()), any(PreparedAiChat.class)))
                .thenReturn(Flux.concat(Flux.just("부분 답변"), Flux.error(new AiChatProviderUnavailableException())));
        when(f.persistence.failAttempt(7L, 1L, 10L, "lease")).thenReturn(failed());

        f.streaming.send(7L, new ChatMessageRequest(QUESTION, REQUEST), sink);

        assertThat(sink.events).containsExactly("accepted", "delta", "failed", "close");
        assertThat(sink.completed).isNull();
        verify(f.persistence, never()).completeAttempt(any(), any(), any(), any(), any());
        verify(f.persistence, never()).completeAttempt(any(), any(), any(), any(), any(), any());
    }

    @Test void brokenOptionalStreamingSnapshotFallsBackToTheUnchangedText() {
        Fixture f = new Fixture(true); Sink sink = new Sink();
        when(f.attempt.presentation()).thenThrow(new IllegalArgumentException("malformed optional visual"));
        when(f.streamingGenerator.stream(eq(7L), eq("context"), eq(f.prepared.history()), any(PreparedAiChat.class)))
                .thenReturn(Flux.just(" 정상", " 답변 "));
        when(f.persistence.completeAttempt(7L, 1L, 10L, "lease", " 정상 답변 ")).thenReturn(success(" 정상 답변 ", null));

        f.streaming.send(7L, new ChatMessageRequest(QUESTION, REQUEST), sink);

        assertThat(sink.events).containsExactly("accepted", "delta", "delta", "completed", "close");
        assertThat(sink.completed.assistantMessage().content()).isEqualTo(" 정상 답변 ");
        verify(f.persistence, never()).failAttempt(any(), any(), any(), any());
    }

    @Test void replayedSnapshotDoesNotRebuildTargetsOrEnterAProviderInEitherTransport() {
        Fixture f = new Fixture(true); Sink sink = new Sink();
        var saved = success("저장된 답변", daily(479.0)).response();
        var replay = new AiChatPersistenceService.PreparedChat(1L, saved.userMessage(), List.of(), saved.assistantMessage(),
                AiChatPersistenceService.ClaimDisposition.SUCCEEDED, null, false);
        when(f.persistence.prepareSend(7L, QUESTION, REQUEST)).thenReturn(replay);

        assertThat(f.service.send(7L, new ChatMessageRequest(QUESTION, REQUEST)).response()).isEqualTo(saved);
        f.streaming.send(7L, new ChatMessageRequest(QUESTION, REQUEST), sink);

        assertThat(sink.completed.assistantMessage().presentation()).isEqualTo(daily(479.0));
        verifyNoInteractions(f.health, f.mapper, f.presentations, f.attempt, f.generator, f.streamingGenerator);
    }

    @Test void guardedToolCallbackFeedsOnlySuccessfulRawMemberBoundReadsIntoTheSameAttempt() throws Exception {
        ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());
        var factory = mock(AiChatToolCallbackFactory.class);
        var conversation = mock(SpringAiConversationalGenerator.class);
        var actual = new AiCoachGuardedGenerator(new ChatScopeGuard(new FastChatScopeGuard(), mock(StructuredScopeClassifier.class)),
                new KnowledgeSearchIntentPlanner(), factory, new ReviewedKnowledgeCatalog(), mock(SpringAiGroundedDraftGenerator.class),
                new GroundedAnswerValidator(mapper), mapper, new ChatIntentPlanner(), conversation);
        String raw = "{\"date\":\"2026-10-09\",\"weight\":null,\"nutrition\":{\"totalCalories\":479,\"carbohydrate\":70,\"protein\":25,\"fat\":10},"
                + "\"exercise\":{\"totalCaloriesBurned\":0,\"totalDurationMinutes\":0},\"foodRecordCount\":1,\"foodReturnedCount\":0,"
                + "\"foodTruncated\":true,\"foods\":[],\"exerciseRecordCount\":0,\"exerciseReturnedCount\":0,\"exerciseTruncated\":false,\"exercises\":[]}";
        ToolCallback delegate = mock(ToolCallback.class);
        when(delegate.getToolDefinition()).thenReturn(ToolDefinition.builder().name("getDailyRecord").description("read daily records").inputSchema("{}").build());
        when(delegate.call(anyString())).thenReturn(raw);
        when(factory.create(7L)).thenReturn(List.of(delegate));
        var attempt = new ChatPresentationAssembler(mapper, mock(FoodMasterService.class), mock(AiHealthDataToolService.class)).newAttempt(7L, null);
        List<ChatMessageContext> history = List.of(new ChatMessageContext(ChatMessageRole.USER, QUESTION));
        var policy = actual.prepare(history).withPresentation(attempt);
        when(conversation.generate(anyString(), eq(history), anyList(), any(), any())).thenAnswer(invocation -> {
            List<ToolCallback> callbacks = invocation.getArgument(2);
            var dailyRead = callbacks.stream().filter(callback -> callback.getToolDefinition().name().equals("getDailyRecord")).findFirst().orElseThrow();
            String wrapped = dailyRead.call("{\"date\":\"2026-10-09\"}");
            assertThat(mapper.readTree(wrapped).path("data").path("date").asText()).isEqualTo("2026-10-09");
            return "실제 기록을 확인했어요.";
        });
        assertThat(attempt.presentation()).isNull();

        assertThat(actual.generate(7L, "context", history, policy)).isEqualTo("실제 기록을 확인했어요.");

        assertThat(attempt.presentation()).isNotNull();
        assertThat(attempt.presentation().blocks().get(0).consumed().calories()).isEqualTo(479.0);
        assertThat(attempt.presentation().blocks().get(0).targets()).isNull();
        verify(factory).create(7L);
        verify(delegate).call("{\"date\":\"2026-10-09\"}");
        assertThat(policy.audit().count("healthToolCalls")).isOne();
    }

    private static PreparedAiChat policy(ChatScope scope, ChatIntent intent) {
        return new PreparedAiChat(new ScopeDecision(scope, ScopeDecision.Source.FAST_RULE,
                ScopeDecision.ReasonCode.PERSONAL_RECORDS, 0, 0, 0),
                new KnowledgeSearchIntent(KnowledgeSearchIntent.Decision.NOT_REQUIRED, null, List.of(), KnowledgeSearchIntent.Reason.PERSONAL_RECORDS_ONLY),
                new ChatAttemptAudit(), new ChatIntentDecision(intent, ChatIntentDecision.RecordType.FOOD, false, QUESTION));
    }

    private static ChatMessageResponse user(ChatResponseStatus status) {
        return new ChatMessageResponse(10L, ChatMessageRole.USER, QUESTION, REQUEST, status, LocalDateTime.of(2026, 10, 9, 10, 0));
    }
    private static AiChatPersistenceService.PersistedOutcome success(String text, ChatPresentationResponse presentation) {
        return new AiChatPersistenceService.PersistedOutcome(new ChatSendResponse(user(ChatResponseStatus.SUCCEEDED),
                new ChatMessageResponse(20L, ChatMessageRole.ASSISTANT, text, null, null, LocalDateTime.of(2026, 10, 9, 10, 1), presentation)));
    }
    private static AiChatPersistenceService.PersistedOutcome failed() {
        return new AiChatPersistenceService.PersistedOutcome(new ChatSendResponse(user(ChatResponseStatus.FAILED), null));
    }

    private static final class Fixture {
        final AiChatPersistenceService persistence = mock(AiChatPersistenceService.class);
        final AiHealthContextService health = mock(AiHealthContextService.class);
        final AiHealthContextMapper mapper = mock(AiHealthContextMapper.class);
        final ChatPresentationAssembler presentations = mock(ChatPresentationAssembler.class);
        final ChatPresentationAssembler.Attempt attempt = mock(ChatPresentationAssembler.Attempt.class);
        final AiHealthContext context = mock(AiHealthContext.class);
        final AiChatPersistenceService.PreparedChat prepared = new AiChatPersistenceService.PreparedChat(1L,
                user(ChatResponseStatus.PENDING), List.of(new ChatMessageContext(ChatMessageRole.USER, QUESTION)), null,
                AiChatPersistenceService.ClaimDisposition.GENERATE, "lease", true);
        final AiChatGenerator generator;
        final AiChatStreamingGenerator streamingGenerator;
        final AiChatService service;
        final AiChatStreamingService streaming;
        Fixture(boolean guarded) {
            generator = guarded ? mock(AiChatGenerator.class, withSettings().extraInterfaces(AiChatPreflight.class)) : mock(AiChatGenerator.class);
            streamingGenerator = guarded ? mock(AiChatStreamingGenerator.class, withSettings().extraInterfaces(AiChatPreflight.class)) : mock(AiChatStreamingGenerator.class);
            when(persistence.prepareSend(7L, QUESTION, REQUEST)).thenReturn(prepared);
            when(health.create(7L)).thenReturn(context); when(mapper.map(context)).thenReturn("context");
            when(presentations.newAttempt(7L, context)).thenReturn(attempt);
            if (guarded) {
                when(((AiChatPreflight) generator).prepare(prepared.history())).thenReturn(policy(ChatScope.PERSONAL_HEALTH, ChatIntent.PERSONAL_RECORD_QUERY));
                when(((AiChatPreflight) streamingGenerator).prepare(prepared.history())).thenReturn(policy(ChatScope.PERSONAL_HEALTH, ChatIntent.PERSONAL_RECORD_QUERY));
            }
            service = new AiChatService(persistence, health, mapper, generator, presentations);
            streaming = new AiChatStreamingService(persistence, health, mapper, streamingGenerator, Runnable::run, Duration.ofSeconds(5), presentations);
        }
    }

    private static final class Sink implements AiChatStreamEventSink {
        final List<String> events = new CopyOnWriteArrayList<>();
        final List<String> deltas = new CopyOnWriteArrayList<>();
        volatile ChatStreamCompletedEvent completed;
        @Override public void accepted(ChatStreamAcceptedEvent event) { events.add("accepted"); }
        @Override public void delta(ChatStreamDeltaEvent event) { events.add("delta"); deltas.add(event.delta()); }
        @Override public void completed(ChatStreamCompletedEvent event) { events.add("completed"); completed = event; }
        @Override public void failed(ChatStreamFailedEvent event) { events.add("failed"); }
        @Override public void complete() { events.add("close"); }
    }
}
