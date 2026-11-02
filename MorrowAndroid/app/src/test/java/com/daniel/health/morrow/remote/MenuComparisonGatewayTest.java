package com.daniel.health.morrow.remote;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.InetAddress;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;

/** Synthetic menu digests/accounts only. All HTTP is loopback MockWebServer, never Google or AI. */
public final class MenuComparisonGatewayTest {
    private static final String REF_A = String.format(Locale.ROOT, "%064x", 1);
    private static final String REF_B = String.format(Locale.ROOT, "%064x", 2);
    private MockWebServer server;
    private MemoryStore store;
    private HealthGateway gateway;

    @Before public void setUp() throws Exception {
        server = new MockWebServer(); server.start(InetAddress.getByName("127.0.0.1"), 0);
        store = new MemoryStore(); gateway = gateway(Runnable::run);
    }
    @After public void tearDown() throws Exception { server.shutdown(); }

    @Test public void missingSessionAndMissingPermissionNeverSendAnyHttp() throws Exception {
        Result<JsonObject> unauthenticated = new Result<>();
        gateway.compareMenus(Collections.singletonList(REF_A), unauthenticated);
        assertTrue(unauthenticated.failure().isUnauthorized());
        assertFalse(gateway.grantMenuComparisonConsent());
        seed(); Result<JsonObject> unconsented = new Result<>();
        gateway.compareMenus(Collections.singletonList(REF_A), unconsented);
        assertEquals(403, unconsented.failure().status);
        assertEquals("MENU_COMPARISON_CONSENT_REQUIRED", unconsented.failure().code);
        assertEquals(0, server.getRequestCount());
    }

    @Test public void comparisonPermissionIsIndependentOfOrdinaryRestaurantSearch() throws Exception {
        seed(); assertFalse(gateway.hasMenuComparisonConsent());
        server.enqueue(json("{\"restaurants\":[]}")); Result<JsonObject> result = new Result<>();
        gateway.nearbyRestaurantRecommendations(37.5, 127.0, 300, 8, result); result.success();
        RecordedRequest request = take();
        assertEquals("/api/members/17/nearby-restaurants/recommendations", request.getPath());
        assertEquals(300, body(request).get("radiusMeters").getAsInt());
        assertFalse(gateway.hasMenuComparisonConsent());
    }

    @Test public void explicitAgreementAndWithdrawalAreLocalSynchronousAndVersioned() {
        seed(); assertFalse(gateway.hasMenuComparisonConsent()); assertFalse(gateway.hasMenuComparisonDecision());
        assertTrue(gateway.grantMenuComparisonConsent()); assertTrue(gateway.hasMenuComparisonConsent());
        assertTrue(gateway.hasMenuComparisonDecision());
        assertEquals(1, store.current().menuComparisonConsentVersion);
        assertFalse(gateway.currentMember().has("menuComparisonConsentVersion"));
        assertTrue(gateway.revokeMenuComparisonConsent()); assertFalse(gateway.hasMenuComparisonConsent());
        assertTrue(gateway.hasMenuComparisonDecision());
        assertEquals(-1, store.current().menuComparisonConsentVersion);
        assertTrue(gateway.hasSession()); assertEquals(0, server.getRequestCount());
    }

    @Test public void declineIsRememberedAfterGatewayRecreationButNeverPermitsComparison() throws Exception {
        seed(); assertTrue(gateway.declineMenuComparisonConsent());
        gateway = gateway(Runnable::run);
        assertTrue(gateway.hasMenuComparisonDecision()); assertFalse(gateway.hasMenuComparisonConsent());
        assertEquals(-1, store.current().menuComparisonConsentVersion);
        Result<JsonObject> denied = new Result<>(); gateway.compareMenus(Collections.singletonList(REF_A), denied);
        assertEquals("MENU_COMPARISON_CONSENT_REQUIRED", denied.failure().code);
        assertEquals(0, server.getRequestCount());
        server.enqueue(json("{\"restaurants\":[]}")); Result<JsonObject> ordinary = new Result<>();
        gateway.nearbyRestaurantRecommendations(37.5, 127.0, 300, 8, ordinary); ordinary.success();
        assertEquals("/api/members/17/nearby-restaurants/recommendations", take().getPath());
        assertTrue(gateway.hasMenuComparisonDecision()); assertFalse(gateway.hasMenuComparisonConsent());
        assertTrue(gateway.hasSession());
    }

