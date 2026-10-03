package com.example.myserver.knowledge;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/** Public knowledge only, separate PostgreSQL schema; no JPA entities or member identifiers. */
public final class PgVectorKnowledgeStore implements KnowledgeIndexStore, KnowledgeVectorSearch {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate writes;

    public PgVectorKnowledgeStore(JdbcTemplate jdbc) {
        this.jdbc = Objects.requireNonNull(jdbc);
        this.writes = new TransactionTemplate(new JdbcTransactionManager(
                Objects.requireNonNull(jdbc.getDataSource())));
        this.writes.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.writes.setTimeout(30);
    }

    /** Explicit ingestion CLI only. Never call this from runtime configuration or application startup. */
    public void initializeSchema() {
        jdbc.execute("CREATE EXTENSION IF NOT EXISTS vector");
        jdbc.execute("CREATE SCHEMA IF NOT EXISTS health_knowledge");
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS health_knowledge.health_knowledge_sources (
                    source_id varchar(100) NOT NULL,
                    index_fingerprint char(64) NOT NULL,
                    document_checksum char(64) NOT NULL,
                    title varchar(500) NOT NULL,
                    organization varchar(300) NOT NULL,
                    source_url varchar(2048) NOT NULL,
                    published_at date NOT NULL,
                    version varchar(100) NOT NULL,
                    language varchar(20) NOT NULL,
                    category varchar(40) NOT NULL,
                    population varchar(40) NOT NULL,
                    license text NOT NULL,
                    embedding_model varchar(128) NOT NULL,
                    embedding_dimensions integer NOT NULL CHECK (embedding_dimensions BETWEEN 1 AND 16000),
                    status varchar(10) NOT NULL CHECK (status IN ('STAGED', 'ACTIVE', 'RETIRED')),
                    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    updated_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    PRIMARY KEY (source_id, index_fingerprint)
                )
                """);
        jdbc.execute("""
                CREATE UNIQUE INDEX IF NOT EXISTS one_active_knowledge_source
                ON health_knowledge.health_knowledge_sources(source_id) WHERE status = 'ACTIVE'
                """);
        jdbc.execute("""
                CREATE TABLE IF NOT EXISTS health_knowledge.health_knowledge_chunks (
                    source_id varchar(100) NOT NULL,
                    index_fingerprint char(64) NOT NULL,
                    chunk_id varchar(128) NOT NULL,
                    section_path varchar(1024) NOT NULL,
                    page_start integer NOT NULL CHECK (page_start > 0),
                    page_end integer NOT NULL CHECK (page_end >= page_start),
                    content text NOT NULL,
                    content_hash char(64) NOT NULL,
                    embedding vector NOT NULL,
                    created_at timestamptz NOT NULL DEFAULT CURRENT_TIMESTAMP,
                    PRIMARY KEY (source_id, index_fingerprint, chunk_id),
                    FOREIGN KEY (source_id, index_fingerprint)
                        REFERENCES health_knowledge.health_knowledge_sources(source_id, index_fingerprint)
                )
                """);
        jdbc.execute("""
                CREATE INDEX IF NOT EXISTS active_knowledge_filter
                ON health_knowledge.health_knowledge_sources(population, category, embedding_model, embedding_dimensions)
                WHERE status = 'ACTIVE'
                """);
    }

    @Override
    public boolean isCurrent(String sourceId, String indexFingerprint) {
        KnowledgeValidation.sourceId(sourceId);
        KnowledgeValidation.hash(indexFingerprint);
        Boolean current = jdbc.queryForObject("""
                SELECT EXISTS (SELECT 1 FROM health_knowledge.health_knowledge_sources
                WHERE source_id = ? AND index_fingerprint = ? AND status = 'ACTIVE')
                """, Boolean.class, sourceId, indexFingerprint);
        return Boolean.TRUE.equals(current);
    }

    @Override
    public void replace(KnowledgeDocument document) {
        validate(document); // Parsing and all paid embedding must have completed before this call.
        writes.executeWithoutResult(transaction -> {
            String sourceId = document.source().sourceId();
            jdbc.query("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))", rs -> { }, sourceId);
            if (isCurrent(sourceId, document.indexFingerprint())) {
                return; // Concurrent identical writes are idempotent as well.
            }
            KnowledgeSource source = document.source();
            jdbc.update("""
                    INSERT INTO health_knowledge.health_knowledge_sources
                    (source_id, index_fingerprint, document_checksum, title, organization, source_url,
                     published_at, version, language, category, population, license, embedding_model,
                     embedding_dimensions, status)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'STAGED')
                    ON CONFLICT (source_id, index_fingerprint) DO UPDATE SET status = 'STAGED',
                        updated_at = CURRENT_TIMESTAMP
                    """, sourceId, document.indexFingerprint(), document.documentChecksum(), source.title(),
                    source.organization(), source.sourceUrl(), source.publishedAt(), source.version(),
                    source.language(), source.category().name(), source.population().name(), source.license(),
                    document.embeddingModel(), document.embeddingDimensions());
            // Limited to the exact source generation being retried; never delete the complete corpus.
            jdbc.update("DELETE FROM health_knowledge.health_knowledge_chunks WHERE source_id = ? AND index_fingerprint = ?",
                    sourceId, document.indexFingerprint());
            jdbc.batchUpdate("""
                    INSERT INTO health_knowledge.health_knowledge_chunks
                    (source_id, index_fingerprint, chunk_id, section_path, page_start, page_end,
                     content, content_hash, embedding) VALUES (?, ?, ?, ?, ?, ?, ?, ?, CAST(? AS vector))
                    """, document.chunks(), 32, (statement, embedded) -> {
                ChunkDraft chunk = embedded.chunk();
                statement.setString(1, sourceId);
                statement.setString(2, document.indexFingerprint());
                statement.setString(3, chunk.chunkId());
                statement.setString(4, chunk.sectionPath());
                statement.setInt(5, chunk.pageStart());
                statement.setInt(6, chunk.pageEnd());
                statement.setString(7, chunk.content());
                statement.setString(8, chunk.contentHash());
                statement.setString(9, vectorLiteral(embedded.embedding()));
            });
            jdbc.update("""
                    UPDATE health_knowledge.health_knowledge_sources SET status = 'RETIRED', updated_at = CURRENT_TIMESTAMP
                    WHERE source_id = ? AND status = 'ACTIVE'
                    """, sourceId);
            jdbc.update("""
                    UPDATE health_knowledge.health_knowledge_sources SET status = 'ACTIVE', updated_at = CURRENT_TIMESTAMP
                    WHERE source_id = ? AND index_fingerprint = ?
                    """, sourceId, document.indexFingerprint());
        });
    }

    @Override
    public List<KnowledgeChunk> search(float[] query, KnowledgeCategory category,
            KnowledgePopulation population, int topK, double threshold, String embeddingModel) {
        Objects.requireNonNull(population, "Knowledge population is required");
        KnowledgeValidation.model(embeddingModel);
        if (query == null) {
            throw new IllegalArgumentException("Knowledge query vector is required");
        }
        KnowledgeValidation.vector(query, query.length);
        if (topK < 1 || topK > 20 || !Double.isFinite(threshold) || threshold < 0 || threshold > 1) {
            throw new IllegalArgumentException("Invalid knowledge search bounds");
        }
        // CASE protects against a mixed-dimension vector before any planner predicate reordering.
        // Source status, category, population, model and dimensions are filtered before LIMIT.
        com.example.myserver.service.chatguard.ChatAttemptAudit.countCurrent("vectorSearchCalls");
        long searchStarted = System.nanoTime();
        try {
        return jdbc.query("""
                SELECT * FROM (
                    SELECT c.chunk_id, c.section_path, c.page_start, c.page_end, c.content, c.content_hash,
                        s.source_id, s.title, s.organization, s.source_url, s.published_at, s.version,
                        s.language, s.category, s.population, s.license,
                        1 - CASE WHEN vector_dims(c.embedding) = ?
                            THEN c.embedding <=> CAST(? AS vector) ELSE NULL END AS similarity_score
                    FROM health_knowledge.health_knowledge_chunks c
                    JOIN health_knowledge.health_knowledge_sources s
                        ON s.source_id = c.source_id AND s.index_fingerprint = c.index_fingerprint
                    WHERE s.status = 'ACTIVE' AND (CAST(? AS varchar) IS NULL OR s.category = ?) AND s.population = ?
                        AND s.embedding_model = ? AND s.embedding_dimensions = ?
                ) eligible
                WHERE similarity_score > ? ORDER BY similarity_score DESC, source_id, chunk_id LIMIT ?
                """, this::mapChunk, query.length, vectorLiteral(query),
                category == null ? null : category.name(), category == null ? null : category.name(), population.name(),
                embeddingModel, query.length, threshold, topK);
        } finally {
            com.example.myserver.service.chatguard.ChatAttemptAudit.timingCurrent("vectorSearchMs", System.nanoTime() - searchStarted);
        }
    }

    private KnowledgeChunk mapChunk(ResultSet row, int ignored) throws SQLException {
        KnowledgeSource source = new KnowledgeSource(row.getString("source_id"), row.getString("title"),
                row.getString("organization"), row.getString("source_url"), row.getDate("published_at").toLocalDate(),
                row.getString("version"), row.getString("language"),
                KnowledgeCategory.valueOf(row.getString("category")),
                KnowledgePopulation.valueOf(row.getString("population")), row.getString("license"));
        return new KnowledgeChunk(row.getString("chunk_id"), source, row.getString("section_path"),
                row.getInt("page_start"), row.getInt("page_end"), row.getString("content"),
                row.getString("content_hash"), row.getDouble("similarity_score"));
    }

    static void validate(KnowledgeDocument document) {
        Objects.requireNonNull(document, "Knowledge document is required");
        KnowledgeValidation.source(document.source());
        KnowledgeValidation.hash(document.documentChecksum());
        KnowledgeValidation.hash(document.indexFingerprint());
        KnowledgeValidation.model(document.embeddingModel());
        KnowledgeValidation.dimensions(document.embeddingDimensions());
        if (document.chunks().isEmpty() || document.chunks().size() > 5000) {
            throw new IllegalArgumentException("Knowledge document must contain 1 to 5000 chunks");
        }
        Set<String> ids = new HashSet<>();
        for (EmbeddedChunk embedded : document.chunks()) {
            Objects.requireNonNull(embedded, "Knowledge chunk is required");
            ChunkDraft chunk = Objects.requireNonNull(embedded.chunk(), "Knowledge chunk is required");
            KnowledgeValidation.text(chunk.chunkId(), "chunk ID", 128);
            KnowledgeValidation.text(chunk.sectionPath(), "section", 1024);
            KnowledgeValidation.text(chunk.content(), "chunk content", SpringAiKnowledgeEmbeddingClient.MAX_TEXT_CHARACTERS);
            KnowledgeValidation.hash(chunk.contentHash());
            if (!ids.add(chunk.chunkId()) || chunk.pageStart() < 1 || chunk.pageEnd() < chunk.pageStart()
                    || !KnowledgeValidation.sha256(chunk.content()).equals(chunk.contentHash())) {
                throw new IllegalArgumentException("Knowledge chunk ID, page or content hash is invalid");
            }
            KnowledgeValidation.vector(embedded.embedding(), document.embeddingDimensions());
        }
    }

    static String vectorLiteral(float[] vector) {
        StringBuilder result = new StringBuilder("[");
        for (int index = 0; index < vector.length; index++) {
            if (index > 0) result.append(',');
            result.append(Float.toString(vector[index]));
        }
        return result.append(']').toString();
    }
}
