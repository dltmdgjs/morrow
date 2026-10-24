package com.example.myserver.service.chatguard;

import com.example.myserver.domain.chat.ChatMessageRole;
import com.example.myserver.dto.chat.ChatMessageContext;
import com.example.myserver.dto.chat.tool.HealthKnowledgeToolResult;
import com.example.myserver.knowledge.*;
import com.example.myserver.service.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.springframework.ai.chat.model.ToolContext;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.ai.tool.definition.ToolDefinition;
import org.springframework.ai.tool.metadata.ToolMetadata;
import org.springframework.context.annotation.Primary;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import org.springframework.beans.factory.annotation.Autowired;

/** Same persistence/SSE contracts; only validated output leaves this server-side boundary. */
@Service
@Primary
public class AiCoachGuardedGenerator implements AiChatGenerator, AiChatStreamingGenerator, AiChatPreflight {
    private final ChatScopeGuard scopes;
    private final KnowledgeSearchIntentPlanner intents;
    private final AiChatToolCallbackFactory tools;
    private final ReviewedKnowledgeCatalog catalog;
    private final SpringAiGroundedDraftGenerator drafts;
    private final GroundedAnswerValidator validator;
    private final ObjectMapper mapper;
    private final ChatIntentPlanner chatIntents;
    private final SpringAiConversationalGenerator conversation;
    private final RecordAnalysisPlanner analyses;
    private final RecordAnalysisService recordAnalysis;

    public AiCoachGuardedGenerator(ChatScopeGuard scopes, KnowledgeSearchIntentPlanner intents,
            AiChatToolCallbackFactory tools, ReviewedKnowledgeCatalog catalog,
            SpringAiGroundedDraftGenerator drafts, GroundedAnswerValidator validator, ObjectMapper mapper,
            ChatIntentPlanner chatIntents, SpringAiConversationalGenerator conversation) {
        this(scopes, intents, tools, catalog, drafts, validator, mapper, chatIntents, conversation, null, null);
    }

    @Autowired
    public AiCoachGuardedGenerator(ChatScopeGuard scopes, KnowledgeSearchIntentPlanner intents,
            AiChatToolCallbackFactory tools, ReviewedKnowledgeCatalog catalog, SpringAiGroundedDraftGenerator drafts,
            GroundedAnswerValidator validator, ObjectMapper mapper, ChatIntentPlanner chatIntents,
            SpringAiConversationalGenerator conversation, RecordAnalysisPlanner analyses, RecordAnalysisService recordAnalysis) {
        this.scopes = scopes; this.intents = intents; this.tools = tools; this.catalog = catalog;
        this.drafts = drafts; this.validator = validator; this.mapper = mapper;
        this.chatIntents = chatIntents; this.conversation = conversation;
        this.analyses = analyses; this.recordAnalysis = recordAnalysis;
    }

    @Override public PreparedAiChat prepare(List<ChatMessageContext> history) {
        ChatAttemptAudit audit = new ChatAttemptAudit();
        ScopeDecision scope = scopes.evaluate(history); audit.decision(scope);
        long start = System.nanoTime();
        ChatIntentDecision chat = chatIntents.plan(history, scope);
        var analysis = analyses == null || scope.blocksChat() ? null : analyses.plan(lastUser(history));
        if (analysis != null) chat = new ChatIntentDecision(ChatIntent.PERSONAL_RECORD_QUERY,
                ChatIntentDecision.RecordType.UNKNOWN, false, lastUser(history));
        KnowledgeSearchIntent intent = scope.scope() == ChatScope.OUT_OF_SCOPE || scope.scope() == ChatScope.MEDICAL_HIGH_RISK
                ? new KnowledgeSearchIntent(KnowledgeSearchIntent.Decision.OUT_OF_SCOPE, null, List.of(),
                        scope.scope() == ChatScope.MEDICAL_HIGH_RISK ? KnowledgeSearchIntent.Reason.MEDICAL_OR_UNSUPPORTED_POPULATION : KnowledgeSearchIntent.Reason.HARD_NEGATIVE)
                : intents.planForChat(chat);
        audit.timing("intentMs", System.nanoTime() - start);
        var prepared = new PreparedAiChat(scope, intent, audit, chat, null, analysis);
        audit.routing(chat, intent.decision().name(), prepared.fixedResponse() ? "FIXED"
                : chat.requiresKnowledge() ? "GROUNDED" : "CHAT");
        return prepared;
    }

    @Override public String generate(Long memberId, String healthContext, List<ChatMessageContext> history) {
        return generate(memberId, healthContext, history, prepare(history));
    }

