package com.example.myserver.knowledge;

public record ChunkDraft(String chunkId, String sectionPath, int pageStart, int pageEnd,
        String content, String contentHash) {
}
