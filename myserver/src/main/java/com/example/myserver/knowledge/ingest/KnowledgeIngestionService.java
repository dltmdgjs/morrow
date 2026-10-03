package com.example.myserver.knowledge.ingest;

import com.example.myserver.knowledge.*;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;

/** Explicit maintenance workflow; not a Spring startup runner or AI tool. */
public final class KnowledgeIngestionService {
    public record Report(String sourceId, String version, int pageCount, int sectionCount,
                         int chunkCount, int embeddedCount, boolean skippedUnchanged, long elapsedMs) { }
    private final KnowledgeIndexStore store;
    private final KnowledgeEmbeddingClient embedding;
    public KnowledgeIngestionService(KnowledgeIndexStore store, KnowledgeEmbeddingClient embedding) {
        this.store = store; this.embedding = embedding;
    }
    public String fingerprint(KnowledgeManifest.Source source, KnowledgeManifest.Chunking config) {
        return KnowledgeHashes.text(source.toString() + "|" + config.targetTokens() + "|" + config.overlapTokens()
                + "|" + SectionAwareChunker.VERSION + "|" + embedding.model() + "|" + embedding.dimensions());
    }
    public Report ingest(Path file, KnowledgeManifest.Source source, KnowledgeManifest.Chunking config) throws IOException {
        long started = System.nanoTime(); source.requireReviewed(); config.validate();
        if (!KnowledgeHashes.file(file).equals(source.sha256())) throw new IOException("Source checksum not reviewed");
        String fingerprint = fingerprint(source, config);
        if (store.isCurrent(source.metadata().sourceId(), fingerprint))
            return new Report(source.metadata().sourceId(), source.metadata().version(), 0, 0, 0, 0, true, elapsed(started));
        var parsed = new SectionAwarePdfParser().parse(file, source);
        var chunks = new SectionAwareChunker().chunk(fingerprint, parsed, config);
        if (chunks.isEmpty()) throw new IOException("No reviewed narrative text");
        var embedded = new ArrayList<EmbeddedChunk>();
        // All provider work completes before the short PostgreSQL publication transaction.
        for (int from = 0; from < chunks.size(); from += config.embeddingBatchSize()) {
            var batch = chunks.subList(from, Math.min(chunks.size(), from + config.embeddingBatchSize()));
            var vectors = embedding.embed(batch.stream().map(ChunkDraft::content).toList());
            if (vectors.size() != batch.size()) throw new KnowledgeEmbeddingUnavailableException();
            for (int i = 0; i < batch.size(); i++) embedded.add(new EmbeddedChunk(batch.get(i), vectors.get(i)));
        }
        store.replace(new KnowledgeDocument(source.metadata(), source.sha256(), fingerprint,
                embedding.model(), embedding.dimensions(), embedded));
        return new Report(source.metadata().sourceId(), source.metadata().version(), parsed.pageCount(),
                parsed.sections().size(), chunks.size(), embedded.size(), false, elapsed(started));
    }
    private static long elapsed(long start) { return (System.nanoTime() - start) / 1_000_000; }
}
