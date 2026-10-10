package com.example.myserver.service;

import com.example.myserver.domain.chat.ChatMessage;
import com.example.myserver.domain.chat.ChatResponseStatus;
import com.example.myserver.dto.ai.AiHealthContext;
import com.example.myserver.dto.chat.ChatMessageRequest;
import com.example.myserver.dto.chat.ChatStreamAcceptedEvent;
import com.example.myserver.dto.chat.ChatStreamCompletedEvent;
import com.example.myserver.dto.chat.ChatStreamDeltaEvent;
import com.example.myserver.dto.chat.ChatStreamFailedEvent;
import com.example.myserver.exception.AiChatGenerationException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

import java.time.Duration;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

/** Streaming orchestrator. Provider work is detached from the Servlet connection and DB locks. */
@Service
public class AiChatStreamingService {
    private static final Logger log = LoggerFactory.getLogger(AiChatStreamingService.class);
    private static final String FAILURE_MESSAGE =
            "AI 코치 응답을 처리하지 못했습니다. 다시 시도해주세요.";

    private final AiChatPersistenceService persistence;
    private final AiHealthContextService healthContexts;
    private final AiHealthContextMapper contextMapper;
    private final AiChatStreamingGenerator generator;
    private final Executor executor;
    private final Duration totalTimeout;
    private final ChatPresentationAssembler presentations;

    public AiChatStreamingService(
            AiChatPersistenceService persistence,
            AiHealthContextService healthContexts,
            AiHealthContextMapper contextMapper,
            AiChatStreamingGenerator generator,
            @Qualifier("aiChatStreamingExecutor") Executor executor,
            @Value("${app.ai.chat.stream-total-timeout:90s}") Duration totalTimeout) {
        this(persistence, healthContexts, contextMapper, generator, executor, totalTimeout, null);
    }

    @Autowired
    public AiChatStreamingService(AiChatPersistenceService persistence, AiHealthContextService healthContexts,
            AiHealthContextMapper contextMapper, AiChatStreamingGenerator generator,
            @Qualifier("aiChatStreamingExecutor") Executor executor,
            @Value("${app.ai.chat.stream-total-timeout:90s}") Duration totalTimeout,
            ChatPresentationAssembler presentations) {
        if (totalTimeout.isZero() || totalTimeout.isNegative()) {
            throw new IllegalArgumentException("채팅 Streaming timeout은 양수여야 합니다.");
        }
        this.persistence = persistence;
        this.healthContexts = healthContexts;
        this.contextMapper = contextMapper;
        this.generator = generator;
        this.executor = executor;
        this.totalTimeout = totalTimeout;
        this.presentations = presentations;
    }

    public void send(
            Long memberId,
            ChatMessageRequest request,
            AiChatStreamEventSink sink) {
        String content = AiChatService.normalizeUserContent(request.message());
        String clientRequestId =
                AiChatService.normalizeClientRequestId(request.clientRequestId());
        start(memberId, persistence.prepareSend(memberId, content, clientRequestId), sink);
    }

    public void retry(
            Long memberId,
            Long userMessageId,
            AiChatStreamEventSink sink) {
        start(memberId, persistence.prepareRetry(memberId, userMessageId), sink);
    }

    private void start(
            Long memberId,
            AiChatPersistenceService.PreparedChat prepared,
            AiChatStreamEventSink sink) {
        boolean generationStarted =
                prepared.disposition() == AiChatPersistenceService.ClaimDisposition.GENERATE;
        emitSafely(
                prepared,
                "accepted",
                () -> sink.accepted(new ChatStreamAcceptedEvent(
                        prepared.userMessage(), generationStarted)));

        if (prepared.disposition() == AiChatPersistenceService.ClaimDisposition.PENDING) {
            completeSafely(prepared, sink);
            return;
        }
        if (prepared.disposition() == AiChatPersistenceService.ClaimDisposition.SUCCEEDED) {
            emitSafely(
                    prepared,
                    "completed",
                    () -> sink.completed(new ChatStreamCompletedEvent(
                            prepared.userMessage(), prepared.existingAssistant())));
            completeSafely(prepared, sink);
            return;
        }

        long deadlineNanos = System.nanoTime() + totalTimeout.toNanos();
        try {
            executor.execute(() -> generate(memberId, prepared, sink, deadlineNanos));
        } catch (RuntimeException rejected) {
            fail(memberId, prepared, sink, rejected, 0, 0, System.nanoTime());
        }
    }