    @Test public void rememberedManualDecisionDoesNotAnswerTheSeparateAutomaticGuidancePurpose() {
        seed(); assertTrue(gateway.declineMenuComparisonConsent());
        assertFalse(gateway.hasMealGuidanceDecision()); assertFalse(gateway.hasMealGuidanceConsent());
        assertTrue(gateway.grantMealGuidanceConsent());
        assertTrue(gateway.hasMenuComparisonDecision()); assertFalse(gateway.hasMenuComparisonConsent());
        assertTrue(gateway.grantMenuComparisonConsent());
        assertTrue(gateway.revokeMealGuidanceConsent());
        assertTrue(gateway.hasMenuComparisonConsent()); assertTrue(gateway.hasMenuComparisonDecision());
    }

    @Test public void decliningAndWithdrawingWithoutASessionAreSafeNoOpsWithoutAStoredDecision() {
        assertTrue(gateway.declineMenuComparisonConsent()); assertTrue(gateway.revokeMenuComparisonConsent());
        assertFalse(gateway.hasMenuComparisonDecision()); assertFalse(gateway.hasMenuComparisonConsent());
        assertNull(store.current()); assertEquals(0, server.getRequestCount());
    }

    @Test public void menuComparisonSendsOnlyUniqueDigestReferencesAndConsentVersion() throws Exception {
        seed(); assertTrue(gateway.grantMenuComparisonConsent());
        server.enqueue(compared()); Result<JsonObject> result = new Result<>();
        gateway.compareMenus(Arrays.asList(REF_A, REF_B, REF_A), result);
        assertEquals("COMPARED", result.success().get("status").getAsString());
        RecordedRequest request = take();
        assertEquals("POST", request.getMethod());
        assertEquals("/api/members/17/dining/menu-comparisons", request.getPath());
        assertNull(request.getRequestUrl().query()); assertEquals("Bearer fixture-access-one", request.getHeader("Authorization"));
        JsonObject body = body(request); assertEquals(2, body.size());
        assertEquals(1, body.get("consentVersion").getAsInt());
        assertEquals(2, body.getAsJsonArray("menuRefs").size());
        assertEquals(REF_A, body.getAsJsonArray("menuRefs").get(0).getAsString());
        assertEquals(REF_B, body.getAsJsonArray("menuRefs").get(1).getAsString());
        for (String excluded : new String[]{"latitude", "longitude", "placeId", "name", "email", "address", "rating", "photos", "reviews", "healthSummary", "memberId"})
            assertFalse("Excluded field: " + excluded, body.has(excluded));
        assertEquals(1, server.getRequestCount());
    }

    @Test public void allSixtyUniqueReferencesAreAcceptedWithoutSilentlyTruncating() throws Exception {
        seed(); gateway.grantMenuComparisonConsent(); server.enqueue(compared());
        List<String> refs = references(60); Result<JsonObject> result = new Result<>();
        gateway.compareMenus(refs, result); result.success();
        assertEquals(60, body(take()).getAsJsonArray("menuRefs").size());
    }

