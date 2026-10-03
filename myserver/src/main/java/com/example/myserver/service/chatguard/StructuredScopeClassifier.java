package com.example.myserver.service.chatguard;

public interface StructuredScopeClassifier {
    Classification classify(ScopeClassifierInput input);

    record Classification(ChatScope scope, int providerCalls, boolean successful) {
        public Classification {
            if (scope == null || providerCalls < 0 || providerCalls > 1) {
                throw new IllegalArgumentException("Invalid classification result");
            }
        }
        public static Classification unavailable(int calls) {
            return new Classification(ChatScope.UNCERTAIN, calls, false);
        }
    }
}
