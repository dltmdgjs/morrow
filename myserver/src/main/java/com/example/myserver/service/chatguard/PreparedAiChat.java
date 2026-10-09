package com.example.myserver.service.chatguard;

import com.example.myserver.knowledge.KnowledgeSearchIntent;
import com.example.myserver.service.ChatPresentationAssembler;

/** Request-local preparation performed after idempotency claim and before private Context/provider work. */
public record PreparedAiChat(ScopeDecision scope, KnowledgeSearchIntent intent, ChatAttemptAudit audit,
        ChatIntentDecision chat, ChatPresentationAssembler.Attempt presentationAttempt, RecordAnalysisPlanner.Plan recordAnalysis) {
    public PreparedAiChat(ScopeDecision scope, KnowledgeSearchIntent intent, ChatAttemptAudit audit,
            ChatIntentDecision chat) { this(scope, intent, audit, chat, null, null); }
    public PreparedAiChat(ScopeDecision scope, KnowledgeSearchIntent intent, ChatAttemptAudit audit,
            ChatIntentDecision chat, ChatPresentationAssembler.Attempt presentationAttempt) {
        this(scope, intent, audit, chat, presentationAttempt, null);
    }
    public PreparedAiChat withPresentation(ChatPresentationAssembler.Attempt attempt) {
        return new PreparedAiChat(scope, intent, audit, chat, attempt, recordAnalysis);
    }
    public boolean fixedResponse() { return scope.blocksChat() || chat.intent() == ChatIntent.GREETING
            || recordAnalysis != null && (recordAnalysis.choices() || recordAnalysis.invalid()); }
    public boolean skipsHealthContext() { return fixedResponse() || recordAnalysis != null || !chat.needsHealthTools(); }
}
