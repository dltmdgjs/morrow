package com.example.myserver.knowledge;

import java.util.List;

public interface KnowledgeEmbeddingClient {
    List<float[]> embed(List<String> texts);
    String model();
    int dimensions();
}
