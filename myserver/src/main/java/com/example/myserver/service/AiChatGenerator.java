package com.example.myserver.service;

import com.example.myserver.dto.chat.ChatMessageContext;

import java.util.List;

public interface AiChatGenerator {
    default String generate(Long memberId, String healthContext, List<ChatMessageContext> history,
            com.example.myserver.service.chatguard.PreparedAiChat prepared) {
        return generate(memberId, healthContext, history);
    }
    String generate(
            Long memberId,
            String healthContext,
            List<ChatMessageContext> history);
}
