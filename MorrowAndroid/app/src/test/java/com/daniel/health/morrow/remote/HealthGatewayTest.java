package com.daniel.health.morrow.remote;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.net.InetAddress;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okhttp3.mockwebserver.SocketPolicy;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import retrofit2.Call;
import static org.junit.Assert.*;

/** All identities and tokens below are synthetic. Tests call a loopback mock server only. */
public final class HealthGatewayTest {
    private MockWebServer server;
    private MemoryStore store;
    private HealthGateway gateway;
    private static final LocalDate DAY = LocalDate.of(2026, 9, 28);

    @Before public void setUp() throws Exception {
        server = new MockWebServer(); server.start(InetAddress.getByName("127.0.0.1"), 0);
        store = new MemoryStore();
        // The server has one bound address. localhost can resolve to an unbound IPv6 address after
        // OkHttp postpones a failed IPv4 route; that would test DNS mismatch, not our replay policy.
        gateway = new HealthGateway(server.url("/").newBuilder().host("127.0.0.1").build().toString(), true, store, Runnable::run);
    }

    @After public void tearDown() throws Exception { server.shutdown(); }

    @Test public void loginPersistsValidatedSessionWithoutExposingTokensToCallback() throws Exception {
        server.enqueue(json(authResponse(17, "first-access", "first-refresh").toString()));
        Result<JsonObject> result = new Result<>();
        gateway.login(" test@example.invalid ", "synthetic-password", result);
        JsonObject member = result.success();
        assertEquals(17, member.get("id").getAsLong());
        assertFalse(member.has("accessToken"));
        assertFalse(member.has("refreshToken"));
        assertTrue(gateway.hasSession());
        assertEquals(17, gateway.memberId());
        RecordedRequest request = take();
        assertEquals("/api/auth/login", request.getPath());
        assertNull(request.getHeader("Authorization"));
        assertEquals("test@example.invalid", body(request).get("email").getAsString());
    }

    @Test public void signupUsesRealAuthContractAndDoesNotSendProfileFields() throws Exception {
        server.enqueue(json(authResponse(18, "signup-access", "signup-refresh").toString()));
        Result<JsonObject> result = new Result<>();
        gateway.signup("new@example.invalid", "synthetic-password", "새 회원", result);
        result.success();
        RecordedRequest request = take();
        assertEquals("/api/auth/signup", request.getPath());
        JsonObject body = body(request);
        assertEquals("새 회원", body.get("name").getAsString());
        assertEquals(3, body.size());
    }

    @Test public void malformedAuthenticationResponseDoesNotCreateSession() throws Exception {
        JsonObject malformed = authResponse(17, "bad-access", "discarded-refresh");
        malformed.addProperty("accessTokenExpiresAt", Instant.now().minusSeconds(1).toString());
        server.enqueue(json(malformed.toString()));
        server.enqueue(new MockResponse().setResponseCode(204));
        Result<JsonObject> result = new Result<>();
        gateway.login("test@example.invalid", "synthetic-password", result);
        assertEquals("SESSION_STORAGE_ERROR", result.failure().code);
        assertFalse(gateway.hasSession());
        assertEquals("/api/auth/login", take().getPath());
        assertEquals("/api/auth/logout", take().getPath());
    }

    @Test public void unauthenticatedAndInvalidCallsNeverReachServer() throws Exception {
        Result<JsonObject> unauthenticated = new Result<>();
        Call<?> rejected = gateway.daily(DAY, unauthenticated);
        assertNotNull(rejected);
        assertTrue(unauthenticated.failure().isUnauthorized());
        seed();
        Result<JsonObject> invalidRange = new Result<>();
        gateway.statistics(DAY, DAY.minusDays(1), invalidRange);
        assertEquals(400, invalidRange.failure().status);
        Result<JsonObject> invalidChat = new Result<>();
        gateway.sendChat("hello", "not-a-uuid", invalidChat);
        assertEquals(400, invalidChat.failure().status);
        assertEquals(0, server.getRequestCount());
    }

    @Test public void dailyRecordsUseBoundMemberAndIsoDate() throws Exception {
        seed(); server.enqueue(json("{\"date\":\"2026-09-28\",\"foods\":[],\"exercises\":[]}"));
        Result<JsonObject> result = new Result<>(); gateway.daily(DAY, result); result.success();
        RecordedRequest request = take();
        assertEquals("/api/members/17/daily-records?date=2026-09-28", request.getPath());
        assertEquals("Bearer fixture-access", request.getHeader("Authorization"));
    }

    @Test public void exerciseGuideLookupIsReadOnlyAndScopedToTheAssistantIdAndCurrentAccount() throws Exception {
        seed(); server.enqueue(json("{\"status\":\"NO_MATCH\",\"exercises\":[]}"));
        Result<JsonObject> result = new Result<>(); gateway.exerciseGuides(42, result);
        assertEquals("NO_MATCH", result.success().get("status").getAsString());
        RecordedRequest request = take(); assertEquals("GET", request.getMethod());
        assertEquals("/api/members/17/chat/messages/42/exercise-guides", request.getPath());
        assertEquals("Bearer fixture-access", request.getHeader("Authorization"));
        assertEquals(0, request.getBodySize());
        Result<JsonObject> invalid = new Result<>(); gateway.exerciseGuides(0, invalid);
        assertEquals(400, invalid.failure().status); assertEquals(1, server.getRequestCount());
    }

    @Test public void profileAllowsOmittedCurrentWeightAndRefreshesSanitizedCache() throws Exception {
        seed(); JsonObject profile = member(17); profile.addProperty("name", "수정한 이름");
        profile.addProperty("profileCompleted", true);
        server.enqueue(json(profile.toString()));
        Result<JsonObject> result = new Result<>(); gateway.updateProfile(profile, result); result.success();
        RecordedRequest request = take();
        assertEquals("PATCH", request.getMethod());
        assertEquals("/api/members/17/profile", request.getPath());
        assertFalse(body(request).has("currentWeight"));
        JsonObject copy = gateway.currentMember();
        assertEquals("수정한 이름", copy.get("name").getAsString());
        copy.addProperty("name", "outside mutation");
        assertEquals("수정한 이름", gateway.currentMember().get("name").getAsString());
    }

    @Test public void goalPreviewIsBoundPostAndNeverPersistsTheProposedProfile() throws Exception {
        seed();
        JsonObject proposal = object("{\"gender\":\"MALE\",\"age\":31,\"height\":172,\"currentWeight\":71.2,\"goalWeight\":69.5,\"activityLevel\":\"MODERATE\",\"professionalGuidanceRequired\":false}");
        server.enqueue(json("{\"eligible\":true,\"dailyCalorieGoal\":2240,\"dailyCarbohydrateGoalGrams\":280,\"dailyProteinGoalGrams\":112,\"dailyFatGoalGrams\":74.7,\"estimatedWeeksMin\":7,\"estimatedWeeksMax\":7}"));
        Result<JsonObject> result = new Result<>(); gateway.previewGoals(proposal, result);
        assertEquals(2240, result.success().get("dailyCalorieGoal").getAsInt());
        RecordedRequest request = take();
        assertEquals("POST", request.getMethod());
        assertEquals("/api/members/17/profile/goal-preview", request.getPath());
        assertEquals("Bearer fixture-access", request.getHeader("Authorization"));
        assertEquals(proposal, body(request));
        assertFalse(gateway.currentMember().get("profileCompleted").getAsBoolean());
        assertFalse(gateway.currentMember().has("dailyCalorieGoal"));
        assertEquals(1, server.getRequestCount());
    }

