package com.example.myserver.service.chatguard;

import com.example.myserver.knowledge.KnowledgeSearchIntent;
import com.example.myserver.service.ChatPresentationAssembler;
import java.text.Normalizer;
import java.util.regex.Pattern;

/** Request-local preparation performed after idempotency claim and before private Context/provider work. */
public record PreparedAiChat(ScopeDecision scope, KnowledgeSearchIntent intent, ChatAttemptAudit audit,
        ChatIntentDecision chat, ChatPresentationAssembler.Attempt presentationAttempt, RecordAnalysisPlanner.Plan recordAnalysis) {
    private static final Pattern HISTORY_REFERENCE = Pattern.compile(
            "(?:이번\\s*주|지난\\s*주|이번\\s*달|지난\\s*달|어제|그제|최근(?:\\s*\\d+\\s*일)?|yesterday|(?:this|last)\\s+(?:week|month)|\\d{4}[-/.]\\d{1,2}[-/.]\\d{1,2})"
                    + "[^\\n.!?]{0,24}(?:기록|이력|집계|records?|history)[^\\n.!?]{0,12}(?:참고|보고|기반|바탕|근거|based|using|consider)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern NON_TODAY = Pattern.compile(
            "내일|모레|글피|어제|그제|그저께|(?:지난|다음|이번)\\s*(?:주|달|월)|주말|(?:월|화|수|목|금|토|일)요일"
                    + "|\\d{4}[-/.]\\d{1,2}[-/.]\\d{1,2}|\\d+\\s*월\\s*\\d+\\s*일|\\d+\\s*일\\s*(?:뒤|후|전)"
                    + "|\\b(?:tomorrow|yesterday|weekend|monday|tuesday|wednesday|thursday|friday|saturday|sunday)\\b"
                    + "|\\b(?:next|last|this)\\s+(?:week|month)\\b",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    private static final Pattern TODAY = Pattern.compile("오늘|지금|\\b(?:today|now)\\b", Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    public PreparedAiChat(ScopeDecision scope, KnowledgeSearchIntent intent, ChatAttemptAudit audit,
            ChatIntentDecision chat) { this(scope, intent, audit, chat, null, null); }
    public PreparedAiChat(ScopeDecision scope, KnowledgeSearchIntent intent, ChatAttemptAudit audit,
            ChatIntentDecision chat, ChatPresentationAssembler.Attempt presentationAttempt) {
        this(scope, intent, audit, chat, presentationAttempt, null);
    }
    public PreparedAiChat withPresentation(ChatPresentationAssembler.Attempt attempt) {
        return new PreparedAiChat(scope, intent, audit, chat, attempt, recordAnalysis);
    }
    public boolean fixedResponse() { return scope.blocksChat() || chat.intent() == ChatIntent.GREETING
            || recordAnalysis != null && (recordAnalysis.choices() || recordAnalysis.invalid()); }
    public boolean skipsHealthContext() { return fixedResponse() || recordAnalysis != null || !chat.needsHealthTools(); }
    public boolean offersWorkoutPlan() {
        return !fixedResponse() && !chat.requiresKnowledge()
                && chat.recordType() == ChatIntentDecision.RecordType.EXERCISE
                && (chat.intent() == ChatIntent.PERSONAL_COACHING || chat.intent() == ChatIntent.CASUAL_COACHING)
                && workoutRequestIsToday(chat.resolvedQuestion());
    }

    /** Conservative daily-only capability gate, not a model-selected date. Historical record
     * references may inform TODAY, but future/past exercise plans never get a today's write action.
     * Explicit calendar dates stay text-only until a clock-bound date-selection UI exists. */
    static boolean workoutRequestIsToday(String question) {
        String normalized = Normalizer.normalize(question == null ? "" : question, Normalizer.Form.NFKC)
                .replaceAll("\\p{Cf}", "");
        String current = normalized.substring(normalized.lastIndexOf('\n') + 1);
        // A bounded continuation can deliberately change tomorrow's recommendation to today.
        if (TODAY.matcher(current).find() && !NON_TODAY.matcher(HISTORY_REFERENCE.matcher(current).replaceAll("")).find())
            normalized = current;
        return !NON_TODAY.matcher(HISTORY_REFERENCE.matcher(normalized).replaceAll("")).find();
    }

    /** Preserve the requested historical-reference read before selecting today's session. */
    static boolean workoutUsesHistoricalRecords(String question) {
        String normalized = Normalizer.normalize(question == null ? "" : question, Normalizer.Form.NFKC)
                .replaceAll("\\p{Cf}", "");
        return HISTORY_REFERENCE.matcher(normalized).find();
    }
}
