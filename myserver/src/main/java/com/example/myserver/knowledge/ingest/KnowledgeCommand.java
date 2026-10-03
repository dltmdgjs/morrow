package com.example.myserver.knowledge.ingest;

import com.example.myserver.knowledge.*;
import com.example.myserver.knowledge.eval.KnowledgeEvaluation;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.ai.document.MetadataMode;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingModel;
import org.springframework.ai.openai.OpenAiEmbeddingOptions;
import org.springframework.ai.openai.api.OpenAiApi;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.retry.support.RetryTemplate;
import org.springframework.web.client.RestClient;

/** Explicit operator CLI. No Spring Boot startup, MySQL connection, download, or personal-data input. */
public final class KnowledgeCommand {
    private static final ObjectMapper JSON = new ObjectMapper().registerModule(new JavaTimeModule());
    private KnowledgeCommand() { }

    public static void main(String[] args) {
        try {
            execute(args, System.getenv());
        } catch (MissingConfiguration missing) {
            System.err.println("Knowledge command requires environment variable " + missing.variable
                    + ". Set it in the execution environment; never pass credentials as arguments.");
            System.exit(1);
        } catch (Exception failure) {
            // JDBC/provider exception bodies can contain credentials or payloads. Never print them.
            System.err.println("Knowledge command failed (" + failure.getClass().getSimpleName()
                    + "). Check command, reviewed manifest/cache, and required environment variables."
                    + " No new source is published after a failed embedding batch.");
            System.exit(1);
        }
    }

    static void execute(String[] args, Map<String, String> env) throws Exception {
        if (args.length == 0 || args[0].equals("help")) {
            System.out.println("Explicit commands: inspect [SOURCE_ID|all], init-schema, ingest [SOURCE_ID|all],"
                    + " evaluate|evaluate-planned [CASE_FILE] [NEW_REPORT_FILE]. No automatic download or ingestion."
                    + " KNOWLEDGE_MANIFEST/KNOWLEDGE_CACHE_DIR optionally override local paths."
                    + " Database: KNOWLEDGE_DB_URL/USERNAME/PASSWORD; embedding: OPENAI_API_KEY,"
                    + " OPENAI_EMBEDDING_MODEL, OPENAI_EMBEDDING_DIMENSIONS. Never pass secrets as arguments.");
            return;
        }
        if (!List.of("inspect", "init-schema", "ingest", "evaluate", "evaluate-planned").contains(args[0])
                || args.length > (args[0].startsWith("evaluate") ? 3 : args[0].equals("init-schema") ? 1 : 2))
            throw new IllegalArgumentException("Unknown command or unexpected arguments");

        if (args[0].equals("init-schema")) {
            store(env).initializeSchema();
            print(Map.of("status", "SCHEMA_READY", "scope", "PostgreSQL health_knowledge only"));
            return;
        }
        var manifest = KnowledgeManifest.read(Path.of(value(env, "KNOWLEDGE_MANIFEST", "knowledge/manifest.yml")));
        Path cache = Path.of(value(env, "KNOWLEDGE_CACHE_DIR", "knowledge/cache"));
        if (args[0].equals("inspect")) {
            var chunker = new SectionAwareChunker();
            for (var source : selected(manifest, args)) {
                var parsed = new SectionAwarePdfParser().parse(KnowledgeManifest.cachedPath(cache, source), source);
                var chunks = chunker.chunk(source.sha256(), parsed, manifest.chunking());
                var tokens = chunks.stream().mapToInt(c -> chunker.tokens(c.content())).summaryStatistics();
                print(Map.of("sourceId", source.metadata().sourceId(), "version", source.metadata().version(),
                        "pdfPageCount", parsed.pageCount(), "sectionCount", parsed.sections().size(),
                        "chunkCount", chunks.size(), "minTokens", tokens.getMin(), "maxTokens", tokens.getMax(),
                        "averageTokens", tokens.getAverage(), "sections", chunks.stream().map(c -> Map.of(
                                "sectionPath", c.sectionPath(), "pageStart", c.pageStart(), "pageEnd", c.pageEnd(),
                                "tokens", chunker.tokens(c.content()))).toList()));
            }
            return;
        }
        // Check all configuration before any paid provider work. Schema is a separate explicit command.
        PgVectorKnowledgeStore store = store(env);
        KnowledgeEmbeddingClient embedding = embedding(env);
        var ingestion = new KnowledgeIngestionService(store, embedding);
        if (args[0].equals("ingest")) {
            for (var source : selected(manifest, args))
                print(ingestion.ingest(KnowledgeManifest.cachedPath(cache, source), source, manifest.chunking()));
            return;
        }
        var active = manifest.sources().stream().filter(KnowledgeManifest.Source::active).toList();
        if (active.isEmpty()) throw new IllegalArgumentException("No approved source");
        for (var source : active) {
            if (!store.isCurrent(source.metadata().sourceId(), ingestion.fingerprint(source, manifest.chunking())))
                throw new IllegalStateException("Ingest current reviewed corpus before measuring retrieval");
        }
        int topK = Integer.parseInt(value(env, "KNOWLEDGE_TOP_K", "5"));
        double threshold = Double.parseDouble(value(env, "KNOWLEDGE_SIMILARITY_THRESHOLD", "0.65"));
        var beans = new StaticListableBeanFactory();
        beans.addBean("embedding", embedding); beans.addBean("vectors", store);
        var retriever = new DefaultHealthKnowledgeRetriever(new KnowledgeQueryPolicy(),
                beans.getBeanProvider(KnowledgeEmbeddingClient.class), beans.getBeanProvider(KnowledgeVectorSearch.class),
                true, topK, 5, threshold);
        String corpus = KnowledgeHashes.text(active.stream().map(s -> ingestion.fingerprint(s, manifest.chunking()))
                .sorted().reduce("", (a, b) -> a + b));
        Path cases = Path.of(args.length > 1 ? args[1] : "knowledge/evaluation-cases.json");
        Path report = Path.of(args.length > 2 ? args[2] : "knowledge/reports/retrieval-"
                + Instant.now().toString().replace(':', '-') + ".json");
        boolean planned = args[0].equals("evaluate-planned");
        var metadata = new KnowledgeEvaluation.RunMetadata(planned ? "operator-cli-planned-intent-v481" : "operator-cli", KnowledgeEvaluation.ExecutionMode.REAL_PIPELINE,
                embedding.model(), embedding.dimensions(), topK, threshold, corpus);
        var suite = KnowledgeEvaluation.readSuite(cases);
        // Keep holdout answers hidden while selecting a threshold. ALL is an explicit final measurement.
        String split = value(env, "KNOWLEDGE_EVALUATION_SPLIT", "TUNING");
        if (!split.equals("ALL")) {
            var selection = KnowledgeEvaluation.Split.valueOf(split);
            suite = new KnowledgeEvaluation.Suite(suite.schemaVersion(), suite.suiteId(), suite.description(),
                    suite.cases().stream().filter(item -> item.split() == selection).toList());
        }
        var audit = new com.example.myserver.service.chatguard.ChatAttemptAudit();
        try (var activated = audit.activate()) {
            var result = new KnowledgeEvaluation(planned ? new com.example.myserver.knowledge.eval.PlannedKnowledgeRetriever(retriever) : retriever).run(suite, metadata);
            KnowledgeEvaluation.writeReport(report, result);
        }
        print(Map.of("status", "EVALUATION_RECORDED", "report", report.toString(), "actualCalls", audit.snapshot("RETRIEVAL_EVALUATION")));
    }

