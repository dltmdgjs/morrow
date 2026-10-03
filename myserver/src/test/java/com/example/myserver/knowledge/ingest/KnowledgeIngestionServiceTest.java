package com.example.myserver.knowledge.ingest;

import com.example.myserver.knowledge.*;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static com.example.myserver.knowledge.ingest.KnowledgeIngestionFixtures.*;
import static org.assertj.core.api.Assertions.*;

class KnowledgeIngestionServiceTest {
    @TempDir Path temporary;
    private final KnowledgeManifest.Chunking config = new KnowledgeManifest.Chunking(64, 12, 100, 2);

    @Test void secondIdenticalIngestionMakesZeroAdditionalEmbeddingOrReplaceCalls() throws Exception {
        Path file = textPdf("same.pdf");
        var source = source(file, section("adult/start", 1, 1));
        var store = new MemoryStore(); var embedding = new EmbeddingFake();
        var service = new KnowledgeIngestionService(store, embedding);
        var first = service.ingest(file, source, config);
        int calls = embedding.calls;
        var second = service.ingest(file, source, config);
        assertThat(first.skippedUnchanged()).isFalse();
        assertThat(first.pageCount()).isEqualTo(1);
        assertThat(first.sectionCount()).isEqualTo(1);
        assertThat(first.chunkCount()).isGreaterThan(2);
        assertThat(first.embeddedCount()).isEqualTo(first.chunkCount());
        assertThat(second.skippedUnchanged()).isTrue();
        assertThat(second.embeddedCount()).isZero();
        assertThat(embedding.calls).isEqualTo(calls);
        assertThat(store.replaces).isEqualTo(1);
        assertThat(embedding.batchSizes).allSatisfy(size -> assertThat(size).isBetween(1, 2));
        assertThat(store.current.chunks()).hasSize(first.chunkCount());
    }

    @Test void changedReviewedChecksumPublishesANewFingerprint() throws Exception {
        Path original = textPdf("first.pdf");
        var firstSource = source(original, section("adult/start", 1, 1));
        var store = new MemoryStore(); var embedding = new EmbeddingFake();
        var service = new KnowledgeIngestionService(store, embedding);
        service.ingest(original, firstSource, config);
        String first = store.current.indexFingerprint();
        Path changed = pdf(temporary, "changed.pdf", "A newly reviewed version of the invented adult movement document.");
        var reviewed = source(changed, section("adult/start", 1, 1));
        assertThat(service.ingest(changed, reviewed, config).skippedUnchanged()).isFalse();
        assertThat(store.replaces).isEqualTo(2);
        assertThat(store.current.indexFingerprint()).isNotEqualTo(first);
        assertThat(store.current.documentChecksum()).isEqualTo(KnowledgeHashes.file(changed));
    }

    @Test void changedEmbeddingModelDimensionsAndChunkPolicyChangeFingerprintButBatchSizeDoesNot() throws Exception {
        Path file = textPdf("fingerprints.pdf");
        var source = source(file, section("adult/start", 1, 1));
        var embedding = new EmbeddingFake();
        var service = new KnowledgeIngestionService(new MemoryStore(), embedding);
        String baseline = service.fingerprint(source, config);
        assertThat(service.fingerprint(source, new KnowledgeManifest.Chunking(64, 12, 100, 16))).isEqualTo(baseline);
        assertThat(service.fingerprint(source, new KnowledgeManifest.Chunking(96, 12, 100, 2))).isNotEqualTo(baseline);
        embedding.model = "test-model-2";
        assertThat(service.fingerprint(source, config)).isNotEqualTo(baseline);
        embedding.model = "test-model"; embedding.dimensions = 4;
        assertThat(service.fingerprint(source, config)).isNotEqualTo(baseline);
    }

