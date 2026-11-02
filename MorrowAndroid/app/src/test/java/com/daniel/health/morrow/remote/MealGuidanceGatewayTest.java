package com.daniel.health.morrow.remote;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.Gson;
import java.net.InetAddress;
import java.time.Instant;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;

/** Synthetic encrypted-session model and loopback HTTP only; never invokes Google or OpenAI. */
public final class MealGuidanceGatewayTest {
    private MockWebServer server;
    private MemoryStore store;
    private HealthGateway gateway;
    @Before public void setUp() throws Exception {
        server = new MockWebServer(); server.start(InetAddress.getByName("127.0.0.1"), 0);
        store = new MemoryStore(); gateway = gateway(Runnable::run); seed(17);
    }
    @After public void tearDown() throws Exception { server.shutdown(); }

    @Test public void oldManualPermissionNeverGrantsAutomaticGuidance() throws Exception {
        assertTrue(gateway.grantMenuComparisonConsent());
        assertFalse(gateway.hasMealGuidanceConsent()); assertFalse(gateway.hasMealGuidanceDecision());
        JsonObject body = search(); assertFalse(body.has("mealGuidanceConsentVersion")); assertEquals(4, body.size());
        assertEquals(1, store.current().menuComparisonConsentVersion);
    }
    @Test public void agreementSendsOnlyTheAdditiveVersionWithTheExistingLocationRequest() throws Exception {
        assertTrue(gateway.grantMealGuidanceConsent());
        assertTrue(gateway.hasMealGuidanceConsent()); assertFalse(gateway.hasMenuComparisonConsent());
        JsonObject body = search(); assertEquals(5, body.size());
        assertEquals(2, body.get("mealGuidanceConsentVersion").getAsInt());
        for (String forbidden : new String[]{"name", "email", "memberId", "records", "goals", "menus", "photos", "rating"})
            assertFalse(forbidden, body.has(forbidden));
        assertFalse(gateway.currentMember().has("mealGuidanceConsentVersion"));
    }
    @Test public void declineAndWithdrawalDoNotDisableOrdinarySearchOrManualComparison() throws Exception {
        gateway.grantMenuComparisonConsent(); assertTrue(gateway.declineMealGuidanceConsent());
        assertTrue(gateway.hasMealGuidanceDecision()); assertFalse(gateway.hasMealGuidanceConsent());
        assertEquals(-1, store.current().mealGuidanceConsentVersion); assertFalse(search().has("mealGuidanceConsentVersion"));
        gateway.grantMealGuidanceConsent(); assertTrue(gateway.revokeMealGuidanceConsent());
        assertFalse(search().has("mealGuidanceConsentVersion")); assertTrue(gateway.hasMenuComparisonConsent());
        assertTrue(gateway.hasSession());
    }
    @Test public void rolloutDisabledRequestNeverUsesAPreviouslySavedAgreement() throws Exception {
        gateway.grantMealGuidanceConsent(); server.enqueue(response()); Result result = new Result();
        gateway.nearbyRestaurantRecommendations(37.5, 127.0, 1000, 8, false, result); result.success();
        assertFalse(body(take()).has("mealGuidanceConsentVersion"));
    }
    @Test public void oldVersionOneAgreementRequiresANewExplicitDecisionWithoutLosingTheSession() throws Exception {
        Gson gson = new Gson();
        JsonObject previous = gson.toJsonTree(store.current()).getAsJsonObject();
        previous.addProperty("mealGuidanceConsentVersion", 1);
        store.replace(gson.fromJson(previous, SessionSnapshot.class));
        assertTrue(gateway.hasSession());
        assertFalse(gateway.hasMealGuidanceConsent()); assertFalse(gateway.hasMealGuidanceDecision());
        assertFalse(search().has("mealGuidanceConsentVersion"));
        assertEquals(1, store.current().mealGuidanceConsentVersion);
        assertTrue(gateway.grantMealGuidanceConsent());
        assertTrue(gateway.hasMealGuidanceConsent()); assertTrue(gateway.hasMealGuidanceDecision());
        assertEquals(2, search().get("mealGuidanceConsentVersion").getAsInt());
    }
    @Test public void aPreviousDeclineRemainsADecisionAndNeverEnablesTheExpandedPurpose() throws Exception {
        assertTrue(gateway.declineMealGuidanceConsent());
        assertTrue(gateway.hasMealGuidanceDecision()); assertFalse(gateway.hasMealGuidanceConsent());
        assertFalse(search().has("mealGuidanceConsentVersion"));
        assertEquals(-1, store.current().mealGuidanceConsentVersion);
    }
    @Test public void alreadyQueuedReplyIsBlockedAfterWithdrawalAndReagreement() throws Exception {
        QueuedExecutor callbacks = new QueuedExecutor(); gateway = gateway(callbacks);
        gateway.grantMealGuidanceConsent(); server.enqueue(response()); AtomicInteger delivered = new AtomicInteger();
        gateway.nearbyRestaurantRecommendations(37.5, 127.0, 1000, 8, counting(delivered));
        take(); Runnable late = callbacks.take();
        gateway.revokeMealGuidanceConsent(); gateway.grantMealGuidanceConsent(); late.run();
        assertEquals(0, delivered.get());
        server.enqueue(response()); Result fresh = new Result();
        gateway.nearbyRestaurantRecommendations(37.5, 127.0, 500, 8, fresh); take(); callbacks.take().run(); fresh.success();
    }
    @Test public void accountReplacementBlocksPendingRepliesAndStartsWithNoDecision() throws Exception {
        QueuedExecutor callbacks = new QueuedExecutor(); gateway = gateway(callbacks);
        gateway.grantMealGuidanceConsent(); server.enqueue(response()); AtomicInteger delivered = new AtomicInteger();
        gateway.nearbyRestaurantRecommendations(37.5, 127.0, 1000, 8, counting(delivered));
        take(); Runnable late = callbacks.take(); seed(18); late.run();
        assertEquals(0, delivered.get()); assertFalse(gateway.hasMealGuidanceConsent()); assertFalse(gateway.hasMealGuidanceDecision());
    }
    @Test public void delayedTokenAndProfileWritesPreserveWithdrawalAndManualConsent() {
        SessionSnapshot before = store.current().withMealGuidanceConsent(2).withMenuComparisonConsent(1); store.replace(before);
        SessionSnapshot delayed = SessionSnapshot.validate(authentication(17, "rotated"), before);
        assertTrue(store.updateMealGuidanceConsent(before, -1));
        assertTrue(store.replacePreservingMenuComparisonConsent(before, delayed));
        assertEquals(-1, store.current().mealGuidanceConsentVersion); assertEquals(1, store.current().menuComparisonConsentVersion);
        SessionSnapshot profileBefore = store.current();
        JsonObject profile = profileBefore.member.deepCopy(); profile.addProperty("name", "합성 회원");
        SessionSnapshot oldProfile = profileBefore.withMember(profile);
        assertTrue(store.updateMealGuidanceConsent(profileBefore, 2));
        assertTrue(store.replacePreservingMenuComparisonConsent(profileBefore, oldProfile));
        assertEquals(2, store.current().mealGuidanceConsentVersion); assertEquals(1, store.current().menuComparisonConsentVersion);
    }
    @Test public void failedConsentWriteFailsClosedWithoutNetworkOrRestorableAgreement() {
        store.failNextWrite = true; assertFalse(gateway.grantMealGuidanceConsent());
        assertFalse(gateway.hasMealGuidanceConsent()); assertFalse(gateway.hasSession()); assertEquals(0, server.getRequestCount());
        seed(17); gateway.grantMealGuidanceConsent(); store.failNextWrite = true;
        assertFalse(gateway.revokeMealGuidanceConsent()); assertNull(store.current()); assertEquals(0, server.getRequestCount());
    }
    @Test public void rejectedRefreshEndsTheGuidedSearchWithASafeAuthenticationFailure() throws Exception {
        gateway.grantMealGuidanceConsent();
        server.enqueue(new MockResponse().setResponseCode(401)); server.enqueue(new MockResponse().setResponseCode(401));
        Result result = new Result(); gateway.nearbyRestaurantRecommendations(37.5, 127.0, 1000, 8, result);
        assertTrue(result.done.await(5, TimeUnit.SECONDS)); assertNotNull(result.error); assertTrue(result.error.isUnauthorized());
        assertFalse(gateway.hasSession()); assertEquals(2, server.getRequestCount());
    }
    @Test public void rejectedRotatedAccessTokenAlsoEndsInsteadOfSuppressingTheFailure() throws Exception {
        gateway.grantMealGuidanceConsent();
        server.enqueue(new MockResponse().setResponseCode(401));
        server.enqueue(new MockResponse().setHeader("Content-Type", "application/json").setBody(authentication(17, "rotated").toString()));
        server.enqueue(new MockResponse().setResponseCode(401));
        Result result = new Result(); gateway.nearbyRestaurantRecommendations(37.5, 127.0, 1000, 8, result);
        assertTrue(result.done.await(5, TimeUnit.SECONDS)); assertNotNull(result.error); assertTrue(result.error.isUnauthorized());
        assertFalse(gateway.hasSession()); assertEquals(3, server.getRequestCount());
    }

