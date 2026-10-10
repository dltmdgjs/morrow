package com.daniel.health.morrow.remote;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.InetAddress;
import java.time.Instant;
import java.time.LocalDate;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okhttp3.mockwebserver.SocketPolicy;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import retrofit2.Call;
import static org.junit.Assert.*;

/** Synthetic identity fixtures only; no Google, production account or persistent device store. */
public final class GoogleAuthGatewayTest {
    private static final String CHALLENGE = "synthetic_challenge_0123456789abcdef";
    private static final String NONCE = "synthetic_nonce_0123456789abcdef";
    private MockWebServer server;
    private MemoryStore store;
    private HealthGateway gateway;

    @Before public void setUp() throws Exception {
        server = new MockWebServer(); server.start(InetAddress.getByName("127.0.0.1"), 0);
        store = new MemoryStore();
        gateway = new HealthGateway(server.url("/").newBuilder().host("127.0.0.1").build().toString(),
                true, store, Runnable::run);
    }

    @After public void tearDown() throws Exception { server.shutdown(); }

    @Test public void challengeIsPublicPostAndNeverStoresIdentityOrCreatesSession() throws Exception {
        server.enqueue(json(challenge().toString()));
        Result<JsonObject> result = new Result<>(); gateway.beginGoogleLogin(result);
        assertEquals(challenge(), result.success());
        RecordedRequest request = take();
        assertEquals("POST", request.getMethod()); assertEquals("/api/auth/google/challenge", request.getPath());
        assertNull(request.getHeader("Authorization")); assertEquals(0, request.getBodySize());
        assertNull(store.current()); assertFalse(gateway.hasSession());
    }

    @Test public void challengeUsesServerExpiryRatherThanDeviceClockAndRejectsMalformedFields() throws Exception {
        JsonObject past = challenge(); past.addProperty("expiresAt", "2020-01-01T00:00:00Z");
        server.enqueue(json(past.toString())); Result<JsonObject> valid = new Result<>();
        gateway.beginGoogleLogin(valid); assertEquals(past, valid.success());
        String[] invalid = {"{}", "{\"challengeId\":1,\"nonce\":\"" + NONCE + "\",\"expiresAt\":\"2026-10-08T00:00:00Z\"}",
                "{\"challengeId\":\"" + CHALLENGE + "\",\"nonce\":\"short\",\"expiresAt\":\"2026-10-08T00:00:00Z\"}",
                "{\"challengeId\":\"" + CHALLENGE + "\",\"nonce\":\"" + NONCE + "\",\"expiresAt\":123456789}",
                "{\"challengeId\":\"" + CHALLENGE + "\",\"nonce\":\"" + NONCE + "\",\"expiresAt\":\"not-an-instant\"}"};
        for (String response : invalid) {
            server.enqueue(json(response)); Result<JsonObject> result = new Result<>(); gateway.beginGoogleLogin(result);
            assertEquals("INVALID_GOOGLE_CHALLENGE", result.failure().code); assertNull(store.current());
        }
    }

    @Test public void googleSessionUsesExistingPersistenceAndNewMemberProfileRouteContract() throws Exception {
        server.enqueue(json(session(42, false, "google-refresh").toString()));
        Result<JsonObject> result = new Result<>(); gateway.loginWithGoogle(CHALLENGE, "synthetic.id.token", null, result);
        JsonObject member = result.success();
        assertEquals(42, member.get("id").getAsLong()); assertFalse(member.get("profileCompleted").getAsBoolean());
        assertEquals(42, gateway.memberId()); assertTrue(gateway.hasSession());
        assertFalse(member.has("idToken")); assertFalse(member.has("accessToken")); assertFalse(member.has("refreshToken"));
        JsonObject body = body(take()); assertEquals(2, body.size());
        assertEquals(CHALLENGE, body.get("challengeId").getAsString());
        assertEquals("synthetic.id.token", body.get("idToken").getAsString());
        assertFalse(body.has("email")); assertFalse(body.has("name")); assertFalse(body.has("existingPassword"));
    }

    @Test public void existingSessionIsReplacedOnlyAfterSuccessAndGooglePostHasNoBearerHeader() throws Exception {
        store.replace(SessionSnapshot.validate(session(3, true, "old-refresh"), null));
        server.enqueue(json(session(42, true, "new-refresh").toString()));
        server.enqueue(new MockResponse().setResponseCode(204));
        Result<JsonObject> result = new Result<>(); gateway.loginWithGoogle(CHALLENGE, "synthetic.id.token", null, result);
        assertTrue(result.success().get("profileCompleted").getAsBoolean()); assertEquals(42, gateway.memberId());
        RecordedRequest google = take(); assertEquals("/api/auth/google", google.getPath());
        assertNull(google.getRequestUrl().query()); assertNull(google.getHeader("Authorization"));
        RecordedRequest revoke = take(); assertEquals("/api/auth/logout", revoke.getPath());
        assertEquals("old-refresh", body(revoke).get("refreshToken").getAsString());
    }

