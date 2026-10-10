package com.daniel.health.morrow.remote;

import okhttp3.MediaType;
import okhttp3.ResponseBody;
import org.junit.Test;
import retrofit2.Response;
import static org.junit.Assert.*;

public final class GoogleAuthErrorTest {
    @Test public void onlyExactGoogleCodeAndHttpStatusEnableRecovery() {
        assertTrue(error(409, "GOOGLE_ACCOUNT_LINK_REQUIRED").isGoogleLinkRequired());
        assertTrue(error(422, "GOOGLE_LINK_PASSWORD_INVALID").isGoogleLinkPasswordInvalid());
        assertTrue(error(401, "GOOGLE_CHALLENGE_INVALID").isGoogleRestartRequired());
        assertTrue(error(401, "GOOGLE_TOKEN_INVALID").isGoogleRestartRequired());
        assertEquals("GOOGLE_LOGIN_UNAVAILABLE", error(503, "GOOGLE_LOGIN_UNAVAILABLE").code);
        assertEquals("GOOGLE_ACCOUNT_CONFLICT", error(409, "GOOGLE_ACCOUNT_CONFLICT").code);
        assertTrue(error(422, "EXERCISE_WEIGHT_REQUIRED").isExerciseWeightRequired());
        for (int status : new int[]{400, 401, 422, 500}) assertFalse(error(status, "GOOGLE_ACCOUNT_LINK_REQUIRED").isGoogleLinkRequired());
        assertEquals("HTTP_ERROR", error(409, "google_account_link_required").code);
        assertEquals("HTTP_ERROR", error(409, "GOOGLE_ACCOUNT_LINK_REQUIRED ").code);
        assertEquals("HTTP_ERROR", error(400, "GOOGLE_TOKEN_INVALID").code);
        assertEquals("HTTP_ERROR", parsed(409, "{\"code\":{},\"message\":\"safe\"}").code);
        assertEquals("HTTP_ERROR", parsed(409, "{\"code\":true,\"message\":\"safe\"}").code);
        assertEquals("HTTP_ERROR", parsed(409, "not JSON").code);
    }

    @Test public void errorContainsNoTicketOrCredentialFieldsFromServerPayload() {
        ApiError error = parsed(409, "{\"code\":\"GOOGLE_ACCOUNT_LINK_REQUIRED\",\"message\":\"비밀번호를 확인해 주세요.\","
                + "\"idToken\":\"synthetic\",\"challengeId\":\"synthetic\",\"existingPassword\":\"synthetic\"}");
        assertTrue(error.isGoogleLinkRequired()); assertEquals("비밀번호를 확인해 주세요.", error.message);
        assertTrue(error.fieldErrors.isEmpty()); assertNull(error.userMessage);
    }

    private static ApiError error(int status, String code) { return parsed(status, "{\"code\":\"" + code + "\",\"message\":\"safe\"}"); }
    private static ApiError parsed(int status, String content) {
        return ApiError.from(Response.error(status, ResponseBody.create(content, MediaType.get("application/json"))));
    }
}
