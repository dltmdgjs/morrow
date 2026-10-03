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
        LocalDateTime createdAt) {}
