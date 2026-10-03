package com.example.myserver.dto.chat;

public record ChatStreamCompletedEvent(
        ChatMessageResponse userMessage,
        ChatMessageResponse assistantMessage) {}
