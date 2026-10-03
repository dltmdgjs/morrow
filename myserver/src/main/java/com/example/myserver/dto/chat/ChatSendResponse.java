package com.example.myserver.dto.chat;

public record ChatSendResponse(
        ChatMessageResponse userMessage,
        ChatMessageResponse assistantMessage) {}
