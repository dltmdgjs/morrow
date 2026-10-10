package com.example.myserver.service;

import com.example.myserver.domain.chat.ChatConversation;
import com.example.myserver.domain.chat.ChatMessage;
import com.example.myserver.domain.chat.ChatMessageRole;
import com.example.myserver.domain.chat.ChatResponseStatus;
import com.example.myserver.domain.member.Member;
import com.example.myserver.dto.chat.ChatHistoryResponse;
import com.example.myserver.dto.chat.ChatMessageContext;
import com.example.myserver.dto.chat.ChatMessageResponse;
import com.example.myserver.dto.chat.ChatPresentationResponse;
import com.example.myserver.dto.chat.ChatSendResponse;
import com.example.myserver.dto.chat.ChatRoomResponse;
import com.example.myserver.dto.chat.ChatRoomsResponse;
import com.example.myserver.exception.ChatRoomNotFoundException;
import com.example.myserver.exception.ApiException;
import com.example.myserver.exception.ChatMessageNotFoundException;
import com.example.myserver.exception.ChatRequestIdConflictException;
import com.example.myserver.exception.ChatRetryNotAllowedException;
import com.example.myserver.exception.InvalidChatCursorException;
import com.example.myserver.exception.MemberNotFoundException;
import com.example.myserver.repository.ChatConversationRepository;
import com.example.myserver.repository.ChatMessageRepository;
import com.example.myserver.repository.MemberRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Keeps every database transaction short and separate from the OpenAI call. */
@Service
public class AiChatPersistenceService {
    private final MemberRepository members;
    private final ChatConversationRepository conversations;
    private final ChatMessageRepository messages;
    private final Clock clock;
    private final int historyLimit;
    private final int defaultPageSize;
    private final int maxPageSize;
    private final Duration pendingTimeout;

    public AiChatPersistenceService(
            MemberRepository members,
            ChatConversationRepository conversations,
            ChatMessageRepository messages,
            Clock clock,
            @Value("${app.ai.chat.history-limit:12}") int historyLimit,
            @Value("${app.ai.chat.history-page-default-size:30}") int defaultPageSize,
            @Value("${app.ai.chat.history-page-max-size:50}") int maxPageSize,
            @Value("${app.ai.chat.pending-timeout:2m}") Duration pendingTimeout) {
        if (historyLimit < 1 || historyLimit > 100) {
            throw new IllegalArgumentException("app.ai.chat.history-limit은 1~100이어야 합니다.");
        }
        if (defaultPageSize < 1 || maxPageSize < defaultPageSize || maxPageSize > 200) {
            throw new IllegalArgumentException("채팅 History page size 설정이 올바르지 않습니다.");
        }
        if (pendingTimeout.isZero() || pendingTimeout.isNegative()) {
            throw new IllegalArgumentException("채팅 PENDING timeout은 양수여야 합니다.");
        }
        this.members = members;
        this.conversations = conversations;
        this.messages = messages;
        this.clock = clock;
        this.historyLimit = historyLimit;
        this.defaultPageSize = defaultPageSize;
        this.maxPageSize = maxPageSize;
        this.pendingTimeout = pendingTimeout;
    }

    @Transactional
    public ChatHistoryResponse getOrCreateHistory(
            Long memberId, Long beforeId, Integer requestedSize) {
        return history(memberId, null, beforeId, requestedSize);
    }

    @Transactional
    public ChatHistoryResponse getRoomHistory(Long memberId, Long roomId, Long beforeId, Integer requestedSize) {
        return history(memberId, roomId, beforeId, requestedSize);
    }

