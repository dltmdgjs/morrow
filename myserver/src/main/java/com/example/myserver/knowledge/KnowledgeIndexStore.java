package com.example.myserver.knowledge;

public interface KnowledgeIndexStore {
    boolean isCurrent(String sourceId, String indexFingerprint);
    void replace(KnowledgeDocument document);
}
