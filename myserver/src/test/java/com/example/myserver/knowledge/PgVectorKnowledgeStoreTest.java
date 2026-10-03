package com.example.myserver.knowledge;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.sql.Connection;
import java.time.LocalDate;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.ParameterizedPreparedStatementSetter;
import org.springframework.jdbc.core.RowMapper;

class PgVectorKnowledgeStoreTest {
    private final JdbcTemplate jdbc = mock(JdbcTemplate.class);
    private final DataSource dataSource = mock(DataSource.class);
    private final Connection connection = mock(Connection.class);
    private PgVectorKnowledgeStore store;

    @BeforeEach void setup() throws Exception {
        when(jdbc.getDataSource()).thenReturn(dataSource);
        when(dataSource.getConnection()).thenReturn(connection);
        when(connection.getAutoCommit()).thenReturn(true);
        store = new PgVectorKnowledgeStore(jdbc);
        clearInvocations(jdbc, dataSource, connection);
    }

    static KnowledgeSource source() {
        return new KnowledgeSource("OFFICIAL_ADULT", "운동 지침", "공식 기관", "https://www.who.int/example",
                LocalDate.of(2020, 1, 1), "2020", "ko", KnowledgeCategory.PHYSICAL_ACTIVITY,
                KnowledgePopulation.GENERAL_ADULT, "Public reference; original source terms apply");
    }

    static KnowledgeDocument document() {
        String content = "일반 성인을 위한 공식 운동 지침 테스트 원문";
        return new KnowledgeDocument(source(), "a".repeat(64), "b".repeat(64), "test-embedding", 3,
                List.of(new EmbeddedChunk(new ChunkDraft("chunk-1", "일반 성인", 1, 2, content,
                        KnowledgeValidation.sha256(content)), new float[]{1, 0, 0})));
    }

    @Test void constructionDoesNotConnectOrInitializeSchema() { verifyNoInteractions(jdbc, dataSource, connection); }

