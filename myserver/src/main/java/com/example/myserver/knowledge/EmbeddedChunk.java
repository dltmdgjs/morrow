package com.example.myserver.knowledge;

public record EmbeddedChunk(ChunkDraft chunk, float[] embedding) {
    public EmbeddedChunk {
        embedding = embedding == null ? null : embedding.clone();
    }

    @Override
    public float[] embedding() {
        return embedding == null ? null : embedding.clone();
    }
}