    @Test public void googleMemberIdAndSessionAreUsedForExistingRecordApi() throws Exception {
        server.enqueue(json(session(42, true, "google-refresh").toString()));
        Result<JsonObject> login = new Result<>(); gateway.loginWithGoogle(CHALLENGE, "synthetic.id.token", null, login);
        login.success(); take();
        server.enqueue(json("{\"date\":\"2026-10-08\",\"foods\":[],\"exercises\":[],\"weight\":null}"));
        Result<JsonObject> daily = new Result<>(); gateway.daily(LocalDate.of(2026, 10, 8), daily);
        assertEquals(0, daily.success().getAsJsonArray("foods").size());
        RecordedRequest request = take();
        assertEquals("/api/members/42/daily-records?date=2026-10-08", request.getPath());
        assertEquals("Bearer synthetic-access-42", request.getHeader("Authorization"));
        assertFalse(request.getPath().contains("synthetic.id.token"));
    }

    @Test public void localAccountLinkRequiresExplicitPasswordAndFailureNeverCreatesSession() throws Exception {
        server.enqueue(json("{\"code\":\"GOOGLE_ACCOUNT_LINK_REQUIRED\",\"message\":\"비밀번호를 확인해 주세요.\"}").setResponseCode(409));
        Result<JsonObject> link = new Result<>(); gateway.loginWithGoogle(CHALLENGE, "synthetic.id.token", null, link);
        assertTrue(link.failure().isGoogleLinkRequired()); assertNull(store.current());
        assertFalse(body(take()).has("existingPassword"));
        server.enqueue(json("{\"code\":\"GOOGLE_LINK_PASSWORD_INVALID\",\"message\":\"비밀번호를 확인해 주세요.\"}").setResponseCode(422));
        Result<JsonObject> invalid = new Result<>(); gateway.loginWithGoogle(CHALLENGE, "synthetic.id.token", "wrong fixture", invalid);
        assertTrue(invalid.failure().isGoogleLinkPasswordInvalid()); assertNull(store.current()); take();
        server.enqueue(json(session(42, true, "linked-refresh").toString()));
        Result<JsonObject> linked = new Result<>(); gateway.loginWithGoogle(CHALLENGE, "synthetic.id.token", "correct fixture", linked);
        assertEquals(42, linked.success().get("id").getAsLong());
        JsonObject request = body(take()); assertEquals(3, request.size());
        assertEquals("correct fixture", request.get("existingPassword").getAsString());
        assertFalse(gateway.currentMember().has("existingPassword")); assertFalse(gateway.currentMember().has("idToken"));
    }

    @Test public void invalidInputIsRejectedLocallyWithoutSendingCredentials() throws Exception {
        String[][] invalid = {{"bad", "token", null}, {CHALLENGE, " ", null}, {CHALLENGE, null, null},
                {CHALLENGE, "token", ""}, {CHALLENGE, "token", "x".repeat(101)}, {CHALLENGE, "x".repeat(16385), null}};
        for (String[] input : invalid) {
            Result<JsonObject> result = new Result<>(); gateway.loginWithGoogle(input[0], input[1], input[2], result);
            assertEquals("INVALID_INPUT", result.failure().code);
        }
        assertEquals(0, server.getRequestCount()); assertNull(store.current());
    }

    @Test public void rejectedTokenIsNeverRefreshedOrAutomaticallyReplayed() throws Exception {
        server.enqueue(json("{\"code\":\"GOOGLE_TOKEN_INVALID\",\"message\":\"Google 로그인을 다시 시작해 주세요.\"}").setResponseCode(401));
        Result<JsonObject> result = new Result<>(); gateway.loginWithGoogle(CHALLENGE, "synthetic.id.token", null, result);
        assertTrue(result.failure().isGoogleRestartRequired()); assertEquals(1, server.getRequestCount());
        assertNull(store.current()); assertEquals("/api/auth/google", take().getPath());
    }

