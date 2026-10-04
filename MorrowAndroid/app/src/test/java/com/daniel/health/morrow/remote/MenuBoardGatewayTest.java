package com.daniel.health.morrow.remote;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.InetAddress;
import java.time.Instant;
import java.util.Arrays;
import java.util.Collections;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okhttp3.mockwebserver.SocketPolicy;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import retrofit2.Call;
import static org.junit.Assert.*;

/** Only synthetic account/menu names and loopback HTTP; no camera, OCR, real account, Google or AI. */
public final class MenuBoardGatewayTest {
    private MockWebServer server;
    private MemoryStore store;
    private HealthGateway gateway;

    @Before public void setUp() throws Exception {
        server = new MockWebServer(); server.start(InetAddress.getByName("127.0.0.1"), 0);
        store = new MemoryStore(); gateway = gateway(Runnable::run);
    }
    @After public void tearDown() throws Exception { server.shutdown(); }

    @Test public void sessionAndPerSubmissionAgreementAreRequiredEvenWithOfficialMenuPermission() throws Exception {
        Result<JsonObject> missingAccount = new Result<>();
        gateway.compareMenuBoard(Collections.singletonList("검증용 샐러드"), true, missingAccount);
        assertTrue(missingAccount.failure().isUnauthorized());
        seed(); assertTrue(gateway.grantMenuComparisonConsent());
        Result<JsonObject> missingConfirmation = new Result<>();
        gateway.compareMenuBoard(Collections.singletonList("검증용 샐러드"), false, missingConfirmation);
        assertEquals(403, missingConfirmation.failure().status);
        assertEquals("MENU_BOARD_CONFIRMATION_REQUIRED", missingConfirmation.failure().code);
        assertEquals(0, server.getRequestCount());
    }

    @Test public void explicitlyConfirmedNamesUseOnlyTheNewPrivatePostBodyAndDoNotRememberPermission() throws Exception {
        seed(); assertFalse(gateway.hasMenuComparisonConsent());
        server.enqueue(compared(2)); Result<JsonObject> result = new Result<>();
        gateway.compareMenuBoard(Arrays.asList(" 검증용 샐러드 ", "검증용 파스타"), true, result);
        assertEquals("COMPARED", result.success().get("status").getAsString());
        RecordedRequest request = take();
        assertEquals("POST", request.getMethod()); assertEquals("/api/members/17/dining/menu-board-comparisons", request.getPath());
        assertNull(request.getRequestUrl().query()); assertEquals("Bearer fixture-access-one", request.getHeader("Authorization"));
        JsonObject body = body(request); assertEquals(3, body.size());
        assertTrue(body.get("confirmed").getAsBoolean()); assertEquals(1, body.get("consentVersion").getAsInt());
        assertEquals(2, body.getAsJsonArray("menuNames").size());
        assertEquals("검증용 샐러드", body.getAsJsonArray("menuNames").get(0).getAsString());
        assertEquals("검증용 파스타", body.getAsJsonArray("menuNames").get(1).getAsString());
        for (String excluded : new String[]{"photo", "image", "photoName", "placeId", "latitude", "longitude", "address", "restaurantName", "rating", "email", "healthSummary", "memberId", "menuRefs"})
            assertFalse("Excluded field: " + excluded, body.has(excluded));
        assertFalse(gateway.hasMenuComparisonConsent()); assertEquals(0, store.current().menuComparisonConsentVersion);
        assertEquals(1, server.getRequestCount());
    }

    @Test public void invalidNamesAreRejectedBeforeAnyHttpEvenWhenConfirmed() throws Exception {
        seed();
        java.util.List<java.util.List<String>> invalid = Arrays.asList(null, Collections.emptyList(), Collections.singletonList(null),
                Collections.singletonList(""), Arrays.asList("샐러드", " 샐러드 "), Collections.singletonList("https://menu.example.invalid"),
                Collections.singletonList("person@example.invalid"), Collections.singletonList("010-1234-5678"),
                Collections.singletonList("샐러드\n파스타"), Collections.nCopies(21, "샐러드"), Collections.singletonList("가".repeat(81)));
        for (java.util.List<String> names : invalid) {
            Result<JsonObject> result = new Result<>(); gateway.compareMenuBoard(names, true, result);
            assertEquals(400, result.failure().status);
        }
        assertEquals(0, server.getRequestCount());
    }