    @Test public void goalPreviewIneligibilityRemainsExplicitAndDoesNotInventNumbers() throws Exception {
        seed(); server.enqueue(json("{\"eligible\":false,\"reasonCode\":\"AGE_NOT_SUPPORTED\",\"message\":\"자동 계산 대상이 아닙니다.\",\"dailyCalorieGoal\":null,\"estimatedWeeksMin\":null}"));
        Result<JsonObject> result = new Result<>(); gateway.previewGoals(new JsonObject(), result);
        JsonObject response = result.success();
        assertFalse(response.get("eligible").getAsBoolean());
        assertTrue(response.get("dailyCalorieGoal").isJsonNull());
        assertTrue(response.get("estimatedWeeksMin").isJsonNull());
        assertFalse(gateway.currentMember().get("profileCompleted").getAsBoolean());
    }

    @Test public void goalPreviewUnavailableDoesNotSaveDefaultGoalsOrRetryThePost() throws Exception {
        seed(); server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST));
        Result<JsonObject> failed = new Result<>(); gateway.previewGoals(new JsonObject(), failed);
        assertEquals("NETWORK_ERROR", failed.failure().code);
        assertEquals(1, server.getRequestCount());
        server.enqueue(json("{\"message\":\"Not Found\"}").setResponseCode(404));
        Result<JsonObject> oldServer = new Result<>(); gateway.previewGoals(new JsonObject(), oldServer);
        assertEquals("GOAL_PREVIEW_UNAVAILABLE", oldServer.failure().code);
        assertEquals(2, server.getRequestCount());
        assertFalse(gateway.currentMember().has("dailyCalorieGoal"));
    }

    @Test public void automaticProfileCommitTransmitsReviewedCalorieAndRecalculationFlags() throws Exception {
        seed(); JsonObject profile = object("{\"name\":\"테스트\",\"dailyCalorieGoal\":2240,\"automaticGoals\":true,\"professionalGuidanceRequired\":false,\"currentWeight\":71.2}");
        JsonObject response = member(17); response.addProperty("profileCompleted", true); response.addProperty("dailyCalorieGoal", 2240);
        server.enqueue(json(response.toString()));
        Result<JsonObject> result = new Result<>(); gateway.updateProfile(profile, result); result.success();
        RecordedRequest request = take();
        assertEquals("PATCH", request.getMethod());
        assertEquals(profile, body(request));
        assertEquals(2240, gateway.currentMember().get("dailyCalorieGoal").getAsInt());
    }

    @Test public void goalPreviewWithoutSessionDoesNotReachTheServer() throws Exception {
        Result<JsonObject> result = new Result<>(); gateway.previewGoals(new JsonObject(), result);
        assertTrue(result.failure().isUnauthorized());
        assertEquals(0, server.getRequestCount());
    }

    @Test public void createsUpdatesAndDeletesExactRecordResources() throws Exception {
        seed(); JsonObject body = object("{\"date\":\"2026-09-28\",\"weight\":71.2}");
        server.enqueue(json("{\"id\":42,\"weight\":71.2}"));
        Result<JsonObject> create = new Result<>(); gateway.createRecord(HealthGateway.RecordType.WEIGHT, body, create);
        create.success(); assertEquals("POST", take().getMethod());
        server.enqueue(json("{\"id\":42,\"weight\":71.3}"));
        Result<JsonObject> update = new Result<>(); gateway.updateRecord(HealthGateway.RecordType.WEIGHT, 42, body, update);
        update.success(); RecordedRequest updated = take();
        assertEquals("PUT", updated.getMethod()); assertEquals("/api/members/17/weights/42", updated.getPath());
        server.enqueue(new MockResponse().setResponseCode(204));
        Result<Void> delete = new Result<>(); gateway.deleteRecord(HealthGateway.RecordType.WEIGHT, 42, delete);
        assertNull(delete.success()); RecordedRequest deleted = take();
        assertEquals("DELETE", deleted.getMethod()); assertEquals("/api/members/17/weights/42", deleted.getPath());
    }

    @Test public void catalogMasterAndCalendarPathsAreNotDoubleEscaped() throws Exception {
        seed(); server.enqueue(json("[]")); Result<JsonArray> search = new Result<>();
        gateway.searchFoods("밥", search); search.success();
        RecordedRequest searched = take();
        assertEquals("/api/foods/search", searched.getRequestUrl().encodedPath());
        assertEquals("밥", searched.getRequestUrl().queryParameter("keyword"));
        server.enqueue(json("{\"id\":1}")); Result<JsonObject> fromMaster = new Result<>();
        gateway.createFoodFromMaster(object("{\"date\":\"2026-09-28\",\"mealType\":\"LUNCH\",\"foodMasterId\":7,\"amount\":150}"), fromMaster);
        fromMaster.success(); assertEquals("/api/members/17/foods/from-master", take().getPath());
        server.enqueue(json("{\"days\":[]}")); Result<JsonObject> calendar = new Result<>();
        gateway.calendar(DAY.minusDays(6), DAY, calendar); calendar.success();
        assertEquals("/api/members/17/records/calendar?startDate=2026-09-22&endDate=2026-09-28", take().getPath());
    }

    @Test public void exerciseEstimateUsesBoundPostAndPreservesServerNumbersWithoutSaving() throws Exception {
        seed(); SessionSnapshot sessionBefore = store.current();
        JsonObject memberBefore = gateway.currentMember();
        JsonObject proposal = object("{\"date\":\"2026-09-28\",\"exerciseMasterId\":7,\"durationMinutes\":23}");
        JsonObject estimate = object("{\"exerciseMasterId\":7,\"durationMinutes\":23,\"estimatedCalories\":184,\"bodyWeightUsed\":68.4}");
        server.enqueue(json(estimate.toString()));
        Result<JsonObject> result = new Result<>(); gateway.estimateExercise(proposal, result);
        JsonObject response = result.success();
        assertEquals(estimate, response);
        assertEquals(184, response.get("estimatedCalories").getAsInt());
        assertEquals(7, response.get("exerciseMasterId").getAsInt());
        assertEquals(23, response.get("durationMinutes").getAsInt());
        assertEquals(68.4, response.get("bodyWeightUsed").getAsDouble(), 0);
        assertFalse(response.has("bodyWeightRecordedDate"));
        assertFalse(response.has("bodyWeightSource"));
        RecordedRequest request = take();
        assertEquals("POST", request.getMethod());
        assertEquals("/api/members/17/exercises/estimate", request.getPath());
        assertEquals("Bearer fixture-access", request.getHeader("Authorization"));
        assertEquals(proposal, body(request));
        assertEquals(3, proposal.size());
        assertSame(sessionBefore, store.current());
        assertEquals(memberBefore, gateway.currentMember());
        assertFalse(gateway.currentMember().has("estimatedCalories"));
        assertFalse(gateway.currentMember().has("bodyWeightUsed"));
        assertEquals(1, server.getRequestCount());
    }

    @Test public void exerciseEstimatePreservesAllSupportedWeightBasisMetadataWithoutCachingIt() throws Exception {
        seed(); SessionSnapshot sessionBefore = store.current();
        JsonObject memberBefore = gateway.currentMember();
        LocalDate exerciseDay = LocalDate.now().minusDays(10);
        LocalDate[] recordedDays = {exerciseDay, exerciseDay.minusDays(2), exerciseDay.plusDays(2)};
        String[] sources = {"SAME_DAY", "PREVIOUS_RECORD", "NEXT_RECORD"};
        for (int index = 0; index < sources.length; index++) {
            JsonObject proposal = new JsonObject();
            proposal.addProperty("date", exerciseDay.toString());
            proposal.addProperty("exerciseMasterId", 7);
            proposal.addProperty("durationMinutes", 23);
            JsonObject estimate = object("{\"exerciseMasterId\":7,\"durationMinutes\":23,\"estimatedCalories\":184,\"bodyWeightUsed\":68.4}");
            estimate.addProperty("bodyWeightRecordedDate", recordedDays[index].toString());
            estimate.addProperty("bodyWeightSource", sources[index]);
            server.enqueue(json(estimate.toString()));
            Result<JsonObject> result = new Result<>(); gateway.estimateExercise(proposal, result);
            JsonObject response = result.success();
            assertEquals(estimate, response);
            assertEquals(recordedDays[index].toString(), response.get("bodyWeightRecordedDate").getAsString());
            assertEquals(sources[index], response.get("bodyWeightSource").getAsString());
            RecordedRequest request = take();
            assertEquals("POST", request.getMethod());
            assertEquals("/api/members/17/exercises/estimate", request.getPath());
            assertEquals(proposal, body(request));
        }
        assertSame(sessionBefore, store.current());
        assertEquals(memberBefore, gateway.currentMember());
        assertFalse(gateway.currentMember().has("bodyWeightRecordedDate"));
        assertFalse(gateway.currentMember().has("bodyWeightSource"));
        assertEquals(3, server.getRequestCount());
    }

    @Test public void exerciseEstimateWeightRequired422RetainsOnlyTheSupportedRecoveryCode() throws Exception {
        seed(); SessionSnapshot sessionBefore = store.current();
        JsonObject proposal = new JsonObject();
        proposal.addProperty("date", LocalDate.now().minusDays(1).toString());
        proposal.addProperty("exerciseMasterId", 7);
        proposal.addProperty("durationMinutes", 30);
        String message = "체중 기록이 없어 소모 칼로리를 계산할 수 없습니다. 먼저 체중을 기록해 주세요.";
        JsonObject failure = new JsonObject();
        failure.addProperty("code", ApiError.EXERCISE_WEIGHT_REQUIRED);
        failure.addProperty("message", message);
        server.enqueue(json(failure.toString()).setResponseCode(422));
        Result<JsonObject> result = new Result<>(); gateway.estimateExercise(proposal, result);
        ApiError error = result.failure();
        assertEquals(422, error.status);
        assertEquals(ApiError.EXERCISE_WEIGHT_REQUIRED, error.code);
        assertEquals(message, error.message);
        assertTrue(error.isExerciseWeightRequired());
        assertFalse(error.isUnauthorized());
        RecordedRequest request = take();
        assertEquals("POST", request.getMethod());
        assertEquals("/api/members/17/exercises/estimate", request.getPath());
        assertEquals(proposal, body(request));
        assertSame(sessionBefore, store.current());
        assertEquals(1, server.getRequestCount());
    }

    @Test public void exerciseRecoveryCodeWhitelistRequiresExactCodeAnd422Status() throws Exception {
        seed();
        JsonObject proposal = new JsonObject();
        proposal.addProperty("date", LocalDate.now().minusDays(1).toString());
        proposal.addProperty("exerciseMasterId", 7);
        proposal.addProperty("durationMinutes", 30);
        String message = "먼저 체중을 기록해 주세요.";
        int count = 0;
        for (int status : new int[]{400, 404, 409, 500}) {
            JsonObject failure = new JsonObject();
            failure.addProperty("code", ApiError.EXERCISE_WEIGHT_REQUIRED);
            failure.addProperty("message", message);
            server.enqueue(json(failure.toString()).setResponseCode(status));
            Result<JsonObject> result = new Result<>(); gateway.estimateExercise(proposal, result);
            ApiError error = result.failure();
            assertEquals(status, error.status);
            assertEquals("HTTP_ERROR", error.code);
            assertFalse(error.isExerciseWeightRequired());
            assertEquals(message, error.message);
            assertEquals("/api/members/17/exercises/estimate", take().getPath());
            assertEquals(++count, server.getRequestCount());
        }
        for (String code : new String[]{"OTHER_VALIDATION_ERROR", "exercise_weight_required", "EXERCISE_WEIGHT_REQUIRED ", ""}) {
            JsonObject failure = new JsonObject();
            failure.addProperty("code", code);
            failure.addProperty("message", message);
            server.enqueue(json(failure.toString()).setResponseCode(422));
            Result<JsonObject> result = new Result<>(); gateway.estimateExercise(proposal, result);
            ApiError error = result.failure();
            assertEquals(422, error.status);
            assertEquals("HTTP_ERROR", error.code);
            assertFalse(error.isExerciseWeightRequired());
            assertEquals(message, error.message);
            assertEquals("/api/members/17/exercises/estimate", take().getPath());
            assertEquals(++count, server.getRequestCount());
        }
        for (String code : new String[]{"null", "true", "23", "{}", "[]"}) {
            JsonObject failure = new JsonObject();
            failure.add("code", JsonParser.parseString(code));
            failure.addProperty("message", message);
            server.enqueue(json(failure.toString()).setResponseCode(422));
            Result<JsonObject> result = new Result<>(); gateway.estimateExercise(proposal, result);
            ApiError error = result.failure();
            assertEquals(422, error.status);
            assertEquals("HTTP_ERROR", error.code);
            assertFalse(error.isExerciseWeightRequired());
            assertEquals("/api/members/17/exercises/estimate", take().getPath());
            assertEquals(++count, server.getRequestCount());
        }
        server.enqueue(json("{\"message\":\"먼저 체중을 기록해 주세요.\"}").setResponseCode(422));
        Result<JsonObject> noCode = new Result<>(); gateway.estimateExercise(proposal, noCode);
        assertEquals("HTTP_ERROR", noCode.failure().code);
        assertFalse(noCode.failure().isExerciseWeightRequired());
        assertEquals("/api/members/17/exercises/estimate", take().getPath());
        assertEquals(++count, server.getRequestCount());
        assertTrue(gateway.hasSession());
    }

    @Test public void directExerciseRecoveryClassificationRequires422AndExactCode() {
        assertTrue(new ApiError(422, ApiError.EXERCISE_WEIGHT_REQUIRED, "체중 필요").isExerciseWeightRequired());
        for (ApiError error : new ApiError[]{
                new ApiError(404, ApiError.EXERCISE_WEIGHT_REQUIRED, "체중 필요"),
                new ApiError(500, ApiError.EXERCISE_WEIGHT_REQUIRED, "체중 필요"),
                new ApiError(422, "OTHER_VALIDATION_ERROR", "체중 필요"),
                new ApiError(422, "exercise_weight_required", "체중 필요"),
                new ApiError(422, "EXERCISE_WEIGHT_REQUIRED ", "체중 필요"),
                new ApiError(422, null, "체중 필요"),
                ApiError.network(false), ApiError.network(true), ApiError.unauthorized()})
            assertFalse(error.isExerciseWeightRequired());
    }

    @Test public void exerciseEstimateWithoutSessionDoesNotReachServer() throws Exception {
        Result<JsonObject> result = new Result<>();
        gateway.estimateExercise(object("{\"date\":\"2026-09-28\",\"exerciseMasterId\":7,\"durationMinutes\":30}"), result);
        assertTrue(result.failure().isUnauthorized());
        assertNull(gateway.currentMember());
        assertEquals(0, server.getRequestCount());
    }

    @Test public void exerciseEstimateFailureDoesNotFallbackSaveOrRetryThePost() throws Exception {
        seed(); SessionSnapshot sessionBefore = store.current();
        JsonObject proposal = object("{\"date\":\"2026-09-28\",\"exerciseMasterId\":7,\"durationMinutes\":30}");
        server.enqueue(json("{\"message\":\"Not found\"}").setResponseCode(404));
        Result<JsonObject> missing = new Result<>(); gateway.estimateExercise(proposal, missing);
        assertEquals(404, missing.failure().status);
        assertFalse(missing.failure().isExerciseWeightRequired());
        assertEquals("/api/members/17/exercises/estimate", take().getPath());
        assertEquals(1, server.getRequestCount());
        server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST));
        Result<JsonObject> disconnected = new Result<>(); gateway.estimateExercise(proposal, disconnected);
        assertEquals("NETWORK_ERROR", disconnected.failure().code);
        assertFalse(disconnected.failure().isExerciseWeightRequired());
        RecordedRequest request = take();
        assertEquals("POST", request.getMethod());
        assertEquals("/api/members/17/exercises/estimate", request.getPath());
        assertEquals(proposal, body(request));
        assertEquals(2, server.getRequestCount());
        assertSame(sessionBefore, store.current());
        assertEquals(sessionBefore.member, gateway.currentMember());
    }

    @Test public void pendingMissionIsSuccessAndAbsentMissionRemains404() throws Exception {
        seed(); server.enqueue(json("{\"status\":\"PENDING\"}").setResponseCode(202));
        Result<JsonObject> pending = new Result<>(); gateway.mission(true, pending);
        assertEquals("PENDING", pending.success().get("status").getAsString());
        assertEquals("POST", take().getMethod());
        server.enqueue(json("{\"message\":\"아직 생성되지 않았어요\"}").setResponseCode(404));
        Result<JsonObject> absent = new Result<>(); gateway.mission(false, absent);
        assertEquals(404, absent.failure().status); assertEquals("GET", take().getMethod());
    }

    @Test public void collectionReadAndEnsureUseTheirOwnMemberScopedEndpoint() throws Exception {
        seed(); SessionSnapshot sessionBefore = store.current();
        JsonObject active = missionCollectionFixture("ACTIVE");
        server.enqueue(json(active.toString()));
        Result<JsonObject> read = new Result<>(); gateway.missionCollection(false, read);
        assertEquals(active, read.success());
        RecordedRequest get = take();
        assertEquals("GET", get.getMethod());
        assertEquals("/api/members/17/daily-missions/today/collection", get.getPath());
        assertEquals("Bearer fixture-access", get.getHeader("Authorization"));
        assertEquals(0, get.getBodySize());

        JsonObject pending = missionCollectionFixture("PENDING");
        server.enqueue(json(pending.toString()).setResponseCode(202));
        Result<JsonObject> ensure = new Result<>(); gateway.missionCollection(true, ensure);
        assertEquals(pending, ensure.success());
        RecordedRequest post = take();
        assertEquals("POST", post.getMethod());
        assertEquals("/api/members/17/daily-missions/today/collection", post.getPath());
        assertEquals("Bearer fixture-access", post.getHeader("Authorization"));
        assertEquals(0, post.getBodySize());
        assertEquals(2, server.getRequestCount());
        assertSame(sessionBefore, store.current());
        assertEquals(sessionBefore.member, gateway.currentMember());
    }

    @Test public void pendingCollection202RemainsAFullSuccessfulResponseForGetAndPost() throws Exception {
        seed(); JsonObject pending = missionCollectionFixture("PENDING");
        for (boolean ensure : new boolean[]{false, true}) {
            server.enqueue(json(pending.toString()).setResponseCode(202));
            Result<JsonObject> result = new Result<>(); gateway.missionCollection(ensure, result);
            JsonObject response = result.success();
            assertEquals(pending, response);
            assertEquals("PENDING", response.get("status").getAsString());
            assertEquals(0, response.getAsJsonArray("items").size());
            assertEquals(0, response.get("totalCount").getAsInt());
            assertEquals(DAY.toString(), response.get("missionDate").getAsString());
            RecordedRequest request = take();
            assertEquals(ensure ? "POST" : "GET", request.getMethod());
            assertEquals("/api/members/17/daily-missions/today/collection", request.getPath());
            assertEquals("Bearer fixture-access", request.getHeader("Authorization"));
        }
        assertEquals(2, server.getRequestCount());
    }

    @Test public void itemCompletionUsesTheItemNamespaceAndReturnsTheEntireCollection() throws Exception {
        seed(); SessionSnapshot sessionBefore = store.current();
        JsonObject completed = missionCollectionFixture("COMPLETED");
        server.enqueue(json(completed.toString()));
        Result<JsonObject> result = new Result<>(); gateway.completeMissionItem(123, result);
        JsonObject response = result.success();
        assertEquals(completed, response);
        assertEquals(3, response.getAsJsonArray("items").size());
        assertEquals(123, response.getAsJsonArray("items").get(0).getAsJsonObject().get("id").getAsLong());
        assertEquals(3, response.get("completedCount").getAsInt());
        assertTrue(response.get("dailyRewardAwarded").getAsBoolean());
        RecordedRequest request = take();
        assertEquals("POST", request.getMethod());
        assertEquals("/api/members/17/daily-missions/items/123/complete", request.getPath());
        assertEquals("Bearer fixture-access", request.getHeader("Authorization"));
        assertEquals(0, request.getBodySize());
        assertEquals(1, server.getRequestCount());
        assertSame(sessionBefore, store.current());
    }

    @Test public void invalidItemCompletionIdsAreRejectedWithoutSendingAnyRequest() throws Exception {
        seed(); SessionSnapshot sessionBefore = store.current();
        for (long id : new long[]{0, -1}) {
            Result<JsonObject> result = new Result<>(); gateway.completeMissionItem(id, result);
            ApiError failure = result.failure();
            assertEquals(400, failure.status);
            assertEquals("INVALID_INPUT", failure.code);
        }
        assertEquals(0, server.getRequestCount());
        assertSame(sessionBefore, store.current());
    }

    @Test public void missingCollectionRemains404WithoutLegacyFallbackOrAutomaticEnsure() throws Exception {
        seed(); SessionSnapshot sessionBefore = store.current();
        server.setDispatcher(new Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest request) {
                if ("/api/members/17/daily-missions/today/collection".equals(request.getPath()))
                    return json("{\"message\":\"여러 실천을 아직 생성하지 않았어요\"}").setResponseCode(404);
                // An accidental legacy fallback gets a response so this test fails promptly.
                return json("{\"id\":999,\"status\":\"ACTIVE\",\"title\":\"합성 단일 실천\"}");
            }
        });
        for (boolean ensure : new boolean[]{false, true}) {
            Result<JsonObject> result = new Result<>(); gateway.missionCollection(ensure, result);
            ApiError failure = result.failure();
            assertEquals(404, failure.status);
            assertEquals("여러 실천을 아직 생성하지 않았어요", failure.message);
            RecordedRequest request = take();
            assertEquals(ensure ? "POST" : "GET", request.getMethod());
            assertEquals("/api/members/17/daily-missions/today/collection", request.getPath());
            assertEquals("Bearer fixture-access", request.getHeader("Authorization"));
        }
        assertEquals(2, server.getRequestCount());
        assertSame(sessionBefore, store.current());
    }

    @Test public void collectionOperationsRequireASessionBeforeAnyHttpRequest() throws Exception {
        Result<JsonObject> read = new Result<>(); gateway.missionCollection(false, read);
        assertTrue(read.failure().isUnauthorized());
        Result<JsonObject> ensure = new Result<>(); gateway.missionCollection(true, ensure);
        assertTrue(ensure.failure().isUnauthorized());
        Result<JsonObject> complete = new Result<>(); gateway.completeMissionItem(123, complete);
        assertTrue(complete.failure().isUnauthorized());
        assertEquals(0, server.getRequestCount());
        assertFalse(gateway.hasSession());
    }

    @Test public void legacySingularMissionEndpointsRemainSeparateFromCollectionsAndItems() throws Exception {
        seed(); JsonObject singular = object("{\"id\":123,\"status\":\"ACTIVE\",\"title\":\"합성 단일 실천\"}");
        for (boolean ensure : new boolean[]{false, true}) {
            server.enqueue(json(singular.toString()));
            Result<JsonObject> result = new Result<>(); gateway.mission(ensure, result);
            assertEquals(singular, result.success());
            RecordedRequest request = take();
            assertEquals(ensure ? "POST" : "GET", request.getMethod());
            assertEquals("/api/members/17/daily-missions/today", request.getPath());
            assertEquals("Bearer fixture-access", request.getHeader("Authorization"));
        }
        singular.addProperty("status", "COMPLETED");
        server.enqueue(json(singular.toString()));
        Result<JsonObject> result = new Result<>(); gateway.completeMission(123, result);
        assertEquals(singular, result.success());
        RecordedRequest complete = take();
        assertEquals("POST", complete.getMethod());
        assertEquals("/api/members/17/daily-missions/123/complete", complete.getPath());
        assertEquals("Bearer fixture-access", complete.getHeader("Authorization"));
        assertEquals(3, server.getRequestCount());
    }

    @Test public void chatKeepsIdempotencyIdAndServerRetryMetadata() throws Exception {
        seed(); String requestId = UUID.randomUUID().toString();
        server.enqueue(json("{\"message\":\"다시 시도할 수 있어요\",\"retryable\":true,\"userMessage\":{\"id\":9,\"responseStatus\":\"FAILED\"}}").setResponseCode(503));
        Result<JsonObject> result = new Result<>(); gateway.sendChat("오늘 기록을 정리해 줘", requestId, result);
        ApiError error = result.failure(); assertTrue(error.retryable);
        assertEquals(9, error.userMessage.get("id").getAsLong());
        RecordedRequest request = take();
        assertEquals(requestId, body(request).get("clientRequestId").getAsString());
        assertEquals("/api/members/17/chat/messages", request.getPath());
        assertEquals(1, server.getRequestCount());
    }

    @Test public void validationErrorsAreMappedWithoutRawResponseExposure() throws Exception {
        seed(); server.enqueue(json("{\"message\":\"입력값 확인\",\"errors\":{\"name\":\"이름 필수\"}}").setResponseCode(400));
        Result<JsonObject> result = new Result<>(); gateway.updateProfile(new JsonObject(), result);
        ApiError error = result.failure(); assertEquals("이름 필수", error.fieldErrors.get("name"));
        assertEquals(400, error.status);
    }

    @Test public void rejectedBearerRefreshesOnceThenReplaysSameMutationBody() throws Exception {
        seed(); server.enqueue(new MockResponse().setResponseCode(401));
        server.enqueue(json(authResponse(17, "rotated-access", "rotated-refresh").toString()));
        server.enqueue(json("{\"id\":44,\"weight\":71.2}"));
        Result<JsonObject> result = new Result<>();
        gateway.createRecord(HealthGateway.RecordType.WEIGHT, object("{\"date\":\"2026-09-28\",\"weight\":71.2}"), result);
        result.success(); RecordedRequest original = take(); RecordedRequest refresh = take(); RecordedRequest replay = take();
        assertEquals("/api/auth/refresh", refresh.getPath()); assertNull(refresh.getHeader("Authorization"));
        assertEquals(original.getPath(), replay.getPath());
        assertEquals(original.getBody().readUtf8(), replay.getBody().readUtf8());
        assertEquals("Bearer rotated-access", replay.getHeader("Authorization"));
        assertEquals(3, server.getRequestCount());
    }

    @Test public void second401InvalidatesSessionWithoutASecondRefresh() throws Exception {
        seed(); server.enqueue(new MockResponse().setResponseCode(401));
        server.enqueue(json(authResponse(17, "rotated-access", "rotated-refresh").toString()));
        server.enqueue(new MockResponse().setResponseCode(401));
        Result<JsonObject> result = new Result<>(); gateway.member(result);
        assertTrue(result.failure().isUnauthorized()); assertFalse(gateway.hasSession());
        assertEquals(3, server.getRequestCount());
    }

    @Test public void refreshForDifferentMemberFailsClosed() throws Exception {
        seed(); server.enqueue(new MockResponse().setResponseCode(401));
        server.enqueue(json(authResponse(99, "wrong-access", "wrong-refresh").toString()));
        server.enqueue(new MockResponse().setResponseCode(204));
        Result<JsonObject> result = new Result<>(); gateway.member(result);
        assertTrue(result.failure().isUnauthorized()); assertFalse(gateway.hasSession());
        assertEquals("/api/members/17", take().getPath());
        assertEquals("/api/auth/refresh", take().getPath());
        assertEquals("/api/auth/logout", take().getPath());
    }

    @Test public void temporaryRefreshFailurePreservesSessionAndDoesNotLookLikeLogout() throws Exception {
        seed(); server.enqueue(new MockResponse().setResponseCode(401));
        server.enqueue(new MockResponse().setResponseCode(503));
        Result<JsonObject> result = new Result<>(); gateway.member(result);
        ApiError error = result.failure(); assertEquals(503, error.status);
        assertEquals("REFRESH_UNAVAILABLE", error.code); assertFalse(error.isUnauthorized());
        assertTrue(gateway.hasSession()); assertEquals(2, server.getRequestCount());
    }

    @Test public void parallel401sShareOneTokenRotation() throws Exception {
        seed(); AtomicInteger rotations = new AtomicInteger();
        server.setDispatcher(new Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest request) {
                if ("/api/auth/refresh".equals(request.getPath())) {
                    rotations.incrementAndGet();
                    return json(authResponse(17, "parallel-access", "parallel-refresh").toString())
                            .setBodyDelay(100, TimeUnit.MILLISECONDS);
                }
                if ("Bearer parallel-access".equals(request.getHeader("Authorization"))) return json(member(17).toString());
                return new MockResponse().setResponseCode(401);
            }
        });
        Result<JsonObject> first = new Result<>(); Result<JsonObject> second = new Result<>();
        gateway.member(first); gateway.member(second); first.success(); second.success();
        assertEquals(1, rotations.get());
    }

    @Test public void logoutCannotBeUndoneByDelayedLoginResponse() throws Exception {
        server.enqueue(json(authResponse(17, "late-access", "late-refresh").toString())
                .setBodyDelay(200, TimeUnit.MILLISECONDS));
        server.enqueue(new MockResponse().setResponseCode(204));
        Result<JsonObject> login = new Result<>(); gateway.login("test@example.invalid", "synthetic-password", login);
        assertEquals("/api/auth/login", take().getPath());
        Result<Void> logout = new Result<>(); gateway.logout(logout); logout.success();
        assertEquals("SESSION_CHANGED", login.failure().code); assertFalse(gateway.hasSession());
        assertEquals("/api/auth/logout", take().getPath());
    }

    @Test public void logoutIsLocalEvenWhenServerRevocationFails() throws Exception {
        seed(); server.enqueue(new MockResponse().setResponseCode(503));
        Result<Void> result = new Result<>(); gateway.logout(result);
        assertFalse(gateway.hasSession()); assertNull(gateway.currentMember());
        assertEquals(503, result.failure().status);
        RecordedRequest request = take(); assertEquals("/api/auth/logout", request.getPath());
        assertNull(request.getHeader("Authorization"));
    }

    @Test public void persistentLogoutFailureIsControlledAndStillAttemptsServerRevocation() throws Exception {
        seed(); store.clearPersistent = false;
        server.enqueue(new MockResponse().setResponseCode(204));
        Result<Void> result = new Result<>(); gateway.logout(result);
        assertFalse(gateway.hasSession()); assertNull(gateway.currentMember());
        assertEquals("SESSION_CLEAR_FAILED", result.failure().code);
        assertEquals("/api/auth/logout", take().getPath());
    }

    @Test public void redirectsNeverMoveBearerOrReplayMutation() throws Exception {
        seed(); server.enqueue(new MockResponse().setResponseCode(307).addHeader("Location", server.url("/other")));
        Result<JsonObject> result = new Result<>();
        gateway.createRecord(HealthGateway.RecordType.WEIGHT, object("{\"weight\":71.2}"), result);
        assertEquals(307, result.failure().status); assertEquals(1, server.getRequestCount());
    }

    @Test public void retryAfterZeroDoesNotReplayCreation() throws Exception {
        seed(); server.enqueue(new MockResponse().setResponseCode(503).addHeader("Retry-After", "0"));
        Result<JsonObject> result = new Result<>();
        gateway.createRecord(HealthGateway.RecordType.WEIGHT, object("{\"weight\":71.2}"), result);
        assertEquals(503, result.failure().status); assertEquals(1, server.getRequestCount());
    }

    @Test public void disconnectedMutationIsNotRetried() throws Exception {
        seed(); server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST));
        Result<JsonObject> result = new Result<>();
        gateway.createRecord(HealthGateway.RecordType.WEIGHT, object("{\"weight\":71.2}"), result);
        assertEquals("NETWORK_ERROR", result.failure().code); assertEquals(1, server.getRequestCount());
    }

    @Test public void savedRecordRefreshRecoversOneDisconnectedReadWithoutRepeatingWrite() throws Exception {
        seed();
        server.enqueue(json("{\"id\":44,\"date\":\"2026-09-28\",\"weight\":71.2}"));
        Result<JsonObject> saved = new Result<>();
        gateway.createRecord(HealthGateway.RecordType.WEIGHT,
                object("{\"date\":\"2026-09-28\",\"weight\":71.2}"), saved);
        saved.success();

        server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST));
        server.enqueue(json("{\"date\":\"2026-09-28\",\"weight\":{\"id\":44,\"weight\":71.2}}"));
        Result<JsonObject> refreshed = new Result<>(); gateway.daily(DAY, refreshed);
        assertEquals(71.2, refreshed.success().getAsJsonObject("weight").get("weight").getAsDouble(), 0);
        assertEquals("POST", take().getMethod());
        RecordedRequest failedRead = take(), recoveredRead = take();
        assertEquals("GET", failedRead.getMethod());
        assertEquals(failedRead.getPath(), recoveredRead.getPath());
        assertEquals("GET", recoveredRead.getMethod());
        assertEquals(3, server.getRequestCount()); assertTrue(gateway.hasSession());
    }

    @Test public void readConnectionRecoveryIsBoundedToOneExtraAttempt() throws Exception {
        seed();
        server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST));
        server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST));
        Result<JsonObject> result = new Result<>(); gateway.daily(DAY, result);
        assertEquals("NETWORK_ERROR", result.failure().code);
        assertEquals(2, server.getRequestCount()); assertTrue(gateway.hasSession());
    }

    @Test public void readRecoveryCanRefreshAnExpiredTokenButOnlyOnce() throws Exception {
        seed();
        server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST));
        server.enqueue(new MockResponse().setResponseCode(401));
        server.enqueue(json(authResponse(17, "recovered-access", "recovered-refresh").toString()));
        server.enqueue(json(member(17).toString()));
        Result<JsonObject> result = new Result<>(); gateway.member(result); result.success();
        assertEquals("/api/members/17", take().getPath());
        assertEquals("/api/members/17", take().getPath());
        assertEquals("/api/auth/refresh", take().getPath());
        assertEquals("Bearer recovered-access", take().getHeader("Authorization"));
        assertEquals(4, server.getRequestCount());
    }

    @Test public void connectionRecoveryDoesNotResetTheAuthenticationReplayBudget() throws Exception {
        seed();
        server.enqueue(new MockResponse().setResponseCode(401));
        server.enqueue(json(authResponse(17, "rotated-access", "rotated-refresh").toString()));
        server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST));
        server.enqueue(new MockResponse().setResponseCode(401));
        Result<JsonObject> result = new Result<>(); gateway.member(result);
        assertTrue(result.failure().isUnauthorized()); assertFalse(gateway.hasSession());
        assertEquals(4, server.getRequestCount());
    }

    @Test public void memberCacheRefreshDoesNotInvalidateAnAlreadyRunningRecordRead() throws Exception {
        seed(); String originalScope = store.current().sessionKey;
        server.enqueue(json("{\"date\":\"2026-09-28\",\"foods\":[]}").setBodyDelay(200, TimeUnit.MILLISECONDS));
        Result<JsonObject> daily = new Result<>(); gateway.daily(DAY, daily);
        assertEquals("/api/members/17/daily-records?date=2026-09-28", take().getPath());
        JsonObject updatedMember = member(17); updatedMember.addProperty("name", "갱신된 이름");
        server.enqueue(json(updatedMember.toString()));
        Result<JsonObject> member = new Result<>(); gateway.member(member); member.success(); daily.success();
        assertEquals(originalScope, store.current().sessionKey);
        assertEquals("갱신된 이름", gateway.currentMember().get("name").getAsString());
        assertTrue(gateway.hasSession()); assertEquals(2, server.getRequestCount());
    }

    @Test public void listsCreatesAndDeletesMemberBoundRooms() throws Exception {
        seed(); server.enqueue(json("{\"rooms\":[],\"hasMore\":false,\"nextBeforeId\":null}"));
        Result<JsonObject> list = new Result<>(); gateway.rooms(30L, 20, list); list.success();
        assertEquals("/api/members/17/chat/rooms?beforeId=30&size=20", take().getPath());
        server.enqueue(json("{\"id\":8,\"title\":\"식사 이야기\"}").setResponseCode(201));
        Result<JsonObject> create = new Result<>(); gateway.createRoom(" 식사 이야기 ", create); create.success();
        RecordedRequest created = take();
        assertEquals("/api/members/17/chat/rooms", created.getPath());
        assertEquals("POST", created.getMethod()); assertEquals("식사 이야기", body(created).get("title").getAsString());
        server.enqueue(new MockResponse().setResponseCode(204));
        Result<Void> delete = new Result<>(); gateway.deleteRoom(8, delete); delete.success();
        RecordedRequest deleted = take(); assertEquals("DELETE", deleted.getMethod());
        assertEquals("/api/members/17/chat/rooms/8", deleted.getPath());
    }

    @Test public void roomWithoutTitleUsesServerDefaultRatherThanInventingAName() throws Exception {
        seed(); server.enqueue(json("{\"id\":8,\"title\":\"새 대화\"}").setResponseCode(201));
        Result<JsonObject> create = new Result<>(); gateway.createRoom(null, create); create.success();
        assertEquals(0, body(take()).size());
    }

    @Test public void roomMessagesCarryRoomOwnershipAndStableRequestUuid() throws Exception {
        seed(); server.enqueue(json("{\"messages\":[],\"hasMore\":false}"));
        Result<JsonObject> history = new Result<>(); gateway.roomHistory(8, 50L, 30, history); history.success();
        assertEquals("/api/members/17/chat/rooms/8/messages?beforeId=50&size=30", take().getPath());
        String uuid = UUID.randomUUID().toString();
        server.enqueue(json("{\"userMessage\":{\"id\":51,\"responseStatus\":\"PENDING\"}}").setResponseCode(202));
        Result<JsonObject> sent = new Result<>(); gateway.sendRoomChat(8, "오늘의 기록", uuid, sent);
        assertEquals("PENDING", sent.success().getAsJsonObject("userMessage").get("responseStatus").getAsString());
        RecordedRequest request = take(); assertEquals("/api/members/17/chat/rooms/8/messages", request.getPath());
        assertEquals(uuid, body(request).get("clientRequestId").getAsString());
        server.enqueue(json("{\"userMessage\":{\"id\":51,\"responseStatus\":\"FAILED\"}}"));
        Result<JsonObject> status = new Result<>(); gateway.roomChatStatus(8, 51, status); status.success();
        assertEquals("/api/members/17/chat/rooms/8/messages/51/status", take().getPath());
        server.enqueue(json("{\"userMessage\":{\"id\":51,\"responseStatus\":\"PENDING\"}}").setResponseCode(202));
        Result<JsonObject> retry = new Result<>(); gateway.retryRoomChat(8, 51, retry); retry.success();
        RecordedRequest retried = take(); assertEquals("POST", retried.getMethod());
        assertEquals("/api/members/17/chat/rooms/8/messages/51/retry", retried.getPath());
    }

    @Test public void invalidRoomIdsPagesAndMessageIdsNeverReachServer() throws Exception {
        seed(); Result<JsonObject> page = new Result<>(); gateway.rooms(null, 0, page);
        assertEquals(400, page.failure().status);
        Result<JsonObject> history = new Result<>(); gateway.roomHistory(0, null, 20, history);
        assertEquals(400, history.failure().status);
        Result<Void> deletion = new Result<>(); gateway.deleteRoom(-1, deletion);
        assertEquals(400, deletion.failure().status);
        Result<JsonObject> status = new Result<>(); gateway.roomChatStatus(1, 0, status);
        assertEquals(400, status.failure().status);
        Result<JsonObject> title = new Result<>(); gateway.createRoom(String.join("", java.util.Collections.nCopies(81, "a")), title);
        assertEquals(400, title.failure().status);
        Result<JsonObject> uuid = new Result<>(); gateway.sendRoomChat(1, "hello", "invalid", uuid);
        assertEquals(400, uuid.failure().status); assertEquals(0, server.getRequestCount());
    }

    @Test public void restaurantCoordinatesAreOnlyAnEphemeralPostBody() throws Exception {
        seed(); String memberBefore = gateway.currentMember().toString();
        server.enqueue(json("{\"provider\":\"google\",\"attribution\":\"Google Maps\",\"restaurants\":[]}"));
        Result<JsonObject> result = new Result<>(); gateway.nearbyRestaurants(37.5, 127.0, 1000, 10, result);
        assertEquals("google", result.success().get("provider").getAsString());
        RecordedRequest request = take(); assertEquals("POST", request.getMethod());
        assertEquals("/api/members/17/nearby-restaurants", request.getPath()); assertNull(request.getRequestUrl().query());
        JsonObject body = body(request); assertEquals(4, body.size());
        assertEquals(37.5, body.get("latitude").getAsDouble(), 0); assertEquals(127.0, body.get("longitude").getAsDouble(), 0);
        assertEquals(1000, body.get("radiusMeters").getAsInt()); assertEquals(10, body.get("maxResults").getAsInt());
        assertEquals(memberBefore, gateway.currentMember().toString());
        assertFalse(store.current().member.has("latitude")); assertFalse(store.current().member.has("longitude"));
    }

    @Test public void invalidRestaurantCoordinatesAndLimitsNeverReachServer() throws Exception {
        seed();
        for (double latitude : new double[]{Double.NaN, Double.POSITIVE_INFINITY, -90.1, 90.1}) {
            Result<JsonObject> result = new Result<>(); gateway.nearbyRestaurants(latitude, 127, 1000, 10, result);
            assertEquals(400, result.failure().status);
        }
        for (double longitude : new double[]{Double.NaN, Double.NEGATIVE_INFINITY, -180.1, 180.1}) {
            Result<JsonObject> result = new Result<>(); gateway.nearbyRestaurants(37, longitude, 1000, 10, result);
            assertEquals(400, result.failure().status);
        }
        for (int radius : new int[]{99, 5001}) {
            Result<JsonObject> result = new Result<>(); gateway.nearbyRestaurants(37, 127, radius, 10, result);
            assertEquals(400, result.failure().status);
        }
        for (int count : new int[]{0, 11}) {
            Result<JsonObject> result = new Result<>(); gateway.nearbyRestaurants(37, 127, 1000, count, result);
            assertEquals(400, result.failure().status);
        }
        assertEquals(0, server.getRequestCount());
    }

    @Test public void restaurantPostIsNeverAutomaticallyRetriedAndProviderErrorsStayTyped() throws Exception {
        seed(); server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST));
        Result<JsonObject> disconnected = new Result<>(); gateway.nearbyRestaurants(37.5, 127, 1000, 10, disconnected);
        assertEquals("NETWORK_ERROR", disconnected.failure().code); assertEquals(1, server.getRequestCount());
        server.enqueue(json("{\"message\":\"지도 검색 서비스를 사용할 수 없습니다.\"}").setResponseCode(503));
        Result<JsonObject> unavailable = new Result<>(); gateway.nearbyRestaurants(37.5, 127, 1000, 10, unavailable);
        assertEquals(503, unavailable.failure().status); assertEquals(2, server.getRequestCount());
    }

    @Test public void personalizedDiningUsesScopedEndpointAndOnlyEphemeralLocationInput() throws Exception {
        seed(); String memberBefore = gateway.currentMember().toString();
        server.enqueue(json("{\"provider\":\"google\",\"personalization\":{\"status\":\"LIMITED_RECORDS\"},\"restaurants\":[]}"));
        Result<JsonObject> result = new Result<>();
        gateway.nearbyRestaurantRecommendations(37.5, 127, 1500, 8, result);
        assertTrue(result.success().has("personalization"));
        RecordedRequest request = take(); assertEquals("POST", request.getMethod());
        assertEquals("/api/members/17/nearby-restaurants/recommendations", request.getPath());
        assertNull(request.getRequestUrl().query());
        JsonObject body = body(request); assertEquals(4, body.size());
        assertEquals(37.5, body.get("latitude").getAsDouble(), 0);
        assertEquals(127, body.get("longitude").getAsDouble(), 0);
        assertEquals(1500, body.get("radiusMeters").getAsInt());
        assertEquals(8, body.get("maxResults").getAsInt());
        assertEquals(memberBefore, gateway.currentMember().toString());
        assertFalse(store.current().member.has("personalization"));
    }

    @Test public void personalizedDiningRejectsInvalidInputsBeforeNetwork() throws Exception {
        seed();
        double[][] invalid = {{Double.NaN, 127, 1500, 8}, {37, 181, 1500, 8},
                {37, 127, 5001, 8}, {37, 127, 1500, 11}};
        for (double[] input : invalid) {
            Result<JsonObject> result = new Result<>();
            gateway.nearbyRestaurantRecommendations(input[0], input[1], (int) input[2], (int) input[3], result);
            assertEquals(400, result.failure().status);
        }
        assertEquals(0, server.getRequestCount());
    }

    @Test public void personalizedDiningDoesNotSilentlyFallbackOrRetry() throws Exception {
        seed(); server.enqueue(json("{\"message\":\"Not found\"}").setResponseCode(404));
        Result<JsonObject> missing = new Result<>();
        gateway.nearbyRestaurantRecommendations(37.5, 127, 1500, 8, missing);
        assertEquals(404, missing.failure().status); assertEquals(1, server.getRequestCount());
        server.enqueue(new MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST));
        Result<JsonObject> disconnected = new Result<>();
        gateway.nearbyRestaurantRecommendations(37.5, 127, 1500, 8, disconnected);
        assertEquals("NETWORK_ERROR", disconnected.failure().code); assertEquals(2, server.getRequestCount());
    }

    private void seed() { store.replace(SessionSnapshot.validate(authResponse(17, "fixture-access", "fixture-refresh"), null)); }
    private RecordedRequest take() throws Exception {
        RecordedRequest request = server.takeRequest(5, TimeUnit.SECONDS);
        assertNotNull("Expected an API request", request); return request;
    }
    private static JsonObject object(String value) { return JsonParser.parseString(value).getAsJsonObject(); }
    private static JsonObject body(RecordedRequest request) { return object(request.getBody().readUtf8()); }
    private static MockResponse json(String value) { return new MockResponse().addHeader("Content-Type", "application/json").setBody(value); }
    private static JsonObject missionCollectionFixture(String status) {
        boolean pending = "PENDING".equals(status), completed = "COMPLETED".equals(status);
        JsonObject collection = new JsonObject();
        collection.addProperty("id", 9001);
        collection.addProperty("missionDate", DAY.toString());
        collection.addProperty("status", status);
        collection.addProperty("generationSource", pending ? null : "POLICY");
        collection.addProperty("completedCount", completed ? 3 : 0);
        collection.addProperty("totalCount", pending ? 0 : 3);
        collection.addProperty("basicCount", pending ? 0 : 2);
        collection.addProperty("personalCount", pending ? 0 : 1);
        collection.addProperty("dailyRewardXp", 10);
        collection.addProperty("dailyRewardAwarded", completed);
        JsonArray items = new JsonArray();
        for (int index = 0; !pending && index < 3; index++) {
            JsonObject item = new JsonObject();
            item.addProperty("id", index + 123);
            item.addProperty("kind", index < 2 ? "BASIC" : "PERSONAL");
            item.addProperty("category", new String[]{"ACTIVITY", "HYDRATION", "RECOVERY"}[index]);
            item.addProperty("actionCode", "SYNTHETIC_ACTION_" + (index + 1));
            item.addProperty("targetValue", index + 1);
            item.addProperty("targetUnit", "synthetic-unit");
            item.addProperty("title", "합성 실천 " + (index + 1));
            item.addProperty("description", "검사 자료의 행동을 실천하세요.");
            item.addProperty("reason", "");
            item.addProperty("status", completed ? "COMPLETED" : "ACTIVE");
            item.addProperty("completedAt", completed ? DAY + "T03:10:00Z" : null);
            items.add(item);
        }
        collection.add("items", items);
        return collection;
    }
    private static JsonObject member(long id) {
        JsonObject member = new JsonObject(); member.addProperty("id", id);
        member.addProperty("name", "테스트 회원"); member.addProperty("email", "test@example.invalid");
        member.addProperty("profileCompleted", false); return member;
    }
    private static JsonObject authResponse(long id, String access, String refresh) {
        JsonObject response = new JsonObject(); response.add("member", member(id));
        response.addProperty("accessToken", access); response.addProperty("refreshToken", refresh);
        response.addProperty("accessTokenExpiresAt", Instant.now().plusSeconds(600).toString());
        response.addProperty("refreshTokenExpiresAt", Instant.now().plusSeconds(3600).toString()); return response;
    }

    private static final class Result<T> implements HealthGateway.Callback<T> {
        private final CountDownLatch done = new CountDownLatch(1);
        private volatile T value; private volatile ApiError error;
        @Override public void onSuccess(T value) { this.value = value; done.countDown(); }
        @Override public void onError(ApiError error) { this.error = error; done.countDown(); }
        T success() throws Exception { await(); assertNull(error == null ? "" : error.code, error); return value; }
        ApiError failure() throws Exception { await(); assertNotNull("Expected API failure", error); return error; }
        private void await() throws Exception { assertTrue("API callback timed out", done.await(8, TimeUnit.SECONDS)); }
    }

    private static final class MemoryStore implements SessionStore {
        private SessionSnapshot value;
        boolean clearPersistent = true;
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
        @Override public boolean lastClearWasPersistent() { return clearPersistent; }
    }
}
