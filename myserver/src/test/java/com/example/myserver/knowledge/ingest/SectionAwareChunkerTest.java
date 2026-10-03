package com.example.myserver.knowledge.ingest;

import com.example.myserver.knowledge.ChunkDraft;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class SectionAwareChunkerTest {
    private final SectionAwareChunker chunker = new SectionAwareChunker();
    private final KnowledgeManifest.Chunking config = new KnowledgeManifest.Chunking(64, 12, 100, 2);

    @Test void sectionsNeverMixAndPageRangeCoversIncludedText() {
        var document = new SectionAwarePdfParser.ParsedDocument(3, List.of(
                new SectionAwarePdfParser.ParsedSection("movement", List.of(page(1, "First invented movement paragraph."),
                        page(2, "Second invented movement paragraph."))),
                new SectionAwarePdfParser.ParsedSection("nutrition", List.of(page(3, "Another independent nutrition paragraph.")))));
        var result = chunker.chunk("fingerprint", document, config);
        assertThat(result).hasSize(2);
        assertThat(result.get(0).sectionPath()).isEqualTo("movement");
        assertThat(result.get(0).pageStart()).isEqualTo(1);
        assertThat(result.get(0).pageEnd()).isEqualTo(2);
        assertThat(result.get(0).content()).doesNotContain("nutrition");
        assertThat(result.get(1).pageStart()).isEqualTo(3);
    }

    @Test void oversizedSentenceKeepsBoundedOverlapInsteadOfDroppingIt() {
        String text = IntStream.range(0, 180).mapToObj(i -> "marker" + String.format("%04d", i)).reduce((a,b) -> a + " " + b).orElseThrow();
        var chunks = chunker.chunk("long", document(text), config);
        assertThat(chunks.size()).isGreaterThan(3);
        for (int i = 0; i < chunks.size(); i++) {
            var chunk = chunks.get(i);
            assertThat(chunker.tokens(chunk.content())).isLessThanOrEqualTo(64);
            assertThat(chunk.content().length()).isLessThanOrEqualTo(4000);
            if (i > 0) {
                String overlap = chunk.content().split("\n", 2)[0];
                assertThat(overlap).isNotBlank();
                assertThat(chunks.get(i - 1).content()).endsWith(overlap);
                assertThat(chunker.tokens(overlap)).isLessThanOrEqualTo(12);
            }
        }
        assertThat(chunks.get(chunks.size() - 1).content()).endsWith("marker0179");
    }

    @Test void enforcesCharacterLimitEvenForHighlyCompressibleTokens() {
        var chunks = chunker.chunk("chars", document("a".repeat(12000)), new KnowledgeManifest.Chunking(1000, 100, 100, 2));
        assertThat(chunks.size()).isGreaterThan(2);
        assertThat(chunks).allSatisfy(chunk -> {
            assertThat(chunk.content().length()).isLessThanOrEqualTo(4000);
            assertThat(chunker.tokens(chunk.content())).isLessThanOrEqualTo(1000);
        });
    }

    @Test void unicodeSplitNeverLeavesBrokenSurrogatePairsAndHashesAreStable() {
        var document = document("걷기와 가벼운 활동 🏃 ".repeat(100));
        var first = chunker.chunk("unicode", document, config);
        assertThat(first).isEqualTo(chunker.chunk("unicode", document, config));
        assertThat(first).allSatisfy(chunk -> {
            assertThat(chunker.tokens(chunk.content())).isLessThanOrEqualTo(config.targetTokens());
            assertThat(chunk.content()).doesNotContain("\ufffd");
            assertThat(Character.isHighSurrogate(chunk.content().charAt(chunk.content().length() - 1))).isFalse();
            assertThat(Character.isLowSurrogate(chunk.content().charAt(0))).isFalse();
            assertThat(chunk.contentHash()).isEqualTo(KnowledgeHashes.text(chunk.content()));
        });
        assertThat(first).extracting(ChunkDraft::chunkId).doesNotHaveDuplicates();
        assertThat(chunker.chunk("changed", document, config).get(0).chunkId()).isNotEqualTo(first.get(0).chunkId());
    }

    @Test void zeroOverlapStillProgressesAndMaximumChunkCountIsEnforced() {
        String text = "Invented movement explanations without final punctuation ".repeat(100);
        var noOverlap = new KnowledgeManifest.Chunking(32, 0, 100, 1);
        assertThat(chunker.chunk("zero", document(text), noOverlap).size()).isGreaterThan(2);
        assertThatThrownBy(() -> chunker.chunk("bound", document(text), new KnowledgeManifest.Chunking(32, 4, 1, 1)))
                .isInstanceOf(IllegalArgumentException.class).hasMessageContaining("chunk count");
    }
    private static SectionAwarePdfParser.PageText page(int page, String text) { return new SectionAwarePdfParser.PageText(page, text); }
    private static SectionAwarePdfParser.ParsedDocument document(String text) {
        return new SectionAwarePdfParser.ParsedDocument(1,
                List.of(new SectionAwarePdfParser.ParsedSection("adults", List.of(page(1, text)))));
    }
}