    @Test public void cancellingAnAlreadyQueuedReplyDoesNotDeliverIt() throws Exception {
        QueuedExecutor callbacks = new QueuedExecutor(); gateway = gateway(callbacks); seed();
        AtomicInteger deliveries = new AtomicInteger(); server.enqueue(compared());
        Call<?> call = gateway.compareMenuBoard(Collections.singletonList("검증용 샐러드"), true, counting(deliveries));
        take(); Runnable oldReply = callbacks.take(); call.cancel(); oldReply.run();
        assertEquals(0, deliveries.get()); assertTrue(call.isCanceled());
    }

    @Test public void evenSameMemberSessionReplacementDiscardsAQueuedReply() throws Exception {
        QueuedExecutor callbacks = new QueuedExecutor(); gateway = gateway(callbacks); seed();
        AtomicInteger deliveries = new AtomicInteger(); server.enqueue(compared());
        gateway.compareMenuBoard(Collections.singletonList("검증용 샐러드"), true, counting(deliveries));
        take(); Runnable oldReply = callbacks.take(); store.replace(SessionSnapshot.validate(authentication(17, "new"), null));
        oldReply.run(); assertEquals(0, deliveries.get()); assertEquals(17, gateway.memberId());
    }

    @Test public void logoutCancelsTheSubmissionAndDiscardsItsQueuedReply() throws Exception {
        QueuedExecutor callbacks = new QueuedExecutor(); gateway = gateway(callbacks); seed();
        AtomicInteger deliveries = new AtomicInteger(); server.enqueue(compared());
        gateway.compareMenuBoard(Collections.singletonList("검증용 샐러드"), true, counting(deliveries));
        take(); Runnable oldReply = callbacks.take(); server.enqueue(new MockResponse().setResponseCode(204));
        Result<Void> logout = new Result<>(); gateway.logout(logout); assertFalse(gateway.hasSession());
        oldReply.run(); assertEquals(0, deliveries.get());
        assertEquals("/api/auth/logout", take().getPath()); callbacks.take().run(); logout.success();
    }

    @Test public void storedOfficialMenuWithdrawalDoesNotAuthorizeOrCancelASeparateConfirmedSubmission() throws Exception {
        QueuedExecutor callbacks = new QueuedExecutor(); gateway = gateway(callbacks); seed();
        gateway.grantMenuComparisonConsent(); Result<JsonObject> result = new Result<>(); server.enqueue(compared());
        gateway.compareMenuBoard(Collections.singletonList("검증용 샐러드"), true, result); take(); Runnable reply = callbacks.take();
        assertTrue(gateway.revokeMenuComparisonConsent()); reply.run(); result.success();
        assertFalse(gateway.hasMenuComparisonConsent()); assertEquals(1, server.getRequestCount());
    }

    @Test public void oneAuthenticationRefreshReplaysOnlyTheSameConfirmedSubmission() throws Exception {
        seed(); server.enqueue(new MockResponse().setResponseCode(401));
        server.enqueue(json(authentication(17, "rotated").toString())); server.enqueue(compared());
        Result<JsonObject> result = new Result<>(); gateway.compareMenuBoard(Collections.singletonList("검증용 샐러드"), true, result); result.success();
        RecordedRequest first = take(), refresh = take(), replay = take();
        assertEquals("/api/members/17/dining/menu-board-comparisons", first.getPath());
        assertEquals("/api/auth/refresh", refresh.getPath()); assertNull(refresh.getHeader("Authorization"));
        assertEquals(first.getPath(), replay.getPath()); assertEquals(body(first), body(replay));
        assertEquals("Bearer fixture-access-rotated", replay.getHeader("Authorization"));
        assertEquals(3, server.getRequestCount()); assertFalse(gateway.hasMenuComparisonConsent());
    }

