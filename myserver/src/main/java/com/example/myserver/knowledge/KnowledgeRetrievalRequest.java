package com.example.myserver.knowledge;

/** Internal request. Callers, not the model, control population and topK. */
public record KnowledgeRetrievalRequest(
        String query,
        KnowledgeCategory category,
        KnowledgePopulation population,
        Integer topK) {}
