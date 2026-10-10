package com.example.myserver.service.chatguard;

import com.example.myserver.knowledge.KnowledgeSearchIntent;
import com.example.myserver.service.ChatPresentationAssembler;

/** Request-local preparation performed after idempotency claim and before private Context/provider work. */
public record PreparedAiChat(ScopeDecision scope, KnowledgeSearchIntent intent, ChatAttemptAudit audit,
        ChatIntentDecision chat, ChatPresentationAssembler.Attempt presentationAttempt) {
    public PreparedAiChat(ScopeDecision scope, KnowledgeSearchIntent intent, ChatAttemptAudit audit,
            ChatIntentDecision chat) { this(scope, intent, audit, chat, null); }
    public PreparedAiChat withPresentation(ChatPresentationAssembler.Attempt attempt) {
        return new PreparedAiChat(scope, intent, audit, chat, attempt);
    }
    public boolean fixedResponse() { return scope.blocksChat() || chat.intent() == ChatIntent.GREETING; }
    public boolean skipsHealthContext() { return fixedResponse() || !chat.needsHealthTools(); }
}
