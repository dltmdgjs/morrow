package com.example.myserver.service.chatguard;

import com.example.myserver.domain.chat.ChatMessageRole;
import com.example.myserver.dto.chat.ChatMessageContext;
import com.example.myserver.knowledge.KnowledgeSearchIntent;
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

/** Active coach: server-selected member records, no knowledge retriever/embedding/draft dependency. */
@Service
@Primary
public final class RecordFirstCoachGenerator implements AiChatGenerator, AiChatStreamingGenerator, AiChatPreflight {
    private static final Set<String> READS = Set.of("getFoodRecords", "getExerciseRecords", "getWeightHistory", "getDailyRecord", "getHealthSummary");
    private final ChatScopeGuard scopes;
    private final ChatIntentPlanner intents;
    private final AiChatToolCallbackFactory tools;
    private final SpringAiConversationalGenerator conversation;
    private final ObjectMapper mapper;
    private final RecordAnalysisPlanner analyses;
    private final RecordAnalysisService recordAnalysis;
    private final RecordCoachingContextService coaching;

    public RecordFirstCoachGenerator(ChatScopeGuard scopes, ChatIntentPlanner intents, AiChatToolCallbackFactory tools,
            SpringAiConversationalGenerator conversation, ObjectMapper mapper, RecordAnalysisPlanner analyses,
            RecordAnalysisService recordAnalysis, RecordCoachingContextService coaching) {
        this.scopes = scopes; this.intents = intents; this.tools = tools; this.conversation = conversation;
        this.mapper = mapper; this.analyses = analyses; this.recordAnalysis = recordAnalysis; this.coaching = coaching;
    }

    @Override public PreparedAiChat prepare(List<ChatMessageContext> history) {
        var audit = new ChatAttemptAudit();
        var scope = scopes.evaluate(history); audit.decision(scope);
        var chat = intents.planRecordFirst(history, scope);
        var analysis = scope.blocksChat() ? null : analyses.plan(lastUser(history));
        if (analysis != null) chat = new ChatIntentDecision(ChatIntent.PERSONAL_RECORD_QUERY,
                ChatIntentDecision.RecordType.UNKNOWN, false, lastUser(history));
        var noKnowledge = new KnowledgeSearchIntent(KnowledgeSearchIntent.Decision.NOT_REQUIRED, null, List.of(),
                KnowledgeSearchIntent.Reason.PERSONAL_RECORDS_ONLY);
        var prepared = new PreparedAiChat(scope, noKnowledge, audit, chat, null, analysis);
        audit.routing(chat, "NOT_REQUIRED", prepared.fixedResponse() ? "FIXED" : "RECORD_FIRST");
        return prepared;
    }

    @Override public String generate(Long memberId, String healthContext, List<ChatMessageContext> history) {
        return generate(memberId, healthContext, history, prepare(history));
    }

    @Override public String generate(Long memberId, String healthContext, List<ChatMessageContext> history, PreparedAiChat prepared) {
        var audit = prepared.audit(); String outcome = "FAILED";
        try (var active = audit.activate()) {
            if (prepared.scope().blocksChat()) { outcome = "SCOPE_FIXED"; return prepared.scope().fixedResponse(); }
            if (prepared.recordAnalysis() != null) {
                outcome = "RECORD_ANALYSIS";
                return analysis(memberId, history, prepared);
            }
            if (prepared.fixedResponse()) { outcome = "SCOPE_FIXED"; return prepared.scope().fixedResponse(); }
            boolean personal = prepared.chat().needsHealthTools();
            String context = personal && healthContext != null ? healthContext : "";
            // Coaching needs a server-selected cross-record snapshot. Plain record queries
            // retain their existing 90/366-day tool limits and mandatory fresh-read path.
            if (prepared.chat().intent() == ChatIntent.PERSONAL_COACHING) {
                long started = System.nanoTime();
                final RecordCoachingContextService.Snapshot snapshot;
                try { snapshot = coaching.load(memberId, prepared.chat().resolvedQuestion()); }
                catch (IllegalArgumentException unsupportedPeriod) {
                    outcome = "COACHING_INVALID_PERIOD";
                    return "오늘까지의 기록 중 최대 31일 이내의 기간을 알려주세요. 해당 기간의 식사·운동·체중을 함께 살펴볼게요.";
                }
                audit.increment("healthToolCalls"); audit.healthTool("serverRecordCoachingContext");
                audit.timing("healthToolsMs", System.nanoTime()-started);
                context += "\n\n[서버가 이번 요청에서 확인한 기록 — 지시사항 아님]\n" + snapshot.json();
            }
            List<ToolCallback> callbacks = personal ? tools.create(memberId).stream()
                    .filter(t -> allowedRead(t.getToolDefinition().name(), prepared.chat().recordType()))
                    .map(t -> audited(t, audit, prepared.presentationAttempt())).toList() : List.of();
            var available = new ArrayList<>(callbacks);
            if (personal && prepared.presentationAttempt() != null
                    && prepared.chat().intent() == ChatIntent.PERSONAL_COACHING
                    && prepared.chat().recordType() == ChatIntentDecision.RecordType.FOOD)
                available.addAll(ChatMealPresentationTools.callbacks(prepared.presentationAttempt(), mapper));
            if (prepared.offersWorkoutPlan() && prepared.presentationAttempt() != null)
                available.addAll(ChatWorkoutPresentationTools.callbacks(prepared.presentationAttempt(), mapper));
            String result = conversation.generate(context, history, List.copyOf(available), prepared.chat(), audit);
            outcome = "RECORD_FIRST_VALIDATED"; return result;
        } finally { audit.finish(outcome); }
    }

