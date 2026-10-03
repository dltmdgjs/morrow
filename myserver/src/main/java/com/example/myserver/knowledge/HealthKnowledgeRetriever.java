package com.example.myserver.knowledge;

/** Shared, read-only retrieval boundary. It does not know about a chat or a member. */
public interface HealthKnowledgeRetriever {
    KnowledgeRetrievalResult retrieve(KnowledgeRetrievalRequest request);
}
