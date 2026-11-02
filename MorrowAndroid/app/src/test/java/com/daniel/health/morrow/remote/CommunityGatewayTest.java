package com.daniel.health.morrow.remote;

import static org.junit.Assert.*;
import com.google.gson.JsonArray;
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
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okio.Buffer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;

/** Loopback HTTP and generated sessions only. No device, real account, or external API. */
public final class CommunityGatewayTest {
    private MockWebServer server;
    private MemoryStore store;
    private HealthGateway owner;
    private CommunityGateway community;
    @Before public void setup() throws Exception {
        server = new MockWebServer(); server.start(InetAddress.getByName("127.0.0.1"), 0);
        store = new MemoryStore(); seed(17, null); bind(Runnable::run);
    }
    @After public void close() throws Exception { server.shutdown(); }
    private void bind(Executor callbacks) {
        owner = new HealthGateway(server.url("/").newBuilder().host("127.0.0.1").build().toString(), true, store, callbacks);
        community = owner.community();
    }
    @Test public void feedUsesOnlyTheCurrentMemberAndExplicitFilterAndCursor() throws Exception {
        server.enqueue(json("{\"posts\":[],\"hasMore\":false,\"nextBeforeId\":null}"));
        Result<JsonObject> result = new Result<>(); community.feed("MEAL", "SAVED", 90L, 20, result); result.success();
        RecordedRequest request = take(); assertEquals("GET", request.getMethod());
        assertEquals("/api/members/17/community/posts?category=MEAL&view=SAVED&beforeId=90&size=20", request.getPath());
        assertEquals("Bearer community-access", request.getHeader("Authorization"));
        assertFalse(request.getPath().contains("email")); assertFalse(request.getPath().contains("token"));
    }
    @Test public void postAndCommentRequestsRetainTheCallersDurableRequestKey() throws Exception {
        JsonObject body = writeBody(); body.addProperty("category", "QUESTION"); body.addProperty("text", "운동에 대한 질문이에요.");
        server.enqueue(json("{\"id\":31}")); Result<JsonObject> post = new Result<>(); community.createPost(body, null, post); post.success();
        assertEquals(body, JsonParser.parseString(take().getBody().readUtf8()));
        server.enqueue(json("{\"id\":32}")); Result<JsonObject> comment = new Result<>(); community.addComment(31, body, comment); comment.success();
        RecordedRequest request = take(); assertEquals("/api/members/17/community/posts/31/comments", request.getPath());
        assertEquals(body.get("clientRequestId"), JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject().get("clientRequestId"));
    }
    @Test public void explicitAnonymityChoicesKeepTheirBooleanValueAndDurableKeyOnEveryCreatePath() throws Exception {
        for (boolean anonymous : new boolean[]{false, true}) {
            JsonObject body = writeBody(); body.addProperty("category", "QUESTION"); body.addProperty("text", "테스트 질문");
            body.addProperty("anonymous", anonymous);
            expectBody("POST", "posts", body, cb -> community.createPost(body, null, cb));
            expectBody("POST", "posts/31/comments", body, cb -> community.addComment(31, body, cb));
            expectBody("POST", "groups/8/posts", body, cb -> community.createGroupPost(8, body, null, cb));
            assertEquals(anonymous, body.get("anonymous").getAsBoolean());
        }
    }
    @Test public void anonymityIsPreservedInPhotoJsonAndOptionalEditPayloads() throws Exception {
        JsonObject body = writeBody(); body.addProperty("anonymous", false);
        server.enqueue(json("{\"id\":31}")); Result<JsonObject> post = new Result<>();
        community.createPost(body, PhotoBytesConverterTest.fixture("image/jpeg"), post); post.success();
        assertTrue(take().getBody().readUtf8().contains(body.toString()));
        server.enqueue(json("{\"id\":32}")); Result<JsonObject> group = new Result<>();
        community.createGroupPost(8, body, PhotoBytesConverterTest.fixture("image/jpeg"), group); group.success();
        RecordedRequest groupRequest = take(); assertEquals("/api/members/17/community/groups/8/posts", groupRequest.getPath());
        assertTrue(groupRequest.getBody().readUtf8().contains(body.toString()));
        JsonObject edit = new JsonObject(); edit.addProperty("text", "수정한 내용"); edit.addProperty("anonymous", true);
        expectBody("PATCH", "posts/31", edit, cb -> community.editPost(31, edit, cb));
        expectBody("PATCH", "comments/32", edit, cb -> community.editComment(32, edit, cb));
        edit.remove("anonymous");
        expectBody("PATCH", "posts/31", edit, cb -> community.editPost(31, edit, cb));
        expectBody("PATCH", "comments/32", edit, cb -> community.editComment(32, edit, cb));
    }
    @Test public void malformedAnonymityNeverReachesAnyPostOrCommentWriteEndpoint() throws Exception {
        for (String malformed : new String[]{"null", "\"true\"", "1", "{}", "[]"}) {
            JsonObject body = writeBody(); body.add("anonymous", JsonParser.parseString(malformed));
            Result<JsonObject> post = new Result<>(); community.createPost(body, null, post); assertEquals(400, post.failure().status);
            Result<JsonObject> group = new Result<>(); community.createGroupPost(8, body, null, group); assertEquals(400, group.failure().status);
            Result<JsonObject> comment = new Result<>(); community.addComment(31, body, comment); assertEquals(400, comment.failure().status);
            Result<JsonObject> postEdit = new Result<>(); community.editPost(31, body, postEdit); assertEquals(400, postEdit.failure().status);
            Result<JsonObject> commentEdit = new Result<>(); community.editComment(32, body, commentEdit); assertEquals(400, commentEdit.failure().status);
        }
        assertEquals(0, server.getRequestCount());
    }
    @Test public void photoPostUsesJsonDataAndJpegPartsWithoutCredentialsInItsBody() throws Exception {
        JsonObject body = writeBody(); body.addProperty("category", "MEAL"); body.addProperty("recordType", "FOOD"); body.addProperty("recordId", 22);
        body.addProperty("shareNutrition", false); body.addProperty("shareDuration", false);
        server.enqueue(json("{\"id\":31}")); Result<JsonObject> result = new Result<>();
        community.createPost(body, PhotoBytesConverterTest.fixture("image/jpeg"), result); result.success();
        RecordedRequest request = take(); assertTrue(request.getHeader("Content-Type").startsWith("multipart/form-data;"));
        String encoded = request.getBody().readUtf8();
        assertTrue(encoded.contains("name=\"data\"")); assertTrue(encoded.contains("Content-Type: application/json; charset=utf-8"));
        assertTrue(encoded.contains(body.toString())); assertTrue(encoded.contains("filename=\"community.jpg\""));
        assertFalse(encoded.contains("community-access")); assertFalse(encoded.contains("community-refresh"));
        assertFalse(encoded.contains("weight")); assertFalse(encoded.contains("email"));
    }
    @Test public void reactionsBookmarksBlocksAndDeletesHaveFixedMemberScopedRoutes() throws Exception {
        expect("PUT", "posts/5/cheer", cb -> community.cheer(5, true, cb));
        expect("PUT", "posts/5/bookmark", cb -> community.bookmark(5, false, cb));
        expect("PUT", "blocks/3", cb -> community.setBlocked(3, true, cb));
        expect("PATCH", "posts/5", cb -> community.editPost(5, new JsonObject(), cb));
        expect("PATCH", "comments/6", cb -> community.editComment(6, new JsonObject(), cb));
        server.enqueue(new MockResponse().setResponseCode(204)); Result<Void> deleted = new Result<>(); community.deletePost(5, deleted); deleted.success();
        assertEquals("DELETE", take().getMethod());
        server.enqueue(new MockResponse().setResponseCode(204)); Result<Void> comment = new Result<>(); community.deleteComment(6, comment); comment.success();
        assertEquals("/api/members/17/community/comments/6", take().getPath());
    }
    @Test public void privacyHidingUsesContentIdsAndOnlyTheViewersOpaqueRelationForRestore() throws Exception {
        JsonObject enabled = new JsonObject(); enabled.addProperty("active", true);
        JsonObject disabled = new JsonObject(); disabled.addProperty("active", false);
        expectBody("PUT", "posts/5/hidden", enabled, cb -> community.hidePost(5, true, cb));
        expectBody("PUT", "comments/6/anonymous-hidden", disabled, cb -> community.hideAnonymousComments(6, false, cb));
        server.enqueue(json("{\"entries\":[{\"id\":99,\"kind\":\"ANONYMOUS_COMMENTS\",\"postId\":5,\"label\":\"익명1의 댓글\"}]}"));
        Result<JsonObject> hidden = new Result<>(); community.hidden(hidden);
        JsonObject entry = hidden.success().getAsJsonArray("entries").get(0).getAsJsonObject();
        assertEquals(99, entry.get("id").getAsLong()); assertFalse(entry.has("authorId"));
        RecordedRequest listing = take(); assertEquals("GET", listing.getMethod());
        assertEquals("/api/members/17/community/hidden", listing.getPath());
        assertEquals("Bearer community-access", listing.getHeader("Authorization"));
        server.enqueue(new MockResponse().setResponseCode(204)); Result<Void> restored = new Result<>();
        community.unhide(99, restored); assertNull(restored.success());
        RecordedRequest restore = take(); assertEquals("DELETE", restore.getMethod());
        assertEquals("/api/members/17/community/hidden/99", restore.getPath());
        assertEquals("Bearer community-access", restore.getHeader("Authorization")); assertEquals(0, restore.getBodySize());
    }
    @Test public void hidingRejectsInvalidIdsAndNeverUsesMaskedZeroAsAnAuthorId() throws Exception {
        Result<JsonObject> post = new Result<>(); community.hidePost(0, true, post); assertEquals(400, post.failure().status);
        Result<JsonObject> comment = new Result<>(); community.hideAnonymousComments(-1, true, comment); assertEquals(400, comment.failure().status);
        Result<Void> restore = new Result<>(); community.unhide(0, restore); assertEquals(400, restore.failure().status);
        Result<JsonObject> block = new Result<>(); community.setBlocked(0, true, block); assertEquals(400, block.failure().status);
        assertEquals(0, server.getRequestCount());
    }
    @Test public void exercisePlanImportRequiresAnExplicitCatalogAndNeverAutoCompletes() throws Exception {
        JsonObject plan = writeBody(); plan.addProperty("date", "2026-10-25"); plan.addProperty("exerciseMasterId", 12); plan.addProperty("durationMinutes", 20);
        server.enqueue(json("{\"plans\":[]}")); Result<JsonObject> planResult = new Result<>(); community.importPlan(4, plan, planResult); planResult.success();
        RecordedRequest planRequest = take();
        assertEquals("/api/members/17/community/posts/4/plan", planRequest.getPath());
        assertEquals(plan, JsonParser.parseString(planRequest.getBody().readUtf8()));
        assertEquals(1, server.getRequestCount());
        server.enqueue(json("{\"plans\":[]}")); Result<JsonObject> complete = new Result<>(); community.completePlan(7, LocalDate.of(2026, 10, 25), complete); complete.success();
        RecordedRequest request = take(); assertEquals("/api/members/17/community/plans/7/complete", request.getPath());
        JsonObject body = JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject();
        assertEquals(1, body.size()); assertEquals("2026-10-25", body.get("date").getAsString());
    }
    @Test public void clientExposesNoCommunityMealImportBoundary() {
        for (java.lang.reflect.Method method : CommunityGateway.class.getDeclaredMethods()) assertNotEquals("importMeal", method.getName());
        for (java.lang.reflect.Method method : CommunityApi.class.getDeclaredMethods()) assertNotEquals("importMeal", method.getName());
        assertEquals(0, server.getRequestCount());
    }
    @Test public void multipleSelectedExercisesUseRecordIdsWithoutDuplicatingTheLegacyField() throws Exception {
        JsonObject body = writeBody(); body.addProperty("category", "EXERCISE"); body.addProperty("recordType", "EXERCISE");
        JsonArray ids = new JsonArray(); ids.add(21); ids.add(22); body.add("recordIds", ids);
        body.addProperty("shareDuration", true);
        server.enqueue(json("{\"id\":31,\"records\":[]}")); Result<JsonObject> result = new Result<>();
        community.createPost(body, null, result); result.success();
        JsonObject sent = JsonParser.parseString(take().getBody().readUtf8()).getAsJsonObject();
        assertEquals(body, sent); assertFalse(sent.has("recordId"));
    }
    @Test public void fullPostEditKeepsTheCallersActionsAndExpectedVersionInJson() throws Exception {
        JsonObject body = new JsonObject(); body.addProperty("text", "수정한 운동 기록"); body.addProperty("category", "EXERCISE");
        body.addProperty("recordAction", "REPLACE"); body.addProperty("recordType", "EXERCISE");
        body.add("recordIds", JsonParser.parseString("[21,22]")); body.addProperty("shareDuration", true);
        body.addProperty("imageAction", "REMOVE"); body.addProperty("expectedUpdatedAt", "2026-10-25T03:20:11Z");
        server.enqueue(json("{\"id\":31}")); Result<JsonObject> result = new Result<>();
        community.editPost(31, body, null, result); result.success();
        RecordedRequest sent = take(); assertEquals("PATCH", sent.getMethod());
        assertEquals("/api/members/17/community/posts/31", sent.getPath());
        assertTrue(sent.getHeader("Content-Type").startsWith("application/json"));
        assertEquals(body, JsonParser.parseString(sent.getBody().readUtf8()));
    }
    @Test public void fullPhotoEditUsesMultipartPatchAtTheSameAuthenticatedPostPath() throws Exception {
        JsonObject body = new JsonObject(); body.addProperty("text", "사진과 기록을 수정했어요.");
        body.addProperty("recordAction", "REMOVE"); body.addProperty("imageAction", "REPLACE");
        body.addProperty("expectedUpdatedAt", "2026-10-25T03:20:11Z");
        server.enqueue(json("{\"id\":31}")); Result<JsonObject> result = new Result<>();
        community.editPost(31, body, PhotoBytesConverterTest.fixture("image/jpeg"), result); result.success();
        RecordedRequest request = take(); assertEquals("PATCH", request.getMethod());
        assertEquals("/api/members/17/community/posts/31", request.getPath());
        assertEquals("Bearer community-access", request.getHeader("Authorization"));
        assertTrue(request.getHeader("Content-Type").startsWith("multipart/form-data;"));
        String multipart = request.getBody().readUtf8(); assertTrue(multipart.contains(body.toString()));
        assertTrue(multipart.contains("name=\"data\"")); assertTrue(multipart.contains("filename=\"community.jpg\""));
        assertFalse(multipart.contains("community-access")); assertFalse(multipart.contains("community-refresh"));
    }
    @Test public void ambiguousOversizedDuplicateAndFoodMultiRecordSelectionsNeverReachNetwork() throws Exception {
        for (String selection : new String[]{"[]", "[1,1]", "[0]", "[-2]", "[1.5]", "['1']", "[1,2,3,4,5,6,7,8,9,10,11]"}) {
            JsonObject body = writeBody(); body.addProperty("recordType", "EXERCISE"); body.add("recordIds", JsonParser.parseString(selection));
            Result<JsonObject> result = new Result<>(); community.createPost(body, null, result); assertEquals(400, result.failure().status);
        }
        JsonObject both = writeBody(); both.addProperty("recordId", 5); both.add("recordIds", JsonParser.parseString("[5]"));
        Result<JsonObject> ambiguous = new Result<>(); community.createPost(both, null, ambiguous); assertEquals(400, ambiguous.failure().status);
        JsonObject foods = new JsonObject(); foods.addProperty("recordType", "FOOD"); foods.add("recordIds", JsonParser.parseString("[5,6]"));
        Result<JsonObject> foodEdit = new Result<>(); community.editPost(4, foods, foodEdit); assertEquals(400, foodEdit.failure().status);
        Result<JsonObject> badPhoto = new Result<>(); community.editPost(4, new JsonObject(), new byte[CommunityGateway.MAX_PHOTO_BYTES + 1], badPhoto);
        assertEquals(400, badPhoto.failure().status); assertEquals(0, server.getRequestCount());
    }
    @Test public void unavailablePhotoEditIsNotAutomaticallyRetried() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(503)); Result<JsonObject> result = new Result<>();
        community.editPost(9, new JsonObject(), PhotoBytesConverterTest.fixture("image/jpeg"), result);
        assertEquals(503, result.failure().status); assertEquals(1, server.getRequestCount()); assertEquals("PATCH", take().getMethod());
    }
    @Test public void moderationAndReadEndpointsRemainAuthenticated() throws Exception {
        expect("GET", "me", cb -> community.me(cb));
        expect("PUT", "profile", cb -> community.profile(new JsonObject(), cb));
        expect("GET", "posts/4", cb -> community.detail(4, cb));
        expect("GET", "blocks", cb -> community.blocks(cb));
        expect("POST", "reports", cb -> community.report(new JsonObject(), cb));
        expect("POST", "reports/3/resolve", cb -> community.resolveReport(3, "HIDE_POST", cb));
        server.enqueue(json("{\"reports\":[]}")); Result<JsonObject> reports = new Result<>(); community.reports(null, 20, reports); reports.success();
        assertEquals("/api/members/17/community/reports?size=20", take().getPath());
        server.enqueue(json("{\"comments\":[]}")); Result<JsonObject> comments = new Result<>(); community.comments(4, 22L, 20, comments); comments.success();
        assertEquals("/api/members/17/community/posts/4/comments?beforeId=22&size=20", take().getPath());
        server.enqueue(json("{\"plans\":[]}")); Result<JsonObject> plans = new Result<>(); community.plans(LocalDate.of(2026, 10, 25), plans); plans.success();
        assertEquals("/api/members/17/community/plans?date=2026-10-25", take().getPath());
    }
    @Test public void invalidIdsPagesKeysAndImagesAreRejectedWithoutNetwork() throws Exception {
        Result<JsonObject> id = new Result<>(); community.detail(0, id); assertEquals(400, id.failure().status);
        Result<JsonObject> size = new Result<>(); community.feed("ALL", "ALL", null, 51, size); assertEquals(400, size.failure().status);
        Result<JsonObject> filter = new Result<>(); community.feed("../weights", "ALL", null, 20, filter); assertEquals(400, filter.failure().status);
        Result<JsonObject> body = new Result<>(); community.createPost(new JsonObject(), null, body); assertEquals(400, body.failure().status);
        for (byte[] invalid : new byte[][] {new byte[0], PhotoBytesConverterTest.fixture("image/png"), new byte[CommunityGateway.MAX_PHOTO_BYTES + 1]}) {
            Result<JsonObject> result = new Result<>(); community.createPost(writeBody(), invalid, result); assertEquals(400, result.failure().status);
        }
        assertEquals(0, server.getRequestCount());
    }
    @Test public void unavailableMutationDoesNotReplayOrChangeTheSession() throws Exception {
        SessionSnapshot before = store.current(); server.enqueue(new MockResponse().setResponseCode(503));
        Result<JsonObject> result = new Result<>(); community.createPost(writeBody(), null, result);
        assertEquals(503, result.failure().status); assertSame(before, store.current()); assertEquals(1, server.getRequestCount());
    }
    @Test public void imagesOverTheOrdinaryPhotoLimitRemainBoundedAndUseAuthenticatedFixedPath() throws Exception {
        byte[] bytes = new byte[PhotoBytesConverter.MAX_BYTES + 20]; bytes[0] = (byte)255; bytes[1] = (byte)216; bytes[2] = (byte)255;
        server.enqueue(new MockResponse().setHeader("Content-Type", "image/jpeg").setBody(new Buffer().write(bytes)));
        Result<byte[]> result = new Result<>(); community.image(51, result); assertArrayEquals(bytes, result.success());
        RecordedRequest request = take(); assertEquals("/api/members/17/community/posts/51/image", request.getPath());
        assertEquals("Bearer community-access", request.getHeader("Authorization")); assertNull(request.getRequestUrl().query());
    }
    @Test public void lateSuccessAndFailureAfterAccountReplacementAreNotDelivered() throws Exception {
        QueuedExecutor callbacks = new QueuedExecutor(); bind(callbacks); AtomicInteger delivered = new AtomicInteger();
        server.enqueue(json("{\"posts\":[]}")); community.feed("ALL", "ALL", null, 20, count(delivered)); take();
        Runnable staleSuccess = callbacks.take(); seed(18, null); staleSuccess.run(); assertEquals(0, delivered.get());
        server.enqueue(new MockResponse().setResponseCode(503)); community.feed("ALL", "ALL", null, 20, count(delivered)); take();
        Runnable staleError = callbacks.take(); seed(19, null); staleError.run(); assertEquals(0, delivered.get());
    }
    @Test public void lateHiddenListMutationAndRestoreCallbacksCannotEnterAnotherLogin() throws Exception {
        QueuedExecutor callbacks = new QueuedExecutor(); bind(callbacks); AtomicInteger delivered = new AtomicInteger();
        server.enqueue(json("{\"entries\":[]}")); community.hidden(count(delivered)); take();
        Runnable oldList = callbacks.take(); seed(18, null); oldList.run(); assertEquals(0, delivered.get());
        server.enqueue(new MockResponse().setResponseCode(503)); community.hideAnonymousComments(6, true, count(delivered)); take();
        Runnable oldMutation = callbacks.take(); seed(19, null); oldMutation.run(); assertEquals(0, delivered.get());
        server.enqueue(new MockResponse().setResponseCode(204));
        community.unhide(99, new HealthGateway.Callback<Void>() {
            public void onSuccess(Void value) { delivered.incrementAndGet(); }
            public void onError(ApiError error) { delivered.incrementAndGet(); }
        });
        take(); Runnable oldRestore = callbacks.take(); seed(19, null); oldRestore.run(); assertEquals(0, delivered.get());
    }
    @Test public void sameMemberReloginBlocksAlreadyQueuedImageAndInvalidatesDecodeGuard() throws Exception {
        QueuedExecutor callbacks = new QueuedExecutor(); bind(callbacks); AtomicInteger delivered = new AtomicInteger();
        java.util.function.BooleanSupplier guard = community.sessionValidity(); assertTrue(guard.getAsBoolean());
        server.enqueue(new MockResponse().setHeader("Content-Type", "image/jpeg").setBody(new Buffer().write(PhotoBytesConverterTest.fixture("image/jpeg"))));
        community.image(5, new HealthGateway.Callback<byte[]>() { public void onSuccess(byte[] b) { delivered.incrementAndGet(); } public void onError(ApiError e) { delivered.incrementAndGet(); }});
        take(); Runnable stale = callbacks.take(); seed(17, null); stale.run(); assertEquals(0, delivered.get()); assertFalse(guard.getAsBoolean());
    }
    @Test public void refreshReplayRetainsTheSamePostBodyAndDurableKey() throws Exception {
        SessionSnapshot previous = store.current();
        server.enqueue(new MockResponse().setResponseCode(401));
        server.enqueue(json(authentication(17, "rotated").toString())); server.enqueue(json("{\"id\":41}"));
        JsonObject body = writeBody(); body.addProperty("anonymous", false);
        Result<JsonObject> result = new Result<>(); community.createPost(body, null, result); result.success();
        RecordedRequest first = take(), refresh = take(), replay = take();
        assertEquals("/api/auth/refresh", refresh.getPath()); assertEquals(first.getPath(), replay.getPath());
        String firstBody = first.getBody().readUtf8(), replayBody = replay.getBody().readUtf8();
        assertEquals(firstBody, replayBody); assertEquals(body, JsonParser.parseString(replayBody));
        assertFalse(JsonParser.parseString(replayBody).getAsJsonObject().get("anonymous").getAsBoolean());
        assertTrue(previous.sameSession(store.current()));
        assertEquals("Bearer community-access-rotated", replay.getHeader("Authorization")); assertEquals(3, server.getRequestCount());
    }
    @Test public void rejectedRefreshSurfacesAuthFailureWithoutForwardingTheUntrustedBody() throws Exception {
        server.enqueue(new MockResponse().setResponseCode(401)); server.enqueue(new MockResponse().setResponseCode(401));
        Result<JsonObject> result = new Result<>(); community.me(result); assertTrue(result.failure().isUnauthorized());
        assertNull(store.current()); assertEquals(2, server.getRequestCount());
    }
    @Test public void unauthenticatedRequestsNeverReachNetwork() throws Exception {
        store.clear(); Result<JsonObject> result = new Result<>(); community.me(result); assertTrue(result.failure().isUnauthorized());
        Result<JsonObject> hidden = new Result<>(); community.hidden(hidden); assertTrue(hidden.failure().isUnauthorized());
        Result<JsonObject> post = new Result<>(); community.hidePost(5, true, post); assertTrue(post.failure().isUnauthorized());
        Result<JsonObject> comments = new Result<>(); community.hideAnonymousComments(6, true, comments); assertTrue(comments.failure().isUnauthorized());
        Result<Void> restore = new Result<>(); community.unhide(99, restore); assertTrue(restore.failure().isUnauthorized());
        assertFalse(community.hasSession()); assertFalse(community.sessionValidity().getAsBoolean()); assertEquals(0, server.getRequestCount());
    }
    private void expect(String method, String suffix, Operation operation) throws Exception {
        server.enqueue(json("{}")); Result<JsonObject> result = new Result<>(); operation.run(result); result.success();
        RecordedRequest request = take(); assertEquals(method, request.getMethod()); assertEquals("/api/members/17/community/" + suffix, request.getPath());
        assertEquals("Bearer community-access", request.getHeader("Authorization"));
    }
    private void expectBody(String method, String suffix, JsonObject body, Operation operation) throws Exception {
        server.enqueue(json("{}")); Result<JsonObject> result = new Result<>(); operation.run(result); result.success();
        RecordedRequest request = take(); assertEquals(method, request.getMethod());
        assertEquals("/api/members/17/community/" + suffix, request.getPath());
        assertEquals("Bearer community-access", request.getHeader("Authorization"));
        assertEquals(body, JsonParser.parseString(request.getBody().readUtf8()));
    }
    private interface Operation { void run(Result<JsonObject> result); }
    private static JsonObject writeBody() { JsonObject body = new JsonObject(); body.addProperty("clientRequestId", UUID.randomUUID().toString()); return body; }
    private RecordedRequest take() throws Exception { RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS); assertNotNull(request); return request; }
    private void seed(long member, SessionSnapshot previous) { store.replace(SessionSnapshot.validate(authentication(member, ""), previous)); }
    private static JsonObject authentication(long id, String suffix) {
        JsonObject member = new JsonObject(); member.addProperty("id", id); member.addProperty("profileCompleted", true);
        JsonObject auth = new JsonObject(); auth.add("member", member); auth.addProperty("accessToken", "community-access" + (suffix.isEmpty() ? "" : "-" + suffix));
        auth.addProperty("refreshToken", "community-refresh" + suffix); auth.addProperty("accessTokenExpiresAt", Instant.now().plusSeconds(600).toString());
        auth.addProperty("refreshTokenExpiresAt", Instant.now().plusSeconds(3600).toString()); return auth;
    }
    private static MockResponse json(String body) { return new MockResponse().setHeader("Content-Type", "application/json").setBody(body); }
    private static HealthGateway.Callback<JsonObject> count(AtomicInteger count) { return new HealthGateway.Callback<JsonObject>() {
        public void onSuccess(JsonObject value) { count.incrementAndGet(); } public void onError(ApiError error) { count.incrementAndGet(); }
    }; }
    private static final class Result<T> implements HealthGateway.Callback<T> {
        final CountDownLatch done = new CountDownLatch(1); T value; ApiError error;
        public void onSuccess(T value) { this.value = value; done.countDown(); }
        public void onError(ApiError error) { this.error = error; done.countDown(); }
        T success() throws Exception { assertTrue(done.await(6, TimeUnit.SECONDS)); assertNull(error); return value; }
        ApiError failure() throws Exception { assertTrue(done.await(6, TimeUnit.SECONDS)); assertNotNull(error); return error; }
    }
    private static final class QueuedExecutor implements Executor {
        final BlockingQueue<Runnable> values = new LinkedBlockingQueue<>(); public void execute(Runnable runnable) { values.add(runnable); }
        Runnable take() throws Exception { Runnable value = values.poll(5, TimeUnit.SECONDS); assertNotNull(value); return value; }
    }
    private static final class MemoryStore implements SessionStore {
        SessionSnapshot value;
        public synchronized SessionSnapshot current() { return value; }
        public synchronized void replace(SessionSnapshot value) { this.value = value; }
        public synchronized boolean replaceIfCurrent(SessionSnapshot old, SessionSnapshot next) { if (value == null || !value.sameTokens(old)) return false; value = next; return true; }
        public synchronized boolean clearIfCurrent(SessionSnapshot old) { if (value == null || !value.sameTokens(old)) return false; value = null; return true; }
        public synchronized SessionSnapshot clear() { SessionSnapshot old = value; value = null; return old; }
    }
}
