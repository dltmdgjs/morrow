package com.example.myserver.knowledge;

import static org.assertj.core.api.Assertions.*;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ParameterizedPreparedStatementSetter;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/** Opt-in real PostgreSQL/pgvector tests; embeddings are deterministic fixtures, never a paid provider. */
@EnabledIfEnvironmentVariable(named = "KNOWLEDGE_TEST_DB_URL", matches = "jdbc:postgresql:.*")
class PgVectorKnowledgeStorePostgresTest {
    private final List<String> createdSourceIds = new ArrayList<>();
    private final String model = "test-" + UUID.randomUUID();
    private DriverManagerDataSource dataSource;
    private JdbcTemplate jdbc;
    private PgVectorKnowledgeStore store;

    @BeforeEach void connectOnlyWhenExplicitlyEnabled() {
        dataSource = new DriverManagerDataSource(System.getenv("KNOWLEDGE_TEST_DB_URL"),
                System.getenv("KNOWLEDGE_TEST_DB_USERNAME"), System.getenv("KNOWLEDGE_TEST_DB_PASSWORD"));
        jdbc = new JdbcTemplate(dataSource);
        jdbc.setQueryTimeout(10);
        store = new PgVectorKnowledgeStore(jdbc);
        store.initializeSchema();
    }

    @AfterEach void removeOnlySourcesCreatedByThisTest() {
        for (String sourceId : createdSourceIds) {
            jdbc.update("DELETE FROM health_knowledge.health_knowledge_chunks WHERE source_id = ?", sourceId);
            jdbc.update("DELETE FROM health_knowledge.health_knowledge_sources WHERE source_id = ?", sourceId);
        }
    }

    @Test void realVectorSearchFiltersPopulationCategoryModelDimensionsAndStrictThreshold() {
        String adult = newSourceId();
        store.replace(document(adult, "v1", KnowledgePopulation.GENERAL_ADULT,
                KnowledgeCategory.PHYSICAL_ACTIVITY, model, new float[]{1, 0, 0}));
        store.replace(document(newSourceId(), "v1", KnowledgePopulation.CHILD,
                KnowledgeCategory.PHYSICAL_ACTIVITY, model, new float[]{1, 0, 0}));
        store.replace(document(newSourceId(), "v1", KnowledgePopulation.GENERAL_ADULT,
                KnowledgeCategory.NUTRITION, model, new float[]{1, 0, 0}));
        store.replace(document(newSourceId(), "v1", KnowledgePopulation.GENERAL_ADULT,
                KnowledgeCategory.PHYSICAL_ACTIVITY, model + "-other", new float[]{1, 0, 0}));
        store.replace(document(newSourceId(), "v1", KnowledgePopulation.GENERAL_ADULT,
                KnowledgeCategory.PHYSICAL_ACTIVITY, model, new float[]{1, 0, 0, 0}));
        List<KnowledgeChunk> result = store.search(new float[]{1, 0, 0}, KnowledgeCategory.PHYSICAL_ACTIVITY,
                KnowledgePopulation.GENERAL_ADULT, 3, .5, model);
        assertThat(result).hasSize(1);
        assertThat(result.get(0).source().sourceId()).isEqualTo(adult);
        assertThat(result.get(0).similarityScore()).isEqualTo(1.0);
        assertThat(result.get(0).source().version()).isEqualTo("v1");
        assertThat(result.get(0).sectionPath()).isEqualTo("성인/운동");
        assertThat(store.search(new float[]{1, 0, 0}, KnowledgeCategory.PHYSICAL_ACTIVITY,
                KnowledgePopulation.GENERAL_ADULT, 3, 1.0, model)).isEmpty();
        assertThat(store.search(new float[]{0, 1, 0}, KnowledgeCategory.PHYSICAL_ACTIVITY,
                KnowledgePopulation.GENERAL_ADULT, 3, 0, model)).isEmpty();
        assertThat(store.search(new float[]{1, 0, 0}, null,
                KnowledgePopulation.GENERAL_ADULT, 5, .5, model)).hasSize(2);
    }