    private void generate(
            Long memberId,
            AiChatPersistenceService.PreparedChat prepared,
            AiChatStreamEventSink sink,
            long deadlineNanos) {
        long startedAt = System.nanoTime();
        StringBuilder content = new StringBuilder();
        long[] sequence = {0L};

        log.info(
                "AI chat stream started memberId={} conversationId={} userMessageId={}",
                memberId,
                prepared.conversationId(),
                prepared.userMessage().id());
        try {
            // The existing total deadline also covers the new classifier and Context stages.
            // A blocking classifier cannot hold this stream open beyond its deadline.
            var attempt = new java.util.concurrent.atomic.AtomicReference<ChatPresentationAssembler.Attempt>();
            Flux<String> provider = Flux.defer(() -> {
                var policy = generator instanceof com.example.myserver.service.chatguard.AiChatPreflight guarded
                        ? guarded.prepare(prepared.history()) : null;
                if (policy != null) policy.audit().correlate(prepared.userMessage().id());
                try {
                    String mappedContext = "";
                    if (policy != null && policy.recordAnalysis() != null && !policy.scope().blocksChat()) {
                        var visual = ChatPresentationSupport.start(presentations, memberId, null);
                        attempt.set(visual);
                        policy = policy.withPresentation(visual);
                    }
                    if (policy != null && policy.offersWorkoutPlan() && !policy.chat().needsHealthTools()) {
                        var visual = ChatPresentationSupport.start(presentations, memberId, null);
                        attempt.set(visual);
                        policy = policy.withPresentation(visual);
                    }
                    if (policy == null || !policy.skipsHealthContext()) {
                        AiHealthContext healthContext = healthContexts.create(memberId);
                        mappedContext = contextMapper.map(healthContext);
                        if (policy != null && presentations != null
                                && (policy.chat().recordType() == com.example.myserver.service.chatguard.ChatIntentDecision.RecordType.FOOD
                                    || policy.chat().recordType() == com.example.myserver.service.chatguard.ChatIntentDecision.RecordType.EXERCISE
                                    || policy.chat().recordType() == com.example.myserver.service.chatguard.ChatIntentDecision.RecordType.UNKNOWN)) {
                            var visual = ChatPresentationSupport.start(presentations, memberId, healthContext);
                            attempt.set(visual);
                            policy = policy.withPresentation(visual);
                        }
                    }
                    Flux<String> result = policy == null
                            ? generator.stream(memberId, mappedContext, prepared.history())
                            : generator.stream(memberId, mappedContext, prepared.history(), policy);
                    if (result == null) throw new AiChatGenerationException();
                    return result;
                } catch (RuntimeException failure) {
                    if (policy != null) policy.audit().finish("PREPARATION_FAILED");
                    throw failure;
                }
            }).subscribeOn(reactor.core.scheduler.Schedulers.boundedElastic());
            Duration remaining = remaining(deadlineNanos);

            enforceTotalTimeout(provider, remaining)
                    .<String>handle((delta, downstream) -> {
                        if (delta.isEmpty()) return;
                        if (delta.length() > ChatMessage.MAX_CONTENT_LENGTH - content.length()) {
                            downstream.error(new AiChatGenerationException());
                            return;
                        }
                        content.append(delta);
                        downstream.next(delta);
                    })
                    .doOnNext(delta -> {
                        long nextSequence = ++sequence[0];
                        emitSafely(
                                prepared,
                                "delta",
                                () -> sink.delta(new ChatStreamDeltaEvent(
                                        prepared.userMessage().id(), nextSequence, delta)));
                    })
                    .blockLast();

            String finalContent = validateFinalContent(content);
            var presentation = ChatPresentationSupport.snapshot(attempt.get());
            AiChatPersistenceService.PersistedOutcome completed = presentation == null
                    ? persistence.completeAttempt(memberId, prepared.conversationId(), prepared.userMessage().id(),
                            prepared.attemptToken(), finalContent)
                    : persistence.completeAttempt(memberId, prepared.conversationId(), prepared.userMessage().id(),
                            prepared.attemptToken(), finalContent, presentation);
            emitOutcome(prepared, completed, sink, FAILURE_MESSAGE);
            log.info(
                    "AI chat stream completed memberId={} conversationId={} userMessageId={} status={} chunks={} responseLength={} elapsedMs={}",
                    memberId,
                    prepared.conversationId(),
                    prepared.userMessage().id(),
                    completed.status(),
                    sequence[0],
                    content.length(),
                    elapsedMillis(startedAt));
        } catch (RuntimeException failure) {
            fail(
                    memberId,
                    prepared,
                    sink,
                    failure,
                    sequence[0],
                    content.length(),
                    startedAt);
        }
    }

