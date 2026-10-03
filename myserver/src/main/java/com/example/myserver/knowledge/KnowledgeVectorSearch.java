package com.example.myserver.knowledge;

import java.util.List;

public interface KnowledgeVectorSearch {
    List<KnowledgeChunk> search(float[] query, KnowledgeCategory category,
            KnowledgePopulation population, int topK, double threshold, String embeddingModel);
}
