package com.example.myserver.service.places;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.net.http.HttpTimeoutException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeoutException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.web.reactive.function.client.WebClientResponseException;

import static com.example.myserver.service.places.DiningAiDiagnostics.Operation;
import static com.example.myserver.service.places.DiningAiDiagnostics.Reason;
import static org.assertj.core.api.Assertions.assertThat;

/** Local exception/logging fixtures only: no provider, account, location, DB or Spring context. */
class DiningAiDiagnosticsTest {
    private static final String BODY = "SECRET_PROVIDER_BODY_WITH_PRIVATE_RECORDS";
    private static final String TOKEN = "SECRET_BEARER_TOKEN_DO_NOT_LOG";
    private static final String GPS = "SECRET_GPS_37.123456_127.654321";
    private static final String PRIVATE_MESSAGE = BODY + " " + TOKEN + " " + GPS;

    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private Logger logger;
    private Level previousLevel;
    private boolean previousAdditivity;

    @BeforeEach void captureDiagnosticsOnly() {
        logger = (Logger) LoggerFactory.getLogger(DiningAiDiagnostics.class);
        previousLevel = logger.getLevel();
        previousAdditivity = logger.isAdditive();
        logger.setLevel(Level.ALL);
        logger.setAdditive(false);
        logs.setContext(logger.getLoggerContext());
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach void restoreLogger() {
        logger.detachAppender(logs);
        logs.stop();
        logger.setLevel(previousLevel);
        logger.setAdditive(previousAdditivity);
    }

    @Test void typedFailureRetainsItsReasonButCreatingAndClassifyingItDoNotLogItsMessage() {
        for (Reason reason : Reason.values()) {
            var failure = DiningAiDiagnostics.failure(PRIVATE_MESSAGE, reason);
            assertThat(failure).isInstanceOf(IllegalStateException.class);
            assertThat(failure.reason).isSameAs(reason);
            assertThat(failure.getMessage()).isEqualTo(PRIVATE_MESSAGE);
            assertThat(DiningAiDiagnostics.reason(failure)).isSameAs(reason);
            assertThat(DiningAiDiagnostics.reason(new CompletionException(PRIVATE_MESSAGE, failure))).isSameAs(reason);
        }
        assertThat(logs.list).isEmpty();
    }

    @Test void timeoutAndInterruptedTypesAreRecognizedThroughWrapperExceptionsWithoutLogging() {
        for (Throwable failure : new Throwable[] {
                new TimeoutException(PRIVATE_MESSAGE), new HttpTimeoutException(PRIVATE_MESSAGE)}) {
            assertThat(DiningAiDiagnostics.reason(failure)).isEqualTo(Reason.TIMEOUT);
            Throwable nested = new CompletionException(PRIVATE_MESSAGE,
                    new ExecutionException(PRIVATE_MESSAGE, new IllegalStateException(PRIVATE_MESSAGE, failure)));
            assertThat(DiningAiDiagnostics.reason(nested)).isEqualTo(Reason.TIMEOUT);
        }
        assertThat(DiningAiDiagnostics.reason(new InterruptedException(PRIVATE_MESSAGE))).isEqualTo(Reason.INTERRUPTED);
        assertThat(DiningAiDiagnostics.reason(new CompletionException(PRIVATE_MESSAGE,
                new InterruptedException(PRIVATE_MESSAGE)))).isEqualTo(Reason.INTERRUPTED);
        assertThat(logs.list).isEmpty();
    }

    @Test void webClientHttpErrorsAreClassifiedWithoutReadingOrLoggingResponseMessagesAndBodies() {
        var response = response(429);
        assertThat(DiningAiDiagnostics.reason(response)).isEqualTo(Reason.HTTP_ERROR);
        assertThat(DiningAiDiagnostics.reason(new CompletionException(PRIVATE_MESSAGE,
                new ExecutionException(PRIVATE_MESSAGE, response)))).isEqualTo(Reason.HTTP_ERROR);
        assertThat(logs.list).isEmpty();

        var noResponseTextAccess = new WebClientResponseException(PRIVATE_MESSAGE, 429, PRIVATE_MESSAGE,
                new HttpHeaders(), BODY.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8) {
            @Override public String getMessage() { throw new AssertionError("HTTP exception text must not be inspected"); }
            @Override public String getResponseBodyAsString() { throw new AssertionError("HTTP response body must not be inspected"); }
            @Override public String getResponseBodyAsString(Charset charset) { throw new AssertionError("HTTP response body must not be decoded"); }
            @Override public String toString() { throw new AssertionError("HTTP exception must not be formatted"); }
        };
        assertThat(DiningAiDiagnostics.reason(noResponseTextAccess)).isEqualTo(Reason.HTTP_ERROR);
        assertThat(logs.list).isEmpty();

        var noTextAccess = new IllegalStateException() {
            @Override public String getMessage() { throw new AssertionError("Exception text must not be inspected"); }
            @Override public String getLocalizedMessage() { throw new AssertionError("Localized text must not be inspected"); }
            @Override public String toString() { throw new AssertionError("Exception must not be formatted"); }
        };
        assertThat(DiningAiDiagnostics.reason(noTextAccess)).isEqualTo(Reason.PROVIDER_ERROR);
        assertThat(logs.list).isEmpty();
    }

    @Test void unknownFailuresNullAndCyclicCauseChainsFallBackWithoutLoggingOrUnboundedTraversal() {
        assertThat(DiningAiDiagnostics.reason(null)).isEqualTo(Reason.PROVIDER_ERROR);
        assertThat(DiningAiDiagnostics.reason(new IllegalArgumentException(PRIVATE_MESSAGE))).isEqualTo(Reason.PROVIDER_ERROR);
        var cyclic = new IllegalStateException(PRIVATE_MESSAGE) {
            @Override public synchronized Throwable getCause() { return this; }
        };
        assertThat(DiningAiDiagnostics.reason(cyclic)).isEqualTo(Reason.PROVIDER_ERROR);
        Throwable tooDeep = new TimeoutException(PRIVATE_MESSAGE);
        for (int depth = 0; depth < 8; depth++) tooDeep = new IllegalStateException(PRIVATE_MESSAGE, tooDeep);
        assertThat(DiningAiDiagnostics.reason(tooDeep)).isEqualTo(Reason.PROVIDER_ERROR);
        assertThat(logs.list).isEmpty();
    }

    @Test void safeFailureReasonTakesPrecedenceOverItsUnderlyingExceptionType() {
        var failure = DiningAiDiagnostics.failure(PRIVATE_MESSAGE, Reason.VALIDATION);
        failure.initCause(new HttpTimeoutException(PRIVATE_MESSAGE));
        assertThat(DiningAiDiagnostics.reason(failure)).isEqualTo(Reason.VALIDATION);
        assertThat(logs.list).isEmpty();
    }

    @Test void granularValidationFailureReasonSurvivesWrappersWithoutLoggingOrInspectingItsPrivateCause() {
        for (Reason reason : Reason.values()) {
            var failure = DiningAiDiagnostics.validation(reason);
            failure.initCause(new IllegalStateException(PRIVATE_MESSAGE, new HttpTimeoutException(PRIVATE_MESSAGE)));
            assertThat(failure).isInstanceOf(IllegalArgumentException.class);
            assertThat(failure.reason).isSameAs(reason);
            assertThat(failure.getMessage()).isEqualTo("Unverified menu comparison");
            assertThat(DiningAiDiagnostics.reason(failure)).isSameAs(reason);
            assertThat(DiningAiDiagnostics.reason(new CompletionException(PRIVATE_MESSAGE,
                    new ExecutionException(PRIVATE_MESSAGE, failure)))).isSameAs(reason);
        }
        assertThat(logs.list).isEmpty();

        var invalid = DiningAiDiagnostics.validation(Reason.EVIDENCE_REFERENCE);
        invalid.initCause(new IllegalStateException(PRIVATE_MESSAGE));
        DiningAiDiagnostics.record(Operation.AUTOMATIC_MENU, DiningAiDiagnostics.reason(invalid));
        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage).containsExactly(
                "Dining AI unavailable: operation=AUTOMATIC_MENU, reason=EVIDENCE_REFERENCE");
        assertPrivateDataAbsent();
    }

