package com.example.myserver.service.chatguard;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Per-attempt counters. Explicitly captured by async callbacks; never contains user text or facts. */
public final class ChatAttemptAudit {
    private static final Logger LOG = LoggerFactory.getLogger(ChatAttemptAudit.class);
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ThreadLocal<ChatAttemptAudit> CURRENT = new ThreadLocal<>();
    private final String attemptId = UUID.randomUUID().toString();
    private final long started = System.nanoTime();
    private final Map<String, AtomicInteger> counts = new LinkedHashMap<>();
    private final Map<String, Long> timings = new LinkedHashMap<>();
    private final Set<String> sources = new LinkedHashSet<>();
    private final Set<String> sections = new LinkedHashSet<>();
    private final Set<String> retrievedSources = new LinkedHashSet<>();
    private final Set<String> retrievedSections = new LinkedHashSet<>();
    private final Set<String> healthToolNames = new LinkedHashSet<>();
    private String chatIntent;
    private String knowledgeIntent;
    private boolean continuation;
    private boolean needsPersonalData;
    private String chatRoute;
    private final AtomicBoolean logged = new AtomicBoolean();
    private ScopeDecision decision;
    private Long userMessageId;

    public ChatAttemptAudit() {
        for (String name : List.of("mainProviderCalls", "scopeClassifierCalls", "healthToolCalls",
                "knowledgeToolCalls", "embeddingCalls", "vectorSearchCalls", "unsupportedClaims",
                "unsupportedNumericClaims", "fakeEvidenceIds", "sourceMismatches", "sectionMismatches",
                "validationRejects", "regenerations", "recordAnalysisFallbacks")) counts.put(name, new AtomicInteger());
    }
    public void decision(ScopeDecision value) {
        decision = value;
        counts.get("scopeClassifierCalls").set(value.classifierCalls());
        timings.put("fastGuardMs", value.fastGuardElapsedMs());
        timings.put("scopeClassifierMs", value.classifierElapsedMs());
    }
    public void correlate(long id) { userMessageId = id; }
    public synchronized void routing(ChatIntentDecision chat, String knowledge, String route) {
        chatIntent = chat.intent().name(); knowledgeIntent = knowledge;
        continuation = chat.continuation(); needsPersonalData = chat.needsHealthTools(); chatRoute = route;
    }
    public synchronized void healthTool(String name) { healthToolNames.add(name); }
    public int count(String name) { return counts.get(name).get(); }
    public void increment(String name) { counts.get(name).incrementAndGet(); }
    public synchronized void timing(String name, long nanoseconds) {
        timings.merge(name, Math.max(0, nanoseconds / 1_000_000), Long::sum);
    }
    public synchronized void evidence(String source, String section) { sources.add(source); sections.add(section); }
    public synchronized void retrieved(String source, String section) { retrievedSources.add(source); retrievedSections.add(section); }
    public static void countCurrent(String name) {
        ChatAttemptAudit audit = CURRENT.get();
        if (audit != null) audit.increment(name);
    }
    public static void timingCurrent(String name, long nanoseconds) {
        ChatAttemptAudit audit = CURRENT.get(); if (audit != null) audit.timing(name, nanoseconds);
    }
    public Activation activate() {
        ChatAttemptAudit previous = CURRENT.get(); CURRENT.set(this);
        return () -> { if (previous == null) CURRENT.remove(); else CURRENT.set(previous); };
    }
    public synchronized Map<String, Object> snapshot(String outcome) {
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("attemptId", attemptId); value.put("userMessageId", userMessageId);
        value.put("scope", decision == null ? "UNCERTAIN" : decision.scope().name());
        value.put("scopeDecisionSource", decision == null ? "FAIL_CLOSED" : decision.source().name());
        value.put("outcome", outcome);
        value.put("chatIntent", chatIntent); value.put("knowledgeIntent", knowledgeIntent);
        value.put("continuation", continuation); value.put("needsPersonalData", needsPersonalData);
        value.put("chatRoute", chatRoute); value.put("healthToolNames", List.copyOf(healthToolNames));
        counts.forEach((key, count) -> value.put(key, count.get()));
        value.putAll(timings); value.put("totalMs", (System.nanoTime() - started) / 1_000_000);
        value.put("sourceIds", List.copyOf(sources)); value.put("sections", List.copyOf(sections));
        value.put("retrievedSourceIds", List.copyOf(retrievedSources)); value.put("retrievedSections", List.copyOf(retrievedSections));
        return Collections.unmodifiableMap(value);
    }
    public void finish(String outcome) {
        if (!logged.compareAndSet(false, true)) return;
        try { LOG.info("AI_COACH_AUDIT {}", JSON.writeValueAsString(snapshot(outcome))); }
        catch (Exception ignored) { LOG.warn("AI_COACH_AUDIT serialization failed"); }
    }
    public interface Activation extends AutoCloseable { @Override void close(); }
}