    private ChatHistoryResponse history(Long memberId, Long roomId, Long beforeId, Integer requestedSize) {
        int pageSize = validatePageSize(requestedSize);
        if (beforeId != null && beforeId < 1) {
            throw new InvalidChatCursorException();
        }
        Member member = requireMemberForUpdate(memberId);
        ChatConversation conversation = roomId == null ? getOrCreateActiveConversation(member) : requireRoom(memberId, roomId);
        LocalDateTime now = LocalDateTime.now(clock);
        int expired = messages.expireStalePending(
                conversation.getId(),
                now.minus(pendingTimeout),
                ChatMessageRole.USER,
                ChatResponseStatus.PENDING,
                ChatResponseStatus.FAILED);
        if (expired > 0) conversation.touch(now);

        PageRequest limit = PageRequest.of(0, pageSize + 1);
        List<ChatMessage> newestFirst = new ArrayList<>(beforeId == null
                ? messages.findByConversationIdOrderByIdDesc(conversation.getId(), limit)
                : messages.findByConversationIdAndIdLessThanOrderByIdDesc(
                        conversation.getId(), beforeId, limit));
        boolean hasMore = newestFirst.size() > pageSize;
        if (hasMore) newestFirst.remove(newestFirst.size() - 1);
        Collections.reverse(newestFirst);

        List<ChatMessageResponse> history = responsesWithLegacyFallback(newestFirst);
        Long nextBeforeId = hasMore && !history.isEmpty() ? history.get(0).id() : null;
        return new ChatHistoryResponse(
                conversation.getId(), history, hasMore, nextBeforeId);
    }

    @Transactional
    public PreparedChat prepareSend(
            Long memberId, String content, String clientRequestId) {
        return prepareSend(memberId, null, content, clientRequestId);
    }

    @Transactional
    public PreparedChat prepareSend(Long memberId, Long roomId, String content, String clientRequestId) {
        Member member = requireMemberForUpdate(memberId);
        ChatConversation conversation = roomId == null ? getOrCreateActiveConversation(member) : requireRoom(memberId, roomId);
        LocalDateTime now = LocalDateTime.now(clock);
        ChatMessage existing = messages
                .findByConversationIdAndClientRequestIdForUpdate(
                        conversation.getId(), clientRequestId)
                .orElse(null);
        if (existing != null) {
            if (!existing.getContent().equals(content)) {
                throw new ChatRequestIdConflictException();
            }
            return prepareExisting(conversation, existing, now);
        }

        String attemptToken = newAttemptToken();
        ChatMessage userMessage = messages.save(ChatMessage.pendingUser(
                conversation, content, clientRequestId, attemptToken, now));
        if (conversation.getRoomTitle() != null && messages.countByConversationId(conversation.getId()) == 1) {
            conversation.titleFromFirstMessage(content);
        }
        conversation.touch(now);
        return generationPreparation(
                conversation, userMessage, attemptToken, true);
    }

    /** Exact-message status lookup: never claims a lease, creates history, or starts a provider.
     * Expired leases are projected as retryable FAILED without mutating the stored attempt. */
    @Transactional(readOnly = true)
    public ChatSendResponse getStatus(Long memberId, Long userMessageId) {
        return getStatus(memberId, null, userMessageId);
    }

    @Transactional(readOnly = true)
    public ChatSendResponse getStatus(Long memberId, Long roomId, Long userMessageId) {
        if (roomId != null) requireRoom(memberId, roomId);
        ChatMessage user = messages.findOwnedById(userMessageId, memberId)
                .orElseThrow(ChatMessageNotFoundException::new);
        if (roomId != null && !roomId.equals(user.getConversation().getId())) throw new ChatMessageNotFoundException();
        if (user.getRole() != ChatMessageRole.USER || !user.getConversation().isActive()) {
            throw new ChatRetryNotAllowedException();
        }
        ChatMessage assistant = messages.findByReplyToUserMessageId(userMessageId).orElse(null);
        ChatResponseStatus status = assistant != null ? ChatResponseStatus.SUCCEEDED
                : user.isPendingFresh(LocalDateTime.now(clock).minus(pendingTimeout))
                ? ChatResponseStatus.PENDING : ChatResponseStatus.FAILED;
        ChatMessageResponse snapshot = new ChatMessageResponse(user.getId(), user.getRole(),
                user.getContent(), user.getClientRequestId(), status, user.getCreatedAt());
        return new ChatSendResponse(snapshot, assistant == null ? null : response(assistant, false));
    }

