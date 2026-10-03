package com.example.myserver.knowledge;

public record KnowledgeChunk(String chunkId, KnowledgeSource source, String sectionPath,
        int pageStart, int pageEnd, String content, String contentHash, double similarityScore) {
}
