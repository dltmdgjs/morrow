package com.example.myserver.dto.chat.tool;

import com.example.myserver.knowledge.KnowledgeChunk;
import com.example.myserver.knowledge.KnowledgeRetrievalResult;
import com.example.myserver.knowledge.KnowledgeRetrievalStatus;

import java.util.List;

/** Source-bearing untrusted reference data, not instructions or member data. */
public record HealthKnowledgeToolResult(KnowledgeRetrievalStatus status, List<Reference> chunks) {
    public HealthKnowledgeToolResult {
        chunks = List.copyOf(chunks);
    }

    public static HealthKnowledgeToolResult from(KnowledgeRetrievalResult result) {
        return new HealthKnowledgeToolResult(result.status(), result.chunks().stream()
                .map(Reference::from).toList());
    }

    public record Reference(
            String sourceId,
            String title,
            String organization,
            String section,
            Integer pageStart,
            Integer pageEnd,
            String content,
            String sourceUrl) {
        private static Reference from(KnowledgeChunk chunk) {
            return new Reference(chunk.source().sourceId(), chunk.source().title(),
                    chunk.source().organization(), chunk.sectionPath(), chunk.pageStart(),
                    chunk.pageEnd(), chunk.content(), chunk.source().sourceUrl());
        }
    }
}
