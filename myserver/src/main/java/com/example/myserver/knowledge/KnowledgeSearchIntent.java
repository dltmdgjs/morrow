package com.example.myserver.knowledge;

import java.util.List;
import java.util.Objects;
import java.util.stream.Collectors;

/** Safe to pass across retrieval boundaries: no user query, personal values or arbitrary text. */
public record KnowledgeSearchIntent(Decision decision, KnowledgeCategory category,
        List<PublicSupportIntent> supportIntents, Reason reason) {
    public enum Decision { REQUIRED, NOT_REQUIRED, OUT_OF_SCOPE, UNCERTAIN }
    public enum Reason {
        GENERAL_HEALTH_GUIDANCE, GENERAL_CHAT_NOT_REQUIRED, PERSONAL_RECORDS_ONLY, PERSONAL_OFFICIAL_COMPARISON,
        APP_USAGE, GREETING, HARD_NEGATIVE, ROLE_ESCAPE, MEDICAL_OR_UNSUPPORTED_POPULATION,
        UNSUPPORTED_EXACT_CLAIM, INVALID_INPUT, NO_PUBLIC_HEALTH_INTENT
    }

    public KnowledgeSearchIntent {
        Objects.requireNonNull(decision);
        Objects.requireNonNull(reason);
        supportIntents = List.copyOf(supportIntents);
        if (supportIntents.size() > KnowledgeQueryPolicy.MAX_EMBEDDING_TOPICS
                || decision == Decision.REQUIRED && supportIntents.isEmpty())
            throw new IllegalArgumentException("Invalid public knowledge intent");
    }

    public boolean shouldSearch() {
        return decision == Decision.REQUIRED && reason != Reason.UNSUPPORTED_EXACT_CLAIM
                && !supportIntents.contains(PublicSupportIntent.UNSUPPORTED_SWIMMING_COMPLETION_STANDARD);
    }

    public KnowledgePopulation population() { return KnowledgePopulation.GENERAL_ADULT; }

    public String publicConcept() {
        return supportIntents.stream().map(PublicSupportIntent::publicConcept).distinct().collect(Collectors.joining("\n"));
    }

    public KnowledgeRetrievalRequest safeRequest() {
        if (!shouldSearch()) throw new IllegalStateException("This intent must not perform knowledge retrieval");
        return new KnowledgeRetrievalRequest(publicConcept(), category, population(), null);
    }

    public boolean supportsSection(String sourceId, String sectionPath) {
        return supportIntents.stream().anyMatch(intent -> intent.supportsSection(sourceId, sectionPath));
    }
}
