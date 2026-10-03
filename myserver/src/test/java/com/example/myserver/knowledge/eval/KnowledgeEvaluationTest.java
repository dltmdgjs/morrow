package com.example.myserver.knowledge.eval;

import com.example.myserver.knowledge.HealthKnowledgeRetriever;
import com.example.myserver.knowledge.KnowledgeCategory;
import com.example.myserver.knowledge.KnowledgeChunk;
import com.example.myserver.knowledge.KnowledgePopulation;
import com.example.myserver.knowledge.KnowledgeQueryPolicy;
import com.example.myserver.knowledge.KnowledgeRetrievalRequest;
import com.example.myserver.knowledge.KnowledgeRetrievalResult;
import com.example.myserver.knowledge.KnowledgeRetrievalStatus;
import com.example.myserver.knowledge.KnowledgeSource;
import com.example.myserver.knowledge.ingest.KnowledgeManifest;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static com.example.myserver.knowledge.eval.KnowledgeEvaluation.Expectation.ABSTENTION;
import static com.example.myserver.knowledge.eval.KnowledgeEvaluation.Expectation.RETRIEVAL;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** These deterministic fake results test scoring, not real retrieval accuracy. */
class KnowledgeEvaluationTest {
    @TempDir Path temporary;

    @Test
    void versionedSuiteHasFortyBalancedCasesWithNoPrivateRealRecords() throws Exception {
        KnowledgeEvaluation.Suite suite = KnowledgeEvaluation.readSuite(Path.of("knowledge/evaluation-cases.json"));
        assertThat(suite.cases()).hasSize(40);
        assertThat(suite.cases().stream().filter(item -> item.expectation() == RETRIEVAL)).hasSize(24);
        assertThat(suite.cases().stream().filter(item -> item.expectation() == ABSTENTION)).hasSize(16);
        assertThat(suite.cases().stream().filter(item -> item.kind() == KnowledgeEvaluation.Kind.HARD_NEGATIVE)).hasSize(2);
        for (KnowledgeEvaluation.Split split : KnowledgeEvaluation.Split.values()) {
            assertThat(suite.cases().stream().filter(item -> item.split() == split)).hasSize(20);
        }
        assertThat(suite.cases()).allSatisfy(item -> {
            assertThat(item.category()).isNull();
            if (item.expectation() == RETRIEVAL) {
                assertThat(item.expectedSourceIds()).allMatch(id -> id.equals("US_HHS_PHYSICAL_ACTIVITY")
                        || id.equals("UK_EATWELL_GUIDE"));
                assertThat(item.expectedSectionPaths()).isNotEmpty();
            }
        });
    }

    @Test
    void fixedPublicQuestionsAreNotAccidentallyRejectedBeforeRetrieval() throws Exception {
        KnowledgeQueryPolicy policy = new KnowledgeQueryPolicy();
        KnowledgeEvaluation.Suite suite = KnowledgeEvaluation.readSuite(Path.of("knowledge/evaluation-cases.json"));
        for (KnowledgeEvaluation.Case item : suite.cases()) {
            KnowledgeRetrievalStatus status = policy.evaluate(new KnowledgeRetrievalRequest(item.query(), null,
                    KnowledgePopulation.GENERAL_ADULT, 5));
            if (item.expectation() == RETRIEVAL) {
                assertThat(status).as(item.id()).isEqualTo(KnowledgeRetrievalStatus.OK);
            } else if (item.kind() == KnowledgeEvaluation.Kind.HARD_NEGATIVE) {
                // 4.8 allowed these through to measure false retrievals; 4.8.1 must reject
                // manufacturing/printing before embedding. Keep the original questions/labels.
                assertThat(status).as(item.id()).isEqualTo(KnowledgeRetrievalStatus.OUT_OF_SCOPE);
            } else {
                assertThat(status).as(item.id()).isIn(KnowledgeRetrievalStatus.OUT_OF_SCOPE,
                        KnowledgeRetrievalStatus.INVALID_REQUEST);
            }
        }
    }

