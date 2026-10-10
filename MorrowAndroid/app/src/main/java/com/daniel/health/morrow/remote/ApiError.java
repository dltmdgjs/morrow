package com.daniel.health.morrow.remote;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import retrofit2.Response;

/** Safe UI-facing failure; never contains credentials, request bodies or stack traces. */
public final class ApiError {
    public static final String EXERCISE_WEIGHT_REQUIRED = "EXERCISE_WEIGHT_REQUIRED";
    public final int status;
    public final String code;
    public final String message;
    public final boolean retryable;
    public final JsonObject userMessage;
    public final Map<String, String> fieldErrors;

    public ApiError(int status, String code, String message) {
        this(status, code, message, false, null, Collections.emptyMap());
    }

    private ApiError(int status, String code, String message, boolean retryable,
                     JsonObject userMessage, Map<String, String> errors) {
        this.status = status;
        this.code = code;
        this.message = message;
        this.retryable = retryable;
        this.userMessage = userMessage;
        this.fieldErrors = Collections.unmodifiableMap(new LinkedHashMap<>(errors));
    }

    public boolean isUnauthorized() { return status == 401 || "SESSION_CHANGED".equals(code); }
    public boolean isExerciseWeightRequired() { return status == 422 && EXERCISE_WEIGHT_REQUIRED.equals(code); }
    public boolean isGoogleLinkRequired() { return status == 409 && "GOOGLE_ACCOUNT_LINK_REQUIRED".equals(code); }
    public boolean isGoogleLinkPasswordInvalid() { return status == 422 && "GOOGLE_LINK_PASSWORD_INVALID".equals(code); }
    public boolean isGoogleRestartRequired() {
        return status == 401 && ("GOOGLE_CHALLENGE_INVALID".equals(code) || "GOOGLE_TOKEN_INVALID".equals(code));
    }

    static ApiError from(Response<?> response) {
        SessionTransport.FailureHint hint = response.raw().request().tag(SessionTransport.FailureHint.class);
        if (hint != null && hint.error != null) {
            if (response.errorBody() != null) response.errorBody().close();
            return hint.error;
        }
        String message = response.code() == 401 ? "로그인이 만료되었어요. 다시 로그인해 주세요."
                : response.code() >= 500 ? "서버가 응답하지 못했어요. 잠시 뒤 다시 시도해 주세요."
                : "요청을 처리하지 못했어요. 입력 내용을 확인해 주세요.";
        try {
            if (response.errorBody() == null) return new ApiError(response.code(), "HTTP_ERROR", message);
            String content = response.errorBody().string();
            if (content.length() > 65536) return new ApiError(response.code(), "HTTP_ERROR", message);
            JsonObject body = JsonParser.parseString(content).getAsJsonObject();
            if (body.has("message") && body.get("message").isJsonPrimitive()) {
                String serverMessage = body.get("message").getAsString();
                if (!serverMessage.trim().isEmpty() && serverMessage.length() <= 1000) message = serverMessage;
            }
            Map<String, String> fields = new LinkedHashMap<>();
            if (body.has("errors") && body.get("errors").isJsonObject()) {
                for (Map.Entry<String, JsonElement> field : body.getAsJsonObject("errors").entrySet()) {
                    if (field.getValue().isJsonPrimitive()) fields.put(field.getKey(), field.getValue().getAsString());
                }
            }
            JsonObject userMessage = body.has("userMessage") && body.get("userMessage").isJsonObject()
                    ? body.getAsJsonObject("userMessage").deepCopy() : null;
            boolean retryable = body.has("retryable") && body.get("retryable").isJsonPrimitive()
                    && body.get("retryable").getAsBoolean();
            // Recovery actions require both an exact known code and its expected HTTP status.
            String code = "HTTP_ERROR";
            if (body.has("code") && body.get("code").isJsonPrimitive()
                    && body.getAsJsonPrimitive("code").isString()) {
                String candidate = body.get("code").getAsString();
                if (knownCode(response.code(), candidate)) code = candidate;
            }
            return new ApiError(response.code(), code, message, retryable, userMessage, fields);
        } catch (Exception ignored) {
            return new ApiError(response.code(), "HTTP_ERROR", message);
        } finally {
            if (response.errorBody() != null) response.errorBody().close();
        }
    }

    private static boolean knownCode(int status, String code) {
        return status == 422 && (EXERCISE_WEIGHT_REQUIRED.equals(code) || "GOOGLE_LINK_PASSWORD_INVALID".equals(code))
                || status == 409 && ("GOOGLE_ACCOUNT_LINK_REQUIRED".equals(code) || "GOOGLE_ACCOUNT_CONFLICT".equals(code))
                || status == 401 && ("GOOGLE_CHALLENGE_INVALID".equals(code) || "GOOGLE_TOKEN_INVALID".equals(code))
                || status == 503 && "GOOGLE_LOGIN_UNAVAILABLE".equals(code);
    }

    static ApiError network(boolean cancelled) {
        return new ApiError(0, cancelled ? "CANCELLED" : "NETWORK_ERROR", cancelled
                ? "요청을 취소했어요." : "서버에 연결하지 못했어요. 연결과 서버 주소를 확인해 주세요.");
    }

    static ApiError unauthorized() {
        return new ApiError(401, "AUTH_REQUIRED", "로그인이 필요해요. 다시 로그인해 주세요.");
    }

    static ApiError changed() {
        return new ApiError(401, "SESSION_CHANGED", "로그인 상태가 변경되어 이전 요청을 표시하지 않았어요.");
    }
}