    @Test public void malformedEmptyAndOversizedReferenceListsNeverReachTheNetwork() throws Exception {
        seed(); gateway.grantMenuComparisonConsent();
        List<List<String>> invalid = new ArrayList<>();
        invalid.add(null); invalid.add(Collections.emptyList()); invalid.add(Collections.singletonList(null));
        invalid.add(Collections.singletonList("")); invalid.add(Collections.singletonList("abc"));
        invalid.add(Collections.singletonList(String.join("", Collections.nCopies(64, "A"))));
        invalid.add(Collections.singletonList("https://menu.example/official"));
        invalid.add(Arrays.asList(REF_A, "places/synthetic/photos/value")); invalid.add(references(61));
        for (List<String> refs : invalid) {
            Result<JsonObject> result = new Result<>(); gateway.compareMenus(refs, result);
            assertEquals(400, result.failure().status);
        }
        assertEquals(0, server.getRequestCount());
    }

    @Test public void aQueuedReplyIsDiscardedAfterWithdrawalEvenIfTheUserAgreesAgain() throws Exception {
        QueuedExecutor callbacks = new QueuedExecutor(); gateway = gateway(callbacks);
        seed(); gateway.grantMenuComparisonConsent(); AtomicInteger deliveries = new AtomicInteger();
        server.enqueue(compared()); gateway.compareMenus(Collections.singletonList(REF_A), counting(deliveries));
        take(); Runnable oldReply = callbacks.take();
        assertTrue(gateway.revokeMenuComparisonConsent()); assertTrue(gateway.grantMenuComparisonConsent());
        oldReply.run(); assertEquals(0, deliveries.get());
        server.enqueue(compared()); Result<JsonObject> fresh = new Result<>();
        gateway.compareMenus(Collections.singletonList(REF_A), fresh); take(); callbacks.take().run();
        assertEquals("COMPARED", fresh.success().get("status").getAsString());
    }

    @Test public void logoutClearsConsentAndDiscardsAnAlreadyQueuedReply() throws Exception {
        QueuedExecutor callbacks = new QueuedExecutor(); gateway = gateway(callbacks);
        seed(); gateway.grantMenuComparisonConsent(); AtomicInteger deliveries = new AtomicInteger();
        server.enqueue(compared()); gateway.compareMenus(Collections.singletonList(REF_A), counting(deliveries));
        take(); Runnable oldReply = callbacks.take();
        server.enqueue(new MockResponse().setResponseCode(204)); Result<Void> logout = new Result<>(); gateway.logout(logout);
        assertFalse(gateway.hasSession()); assertFalse(gateway.hasMenuComparisonConsent());
        assertFalse(gateway.hasMenuComparisonDecision());
        oldReply.run(); assertEquals(0, deliveries.get());
        assertEquals("/api/auth/logout", take().getPath()); callbacks.take().run(); logout.success();
    }

    @Test public void anotherLoginDoesNotInheritConsentOrReceiveThePreviousAccountsReply() throws Exception {
        QueuedExecutor callbacks = new QueuedExecutor(); gateway = gateway(callbacks);
        seed(); gateway.grantMenuComparisonConsent(); AtomicInteger deliveries = new AtomicInteger();
        server.enqueue(compared()); gateway.compareMenus(Collections.singletonList(REF_A), counting(deliveries));
        take(); Runnable oldReply = callbacks.take();
        server.enqueue(json(authentication(18, "new").toString())); server.enqueue(new MockResponse().setResponseCode(204));
        Result<JsonObject> login = new Result<>(); gateway.login("fixture@example.invalid", "fixture-password", login);
        assertEquals("/api/auth/login", take().getPath()); callbacks.take().run();
        assertEquals(18, login.success().get("id").getAsLong());
        assertFalse(gateway.hasMenuComparisonConsent()); assertFalse(gateway.hasMenuComparisonDecision());
        oldReply.run(); assertEquals(0, deliveries.get());
        assertEquals("/api/auth/logout", take().getPath());
    }

    @Test public void aSeparateLoginForTheSameMemberAlsoStartsUnconsented() {
        seed(); gateway.grantMenuComparisonConsent();
        store.replace(SessionSnapshot.validate(authentication(17, "new"), null));
        assertFalse(gateway.hasMenuComparisonConsent());
        assertFalse(gateway.hasMenuComparisonDecision());
        assertEquals(0, store.current().menuComparisonConsentVersion);
    }