    @Test void versionReplacementIsIdempotentAndRetiredVersionIsNeverReturned() {
        String sourceId = newSourceId();
        KnowledgeDocument first = document(sourceId, "v1", KnowledgePopulation.GENERAL_ADULT,
                KnowledgeCategory.PHYSICAL_ACTIVITY, model, new float[]{1, 0, 0});
        KnowledgeDocument second = document(sourceId, "v2", KnowledgePopulation.GENERAL_ADULT,
                KnowledgeCategory.PHYSICAL_ACTIVITY, model, new float[]{0, 1, 0});
        store.replace(first);
        store.replace(first);
        assertThat(chunkCount(sourceId)).isEqualTo(1);
        assertThat(store.isCurrent(sourceId, first.indexFingerprint())).isTrue();
        store.replace(second);
        assertThat(chunkCount(sourceId)).isEqualTo(2);
        assertThat(store.isCurrent(sourceId, first.indexFingerprint())).isFalse();
        assertThat(store.isCurrent(sourceId, second.indexFingerprint())).isTrue();
        assertThat(jdbc.queryForObject("SELECT count(*) FROM health_knowledge.health_knowledge_sources WHERE source_id = ? AND status = 'ACTIVE'",
                Integer.class, sourceId)).isEqualTo(1);
        assertThat(store.search(new float[]{1, 0, 0}, KnowledgeCategory.PHYSICAL_ACTIVITY,
                KnowledgePopulation.GENERAL_ADULT, 3, .5, model)).isEmpty();
        assertThat(store.search(new float[]{0, 1, 0}, KnowledgeCategory.PHYSICAL_ACTIVITY,
                KnowledgePopulation.GENERAL_ADULT, 3, .5, model)).singleElement()
                .extracting(chunk -> chunk.source().version()).isEqualTo("v2");
    }

    @Test void failedDatabaseWriteRollsBackChunksAndKeepsPreviousActiveSource() {
        String sourceId = newSourceId();
        KnowledgeDocument first = document(sourceId, "v1", KnowledgePopulation.GENERAL_ADULT,
                KnowledgeCategory.PHYSICAL_ACTIVITY, model, new float[]{1, 0, 0});
        KnowledgeDocument second = document(sourceId, "v2", KnowledgePopulation.GENERAL_ADULT,
                KnowledgeCategory.PHYSICAL_ACTIVITY, model, new float[]{0, 1, 0});
        store.replace(first);
        JdbcTemplate failingJdbc = new JdbcTemplate(dataSource) {
            @Override public <T> int[][] batchUpdate(String sql, Collection<T> values, int size,
                    ParameterizedPreparedStatementSetter<T> setter) {
                super.batchUpdate(sql, values, size, setter);
                throw new DataAccessResourceFailureException("Deliberate test failure after database insert");
            }
        };
        assertThatThrownBy(() -> new PgVectorKnowledgeStore(failingJdbc).replace(second))
                .isInstanceOf(DataAccessResourceFailureException.class);
        assertThat(store.isCurrent(sourceId, first.indexFingerprint())).isTrue();
        assertThat(store.isCurrent(sourceId, second.indexFingerprint())).isFalse();
        assertThat(chunkCount(sourceId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM health_knowledge.health_knowledge_sources WHERE source_id = ?",
                Integer.class, sourceId)).isEqualTo(1);
    }

    @Test void simultaneousIdenticalReplacementCreatesExactlyOneGeneration() throws Exception {
        String sourceId = newSourceId();
        KnowledgeDocument document = document(sourceId, "v1", KnowledgePopulation.GENERAL_ADULT,
                KnowledgeCategory.PHYSICAL_ACTIVITY, model, new float[]{1, 0, 0});
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> store.replace(document));
            var second = executor.submit(() -> store.replace(document));
            first.get();
            second.get();
        } finally {
            executor.shutdownNow();
        }
        assertThat(chunkCount(sourceId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM health_knowledge.health_knowledge_sources WHERE source_id = ?",
                Integer.class, sourceId)).isEqualTo(1);
    }

    private int chunkCount(String sourceId) {
        return jdbc.queryForObject("SELECT count(*) FROM health_knowledge.health_knowledge_chunks WHERE source_id = ?", Integer.class, sourceId);
    }

    private String newSourceId() {
        String sourceId = "TEST_RAG_" + UUID.randomUUID().toString().replace("-", "");
        createdSourceIds.add(sourceId);
        return sourceId;
    }

    private KnowledgeDocument document(String sourceId, String version, KnowledgePopulation population,
            KnowledgeCategory category, String embeddingModel, float[] vector) {
        String content = "공개 지침 테스트용 " + version;
        KnowledgeSource source = new KnowledgeSource(sourceId, "실제 PostgreSQL 검증용 공개 지침", "Test fixture",
                "https://www.who.int/example", LocalDate.of(2020, 1, 1), version, "ko", category, population,
                "Synthetic test text; not a health recommendation");
        return new KnowledgeDocument(source, KnowledgeValidation.sha256(content),
                KnowledgeValidation.sha256(sourceId + version + embeddingModel + vector.length), embeddingModel,
                vector.length, List.of(new EmbeddedChunk(new ChunkDraft("chunk-1", "성인/운동", 1, 1,
                        content, KnowledgeValidation.sha256(content)), vector)));
    }
}