    @Override public String generate(Long memberId, String healthContext, List<ChatMessageContext> history, PreparedAiChat prepared) {
        ChatAttemptAudit audit = prepared.audit();
        String outcome = "FAILED";
        try (var active = audit.activate()) {
            if (!prepared.scope().blocksChat() && prepared.recordAnalysis() != null) {
                var analysis = prepared.recordAnalysis();
                if (analysis.choices()) {
                    if (prepared.presentationAttempt() != null) prepared.presentationAttempt().showRecordAnalysisOptions(analysis.options());
                    outcome = "RECORD_ANALYSIS_OPTIONS";
                    return "오늘의 식사/운동 분석, 주간 식사/운동 분석, 월간 식사/운동 분석 중에서 선택해 주세요.";
                }
                if (analysis.invalid()) { outcome = "RECORD_ANALYSIS_INVALID_RANGE"; return "오늘까지의 날짜로, 최대 31일 이내의 분석 기간을 선택해 주세요."; }
                long started = System.nanoTime();
                var data = recordAnalysis.get(memberId, analysis.startDate(), analysis.endDate());
                audit.increment("healthToolCalls"); audit.healthTool("getRecordAnalysis");
                audit.timing("healthToolsMs", System.nanoTime() - started);
                String json;
                var evidence = new RecordAnalysisEvidence(data);
                try { json = mapper.writeValueAsString(data); }
                catch (java.io.IOException invalid) { throw new com.example.myserver.exception.AiChatGenerationException(); }
                if (prepared.presentationAttempt() != null) prepared.presentationAttempt().accept("getRecordAnalysis", json);
                var insight = evidence.fallback();
                boolean observed = data.totals().foodRecordCount() > 0 || data.totals().exerciseRecordCount() > 0
                        || data.context() != null && data.context().weight() != null
                        && !data.context().weight().observations().isEmpty();
                outcome = observed ? "RECORD_ANALYSIS_FALLBACK" : "RECORD_ANALYSIS_NO_OBSERVATIONS";
                if (observed) {
                    try {
                        String envelope = mapper.writeValueAsString(evidence.input());
                        String generated = conversation.generateRecordAnalysis(envelope, history, prepared.chat(), audit);
                        insight = evidence.insight(RecordAnalysisNarrative.parse(generated, evidence.ids(), evidence.sparse()));
                        outcome = "RECORD_ANALYSIS_VALIDATED";
                    } catch (com.example.myserver.exception.AiChatGenerationException
                            | com.example.myserver.exception.AiChatProviderUnavailableException
                            | IllegalArgumentException | java.io.IOException invalidNarrative) {
                        // Keep confirmed charts/facts usable without a second provider call or invented prose.
                        audit.increment("recordAnalysisFallbacks");
                    }
                }
                if (prepared.presentationAttempt() != null) prepared.presentationAttempt().showRecordInsight(insight);
                return RecordAnalysisEvidence.text(insight, data);
            }
            if (prepared.fixedResponse()) { outcome = "SCOPE_FIXED"; return prepared.scope().fixedResponse(); }
            boolean personal = prepared.chat().needsHealthTools();
            KnowledgeSearchIntent intent = prepared.intent();
            if (intent.decision() == KnowledgeSearchIntent.Decision.OUT_OF_SCOPE) {
                outcome = "INTENT_FIXED";
                return new ScopeDecision(ChatScope.OUT_OF_SCOPE, ScopeDecision.Source.FAST_RULE,
                        ScopeDecision.ReasonCode.EXPLICIT_NON_HEALTH_TASK, 0, 0, 0).fixedResponse();
            }
            boolean knowledgeRequired = prepared.chat().requiresKnowledge();
            // Create the existing shared-budget callbacks once; knowledge consumes the same budget.
            List<ToolCallback> attemptTools = knowledgeRequired || personal ? tools.create(memberId) : List.of();
            PersonalFactRegistry facts = new PersonalFactRegistry(mapper);
            List<ToolCallback> personalTools = personal ? attemptTools.stream()
                    .filter(t -> allowedHealthTool(t.getToolDefinition().name(), prepared.chat().recordType()))
                    .map(t -> audited(t, facts, audit, prepared.presentationAttempt())).toList() : List.of();
            if (!knowledgeRequired) {
                if (personal && prepared.presentationAttempt() != null
                        && prepared.chat().recordType() == ChatIntentDecision.RecordType.FOOD) {
                    var expanded = new ArrayList<>(personalTools);
                    expanded.addAll(ChatMealPresentationTools.callbacks(prepared.presentationAttempt(), mapper));
                    personalTools = List.copyOf(expanded);
                }
                if (prepared.offersWorkoutPlan() && prepared.presentationAttempt() != null) {
                    var expanded = new ArrayList<>(personalTools);
                    expanded.addAll(ChatWorkoutPresentationTools.callbacks(prepared.presentationAttempt(), mapper));
                    personalTools = List.copyOf(expanded);
                }
                String result = conversation.generate(healthContext, history, personalTools, prepared.chat(), audit);
                outcome = "CHAT_VALIDATED";
                return result;
            }
            List<GroundedCandidate> candidates = List.of();
            if (knowledgeRequired && intent.shouldSearch()) {
                ToolCallback search = attemptTools.stream().filter(t -> t.getToolDefinition().name().equals("searchHealthKnowledge")).findFirst().orElseThrow();
                long retrievalStart = System.nanoTime();
                try {
                    Map<String, Object> request = new LinkedHashMap<>();
                    request.put("query", intent.publicConcept());
                    request.put("category", intent.category() == null ? null : intent.category().name());
                    String input = mapper.writeValueAsString(request);
                    audit.increment("knowledgeToolCalls");
                    var result = mapper.readValue(search.call(input), HealthKnowledgeToolResult.class);
                    candidates = catalog.candidates(result, intent, audit);
                } catch (Exception unavailable) {
                    // Disabled, invalid, unavailable and malformed retrieval all fail closed.
                    candidates = List.of();
                } finally { audit.timing("knowledgeToolMs", System.nanoTime() - retrievalStart); }
            }
            if (!personal && candidates.isEmpty()) { outcome = "KNOWLEDGE_ABSTAINED"; return GroundedAnswerValidator.NO_KNOWLEDGE; }
            String draft = drafts.generate(history, candidates, personalTools, audit);
            List<GroundedCandidate> all = new ArrayList<>(candidates);
            for (var fact : facts.all()) all.add(new GroundedCandidate(fact.id(), fact.id(), fact.text(), "", ""));
            String result = validator.validate(draft, all, personal, knowledgeRequired, audit).text();
            outcome = "VALIDATED";
            return result;
        } finally { audit.finish(outcome); }
    }

