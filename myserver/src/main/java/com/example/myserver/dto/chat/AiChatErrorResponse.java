package com.example.myserver.dto.chat;

import java.time.LocalDateTime;

public record AiChatErrorResponse(
        int status,
        String message,
        ChatMessageResponse userMessage,
        boolean retryable,
        LocalDateTime timestamp) {}
