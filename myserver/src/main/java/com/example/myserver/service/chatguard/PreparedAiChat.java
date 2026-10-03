package com.example.myserver.service.chatguard;

import com.example.myserver.knowledge.KnowledgeSearchIntent;

/** Request-local preparation performed after idempotency claim and before private Context/provider work. */
public record PreparedAiChat(ScopeDecision scope, KnowledgeSearchIntent intent, ChatAttemptAudit audit,
        ChatIntentDecision chat) {
    public boolean fixedResponse() { return scope.blocksChat() || chat.intent() == ChatIntent.GREETING; }
    public boolean skipsHealthContext() { return fixedResponse() || !chat.needsHealthTools(); }
}
