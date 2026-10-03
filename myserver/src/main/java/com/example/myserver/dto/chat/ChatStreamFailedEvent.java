package com.example.myserver.dto.chat;

public record ChatStreamFailedEvent(
        ChatMessageResponse userMessage,
        boolean retryable,
        String message) {}
