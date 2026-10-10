package com.daniel.health.morrow;

import android.app.Activity;
import android.app.Application;
import android.os.SystemClock;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.remote.GoogleCredentialClient;
import com.daniel.health.morrow.remote.GoogleLoginMemoryGateway;
import com.daniel.health.morrow.remote.HealthGateway;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.InetAddress;
import java.time.Instant;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Auth ViewModel plus fake credentials and synthetic HTTP on disposable IPv4 loopback only. */
@RunWith(AndroidJUnit4.class)
public final class GoogleLoginStateTest {
    private static final String CHALLENGE_ID = "3f8c9f1b-6c21-4ac8-8ed6-f085b94fb83b";
    private static final String NONCE = "synthetic-loopback-nonce-000000000001";
    private static final String TOKEN = "eyJhbGciOiJSUzI1NiJ9.eyJzdWIiOiJzeW50aGV0aWMifQ.synthetic-signature";
    private MockWebServer server;
    private AuthActivity.AuthState state;
    private HealthGateway gateway;
    private final AtomicLong clock = new AtomicLong();
    private final FakeProvider credentials = new FakeProvider();

    @Before public void disposableFixtureOnly() throws Exception {
        Application application = (Application) InstrumentationRegistry.getInstrumentation().getTargetContext().getApplicationContext();
        assertEquals("com.daniel.health.morrow.e2e", application.getPackageName());
        assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
        assertEquals("", BuildConfig.GOOGLE_WEB_CLIENT_ID);
        clock.set(SystemClock.elapsedRealtime());
        server = new MockWebServer(); server.start(InetAddress.getByName("127.0.0.1"), 0);
        gateway = new GoogleLoginMemoryGateway(server.url("/").newBuilder().host("127.0.0.1").build().toString()).gateway;
        onMain(() -> { state = new AuthActivity.AuthState(application, gateway, clock::get); state.googleForeground(true); state.start(); });
    }

    @After public void discardAllEphemeralState() throws Exception {
        if (state != null) onMain(state::onCleared);
        if (server != null) server.shutdown();
    }

    @Test public void googleSignupNeedsNoNameAndUsesTheExistingProfileRouter() throws Exception {
        server.enqueue(challenge()); server.enqueue(session(false));
        onMain(() -> { state.signUp = true; state.name = ""; state.password = "not-retained"; });
        beginAndSelect(); credentials.token(TOKEN);
        await(() -> state.route == 1);
        assertTrue(gateway.hasSession());
        RecordedRequest challenge = request(); assertEquals("/api/auth/google/challenge", challenge.getPath());
        JsonObject body = JsonParser.parseString(request().getBody().readUtf8()).getAsJsonObject();
        assertEquals(CHALLENGE_ID, body.get("challengeId").getAsString()); assertEquals(TOKEN, body.get("idToken").getAsString());
        assertFalse(body.has("existingPassword")); assertFalse(body.has("name")); assertFalse(body.has("email"));
        onMain(() -> { assertNull(state.googleIdToken); assertNull(state.googleChallengeId); assertEquals("", state.password); });
    }

    @Test public void cancellingTheChooserReturnsWithoutAnErrorOrLoginRequest() throws Exception {
        server.enqueue(challenge()); beginAndSelect(); credentials.failure(GoogleCredentialClient.Failure.CANCELLED);
        onMain(() -> { assertFalse(state.busy); assertFalse(state.googleActive()); assertNull(state.error); });
        assertFalse(gateway.hasSession()); assertEquals(1, server.getRequestCount());
    }

    @Test public void linkingNeedsExplicitPasswordConfirmationAndCanRetryOnlyThatField() throws Exception {
        server.enqueue(challenge()); server.enqueue(error(409, "GOOGLE_ACCOUNT_LINK_REQUIRED"));
        server.enqueue(error(422, "GOOGLE_LINK_PASSWORD_INVALID")); server.enqueue(session(true));
        beginAndSelect(); credentials.token(TOKEN); await(() -> state.googleLinkRequired && !state.busy);
        onMain(() -> { assertEquals(0, state.route); assertFalse(gateway.hasSession()); state.linkGoogle("synthetic-wrong-password"); });
        await(() -> state.googleStep == AuthActivity.AuthState.GoogleStep.LINK && state.fieldErrors.containsKey("password"));
        onMain(() -> { assertEquals(1, state.fieldErrors.size()); assertEquals("", state.password); state.linkGoogle("synthetic-correct-password"); });
        await(() -> state.route == 2);
        request(); JsonObject initial = jsonRequest(); JsonObject wrong = jsonRequest(); JsonObject correct = jsonRequest();
        assertFalse(initial.has("existingPassword"));
        assertEquals(CHALLENGE_ID, wrong.get("challengeId").getAsString()); assertEquals(TOKEN, wrong.get("idToken").getAsString());
        assertEquals("synthetic-wrong-password", wrong.get("existingPassword").getAsString());
        assertEquals("synthetic-correct-password", correct.get("existingPassword").getAsString());
        assertEquals(4, server.getRequestCount());
    }

    @Test public void tokenDeliveryWaitsUntilTheNativeChooserReturnsToForeground() throws Exception {
        server.enqueue(challenge()); server.enqueue(session(true)); beginAndSelect();
        onMain(() -> state.googleForeground(false)); credentials.token(TOKEN);
        onMain(() -> { assertEquals(AuthActivity.AuthState.GoogleStep.CREDENTIAL, state.googleStep); assertEquals(0, state.route); });
        assertEquals(1, server.getRequestCount());
        onMain(() -> state.googleForeground(true)); await(() -> state.route == 2);
    }

