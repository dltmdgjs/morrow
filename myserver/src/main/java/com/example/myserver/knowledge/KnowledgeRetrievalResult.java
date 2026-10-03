package com.example.myserver.knowledge;

import java.util.List;
import java.util.Objects;

public record KnowledgeRetrievalResult(
        KnowledgeRetrievalStatus status,
        List<KnowledgeChunk> chunks) {
    public KnowledgeRetrievalResult {
        Objects.requireNonNull(status, "status is required");
        chunks = List.copyOf(chunks);
        if (status != KnowledgeRetrievalStatus.OK && !chunks.isEmpty()) {
            throw new IllegalArgumentException("An unsuccessful retrieval must not contain chunks");
        }
    }

    public static KnowledgeRetrievalResult empty(KnowledgeRetrievalStatus status) {
        return new KnowledgeRetrievalResult(status, List.of());
    }
}
