package com.example.myserver.service;

import com.example.myserver.dto.chat.ChatMessageContext;
import reactor.core.publisher.Flux;

import java.util.List;

public interface AiChatStreamingGenerator {
    default Flux<String> stream(Long memberId, String healthContext, List<ChatMessageContext> history,
            com.example.myserver.service.chatguard.PreparedAiChat prepared) {
        return stream(memberId, healthContext, history);
    }
    Flux<String> stream(
            Long memberId,
            String healthContext,
            List<ChatMessageContext> history);
}