    private static List<KnowledgeManifest.Source> selected(KnowledgeManifest manifest, String[] args) {
        if (args.length == 1 || args[1].equals("all"))
            return manifest.sources().stream().filter(KnowledgeManifest.Source::active).toList();
        var source = manifest.source(args[1]); source.requireReviewed(); return List.of(source);
    }

    private static PgVectorKnowledgeStore store(Map<String, String> env) {
        String url = required(env, "KNOWLEDGE_DB_URL");
        if (!url.startsWith("jdbc:postgresql:") || url.matches("(?i).*\\b(?:password|user)=.*"))
            throw new IllegalArgumentException("Use PostgreSQL URL without embedded credentials");
        var dataSource = new DriverManagerDataSource();
        dataSource.setDriverClassName("org.postgresql.Driver"); dataSource.setUrl(url);
        dataSource.setUsername(required(env, "KNOWLEDGE_DB_USERNAME"));
        dataSource.setPassword(required(env, "KNOWLEDGE_DB_PASSWORD"));
        var properties = new java.util.Properties();
        properties.setProperty("connectTimeout", "5"); properties.setProperty("socketTimeout", "30");
        dataSource.setConnectionProperties(properties);
        var jdbc = new JdbcTemplate(dataSource); jdbc.setQueryTimeout(30);
        return new PgVectorKnowledgeStore(jdbc);
    }

    private static KnowledgeEmbeddingClient embedding(Map<String, String> env) {
        String model = value(env, "OPENAI_EMBEDDING_MODEL", "text-embedding-3-small");
        int dimensions = Integer.parseInt(value(env, "OPENAI_EMBEDDING_DIMENSIONS", "1536"));
        var http = new SimpleClientHttpRequestFactory(); http.setConnectTimeout(10_000); http.setReadTimeout(30_000);
        var api = OpenAiApi.builder().apiKey(required(env, "OPENAI_API_KEY"))
                .restClientBuilder(RestClient.builder().requestFactory(http)).build();
        EmbeddingModel provider = new OpenAiEmbeddingModel(api, MetadataMode.NONE,
                OpenAiEmbeddingOptions.builder().model(model).dimensions(dimensions).build(),
                RetryTemplate.builder().maxAttempts(1).build());
        var beans = new StaticListableBeanFactory(); beans.addBean("embeddingModel", provider);
        return new SpringAiKnowledgeEmbeddingClient(beans.getBeanProvider(EmbeddingModel.class), model, dimensions);
    }

    private static String required(Map<String, String> env, String name) {
        String value = env.get(name);
        if (value == null || value.isBlank()) throw new MissingConfiguration(name);
        return value;
    }
    private static String value(Map<String, String> env, String name, String fallback) {
        String value = env.get(name); return value == null || value.isBlank() ? fallback : value;
    }
    private static void print(Object value) throws Exception { System.out.println(JSON.writeValueAsString(value)); }

    private static final class MissingConfiguration extends IllegalArgumentException {
        private final String variable;
        private MissingConfiguration(String variable) {
            super("Required environment variable missing: " + variable);
            this.variable = variable;
        }
    }
}
