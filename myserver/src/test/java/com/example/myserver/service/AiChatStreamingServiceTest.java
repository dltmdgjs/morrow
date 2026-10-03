package com.example.myserver.service;

import com.example.myserver.domain.chat.ChatMessageRole;
import com.example.myserver.domain.chat.ChatResponseStatus;
import com.example.myserver.dto.ai.AiHealthContext;
import com.example.myserver.dto.chat.ChatMessageContext;
import com.example.myserver.dto.chat.ChatMessageRequest;
import com.example.myserver.dto.chat.ChatMessageResponse;
import com.example.myserver.dto.chat.ChatSendResponse;
import com.example.myserver.dto.chat.ChatStreamAcceptedEvent;
import com.example.myserver.dto.chat.ChatStreamCompletedEvent;
import com.example.myserver.dto.chat.ChatStreamDeltaEvent;
import com.example.myserver.dto.chat.ChatStreamFailedEvent;
import com.example.myserver.exception.AiChatProviderUnavailableException;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import reactor.core.publisher.Flux;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AiChatStreamingServiceTest {
    private static final String REQUEST_ID =
            "550e8400-e29b-41d4-a716-446655440042";
    private static final Executor DIRECT_EXECUTOR = Runnable::run;

    @Test
    void streamsOrderedDeltasThenPersistsTheirExactConcatenation() {
        Fixture fixture = fixture(Duration.ofSeconds(1));
        var prepared = prepared(true);
        when(fixture.persistence.prepareSend(7L, "질문", REQUEST_ID)).thenReturn(prepared);
        when(fixture.generator.stream(7L, "health context", prepared.history()))
                .thenReturn(Flux.just(" 최근", " 7일 "));
        when(fixture.persistence.completeAttempt(
                7L, 1L, 10L, "attempt-1", " 최근 7일 "))
                .thenReturn(succeededOutcome());
        TestSink sink = new TestSink();

        fixture.service.send(
                7L, new ChatMessageRequest(" 질문 ", REQUEST_ID), sink);

        assertThat(sink.eventNames)
                .containsExactly("accepted", "delta:1", "delta:2", "completed", "close");
        assertThat(sink.accepted.userMessage()).isEqualTo(prepared.userMessage());
        assertThat(sink.accepted.generationStarted()).isTrue();
        assertThat(sink.deltas).extracting(ChatStreamDeltaEvent::delta)
                .containsExactly(" 최근", " 7일 ");
        assertThat(sink.completed.assistantMessage().id()).isEqualTo(20L);
        verify(fixture.healthContexts).create(7L);
        verify(fixture.generator).stream(7L, "health context", prepared.history());
        verify(fixture.persistence, never()).failAttempt(
                7L, 1L, 10L, "attempt-1");
    }

    @Test
    void deliveryFailureDoesNotCancelProviderOrFinalPersistence() {
        Fixture fixture = fixture(Duration.ofSeconds(1));
        var prepared = prepared(true);
        when(fixture.persistence.prepareSend(7L, "질문", REQUEST_ID)).thenReturn(prepared);
        when(fixture.generator.stream(7L, "health context", prepared.history()))
                .thenReturn(Flux.just("계속", " 완료"));
        when(fixture.persistence.completeAttempt(
                7L, 1L, 10L, "attempt-1", "계속 완료"))
                .thenReturn(succeededOutcome());
        TestSink sink = new TestSink();
        sink.throwOnDelta = true;

        fixture.service.send(
                7L, new ChatMessageRequest("질문", REQUEST_ID), sink);

        verify(fixture.persistence).completeAttempt(
                7L, 1L, 10L, "attempt-1", "계속 완료");
        verify(fixture.persistence, never()).failAttempt(
                7L, 1L, 10L, "attempt-1");
        assertThat(sink.completed).isNotNull();
        assertThat(sink.eventNames).contains("completed", "close");
    }

    @Test
    void partialProviderFailureDiscardsPartialAndEmitsPersistedFailedUser() {
        Fixture fixture = fixture(Duration.ofSeconds(1));
        var prepared = prepared(true);
        when(fixture.persistence.prepareSend(7L, "질문", REQUEST_ID)).thenReturn(prepared);
        when(fixture.generator.stream(7L, "health context", prepared.history()))
                .thenReturn(Flux.concat(
                        Flux.just("부분 응답"),
                        Flux.error(new AiChatProviderUnavailableException())));
        when(fixture.persistence.failAttempt(7L, 1L, 10L, "attempt-1"))
                .thenReturn(failedOutcome());
        TestSink sink = new TestSink();

        fixture.service.send(
                7L, new ChatMessageRequest("질문", REQUEST_ID), sink);

        assertThat(sink.eventNames)
                .containsExactly("accepted", "delta:1", "failed", "close");
        assertThat(sink.failed.userMessage().responseStatus())
                .isEqualTo(ChatResponseStatus.FAILED);
        assertThat(sink.failed.retryable()).isTrue();
        verify(fixture.persistence, never()).completeAttempt(
                7L, 1L, 10L, "attempt-1", "부분 응답");
    }

    @Test
    void blankOrOversizedFinalResponseFailsWithoutAssistantPersistence() {
        for (Flux<String> invalid : List.of(
                Flux.just("   "),
                Flux.just("가".repeat(2_001)))) {
            Fixture fixture = fixture(Duration.ofSeconds(1));
            var prepared = prepared(true);
            when(fixture.persistence.prepareSend(7L, "질문", REQUEST_ID))
                    .thenReturn(prepared);
            when(fixture.generator.stream(7L, "health context", prepared.history()))
                    .thenReturn(invalid);
            when(fixture.persistence.failAttempt(7L, 1L, 10L, "attempt-1"))
                    .thenReturn(failedOutcome());
            TestSink sink = new TestSink();

            fixture.service.send(
                    7L, new ChatMessageRequest("질문", REQUEST_ID), sink);

            assertThat(sink.failed).isNotNull();
            verify(fixture.persistence, never()).completeAttempt(
                    org.mockito.ArgumentMatchers.anyLong(),
                    org.mockito.ArgumentMatchers.anyLong(),
                    org.mockito.ArgumentMatchers.anyLong(),
                    anyString(),
                    anyString());
        }
    }

    @Test
    void totalDeadlineExpiresEvenWhileProviderKeepsSendingDeltas() {
        Fixture fixture = fixture(Duration.ofMillis(60));
        var prepared = prepared(true);
        when(fixture.persistence.prepareSend(7L, "질문", REQUEST_ID)).thenReturn(prepared);
        when(fixture.generator.stream(7L, "health context", prepared.history()))
                .thenReturn(Flux.interval(Duration.ofMillis(3)).map(ignored -> "x"));
        when(fixture.persistence.failAttempt(7L, 1L, 10L, "attempt-1"))
                .thenReturn(failedOutcome());
        TestSink sink = new TestSink();
        long started = System.nanoTime();

        fixture.service.send(
                7L, new ChatMessageRequest("질문", REQUEST_ID), sink);

        long elapsedMillis = Duration.ofNanos(System.nanoTime() - started).toMillis();
        assertThat(elapsedMillis).isBetween(30L, 1_000L);
        assertThat(sink.deltas).isNotEmpty();
        assertThat(sink.failed).isNotNull();
        verify(fixture.persistence).failAttempt(7L, 1L, 10L, "attempt-1");
    }

    @Test
    void queueDelayConsumesTheSameClaimToTerminalDeadline() throws Exception {
        AtomicReference<Runnable> queued = new AtomicReference<>();
        Fixture fixture = fixture(Duration.ofMillis(30), queued::set);
        var prepared = prepared(true);
        AtomicInteger providerSubscriptions = new AtomicInteger();
        when(fixture.persistence.prepareSend(7L, "질문", REQUEST_ID)).thenReturn(prepared);
        when(fixture.generator.stream(7L, "health context", prepared.history()))
                .thenReturn(Flux.defer(() -> {
                    providerSubscriptions.incrementAndGet();
                    return Flux.just("too late");
                }));
        when(fixture.persistence.failAttempt(7L, 1L, 10L, "attempt-1"))
                .thenReturn(failedOutcome());
        TestSink sink = new TestSink();

        fixture.service.send(
                7L, new ChatMessageRequest("질문", REQUEST_ID), sink);
        Thread.sleep(50L);
        queued.get().run();

        assertThat(providerSubscriptions).hasValue(0);
        assertThat(sink.eventNames)
                .containsExactly("accepted", "failed", "close");
        verify(fixture.persistence).failAttempt(7L, 1L, 10L, "attempt-1");
    }

    @Test
    void rejectedBoundedExecutorPersistsFailedAndEmitsTerminalFailure() {
        Executor rejecting = ignored -> {
            throw new RejectedExecutionException("queue full");
        };
        Fixture fixture = fixture(Duration.ofSeconds(1), rejecting);
        var prepared = prepared(true);
        when(fixture.persistence.prepareSend(7L, "질문", REQUEST_ID)).thenReturn(prepared);
        when(fixture.persistence.failAttempt(7L, 1L, 10L, "attempt-1"))
                .thenReturn(failedOutcome());
        TestSink sink = new TestSink();

        fixture.service.send(
                7L, new ChatMessageRequest("질문", REQUEST_ID), sink);

        assertThat(sink.eventNames)
                .containsExactly("accepted", "failed", "close");
        assertThat(sink.failed.userMessage().responseStatus())
                .isEqualTo(ChatResponseStatus.FAILED);
        verifyNoInteractions(fixture.healthContexts, fixture.contextMapper, fixture.generator);
    }

    @Test
    void unavailableStreamingProviderBecomesFailedTerminalEvent() {
        Fixture fixture = fixture(Duration.ofSeconds(1));
        var prepared = prepared(true);
        when(fixture.persistence.prepareSend(7L, "질문", REQUEST_ID)).thenReturn(prepared);
        when(fixture.generator.stream(7L, "health context", prepared.history()))
                .thenReturn(Flux.error(new AiChatProviderUnavailableException()));
        when(fixture.persistence.failAttempt(7L, 1L, 10L, "attempt-1"))
                .thenReturn(failedOutcome());
        TestSink sink = new TestSink();

        fixture.service.send(
                7L, new ChatMessageRequest("질문", REQUEST_ID), sink);

        assertThat(sink.eventNames)
                .containsExactly("accepted", "failed", "close");
        verify(fixture.persistence, never()).completeAttempt(
                org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyLong(),
                org.mockito.ArgumentMatchers.anyLong(),
                anyString(),
                anyString());
    }

    @Test
    void streamingRetryClaimsTheExistingUserAndPersistsOneFinalAssistant() {
        Fixture fixture = fixture(Duration.ofSeconds(1));
        var prepared = prepared(false);
        when(fixture.persistence.prepareRetry(7L, 10L)).thenReturn(prepared);
        when(fixture.generator.stream(7L, "health context", prepared.history()))
                .thenReturn(Flux.just("재시도 답변"));
        when(fixture.persistence.completeAttempt(
                7L, 1L, 10L, "attempt-1", "재시도 답변"))
                .thenReturn(succeededOutcome());
        TestSink sink = new TestSink();

        fixture.service.retry(7L, 10L, sink);

        assertThat(sink.eventNames)
                .containsExactly("accepted", "delta:1", "completed", "close");
        verify(fixture.persistence).prepareRetry(7L, 10L);
        verify(fixture.persistence, never()).prepareSend(
                org.mockito.ArgumentMatchers.anyLong(), anyString(), anyString());
        verify(fixture.persistence).completeAttempt(
                7L, 1L, 10L, "attempt-1", "재시도 답변");
    }

    @Test
    void pendingAndSucceededClaimsNeverEnterProvider() {
        Fixture fixture = fixture(Duration.ofSeconds(1));
        ChatMessageResponse pendingUser = user(ChatResponseStatus.PENDING);
        ChatMessageResponse succeededUser = user(ChatResponseStatus.SUCCEEDED);
        ChatMessageResponse assistant = assistant();
        when(fixture.persistence.prepareSend(7L, "진행 중", REQUEST_ID))
                .thenReturn(new AiChatPersistenceService.PreparedChat(
                        1L,
                        pendingUser,
                        List.of(),
                        null,
                        AiChatPersistenceService.ClaimDisposition.PENDING,
                        null,
                        false));
        when(fixture.persistence.prepareRetry(7L, 10L))
                .thenReturn(new AiChatPersistenceService.PreparedChat(
                        1L,
                        succeededUser,
                        List.of(),
                        assistant,
                        AiChatPersistenceService.ClaimDisposition.SUCCEEDED,
                        null,
                        false));
        TestSink pendingSink = new TestSink();
        TestSink succeededSink = new TestSink();

        fixture.service.send(
                7L, new ChatMessageRequest("진행 중", REQUEST_ID), pendingSink);
        fixture.service.retry(7L, 10L, succeededSink);

        assertThat(pendingSink.accepted.generationStarted()).isFalse();
        assertThat(pendingSink.eventNames).containsExactly("accepted", "close");
        assertThat(succeededSink.accepted.generationStarted()).isFalse();
        assertThat(succeededSink.eventNames)
                .containsExactly("accepted", "completed", "close");
        verifyNoInteractions(fixture.healthContexts, fixture.contextMapper, fixture.generator);
    }

    private static Fixture fixture(Duration timeout) {
        return fixture(timeout, DIRECT_EXECUTOR);
    }

    private static Fixture fixture(Duration timeout, Executor executor) {
        AiChatPersistenceService persistence = mock(AiChatPersistenceService.class);
        AiHealthContextService healthContexts = mock(AiHealthContextService.class);
        AiHealthContextMapper contextMapper = mock(AiHealthContextMapper.class);
        AiChatStreamingGenerator generator = mock(AiChatStreamingGenerator.class);
        AiHealthContext healthContext = mock(AiHealthContext.class);
        when(healthContexts.create(7L)).thenReturn(healthContext);
        when(contextMapper.map(healthContext)).thenReturn("health context");
        return new Fixture(
                persistence,
                healthContexts,
                contextMapper,
                generator,
                new AiChatStreamingService(
                        persistence,
                        healthContexts,
                        contextMapper,
                        generator,
                        executor,
                        timeout));
    }

    private static AiChatPersistenceService.PreparedChat prepared(boolean newlyCreated) {
        return new AiChatPersistenceService.PreparedChat(
                1L,
                user(ChatResponseStatus.PENDING),
                List.of(new ChatMessageContext(ChatMessageRole.USER, "질문")),
                null,
                AiChatPersistenceService.ClaimDisposition.GENERATE,
                "attempt-1",
                newlyCreated);
    }

    private static AiChatPersistenceService.PersistedOutcome succeededOutcome() {
        return new AiChatPersistenceService.PersistedOutcome(
                new ChatSendResponse(user(ChatResponseStatus.SUCCEEDED), assistant()));
    }

    private static AiChatPersistenceService.PersistedOutcome failedOutcome() {
        return new AiChatPersistenceService.PersistedOutcome(
                new ChatSendResponse(user(ChatResponseStatus.FAILED), null));
    }

    private static ChatMessageResponse user(ChatResponseStatus status) {
        return new ChatMessageResponse(
                10L,
                ChatMessageRole.USER,
                "질문",
                REQUEST_ID,
                status,
                LocalDateTime.of(2026, 8, 21, 10, 0));
    }

    private static ChatMessageResponse assistant() {
        return new ChatMessageResponse(
                20L,
                ChatMessageRole.ASSISTANT,
                " 최근 7일 ",
                null,
                null,
                LocalDateTime.of(2026, 8, 21, 10, 1));
    }

    private record Fixture(
            AiChatPersistenceService persistence,
            AiHealthContextService healthContexts,
            AiHealthContextMapper contextMapper,
            AiChatStreamingGenerator generator,
            AiChatStreamingService service) {}

    private static class TestSink implements AiChatStreamEventSink {
        final List<String> eventNames = new CopyOnWriteArrayList<>();
        final List<ChatStreamDeltaEvent> deltas = new CopyOnWriteArrayList<>();
        volatile ChatStreamAcceptedEvent accepted;
        volatile ChatStreamCompletedEvent completed;
        volatile ChatStreamFailedEvent failed;
        volatile boolean throwOnDelta;

        @Override
        public void accepted(ChatStreamAcceptedEvent event) {
            accepted = event;
            eventNames.add("accepted");
        }

        @Override
        public void delta(ChatStreamDeltaEvent event) {
            if (throwOnDelta) throw new IllegalStateException("client disconnected");
            deltas.add(event);
            eventNames.add("delta:" + event.sequence());
        }

        @Override
        public void completed(ChatStreamCompletedEvent event) {
            completed = event;
            eventNames.add("completed");
        }

        @Override
        public void failed(ChatStreamFailedEvent event) {
            failed = event;
            eventNames.add("failed");
        }

        @Override
        public void complete() {
            eventNames.add("close");
        }
    }
}