    @Test public void teardownRejectsALateProviderTokenAndClearsSensitiveMemory() throws Exception {
        server.enqueue(challenge()); beginAndSelect();
        onMain(() -> state.cancelGoogle(null)); credentials.token(TOKEN);
        onMain(() -> { assertNull(state.googleChallengeId); assertNull(state.googleNonce); assertNull(state.googleIdToken); assertEquals(0, state.route); assertEquals("", state.password); });
        assertEquals(1, server.getRequestCount()); assertFalse(gateway.hasSession());
    }

    @Test public void fiveWrongLinkPasswordsRequireANewGoogleSelection() throws Exception {
        server.enqueue(challenge()); server.enqueue(error(409, "GOOGLE_ACCOUNT_LINK_REQUIRED"));
        for (int index = 0; index < 5; index++) server.enqueue(error(422, "GOOGLE_LINK_PASSWORD_INVALID"));
        beginAndSelect(); credentials.token(TOKEN); await(() -> state.googleLinkRequired && !state.busy);
        for (int index = 0; index < 5; index++) {
            onMain(() -> state.linkGoogle("synthetic-wrong-password")); await(() -> !state.busy);
        }
        onMain(() -> { assertFalse(state.googleActive()); assertNull(state.googleIdToken); assertTrue(state.error.contains("다시 시작")); });
        assertEquals(7, server.getRequestCount());
    }

    @Test public void expiredLinkChallengeIsDiscardedWithoutSubmittingAPassword() throws Exception {
        server.enqueue(challenge()); server.enqueue(error(409, "GOOGLE_ACCOUNT_LINK_REQUIRED"));
        beginAndSelect(); credentials.token(TOKEN); await(() -> state.googleLinkRequired && !state.busy);
        clock.addAndGet(300001L);
        onMain(() -> { state.linkGoogle("synthetic-password"); assertFalse(state.googleActive()); assertNull(state.googleIdToken); });
        assertEquals(2, server.getRequestCount());
    }

    @Test public void invalidGoogleTokenClearsTheChallengeAndRequestsANewSelection() throws Exception {
        server.enqueue(challenge()); server.enqueue(error(401, "GOOGLE_TOKEN_INVALID")); beginAndSelect(); credentials.token(TOKEN);
        await(() -> !state.busy);
        onMain(() -> { assertFalse(state.googleActive()); assertNull(state.googleIdToken); assertNull(state.googleChallengeId); assertTrue(state.error.contains("다시 시작")); });
        assertFalse(gateway.hasSession());
    }

    private void beginAndSelect() {
        onMain(state::beginGoogle); await(() -> state.googleStep == AuthActivity.AuthState.GoogleStep.CREDENTIAL);
        onMain(() -> credentials.signIn(null, state.googleNonce, state.googleCredentialCallback(state.googleGeneration)));
        assertEquals(NONCE, credentials.nonce);
    }
    private MockResponse challenge() {
        JsonObject body = new JsonObject(); body.addProperty("challengeId", CHALLENGE_ID); body.addProperty("nonce", NONCE);
        body.addProperty("expiresAt", Instant.ofEpochMilli(System.currentTimeMillis() + 240000).toString()); return response(200, body);
    }
    private static MockResponse session(boolean completed) {
        long now = System.currentTimeMillis(); JsonObject body = new JsonObject();
        body.addProperty("accessToken", "synthetic-loopback-access"); body.addProperty("refreshToken", "synthetic-loopback-refresh");
        body.addProperty("accessTokenExpiresAt", Instant.ofEpochMilli(now + 3600000).toString());
        body.addProperty("refreshTokenExpiresAt", Instant.ofEpochMilli(now + 7200000).toString());
        JsonObject member = new JsonObject(); member.addProperty("id", 17); member.addProperty("profileCompleted", completed); body.add("member", member);
        return response(200, body);
    }
    private static MockResponse error(int status, String code) {
        JsonObject body = new JsonObject(); body.addProperty("code", code); body.addProperty("message", "합성 테스트 응답"); return response(status, body);
    }
    private static MockResponse response(int status, JsonObject body) { return new MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body.toString()); }
    private RecordedRequest request() throws Exception { RecordedRequest value = server.takeRequest(5, TimeUnit.SECONDS); assertNotNull(value); return value; }
    private JsonObject jsonRequest() throws Exception { return JsonParser.parseString(request().getBody().readUtf8()).getAsJsonObject(); }
    private static void onMain(Runnable action) { InstrumentationRegistry.getInstrumentation().runOnMainSync(action); }
    private static void await(BooleanSupplier ready) {
        long deadline = SystemClock.uptimeMillis() + 5000;
        while (SystemClock.uptimeMillis() < deadline) {
            final boolean[] satisfied = {false}; onMain(() -> satisfied[0] = ready.getAsBoolean());
            if (satisfied[0]) return; SystemClock.sleep(10);
        }
        fail("Synthetic Google flow did not reach the expected state");
    }
    private static final class FakeProvider implements GoogleCredentialClient.Provider {
        String nonce; GoogleCredentialClient.Callback callback;
        @Override public boolean isConfigured() { return true; }
        @Override public GoogleCredentialClient.Pending signIn(Activity ignored, String nonce, GoogleCredentialClient.Callback callback) {
            this.nonce = nonce; this.callback = callback; return () -> { };
        }
        void token(String token) { onMain(() -> callback.onToken(token)); }
        void failure(GoogleCredentialClient.Failure failure) { onMain(() -> callback.onFailure(failure)); }
    }
}
