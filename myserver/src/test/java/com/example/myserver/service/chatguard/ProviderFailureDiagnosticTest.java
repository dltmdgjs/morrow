package com.example.myserver.service.chatguard;

import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpHeaders;
import org.springframework.web.client.RestClientResponseException;
import static org.assertj.core.api.Assertions.*;

/** Synthetic bounded provider errors only; no credentials, SDK calls or external provider access. */
class ProviderFailureDiagnosticTest {
    @Test void httpFailureRetainsOnlyStatusAndAllowlistedCodeParameterAcrossCauseChain() {
        var http = http(400, "{\"error\":{\"code\":\"unsupported_parameter\",\"param\":\"tool_choice\","
                + "\"message\":\"PRIVATE_HEALTH_FACT PRIVATE_KEY\",\"request\":\"PRIVATE_REQUEST\","
                + "\"extra\":{\"key\":\"PRIVATE_HEADER\"}}}");
        var value = ProviderFailureDiagnostic.from(new IllegalStateException("PRIVATE_EXCEPTION_TEXT", http));
        assertThat(value.exceptionType()).isEqualTo("IllegalStateException");
        assertThat(value.status()).isEqualTo(400);
        assertThat(value.code()).isEqualTo("unsupported_parameter");
        assertThat(value.parameter()).isEqualTo("tool_choice");
        assertNoPrivateContent(value);
    }

    @Test void springAiStatusPrefixedErrorMessageIsParsedWithoutReturningOriginalText() {
        var value = ProviderFailureDiagnostic.from(new IllegalStateException(
                "429 - {\"error\":{\"code\":\"rate_limit_exceeded\",\"param\":\"model\",\"message\":\"PRIVATE_KEY\"}}"));
        assertThat(value.status()).isEqualTo(429);
        assertThat(value.code()).isEqualTo("rate_limit_exceeded");
        assertThat(value.parameter()).isEqualTo("model");
        assertNoPrivateContent(value);
    }

    @Test void unknownCodeParameterAndArbitraryProviderFieldsAreDiscarded() {
        var value = ProviderFailureDiagnostic.from(http(400, "{\"error\":{\"code\":\"PRIVATE_CUSTOM_CODE\","
                + "\"param\":\"PRIVATE_MEMBER_ID\",\"type\":\"PRIVATE_TYPE\",\"message\":\"PRIVATE_KEY\"}}"));
        assertThat(value.status()).isEqualTo(400);
        assertThat(value.code()).isNull();
        assertThat(value.parameter()).isNull();
        assertNoPrivateContent(value);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PRIVATE_PLAIN_TEXT_KEY", "{malformed PRIVATE_KEY", "{\"error\":null}",
            "{\"notError\":{\"code\":\"unsupported_parameter\",\"param\":\"tool_choice\",\"key\":\"PRIVATE_KEY\"}}",
            "{\"error\":{\"code\":{\"key\":\"PRIVATE_KEY\"},\"param\":[\"PRIVATE_KEY\"]}}"})
    void malformedOrWrongShapeBodyNeverFallsBackToProviderText(String body) {
        var value = ProviderFailureDiagnostic.from(http(503, body));
        assertThat(value.status()).isEqualTo(503);
        assertThat(value.code()).isNull();
        assertThat(value.parameter()).isNull();
        assertNoPrivateContent(value);
    }

    @Test void oversizedBodyRetainsSafeHttpStatusButDoesNotParseEvenKnownFields() {
        String body = "{\"error\":{\"code\":\"unsupported_parameter\",\"param\":\"messages\",\"message\":\""
                + "PRIVATE_KEY".repeat(2000) + "\"}}";
        assertThat(body.length()).isGreaterThan(16_000);
        var value = ProviderFailureDiagnostic.from(http(400, body));
        assertThat(value.status()).isEqualTo(400);
        assertThat(value.code()).isNull();
        assertThat(value.parameter()).isNull();
        assertNoPrivateContent(value);
    }

    @Test void boundedCauseWalkDoesNotInspectNinthException() {
        Throwable nested = http(400, "{\"error\":{\"code\":\"unsupported_parameter\",\"param\":\"tools\"}}");
        for (int depth = 0; depth < 8; depth++) nested = new IllegalStateException("PRIVATE_WRAPPER", nested);
        var value = ProviderFailureDiagnostic.from(nested);
        assertThat(value.exceptionType()).isEqualTo("IllegalStateException");
        assertThat(value.status()).isNull();
        assertThat(value.code()).isNull();
        assertThat(value.parameter()).isNull();
        assertNoPrivateContent(value);
    }

    @Test void plainExceptionAndUntrustedStatusLookalikeDoNotExposeTextOrInventHttpStatus() {
        for (String message : List.of("PRIVATE_KEY 400 {\"error\":{}}", "200 - PRIVATE_RECORD_FACT", "PRIVATE_TIMEOUT")) {
            var value = ProviderFailureDiagnostic.from(new IllegalArgumentException(message));
            assertThat(value.exceptionType()).isEqualTo("IllegalArgumentException");
            assertThat(value.status()).isNull();
            assertThat(value.code()).isNull();
            assertThat(value.parameter()).isNull();
            assertNoPrivateContent(value);
        }
    }

    private static RestClientResponseException http(int status, String body) {
        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Private-Header", "PRIVATE_HEADER_KEY");
        return new RestClientResponseException("PRIVATE_HTTP_EXCEPTION_MESSAGE", status, "PRIVATE_STATUS_TEXT",
                headers, body.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8);
    }

    private static void assertNoPrivateContent(ProviderFailureDiagnostic value) {
        assertThat(value.toString()).doesNotContain("PRIVATE_", "message=", "request=", "header=", "key=");
    }
}
