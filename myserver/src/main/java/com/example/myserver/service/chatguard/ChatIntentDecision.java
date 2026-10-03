package com.example.myserver.service.chatguard;

import java.util.Objects;

/** Request-local only. resolvedQuestion may contain user text; never log or embed this object. */
public record ChatIntentDecision(ChatIntent intent, RecordType recordType,
        boolean continuation, String resolvedQuestion) {
    public ChatIntentDecision {
        Objects.requireNonNull(intent);
        Objects.requireNonNull(recordType);
        resolvedQuestion = resolvedQuestion == null ? "" : resolvedQuestion;
    }
    public enum RecordType { FOOD, EXERCISE, WEIGHT, UNKNOWN }
    public boolean needsHealthTools() {
        return intent == ChatIntent.PERSONAL_RECORD_QUERY || intent == ChatIntent.PERSONAL_COACHING
                || intent == ChatIntent.PERSONAL_KNOWLEDGE_COMPARISON;
    }
    public boolean requiresKnowledge() {
        return intent == ChatIntent.KNOWLEDGE_QUESTION || intent == ChatIntent.PERSONAL_KNOWLEDGE_COMPARISON;
    }
}