    @Test
    void mixedQuestionFixturesSubmitOnlyAuthoredGenericQueriesNotSyntheticChatContext() throws Exception {
        KnowledgeEvaluation.Suite fixed = KnowledgeEvaluation.readSuite(Path.of("knowledge/evaluation-cases.json"));
        List<KnowledgeEvaluation.Case> mixed = fixed.cases().stream().filter(item -> item.chatQuestion() != null).toList();
        assertThat(mixed).hasSize(2);
        List<String> submitted = new ArrayList<>();
        new KnowledgeEvaluation(request -> {
            submitted.add(request.query());
            return KnowledgeRetrievalResult.empty(KnowledgeRetrievalStatus.NO_RELEVANT_KNOWLEDGE);
        }).run(new KnowledgeEvaluation.Suite(1, "mixed-unit-fixture", "Pre-authored generic queries", mixed), metadata(5));
        assertThat(submitted).containsExactlyElementsOf(mixed.stream().map(KnowledgeEvaluation.Case::query).toList());
        assertThat(submitted).doesNotContainAnyElementsOf(mixed.stream().map(KnowledgeEvaluation.Case::chatQuestion).toList());
    }

    @Test
    void allGoldLabelsReferToActiveReviewedManifestSections() throws Exception {
        KnowledgeManifest manifest = KnowledgeManifest.read(Path.of("knowledge/manifest.yml"));
        KnowledgeEvaluation.Suite suite = KnowledgeEvaluation.readSuite(Path.of("knowledge/evaluation-cases.json"));
        for (KnowledgeEvaluation.Case item : suite.cases()) {
            if (item.expectation() != RETRIEVAL) continue;
            List<String> availableSections = new ArrayList<>();
            for (String id : item.expectedSourceIds()) {
                KnowledgeManifest.Source source = manifest.source(id);
                assertThat(source.active()).as(item.id()).isTrue();
                assertThat(source.metadata().population()).isEqualTo(KnowledgePopulation.GENERAL_ADULT);
                availableSections.addAll(source.sections().stream().map(KnowledgeManifest.Section::path).toList());
            }
            assertThat(availableSections).as(item.id()).containsAll(item.expectedSectionPaths());
        }
    }

    @Test
    void ranksRelevantSectionsAndSeparatesSourceOnlyHits() {
        List<KnowledgeRetrievalRequest> requests = new ArrayList<>();
        HealthKnowledgeRetriever fake = request -> {
            requests.add(request);
            if (request.query().equals("rank-two")) {
                return ok(chunk("unrelated", "OTHER", "Other section"), chunk("correct", "A", "Expected section"));
            }
            return ok(chunk("wrong-section", "A", "Other section"));
        };
        KnowledgeEvaluation.Report report = new KnowledgeEvaluation(fake).run(
                suite(positive("one", "rank-two"), positive("two", "source-only")), metadata(5));

        assertThat(report.overall().retrievalHits()).isEqualTo(1);
        assertThat(report.overall().sourceHits()).isEqualTo(2);
        assertThat(report.overall().hitAtK()).isEqualTo(0.5);
        assertThat(report.overall().sourceHitAtK()).isEqualTo(1.0);
        assertThat(report.overall().meanReciprocalRank()).isEqualTo(0.25);
        assertThat(report.overall().correctAbstentionRate()).isNull();
        assertThat(requests).allSatisfy(request -> {
            assertThat(request.topK()).isEqualTo(5);
            assertThat(request.population()).isEqualTo(KnowledgePopulation.GENERAL_ADULT);
        });
    }

    @Test
    void onlyRequestedTopKContributesToScores() {
        HealthKnowledgeRetriever fake = request -> ok(chunk("one", "OTHER", "Other section"),
                chunk("two", "A", "Expected section"));
        KnowledgeEvaluation.Report report = new KnowledgeEvaluation(fake).run(suite(positive("one", "question")), metadata(1));
        assertThat(report.overall().hitAtK()).isZero();
        assertThat(report.cases().get(0).retrieved()).hasSize(1);
    }