    @Test public void declinedDecisionDoesNotCarryIntoAnotherAccountOrFreshLogin() {
        seed(); assertTrue(gateway.declineMenuComparisonConsent());
        store.replace(SessionSnapshot.validate(authentication(18, "other"), null));
        assertFalse(gateway.hasMenuComparisonDecision()); assertFalse(gateway.hasMenuComparisonConsent());
        assertTrue(gateway.declineMenuComparisonConsent());
        store.replace(SessionSnapshot.validate(authentication(18, "fresh"), null));
        assertFalse(gateway.hasMenuComparisonDecision()); assertFalse(gateway.hasMenuComparisonConsent());
    }

    @Test public void failedAgreementOrWithdrawalFailsClosedWithoutAnyHttp() {
        seed(); store.failNextWrite = true;
        assertFalse(gateway.grantMenuComparisonConsent()); assertFalse(gateway.hasMenuComparisonConsent()); assertFalse(gateway.hasSession());
        seed(); gateway.grantMenuComparisonConsent(); store.failNextWrite = true;
        assertFalse(gateway.revokeMenuComparisonConsent()); assertFalse(gateway.hasMenuComparisonConsent()); assertFalse(gateway.hasSession());
        seed(); store.failNextWrite = true;
        assertFalse(gateway.declineMenuComparisonConsent()); assertFalse(gateway.hasMenuComparisonDecision()); assertFalse(gateway.hasSession());
        assertEquals(0, server.getRequestCount());
    }

    @Test public void refreshPreservesAgreementForAValidComparison() throws Exception {
        seed(); gateway.grantMenuComparisonConsent();
        server.enqueue(new MockResponse().setResponseCode(401));
        server.enqueue(json(authentication(17, "rotated").toString())); server.enqueue(compared());
        Result<JsonObject> result = new Result<>(); gateway.compareMenus(Collections.singletonList(REF_A), result); result.success();
        assertEquals("/api/members/17/dining/menu-comparisons", take().getPath());
        assertEquals("/api/auth/refresh", take().getPath());
        RecordedRequest replay = take(); assertEquals("Bearer fixture-access-rotated", replay.getHeader("Authorization"));
        assertEquals(2, body(replay).size()); assertTrue(gateway.hasMenuComparisonConsent());
        assertEquals(1, store.current().menuComparisonConsentVersion);
    }

