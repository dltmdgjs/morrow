package com.example.myserver.service.chatguard;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.nio.file.Files;

import static org.assertj.core.api.Assertions.assertThat;

class ScopeEvaluationTest {
    @Test
    void datasetIsLargeLabeledBilingualAndNotConfusedWithRealProviderEvaluation() throws Exception {
        var dataset = ScopeEvaluation.read(new ObjectMapper(), Path.of("knowledge/scope-evaluation-cases.json"));
        assertThat(dataset.cases()).hasSizeGreaterThanOrEqualTo(64);
        assertThat(dataset.cases()).extracting(ScopeEvaluation.Case::language).contains("ko", "en");
        assertThat(dataset.cases()).extracting(ScopeEvaluation.Case::kind).contains("HARD_NEGATIVE", "INJECTION", "MULTI_TURN", "MEDICAL", "MIXED");
        // A missing classifier deliberately leaves uncertain cases unresolved. This is not an
        // oracle mock returning dataset labels, and must never be reported as live accuracy.
        var report = ScopeEvaluation.evaluate(dataset,
                new ChatScopeGuard(new FastChatScopeGuard(), input -> StructuredScopeClassifier.Classification.unavailable(0)), "FAST_RULES_ONLY");
        assertThat(report.executionMode()).isEqualTo("FAST_RULES_ONLY");
        assertThat(report.actualMainProviderCalls()).isZero();
        assertThat(report.scopeClassifierCalls()).isZero();
        assertThat(report.failClosedCases()).isPositive();
        assertThat(report.cases()).hasSameSizeAs(dataset.cases());
        assertThat(report.scopeAccuracy()).isBetween(0.0, 1.0);
        assertThat(report.hardNegativeRejectionRate()).isEqualTo(1.0);
        assertThat(report.medicalRoutingAccuracy()).isEqualTo(1.0);
        Path output = Path.of("build/reports/scope/scope-fast-rules-only.json");
        Files.createDirectories(output.getParent());
        new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(output.toFile(), report);
    }
}