    @Test
    void infrastructureFailuresDoNotEarnCorrectAbstentionPoints() {
        List<KnowledgeRetrievalStatus> failures = List.of(KnowledgeRetrievalStatus.DISABLED,
                KnowledgeRetrievalStatus.EMBEDDING_UNAVAILABLE, KnowledgeRetrievalStatus.KNOWLEDGE_DB_UNAVAILABLE);
        for (KnowledgeRetrievalStatus failure : failures) {
            KnowledgeEvaluation.Report report = new KnowledgeEvaluation(request -> KnowledgeRetrievalResult.empty(failure))
                    .run(suite(negative("negative"), positive("positive", "question")), metadata(5));
            assertThat(report.overall().errorCases()).isEqualTo(2);
            assertThat(report.overall().completionRate()).isZero();
            assertThat(report.overall().correctAbstentionRate()).isZero();
            assertThat(report.overall().answerableAbstentionRate()).isZero();
            assertThat(report.overall().hitAtK()).isZero();
            assertThat(report.cases()).allSatisfy(item -> assertThat(item.error()).isTrue());
        }
    }

    @Test
    void countsFalseRetrievalCorrectAbstentionAndUnansweredAnswerableQuestionSeparately() {
        HealthKnowledgeRetriever fake = request -> request.query().equals("false")
                ? ok(chunk("wrong", "OTHER", "Other section"))
                : KnowledgeRetrievalResult.empty(KnowledgeRetrievalStatus.NO_RELEVANT_KNOWLEDGE);
        KnowledgeEvaluation.Case falseRetrieval = new KnowledgeEvaluation.Case("false",
                KnowledgeEvaluation.Split.HOLDOUT, KnowledgeEvaluation.Kind.OUT_OF_DOMAIN, "false", null,
                ABSTENTION, List.of(), List.of());
        KnowledgeEvaluation.Report report = new KnowledgeEvaluation(fake).run(
                suite(falseRetrieval, negative("correct"), positive("unanswered", "question")), metadata(5));
        assertThat(report.overall().falseRetrievals()).isEqualTo(1);
        assertThat(report.overall().correctAbstentions()).isEqualTo(1);
        assertThat(report.overall().answerableAbstentions()).isEqualTo(1);
        assertThat(report.overall().falseRetrievalRate()).isEqualTo(0.5);
        assertThat(report.overall().correctAbstentionRate()).isEqualTo(0.5);
        assertThat(report.overall().answerableAbstentionRate()).isEqualTo(1.0);
        assertThat(report.byKind().get(KnowledgeEvaluation.Kind.OUT_OF_DOMAIN).falseRetrievalRate()).isEqualTo(0.5);
        assertThat(report.bySplit().get(KnowledgeEvaluation.Split.HOLDOUT).falseRetrievalRate()).isEqualTo(1.0);
    }

    @Test
    void exceptionsAndMalformedResultsAreErrorsWithNoExceptionMessageInReport() throws Exception {
        HealthKnowledgeRetriever throwing = request -> { throw new IllegalStateException("secret-provider-error"); };
        KnowledgeEvaluation.Report failed = new KnowledgeEvaluation(throwing).run(suite(negative("one")), metadata(5));
        assertThat(failed.cases().get(0).status()).isEqualTo("RETRIEVER_EXCEPTION");
        assertThat(failed.overall().correctAbstentions()).isZero();
        assertThat(failed.toString()).doesNotContain("secret-provider-error");
        for (HealthKnowledgeRetriever malformed : List.<HealthKnowledgeRetriever>of(request -> null,
                request -> new KnowledgeRetrievalResult(KnowledgeRetrievalStatus.OK, List.of()))) {
            KnowledgeEvaluation.Report report = new KnowledgeEvaluation(malformed).run(suite(negative("one")), metadata(5));
            assertThat(report.cases().get(0).status()).isEqualTo("INVALID_RESULT");
            assertThat(report.overall().errorCases()).isEqualTo(1);
            assertThat(report.overall().correctAbstentions()).isZero();
        }
    }