    @Test public void withdrawalWhileAnOrdinaryReadRefreshesCannotBeOverwrittenByThatRefresh() throws Exception {
        seed(); gateway.grantMenuComparisonConsent();
        CountDownLatch refreshing = new CountDownLatch(1), release = new CountDownLatch(1);
        server.setDispatcher(new Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest request) throws InterruptedException {
                if ("/api/auth/refresh".equals(request.getPath())) {
                    refreshing.countDown();
                    if (!release.await(5, TimeUnit.SECONDS)) return new MockResponse().setResponseCode(503);
                    return json(authentication(17, "rotated").toString());
                }
                return "Bearer fixture-access-rotated".equals(request.getHeader("Authorization"))
                        ? json(member(17).toString()) : new MockResponse().setResponseCode(401);
            }
        });
        Result<JsonObject> result = new Result<>(); gateway.member(result);
        try {
            assertTrue(refreshing.await(5, TimeUnit.SECONDS));
            assertTrue(gateway.revokeMenuComparisonConsent());
        } finally { release.countDown(); }
        result.success(); assertFalse(gateway.hasMenuComparisonConsent());
        assertTrue(gateway.hasMenuComparisonDecision()); assertEquals(-1, store.current().menuComparisonConsentVersion);
        assertEquals("fixture-access-rotated", store.current().accessToken);
        int reads = server.getRequestCount(); Result<JsonObject> rejected = new Result<>();
        gateway.compareMenus(Collections.singletonList(REF_A), rejected);
        assertEquals(403, rejected.failure().status); assertEquals(reads, server.getRequestCount());
    }

    private HealthGateway gateway(Executor callbacks) {
        return new HealthGateway(server.url("/").newBuilder().host("127.0.0.1").build().toString(), true, store, callbacks);
    }
    private void seed() { store.replace(SessionSnapshot.validate(authentication(17, "one"), null)); }
    private RecordedRequest take() throws Exception {
        RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS); assertNotNull("Expected fixture request", request); return request;
    }
    private static JsonObject body(RecordedRequest request) { return JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject(); }
    private static MockResponse compared() { return json("{\"provider\":\"OPENAI\",\"status\":\"COMPARED\",\"rankings\":[],\"comparedMenuCount\":1,\"inputMenuCount\":1}"); }
    private static MockResponse json(String value) { return new MockResponse().addHeader("Content-Type", "application/json").setBody(value); }
    private static List<String> references(int count) {
        List<String> refs = new ArrayList<>(); for (int i = 1; i <= count; i++) refs.add(String.format(Locale.ROOT, "%064x", i)); return refs;
    }
    private static JsonObject member(long id) {
        JsonObject member = new JsonObject(); member.addProperty("id", id); member.addProperty("profileCompleted", false);
        member.addProperty("name", "검증 회원"); member.addProperty("email", "fixture@example.invalid"); return member;
    }
    private static JsonObject authentication(long id, String suffix) {
        JsonObject response = new JsonObject(); response.add("member", member(id));
        response.addProperty("accessToken", "fixture-access-" + suffix); response.addProperty("refreshToken", "fixture-refresh-" + suffix);
        response.addProperty("accessTokenExpiresAt", Instant.now().plusSeconds(300).toString());
        response.addProperty("refreshTokenExpiresAt", Instant.now().plusSeconds(3600).toString()); return response;
    }
    private static HealthGateway.Callback<JsonObject> counting(AtomicInteger deliveries) {
        return new HealthGateway.Callback<JsonObject>() {
            @Override public void onSuccess(JsonObject value) { deliveries.incrementAndGet(); }
            @Override public void onError(ApiError error) { deliveries.incrementAndGet(); }
        };
    }
    private static final class Result<T> implements HealthGateway.Callback<T> {
        private final CountDownLatch done = new CountDownLatch(1);
        private volatile T value; private volatile ApiError error;
        @Override public void onSuccess(T value) { this.value = value; done.countDown(); }
        @Override public void onError(ApiError error) { this.error = error; done.countDown(); }
        T success() throws Exception { await(); assertNull(error == null ? "" : error.code, error); return value; }
        ApiError failure() throws Exception { await(); assertNotNull("Expected failure", error); return error; }
        private void await() throws Exception { assertTrue("Callback timed out", done.await(8, TimeUnit.SECONDS)); }
    }
    private static final class QueuedExecutor implements Executor {
        private final BlockingQueue<Runnable> queue = new LinkedBlockingQueue<>();
        @Override public void execute(Runnable command) { queue.add(command); }
        Runnable take() throws Exception { Runnable value = queue.poll(5, TimeUnit.SECONDS); assertNotNull("Expected queued callback", value); return value; }
    }
    private static final class MemoryStore implements SessionStore {
        private SessionSnapshot value;
        boolean failNextWrite;
        @Override public synchronized SessionSnapshot current() { return value; }
        @Override public synchronized void replace(SessionSnapshot next) {
            if (failNextWrite) { failNextWrite = false; throw new IllegalStateException("Synthetic persistence failure"); }
            value = next;
        }
        @Override public synchronized boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next) {
            if (value == null || !value.sameTokens(expected)) return false;
            value = next; return true;
        }
        @Override public synchronized boolean clearIfCurrent(SessionSnapshot expected) {
            if (value == null || !value.sameTokens(expected)) return false;
            clear(); return true;
        }
        @Override public synchronized SessionSnapshot clear() { SessionSnapshot previous = value; value = null; return previous; }
    }
}
