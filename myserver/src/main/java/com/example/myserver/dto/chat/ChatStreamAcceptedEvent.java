package com.example.myserver.dto.chat;

public record ChatStreamAcceptedEvent(
        ChatMessageResponse userMessage,
        boolean generationStarted) {}