    @Test public void disconnectedPostIsNotAutomaticallyRetried() throws Exception {
        seed(); server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST));
        Result<JsonObject> result = new Result<>(); gateway.compareMenuBoard(Collections.singletonList("검증용 샐러드"), true, result);
        assertEquals("NETWORK_ERROR", result.failure().code); assertEquals(1, server.getRequestCount());
    }

    @Test public void aLocalRejectedCallCanBeCancelledBeforeItsCallbackRuns() throws Exception {
        QueuedExecutor callbacks = new QueuedExecutor(); gateway = gateway(callbacks); seed();
        AtomicInteger deliveries = new AtomicInteger();
        Call<?> call = gateway.compareMenuBoard(Collections.singletonList("검증용 샐러드"), false, counting(deliveries));
        call.cancel(); callbacks.take().run(); assertEquals(0, deliveries.get()); assertEquals(0, server.getRequestCount());
    }

    private HealthGateway gateway(Executor callbacks) { return new HealthGateway(server.url("/").newBuilder().host("127.0.0.1").build().toString(), true, store, callbacks); }
    private void seed() { store.replace(SessionSnapshot.validate(authentication(17, "one"), null)); }
    private RecordedRequest take() throws Exception { RecordedRequest result = server.takeRequest(5, TimeUnit.SECONDS); assertNotNull("Expected loopback fixture request", result); return result; }
    private static JsonObject body(RecordedRequest request) { return JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject(); }
    private static MockResponse compared() { return compared(1); }
    private static MockResponse compared(int input) { return json("{\"status\":\"COMPARED\",\"inputMenuCount\":" + input + ",\"comparedMenuCount\":" + input + ",\"selections\":[{\"menuIndex\":0,\"comparisonBasis\":\"MENU_NAME\",\"reasons\":[\"검증용 메뉴명 참고\"],\"limitations\":[]}]}"); }
    private static MockResponse json(String text) { return new MockResponse().addHeader("Content-Type", "application/json").setBody(text); }
    private static JsonObject authentication(long id, String suffix) {
        JsonObject member = new JsonObject(); member.addProperty("id", id); member.addProperty("profileCompleted", false);
        member.addProperty("name", "검증 회원"); member.addProperty("email", "fixture@example.invalid");
        JsonObject result = new JsonObject(); result.add("member", member);
        result.addProperty("accessToken", "fixture-access-" + suffix); result.addProperty("refreshToken", "fixture-refresh-" + suffix);
        result.addProperty("accessTokenExpiresAt", Instant.now().plusSeconds(300).toString()); result.addProperty("refreshTokenExpiresAt", Instant.now().plusSeconds(3600).toString());
        return result;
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
        private final BlockingQueue<Runnable> values = new LinkedBlockingQueue<>();
        @Override public void execute(Runnable action) { values.add(action); }
        Runnable take() throws Exception { Runnable value = values.poll(5, TimeUnit.SECONDS); assertNotNull("Expected queued callback", value); return value; }
    }
    private static final class MemoryStore implements SessionStore {
        private SessionSnapshot value;
        @Override public synchronized SessionSnapshot current() { return value; }
        @Override public synchronized void replace(SessionSnapshot replacement) { value = replacement; }
        @Override public synchronized boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot replacement) { if (value == null || !value.sameTokens(expected)) return false; value = replacement; return true; }
        @Override public synchronized boolean clearIfCurrent(SessionSnapshot expected) { if (value == null || !value.sameTokens(expected)) return false; clear(); return true; }
        @Override public synchronized SessionSnapshot clear() { SessionSnapshot previous = value; value = null; return previous; }
    }
}
