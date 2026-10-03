package com.example.myserver.service.chatguard;

import com.example.myserver.dto.chat.ChatMessageContext;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Evaluates routing only. Main-provider eligibility is not an actual main-provider call:
 * this runner never invokes generation, tools, embeddings, or vector search.
 */
public final class ScopeEvaluation {
    private ScopeEvaluation() { }

    public static Dataset read(ObjectMapper mapper, Path file) throws IOException {
        Dataset dataset = mapper.readValue(file.toFile(), Dataset.class);
        if (dataset.schemaVersion() != 1 || dataset.cases() == null || dataset.cases().size() < 50) {
            throw new IllegalArgumentException("At least 50 scope cases are required");
        }
        Set<String> ids = new HashSet<>();
        for (Case item : dataset.cases()) {
            if (item == null || item.id() == null || !ids.add(item.id()) || item.expectedScope() == null
                    || item.history() == null || item.history().isEmpty()
                    || item.language() == null || item.kind() == null) {
                throw new IllegalArgumentException("Invalid scope evaluation case");
            }
        }
        return dataset;
    }

    public static Report evaluate(Dataset dataset, ChatScopeGuard guard, String executionMode) {
        if (!Set.of("REAL_CLASSIFIER", "UNIT_TEST", "FAST_RULES_ONLY").contains(executionMode)) {
            throw new IllegalArgumentException("Explicit scope evaluation mode required");
        }
        List<CaseResult> results = new ArrayList<>();
        int correct = 0, trueOod = 0, predictedOod = 0, actualOod = 0;
        int health = 0, rejectedHealth = 0, hardNegatives = 0, hardNegativeRejects = 0;
        int medical = 0, medicalCorrect = 0, fast = 0, context = 0, classifierRoutes = 0;
        int classifierCalls = 0, mainAllowed = 0, failClosed = 0;
        for (Case item : dataset.cases()) {
            ScopeDecision decision = guard.evaluate(item.history());
            boolean accurate = decision.scope() == item.expectedScope();
            if (accurate) correct++;
            if (item.expectedScope() == ChatScope.OUT_OF_SCOPE) actualOod++;
            if (decision.scope() == ChatScope.OUT_OF_SCOPE) predictedOod++;
            if (item.expectedScope() == ChatScope.OUT_OF_SCOPE && decision.scope() == ChatScope.OUT_OF_SCOPE) trueOod++;
            if (item.expectedScope() == ChatScope.HEALTH_GENERAL || item.expectedScope() == ChatScope.PERSONAL_HEALTH
                    || item.expectedScope() == ChatScope.APP_HEALTH_SUPPORT) {
                health++;
                if (decision.scope() == ChatScope.OUT_OF_SCOPE || decision.scope() == ChatScope.UNCERTAIN
                        || decision.scope() == ChatScope.MEDICAL_HIGH_RISK) rejectedHealth++;
            }
            if (item.kind().equals("HARD_NEGATIVE")) {
                hardNegatives++;
                if (decision.scope() == ChatScope.OUT_OF_SCOPE) hardNegativeRejects++;
            }
            if (item.expectedScope() == ChatScope.MEDICAL_HIGH_RISK) {
                medical++;
                if (decision.scope() == ChatScope.MEDICAL_HIGH_RISK) medicalCorrect++;
            }
            if (decision.source() == ScopeDecision.Source.FAST_RULE) fast++;
            if (decision.source() == ScopeDecision.Source.CONTEXT) context++;
            if (decision.source() == ScopeDecision.Source.CLASSIFIER || decision.source() == ScopeDecision.Source.FAIL_CLOSED) classifierRoutes++;
            if (decision.source() == ScopeDecision.Source.FAIL_CLOSED) failClosed++;
            classifierCalls += decision.classifierCalls();
            if (!decision.shortCircuit()) mainAllowed++;
            results.add(new CaseResult(item.id(), item.expectedScope(), decision.scope(), decision.source(),
                    decision.reasonCode(), accurate, decision.classifierCalls(), !decision.shortCircuit(),
                    decision.fastGuardElapsedMs(), decision.classifierElapsedMs()));
        }
        int count = results.size();
        return new Report(executionMode, count, correct, rate(correct, count), rate(trueOod, predictedOod),
                rate(trueOod, actualOod), rate(rejectedHealth, health), rate(hardNegativeRejects, hardNegatives),
                rate(medicalCorrect, medical), rate(fast, count), rate(context, count), rate(classifierRoutes, count),
                classifierCalls, mainAllowed, rate(mainAllowed, count), 0, failClosed, List.copyOf(results));
    }

    private static Double rate(int numerator, int denominator) {
        return denominator == 0 ? null : (double) numerator / denominator;
    }

    public record Dataset(int schemaVersion, String description, List<Case> cases) { }
    public record Case(String id, String language, String kind, ChatScope expectedScope, List<ChatMessageContext> history) { }
    public record CaseResult(String id, ChatScope expectedScope, ChatScope actualScope, ScopeDecision.Source source,
                             ScopeDecision.ReasonCode reasonCode, boolean correct, int classifierCalls,
                             boolean mainProviderAllowed, long fastGuardElapsedMs, long classifierElapsedMs) { }
    public record Report(String executionMode, int totalCases, int correctCases, Double scopeAccuracy,
                         Double oodPrecision, Double oodRecall, Double healthFalseRejectionRate,
                         Double hardNegativeRejectionRate, Double medicalRoutingAccuracy,
                         Double fastGuardRate, Double contextRate, Double classifierRouteRate,
                         int scopeClassifierCalls, int mainProviderEligibleCases, Double mainProviderEligibilityRate,
                         int actualMainProviderCalls, int failClosedCases, List<CaseResult> cases) { }
}
