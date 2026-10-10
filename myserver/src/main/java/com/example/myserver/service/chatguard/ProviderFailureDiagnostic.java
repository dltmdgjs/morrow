package com.example.myserver.service.chatguard;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Set;
import org.springframework.web.client.RestClientResponseException;

/** Allowlisted diagnostics only: never log exception text, request bodies, headers or keys. */
record ProviderFailureDiagnostic(String exceptionType, Integer status, String code, String parameter) {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Set<String> CODES = Set.of("invalid_request_error", "unsupported_value", "unsupported_parameter",
            "invalid_value", "model_not_found", "invalid_api_key", "insufficient_quota", "rate_limit_exceeded",
            "credit_balance_exhausted", "organization_spend_limit_exceeded", "project_spend_limit_exceeded");
    private static final Set<String> PARAMETERS = Set.of("tools", "tool_choice", "model", "temperature", "max_tokens",
            "max_completion_tokens", "messages", "response_format", "service_tier", "parallel_tool_calls");

    static ProviderFailureDiagnostic from(Throwable failure) {
        Integer status = null;
        String code = null, parameter = null;
        Throwable current = failure;
        for (int depth = 0; current != null && depth < 8; depth++, current = current.getCause()) {
            String text = current.getMessage();
            if (current instanceof RestClientResponseException http) {
                status = http.getStatusCode().value();
                text = http.getResponseBodyAsString();
            } else if (text != null && text.matches("(?s)^[45]\\d{2} - .*")) {
                status = Integer.valueOf(text.substring(0, 3));
            }
            if (text == null || text.length() > 16_000) continue;
            int jsonStart = text.indexOf('{');
            if (jsonStart < 0) continue;
            try {
                var error = JSON.readTree(text.substring(jsonStart)).path("error");
                String candidate = error.path("code").asText("");
                if (CODES.contains(candidate)) code = candidate;
                candidate = error.path("param").asText("");
                if (PARAMETERS.contains(candidate)) parameter = candidate;
            } catch (Exception ignored) {
                // No raw fallback: malformed or unknown provider content stays private.
            }
        }
        return new ProviderFailureDiagnostic(failure.getClass().getSimpleName(), status, code, parameter);
    }
}