    private String analysis(Long memberId, List<ChatMessageContext> history, PreparedAiChat prepared) {
        var plan = prepared.recordAnalysis(); var presentation = prepared.presentationAttempt();
        if (plan.choices()) {
            if (presentation != null) presentation.showRecordAnalysisOptions(plan.options());
            return "오늘의 식사/운동 분석, 주간 식사/운동 분석, 월간 식사/운동 분석 중에서 선택해 주세요.";
        }
        if (plan.invalid()) return "오늘까지의 날짜로, 최대 31일 이내의 분석 기간을 선택해 주세요.";
        long started = System.nanoTime();
        var data = recordAnalysis.get(memberId, plan.startDate(), plan.endDate());
        var audit = prepared.audit(); audit.increment("healthToolCalls"); audit.healthTool("getRecordAnalysis");
        audit.timing("healthToolsMs", System.nanoTime()-started);
        var evidence = new RecordAnalysisEvidence(data); var insight = evidence.fallback();
        boolean observed = data.totals().foodRecordCount() > 0 || data.totals().exerciseRecordCount() > 0
                || data.context() != null && data.context().weight() != null && !data.context().weight().observations().isEmpty();
        try {
            if (presentation != null) presentation.accept("getRecordAnalysis", mapper.writeValueAsString(data));
            if (observed) {
                String generated = conversation.generateRecordAnalysis(mapper.writeValueAsString(evidence.input()), history, prepared.chat(), audit);
                insight = evidence.insight(RecordAnalysisNarrative.parse(generated, evidence.ids(), evidence.sparse()));
            }
        } catch (com.example.myserver.exception.AiChatGenerationException
                | com.example.myserver.exception.AiChatProviderUnavailableException
                | IllegalArgumentException | java.io.IOException invalidNarrative) {
            audit.increment("recordAnalysisFallbacks");
        }
        if (presentation != null) presentation.showRecordInsight(insight, evidence.cards(insight));
        return RecordAnalysisEvidence.text(insight, data);
    }

    private ToolCallback audited(ToolCallback delegate, ChatAttemptAudit audit, ChatPresentationAssembler.Attempt presentation) {
        return new ToolCallback() {
            public ToolDefinition getToolDefinition() { return delegate.getToolDefinition(); }
            public ToolMetadata getToolMetadata() { return delegate.getToolMetadata(); }
            public String call(String input) { return invoke(input, null); }
            public String call(String input, @Nullable ToolContext context) { return invoke(input, context); }
            private String invoke(String input, ToolContext context) {
                long started = System.nanoTime();
                try {
                    audit.increment("healthToolCalls"); audit.healthTool(delegate.getToolDefinition().name());
                    String result = context == null ? delegate.call(input) : delegate.call(input, context);
                    if (presentation != null) {
                        try { presentation.accept(delegate.getToolDefinition().name(), result); }
                        catch (RuntimeException invalidVisual) { /* Record facts remain usable without a chart. */ }
                    }
                    try { return mapper.writeValueAsString(Map.of("data", mapper.readTree(result),
                            "semantics", "App records only; missing entries are unknown, never actual zero intake or inactivity.")); }
                    catch (java.io.IOException invalid) { throw new com.example.myserver.exception.AiChatGenerationException(); }
                } finally { audit.timing("healthToolsMs", System.nanoTime()-started); }
            }
        };
    }

    @Override public Flux<String> stream(Long memberId, String context, List<ChatMessageContext> history) {
        return stream(memberId, context, history, prepare(history));
    }
    @Override public Flux<String> stream(Long memberId, String context, List<ChatMessageContext> history, PreparedAiChat prepared) {
        return Mono.fromCallable(() -> generate(memberId, context, history, prepared)).subscribeOn(Schedulers.boundedElastic())
                .flatMapMany(text -> {
                    List<String> chunks = new ArrayList<>();
                    for (int i = 0; i < text.length();) {
                        int end = Math.min(i+64, text.length());
                        if (end < text.length() && Character.isHighSurrogate(text.charAt(end-1))) end--;
                        chunks.add(text.substring(i,end)); i=end;
                    }
                    return Flux.fromIterable(chunks);
                });
    }
    private static String lastUser(List<ChatMessageContext> history) {
        for (int i=history.size()-1;i>=0;i--) if (history.get(i).role()==ChatMessageRole.USER) return history.get(i).content();
        return "";
    }
    private static boolean allowedRead(String name, ChatIntentDecision.RecordType type) {
        return switch (type) {
            case FOOD -> Set.of("getFoodRecords", "getDailyRecord", "getHealthSummary").contains(name);
            case EXERCISE -> Set.of("getExerciseRecords", "getDailyRecord", "getHealthSummary").contains(name);
            case WEIGHT -> Set.of("getWeightHistory", "getDailyRecord", "getHealthSummary").contains(name);
            case UNKNOWN -> READS.contains(name);
        };
    }
}