    @Transactional
    public PreparedChat prepareRetry(Long memberId, Long userMessageId) {
        return prepareRetry(memberId, null, userMessageId);
    }

    @Transactional
    public PreparedChat prepareRetry(Long memberId, Long roomId, Long userMessageId) {
        requireMemberForUpdate(memberId);
        if (roomId != null) requireRoom(memberId, roomId);
        ChatMessage userMessage = messages
                .findOwnedByIdForUpdate(userMessageId, memberId)
                .orElseThrow(ChatMessageNotFoundException::new);
        if (roomId != null && !roomId.equals(userMessage.getConversation().getId())) throw new ChatMessageNotFoundException();
        if (userMessage.getRole() != ChatMessageRole.USER
                || !userMessage.getConversation().isActive()) {
            throw new ChatRetryNotAllowedException();
        }
        return prepareExisting(
                userMessage.getConversation(), userMessage, LocalDateTime.now(clock));
    }

    @Transactional
    public PersistedOutcome completeAttempt(
            Long memberId,
            Long conversationId,
            Long userMessageId,
            String attemptToken,
            String content) {
        return completeAttempt(memberId, conversationId, userMessageId, attemptToken, content, null);
    }

    @Transactional
    public PersistedOutcome completeAttempt(
            Long memberId,
            Long conversationId,
            Long userMessageId,
            String attemptToken,
            String content,
            ChatPresentationResponse presentation) {
        ChatMessage userMessage = requireOwnedUserForUpdate(
                memberId, conversationId, userMessageId);
        ChatMessage existingAssistant = messages
                .findByReplyToUserMessageId(userMessageId)
                .orElse(null);
        if (existingAssistant != null) {
            userMessage.reconcileSucceeded();
            return outcome(userMessage, existingAssistant);
        }

        if (!userMessage.complete(attemptToken)) {
            return outcome(userMessage, null);
        }

        LocalDateTime now = LocalDateTime.now(clock);
        ChatMessage assistant = messages.save(
                ChatMessage.assistant(
                        userMessage.getConversation(), userMessage, content, now,
                        ChatPresentationCodec.encode(presentation)));
        userMessage.getConversation().touch(now);
        return outcome(userMessage, assistant);
    }

    @Transactional
    public PersistedOutcome failAttempt(
            Long memberId,
            Long conversationId,
            Long userMessageId,
            String attemptToken) {
        ChatMessage userMessage = requireOwnedUserForUpdate(
                memberId, conversationId, userMessageId);
        ChatMessage existingAssistant = messages
                .findByReplyToUserMessageId(userMessageId)
                .orElse(null);
        if (existingAssistant != null) {
            userMessage.reconcileSucceeded();
            return outcome(userMessage, existingAssistant);
        }
        if (userMessage.fail(attemptToken)) {
            userMessage.getConversation().touch(LocalDateTime.now(clock));
        } else if (userMessage.getResponseStatus() == ChatResponseStatus.SUCCEEDED) {
            // A SUCCEEDED USER without its atomic ASSISTANT is not a valid steady state.
            userMessage.reconcileFailed();
        }
        return outcome(userMessage, null);
    }

    private PreparedChat prepareExisting(
            ChatConversation conversation,
            ChatMessage userMessage,
            LocalDateTime now) {
        ChatMessage existingAssistant = messages
                .findByReplyToUserMessageId(userMessage.getId())
                .orElse(null);
        if (existingAssistant != null) {
            userMessage.reconcileSucceeded();
            return terminalPreparation(
                    conversation, userMessage, existingAssistant, ClaimDisposition.SUCCEEDED);
        }

        LocalDateTime staleBefore = now.minus(pendingTimeout);
        if (userMessage.isPendingFresh(staleBefore)) {
            return terminalPreparation(
                    conversation, userMessage, null, ClaimDisposition.PENDING);
        }

        // FAILED, stale PENDING, legacy null, and inconsistent SUCCEEDED-without-reply
        // all recover by acquiring a new attempt lease on the same USER row.
        String attemptToken = newAttemptToken();
        userMessage.claim(attemptToken, now);
        conversation.touch(now);
        return generationPreparation(
                conversation, userMessage, attemptToken, false);
    }

