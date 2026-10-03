package com.example.myserver.knowledge.ingest;

import com.example.myserver.knowledge.*;
import com.example.myserver.service.AiChatToolCallbackFactory;
import com.example.myserver.service.AiHealthDataToolService;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import static com.example.myserver.knowledge.ingest.KnowledgeIngestionFixtures.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

/** Real PDF -> ingestion -> PostgreSQL -> retrieval -> Chat tool; synthetic embedding, NOT OpenAI E2E. */
@EnabledIfEnvironmentVariable(named = "KNOWLEDGE_TEST_DB_URL", matches = "jdbc:postgresql:.*")
class KnowledgePipelinePostgresTest {
    @TempDir Path temporary;
    private final String sourceId = "TEST_RAG_PIPELINE_" + UUID.randomUUID().toString().replace("-", "");
    private final String model = "synthetic-" + UUID.randomUUID();
    private final KnowledgeManifest.Chunking config = new KnowledgeManifest.Chunking(64, 12, 100, 1);
    private JdbcTemplate jdbc;
    private PgVectorKnowledgeStore store;

    @BeforeEach void connectToExplicitTestDatabaseOnly() {
        jdbc = new JdbcTemplate(new DriverManagerDataSource(System.getenv("KNOWLEDGE_TEST_DB_URL"),
                System.getenv("KNOWLEDGE_TEST_DB_USERNAME"), System.getenv("KNOWLEDGE_TEST_DB_PASSWORD")));
        jdbc.setQueryTimeout(10);
        store = new PgVectorKnowledgeStore(jdbc);
        store.initializeSchema();
    }

    @AfterEach void removeOnlyThisTestsSyntheticSource() {
        if (jdbc == null) return;
        jdbc.update("DELETE FROM health_knowledge.health_knowledge_chunks WHERE source_id = ?", sourceId);
        jdbc.update("DELETE FROM health_knowledge.health_knowledge_sources WHERE source_id = ?", sourceId);
    }

    @Test void realPdfRoundTripIsIdempotentAndChatToolUsesOneEmbeddingAndOneRead() throws Exception {
        Path file = inventedPdf();
        var source = reviewed(file);
        var embedding = new SyntheticEmbedding();
        var ingestion = new KnowledgeIngestionService(store, embedding);
        var first = ingestion.ingest(file, source, config);
        assertThat(first.chunkCount()).isGreaterThan(1);
        assertThat(first.embeddedCount()).isEqualTo(chunkCount());
        int ingestionCalls = embedding.calls;
        assertThat(ingestion.ingest(file, source, config).skippedUnchanged()).isTrue();
        assertThat(embedding.calls).isEqualTo(ingestionCalls);

        var queryCount = new AtomicInteger();
        KnowledgeVectorSearch reads = (vector, category, population, topK, threshold, embeddingModel) -> {
            queryCount.incrementAndGet();
            return store.search(vector, category, population, topK, threshold, embeddingModel);
        };
        var beans = new StaticListableBeanFactory();
        beans.addBean("embedding", embedding); beans.addBean("vectors", reads);
        var retriever = new DefaultHealthKnowledgeRetriever(new KnowledgeQueryPolicy(),
                beans.getBeanProvider(KnowledgeEmbeddingClient.class), beans.getBeanProvider(KnowledgeVectorSearch.class),
                true, 5, 5, .5);
        var healthRecords = mock(AiHealthDataToolService.class);
        var tool = new AiChatToolCallbackFactory(healthRecords, retriever).create(123L).stream()
                .filter(item -> item.getToolDefinition().name().equals("searchHealthKnowledge")).findFirst().orElseThrow();
        int rowsBeforeTool = chunkCount();
        String result = tool.call("{\"query\":\"성인 운동 권장량\"}");
        assertThat(result).contains("\"status\":\"OK\"", sourceId, "adult/start", "https://example.org/guide");
        assertThat(result).doesNotContain("memberId", "embedding", "password");
        assertThat(embedding.calls).isEqualTo(ingestionCalls + 1);
        assertThat(queryCount).hasValue(1);
        assertThat(chunkCount()).isEqualTo(rowsBeforeTool);
        verifyNoInteractions(healthRecords);
    }

    @Test void failedEmbeddingOfANewGenerationKeepsThePreviousSourceActive() throws Exception {
        Path file = inventedPdf();
        var source = reviewed(file);
        var embedding = new SyntheticEmbedding();
        var ingestion = new KnowledgeIngestionService(store, embedding);
        ingestion.ingest(file, source, config);
        String active = ingestion.fingerprint(source, config);
        int existingRows = chunkCount();
        var changed = new KnowledgeManifest.Chunking(48, 8, 100, 1);
        embedding.calls = 0; embedding.failAt = 2;
        assertThatThrownBy(() -> ingestion.ingest(file, source, changed))
                .isInstanceOf(KnowledgeEmbeddingUnavailableException.class);
        assertThat(embedding.calls).isEqualTo(2);
        assertThat(store.isCurrent(sourceId, active)).isTrue();
        assertThat(store.isCurrent(sourceId, ingestion.fingerprint(source, changed))).isFalse();
        assertThat(chunkCount()).isEqualTo(existingRows);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM health_knowledge.health_knowledge_sources WHERE source_id = ?",
                Integer.class, sourceId)).isEqualTo(1);
    }

    private Path inventedPdf() throws Exception {
        return pdf(temporary, "public-fixture.pdf", IntStream.range(0, 16)
                .mapToObj(i -> "Invented general adult physical activity text for pipeline testing, paragraph " + i + ".")
                .reduce((a, b) -> a + "\n" + b).orElseThrow());
    }

    private KnowledgeManifest.Source reviewed(Path file) throws Exception {
        var approved = source(file, section("adult/start", 1, 1));
        var base = approved.metadata();
        var unique = new KnowledgeSource(sourceId, base.title(), base.organization(), base.sourceUrl(),
                base.publishedAt(), base.version(), base.language(), base.category(), base.population(), base.license());
        return new KnowledgeManifest.Source(unique, approved.status(), true, approved.licenseUrl(), approved.reviewNote(),
                approved.downloadUrl(), approved.cacheFile(), approved.sha256(), approved.sections());
    }

    private int chunkCount() {
        return jdbc.queryForObject("SELECT count(*) FROM health_knowledge.health_knowledge_chunks WHERE source_id = ?",
                Integer.class, sourceId);
    }

    private final class SyntheticEmbedding implements KnowledgeEmbeddingClient {
        private int calls;
        private int failAt = -1;
        @Override public List<float[]> embed(List<String> texts) {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            if (++calls == failAt) throw new KnowledgeEmbeddingUnavailableException();
            return texts.stream().map(ignored -> new float[]{1, 0, 0}).toList();
        }
        @Override public String model() { return model; }
        @Override public int dimensions() { return 3; }
    }
}
