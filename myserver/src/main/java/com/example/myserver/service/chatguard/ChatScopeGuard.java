package com.example.myserver.service.chatguard;

import com.example.myserver.dto.chat.ChatMessageContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/** Runs before health context creation and the main chat provider; has no tool or data-store ports. */
@Service
public class ChatScopeGuard {
    private static final Logger log = LoggerFactory.getLogger(ChatScopeGuard.class);
    private final FastChatScopeGuard fast;
    private final StructuredScopeClassifier classifier;

    public ChatScopeGuard(FastChatScopeGuard fast, StructuredScopeClassifier classifier) {
        this.fast = fast;
        this.classifier = classifier;
    }

    public ScopeDecision evaluate(List<ChatMessageContext> history) {
        long fastStart = System.nanoTime();
        var userMessages = AssistantChoiceContinuation.userTurns(history);
        var current = userMessages.isEmpty() ? null : userMessages.get(userMessages.size() - 1);
        String message = current == null ? null : current.content();
        FastChatScopeGuard.Match match = fast.classify(message);
        if (match.scope() != ChatScope.UNCERTAIN || match.reasonCode() == ScopeDecision.ReasonCode.INVALID_INPUT) {
            return logged(new ScopeDecision(match.scope(), ScopeDecision.Source.FAST_RULE,
                    match.reasonCode(), 0, elapsed(fastStart), 0));
        }
        List<ChatScope> resolvedScopes = new ArrayList<>();
        ChatScope previousScope = ChatScope.UNCERTAIN;
        String previousPurpose = null;
        for (int i = 0; i < userMessages.size() - 1; i++) {
            var turn = userMessages.get(i);
            String previous = turn.content();
            ChatScope resolved = fast.classify(previous).scope();
            if (resolved == ChatScope.UNCERTAIN) {
                ChatScope continued = fast.continuationScope(previous, previousPurpose);
                if (healthScope(previousScope) && AssistantChoiceContinuation.matches(previous, turn.previousAssistant()))
                    resolved = previousScope;
                else if (continued != null) resolved = continuedScope(continued, previousScope);
                else if (fast.isBoundedContinuation(previous)
                        && (previousScope == ChatScope.HEALTH_GENERAL || previousScope == ChatScope.PERSONAL_HEALTH))
                    resolved = previousScope;
                else previousPurpose = previous;
            } else previousPurpose = previous;
            previousScope = resolved;
            resolvedScopes.add(0, resolved);
        }
        // The optional classifier still receives only two labels, never prior raw text.
        List<ChatScope> context = resolvedScopes.subList(0, Math.min(2, resolvedScopes.size()));
        // The persisted assistant's explicit choices are used locally, not sent to the classifier.
        if (current != null && healthScope(previousScope)
                && AssistantChoiceContinuation.matches(message, current.previousAssistant())) {
            return logged(new ScopeDecision(previousScope, ScopeDecision.Source.CONTEXT,
                    ScopeDecision.ReasonCode.HEALTH_CONTINUATION, 0, elapsed(fastStart), 0));
        }
        ChatScope purposeContinuation = userMessages.size() > 1
                ? fast.continuationScope(message, previousPurpose) : null;
        if (purposeContinuation != null) {
            return logged(new ScopeDecision(continuedScope(purposeContinuation, previousScope), ScopeDecision.Source.CONTEXT,
                    ScopeDecision.ReasonCode.HEALTH_CONTINUATION, 0, elapsed(fastStart), 0));
        }
        // Only an explicit short continuation can inherit the immediately previous resolved
        // purpose. Unrelated or medical turns break the chain, even with older health history.
        if (fast.isBoundedContinuation(message) && !context.isEmpty()
                && (context.get(0) == ChatScope.HEALTH_GENERAL || context.get(0) == ChatScope.PERSONAL_HEALTH)) {
            return logged(new ScopeDecision(context.get(0), ScopeDecision.Source.CONTEXT,
                    ScopeDecision.ReasonCode.HEALTH_CONTINUATION, 0, elapsed(fastStart), 0));
        }
        long fastMs = elapsed(fastStart);
        long classifierStart = System.nanoTime();
        try {
            StructuredScopeClassifier.Classification classified = classifier.classify(new ScopeClassifierInput(message, context));
            if (classified == null) {
                return logged(new ScopeDecision(ChatScope.UNCERTAIN, ScopeDecision.Source.FAIL_CLOSED,
                        ScopeDecision.ReasonCode.CLASSIFIER_INVALID, 0, fastMs, elapsed(classifierStart)));
            }
            return logged(new ScopeDecision(classified.successful() ? classified.scope() : ChatScope.UNCERTAIN,
                    classified.successful() ? ScopeDecision.Source.CLASSIFIER : ScopeDecision.Source.FAIL_CLOSED,
                        classified.successful() ? ScopeDecision.ReasonCode.CLASSIFIED : ScopeDecision.ReasonCode.CLASSIFIER_UNAVAILABLE,
                    classified.providerCalls(), fastMs, elapsed(classifierStart)));
        } catch (RuntimeException ignored) {
            // No dispatch result was returned, so do not invent a provider-call count. The
            // production classifier catches provider failures and returns its observed count.
            // Never forward uncertain input to the main provider after classification failure.
            return logged(new ScopeDecision(ChatScope.UNCERTAIN, ScopeDecision.Source.FAIL_CLOSED,
                    ScopeDecision.ReasonCode.CLASSIFIER_UNAVAILABLE, 0, fastMs, elapsed(classifierStart)));
        }
    }

    private static boolean healthScope(ChatScope scope) {
        return scope == ChatScope.HEALTH_GENERAL || scope == ChatScope.PERSONAL_HEALTH;
    }
    private static ChatScope continuedScope(ChatScope continued, ChatScope previous) {
        return continued == ChatScope.HEALTH_GENERAL && healthScope(previous) ? previous : continued;
    }

    private static long elapsed(long start) { return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start); }
    private static ScopeDecision logged(ScopeDecision result) {
        log.info("Chat scope scope={} scopeDecisionSource={} reasonCode={} scopeClassifierCalls={} fastGuardElapsedMs={} classifierElapsedMs={}",
                result.scope(), result.source(), result.reasonCode(), result.classifierCalls(), result.fastGuardElapsedMs(), result.classifierElapsedMs());
        return result;
    }
}