    private JsonObject search() throws Exception {
        server.enqueue(response()); Result result = new Result();
        gateway.nearbyRestaurantRecommendations(37.5, 127.0, 1000, 8, result); result.success();
        RecordedRequest request = take(); assertEquals("POST", request.getMethod());
        assertEquals("/api/members/17/nearby-restaurants/recommendations", request.getPath());
        assertNull(request.getRequestUrl().query()); return body(request);
    }
    private RecordedRequest take() throws Exception { RecordedRequest value = server.takeRequest(5, TimeUnit.SECONDS); assertNotNull(value); return value; }
    private static JsonObject body(RecordedRequest request) { return JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject(); }
    private static MockResponse response() { return new MockResponse().setHeader("Content-Type", "application/json").setBody("{\"restaurants\":[],\"mealGuidance\":{\"status\":\"READY\"}}"); }
    private HealthGateway gateway(Executor callbacks) { return new HealthGateway(server.url("/").toString(), true, store, callbacks); }
    private void seed(long id) { store.replace(SessionSnapshot.validate(authentication(id, "fixture"), null)); }
    private static JsonObject authentication(long id, String suffix) {
        JsonObject member = new JsonObject(); member.addProperty("id", id); member.addProperty("profileCompleted", true);
        JsonObject response = new JsonObject(); response.add("member", member);
        response.addProperty("accessToken", "synthetic-access-" + suffix); response.addProperty("refreshToken", "synthetic-refresh-" + suffix);
        response.addProperty("accessTokenExpiresAt", Instant.now().plusSeconds(300).toString());
        response.addProperty("refreshTokenExpiresAt", Instant.now().plusSeconds(3600).toString()); return response;
    }
    private static HealthGateway.Callback<JsonObject> counting(AtomicInteger delivered) {
        return new HealthGateway.Callback<JsonObject>() {
            @Override public void onSuccess(JsonObject value) { delivered.incrementAndGet(); }
            @Override public void onError(ApiError error) { delivered.incrementAndGet(); }
        };
    }
    private static final class Result implements HealthGateway.Callback<JsonObject> {
        final CountDownLatch done = new CountDownLatch(1); ApiError error;
        @Override public void onSuccess(JsonObject value) { done.countDown(); }
        @Override public void onError(ApiError value) { error = value; done.countDown(); }
        void success() throws Exception { assertTrue(done.await(5, TimeUnit.SECONDS)); assertNull(error); }
    }
    private static final class QueuedExecutor implements Executor {
        final BlockingQueue<Runnable> queue = new LinkedBlockingQueue<>();
        @Override public void execute(Runnable command) { queue.add(command); }
        Runnable take() throws Exception { Runnable result = queue.poll(5, TimeUnit.SECONDS); assertNotNull(result); return result; }
    }
    private static final class MemoryStore implements SessionStore {
        SessionSnapshot value; boolean failNextWrite;
        @Override public synchronized SessionSnapshot current() { return value; }
        @Override public synchronized void replace(SessionSnapshot next) {
            if (failNextWrite) { failNextWrite = false; throw new IllegalStateException("Synthetic persistence error"); }
            value = next;
        }
        @Override public synchronized boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next) {
            if (value == null || !value.sameTokens(expected)) return false; value = next; return true;
        }
        @Override public synchronized boolean clearIfCurrent(SessionSnapshot expected) {
            if (value == null || !value.sameTokens(expected)) return false; clear(); return true;
        }
        @Override public synchronized SessionSnapshot clear() { SessionSnapshot previous = value; value = null; return previous; }
    }
}