    @Test public void unknownMutationOutcomeNeverRetriesGoogleLogin() throws Exception {
        server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST));
        Result<JsonObject> result = new Result<>(); gateway.loginWithGoogle(CHALLENGE, "synthetic.id.token", null, result);
        assertEquals("NETWORK_ERROR", result.failure().code); assertEquals(1, server.getRequestCount()); assertNull(store.current());
    }

    @Test public void malformedSessionIsDiscardedAndServerRefreshTokenRevoked() throws Exception {
        JsonObject malformed = session(42, false, "discarded-refresh"); malformed.remove("member");
        server.enqueue(json(malformed.toString())); server.enqueue(new MockResponse().setResponseCode(204));
        Result<JsonObject> result = new Result<>(); gateway.loginWithGoogle(CHALLENGE, "synthetic.id.token", null, result);
        assertEquals("SESSION_STORAGE_ERROR", result.failure().code); assertNull(store.current());
        assertEquals("/api/auth/google", take().getPath());
        RecordedRequest revoke = take(); assertEquals("/api/auth/logout", revoke.getPath());
        assertEquals("discarded-refresh", body(revoke).get("refreshToken").getAsString());
    }

    @Test public void logoutInvalidatesPendingGoogleSessionAndRevokesLateSuccess() throws Exception {
        server.enqueue(json(session(42, true, "late-refresh").toString()).setBodyDelay(250, TimeUnit.MILLISECONDS));
        server.enqueue(new MockResponse().setResponseCode(204));
        Result<JsonObject> result = new Result<>(); gateway.loginWithGoogle(CHALLENGE, "synthetic.id.token", null, result);
        take(); Result<Void> logout = new Result<>(); gateway.logout(logout); logout.success();
        assertEquals("SESSION_CHANGED", result.failure().code); assertNull(store.current());
        RecordedRequest revoke = take(); assertEquals("/api/auth/logout", revoke.getPath());
        assertEquals("late-refresh", body(revoke).get("refreshToken").getAsString());
    }

    @Test public void newPasswordLoginInvalidatesPendingGoogleChallenge() throws Exception {
        server.enqueue(json(challenge().toString()).setBodyDelay(250, TimeUnit.MILLISECONDS));
        server.enqueue(json(session(9, true, "local-refresh").toString()));
        Result<JsonObject> challenge = new Result<>(); gateway.beginGoogleLogin(challenge); take();
        Result<JsonObject> login = new Result<>(); gateway.login("fixture@example.invalid", "synthetic password", login);
        login.success(); assertEquals("SESSION_CHANGED", challenge.failure().code); assertEquals(9, gateway.memberId()); take();
    }

    @Test public void cancelChallengeSuppressesLateCallbackAndLeavesSessionEmpty() throws Exception {
        server.enqueue(json(challenge().toString()).setBodyDelay(250, TimeUnit.MILLISECONDS));
        Result<JsonObject> result = new Result<>(); Call<?> call = gateway.beginGoogleLogin(result); take(); call.cancel();
        assertFalse(result.done.await(500, TimeUnit.MILLISECONDS)); assertNull(store.current());
    }

    private RecordedRequest take() throws Exception {
        RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS); assertNotNull(request); return request;
    }
    private static JsonObject body(RecordedRequest request) { return JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject(); }
    private static MockResponse json(String content) { return new MockResponse().setHeader("Content-Type", "application/json").setBody(content); }
    private static JsonObject challenge() {
        JsonObject value = new JsonObject(); value.addProperty("challengeId", CHALLENGE); value.addProperty("nonce", NONCE);
        value.addProperty("expiresAt", "2026-10-08T12:00:00Z"); return value;
    }
    private static JsonObject session(long id, boolean complete, String refresh) {
        JsonObject member = new JsonObject(); member.addProperty("id", id); member.addProperty("name", "테스트 회원");
        member.addProperty("email", "fixture@example.invalid"); member.addProperty("profileCompleted", complete);
        JsonObject response = new JsonObject(); response.add("member", member); response.addProperty("accessToken", "synthetic-access-" + id);
        response.addProperty("refreshToken", refresh); response.addProperty("accessTokenExpiresAt", Instant.now().plusSeconds(600).toString());
        response.addProperty("refreshTokenExpiresAt", Instant.now().plusSeconds(3600).toString()); return response;
    }
    private static final class Result<T> implements HealthGateway.Callback<T> {
        final CountDownLatch done = new CountDownLatch(1); volatile T value; volatile ApiError error;
        @Override public void onSuccess(T value) { this.value = value; done.countDown(); }
        @Override public void onError(ApiError error) { this.error = error; done.countDown(); }
        T success() throws Exception { assertTrue(done.await(8, TimeUnit.SECONDS)); assertNull(error); return value; }
        ApiError failure() throws Exception { assertTrue(done.await(8, TimeUnit.SECONDS)); assertNotNull(error); return error; }
    }
    private static final class MemoryStore implements SessionStore {
        private SessionSnapshot value;
        @Override public synchronized SessionSnapshot current() { return value; }
        @Override public synchronized void replace(SessionSnapshot next) { value = next; }
        @Override public synchronized boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next) {
            if (value == null || !value.sameTokens(expected)) return false; value = next; return true;
        }
        @Override public synchronized boolean clearIfCurrent(SessionSnapshot expected) {
            if (value == null || !value.sameTokens(expected)) return false; value = null; return true;
        }
        @Override public synchronized SessionSnapshot clear() { SessionSnapshot previous = value; value = null; return previous; }
    }
}
