package com.daniel.health.morrow.remote;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.InetAddress;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;

/** Real authentication/logout HTTP boundary with synthetic accounts and a loopback server only. */
public final class AccountDiningConsentGatewayTest {
    private MockWebServer server;
    private MemorySessions sessions;
    private MemoryConsents consents;
    private AccountConsentSessionStore store;
    private HealthGateway gateway;

    @Before public void setUp() throws Exception {
        server = new MockWebServer();
        server.start(InetAddress.getByName("127.0.0.1"), 0);
        sessions = new MemorySessions(); consents = new MemoryConsents();
        store = new AccountConsentSessionStore(sessions, consents);
        gateway = gateway(Runnable::run);
    }

    @After public void tearDown() throws Exception { server.shutdown(); }

    @Test public void passwordLogoutAndReloginRestoreBothPurposesWithAFreshSessionIdentity() throws Exception {
        login(17, false);
        assertTrue(gateway.grantMenuComparisonConsent()); assertTrue(gateway.grantMealGuidanceConsent());
        String oldKey = store.current().sessionKey;
        BooleanSupplier oldSession = gateway.sessionValidity(), oldGuidance = gateway.mealGuidanceValidity();
        logout(); assertFalse(gateway.hasSession()); assertFalse(gateway.hasMenuComparisonConsent());
        login(17, false);
        assertNotEquals(oldKey, store.current().sessionKey);
        assertFalse(oldSession.getAsBoolean()); assertFalse(oldGuidance.getAsBoolean());
        assertTrue(gateway.hasMenuComparisonDecision()); assertTrue(gateway.hasMenuComparisonConsent());
        assertTrue(gateway.hasMealGuidanceDecision()); assertTrue(gateway.hasMealGuidanceConsent());
        assertEquals(2, search().get("mealGuidanceConsentVersion").getAsInt());
        assertEquals(1, store.current().menuComparisonConsentVersion);
    }

    @Test public void declinesSurviveReloginWithoutAuthorizingAnyAutomaticTransmission() throws Exception {
        login(17, false);
        assertTrue(gateway.declineMenuComparisonConsent()); assertTrue(gateway.declineMealGuidanceConsent());
        logout(); login(17, false);
        assertTrue(gateway.hasMenuComparisonDecision()); assertTrue(gateway.hasMealGuidanceDecision());
        assertFalse(gateway.hasMenuComparisonConsent()); assertFalse(gateway.hasMealGuidanceConsent());
        assertFalse(search().has("mealGuidanceConsentVersion"));
    }

    @Test public void otherAccountStartsUnaskedAndReturningAccountRestoresItsOwnChoices() throws Exception {
        login(17, false); gateway.grantMenuComparisonConsent(); gateway.declineMealGuidanceConsent(); logout();
        login(18, false);
        assertFalse(gateway.hasMenuComparisonDecision()); assertFalse(gateway.hasMealGuidanceDecision());
        gateway.declineMenuComparisonConsent(); gateway.grantMealGuidanceConsent(); logout();
        login(17, false);
        assertTrue(gateway.hasMenuComparisonConsent()); assertFalse(gateway.hasMealGuidanceConsent());
        assertTrue(gateway.hasMealGuidanceDecision()); logout();
        login(18, false);
        assertFalse(gateway.hasMenuComparisonConsent()); assertTrue(gateway.hasMenuComparisonDecision());
        assertTrue(gateway.hasMealGuidanceConsent());
    }

    @Test public void googleAuthenticationUsesTheSameServerVerifiedAccountDecisions() throws Exception {
        login(17, false); gateway.grantMenuComparisonConsent(); gateway.grantMealGuidanceConsent(); logout();
        login(17, true);
        assertTrue(gateway.hasMenuComparisonConsent()); assertTrue(gateway.hasMealGuidanceConsent());
        gateway.revokeMenuComparisonConsent(); gateway.revokeMealGuidanceConsent(); logout();
        login(17, true);
        assertFalse(gateway.hasMenuComparisonConsent()); assertFalse(gateway.hasMealGuidanceConsent());
        assertTrue(gateway.hasMenuComparisonDecision()); assertTrue(gateway.hasMealGuidanceDecision());
    }

    @Test public void settingsChangesPersistAcrossGatewayRecreationAndDoNotResurrectWithdrawals() throws Exception {
        login(17, false); gateway.grantMenuComparisonConsent(); gateway.grantMealGuidanceConsent();
        gateway.revokeMenuComparisonConsent(); gateway.revokeMealGuidanceConsent();
        store = new AccountConsentSessionStore(sessions, consents); gateway = gateway(Runnable::run);
        assertFalse(gateway.hasMenuComparisonConsent()); assertFalse(gateway.hasMealGuidanceConsent());
        assertTrue(gateway.hasMenuComparisonDecision()); assertTrue(gateway.hasMealGuidanceDecision());
        gateway.grantMenuComparisonConsent(); logout(); login(17, false);
        assertTrue(gateway.hasMenuComparisonConsent()); assertFalse(gateway.hasMealGuidanceConsent());
        assertTrue(gateway.hasMealGuidanceDecision());
    }

    @Test public void failedWithdrawalCannotRestoreAnOldGrantAndNewAuthenticationClearsBothBlockedFlags() throws Exception {
        login(17, false); gateway.grantMenuComparisonConsent(); gateway.grantMealGuidanceConsent();
        consents.failNextWrite = true;
        assertFalse(gateway.revokeMealGuidanceConsent()); assertFalse(gateway.hasSession());
        login(17, false);
        assertFalse(gateway.hasMealGuidanceConsent()); assertFalse(gateway.hasMealGuidanceDecision());
        assertTrue(gateway.grantMealGuidanceConsent());
        // A successfully retained grant is restored even after an earlier blocked write.
        logout(); login(17, false); assertTrue(gateway.hasMealGuidanceConsent());
    }

