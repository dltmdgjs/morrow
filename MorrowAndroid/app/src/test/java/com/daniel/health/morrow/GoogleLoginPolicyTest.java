package com.daniel.health.morrow;

import com.daniel.health.morrow.remote.GoogleCredentialClient;
import com.google.gson.JsonObject;
import java.time.Instant;
import org.junit.Test;
import static org.junit.Assert.*;

/** Pure validation/messages: no device, account, network or credential provider. */
public final class GoogleLoginPolicyTest {
    @Test public void userCancellationHasNoError() {
        assertNull(AuthActivity.AuthState.googleFailureMessage(GoogleCredentialClient.Failure.CANCELLED));
    }

    @Test public void missingAccountAndProviderErrorsOfferAnEmailFallback() {
        assertTrue(AuthActivity.AuthState.googleFailureMessage(GoogleCredentialClient.Failure.NO_CREDENTIAL).contains("Google 계정을 추가"));
        assertTrue(AuthActivity.AuthState.googleFailureMessage(GoogleCredentialClient.Failure.CONFIGURATION).contains("Google Play 서비스"));
        assertTrue(AuthActivity.AuthState.googleFailureMessage(GoogleCredentialClient.Failure.CONFIGURATION).contains("이메일 로그인"));
    }

    @Test public void challengeRequiresTheIsoInstantServerContract() {
        JsonObject challenge = new JsonObject();
        challenge.addProperty("expiresAt", "2030-01-01T01:02:03Z");
        assertEquals(Instant.parse("2030-01-01T01:02:03Z").toEpochMilli(), AuthActivity.AuthState.challengeExpiry(challenge));
        challenge.addProperty("expiresAt", 1893459723000L);
        assertThrows(IllegalArgumentException.class, () -> AuthActivity.AuthState.challengeExpiry(challenge));
        challenge.addProperty("expiresAt", "not-a-date");
        assertThrows(RuntimeException.class, () -> AuthActivity.AuthState.challengeExpiry(challenge));
    }
}
