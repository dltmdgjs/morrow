package com.example.myserver.service.places;

import java.net.http.HttpTimeoutException;
import java.util.concurrent.TimeoutException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.web.reactive.function.client.WebClientResponseException;

/** Closed diagnostic vocabulary only. Never logs exceptions, messages, bodies, keys or health data. */
final class DiningAiDiagnostics {
    private static final Logger LOG = LoggerFactory.getLogger(DiningAiDiagnostics.class);
    enum Operation { MEAL_GUIDANCE, MENU_COMPARISON, AUTOMATIC_MENU, TRANSPORT }
    enum Reason { NO_PROVIDER, INVALID_INPUT, INPUT_LIMIT, OUTPUT_LIMIT, INVALID_STREAM, REFUSAL, INCOMPLETE,
        TIMEOUT, INTERRUPTED, HTTP_ERROR, TRANSPORT_ERROR, PROVIDER_ERROR, VALIDATION, BUSY,
        SELECTION_COUNT, OPTION_REFERENCE, EVIDENCE_COUNT, EVIDENCE_REFERENCE, QUALITATIVE_EVIDENCE,
        FOCUS_REQUIREMENT, NUTRITION_REQUIRED, RECORD_CONTEXT_REQUIRED, UNSUPPORTED_FOCUS,
        RESPONSE_FORMAT, RESPONSE_SHAPE, RATIONALE_REFERENCE, RATIONALE_EVIDENCE,
        RATIONALE_FOCUS, RATIONALE_REQUIRED, EXPLANATION_LIMIT }
    private DiningAiDiagnostics() { }

    static Failure failure(String publicMessage, Reason reason) { return new Failure(publicMessage, reason); }
    static Reason reason(Throwable failure) {
        // Inspect types only, never provider-controlled exception text or response content.
        for (int depth = 0; failure != null && depth < 8; depth++, failure = failure.getCause()) {
            if (failure instanceof Failure safe) return safe.reason;
            if (failure instanceof ValidationFailure safe) return safe.reason;
            if (failure instanceof TimeoutException || failure instanceof HttpTimeoutException) return Reason.TIMEOUT;
            if (failure instanceof InterruptedException) return Reason.INTERRUPTED;
            if (failure instanceof WebClientResponseException) return Reason.HTTP_ERROR;
        }
        return Reason.PROVIDER_ERROR;
    }
    static void record(Operation operation, Reason reason) {
        LOG.warn("Dining AI unavailable: operation={}, reason={}", operation, reason);
    }
    static void httpStatus(int status) {
        if (status >= 400 && status <= 599)
            LOG.warn("Dining AI transport HTTP status={}", status);
    }
    static final class Failure extends IllegalStateException {
        final Reason reason;
        private Failure(String message, Reason reason) { super(message); this.reason = reason; }
    }
    static ValidationFailure validation(Reason reason) { return new ValidationFailure(reason); }
    static final class ValidationFailure extends IllegalArgumentException {
        final Reason reason;
        private ValidationFailure(Reason reason) { super("Unverified menu comparison"); this.reason = reason; }
    }
}
