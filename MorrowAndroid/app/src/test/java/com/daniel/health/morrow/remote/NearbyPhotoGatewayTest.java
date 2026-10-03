package com.daniel.health.morrow.remote;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.InetAddress;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.Buffer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;

/** Loopback only, synthetic members and images. No Google service or device secret is accessed. */
public final class NearbyPhotoGatewayTest {
    private MockWebServer server;
    private MemoryStore store;
    private HealthGateway gateway;
    private static final String NAME = "places/fixture-place/photos/fixture-photo";
    @Before public void setup() throws Exception {
        server = new MockWebServer(); server.start(InetAddress.getByName("127.0.0.1"), 0);
        store = new MemoryStore();
        gateway = new HealthGateway(server.url("/").newBuilder().host("127.0.0.1").build().toString(), true, store, Runnable::run);
        store.replace(SessionSnapshot.validate(authentication(), null));
    }
    @After public void close() throws Exception { server.shutdown(); }

    @Test public void binaryPhotoUsesAuthenticatedMemberPathAndOnlyPhotoNameBody() throws Exception {
        byte[] bytes = PhotoBytesConverterTest.fixture("image/png");
        server.enqueue(new MockResponse().setHeader("Content-Type", "image/png").setHeader("Cache-Control", "no-store")
                .setBody(new Buffer().write(bytes)));
        Result result = new Result(); gateway.nearbyRestaurantPhoto(NAME, result);
        assertArrayEquals(bytes, result.success());
        RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS); assertNotNull(request);
        assertEquals("POST", request.getMethod()); assertEquals("/api/members/17/nearby-restaurants/photo", request.getPath());
        assertNull(request.getRequestUrl().query()); assertEquals("Bearer fixture-photo-access", request.getHeader("Authorization"));
        JsonObject body = JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject();
        assertEquals(1, body.size()); assertEquals(NAME, body.get("photoName").getAsString());
        assertFalse(gateway.currentMember().has("photoName"));
    }
    @Test public void arbitraryUrlsTraversalAndInvalidNamesNeverReachNetwork() throws Exception {
        for (String value : new String[]{null, "", "https://example.com/image", "places/fixture/photos/../secret",
                "places/fixture/photos/a?key=secret", "places/fixture/photos/%2F", "places/fixture/photos/" + "a".repeat(2049)}) {
            Result result = new Result(); gateway.nearbyRestaurantPhoto(value, result);
            assertEquals(400, result.failure().status);
        }
        assertEquals(0, server.getRequestCount());
    }
    @Test public void noSessionCannotFetchEvenAWellFormedPhoto() throws Exception {
        store.clear(); Result result = new Result(); gateway.nearbyRestaurantPhoto(NAME, result);
        assertTrue(result.failure().isUnauthorized()); assertEquals(0, server.getRequestCount());
    }
    @Test public void providerFailureDoesNotReplayOrClearTheExistingMember() throws Exception {
        String before = gateway.currentMember().toString();
        server.enqueue(new MockResponse().setResponseCode(503).setHeader("Content-Type", "application/json")
                .setBody("{\"message\":\"사진을 불러오지 못했어요.\"}"));
        Result result = new Result(); gateway.nearbyRestaurantPhoto(NAME, result);
        assertEquals(503, result.failure().status); assertEquals(1, server.getRequestCount());
        assertEquals(before, gateway.currentMember().toString());
    }
    @Test public void malformedImageBecomesLocalPhotoFailureNotSuccess() throws Exception {
        server.enqueue(new MockResponse().setHeader("Content-Type", "image/png").setBody("untrusted response"));
        Result result = new Result(); gateway.nearbyRestaurantPhoto(NAME, result);
        assertEquals("NETWORK_ERROR", result.failure().code); assertEquals(1, server.getRequestCount());
    }
    @Test public void decodeGuardSurvivesRefreshButRejectsSameMemberRelogin() {
        BooleanSupplier valid = gateway.sessionValidity(); assertTrue(valid.getAsBoolean());
        SessionSnapshot previous = store.current(); store.replace(SessionSnapshot.validate(authentication(), previous));
        assertTrue(valid.getAsBoolean());
        store.replace(SessionSnapshot.validate(authentication(), null));
        assertFalse(valid.getAsBoolean()); assertTrue(gateway.sessionValidity().getAsBoolean());
        store.clear(); assertFalse(gateway.sessionValidity().getAsBoolean());
    }
    private static JsonObject authentication() {
        JsonObject member = new JsonObject(); member.addProperty("id", 17); member.addProperty("name", "Photo fixture");
        member.addProperty("email", "photo@example.invalid"); member.addProperty("profileCompleted", false);
        JsonObject auth = new JsonObject(); auth.add("member", member); auth.addProperty("accessToken", "fixture-photo-access");
        auth.addProperty("refreshToken", "fixture-photo-refresh");
        auth.addProperty("accessTokenExpiresAt", Instant.now().plusSeconds(600).toString());
        auth.addProperty("refreshTokenExpiresAt", Instant.now().plusSeconds(3600).toString()); return auth;
    }
    private static final class Result implements HealthGateway.Callback<byte[]> {
        private final CountDownLatch latch = new CountDownLatch(1);
        private volatile byte[] value; private volatile ApiError error;
        @Override public void onSuccess(byte[] result) { value = result; latch.countDown(); }
        @Override public void onError(ApiError failure) { error = failure; latch.countDown(); }
        byte[] success() throws Exception { await(); assertNull(error); assertNotNull(value); return value; }
        ApiError failure() throws Exception { await(); assertNull(value); assertNotNull(error); return error; }
        private void await() throws Exception { assertTrue(latch.await(8, TimeUnit.SECONDS)); }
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
        @Override public synchronized SessionSnapshot clear() { SessionSnapshot old = value; value = null; return old; }
        @Override public boolean lastClearWasPersistent() { return true; }
    }
}