    @Test void recordingUsesOnlyClosedOperationAndReasonEnumsWithNoThrowableOrExtraArguments() throws Exception {
        for (Operation operation : Operation.values()) for (Reason reason : Reason.values()) {
            DiningAiDiagnostics.record(operation, reason);
            ILoggingEvent event = logs.list.get(logs.list.size() - 1);
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getMessage()).isEqualTo("Dining AI unavailable: operation={}, reason={}");
            assertThat(event.getFormattedMessage()).isEqualTo("Dining AI unavailable: operation=" + operation + ", reason=" + reason);
            assertThat(event.getArgumentArray()).containsExactly(operation, reason);
            assertThat(event.getThrowableProxy()).isNull();
        }
        assertThat(logs.list).hasSize(Operation.values().length * Reason.values().length);
        assertThat(DiningAiDiagnostics.class.getDeclaredMethod("record", Operation.class, Reason.class).getParameterTypes())
                .containsExactly(Operation.class, Reason.class);
        assertPrivateDataAbsent();
    }

    @Test void onlyHttpErrorRangeIsRecordedAsOnePrimitiveNumberAndNonErrorStatusesAreIgnored() throws Exception {
        for (int status : new int[] {Integer.MIN_VALUE, -1, 0, 100, 200, 299, 302, 399, 600, 999, Integer.MAX_VALUE})
            DiningAiDiagnostics.httpStatus(status);
        assertThat(logs.list).isEmpty();
        for (int status = 400; status <= 599; status++) {
            DiningAiDiagnostics.httpStatus(status);
            ILoggingEvent event = logs.list.get(logs.list.size() - 1);
            assertThat(event.getLevel()).isEqualTo(Level.WARN);
            assertThat(event.getMessage()).isEqualTo("Dining AI transport HTTP status={}");
            assertThat(event.getFormattedMessage()).isEqualTo("Dining AI transport HTTP status=" + status);
            assertThat(event.getArgumentArray()).containsExactly(status);
            assertThat(event.getArgumentArray()[0]).isInstanceOf(Integer.class);
            assertThat(event.getThrowableProxy()).isNull();
        }
        assertThat(logs.list).hasSize(200);
        assertThat(DiningAiDiagnostics.class.getDeclaredMethod("httpStatus", int.class).getParameterTypes()).containsExactly(int.class);
        assertPrivateDataAbsent();
    }

    @Test void arbitraryExceptionBodyTokenGpsAndHeadersNeverReachDiagnosticLogsWhenFailureIsRecorded() {
        var response = response(503);
        var nested = new IllegalStateException(PRIVATE_MESSAGE, new CompletionException(PRIVATE_MESSAGE, response));
        DiningAiDiagnostics.record(Operation.AUTOMATIC_MENU, DiningAiDiagnostics.reason(nested));
        DiningAiDiagnostics.httpStatus(response.getStatusCode().value());

        assertThat(logs.list).extracting(ILoggingEvent::getFormattedMessage).containsExactly(
                "Dining AI unavailable: operation=AUTOMATIC_MENU, reason=HTTP_ERROR",
                "Dining AI transport HTTP status=503");
        assertThat(logs.list).allSatisfy(event -> {
            assertThat(event.getThrowableProxy()).isNull();
            assertThat(event.getArgumentArray()).allMatch(value -> value instanceof Operation || value instanceof Reason || value instanceof Integer);
        });
        assertPrivateDataAbsent();
    }

    private static WebClientResponseException response(int status) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("Authorization", "Bearer " + TOKEN);
        headers.set("X-Private-Location", GPS);
        return WebClientResponseException.create(status, PRIVATE_MESSAGE, headers,
                BODY.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
    }

    private void assertPrivateDataAbsent() {
        for (ILoggingEvent event : logs.list) {
            String rendered = event.getMessage() + " " + event.getFormattedMessage() + " " + Arrays.toString(event.getArgumentArray());
            assertThat(rendered).doesNotContain(BODY, TOKEN, GPS, "Bearer", "Authorization", "X-Private-Location",
                    "WebClientResponseException", "IllegalStateException", "CompletionException", "ExecutionException", "java.", " at ");
            assertThat(event.getThrowableProxy()).isNull();
        }
    }
}
