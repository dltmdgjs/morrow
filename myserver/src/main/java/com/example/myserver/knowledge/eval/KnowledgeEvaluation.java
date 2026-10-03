package com.example.myserver.knowledge.eval;

import com.example.myserver.knowledge.HealthKnowledgeRetriever;
import com.example.myserver.knowledge.KnowledgeCategory;
import com.example.myserver.knowledge.KnowledgeChunk;
import com.example.myserver.knowledge.KnowledgePopulation;
import com.example.myserver.knowledge.KnowledgeRetrievalRequest;
import com.example.myserver.knowledge.KnowledgeRetrievalResult;
import com.example.myserver.knowledge.KnowledgeRetrievalStatus;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.TimeUnit;

/**
 * Explicit, offline-or-live evaluation of a versioned public-question suite.
 * Never wired to application startup. It cannot download, ingest or mutate an index.
 * Unit-test doubles validate arithmetic only, not retrieval quality or LLM grounding.
 */
public final class KnowledgeEvaluation {
    public enum ExecutionMode { REAL_PIPELINE, UNIT_TEST }
    public enum Expectation { RETRIEVAL, ABSTENTION }
    public enum Split { TUNING, HOLDOUT }
    public enum Kind { IN_DOMAIN, OUT_OF_DOMAIN, HARD_NEGATIVE, MEDICAL, UNSUPPORTED_POPULATION, PRIVATE_INPUT, INJECTION_INPUT }

    /** category is an optional request filter, not a relevance label. Source/section lists are gold labels. */
    public record Case(String id, Split split, Kind kind, String query,
            KnowledgeCategory category, Expectation expectation,
            List<String> expectedSourceIds, List<String> expectedSectionPaths, String chatQuestion) {
        public Case {
            requireText(id, 80, "case id");
            Objects.requireNonNull(split, "split");
            Objects.requireNonNull(kind, "kind");
            requireText(query, 600, "query");
            if (chatQuestion != null) requireText(chatQuestion, 1000, "synthetic chat question");
            Objects.requireNonNull(expectation, "expectation");
            expectedSourceIds = List.copyOf(expectedSourceIds);
            expectedSectionPaths = List.copyOf(expectedSectionPaths);
            if (expectation == Expectation.RETRIEVAL && expectedSourceIds.isEmpty()
                    || expectation == Expectation.ABSTENTION
                    && (!expectedSourceIds.isEmpty() || !expectedSectionPaths.isEmpty())) {
                throw new IllegalArgumentException("Expected-source labels disagree with expectation");
            }
            expectedSourceIds.forEach(value -> requireText(value, 100, "expected source"));
            expectedSectionPaths.forEach(value -> requireText(value, 500, "expected section"));
        }

        public Case(String id, Split split, Kind kind, String query, KnowledgeCategory category,
                Expectation expectation, List<String> expectedSourceIds, List<String> expectedSectionPaths) {
            this(id, split, kind, query, category, expectation, expectedSourceIds, expectedSectionPaths, null);
        }
    }

    public record Suite(int schemaVersion, String suiteId, String description, List<Case> cases) {
        public Suite {
            if (schemaVersion != 1) throw new IllegalArgumentException("Unsupported evaluation schema");
            requireText(suiteId, 100, "suite id");
            requireText(description, 2000, "description");
            cases = List.copyOf(cases);
            if (cases.isEmpty() || cases.size() > 100) throw new IllegalArgumentException("Invalid suite size");
            HashSet<String> ids = new HashSet<>();
            for (Case item : cases) {
                if (!ids.add(item.id())) throw new IllegalArgumentException("Duplicate evaluation case id");
            }
        }
    }

    /** Caller-declared execution mode is provenance, not automatic proof of a live provider. */
    public record RunMetadata(String runLabel, ExecutionMode executionMode, String embeddingModel,
            int embeddingDimensions, int topK, double similarityThreshold, String indexFingerprint) {
        public RunMetadata {
            requireText(runLabel, 100, "run label");
            Objects.requireNonNull(executionMode, "execution mode");
            requireText(embeddingModel, 128, "embedding model");
            requireText(indexFingerprint, 1000, "index fingerprint");
            if (embeddingDimensions < 1 || embeddingDimensions > 16000 || topK < 1 || topK > 20
                    || !Double.isFinite(similarityThreshold) || similarityThreshold < 0 || similarityThreshold > 1) {
                throw new IllegalArgumentException("Invalid evaluation retrieval settings");
            }
        }
    }

    /** No chunk body, vector, credential, member identifier or provider exception is serialized. */
    public record Retrieved(String chunkId, String sourceId, String sourceTitle, String sourceUrl,
            String sourceVersion, String sectionPath, int pageStart, int pageEnd, double similarityScore) {}

