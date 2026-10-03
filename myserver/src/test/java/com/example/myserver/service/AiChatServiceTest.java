package com.example.myserver.service;

import com.example.myserver.domain.chat.ChatMessageRole;
import com.example.myserver.domain.chat.ChatResponseStatus;
import com.example.myserver.dto.ai.AiHealthContext;
import com.example.myserver.dto.chat.ChatMessageContext;
import com.example.myserver.dto.chat.ChatMessageRequest;
import com.example.myserver.dto.chat.ChatMessageResponse;
import com.example.myserver.dto.chat.ChatSendResponse;
import com.example.myserver.exception.AiChatProviderUnavailableException;
import com.example.myserver.exception.AiChatReplyException;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AiChatServiceTest {
    private static final String FIRST_REQUEST = "550e8400-e29b-41d4-a716-446655440000";
    private static final String SECOND_REQUEST = "550e8400-e29b-41d4-a716-446655440001";

    @Test
    void statusLookupOnlyReadsPersistenceWithoutHealthContextOrProvider() {
        AiChatPersistenceService persistence = mock(AiChatPersistenceService.class);
        AiHealthContextService healthContexts = mock(AiHealthContextService.class);
        AiHealthContextMapper mapper = mock(AiHealthContextMapper.class);
        AiChatGenerator generator = mock(AiChatGenerator.class);
        ChatSendResponse status = new ChatSendResponse(
                user(10L, FIRST_REQUEST, ChatResponseStatus.FAILED), null);
        when(persistence.getStatus(7L, 10L)).thenReturn(status);
        AiChatService service = new AiChatService(persistence, healthContexts, mapper, generator);

        assertThat(service.getStatus(7L, 10L)).isSameAs(status);
        verify(persistence).getStatus(7L, 10L);
        verifyNoInteractions(healthContexts, mapper, generator);
    }

    @Test
    void everyClaimedQuestionBuildsFreshHealthContextAndCompletesItsAttempt() {
        AiChatPersistenceService persistence = mock(AiChatPersistenceService.class);
        AiHealthContextService healthContexts = mock(AiHealthContextService.class);
        AiHealthContextMapper mapper = mock(AiHealthContextMapper.class);
        AiChatGenerator generator = mock(AiChatGenerator.class);
        AiHealthContext healthContext = mock(AiHealthContext.class);
        ChatMessageContext currentQuestion =
                new ChatMessageContext(ChatMessageRole.USER, "현재 질문");
        var first = prepared(10L, FIRST_REQUEST, List.of(currentQuestion), "attempt-1", true);
        var second = prepared(11L, SECOND_REQUEST, List.of(
                currentQuestion,
                new ChatMessageContext(ChatMessageRole.ASSISTANT, "첫 답변"),
                new ChatMessageContext(ChatMessageRole.USER, "후속 질문")), "attempt-2", true);
        when(persistence.prepareSend(7L, "현재 질문", FIRST_REQUEST)).thenReturn(first);
        when(persistence.prepareSend(7L, "후속 질문", SECOND_REQUEST)).thenReturn(second);
        when(healthContexts.create(7L)).thenReturn(healthContext);
        when(mapper.map(healthContext)).thenReturn("fresh context");
        when(generator.generate(7L, "fresh context", first.history())).thenReturn("첫 답변");
        when(generator.generate(7L, "fresh context", second.history())).thenReturn("후속 답변");
        when(persistence.completeAttempt(7L, 1L, 10L, "attempt-1", "첫 답변"))
                .thenReturn(outcome(first.userMessage(), assistant(20L, "첫 답변")));
        when(persistence.completeAttempt(7L, 1L, 11L, "attempt-2", "후속 답변"))
                .thenReturn(outcome(second.userMessage(), assistant(21L, "후속 답변")));
        AiChatService service = new AiChatService(persistence, healthContexts, mapper, generator);

        service.send(7L, new ChatMessageRequest("현재 질문", FIRST_REQUEST));
        service.send(7L, new ChatMessageRequest("후속 질문", SECOND_REQUEST));

        verify(healthContexts, times(2)).create(7L);
        verify(generator).generate(7L, "fresh context", List.of(currentQuestion));
        verify(generator).generate(7L, "fresh context", second.history());
        assertThat(first.history()).filteredOn(currentQuestion::equals).hasSize(1);
    }

    @Test
    void freshPendingAndSucceededClaimsSkipHealthContextAndProvider() {
        AiChatPersistenceService persistence = mock(AiChatPersistenceService.class);
        AiHealthContextService healthContexts = mock(AiHealthContextService.class);
        AiHealthContextMapper mapper = mock(AiHealthContextMapper.class);
        AiChatGenerator generator = mock(AiChatGenerator.class);
        ChatMessageResponse pending = user(10L, FIRST_REQUEST, ChatResponseStatus.PENDING);
        ChatMessageResponse succeeded = user(11L, SECOND_REQUEST, ChatResponseStatus.SUCCEEDED);
        ChatMessageResponse assistant = assistant(20L, "기존 답변");
        when(persistence.prepareSend(7L, "진행 중", FIRST_REQUEST))
                .thenReturn(terminal(pending, null, AiChatPersistenceService.ClaimDisposition.PENDING));
        when(persistence.prepareRetry(7L, 11L))
                .thenReturn(terminal(succeeded, assistant,
                        AiChatPersistenceService.ClaimDisposition.SUCCEEDED));
        AiChatService service = new AiChatService(persistence, healthContexts, mapper, generator);

        var pendingResult = service.send(
                7L, new ChatMessageRequest("진행 중", FIRST_REQUEST));
        var successResult = service.retry(7L, 11L);

        assertThat(pendingResult.kind()).isEqualTo(AiChatService.ResponseKind.ACCEPTED);
        assertThat(pendingResult.response().assistantMessage()).isNull();
        assertThat(successResult.kind()).isEqualTo(AiChatService.ResponseKind.OK);
        assertThat(successResult.response().assistantMessage()).isEqualTo(assistant);
        verifyNoInteractions(healthContexts, mapper, generator);
    }

    @Test
    void providerFailurePersistsFailedStatusAndReturnsThatUserInErrorContract() {
        AiChatPersistenceService persistence = mock(AiChatPersistenceService.class);
        AiHealthContextService healthContexts = mock(AiHealthContextService.class);
        AiHealthContextMapper mapper = mock(AiHealthContextMapper.class);
        AiChatGenerator generator = mock(AiChatGenerator.class);
        AiHealthContext healthContext = mock(AiHealthContext.class);
        var prepared = prepared(
                10L,
                FIRST_REQUEST,
                List.of(new ChatMessageContext(ChatMessageRole.USER, "질문")),
                "attempt-1",
                true);
        ChatMessageResponse failedUser = user(
                10L, FIRST_REQUEST, ChatResponseStatus.FAILED);
        when(persistence.prepareSend(7L, "질문", FIRST_REQUEST)).thenReturn(prepared);
        when(healthContexts.create(7L)).thenReturn(healthContext);
        when(mapper.map(healthContext)).thenReturn("context");
        when(generator.generate(7L, "context", prepared.history()))
                .thenThrow(new AiChatProviderUnavailableException());
        when(persistence.failAttempt(7L, 1L, 10L, "attempt-1"))
                .thenReturn(new AiChatPersistenceService.PersistedOutcome(
                        new ChatSendResponse(failedUser, null)));
        AiChatService service = new AiChatService(persistence, healthContexts, mapper, generator);

        assertThatThrownBy(() -> service.send(
                7L, new ChatMessageRequest("질문", FIRST_REQUEST)))
                .isInstanceOf(AiChatReplyException.class)
                .satisfies(error -> assertThat(
                        ((AiChatReplyException) error).getUserMessage().responseStatus())
                        .isEqualTo(ChatResponseStatus.FAILED));
    }

    @Test
    void unexpectedRuntimeFailureMarksTheExactAttemptFailedAndRethrowsOriginal() {
        AiChatPersistenceService persistence = mock(AiChatPersistenceService.class);
        AiHealthContextService healthContexts = mock(AiHealthContextService.class);
        AiHealthContextMapper mapper = mock(AiHealthContextMapper.class);
        AiChatGenerator generator = mock(AiChatGenerator.class);
        AiHealthContext healthContext = mock(AiHealthContext.class);
        var prepared = prepared(
                10L,
                FIRST_REQUEST,
                List.of(new ChatMessageContext(ChatMessageRole.USER, "질문")),
                "attempt-exact",
                true);
        RuntimeException original = new IllegalStateException("unexpected mapper failure");
        when(persistence.prepareSend(7L, "질문", FIRST_REQUEST)).thenReturn(prepared);
        when(healthContexts.create(7L)).thenReturn(healthContext);
        when(mapper.map(healthContext)).thenThrow(original);
        AiChatService service = new AiChatService(persistence, healthContexts, mapper, generator);

        assertThatThrownBy(() -> service.send(
                7L, new ChatMessageRequest("질문", FIRST_REQUEST)))
                .isSameAs(original);
        verify(persistence).failAttempt(7L, 1L, 10L, "attempt-exact");
        verifyNoInteractions(generator);
    }

    private static AiChatPersistenceService.PreparedChat prepared(
            Long userMessageId,
            String clientRequestId,
            List<ChatMessageContext> history,
            String attemptToken,
            boolean newlyCreated) {
        return new AiChatPersistenceService.PreparedChat(
                1L,
                user(userMessageId, clientRequestId, ChatResponseStatus.PENDING),
                history,
                null,
                AiChatPersistenceService.ClaimDisposition.GENERATE,
                attemptToken,
                newlyCreated);
    }

    private static AiChatPersistenceService.PreparedChat terminal(
            ChatMessageResponse user,
            ChatMessageResponse assistant,
            AiChatPersistenceService.ClaimDisposition disposition) {
        return new AiChatPersistenceService.PreparedChat(
                1L, user, List.of(), assistant, disposition, null, false);
    }

    private static AiChatPersistenceService.PersistedOutcome outcome(
            ChatMessageResponse pendingUser, ChatMessageResponse assistant) {
        ChatMessageResponse succeededUser = new ChatMessageResponse(
                pendingUser.id(),
                pendingUser.role(),
                pendingUser.content(),
                pendingUser.clientRequestId(),
                ChatResponseStatus.SUCCEEDED,
                pendingUser.createdAt());
        return new AiChatPersistenceService.PersistedOutcome(
                new ChatSendResponse(succeededUser, assistant));
    }

    private static ChatMessageResponse user(
            Long id, String requestId, ChatResponseStatus status) {
        return new ChatMessageResponse(
                id,
                ChatMessageRole.USER,
                id == 11L ? "기존 질문" : "질문",
                requestId,
                status,
                LocalDateTime.of(2026, 8, 18, 18, 20));
    }

    private static ChatMessageResponse assistant(Long id, String content) {
        return new ChatMessageResponse(
                id,
                ChatMessageRole.ASSISTANT,
                content,
                null,
                null,
                LocalDateTime.of(2026, 8, 18, 18, 21));
    }
}