    private PreparedChat generationPreparation(
            ChatConversation conversation,
            ChatMessage userMessage,
            String attemptToken,
            boolean newlyCreated) {
        List<ChatMessage> newestFirst = messages
                .findGenerationHistory(
                        conversation.getId(),
                        userMessage.getId(),
                        ChatMessageRole.USER,
                        ChatMessageRole.ASSISTANT,
                        PageRequest.of(0, historyLimit));
        List<ChatMessageContext> chronological = new ArrayList<>(newestFirst.size());
        for (ChatMessage message : newestFirst) {
            chronological.add(new ChatMessageContext(
                    message.getRole(), message.getContent(), message.getRole() == ChatMessageRole.ASSISTANT
                            ? ChatPresentationCodec.historyContext(message.getPresentationJson()) : null));
        }
        Collections.reverse(chronological);
        return new PreparedChat(
                conversation.getId(),
                response(userMessage, false),
                chronological,
                null,
                ClaimDisposition.GENERATE,
                attemptToken,
                newlyCreated);
    }

    private PreparedChat terminalPreparation(
            ChatConversation conversation,
            ChatMessage userMessage,
            ChatMessage assistant,
            ClaimDisposition disposition) {
        return new PreparedChat(
                conversation.getId(),
                response(userMessage, assistant != null),
                List.of(),
                assistant == null ? null : response(assistant, false),
                disposition,
                null,
                false);
    }

    private PersistedOutcome outcome(
            ChatMessage userMessage, ChatMessage assistant) {
        return new PersistedOutcome(
                new ChatSendResponse(
                        response(userMessage, assistant != null),
                        assistant == null ? null : response(assistant, false)));
    }

    private List<ChatMessageResponse> responsesWithLegacyFallback(
            List<ChatMessage> source) {
        Set<Long> legacyUserIds = new HashSet<>();
        for (ChatMessage message : source) {
            if (message.getRole() == ChatMessageRole.USER
                    && message.getResponseStatus() == null) {
                legacyUserIds.add(message.getId());
            }
        }
        Set<Long> answeredLegacyIds = legacyUserIds.isEmpty()
                ? Set.of()
                : messages.findAnsweredUserMessageIds(
                        legacyUserIds, ChatMessageRole.ASSISTANT);
        return source.stream()
                .map(message -> response(
                        message, answeredLegacyIds.contains(message.getId())))
                .toList();
    }

    static ChatMessageResponse response(
            ChatMessage message, boolean legacyAssistantExists) {
        ChatResponseStatus status = null;
        if (message.getRole() == ChatMessageRole.USER) {
            status = message.getResponseStatus();
            if (status == null) {
                status = legacyAssistantExists
                        ? ChatResponseStatus.SUCCEEDED
                        : ChatResponseStatus.FAILED;
            }
        }
        return new ChatMessageResponse(
                message.getId(),
                message.getRole(),
                message.getContent(),
                message.getClientRequestId(),
                status,
                message.getCreatedAt(),
                message.getRole() == ChatMessageRole.ASSISTANT
                        ? ChatPresentationCodec.decode(message.getPresentationJson()) : null);
    }

    private ChatMessage requireOwnedUserForUpdate(
            Long memberId, Long conversationId, Long userMessageId) {
        // Same lock order for send/retry/complete/fail/delete prevents deletion resurrection/deadlock.
        requireMemberForUpdate(memberId);
        ChatMessage userMessage = messages
                .findOwnedByIdForUpdate(userMessageId, memberId)
                .orElseThrow(ChatMessageNotFoundException::new);
        ChatConversation conversation = userMessage.getConversation();
        if (!conversation.getId().equals(conversationId)
                || !conversation.isActive()
                || userMessage.getRole() != ChatMessageRole.USER) {
            throw new ChatRetryNotAllowedException();
        }
        return userMessage;
    }