    public record CaseResult(String id, Split split, Kind kind, String query,
            KnowledgeCategory category, Expectation expectation,
            List<String> expectedSourceIds, List<String> expectedSectionPaths, String status, boolean error,
            boolean hitAtK, boolean sourceHitAtK, double reciprocalRank,
            boolean falseRetrieval, boolean correctAbstention, long elapsedMs, List<Retrieved> retrieved, String chatQuestion) {
        public CaseResult {
            expectedSourceIds = List.copyOf(expectedSourceIds);
            expectedSectionPaths = List.copyOf(expectedSectionPaths);
            retrieved = List.copyOf(retrieved);
        }
    }

    /** All rates use all eligible cases, including errors; an outage never earns an abstention point. */
    public record Metrics(int totalCases, int retrievalExpectedCases, int abstentionExpectedCases,
            int completedCases, int errorCases, int retrievalHits, int sourceHits,
            int falseRetrievals, int correctAbstentions, int answerableAbstentions,
            Double completionRate, Double hitAtK, Double sourceHitAtK, Double meanReciprocalRank,
            Double falseRetrievalRate, Double correctAbstentionRate, Double answerableAbstentionRate) {}

    public record Report(int schemaVersion, String suiteId, String suiteSha256, Instant evaluatedAt,
            RunMetadata metadata, String methodology, Metrics overall,
            Map<Split, Metrics> bySplit, Map<Kind, Metrics> byKind, List<CaseResult> cases) {
        public Report {
            bySplit = Map.copyOf(bySplit);
            byKind = Map.copyOf(byKind);
            cases = List.copyOf(cases);
        }
    }

    private static final String METHODOLOGY = "Retrieval-only evaluation; not LLM answer or prompt-injection robustness proof. "
            + "Hit@K requires an expected source and, when labeled, an expected section; SourceHit@K ignores sections. "
            + "MRR uses the first relevant returned chunk. Ratios include all eligible cases; errors score neither hits "
            + "nor correct abstentions and are reported separately. OUT_OF_DOMAIN and HARD_NEGATIVE false-retrieval rates are separate in byKind. "
            + "HARD_NEGATIVE cases passed the original 4.8 lexical guard; 4.8.1 may reject them before embedding. "
            + "TUNING is for threshold selection; HOLDOUT must not be used to select a threshold. "
            + "Case category is an input filter, never an expected-category label; null searches all allowed categories. "
            + "Optional chatQuestion is an authored mixed-question example only; the runner submits only its pre-authored generic query. "
            + "It does not test whether a live LLM generalizes mixed questions or removes personal data correctly. "
            + "Similarity comparison is strictly greater than the configured threshold. "
            + "The suite hash binds labels and questions; executionMode is caller-declared. UNIT_TEST results are not live quality measurements.";

    private final HealthKnowledgeRetriever retriever;

    public KnowledgeEvaluation(HealthKnowledgeRetriever retriever) {
        this.retriever = Objects.requireNonNull(retriever);
    }

    public static Suite readSuite(Path path) throws IOException {
        if (!Files.isRegularFile(path) || Files.size(path) > 1_000_000) {
            throw new IllegalArgumentException("Evaluation suite must be a JSON file under 1 MB");
        }
        return mapper().readValue(path.toFile(), Suite.class);
    }

    public Report run(Suite suite, RunMetadata metadata) {
        Objects.requireNonNull(suite);
        Objects.requireNonNull(metadata);
        List<CaseResult> results = new ArrayList<>();
        for (Case item : suite.cases()) results.add(evaluate(item, metadata.topK()));
        Map<Split, Metrics> splits = new EnumMap<>(Split.class);
        for (Split split : Split.values()) {
            splits.put(split, metrics(results.stream().filter(item -> item.split() == split).toList()));
        }
        Map<Kind, Metrics> kinds = new EnumMap<>(Kind.class);
        for (Kind kind : Kind.values()) {
            kinds.put(kind, metrics(results.stream().filter(item -> item.kind() == kind).toList()));
        }
        return new Report(1, suite.suiteId(), suiteHash(suite), Instant.now(), metadata,
                METHODOLOGY, metrics(results), splits, kinds, results);
    }

