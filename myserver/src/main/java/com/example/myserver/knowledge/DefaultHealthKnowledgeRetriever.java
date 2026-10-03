package com.example.myserver.knowledge;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Lazy, keyless-safe orchestration. Deliberately not transactional: embedding network
 * waits must never hold a member-database transaction or row lock.
 */
@Service
public class DefaultHealthKnowledgeRetriever implements HealthKnowledgeRetriever {
    private static final Logger log = LoggerFactory.getLogger(DefaultHealthKnowledgeRetriever.class);

    private final KnowledgeQueryPolicy queryPolicy;
    private final ObjectProvider<KnowledgeEmbeddingClient> embeddings;
    private final ObjectProvider<KnowledgeVectorSearch> vectors;
    private final boolean enabled;
    private final int defaultTopK;
    private final int maximumTopK;
    private final double threshold;

    public DefaultHealthKnowledgeRetriever(
            KnowledgeQueryPolicy queryPolicy,
            ObjectProvider<KnowledgeEmbeddingClient> embeddings,
            ObjectProvider<KnowledgeVectorSearch> vectors,
            @Value("${app.knowledge.enabled:false}") boolean enabled,
            @Value("${app.knowledge.top-k:5}") int defaultTopK,
            @Value("${app.knowledge.max-top-k:5}") int maximumTopK,
            @Value("${app.knowledge.similarity-threshold:0.55}") double threshold) {
        if (defaultTopK < 1 || maximumTopK < defaultTopK || maximumTopK > 20
                || !Double.isFinite(threshold) || threshold < 0 || threshold > 1) {
            throw new IllegalArgumentException("Invalid knowledge retrieval bounds");
        }
        this.queryPolicy = queryPolicy;
        this.embeddings = embeddings;
        this.vectors = vectors;
        this.enabled = enabled;
        this.defaultTopK = defaultTopK;
        this.maximumTopK = maximumTopK;
        // 4.8.1 TUNING freeze: knowledge/reports/20260921-v481-threshold-freeze.md.
        this.threshold = threshold;
    }

    @Override
    public KnowledgeRetrievalResult retrieve(KnowledgeRetrievalRequest request) {
        long startedAt = System.nanoTime();
        KnowledgeRetrievalStatus status = queryPolicy.evaluate(request);
        if (status != KnowledgeRetrievalStatus.OK) return finish(request, status, List.of(), 0, startedAt);
        if (!enabled) return finish(request, KnowledgeRetrievalStatus.DISABLED, List.of(), 0, startedAt);

        KnowledgeVectorSearch vectorSearch;
        try {
            vectorSearch = vectors.getIfAvailable();
            if (vectorSearch == null) throw new IllegalStateException("Vector retrieval is unavailable");
        } catch (RuntimeException unavailable) {
            return finish(request, KnowledgeRetrievalStatus.KNOWLEDGE_DB_UNAVAILABLE, List.of(), 0, startedAt);
        }

        float[] queryVector;
        String embeddingModel;
        try {
            KnowledgeEmbeddingClient embedding = embeddings.getIfAvailable();
            if (embedding == null) throw new IllegalStateException("Embedding is unavailable");
            // Never embed model/user prose, even when heuristic private-data detection misses it.
            List<float[]> batch = embedding.embed(List.of(queryPolicy.embeddingText(request.query())));
            if (batch == null || batch.size() != 1 || batch.get(0) == null
                    || batch.get(0).length == 0 || batch.get(0).length != embedding.dimensions()) {
                throw new IllegalStateException("Invalid query embedding shape");
            }
            queryVector = batch.get(0);
            boolean nonzero = false;
            for (float coordinate : queryVector) {
                if (!Float.isFinite(coordinate)) throw new IllegalStateException("Invalid query embedding value");
                nonzero |= coordinate != 0;
            }
            if (!nonzero) throw new IllegalStateException("Invalid zero query embedding");
            embeddingModel = embedding.model();
            if (embeddingModel == null || embeddingModel.isBlank()) {
                throw new IllegalStateException("Embedding model is unavailable");
            }
        } catch (RuntimeException unavailable) {
            return finish(request, KnowledgeRetrievalStatus.EMBEDDING_UNAVAILABLE, List.of(), 0, startedAt);
        }

        int topK = Math.min(request.topK() == null ? defaultTopK : request.topK(), maximumTopK);
        List<KnowledgeChunk> candidates;
        try {
            candidates = vectorSearch.search(queryVector, request.category(),
                    KnowledgePopulation.GENERAL_ADULT, topK, threshold, embeddingModel);
            if (candidates == null) throw new IllegalStateException("Vector retrieval returned no result");
        } catch (RuntimeException unavailable) {
            return finish(request, KnowledgeRetrievalStatus.KNOWLEDGE_DB_UNAVAILABLE, List.of(), 0, startedAt);
        }
        List<KnowledgeChunk> selected = candidates.stream()
                .filter(chunk -> chunk != null && chunk.source() != null
                        && chunk.content() != null && !chunk.content().isBlank()
                        && Double.isFinite(chunk.similarityScore())
                        && chunk.similarityScore() > threshold
                        && chunk.source().population() == KnowledgePopulation.GENERAL_ADULT
                        && (request.category() == null || chunk.source().category() == request.category()))
                .sorted(Comparator.comparingDouble(KnowledgeChunk::similarityScore).reversed())
                .limit(topK)
                .toList();
        return finish(request,
                selected.isEmpty() ? KnowledgeRetrievalStatus.NO_RELEVANT_KNOWLEDGE : KnowledgeRetrievalStatus.OK,
                selected, candidates.size() - selected.size(), startedAt);
    }

    private KnowledgeRetrievalResult finish(KnowledgeRetrievalRequest request,
            KnowledgeRetrievalStatus status, List<KnowledgeChunk> chunks, int filteredCount, long startedAt) {
        // No query text, member identifier, vectors, credentials, content or exception body.
        log.info("Knowledge retrieval status={} category={} returnedCount={} postValidationFilteredCount={} sourceIds={} elapsedMs={}",
                status, request == null ? null : request.category(), chunks.size(), filteredCount,
                chunks.stream().map(chunk -> chunk.source().sourceId()).distinct().toList(),
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt));
        return new KnowledgeRetrievalResult(status, chunks);
    }
}