    private int validatePageSize(Integer requestedSize) {
        int pageSize = requestedSize == null ? defaultPageSize : requestedSize;
        if (pageSize < 1 || pageSize > maxPageSize) {
            throw new IllegalArgumentException(
                    "채팅 History size는 1~" + maxPageSize + "이어야 합니다.");
        }
        return pageSize;
    }

    private ChatConversation getOrCreateActiveConversation(Member member) {
        return conversations.findFirstByMemberIdAndActiveTrueAndRoomTitleIsNullOrderByIdAsc(member.getId())
                .orElseGet(() -> conversations.save(
                        new ChatConversation(member, LocalDateTime.now(clock))));
    }

    @Transactional
    public ChatRoomResponse createRoom(Long memberId, String requestedTitle) {
        Member member = requireMemberForUpdate(memberId);
        if (conversations.countByMemberIdAndActiveTrueAndRoomTitleIsNotNull(memberId) >= 100) {
            throw new ApiException(org.springframework.http.HttpStatus.CONFLICT, "채팅방은 최대 100개까지 만들 수 있습니다.");
        }
        String title = requestedTitle == null || requestedTitle.isBlank() ? "새 채팅" : requestedTitle.strip();
        if (title.length() > 80) throw new IllegalArgumentException("채팅방 제목은 80자 이하여야 합니다.");
        return ChatRoomResponse.from(conversations.save(ChatConversation.room(member, title, LocalDateTime.now(clock))));
    }

    @Transactional(readOnly = true)
    public ChatRoomsResponse getRooms(Long memberId, Long beforeId, Integer requestedSize) {
        if (!members.existsById(memberId)) throw new MemberNotFoundException();
        if (beforeId != null && beforeId < 1) throw new InvalidChatCursorException();
        int size = validatePageSize(requestedSize);
        List<ChatConversation> found = new ArrayList<>(conversations.findRooms(memberId, beforeId, PageRequest.of(0, size + 1)));
        boolean hasMore = found.size() > size;
        if (hasMore) found.remove(found.size() - 1);
        return new ChatRoomsResponse(found.stream().map(ChatRoomResponse::from).toList(), hasMore,
                hasMore ? found.get(found.size() - 1).getId() : null);
    }

    @Transactional
    public void deleteRoom(Long memberId, Long roomId) {
        requireMemberForUpdate(memberId);
        ChatConversation room = requireRoom(memberId, roomId);
        // Delete replies first because the message table has a self-referencing foreign key.
        messages.deleteRoomMessagesByRole(roomId, ChatMessageRole.ASSISTANT);
        messages.deleteRoomMessagesByRole(roomId, ChatMessageRole.USER);
        conversations.delete(room);
        conversations.flush();
    }

    private ChatConversation requireRoom(Long memberId, Long roomId) {
        return conversations.findByIdAndMemberIdAndActiveTrueAndRoomTitleIsNotNull(roomId, memberId)
                .orElseThrow(ChatRoomNotFoundException::new);
    }

    private Member requireMemberForUpdate(Long memberId) {
        return members.findByIdForUpdate(memberId)
                .orElseThrow(MemberNotFoundException::new);
    }

    private static String newAttemptToken() {
        return UUID.randomUUID().toString();
    }

    public enum ClaimDisposition {
        GENERATE,
        PENDING,
        SUCCEEDED
    }

    public record PreparedChat(
            Long conversationId,
            ChatMessageResponse userMessage,
            List<ChatMessageContext> history,
            ChatMessageResponse existingAssistant,
            ClaimDisposition disposition,
            String attemptToken,
            boolean newlyCreated) {
        public PreparedChat {
            history = List.copyOf(history);
        }
    }

    public record PersistedOutcome(ChatSendResponse response) {
        public ChatResponseStatus status() {
            return response.userMessage().responseStatus();
        }
    }
}
