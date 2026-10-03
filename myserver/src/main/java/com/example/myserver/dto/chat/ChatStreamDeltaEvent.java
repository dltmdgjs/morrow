package com.example.myserver.dto.chat;

public record ChatStreamDeltaEvent(
        Long userMessageId,
        long sequence,
        String delta) {}
