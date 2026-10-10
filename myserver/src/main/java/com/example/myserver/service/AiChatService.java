package com.example.myserver.service;

import com.example.myserver.domain.chat.ChatMessage;
import com.example.myserver.domain.chat.ChatResponseStatus;
import com.example.myserver.dto.ai.AiHealthContext;
import com.example.myserver.dto.chat.ChatHistoryResponse;
import com.example.myserver.dto.chat.ChatMessageRequest;
import com.example.myserver.dto.chat.ChatSendResponse;
import com.example.myserver.exception.AiChatGenerationException;
import com.example.myserver.exception.AiChatProviderUnavailableException;
import com.example.myserver.exception.AiChatReplyException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Autowired;

import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Non-transactional orchestrator. Provider calls happen between short persistence transactions. */
@Service
public class AiChatService {
    private static final Logger log = LoggerFactory.getLogger(AiChatService.class);

    private final AiChatPersistenceService persistence;
    private final AiHealthContextService healthContexts;
    private final AiHealthContextMapper contextMapper;
    private final AiChatGenerator generator;
    private final ChatPresentationAssembler presentations;

    public AiChatService(
            AiChatPersistenceService persistence,
            AiHealthContextService healthContexts,
            AiHealthContextMapper contextMapper,
            AiChatGenerator generator) {
        this(persistence, healthContexts, contextMapper, generator, null);
    }

    @Autowired
    public AiChatService(AiChatPersistenceService persistence, AiHealthContextService healthContexts,
            AiHealthContextMapper contextMapper, AiChatGenerator generator, ChatPresentationAssembler presentations) {
        this.persistence = persistence;
        this.healthContexts = healthContexts;
        this.contextMapper = contextMapper;
        this.generator = generator;
        this.presentations = presentations;
    }

    public ChatHistoryResponse getHistory(
            Long memberId, Long beforeId, Integer size) {
        return persistence.getOrCreateHistory(memberId, beforeId, size);
    }

    public ChatSendResponse getStatus(Long memberId, Long userMessageId) {
        return persistence.getStatus(memberId, userMessageId);
    }

    public ChatOperationResult send(Long memberId, ChatMessageRequest request) {
        String content = normalizeUserContent(request.message());
        String clientRequestId = normalizeClientRequestId(request.clientRequestId());
        AiChatPersistenceService.PreparedChat prepared =
                persistence.prepareSend(memberId, content, clientRequestId);
        return dispatch(memberId, prepared);
    }

    public ChatOperationResult retry(Long memberId, Long userMessageId) {
        AiChatPersistenceService.PreparedChat prepared =
                persistence.prepareRetry(memberId, userMessageId);
        return dispatch(memberId, prepared);
    }

    public ChatOperationResult sendToRoom(Long memberId, Long roomId, ChatMessageRequest request) {
        return dispatch(memberId, persistence.prepareSend(memberId, roomId,
                normalizeUserContent(request.message()), normalizeClientRequestId(request.clientRequestId())));
    }

    public ChatOperationResult retryInRoom(Long memberId, Long roomId, Long userMessageId) {
        return dispatch(memberId, persistence.prepareRetry(memberId, roomId, userMessageId));
    }

    private ChatOperationResult dispatch(
            Long memberId, AiChatPersistenceService.PreparedChat prepared) {
        if (prepared.disposition() == AiChatPersistenceService.ClaimDisposition.PENDING) {
            return result(ResponseKind.ACCEPTED, prepared);
        }
        if (prepared.disposition() == AiChatPersistenceService.ClaimDisposition.SUCCEEDED) {
            return result(ResponseKind.OK, prepared);
        }
        return generateReply(memberId, prepared);
    }