    static Flux<String> enforceTotalTimeout(Flux<String> source, Duration remaining) {
        if (remaining.isZero() || remaining.isNegative()) {
            return Flux.error(new AiChatGenerationException());
        }
        Mono<Void> deadline = Mono.delay(remaining)
                .then(Mono.error(new AiChatGenerationException()));
        return source.takeUntilOther(deadline);
    }

    private static Duration remaining(long deadlineNanos) {
        long remainingNanos = deadlineNanos - System.nanoTime();
        return remainingNanos <= 0
                ? Duration.ZERO
                : Duration.ofNanos(remainingNanos);
    }

    private static String validateFinalContent(StringBuilder content) {
        if (content.isEmpty() || content.toString().isBlank()) {
            throw new AiChatGenerationException();
        }
        // Do not trim: the persisted final content must equal the exact delta concatenation.
        return content.toString();
    }

    private void fail(
            Long memberId,
            AiChatPersistenceService.PreparedChat prepared,
            AiChatStreamEventSink sink,
            RuntimeException failure,
            long chunkCount,
            int responseLength,
            long startedAt) {
        try {
            AiChatPersistenceService.PersistedOutcome failed = persistence.failAttempt(
                    memberId,
                    prepared.conversationId(),
                    prepared.userMessage().id(),
                    prepared.attemptToken());
            emitOutcome(prepared, failed, sink, FAILURE_MESSAGE);
            log.warn(
                    "AI chat stream failed memberId={} conversationId={} userMessageId={} status={} chunks={} responseLength={} elapsedMs={} errorType={}",
                    memberId,
                    prepared.conversationId(),
                    prepared.userMessage().id(),
                    failed.status(),
                    chunkCount,
                    responseLength,
                    elapsedMillis(startedAt),
                    failure.getClass().getSimpleName());
        } catch (RuntimeException persistenceFailure) {
            failure.addSuppressed(persistenceFailure);
            log.error(
                    "AI chat stream failure could not be persisted memberId={} conversationId={} userMessageId={} errorType={}",
                    memberId,
                    prepared.conversationId(),
                    prepared.userMessage().id(),
                    persistenceFailure.getClass().getSimpleName());
            completeSafely(prepared, sink);
        }
    }

    private void emitOutcome(
            AiChatPersistenceService.PreparedChat prepared,
            AiChatPersistenceService.PersistedOutcome outcome,
            AiChatStreamEventSink sink,
            String failureMessage) {
        if (outcome.status() == ChatResponseStatus.SUCCEEDED
                && outcome.response().assistantMessage() != null) {
            emitSafely(
                    prepared,
                    "completed",
                    () -> sink.completed(new ChatStreamCompletedEvent(
                            outcome.response().userMessage(),
                            outcome.response().assistantMessage())));
        } else if (outcome.status() == ChatResponseStatus.FAILED) {
            emitSafely(
                    prepared,
                    "failed",
                    () -> sink.failed(new ChatStreamFailedEvent(
                            outcome.response().userMessage(), true, failureMessage)));
        }
        // PENDING means a newer token owns the USER; this old stream emits no false terminal state.
        completeSafely(prepared, sink);
    }

    private void emitSafely(
            AiChatPersistenceService.PreparedChat prepared,
            String eventName,
            Runnable emitterCall) {
        try {
            emitterCall.run();
        } catch (RuntimeException transportFailure) {
            log.debug(
                    "AI chat stream delivery closed conversationId={} userMessageId={} event={} errorType={}",
                    prepared.conversationId(),
                    prepared.userMessage().id(),
                    eventName,
                    transportFailure.getClass().getSimpleName());
        }
    }

    private void completeSafely(
            AiChatPersistenceService.PreparedChat prepared,
            AiChatStreamEventSink sink) {
        emitSafely(prepared, "close", sink::complete);
    }

    private static long elapsedMillis(long startedAt) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
    }
}
