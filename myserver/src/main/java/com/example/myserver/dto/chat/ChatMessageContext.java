package com.example.myserver.dto.chat;

import com.example.myserver.domain.chat.ChatMessageRole;

public record ChatMessageContext(ChatMessageRole role, String content, String presentationContext) {
    public ChatMessageContext(ChatMessageRole role, String content) { this(role, content, null); }
}
