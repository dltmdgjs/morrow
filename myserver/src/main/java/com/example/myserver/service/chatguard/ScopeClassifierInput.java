package com.example.myserver.service.chatguard;

import java.util.List;

/** Only the newest user message and bounded scope labels, never personal-record tool data. */
public record ScopeClassifierInput(String message, List<ChatScope> previousUserScopes) {
    public ScopeClassifierInput {
        if (message == null || message.isBlank() || message.length() > 2_000) {
            throw new IllegalArgumentException("Invalid classifier input");
        }
        previousUserScopes = previousUserScopes == null ? List.of() : List.copyOf(previousUserScopes);
        if (previousUserScopes.size() > 2) throw new IllegalArgumentException("Too much scope context");
    }
}