    @Test public void responseQueuedBeforeLogoutCannotAppearAfterSameAccountRelogin() throws Exception {
        login(17, false); gateway.grantMealGuidanceConsent(); gateway.grantMenuComparisonConsent();
        QueuedExecutor queue = new QueuedExecutor(); gateway = gateway(queue);
        server.enqueue(json("{\"restaurants\":[]}")); AtomicInteger delivered = new AtomicInteger();
        gateway.nearbyRestaurantRecommendations(37.5, 127, 500, 8, new HealthGateway.Callback<JsonObject>() {
            @Override public void onSuccess(JsonObject value) { delivered.incrementAndGet(); }
            @Override public void onError(ApiError error) { delivered.incrementAndGet(); }
        });
        take(); Runnable previousReply = queue.take();
        server.enqueue(new MockResponse().setResponseCode(204)); VoidResult signedOut = new VoidResult();
        gateway.logout(signedOut); assertEquals("/api/auth/logout", take().getPath()); queue.take().run(); signedOut.success();
        server.enqueue(json(authentication(17).toString())); Result signedIn = new Result();
        gateway.login("synthetic@example.invalid", "synthetic-password", signedIn);
        assertEquals("/api/auth/login", take().getPath()); queue.take().run(); signedIn.success();
        assertTrue(gateway.hasMealGuidanceConsent()); assertTrue(gateway.hasMenuComparisonConsent());
        previousReply.run(); assertEquals(0, delivered.get());
    }

    private HealthGateway gateway(Executor callbacks) { return new HealthGateway(server.url("/").toString(), true, store, callbacks); }
    private void login(long id, boolean google) throws Exception {
        server.enqueue(json(authentication(id).toString())); Result result = new Result();
        if (google) gateway.loginWithGoogle("synthetic-challenge-12345", "synthetic-google-token", null, result);
        else gateway.login("synthetic@example.invalid", "synthetic-password", result);
        result.success();
        assertEquals(google ? "/api/auth/google" : "/api/auth/login", take().getPath());
        assertEquals(id, gateway.memberId());
    }
    private void logout() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(204)); VoidResult result = new VoidResult();
        gateway.logout(result); result.success(); assertEquals("/api/auth/logout", take().getPath());
    }
    private JsonObject search() throws Exception {
        server.enqueue(json("{\"restaurants\":[]}")); Result result = new Result();
        gateway.nearbyRestaurantRecommendations(37.5, 127, 500, 8, result); result.success();
        RecordedRequest request = take(); assertEquals("/api/members/" + gateway.memberId() + "/nearby-restaurants/recommendations", request.getPath());
        return JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject();
    }
    private RecordedRequest take() throws Exception { RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS); assertNotNull(request); return request; }
    private static MockResponse json(String body) { return new MockResponse().setHeader("Content-Type", "application/json").setBody(body); }
    private static JsonObject authentication(long id) {
        JsonObject member = new JsonObject(); member.addProperty("id", id); member.addProperty("profileCompleted", true);
        JsonObject response = new JsonObject(); response.add("member", member);
        response.addProperty("accessToken", "synthetic-access"); response.addProperty("refreshToken", "synthetic-refresh");
        response.addProperty("accessTokenExpiresAt", Instant.now().plusSeconds(300).toString());
        response.addProperty("refreshTokenExpiresAt", Instant.now().plusSeconds(3600).toString()); return response;
    }
    private static final class Result implements HealthGateway.Callback<JsonObject> {
        final CountDownLatch done = new CountDownLatch(1); ApiError error;
        @Override public void onSuccess(JsonObject value) { done.countDown(); }
        @Override public void onError(ApiError value) { error = value; done.countDown(); }
        void success() throws Exception { assertTrue(done.await(5, TimeUnit.SECONDS)); assertNull(error == null ? "" : error.code, error); }
    }
    private static final class VoidResult implements HealthGateway.Callback<Void> {
        final CountDownLatch done = new CountDownLatch(1); ApiError error;
        @Override public void onSuccess(Void value) { done.countDown(); }
        @Override public void onError(ApiError value) { error = value; done.countDown(); }
        void success() throws Exception { assertTrue(done.await(5, TimeUnit.SECONDS)); assertNull(error); }
    }
    private static final class QueuedExecutor implements Executor {
        final BlockingQueue<Runnable> queue = new LinkedBlockingQueue<>();
        @Override public void execute(Runnable value) { queue.add(value); }
        Runnable take() throws Exception { Runnable value = queue.poll(5, TimeUnit.SECONDS); assertNotNull(value); return value; }
    }
    private static final class MemorySessions implements SessionStore {
        private SessionSnapshot current;
        @Override public SessionSnapshot current() { return current; }
        @Override public void replace(SessionSnapshot next) { current = next; }
        @Override public boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next) {
            if (current == null || !current.sameTokens(expected)) return false; current = next; return true;
        }
        @Override public boolean clearIfCurrent(SessionSnapshot expected) {
            if (current == null || !current.sameTokens(expected)) return false; clear(); return true;
        }
        @Override public SessionSnapshot clear() { SessionSnapshot previous = current; current = null; return previous; }
    }
    private static final class MemoryConsents implements DiningConsentStore {
        final Map<Long, Decisions> accounts = new HashMap<>(); boolean failNextWrite;
        @Override public Decisions read(long memberId) { return accounts.get(memberId); }
        @Override public void write(long memberId, Decisions decisions) {
            if (failNextWrite) { failNextWrite = false; accounts.put(memberId, Decisions.NONE); throw new IllegalStateException("Synthetic storage failure"); }
            accounts.put(memberId, decisions);
        }
    }
}
