package com.example.myserver.service;

import com.example.myserver.dto.ai.AiHealthContext;
import com.example.myserver.dto.chat.ChatPresentationResponse;

/** Optional UI failures never replace a valid text answer or reveal raw personal data in logs. */
final class ChatPresentationSupport {
    private ChatPresentationSupport() {}
    static ChatPresentationAssembler.Attempt start(ChatPresentationAssembler assembler, Long memberId, AiHealthContext context) {
        if (assembler == null) return null;
        try { return assembler.newAttempt(memberId, context); }
        catch (RuntimeException invalidVisual) { return null; }
    }
    static ChatPresentationResponse snapshot(ChatPresentationAssembler.Attempt attempt) {
        if (attempt == null) return null;
        try {
            ChatPresentationResponse response = attempt.presentation();
            return response != null && response.isValid() ? response : null;
        } catch (RuntimeException invalidVisual) { return null; }
    }
}
