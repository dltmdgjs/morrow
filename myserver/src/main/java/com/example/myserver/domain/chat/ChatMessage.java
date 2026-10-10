package com.example.myserver.domain.chat;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.time.LocalDateTime;

@Entity
@Table(
        name = "chat_messages",
        uniqueConstraints = {
                @UniqueConstraint(
                        name = "uk_chat_message_reply_to_user",
                        columnNames = "reply_to_user_message_id"),
                @UniqueConstraint(
                        name = "uk_chat_message_conversation_client_request",
                        columnNames = {"conversation_id", "client_request_id"})
        },
        indexes = {
                @Index(
                        name = "idx_chat_message_conversation_id",
                        columnList = "conversation_id,id"),
                @Index(
                        name = "idx_chat_message_pending_expiry",
                        columnList = "conversation_id,response_status,processing_started_at")
        })
public class ChatMessage {
    public static final int MAX_CONTENT_LENGTH = 2_000;
    public static final int MAX_PRESENTATION_BYTES = 24_000;

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "conversation_id", nullable = false)
    private ChatConversation conversation;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ChatMessageRole role;

    @Column(nullable = false, length = MAX_CONTENT_LENGTH)
    private String content;

    /** Optional immutable, versioned GUI snapshot. Old messages remain text-only. */
    @Column(name = "presentation_json", columnDefinition = "TEXT")
    private String presentationJson;

    @Column(name = "created_at", nullable = false)
    private LocalDateTime createdAt;

    /** Null only for ASSISTANT messages and rows created before Chat 4.1. */
    @Column(name = "client_request_id", length = 36)
    private String clientRequestId;

    /** Null only for ASSISTANT messages and rows created before Chat 4.1. */
    @Enumerated(EnumType.STRING)
    @Column(name = "response_status", length = 20)
    private ChatResponseStatus responseStatus;

    /** Server-side attempt lease. It is never returned to Android. */
    @Column(name = "processing_token", length = 36)
    private String processingToken;

    @Column(name = "processing_started_at")
    private LocalDateTime processingStartedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "reply_to_user_message_id")
    private ChatMessage replyToUserMessage;

    protected ChatMessage() {}

    private ChatMessage(
            ChatConversation conversation,
            ChatMessageRole role,
            String content,
            LocalDateTime createdAt,
            ChatMessage replyToUserMessage,
            String clientRequestId,
            ChatResponseStatus responseStatus,
            String processingToken,
            LocalDateTime processingStartedAt) {
        if (conversation == null) throw new IllegalArgumentException("대화가 필요합니다.");
        if (role == null) throw new IllegalArgumentException("메시지 역할이 필요합니다.");
        if (content == null || content.isBlank()) {
            throw new IllegalArgumentException("메시지 내용이 필요합니다.");
        }
        if (content.length() > MAX_CONTENT_LENGTH) {
            throw new IllegalArgumentException("메시지는 2,000자 이하여야 합니다.");
        }
        if (createdAt == null) throw new IllegalArgumentException("메시지 생성 시간이 필요합니다.");
        if (role == ChatMessageRole.USER && replyToUserMessage != null) {
            throw new IllegalArgumentException("USER 메시지는 답장 대상을 가질 수 없습니다.");
        }
        if (role == ChatMessageRole.ASSISTANT) {
            if (replyToUserMessage == null || replyToUserMessage.role != ChatMessageRole.USER) {
                throw new IllegalArgumentException("ASSISTANT 메시지는 USER 메시지에 답해야 합니다.");
            }
            boolean sameConversation = replyToUserMessage.conversation == conversation
                    || (replyToUserMessage.conversation.getId() != null
                    && replyToUserMessage.conversation.getId().equals(conversation.getId()));
            if (!sameConversation) {
                throw new IllegalArgumentException("같은 대화의 USER 메시지에만 답할 수 있습니다.");
            }
        }
        this.conversation = conversation;
        this.role = role;
        this.content = content;
        this.createdAt = createdAt;
        this.replyToUserMessage = replyToUserMessage;
        this.clientRequestId = clientRequestId;
        this.responseStatus = responseStatus;
        this.processingToken = processingToken;
        this.processingStartedAt = processingStartedAt;
    }

    /** Creates a pre-4.1 compatible USER row. Kept for legacy-data tests only. */
    public static ChatMessage user(
            ChatConversation conversation, String content, LocalDateTime createdAt) {
        return new ChatMessage(
                conversation,
                ChatMessageRole.USER,
                content,
                createdAt,
                null,
                null,
                null,
                null,
                null);
    }

    public static ChatMessage pendingUser(
            ChatConversation conversation,
            String content,
            String clientRequestId,
            String processingToken,
            LocalDateTime createdAt) {
        if (clientRequestId == null || clientRequestId.isBlank()) {
            throw new IllegalArgumentException("clientRequestId가 필요합니다.");
        }
        if (processingToken == null || processingToken.isBlank()) {
            throw new IllegalArgumentException("처리 토큰이 필요합니다.");
        }
        return new ChatMessage(
                conversation,
                ChatMessageRole.USER,
                content,
                createdAt,
                null,
                clientRequestId,
                ChatResponseStatus.PENDING,
                processingToken,
                createdAt);
    }

    public static ChatMessage assistant(
            ChatConversation conversation,
            ChatMessage userMessage,
            String content,
            LocalDateTime createdAt) {
        return assistant(conversation, userMessage, content, createdAt, null);
    }

    public static ChatMessage assistant(
            ChatConversation conversation,
            ChatMessage userMessage,
            String content,
            LocalDateTime createdAt,
            String presentationJson) {
        if (presentationJson != null && (presentationJson.length() > MAX_PRESENTATION_BYTES
                || presentationJson.getBytes(java.nio.charset.StandardCharsets.UTF_8).length
                > MAX_PRESENTATION_BYTES)) {
            throw new IllegalArgumentException("채팅 그래픽 자료가 너무 큽니다.");
        }
        ChatMessage message = new ChatMessage(
                conversation,
                ChatMessageRole.ASSISTANT,
                content,
                createdAt,
                userMessage,
                null,
                null,
                null,
                null);
        message.presentationJson = presentationJson;
        return message;
    }

    public void claim(String token, LocalDateTime now) {
        requireUser();
        if (token == null || token.isBlank() || now == null) {
            throw new IllegalArgumentException("처리 시도 정보가 필요합니다.");
        }
        responseStatus = ChatResponseStatus.PENDING;
        processingToken = token;
        processingStartedAt = now;
    }

    public boolean complete(String token) {
        requireUser();
        if (!hasActiveToken(token)) return false;
        responseStatus = ChatResponseStatus.SUCCEEDED;
        clearProcessingLease();
        return true;
    }

    public boolean fail(String token) {
        requireUser();
        if (!hasActiveToken(token)) return false;
        responseStatus = ChatResponseStatus.FAILED;
        clearProcessingLease();
        return true;
    }

    public void reconcileSucceeded() {
        requireUser();
        responseStatus = ChatResponseStatus.SUCCEEDED;
        clearProcessingLease();
    }

    public void reconcileFailed() {
        requireUser();
        responseStatus = ChatResponseStatus.FAILED;
        clearProcessingLease();
    }

    public boolean isPendingFresh(LocalDateTime staleBefore) {
        return responseStatus == ChatResponseStatus.PENDING
                && processingStartedAt != null
                && !processingStartedAt.isBefore(staleBefore);
    }

    private boolean hasActiveToken(String token) {
        return responseStatus == ChatResponseStatus.PENDING
                && processingToken != null
                && processingToken.equals(token);
    }

    private void clearProcessingLease() {
        processingToken = null;
        processingStartedAt = null;
    }

    private void requireUser() {
        if (role != ChatMessageRole.USER) {
            throw new IllegalStateException("USER 메시지만 응답 상태를 변경할 수 있습니다.");
        }
    }

    public Long getId() { return id; }
    public ChatConversation getConversation() { return conversation; }
    public ChatMessageRole getRole() { return role; }
    public String getContent() { return content; }
    public String getPresentationJson() { return presentationJson; }
    public LocalDateTime getCreatedAt() { return createdAt; }
    public ChatMessage getReplyToUserMessage() { return replyToUserMessage; }
    public String getClientRequestId() { return clientRequestId; }
    public ChatResponseStatus getResponseStatus() { return responseStatus; }
    public String getProcessingToken() { return processingToken; }
    public LocalDateTime getProcessingStartedAt() { return processingStartedAt; }
}