    @Test void explicitSchemaInitializationTouchesOnlyKnowledgePostgresqlSchema() {
        store.initializeSchema();
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc, times(6)).execute(sql.capture());
        assertThat(sql.getAllValues()).allMatch(statement -> statement.contains("health_knowledge")
                || statement.equals("CREATE EXTENSION IF NOT EXISTS vector"));
        assertThat(sql.getAllValues()).noneMatch(statement -> statement.contains("DROP") || statement.contains("members"));
    }

    @Test void rejectsChangedContentHashBeforeTransaction() {
        KnowledgeDocument valid = document();
        ChunkDraft changed = new ChunkDraft("chunk-1", "성인", 1, 1, "tampered", "c".repeat(64));
        assertThatThrownBy(() -> store.replace(new KnowledgeDocument(valid.source(), valid.documentChecksum(),
                valid.indexFingerprint(), valid.embeddingModel(), 3,
                List.of(new EmbeddedChunk(changed, new float[]{1, 0, 0})))))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(jdbc, dataSource);
    }

    @Test void rejectsDuplicateIdsAndMixedDimensions() {
        KnowledgeDocument valid = document();
        assertThatThrownBy(() -> store.replace(new KnowledgeDocument(valid.source(), valid.documentChecksum(),
                valid.indexFingerprint(), valid.embeddingModel(), 3, List.of(valid.chunks().get(0), valid.chunks().get(0)))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.replace(new KnowledgeDocument(valid.source(), valid.documentChecksum(),
                valid.indexFingerprint(), valid.embeddingModel(), 2, valid.chunks())))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(jdbc, dataSource);
    }

    @Test void rejectsInvalidSearchBoundsBeforeDatabase() {
        assertThatThrownBy(() -> store.search(new float[]{1, 0, 0}, KnowledgeCategory.NUTRITION,
                KnowledgePopulation.GENERAL_ADULT, 21, .3, "model")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.search(new float[]{Float.NaN}, KnowledgeCategory.NUTRITION,
                KnowledgePopulation.GENERAL_ADULT, 3, .3, "model")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> store.search(new float[]{0, 0}, KnowledgeCategory.NUTRITION,
                KnowledgePopulation.GENERAL_ADULT, 3, .3, "model")).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(jdbc, dataSource);
    }

    @Test void searchFiltersActiveSourcePopulationCategoryModelDimensionAndStrictThresholdInSql() {
        store.search(new float[]{1, 0, 0}, KnowledgeCategory.NUTRITION,
                KnowledgePopulation.GENERAL_ADULT, 3, .42, "test-embedding");
        ArgumentCaptor<String> sql = ArgumentCaptor.forClass(String.class);
        verify(jdbc).query(sql.capture(), any(RowMapper.class), eq(3), eq("[1.0,0.0,0.0]"),
                eq("NUTRITION"), eq("NUTRITION"), eq("GENERAL_ADULT"), eq("test-embedding"), eq(3), eq(.42), eq(3));
        assertThat(sql.getValue()).contains("s.status = 'ACTIVE'", "s.population = ?", "s.category = ?",
                "s.embedding_model = ?", "s.embedding_dimensions = ?", "CASE WHEN vector_dims", "similarity_score > ?", "LIMIT ?");
        assertThat(sql.getValue()).doesNotContain("test-embedding", "GENERAL_ADULT");
    }

    @Test void omittedCategoryUsesOneBoundedSearchAcrossGeneralAdultCategories() {
        store.search(new float[]{1, 0, 0}, null, KnowledgePopulation.GENERAL_ADULT, 5, .4, "model");
        verify(jdbc).query(contains("CAST(? AS varchar) IS NULL OR s.category = ?"), any(RowMapper.class),
                eq(3), eq("[1.0,0.0,0.0]"), isNull(), isNull(), eq("GENERAL_ADULT"),
                eq("model"), eq(3), eq(.4), eq(5));
    }

    @Test void matchingFingerprintSkipsAllWritesUnderTransactionLock() throws Exception {
        when(jdbc.queryForObject(anyString(), eq(Boolean.class), eq("OFFICIAL_ADULT"), eq("b".repeat(64)))).thenReturn(true);
        store.replace(document());
        verify(jdbc, never()).update(anyString(), any(Object[].class));
        verify(jdbc, never()).batchUpdate(anyString(), anyCollection(), anyInt(), any(ParameterizedPreparedStatementSetter.class));
        verify(connection).commit();
        verify(connection, never()).rollback();
    }

    @Test void commitsReplacementOnlyAfterBothStatusUpdates() throws Exception {
        store.replace(document());
        var ordered = inOrder(jdbc, connection);
        ordered.verify(jdbc).batchUpdate(contains("health_knowledge_chunks"), anyCollection(), eq(32), any(ParameterizedPreparedStatementSetter.class));
        ordered.verify(jdbc).update(contains("status = 'RETIRED'"), eq("OFFICIAL_ADULT"));
        ordered.verify(jdbc).update(contains("SET status = 'ACTIVE'"), eq("OFFICIAL_ADULT"), eq("b".repeat(64)));
        ordered.verify(connection).commit();
        verify(connection, never()).rollback();
    }

    @Test void failedChunkWriteRollsBackWithoutRetiringOldSource() throws Exception {
        doThrow(new DataAccessResourceFailureException("test failure"))
                .when(jdbc).batchUpdate(anyString(), anyCollection(), eq(32), any(ParameterizedPreparedStatementSetter.class));
        assertThatThrownBy(() -> store.replace(document())).isInstanceOf(DataAccessResourceFailureException.class);
        verify(connection).rollback();
        verify(connection, never()).commit();
        verify(jdbc, never()).update(contains("status = 'RETIRED'"), any(Object[].class));
    }

    @Test void embeddedVectorsAndDocumentCollectionsAreDefensiveCopies() {
        float[] input = {1, 0, 0};
        EmbeddedChunk chunk = new EmbeddedChunk(document().chunks().get(0).chunk(), input);
        input[0] = 99;
        chunk.embedding()[0] = 42;
        assertThat(chunk.embedding()).containsExactly(1, 0, 0);
        assertThatThrownBy(() -> document().chunks().clear()).isInstanceOf(UnsupportedOperationException.class);
    }
}