    private ToolCallback audited(ToolCallback delegate, PersonalFactRegistry facts, ChatAttemptAudit audit,
            ChatPresentationAssembler.Attempt presentation) {
        return new ToolCallback() {
            @Override public ToolDefinition getToolDefinition() { return delegate.getToolDefinition(); }
            @Override public ToolMetadata getToolMetadata() { return delegate.getToolMetadata(); }
            @Override public String call(String input) { return invoke(input, null); }
            @Override public String call(String input, @Nullable ToolContext context) { return invoke(input, context); }
            private String invoke(String input, ToolContext context) {
                long start = System.nanoTime();
                try (var active = audit.activate()) {
                    audit.increment("healthToolCalls");
                    audit.healthTool(delegate.getToolDefinition().name());
                    String result = context == null ? delegate.call(input) : delegate.call(input, context);
                    var approved = facts.accept(delegate.getToolDefinition().name(), result);
                    if (presentation != null) {
                        try { presentation.accept(delegate.getToolDefinition().name(), result); }
                        catch (RuntimeException invalidVisual) { /* Keep the validated record result and text. */ }
                    }
                    return mapper.writeValueAsString(Map.of("data", mapper.readTree(result), "approvedFacts", approved,
                            "semantics", "App records only; missing entries are NO_APP_RECORDS, never proof of actual inactivity."));
                } catch (java.io.IOException invalid) { throw new IllegalStateException("Invalid health tool result"); }
                finally { audit.timing("healthToolsMs", System.nanoTime() - start); }
            }
        };
    }
    private static boolean allowedHealthTool(String name, ChatIntentDecision.RecordType type) {
        return switch (type) {
            case FOOD -> name.equals("getFoodRecords") || name.equals("getDailyRecord") || name.equals("getHealthSummary");
            case EXERCISE -> name.equals("getExerciseRecords") || name.equals("getDailyRecord") || name.equals("getHealthSummary");
            case WEIGHT -> name.equals("getWeightHistory") || name.equals("getDailyRecord") || name.equals("getHealthSummary");
            case UNKNOWN -> Set.of("getFoodRecords", "getExerciseRecords", "getWeightHistory", "getDailyRecord", "getHealthSummary").contains(name);
        };
    }

    @Override public Flux<String> stream(Long memberId, String context, List<ChatMessageContext> history) {
        return stream(memberId, context, history, prepare(history));
    }
    @Override public Flux<String> stream(Long memberId, String context, List<ChatMessageContext> history, PreparedAiChat prepared) {
        // Blocking provider runs away from the deadline scheduler. No draft fragment is emitted.
        return Mono.fromCallable(() -> generate(memberId, context, history, prepared))
                .subscribeOn(Schedulers.boundedElastic()).flatMapMany(text -> {
                    List<String> deltas = new ArrayList<>();
                    for (int i = 0; i < text.length();) {
                        int end = Math.min(i + 64, text.length());
                        if (end < text.length() && Character.isHighSurrogate(text.charAt(end - 1))) end--;
                        deltas.add(text.substring(i, end)); i = end;
                    }
                    return Flux.fromIterable(deltas);
                });
    }
    private static String lastUser(List<ChatMessageContext> history) {
        for (int i = history.size() - 1; i >= 0; i--) if (history.get(i).role() == ChatMessageRole.USER) return history.get(i).content();
        return "";
    }
}