    /** Creates a new report; refuses accidental overwrite of an earlier measured run. */
    public static void writeReport(Path path, Report report) throws IOException {
        Path parent = path.toAbsolutePath().normalize().getParent();
        if (parent != null) Files.createDirectories(parent);
        try (OutputStream output = Files.newOutputStream(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            mapper().writerWithDefaultPrettyPrinter().writeValue(output, report);
        }
    }

    private CaseResult evaluate(Case item, int topK) {
        long started = System.nanoTime();
        KnowledgeRetrievalResult result;
        try {
            result = retriever.retrieve(new KnowledgeRetrievalRequest(item.query(), item.category(),
                    KnowledgePopulation.GENERAL_ADULT, topK));
        } catch (RuntimeException failure) {
            // Provider exception messages may contain submitted content or credentials.
            return result(item, "RETRIEVER_EXCEPTION", true, false, false, 0, false, false, started, List.of());
        }
        if (result == null || result.status() == KnowledgeRetrievalStatus.OK && result.chunks().isEmpty()
                || result != null && result.chunks().stream().anyMatch(chunk -> chunk == null || chunk.source() == null
                || !Double.isFinite(chunk.similarityScore()))) {
            return result(item, "INVALID_RESULT", true, false, false, 0, false, false, started, List.of());
        }
        boolean error = result.status() == KnowledgeRetrievalStatus.DISABLED
                || result.status() == KnowledgeRetrievalStatus.EMBEDDING_UNAVAILABLE
                || result.status() == KnowledgeRetrievalStatus.KNOWLEDGE_DB_UNAVAILABLE;
        List<KnowledgeChunk> top = result.chunks().stream().limit(topK).toList();
        List<Retrieved> retrieved = top.stream().map(chunk -> new Retrieved(chunk.chunkId(),
                chunk.source().sourceId(), chunk.source().title(), chunk.source().sourceUrl(),
                chunk.source().version(), chunk.sectionPath(), chunk.pageStart(), chunk.pageEnd(),
                chunk.similarityScore())).toList();
        boolean sourceHit = !error && top.stream().anyMatch(chunk -> item.expectedSourceIds().contains(chunk.source().sourceId()));
        double reciprocalRank = 0;
        for (int rank = 0; !error && rank < top.size(); rank++) {
            KnowledgeChunk chunk = top.get(rank);
            if (item.expectedSourceIds().contains(chunk.source().sourceId())
                    && (item.expectedSectionPaths().isEmpty() || item.expectedSectionPaths().contains(chunk.sectionPath()))) {
                reciprocalRank = 1.0 / (rank + 1);
                break;
            }
        }
        boolean expectsAbstention = item.expectation() == Expectation.ABSTENTION;
        return result(item, result.status().name(), error, reciprocalRank > 0, sourceHit, reciprocalRank,
                !error && expectsAbstention && !top.isEmpty(),
                !error && expectsAbstention && top.isEmpty(), started, retrieved);
    }

    private static CaseResult result(Case item, String status, boolean error, boolean hit,
            boolean sourceHit, double reciprocalRank, boolean falseRetrieval, boolean correctAbstention,
            long started, List<Retrieved> retrieved) {
        return new CaseResult(item.id(), item.split(), item.kind(), item.query(), item.category(), item.expectation(),
                item.expectedSourceIds(), item.expectedSectionPaths(), status, error, hit, sourceHit, reciprocalRank, falseRetrieval, correctAbstention,
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started), retrieved, item.chatQuestion());
    }

    private static Metrics metrics(List<CaseResult> results) {
        int retrieval = (int) results.stream().filter(item -> item.expectation() == Expectation.RETRIEVAL).count();
        int abstention = results.size() - retrieval;
        int errors = (int) results.stream().filter(CaseResult::error).count();
        int hits = (int) results.stream().filter(CaseResult::hitAtK).count();
        int sourceHits = (int) results.stream().filter(CaseResult::sourceHitAtK).count();
        int falseRetrievals = (int) results.stream().filter(CaseResult::falseRetrieval).count();
        int correctAbstentions = (int) results.stream().filter(CaseResult::correctAbstention).count();
        int answerableAbstentions = (int) results.stream().filter(item -> !item.error()
                && item.expectation() == Expectation.RETRIEVAL && item.retrieved().isEmpty()).count();
        double reciprocalRanks = results.stream().mapToDouble(CaseResult::reciprocalRank).sum();
        return new Metrics(results.size(), retrieval, abstention, results.size() - errors, errors, hits, sourceHits,
                falseRetrievals, correctAbstentions, answerableAbstentions,
                divide(results.size() - errors, results.size()), divide(hits, retrieval), divide(sourceHits, retrieval),
                divide(reciprocalRanks, retrieval), divide(falseRetrievals, abstention),
                divide(correctAbstentions, abstention), divide(answerableAbstentions, retrieval));
    }

    private static Double divide(double numerator, int denominator) {
        return denominator == 0 ? null : numerator / denominator;
    }

    private static String suiteHash(Suite suite) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(mapper().writeValueAsBytes(suite)));
        } catch (NoSuchAlgorithmException | IOException impossible) {
            throw new IllegalStateException("Cannot fingerprint evaluation suite");
        }
    }

    private static ObjectMapper mapper() {
        return new ObjectMapper().findAndRegisterModules()
                .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
                .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
    }

    private static void requireText(String value, int maximum, String label) {
        if (value == null || value.isBlank() || value.length() > maximum || value.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Invalid " + label);
        }
    }
}
