package com.example.myserver.dto.chat;

import java.util.List;

public record ChatHistoryResponse(
        Long conversationId,
        List<ChatMessageResponse> messages,
        boolean hasMore,
        Long nextBeforeId) {
    public ChatHistoryResponse {
        messages = List.copyOf(messages);
    }
}
