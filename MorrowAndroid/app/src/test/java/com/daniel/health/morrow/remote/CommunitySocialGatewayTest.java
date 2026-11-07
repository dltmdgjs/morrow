package com.daniel.health.morrow.remote;

import static org.junit.Assert.*;
import com.daniel.health.morrow.data.CommunityState;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.InetAddress;
import java.time.Instant;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** Feed-only relationships use loopback fixtures and invented sessions, never a database. */
public final class CommunitySocialGatewayTest {
    private MockWebServer server; private MemoryStore store; private CommunityGateway gateway;
    @Before public void setup() throws Exception {
        server = new MockWebServer(); server.start(InetAddress.getByName("127.0.0.1"), 0);
        store = new MemoryStore(); seed(17); bind(Runnable::run);
    }
    @After public void close() throws Exception { server.shutdown(); }
    private void bind(Executor executor) {
        gateway = new HealthGateway(server.url("/").newBuilder().host("127.0.0.1").build().toString(), true, store, executor).community();
    }
    @Test public void followingAndPublicAuthorsUseOnlyFixedAuthenticatedRoutes() throws Exception {
        request("GET", "following?size=20", cb -> gateway.following(null, 20, cb));
        request("GET", "authors/8", cb -> gateway.author(8, cb));
        RecordedRequest following = request("PUT", "authors/8/follow", cb -> gateway.follow(8, true, cb));
        assertEquals(json("{active:true}"), JsonParser.parseString(following.getBody().readUtf8()));
        RecordedRequest unfollowing = request("PUT", "authors/8/follow", cb -> gateway.follow(8, false, cb));
        assertEquals(json("{active:false}"), JsonParser.parseString(unfollowing.getBody().readUtf8()));
    }
    @Test public void followingSupportsAllFourCategoriesAndPreservesTheLegacyWireContract() throws Exception {
        for (String category : new String[]{"ALL", "MEAL", "EXERCISE", "QUESTION"}) {
            String query = "ALL".equals(category) ? "beforeId=90&size=20" : "category=" + category + "&beforeId=90&size=20";
            RecordedRequest sent = request("GET", "following?" + query, cb -> gateway.following(category, 90L, 20, cb));
            assertEquals("ALL".equals(category) ? null : category, sent.getRequestUrl().queryParameter("category"));
        }
        RecordedRequest legacy = request("GET", "following?beforeId=90&size=20", cb -> gateway.following(90L, 20, cb));
        assertNull("The existing overload must not add a category parameter", legacy.getRequestUrl().queryParameter("category"));
    }
    @Test public void invalidCategoriesCursorsLimitsAndAuthorIdsAreRejectedBeforeNetwork() throws Exception {
        for (String category : new String[]{null, "", "CARDIO", "INTERESTS", "../posts", "meal"})
            invalid(cb -> gateway.following(category, null, 20, cb));
        invalid(cb -> gateway.following(0L, 20, cb)); invalid(cb -> gateway.following(null, 51, cb));
        invalid(cb -> gateway.author(0, cb)); invalid(cb -> gateway.follow(-1, true, cb));
        assertEquals(0, server.getRequestCount());
    }
    @Test public void lateFollowingAndAuthorErrorsCannotReachAReplacementAccount() throws Exception {
        Queued executor = new Queued(); bind(executor); AtomicInteger deliveries = new AtomicInteger();
        server.enqueue(response("{posts:[],hasMore:false,nextBeforeId:null}")); gateway.following(null, 20, count(deliveries)); take();
        Runnable following = executor.take(); seed(18); following.run(); assertEquals(0, deliveries.get());
        server.enqueue(new MockResponse().setResponseCode(403)); gateway.author(8, count(deliveries)); take();
        Runnable denied = executor.take(); seed(19); denied.run(); assertEquals(0, deliveries.get());
    }
    @Test public void failedFollowIsNotRetriedAndCancelCannotBecomeARelationshipWrite() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(503)); Result result = new Result();
        gateway.follow(8, true, result); assertEquals(503, result.error().status); assertEquals(1, server.getRequestCount()); take();
        Queued executor = new Queued(); bind(executor); AtomicInteger deliveries = new AtomicInteger();
        server.enqueue(response("{}")); retrofit2.Call<?> read = gateway.author(8, count(deliveries)); take();
        Runnable callback = executor.take(); read.cancel(); callback.run(); assertEquals(0, deliveries.get());
        assertEquals("Only explicit follow/read requests are allowed", 2, server.getRequestCount());
    }
    @Test public void communityStateSendsTheFollowingCategoryAndRejectsRetiredInterestDiscovery() throws Exception {
        AtomicReference<CommunityState> state = new AtomicReference<>(); CountDownLatch completed = new CountDownLatch(1);
        state.set(new CommunityState(gateway, () -> { if (!state.get().loading) completed.countDown(); }));
        assertThrows(IllegalArgumentException.class, () -> state.get().setFilter("MEAL", "INTERESTS"));
        assertEquals(0, server.getRequestCount()); server.enqueue(response("{posts:[],hasMore:false,nextBeforeId:null}"));
        state.get().setFilter("EXERCISE", "FOLLOWING"); assertTrue(completed.await(6, TimeUnit.SECONDS));
        assertEquals("/api/members/17/community/following?category=EXERCISE&size=20", take().getPath());
        assertEquals("EXERCISE", state.get().category); state.get().dispose();
    }
    @Test public void removedFeatureMethodsCannotBeInvokedByTheAndroidClient() {
        Set<String> retired = Set.of("topics", "updateTopics", "discover", "challenges", "participate", "groups", "group",
                "createGroup", "editGroup", "groupMembership", "closeGroup", "groupPosts", "createGroupPost");
        for (Class<?> boundary : new Class<?>[]{CommunityGateway.class, CommunityApi.class})
            for (java.lang.reflect.Method method : boundary.getDeclaredMethods())
                assertFalse(boundary.getSimpleName() + " still exposes " + method.getName(), retired.contains(method.getName()));
        assertEquals(0, server.getRequestCount());
    }
    private RecordedRequest request(String method, String path, Operation operation) throws Exception {
        server.enqueue(response("{}")); Result result = new Result(); operation.run(result); result.success();
        RecordedRequest request = take(); assertEquals(method, request.getMethod()); assertEquals("/api/members/17/community/" + path, request.getPath());
        assertEquals("Bearer social-access", request.getHeader("Authorization")); return request;
    }
    private void invalid(Operation operation) throws Exception { Result result = new Result(); operation.run(result); assertEquals(400, result.error().status); }
    private RecordedRequest take() throws Exception { RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS); assertNotNull(request); return request; }
    private void seed(long memberId) {
        JsonObject member = json("{profileCompleted:true}"); member.addProperty("id", memberId);
        JsonObject auth = new JsonObject(); auth.add("member", member); auth.addProperty("accessToken", "social-access"); auth.addProperty("refreshToken", "social-refresh");
        auth.addProperty("accessTokenExpiresAt", Instant.now().plusSeconds(600).toString()); auth.addProperty("refreshTokenExpiresAt", Instant.now().plusSeconds(3600).toString());
        store.replace(SessionSnapshot.validate(auth, null));
    }
    private static JsonObject json(String body) { return JsonParser.parseString(body).getAsJsonObject(); }
    private static MockResponse response(String body) { return new MockResponse().setHeader("Content-Type", "application/json").setBody(JsonParser.parseString(body).toString()); }
    private static HealthGateway.Callback<JsonObject> count(AtomicInteger counter) { return new HealthGateway.Callback<JsonObject>() {
        @Override public void onSuccess(JsonObject value) { counter.incrementAndGet(); }
        @Override public void onError(ApiError error) { counter.incrementAndGet(); }
    }; }
    private interface Operation { void run(HealthGateway.Callback<JsonObject> result); }
    private static final class Result implements HealthGateway.Callback<JsonObject> {
        final CountDownLatch done = new CountDownLatch(1); JsonObject value; ApiError error;
        public void onSuccess(JsonObject value) { this.value = value; done.countDown(); }
        public void onError(ApiError error) { this.error = error; done.countDown(); }
        void success() throws Exception { assertTrue(done.await(6, TimeUnit.SECONDS)); assertNull(error); assertNotNull(value); }
        ApiError error() throws Exception { assertTrue(done.await(6, TimeUnit.SECONDS)); assertNotNull(error); return error; }
    }
    private static final class Queued implements Executor {
        final BlockingQueue<Runnable> jobs = new LinkedBlockingQueue<>();
        @Override public void execute(Runnable job) { jobs.add(job); }
        Runnable take() throws Exception { Runnable task = jobs.poll(5, TimeUnit.SECONDS); assertNotNull(task); return task; }
    }
    private static final class MemoryStore implements SessionStore {
        private SessionSnapshot current;
        public synchronized SessionSnapshot current() { return current; }
        public synchronized void replace(SessionSnapshot next) { current = next; }
        public synchronized boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next) { if (current == null || !current.sameTokens(expected)) return false; current = next; return true; }
        public synchronized boolean clearIfCurrent(SessionSnapshot expected) { if (current == null || !current.sameSession(expected)) return false; current = null; return true; }
        public synchronized SessionSnapshot clear() { SessionSnapshot old = current; current = null; return old; }
    }
}
