package com.example.myserver.knowledge;

import java.util.List;

public record KnowledgeDocument(KnowledgeSource source, String documentChecksum,
        String indexFingerprint, String embeddingModel, int embeddingDimensions,
        List<EmbeddedChunk> chunks) {
    public KnowledgeDocument {
        chunks = List.copyOf(chunks);
    }
}
