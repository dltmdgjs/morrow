package com.daniel.health.morrow.remote;

import static org.junit.Assert.*;
import com.daniel.health.morrow.data.CommunityState;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.InetAddress;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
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

/** Only a loopback fixture and invented sessions. No app store, Google, AI, or database. */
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
    @Test public void topicsDiscoveryFollowingAndPublicAuthorsUseOnlyFixedAuthenticatedRoutes() throws Exception {
        request("GET", "topics", cb -> gateway.topics(cb));
        JsonObject topics = json("{topics:['CARDIO','FLEXIBILITY']}");
        RecordedRequest selected = request("PUT", "topics", cb -> gateway.updateTopics(topics, cb));
        assertEquals(topics, JsonParser.parseString(selected.getBody().readUtf8()));
        request("GET", "discover?beforeId=90&size=20", cb -> gateway.discover(90L, 20, cb));
        request("GET", "following?size=20", cb -> gateway.following(null, 20, cb));
        request("GET", "authors/8", cb -> gateway.author(8, cb));
        RecordedRequest following = request("PUT", "authors/8/follow", cb -> gateway.follow(8, true, cb));
        assertEquals(json("{active:true}"), JsonParser.parseString(following.getBody().readUtf8()));
    }
    @Test public void followingSupportsAllFourCategoriesAndPreservesTheLegacyWireContract() throws Exception {
        for (String category : new String[]{"ALL", "MEAL", "EXERCISE", "QUESTION"}) {
            String query = "ALL".equals(category) ? "beforeId=90&size=20" : "category=" + category + "&beforeId=90&size=20";
            RecordedRequest sent = request("GET", "following?" + query, cb -> gateway.following(category, 90L, 20, cb));
            assertEquals("ALL".equals(category) ? null : category, sent.getRequestUrl().queryParameter("category"));
        }
        RecordedRequest legacy = request("GET", "following?beforeId=90&size=20", cb -> gateway.following(90L, 20, cb));
        assertNull("The existing overload must never add a category parameter", legacy.getRequestUrl().queryParameter("category"));
    }
    @Test public void unsupportedFollowingCategoriesFailWithoutMakingAnyHttpRequest() throws Exception {
        for (String category : new String[]{null, "", "CARDIO", "INTERESTS", "../posts", "meal"})
            invalid(cb -> gateway.following(category, null, 20, cb));
        assertEquals(0, server.getRequestCount());
    }
    @Test public void challengeParticipationSendsAnExplicitCodeMondayAndDesiredState() throws Exception {
        request("GET", "challenges", cb -> gateway.challenges(cb));
        RecordedRequest participation = request("PUT", "challenges/ACTIVE_THREE_DAYS/participation",
                cb -> gateway.participate("ACTIVE_THREE_DAYS", LocalDate.of(2026, 10, 19), true, cb));
        assertEquals(json("{active:true,weekStart:'2026-10-19'}"), JsonParser.parseString(participation.getBody().readUtf8()));
        request("PUT", "challenges/STRENGTH_TWO_DAYS/participation",
                cb -> gateway.participate("STRENGTH_TWO_DAYS", LocalDate.of(2026, 10, 19), false, cb));
    }
    @Test public void groupReadMembershipEditAndCloseHaveFixedGroupScopedBoundaries() throws Exception {
        request("GET", "groups?view=RECOMMENDED&topic=STRENGTH&beforeId=40&size=20",
                cb -> gateway.groups("RECOMMENDED", "STRENGTH", 40L, 20, cb));
        request("GET", "groups?view=MINE&size=20", cb -> gateway.groups("MINE", null, null, 20, cb));
        request("GET", "groups/4", cb -> gateway.group(4, cb));
        JsonObject body = json("{name:'함께 걷기',description:'공개 모임이에요.',topic:'CARDIO'}");
        RecordedRequest edited = request("PATCH", "groups/4", cb -> gateway.editGroup(4, body, cb));
        assertEquals(body, JsonParser.parseString(edited.getBody().readUtf8()));
        RecordedRequest membership = request("PUT", "groups/4/membership", cb -> gateway.groupMembership(4, false, cb));
        assertEquals(json("{active:false}"), JsonParser.parseString(membership.getBody().readUtf8()));
        RecordedRequest closed = request("POST", "groups/4/close", cb -> gateway.closeGroup(4, cb));
        assertEquals(new JsonObject(), JsonParser.parseString(closed.getBody().readUtf8()));
        request("GET", "groups/4/posts?beforeId=100&size=20", cb -> gateway.groupPosts(4, 100L, 20, cb));
    }
    @Test public void groupAndGroupPostCreationRetainTheCallersDurableRequestId() throws Exception {
        JsonObject group = groupBody();
        RecordedRequest created = request("POST", "groups", cb -> gateway.createGroup(group, cb));
        assertEquals(group, JsonParser.parseString(created.getBody().readUtf8()));
        JsonObject post = postBody();
        RecordedRequest published = request("POST", "groups/8/posts", cb -> gateway.createGroupPost(8, post, null, cb));
        assertEquals(post, JsonParser.parseString(published.getBody().readUtf8()));
        RecordedRequest photo = request("POST", "groups/8/posts", cb -> gateway.createGroupPost(8, post, PhotoBytesConverterTest.fixture("image/jpeg"), cb));
        assertTrue(photo.getHeader("Content-Type").startsWith("multipart/form-data;"));
        String multipart = photo.getBody().readUtf8(); assertTrue(multipart.contains(post.toString()));
        assertTrue(multipart.contains("name=\"data\"")); assertTrue(multipart.contains("filename=\"community.jpg\""));
        assertFalse(multipart.contains("social-access")); assertFalse(multipart.contains("social-refresh"));
        assertFalse(multipart.contains("weight")); assertFalse(multipart.contains("email"));
    }
    @Test public void unsupportedCodesLimitsIdsAndCreationKeysAreRejectedBeforeNetwork() throws Exception {
        for (String body : new String[]{"{}", "{topics:null}", "{topics:['UNKNOWN']}", "{topics:['MEAL','MEAL']}",
                "{topics:['MEAL','CARDIO','STRENGTH','RECOVERY']}", "{topics:[true]}"}) {
            Result result = new Result(); gateway.updateTopics(json(body), result); assertEquals(400, result.error().status);
        }
        invalid(cb -> gateway.discover(0L, 20, cb)); invalid(cb -> gateway.following(null, 51, cb));
        invalid(cb -> gateway.author(0, cb)); invalid(cb -> gateway.follow(-1, true, cb));
        invalid(cb -> gateway.participate("../posts", LocalDate.of(2026, 10, 19), true, cb));
        invalid(cb -> gateway.participate("ACTIVE_THREE_DAYS", LocalDate.of(2026, 10, 20), true, cb));
        invalid(cb -> gateway.participate("STRENGTH_TWO_DAYS", null, true, cb));
        invalid(cb -> gateway.groups("SAVED", null, null, 20, cb));
        invalid(cb -> gateway.groups("ALL", "ALL", null, 20, cb));
        invalid(cb -> gateway.groupPosts(0, null, 20, cb)); invalid(cb -> gateway.closeGroup(0, cb));
        invalid(cb -> gateway.createGroup(json("{name:'모임',topic:'CARDIO'}"), cb));
        JsonObject tooLong = groupBody(); tooLong.addProperty("name", "가".repeat(41)); invalid(cb -> gateway.createGroup(tooLong, cb));
        JsonObject invalidTopic = groupBody(); invalidTopic.addProperty("topic", "GPS"); invalid(cb -> gateway.createGroup(invalidTopic, cb));
        JsonObject badDescription = groupBody(); badDescription.addProperty("description", "가".repeat(301)); invalid(cb -> gateway.editGroup(4, badDescription, cb));
        invalid(cb -> gateway.createGroupPost(8, new JsonObject(), null, cb));
        invalid(cb -> gateway.createGroupPost(8, postBody(), new byte[CommunityGateway.MAX_PHOTO_BYTES + 1], cb));
        assertEquals(0, server.getRequestCount());
    }
    @Test public void clearingAllTopicsIsExplicitAndDoesNotInferHealthInterests() throws Exception {
        RecordedRequest sent = request("PUT", "topics", cb -> gateway.updateTopics(json("{topics:[]}"), cb));
        assertEquals(json("{topics:[]}"), JsonParser.parseString(sent.getBody().readUtf8()));
        assertNull(sent.getRequestUrl().query());
    }
    @Test public void latePersonalTopicsAndGroupErrorsCannotReachAReplacementAccount() throws Exception {
        Queued executor = new Queued(); bind(executor); AtomicInteger deliveries = new AtomicInteger();
        server.enqueue(response("{selectedTopics:['CARDIO']}")); gateway.topics(count(deliveries)); take();
        Runnable topics = executor.take(); seed(18); topics.run(); assertEquals(0, deliveries.get());
        server.enqueue(new MockResponse().setResponseCode(403)); gateway.group(8, count(deliveries)); take();
        Runnable denied = executor.take(); seed(19); denied.run(); assertEquals(0, deliveries.get());
    }
    @Test public void aFailedGroupCreationIsNotRetriedAndCancelDoesNotBecomeAParticipationWrite() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(503)); Result result = new Result();
        gateway.createGroup(groupBody(), result); assertEquals(503, result.error().status); assertEquals(1, server.getRequestCount()); take();
        Queued executor = new Queued(); bind(executor); AtomicInteger deliveries = new AtomicInteger();
        server.enqueue(response("{challenges:[]}")); retrofit2.Call<?> read = gateway.challenges(count(deliveries)); take();
        Runnable callback = executor.take(); read.cancel(); callback.run(); assertEquals(0, deliveries.get());
        assertEquals("Only explicit create/read requests are allowed", 2, server.getRequestCount());
    }
    @Test public void communityStateKeepsLegacyInterestNormalizationButSendsTheFollowingCategory() throws Exception {
        AtomicReference<CommunityState> state = new AtomicReference<>(); AtomicReference<CountDownLatch> completed = new AtomicReference<>(new CountDownLatch(1));
        state.set(new CommunityState(gateway, () -> { if (!state.get().loading) completed.get().countDown(); }));
        server.enqueue(response("{posts:[],hasMore:false,nextBeforeId:null}"));
        state.get().setFilter("MEAL", "INTERESTS"); assertTrue(completed.get().await(6, TimeUnit.SECONDS));
        assertEquals("/api/members/17/community/discover?size=20", take().getPath()); assertEquals("ALL", state.get().category);
        completed.set(new CountDownLatch(1)); server.enqueue(response("{posts:[],hasMore:false,nextBeforeId:null}"));
        state.get().setFilter("EXERCISE", "FOLLOWING"); assertTrue(completed.get().await(6, TimeUnit.SECONDS));
        assertEquals("/api/members/17/community/following?category=EXERCISE&size=20", take().getPath()); assertEquals("EXERCISE", state.get().category);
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
    private static JsonObject groupBody() { JsonObject body = json("{name:'함께 걷기',description:'일주일에 세 번 같이 걸어요.',topic:'CARDIO'}"); body.addProperty("clientRequestId", UUID.randomUUID().toString()); return body; }
    private static JsonObject postBody() { JsonObject body = json("{category:'EXERCISE',text:'공개 운동 기록입니다.',recordType:'EXERCISE',recordIds:[21,22],shareDuration:false}"); body.addProperty("clientRequestId", UUID.randomUUID().toString()); return body; }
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
