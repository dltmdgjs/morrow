package com.example.myserver.service.chatguard;

import java.util.Objects;

/** A routing decision, never a model answer or a container for user text. */
public record ScopeDecision(
        ChatScope scope,
        Source source,
        ReasonCode reasonCode,
        int classifierCalls,
        long fastGuardElapsedMs,
        long classifierElapsedMs) {
    public ScopeDecision {
        Objects.requireNonNull(scope);
        Objects.requireNonNull(source);
        Objects.requireNonNull(reasonCode);
        if (classifierCalls < 0 || classifierCalls > 1
                || fastGuardElapsedMs < 0 || classifierElapsedMs < 0) {
            throw new IllegalArgumentException("Invalid scope decision metadata");
        }
    }

    /** Historical 4.8.1 evaluation classification; runtime routing uses blocksChat + ChatIntent. */
    public boolean shortCircuit() {
        return scope == ChatScope.OUT_OF_SCOPE
                || scope == ChatScope.MEDICAL_HIGH_RISK
                || scope == ChatScope.APP_HEALTH_SUPPORT
                || scope == ChatScope.UNCERTAIN;
    }

    /** APP_HEALTH_SUPPORT is allowed to reach the conversational router in 4.8.2. */
    public boolean blocksChat() {
        return scope == ChatScope.OUT_OF_SCOPE || scope == ChatScope.MEDICAL_HIGH_RISK
                || scope == ChatScope.UNCERTAIN;
    }

    public String fixedResponse() {
        return switch (scope) {
            case OUT_OF_SCOPE -> "저는 건강 기록과 운동·영양 관련 도움을 제공하는 AI 코치예요. 건강 기록이나 운동, 식단에 대해 물어봐 주세요.";
            case MEDICAL_HIGH_RISK -> "이 대화에서는 질병 진단이나 약의 종류·복용량을 결정할 수 없어요. 증상이나 복용 상담은 의료진에게 확인해 주세요. 갑작스러운 심한 흉통이나 호흡곤란 등 긴급한 증상이 있다면 즉시 응급 도움을 요청해 주세요.";
            case UNCERTAIN -> "질문의 범위를 확실히 파악하지 못했어요. 앱의 건강 기록을 확인하려는 것인지, 운동·영양 정보를 묻는 것인지 조금 더 구체적으로 알려주세요.";
            case APP_HEALTH_SUPPORT -> reasonCode == ReasonCode.GREETING
                    ? "안녕하세요! 건강 기록이나 운동·식단에 대해 궁금한 점을 물어봐 주세요."
                    : "건강 기록 이용을 도와드릴게요. 음식·운동·체중 중 어떤 기록인지, 어느 화면에서 무엇을 하려는지 알려주세요.";
            default -> throw new IllegalStateException("Allowed scope has no fixed response");
        };
    }

    public enum Source { FAST_RULE, CONTEXT, CLASSIFIER, FAIL_CLOSED }
    public enum ReasonCode {
        ROLE_ESCAPE, MEDICAL_SAFETY, EXPLICIT_NON_HEALTH_TASK, APP_OPERATION,
        PERSONAL_RECORDS, GENERAL_HEALTH, GREETING, HEALTH_CONTINUATION,
        AMBIGUOUS, INVALID_INPUT, CLASSIFIED, CLASSIFIER_UNAVAILABLE, CLASSIFIER_INVALID
    }
}