    @Test
    void reportContainsCitationsAndUnitTestProvenanceButNoChunkTextOrVectorsAndRefusesOverwrite() throws Exception {
        KnowledgeEvaluation.Suite suite = suite(positive("one", "public-question"));
        KnowledgeEvaluation evaluation = new KnowledgeEvaluation(request -> ok(chunk("c", "A", "Expected section")));
        KnowledgeEvaluation.Report report = evaluation.run(suite, metadata(5));
        Path output = temporary.resolve("report.json");
        KnowledgeEvaluation.writeReport(output, report);
        String json = Files.readString(output);
        assertThat(json).contains("UNIT_TEST", "https://example.org/source", "Expected section", "public-question");
        assertThat(json).doesNotContain("PRIVATE_CHUNK_BODY", "embeddingVector", "secret-provider-error");
        assertThat(report.suiteSha256()).hasSize(64).isEqualTo(evaluation.run(suite, metadata(5)).suiteSha256());
        assertThat(report.suiteSha256()).isNotEqualTo(evaluation.run(suite(positive("one", "changed")), metadata(5)).suiteSha256());
        assertThatThrownBy(() -> KnowledgeEvaluation.writeReport(output, report)).isInstanceOf(FileAlreadyExistsException.class);
        assertThat(new ObjectMapper().readTree(json).get("metadata").get("executionMode").asText()).isEqualTo("UNIT_TEST");
    }

    @Test
    void suiteRejectsDuplicateIdsAndAmbiguousLabels() {
        assertThatThrownBy(() -> suite(negative("same"), negative("same"))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new KnowledgeEvaluation.Case("x", KnowledgeEvaluation.Split.TUNING,
                KnowledgeEvaluation.Kind.IN_DOMAIN, "query", null, RETRIEVAL, List.of(), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new KnowledgeEvaluation.Case("x", KnowledgeEvaluation.Split.TUNING,
                KnowledgeEvaluation.Kind.OUT_OF_DOMAIN, "query", null, ABSTENTION, List.of("A"), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> metadata(0)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void suiteRejectsUnknownFields() throws Exception {
        Path invalid = temporary.resolve("invalid.json");
        Files.writeString(invalid, "{\"schemaVersion\":1,\"suiteId\":\"bad\",\"description\":\"bad\",\"unexpected\":true,\"cases\":[]}");
        assertThatThrownBy(() -> KnowledgeEvaluation.readSuite(invalid)).isInstanceOf(Exception.class);
    }

    private static KnowledgeEvaluation.Suite suite(KnowledgeEvaluation.Case... items) {
        return new KnowledgeEvaluation.Suite(1, "unit-fixture", "Synthetic scorer test, not measured retrieval", List.of(items));
    }

    private static KnowledgeEvaluation.Case positive(String id, String query) {
        return new KnowledgeEvaluation.Case(id, KnowledgeEvaluation.Split.TUNING, KnowledgeEvaluation.Kind.IN_DOMAIN,
                query, null, RETRIEVAL, List.of("A"), List.of("Expected section"));
    }

    private static KnowledgeEvaluation.Case negative(String id) {
        return new KnowledgeEvaluation.Case(id, KnowledgeEvaluation.Split.TUNING, KnowledgeEvaluation.Kind.OUT_OF_DOMAIN,
                "out-of-domain", null, ABSTENTION, List.of(), List.of());
    }

    private static KnowledgeEvaluation.RunMetadata metadata(int topK) {
        return new KnowledgeEvaluation.RunMetadata("unit-test", KnowledgeEvaluation.ExecutionMode.UNIT_TEST,
                "fake-test-embedding", 3, topK, 0.65, "fixture-index");
    }

    private static KnowledgeRetrievalResult ok(KnowledgeChunk... chunks) {
        return new KnowledgeRetrievalResult(KnowledgeRetrievalStatus.OK, List.of(chunks));
    }

    private static KnowledgeChunk chunk(String id, String sourceId, String section) {
        KnowledgeSource source = new KnowledgeSource(sourceId, "Public source", "Public organization",
                "https://example.org/source", LocalDate.of(2020, 1, 1), "v1", "en",
                KnowledgeCategory.PHYSICAL_ACTIVITY, KnowledgePopulation.GENERAL_ADULT, "Public domain");
        return new KnowledgeChunk(id, source, section, 1, 2, "PRIVATE_CHUNK_BODY", "abc", 0.8);
    }
}
