package com.example.myserver.knowledge;

public enum KnowledgeRetrievalStatus {
    OK,
    NO_RELEVANT_KNOWLEDGE,
    OUT_OF_SCOPE,
    INVALID_REQUEST,
    DISABLED,
    EMBEDDING_UNAVAILABLE,
    KNOWLEDGE_DB_UNAVAILABLE
}