    @Test void middleEmbeddingFailureNeverPublishesPartialChunksOrReplacesCurrentDocument() throws Exception {
        Path file = textPdf("failure.pdf");
        var source = source(file, section("adult/start", 1, 1));
        var store = new MemoryStore(); var embedding = new EmbeddingFake();
        var service = new KnowledgeIngestionService(store, embedding);
        service.ingest(file, source, config);
        var current = store.current;
        embedding.calls = 0; embedding.failAt = 2;
        var changedConfig = new KnowledgeManifest.Chunking(48, 8, 100, 2);
        assertThatThrownBy(() -> service.ingest(file, source, changedConfig))
                .isInstanceOf(KnowledgeEmbeddingUnavailableException.class);
        assertThat(embedding.calls).isEqualTo(2);
        assertThat(store.replaces).isEqualTo(1);
        assertThat(store.current).isSameAs(current);
        assertThat(store.current.indexFingerprint()).isNotEqualTo(service.fingerprint(source, changedConfig));
    }

    @Test void mismatchedBatchSizeFailsBeforePublicationAndCanBeRetried() throws Exception {
        Path file = textPdf("mismatch.pdf");
        var source = source(file, section("adult/start", 1, 1));
        var store = new MemoryStore(); var embedding = new EmbeddingFake(); embedding.wrongSize = true;
        var service = new KnowledgeIngestionService(store, embedding);
        assertThatThrownBy(() -> service.ingest(file, source, config))
                .isInstanceOf(KnowledgeEmbeddingUnavailableException.class);
        assertThat(store.replaces).isZero();
        embedding.wrongSize = false;
        assertThat(service.ingest(file, source, config).skippedUnchanged()).isFalse();
        assertThat(store.replaces).isEqualTo(1);
    }

    @Test void unreviewedChecksumAndBlockedLicenseDoNotEvenCheckOrWriteIndex() throws Exception {
        Path file = textPdf("blocked.pdf");
        var approved = source(file, section("adult/start", 1, 1));
        var store = new MemoryStore(); var embedding = new EmbeddingFake();
        var service = new KnowledgeIngestionService(store, embedding);
        var badChecksum = revision(approved, "ACTIVE", true, "0".repeat(64), approved.cacheFile(), approved.sections());
        assertThatThrownBy(() -> service.ingest(file, badChecksum, config)).isInstanceOf(java.io.IOException.class);
        var blocked = revision(approved, "LICENSE_REVIEW", false, approved.sha256(), approved.cacheFile(), approved.sections());
        assertThatThrownBy(() -> service.ingest(file, blocked, config)).isInstanceOf(IllegalArgumentException.class);
        assertThat(embedding.calls).isZero();
        assertThat(store.checks).isZero();
        assertThat(store.replaces).isZero();
    }

    private Path textPdf(String name) throws Exception {
        String text = IntStream.range(0, 20).mapToObj(i -> "Invented movement paragraph number " + i + " offers ordinary adult guidance.")
                .reduce((a, b) -> a + "\n" + b).orElseThrow();
        return pdf(temporary, name, text);
    }
    private static final class MemoryStore implements KnowledgeIndexStore {
        KnowledgeDocument current; int replaces; int checks;
        public boolean isCurrent(String sourceId, String fingerprint) {
            checks++;
            return current != null && current.source().sourceId().equals(sourceId) && current.indexFingerprint().equals(fingerprint);
        }
        public void replace(KnowledgeDocument document) { current = document; replaces++; }
    }
    private static final class EmbeddingFake implements KnowledgeEmbeddingClient {
        int calls; int failAt = -1; boolean wrongSize; int dimensions = 3; String model = "test-model";
        final List<Integer> batchSizes = new ArrayList<>();
        public List<float[]> embed(List<String> texts) {
            calls++; batchSizes.add(texts.size());
            if (calls == failAt) throw new KnowledgeEmbeddingUnavailableException();
            if (wrongSize) return List.of();
            return texts.stream().map(text -> new float[]{1, 0, 0}).toList();
        }
        public String model() { return model; }
        public int dimensions() { return dimensions; }
    }
}
