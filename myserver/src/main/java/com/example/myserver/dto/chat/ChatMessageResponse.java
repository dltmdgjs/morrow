package com.example.myserver.dto.chat;

import com.example.myserver.domain.chat.ChatMessageRole;
import com.example.myserver.domain.chat.ChatResponseStatus;

import java.time.LocalDateTime;

public record ChatMessageResponse(
        Long id,
        ChatMessageRole role,
        String content,
        String clientRequestId,
        ChatResponseStatus responseStatus,
        LocalDateTime createdAt,
        ChatPresentationResponse presentation) {
    /** Source-compatible constructor for text-only providers and old message fixtures. */
    public ChatMessageResponse(Long id, ChatMessageRole role, String content,
                               String clientRequestId, ChatResponseStatus responseStatus,
                               LocalDateTime createdAt) {
        this(id, role, content, clientRequestId, responseStatus, createdAt, null);
    }
}