    private ChatOperationResult generateReply(
            Long memberId, AiChatPersistenceService.PreparedChat prepared) {
        long startedAt = System.nanoTime();
        log.info(
                "AI chat request started memberId={} conversationId={} userMessageId={} requestKey={} messageLength={}",
                memberId,
                prepared.conversationId(),
                prepared.userMessage().id(),
                requestKey(prepared.userMessage().clientRequestId()),
                prepared.userMessage().content().length());
        com.example.myserver.service.chatguard.PreparedAiChat policy = null;
        try {
            policy = generator instanceof com.example.myserver.service.chatguard.AiChatPreflight guarded
                    ? guarded.prepare(prepared.history()) : null;
            if (policy != null) policy.audit().correlate(prepared.userMessage().id());
            String mappedContext = "";
            if (policy != null && policy.recordAnalysis() != null && !policy.scope().blocksChat())
                policy = policy.withPresentation(ChatPresentationSupport.start(presentations, memberId, null));
            if (policy != null && policy.offersWorkoutPlan() && !policy.chat().needsHealthTools())
                policy = policy.withPresentation(ChatPresentationSupport.start(presentations, memberId, null));
            if (policy == null || !policy.skipsHealthContext()) {
                AiHealthContext healthContext = healthContexts.create(memberId);
                mappedContext = contextMapper.map(healthContext);
                if (policy != null && presentations != null
                        && (policy.chat().recordType() == com.example.myserver.service.chatguard.ChatIntentDecision.RecordType.FOOD
                            || policy.chat().recordType() == com.example.myserver.service.chatguard.ChatIntentDecision.RecordType.EXERCISE
                            || policy.chat().recordType() == com.example.myserver.service.chatguard.ChatIntentDecision.RecordType.UNKNOWN))
                    policy = policy.withPresentation(ChatPresentationSupport.start(presentations, memberId, healthContext));
            }
            String assistantContent = normalizeAssistantContent(policy == null
                    ? generator.generate(memberId, mappedContext, prepared.history())
                    : generator.generate(memberId, mappedContext, prepared.history(), policy));
            var presentation = ChatPresentationSupport.snapshot(policy == null ? null : policy.presentationAttempt());
            AiChatPersistenceService.PersistedOutcome completed = presentation == null
                    ? persistence.completeAttempt(memberId, prepared.conversationId(), prepared.userMessage().id(),
                            prepared.attemptToken(), assistantContent)
                    : persistence.completeAttempt(memberId, prepared.conversationId(), prepared.userMessage().id(),
                            prepared.attemptToken(), assistantContent, presentation);
            ChatOperationResult result = completionResult(prepared, completed);
            log.info(
                    "AI chat request completed memberId={} conversationId={} userMessageId={} status={} elapsedMs={}",
                    memberId,
                    prepared.conversationId(),
                    prepared.userMessage().id(),
                    completed.status(),
                    elapsedMillis(startedAt));
            return result;
        } catch (AiChatProviderUnavailableException | AiChatGenerationException e) {
            if (policy != null) policy.audit().finish("PREPARATION_OR_GENERATION_FAILED");
            AiChatPersistenceService.PersistedOutcome failed = persistence.failAttempt(
                    memberId,
                    prepared.conversationId(),
                    prepared.userMessage().id(),
                    prepared.attemptToken());
            log.warn(
                    "AI chat request failed memberId={} conversationId={} userMessageId={} status={} elapsedMs={} errorType={}",
                    memberId,
                    prepared.conversationId(),
                    prepared.userMessage().id(),
                    failed.status(),
                    elapsedMillis(startedAt),
                    e.getClass().getSimpleName());
            if (failed.status() == ChatResponseStatus.SUCCEEDED) {
                return new ChatOperationResult(ResponseKind.OK, failed.response());
            }
            if (failed.status() == ChatResponseStatus.PENDING) {
                return new ChatOperationResult(ResponseKind.ACCEPTED, failed.response());
            }
            throw new AiChatReplyException(
                    e.getStatus(),
                    e.getMessage(),
                    failed.response().userMessage(),
                    true,
                    e);
        } catch (RuntimeException e) {
            if (policy != null) policy.audit().finish("PREPARATION_OR_GENERATION_FAILED");
            markUnexpectedFailure(memberId, prepared, e);
            throw e;
        }
    }

    private void markUnexpectedFailure(
            Long memberId,
            AiChatPersistenceService.PreparedChat prepared,
            RuntimeException original) {
        try {
            persistence.failAttempt(
                    memberId,
                    prepared.conversationId(),
                    prepared.userMessage().id(),
                    prepared.attemptToken());
        } catch (RuntimeException persistenceFailure) {
            original.addSuppressed(persistenceFailure);
        }
    }

    private static ChatOperationResult completionResult(
            AiChatPersistenceService.PreparedChat prepared,
            AiChatPersistenceService.PersistedOutcome completed) {
        if (completed.status() == ChatResponseStatus.PENDING) {
            return new ChatOperationResult(ResponseKind.ACCEPTED, completed.response());
        }
        if (completed.status() == ChatResponseStatus.SUCCEEDED
                && completed.response().assistantMessage() != null) {
            return new ChatOperationResult(
                    prepared.newlyCreated() ? ResponseKind.CREATED : ResponseKind.OK,
                    completed.response());
        }
        return new ChatOperationResult(ResponseKind.OK, completed.response());
    }

    private static ChatOperationResult result(
            ResponseKind kind, AiChatPersistenceService.PreparedChat prepared) {
        return new ChatOperationResult(
                kind,
                new ChatSendResponse(
                        prepared.userMessage(), prepared.existingAssistant()));
    }

    static String normalizeUserContent(String content) {
        String normalized = content.strip();
        if (normalized.isBlank() || normalized.length() > ChatMessage.MAX_CONTENT_LENGTH) {
            throw new IllegalArgumentException("메시지는 1~2,000자여야 합니다.");
        }
        return normalized;
    }

    static String normalizeClientRequestId(String clientRequestId) {
        if (clientRequestId == null) {
            throw new IllegalArgumentException("clientRequestId가 필요합니다.");
        }
        try {
            UUID uuid = UUID.fromString(clientRequestId);
            String canonical = uuid.toString();
            if (!canonical.equalsIgnoreCase(clientRequestId)) {
                throw new IllegalArgumentException(
                        "clientRequestId는 UUID 형식이어야 합니다.");
            }
            return canonical;
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException(
                    "clientRequestId는 UUID 형식이어야 합니다.", e);
        }
    }

    private static String normalizeAssistantContent(String content) {
        if (content == null || content.isBlank()) throw new AiChatGenerationException();
        String normalized = content.strip();
        if (normalized.length() > ChatMessage.MAX_CONTENT_LENGTH) {
            throw new AiChatGenerationException();
        }
        return normalized;
    }

    private static String requestKey(String clientRequestId) {
        return clientRequestId == null
                ? "legacy"
                : clientRequestId.substring(0, Math.min(8, clientRequestId.length()));
    }

    private static long elapsedMillis(long startedAt) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt);
    }

    public enum ResponseKind {
        CREATED,
        OK,
        ACCEPTED
    }

    public record ChatOperationResult(
            ResponseKind kind, ChatSendResponse response) {}
}
