package com.daniel.health.morrow.remote;

import com.daniel.health.morrow.data.NearbySearchRadius;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.InetAddress;
import java.time.Instant;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import static org.junit.Assert.*;

/** Both endpoint contracts are verified against loopback only, with synthetic identity and location. */
public final class NearbyRadiusGatewayTest {
    private MockWebServer server;
    private MemoryStore store;
    private HealthGateway gateway;

    @Before public void setUp() throws Exception {
        server = new MockWebServer();
        server.start(InetAddress.getByName("127.0.0.1"), 0);
        store = new MemoryStore();
        gateway = new HealthGateway(server.url("/").newBuilder().host("127.0.0.1").build().toString(),
                true, store, Runnable::run);
        store.replace(SessionSnapshot.validate(authentication(), null));
    }

    @After public void tearDown() throws Exception { server.shutdown(); }

    @Test public void eachSelectableRadiusIsSerializedExactlyForPersonalizedSearch() throws Exception {
        assertChoices(true, "/api/members/17/nearby-restaurants/recommendations");
    }

    @Test public void eachSelectableRadiusIsSerializedExactlyForTheLegacySearch() throws Exception {
        assertChoices(false, "/api/members/17/nearby-restaurants");
    }

    @Test public void outOfServerRangeRadiiAreRejectedBeforeEitherRouteReachesTheNetwork() throws Exception {
        for (int radius : new int[]{Integer.MIN_VALUE, -1, 0, 99, 5001, Integer.MAX_VALUE}) {
            for (boolean personalized : new boolean[]{false, true}) {
                Result result = new Result();
                search(personalized, radius, result);
                assertEquals(400, result.failure().status);
            }
        }
        assertEquals(0, server.getRequestCount());
    }

    @Test public void radiusChoiceNeverPersistsCoordinatesOrMutatesTheSavedMember() throws Exception {
        String before = gateway.currentMember().toString();
        for (int radius : new int[]{100, 5000}) {
            server.enqueue(json("{\"restaurants\":[]}"));
            Result result = new Result();
            search(true, radius, result);
            result.success();
            take();
        }
        assertEquals(before, gateway.currentMember().toString());
        assertFalse(store.current().member.has("latitude"));
        assertFalse(store.current().member.has("longitude"));
        assertFalse(store.current().member.has("radiusMeters"));
    }

    private void assertChoices(boolean personalized, String path) throws Exception {
        for (int radius : NearbySearchRadius.optionsMeters()) {
            server.enqueue(json("{\"restaurants\":[]}"));
            Result result = new Result();
            search(personalized, radius, result);
            result.success();
            RecordedRequest request = take();
            assertEquals("POST", request.getMethod());
            assertEquals(path, request.getPath());
            assertNull("Coordinates and radius must not be copied into a URL", request.getRequestUrl().query());
            assertEquals("Bearer radius-test-access", request.getHeader("Authorization"));
            JsonObject body = JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject();
            assertEquals(4, body.size());
            assertEquals(radius, body.get("radiusMeters").getAsInt());
            assertEquals(8, body.get("maxResults").getAsInt());
            assertEquals(37.5, body.get("latitude").getAsDouble(), 0);
            assertEquals(127.0, body.get("longitude").getAsDouble(), 0);
        }
        assertEquals(NearbySearchRadius.optionsMeters().length, server.getRequestCount());
    }

    private void search(boolean personalized, int radius, Result result) {
        if (personalized) gateway.nearbyRestaurantRecommendations(37.5, 127.0, radius, 8, result);
        else gateway.nearbyRestaurants(37.5, 127.0, radius, 8, result);
    }

    private RecordedRequest take() throws Exception {
        RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
        assertNotNull("Expected one explicit search request", request);
        return request;
    }

    private static MockResponse json(String value) {
        return new MockResponse().addHeader("Content-Type", "application/json").setBody(value);
    }

    private static JsonObject authentication() {
        JsonObject member = new JsonObject();
        member.addProperty("id", 17);
        member.addProperty("name", "반경 테스트 회원");
        member.addProperty("email", "radius@example.invalid");
        member.addProperty("profileCompleted", false);
        JsonObject response = new JsonObject();
        response.add("member", member);
        response.addProperty("accessToken", "radius-test-access");
        response.addProperty("refreshToken", "radius-test-refresh");
        response.addProperty("accessTokenExpiresAt", Instant.now().plusSeconds(600).toString());
        response.addProperty("refreshTokenExpiresAt", Instant.now().plusSeconds(3600).toString());
        return response;
    }

    private static final class Result implements HealthGateway.Callback<JsonObject> {
        private final CountDownLatch done = new CountDownLatch(1);
        private volatile ApiError error;
        @Override public void onSuccess(JsonObject value) { done.countDown(); }
        @Override public void onError(ApiError failure) { error = failure; done.countDown(); }
        void success() throws Exception { await(); assertNull(error == null ? "" : error.code, error); }
        ApiError failure() throws Exception { await(); assertNotNull("Expected a controlled API failure", error); return error; }
        private void await() throws Exception { assertTrue("API callback timed out", done.await(8, TimeUnit.SECONDS)); }
    }

    private static final class MemoryStore implements SessionStore {
        private SessionSnapshot value;
        @Override public synchronized SessionSnapshot current() { return value; }
        @Override public synchronized void replace(SessionSnapshot next) { value = next; }
        @Override public synchronized boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next) {
            if (value == null || !value.sameTokens(expected)) return false;
            value = next; return true;
        }
        @Override public synchronized boolean clearIfCurrent(SessionSnapshot expected) {
            if (value == null || !value.sameTokens(expected)) return false;
            value = null; return true;
        }
        @Override public synchronized SessionSnapshot clear() { SessionSnapshot previous = value; value = null; return previous; }
        @Override public boolean lastClearWasPersistent() { return true; }
    }
}
