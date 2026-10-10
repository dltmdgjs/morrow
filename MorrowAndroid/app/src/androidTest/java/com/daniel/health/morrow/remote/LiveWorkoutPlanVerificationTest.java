package com.daniel.health.morrow.remote;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.SystemClock;
import android.util.Base64;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.LiveActivity;
import com.daniel.health.morrow.LiveState;
import com.daniel.health.morrow.data.ChatPresentation;
import com.daniel.health.morrow.data.WorkoutPlans;
import com.daniel.health.morrow.ui.ChatPresentationView;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.junit.Assume;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.junit.Assert.*;

/**
 * Explicitly opted-in, real-provider UI journey against the existing signed-in development app.
 * Requires fresh human permission to send its health context to AI and add ONE exercise record.
 * Never signs in/out, clears preferences, deletes records or substitutes a gateway/provider.
 * The private cache checkpoint contains the original health snapshot and scoped IDs solely to
 * resume the same journey after interruption. Export ONLY REPORT, never CHECKPOINT or raw logs.
 * A repeated run requires resumeVerification=true and reuses the same room/plan/item; it never
 * automatically repeats an uncertain AI or completion write. No secrets or private prose are
 * included in the safe report or captured widgets. Routine instrumentation skips this test.
 * After an actual no-GUI recommendation and a code fix, an operator may additionally pass
 * refreshRecommendation=true WITH resumeVerification=true to issue at most one explicit new
 * turn in that same room. It is allowed only before planning/recording and when the original
 * completed answer contains no WORKOUT_OPTIONS; the original messages remain unchanged.
 */
@RunWith(AndroidJUnit4.class)
public final class LiveWorkoutPlanVerificationTest {
    public static final String REPORT = "live-workout-plan-verification.json";
    private static final String CHECKPOINT = "live-workout-plan-private-checkpoint.json";
    private static final String PROMPT = "오늘 건강 목표와 식사·운동 기록을 참고해서 오늘 할 수 있는 운동을 추천해줘. 운동 이름과 시간을 구체적으로 알려줘.";
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private final JsonObject report = new JsonObject();
    private Context context;
    private SessionSnapshot session;
    private HttpUrl origin;
    private OkHttpClient client;
    private ActivityScenario<LiveActivity> scenario;
    private JsonObject checkpoint;
    private LocalDate today;
    private String stage = "GUARDS";
    private long roomId, sourceId, planId, itemId, completedRecordId;
    private boolean completionVerified;

    @Test public void realRecommendationCreatesChecklistAndOneAutomaticRecordWithoutChangingExistingData() throws Exception {
        Assume.assumeTrue("Requires explicit live opt-in and human approval", "true".equalsIgnoreCase(
                InstrumentationRegistry.getArguments().getString("liveWorkoutPlan", "false")));
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("Only the existing development app is in scope", "com.daniel.health.morrow", context.getPackageName());
        assertEquals("Only the local development server is in scope", "http://10.0.2.2:8080/", BuildConfig.API_BASE_URL);
        assertTrue("A debug app is required", BuildConfig.DEBUG);
        origin = Transport.baseUrl(BuildConfig.API_BASE_URL, true);
        session = readOnlySession();
        // Avoid normal UI token rotation during this bounded test. No test authenticator exists.
        assertTrue("Reopen the app normally to refresh before testing; session is not changed here",
                session.accessExpiresAt > System.currentTimeMillis() + 300_000);
        client = Transport.client(false).readTimeout(180, TimeUnit.SECONDS).callTimeout(210, TimeUnit.SECONDS).build();
        today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        report.addProperty("date", today.toString());
        report.addProperty("mode", "REAL_PROVIDER_UI_JOURNEY");
        report.addProperty("authenticationWritesIssuedByVerifier", 0);
        report.addProperty("existingHealthRecordDeletesOrUpdatesIssued", 0);
        report.addProperty("additionalExerciseRecordsAllowed", 1);
        report.addProperty("providerSucceeded", false);
        report.addProperty("verificationPassed", false);
        try {
            stage = "BASELINE";
            prepareCheckpoint();
            roomId = number(checkpoint, "roomId", 0);
            if (roomId == 0) {
                assertFalse("An uncertain room creation must be reconciled, never automatically repeated", flag(checkpoint, "roomCreationIssued"));
                checkpoint.addProperty("roomCreationIssued", true); saveCheckpoint();
                JsonObject request = new JsonObject(); request.addProperty("title", "운동 계획 적용 검증 · " + today + " · " + UUID.randomUUID().toString().substring(0, 8));
                JsonObject room = member("POST", "chat/rooms", request).getAsJsonObject();
                roomId = positive(room, "id"); checkpoint.addProperty("roomId", roomId); saveCheckpoint();
            }
            launchCoach();
            scenario.onActivity(activity -> state(activity).openChat(roomId, "운동 계획 적용 검증"));
            await(value -> !value.chatLoading && value.chatError.isEmpty(), 25_000, "Existing verification room must open");
            JsonObject history = member("GET", "chat/rooms/" + roomId + "/messages?size=30", null).getAsJsonObject();
            boolean explicitRefresh = "true".equalsIgnoreCase(InstrumentationRegistry.getArguments().getString("refreshRecommendation", "false"));
            if (explicitRefresh && !flag(checkpoint, "recommendationRefreshIssued")) {
                assertTrue("A new verification turn requires explicit resume of the same journey", report.get("resumedSameJourney").getAsBoolean());
                assertTrue("Only a prior already-issued recommendation may be refreshed", flag(checkpoint, "recommendationIssued"));
                assertEquals("Only one original recommendation can precede the explicit refresh", 2, history.getAsJsonArray("messages").size());
                JsonObject oldUser = history.getAsJsonArray("messages").get(0).getAsJsonObject();
                JsonObject oldAnswer = history.getAsJsonArray("messages").get(1).getAsJsonObject();
                assertEquals("USER", text(oldUser, "role")); assertEquals(PROMPT, text(oldUser, "content"));
                assertEquals("An uncertain or failed AI request must not be refreshed by this verification path", "SUCCEEDED", text(oldUser, "responseStatus"));
                assertEquals("ASSISTANT", text(oldAnswer, "role"));
                assertFalse("A verified workout GUI must be reused, never regenerated", hasWorkoutOptions(oldAnswer));
                assertFalse("No planning write may precede a refresh", flag(checkpoint, "creationIssued"));
                assertFalse("No completion write may precede a refresh", flag(checkpoint, "completionIssued"));
                assertNull("The original answer must not already have a plan", plans().source(positive(oldAnswer, "id")));
                assertTrue("Existing plans must be untouched before a refresh", jsonEquivalent(checkpoint.getAsJsonArray("existingPlans"), plansJson().getAsJsonArray("plans")));
                assertNoHealthChanges();
                checkpoint.add("initialRecommendationMessages", history.getAsJsonArray("messages").deepCopy());
                checkpoint.addProperty("recommendationRefreshIssued", true); saveCheckpoint();
                stage = "SEND_EXPLICIT_POST_FIX_RECOMMENDATION_UI";
                sendRecommendationUi();
            }
            if (history.getAsJsonArray("messages").isEmpty()) {
                assertFalse("An explicit refresh cannot create an initial recommendation", explicitRefresh);
                assertFalse("A prior uncertain AI write must be reconciled, never automatically repeated", flag(checkpoint, "recommendationIssued"));
                assertNoHealthChanges();
                checkpoint.addProperty("recommendationIssued", true); saveCheckpoint();
                stage = "SEND_REAL_RECOMMENDATION_UI";
                sendRecommendationUi();
            }
            stage = "AWAIT_REAL_RECOMMENDATION";
            await(value -> !value.chatLoading && !value.chatSending && value.pendingUserId == null
                    && !value.messages.isEmpty(), 190_000, "Real recommendation must settle without a retry");
            scenario.onActivity(activity -> assertTrue("Recommendation transport must succeed", state(activity).chatError.isEmpty()));
            history = member("GET", "chat/rooms/" + roomId + "/messages?size=30", null).getAsJsonObject();
            boolean refreshed = flag(checkpoint, "recommendationRefreshIssued");
            int expectedMessageCount = refreshed ? 4 : 2;
            assertEquals("Only the initial request and at most one explicitly requested post-fix turn are in scope", expectedMessageCount, history.getAsJsonArray("messages").size());
            if (refreshed) {
                JsonArray original = new JsonArray(); original.add(history.getAsJsonArray("messages").get(0)); original.add(history.getAsJsonArray("messages").get(1));
                assertTrue("The original recommendation history must be retained unchanged", jsonEquivalent(checkpoint.getAsJsonArray("initialRecommendationMessages"), original));
            }
            report.addProperty("recommendationRequestCount", refreshed ? 2 : 1);
            report.addProperty("explicitPostFixRecommendation", refreshed);
            report.addProperty("originalRecommendationHistoryPreserved", true);
            JsonObject user = history.getAsJsonArray("messages").get(expectedMessageCount - 2).getAsJsonObject();
            JsonObject answer = history.getAsJsonArray("messages").get(expectedMessageCount - 1).getAsJsonObject();
            assertEquals("USER", text(user, "role")); assertEquals(PROMPT, text(user, "content"));
            assertEquals("A fixed fallback does not count as provider success", "SUCCEEDED", text(user, "responseStatus"));
            assertEquals("ASSISTANT", text(answer, "role"));
            assertTrue("A real explanatory recommendation is required", text(answer, "content").length() > 50);
            sourceId = positive(answer, "id");
            ChatPresentation presentation = ChatPresentation.parse(answer.getAsJsonObject("presentation"));
            assertTrue("Actual provider must produce a verified workout GUI, not text fallback", presentation.available());
            JsonObject workoutBlock = null;
            for (JsonElement value : answer.getAsJsonObject("presentation").getAsJsonArray("blocks")) {
                JsonObject candidate = value.getAsJsonObject();
                if ("WORKOUT_OPTIONS".equals(text(candidate, "type"))) { assertNull("Only one workout proposal is allowed", workoutBlock); workoutBlock = candidate; }
            }
            assertNotNull("WORKOUT_OPTIONS is required", workoutBlock);
            assertEquals(today.toString(), text(workoutBlock, "startDate")); assertEquals(today.toString(), text(workoutBlock, "endDate"));
            verifyCatalog(workoutBlock.getAsJsonArray("workouts"));
            report.addProperty("providerSucceeded", true); report.addProperty("verifiedCatalogProposal", true);
            report.addProperty("proposedWorkoutCount", workoutBlock.getAsJsonArray("workouts").size());
            checkpoint.addProperty("sourceId", sourceId); saveCheckpoint();
            scenario.onActivity(activity -> {
                View message = root(activity).findViewWithTag("chat-message-" + sourceId);
                assertNotNull("Actual saved assistant message must render", message);
                assertNotNull("Actual workout graphics must render", message.findViewWithTag(ChatPresentationView.TAG));
                assertNotNull("Plan invitation must render", message.findViewWithTag("chat-create-workout-plan"));
            });
            stage = "CREATE_PLAN_UI";
            WorkoutPlans plans = plans(); WorkoutPlans.Plan plan = plans.source(sourceId);
            if (plan == null) {
                assertNoHealthChanges();
                assertFalse("A prior uncertain create must be reconciled, never automatically repeated", flag(checkpoint, "creationIssued"));
                checkpoint.addProperty("creationIssued", true); saveCheckpoint();
                scenario.onActivity(activity -> {
                    View create = root(activity).findViewWithTag("chat-create-workout-plan");
                    assertNotNull("Actual plan invitation is required", create); assertTrue(create.isEnabled()); assertTrue(create.performClick());
                });
                onView(withText("계획 만들기")).perform(click());
                await(value -> !value.workoutBusy && value.hasWorkoutPlan(sourceId), 30_000, "Confirmed plan must save");
                assertNoHealthChanges(); report.addProperty("creationDidNotCreateExercise", true);
                plans = plans(); plan = plans.source(sourceId);
            }
            assertNotNull("Confirmed plan must persist", plan); planId = plan.id;
            assertEquals(workoutBlock.getAsJsonArray("workouts").size(), plan.items.size());
            assertTrue("Existing plans must remain untouched", jsonEquivalent(checkpoint.getAsJsonArray("existingPlans"), withoutSource(plansJson(), sourceId)));
            itemId = plan.items.get(0).id;
            checkpoint.addProperty("planId", planId); checkpoint.addProperty("itemId", itemId); saveCheckpoint();
            scenario.onActivity(activity -> state(activity).closeChat());
            await(value -> !value.chatOpen && !value.workoutBusy && value.workoutPlans != null && value.workoutPlans.source(sourceId) != null,
                    25_000, "Saved plan must appear on coach home");
            scenario.onActivity(activity -> {
                View mission = root(activity).findViewWithTag("mission-collection"), workout = root(activity).findViewWithTag("today-workout");
                assertNotNull("Today workout card is required", workout); assertNotNull("Today mission card is required", mission);
                assertSame(mission.getParent(), workout.getParent());
                ViewGroup parent = (ViewGroup) mission.getParent(); assertTrue(parent.indexOfChild(workout) > parent.indexOfChild(mission));
                assertNotNull(root(activity).findViewWithTag("workout-plan-" + planId));
            });
            report.addProperty("todayWorkoutBelowMissions", true);
            stage = "COMPLETE_ONE_ITEM_UI";
            if (!plan.item(itemId).completed) {
                assertNoHealthChanges();
                assertFalse("A prior uncertain completion requires reconciliation, never automatic repeat", flag(checkpoint, "completionIssued"));
                for (WorkoutPlans.Item item : plan.items) assertFalse("Planning must leave every item unchecked", item.completed);
                checkpoint.addProperty("completionIssued", true); saveCheckpoint();
                scenario.onActivity(activity -> {
                    View check = root(activity).findViewWithTag("workout-complete-" + itemId);
                    assertNotNull("Actual completion checkbox is required", check); assertTrue(check.isEnabled()); assertTrue(check.performClick());
                });
                await(value -> !value.workoutBusy && value.workoutPlans != null && value.workoutPlans.plan(planId) != null
                        && (value.workoutPlans.plan(planId).item(itemId).completed || !value.workoutError.isEmpty()),
                        30_000, "Completion must settle without an automatic repost");
                scenario.onActivity(activity -> assertTrue("Completion must succeed without adding a weight record", state(activity).workoutError.isEmpty()));
                plans = plans(); plan = plans.plan(planId);
            }
            WorkoutPlans.Item completed = plan.item(itemId);
            assertTrue("Server-confirmed completion is required", completed.completed);
            assertNotNull(completed.exerciseRecordId); completedRecordId = completed.exerciseRecordId;
            assertEquals("Only one plan item may be completed", 1, plan.completedCount);
            stage = "VERIFY_AUTOMATIC_RECORD";
            JsonArray afterExercises = records("exercises");
            JsonObject added = singleAddedRecord(checkpoint.getAsJsonArray("exercises"), afterExercises, completedRecordId);
            assertEquals(today.toString(), text(added, "date")); assertEquals(completed.name, text(added, "exerciseName"));
            assertEquals(completed.exerciseMasterId, positive(added, "exerciseMasterId"));
            assertEquals(completed.durationMinutes, added.get("duration").getAsInt());
            assertEquals(completed.caloriesBurned.intValue(), added.get("caloriesBurned").getAsInt());
            assertTrue("Actual MET snapshot is required", decimal(added, "metSnapshot").signum() > 0);
            assertTrue("Actual recorded body weight is required", decimal(added, "bodyWeightUsed").signum() > 0);
            int independentlyCalculated = decimal(added, "metSnapshot").multiply(new BigDecimal("3.5"))
                    .multiply(decimal(added, "bodyWeightUsed")).multiply(BigDecimal.valueOf(completed.durationMinutes))
                    .divide(BigDecimal.valueOf(200), 0, RoundingMode.HALF_UP).intValueExact();
            assertEquals("Automatic calories must follow MET × actual weight × duration", independentlyCalculated, completed.caloriesBurned.intValue());
            assertNonExerciseDataUnchanged();
            completionVerified = true;
            report.addProperty("automaticExerciseRecordCount", 1); report.addProperty("existingExerciseRecordsUnchanged", true);
            report.addProperty("recordMatchesCatalogAndPlan", true); report.addProperty("caloriesMatchIndependentMetFormula", true);
            report.addProperty("testExerciseName", completed.name); report.addProperty("testExerciseDurationMinutes", completed.durationMinutes);
            report.addProperty("testExerciseCaloriesBurned", completed.caloriesBurned);
            stage = "VERIFY_IDEMPOTENT_COMPLETION";
            JsonObject completeBody = new JsonObject(); completeBody.addProperty("date", today.toString());
            JsonObject replay = member("POST", "workout-plans/" + planId + "/items/" + itemId + "/complete", completeBody).getAsJsonObject();
            assertTrue("Duplicate completion must preserve the entire plan result", plansJson().equals(replay));
            assertTrue("Duplicate completion must not create another exercise", afterExercises.equals(records("exercises")));
            report.addProperty("duplicateCompletionCreatedNoRecord", true);
            stage = "VERIFY_DAILY_CALENDAR_AND_REOPEN";
            verifyAggregates(afterExercises);
            await(value -> !value.loading && value.todayRecord != null && !value.workoutBusy
                    && value.workoutPlans != null && value.workoutPlans.plan(planId).item(itemId).completed
                    && value.recentCalendar.summary != null && value.recentCalendar.summary.day(today).hasExercise,
                    30_000, "Automatic completion must refresh calories and the calendar indicator");
            JsonObject expectedDaily = member("GET", "daily-records?date=" + today, null).getAsJsonObject();
            scenario.onActivity(activity -> {
                assertTrue("Displayed daily aggregate must match independent API", expectedDaily.equals(state(activity).todayRecord));
                View check = root(activity).findViewWithTag("workout-complete-" + itemId);
                assertNotNull(check); assertFalse("Completed checkbox is read-only", check.isEnabled());
                // A completed row omits personalized reasons. Do not capture other existing
                // plans or unchecked recommendations, which may contain private health prose.
                capture(root(activity).findViewWithTag("workout-item-" + itemId), "live-workout-checklist.png");
            });
            report.addProperty("dailyCaloriesAndCalendarUpdated", true);
            scenario.close(); scenario = null; launchCoach();
            await(value -> value.workoutPlans != null && value.workoutPlans.plan(planId) != null
                    && value.workoutPlans.plan(planId).item(itemId).completed, 25_000, "Reopened app must restore completed plan");
            assertTrue("Reopening must not create another exercise", afterExercises.equals(records("exercises")));
            assertTrue("Existing plans must remain unchanged after completion and reopening",
                    jsonEquivalent(checkpoint.getAsJsonArray("existingPlans"), withoutSource(plansJson(), sourceId)));
            report.addProperty("reopenedAppChecklistPersisted", true);
            report.addProperty("existingPlansUnchanged", true);
            stage = "COMPLETE"; report.addProperty("verificationPassed", true);
        } finally {
            report.addProperty("lastStage", stage);
            try {
                if (scenario != null) scenario.close();
            } catch (RuntimeException | AssertionError failure) {
                report.addProperty("activityCloseFailed", true); report.addProperty("verificationPassed", false);
            }
            try {
                if (checkpoint != null) {
                    boolean nonExerciseSame = nonExerciseDataUnchanged();
                    JsonArray current = records("exercises");
                    boolean existingSame = existingRowsUnchanged(checkpoint.getAsJsonArray("exercises"), current);
                    int added = current.size() - checkpoint.getAsJsonArray("exercises").size();
                    report.addProperty("profileFoodAndWeightUnchanged", nonExerciseSame);
                    report.addProperty("existingExerciseRecordsUnchanged", existingSame);
                    report.addProperty("actualAddedExerciseRecordCount", added);
                    report.addProperty("automaticRecordVerified", completionVerified);
                    if (!nonExerciseSame || !existingSame || added > 1) report.addProperty("verificationPassed", false);
                }
            } catch (RuntimeException | AssertionError failure) {
                report.addProperty("preservationCheckIncomplete", true);
                report.addProperty("preservationCheckErrorType", failure.getClass().getSimpleName());
                report.addProperty("verificationPassed", false);
            }
            try {
                boolean unchanged = sameAuthentication(session, readOnlySession());
                report.addProperty("authenticationSessionUnchanged", unchanged);
                if (!unchanged) report.addProperty("verificationPassed", false);
            } catch (RuntimeException | AssertionError failure) {
                report.addProperty("authenticationCheckIncomplete", true); report.addProperty("verificationPassed", false);
            } finally {
                try { writeJson(new File(context.getCacheDir(), REPORT), report); }
                finally { client.connectionPool().evictAll(); }
            }
        }
        assertTrue("Safe verification report must indicate every required check passed", report.get("verificationPassed").getAsBoolean());
        assertTrue("Authentication material must remain unchanged", sameAuthentication(session, readOnlySession()));
        assertTrue("All existing profile/food/weight records must remain unchanged", report.get("profileFoodAndWeightUnchanged").getAsBoolean());
        assertTrue("Existing exercise records must remain unchanged", report.get("existingExerciseRecordsUnchanged").getAsBoolean());
        assertEquals("Exactly one permitted test exercise must be added", 1, report.get("actualAddedExerciseRecordCount").getAsInt());
    }

    private void prepareCheckpoint() throws IOException {
        File file = new File(context.getCacheDir(), CHECKPOINT);
        boolean resume = "true".equalsIgnoreCase(InstrumentationRegistry.getArguments().getString("resumeVerification", "false"));
        if (file.isFile()) {
            assertTrue("A live checkpoint already exists; explicitly resume the same journey instead of adding another record", resume);
            try (InputStreamReader input = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8)) {
                checkpoint = JsonParser.parseReader(input).getAsJsonObject();
            }
            assertEquals("Cannot resume on a different date", today.toString(), text(checkpoint, "date"));
            assertEquals("Cannot resume on another account", session.memberId, positive(checkpoint, "memberId"));
            report.addProperty("resumedSameJourney", true);
        } else {
            assertFalse("Resume requires the existing private checkpoint", resume);
            checkpoint = new JsonObject(); checkpoint.addProperty("date", today.toString()); checkpoint.addProperty("memberId", session.memberId);
            checkpoint.add("member", member("GET", "", null));
            checkpoint.add("foods", records("foods")); checkpoint.add("weights", records("weights")); checkpoint.add("exercises", records("exercises"));
            checkpoint.add("existingPlans", plansJson().getAsJsonArray("plans")); saveCheckpoint();
            report.addProperty("resumedSameJourney", false);
        }
        boolean usableWeight = false;
        for (JsonElement row : checkpoint.getAsJsonArray("weights"))
            if (!LocalDate.parse(text(row.getAsJsonObject(), "date")).isAfter(today)) usableWeight = true;
        assertTrue("An existing measured weight is needed; this verifier never adds or modifies weight records", usableWeight);
    }
    private void launchCoach() {
        scenario = ActivityScenario.launch(LiveActivity.class);
        await(value -> !value.loading && !value.unauthorized && value.member != null && !value.workoutBusy && value.workoutPlans != null,
                30_000, "Existing signed-in app must load without recovery or reset");
        scenario.onActivity(activity -> assertTrue(root(activity).findViewWithTag("nav-coach").performClick()));
    }
    private void sendRecommendationUi() {
        scenario.onActivity(activity -> {
            View content = root(activity); EditText composer = findComposer(content);
            assertNotNull("Actual chat composer is required", composer); composer.setText(PROMPT);
            View send = findDescription(content, "메시지 보내기"); assertNotNull("Actual send action is required", send);
            assertTrue("Chat send must be enabled", send.isEnabled()); assertTrue(send.performClick());
        });
    }
    private static boolean hasWorkoutOptions(JsonObject answer) {
        JsonElement value = answer.get("presentation"); if (value == null || !value.isJsonObject()) return false;
        JsonElement blocks = value.getAsJsonObject().get("blocks"); if (blocks == null || !blocks.isJsonArray()) return false;
        for (JsonElement row : blocks.getAsJsonArray()) if (row.isJsonObject()
                && row.getAsJsonObject().has("type") && "WORKOUT_OPTIONS".equals(row.getAsJsonObject().get("type").getAsString())) return true;
        return false;
    }
    private void await(Predicate<LiveState> predicate, long timeout, String message) {
        AtomicBoolean done = new AtomicBoolean(); long deadline = SystemClock.uptimeMillis() + timeout;
        while (!done.get() && SystemClock.uptimeMillis() < deadline) {
            scenario.onActivity(activity -> { assertFalse("App must remain signed in", state(activity).unauthorized); done.set(predicate.test(state(activity))); });
            if (!done.get()) SystemClock.sleep(80);
        }
        assertTrue(message + " at " + stage + "; inspect the safe report, not private logs", done.get());
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }
    private void verifyCatalog(JsonArray proposals) {
        assertTrue(proposals.size() >= 1 && proposals.size() <= 5); Set<Long> seen = new HashSet<>(); int minutes = 0;
        for (JsonElement value : proposals) {
            JsonObject proposal = value.getAsJsonObject(); long id = positive(proposal, "exerciseMasterId");
            assertTrue("Proposal exercises must be unique", seen.add(id)); String name = text(proposal, "name");
            HttpUrl url = origin.resolve("api/exercises/search").newBuilder().addQueryParameter("keyword", name).build();
            JsonArray catalog = request("GET", url, null).getAsJsonArray(); boolean found = false;
            for (JsonElement row : catalog) {
                JsonObject entry = row.getAsJsonObject();
                if (positive(entry, "id") == id) { assertEquals(name, text(entry, "name")); assertEquals("DURATION", text(entry, "inputType")); assertTrue(decimal(entry, "met").signum() > 0); found = true; }
            }
            assertTrue("Every suggested ID must exist in the active actual catalog", found);
            int duration = proposal.get("durationMinutes").getAsInt(); assertTrue(duration >= 1 && duration <= 180); minutes += duration;
        }
        assertTrue(minutes <= 240);
    }
    private void verifyAggregates(JsonArray exercises) {
        int minutes = 0, calories = 0;
        for (JsonElement row : exercises) { JsonObject value = row.getAsJsonObject(); if (today.toString().equals(text(value, "date"))) { minutes += value.get("duration").getAsInt(); calories += value.get("caloriesBurned").getAsInt(); } }
        JsonObject summary = member("GET", "daily-records?date=" + today, null).getAsJsonObject().getAsJsonObject("exerciseSummary");
        assertEquals(minutes, summary.get("totalDuration").getAsInt()); assertEquals(calories, summary.get("totalCaloriesBurned").getAsInt());
    }
    private JsonObject singleAddedRecord(JsonArray before, JsonArray after, long expectedId) {
        assertTrue("Every persisted field value of existing exercises must remain unchanged (nullable object absence is equivalent)", existingRowsUnchanged(before, after));
        assertEquals("Only one exercise may be added", before.size() + 1, after.size());
        for (JsonElement value : after) if (positive(value.getAsJsonObject(), "id") == expectedId) return value.getAsJsonObject();
        throw new AssertionError("Completion record must be retrievable independently");
    }
    private static boolean existingRowsUnchanged(JsonArray before, JsonArray after) {
        for (JsonElement old : before) {
            boolean found = false; long id = positive(old.getAsJsonObject(), "id");
            for (JsonElement value : after) if (positive(value.getAsJsonObject(), "id") == id) { found = jsonEquivalent(value, old); break; }
            if (!found) return false;
        }
        return true;
    }
    private void assertNoHealthChanges() {
        assertNonExerciseDataUnchanged(); assertTrue("Recommendation/planning must not create exercise records", jsonEquivalent(checkpoint.getAsJsonArray("exercises"), records("exercises")));
    }
    private void assertNonExerciseDataUnchanged() { assertTrue("Profile, foods and weights must remain unchanged", nonExerciseDataUnchanged()); }
    private boolean nonExerciseDataUnchanged() {
        boolean profileSame = jsonEquivalent(checkpoint.get("member"), member("GET", "", null));
        boolean foodSame = jsonEquivalent(checkpoint.get("foods"), records("foods"));
        boolean weightSame = jsonEquivalent(checkpoint.get("weights"), records("weights"));
        // Export only component flags, never a changed field value or personal JSON diff.
        report.addProperty("memberProfileUnchanged", profileSame);
        report.addProperty("foodRecordsUnchanged", foodSame);
        report.addProperty("weightRecordsUnchanged", weightSame);
        return profileSame && foodSame && weightSame;
    }
    /** Legacy Gson checkpoints omitted null object properties. Compare nullable absence only;
     * preserve all non-null values, identifiers, nested structure and array ordering/elements.
     * This never rebases the existing checkpoint to current records. */
    private static boolean jsonEquivalent(JsonElement first, JsonElement second) {
        return withoutObjectNulls(first).equals(withoutObjectNulls(second));
    }
    private static JsonElement withoutObjectNulls(JsonElement value) {
        if (value == null || value.isJsonNull()) return JsonNull.INSTANCE;
        if (value.isJsonObject()) {
            JsonObject result = new JsonObject();
            for (String key : value.getAsJsonObject().keySet()) {
                JsonElement child = value.getAsJsonObject().get(key);
                if (child != null && !child.isJsonNull()) result.add(key, withoutObjectNulls(child));
            }
            return result;
        }
        if (value.isJsonArray()) {
            JsonArray result = new JsonArray();
            for (JsonElement child : value.getAsJsonArray()) result.add(withoutObjectNulls(child));
            return result;
        }
        return value.deepCopy();
    }
    @Test public void checkpointNullCanonicalizationPreservesEveryValueAndArrayElement() {
        // Pure synthetic JSON only: no app launch, session reads, network, AI or health writes.
        JsonElement actual = JsonParser.parseString("{\"id\":1,\"optional\":null,\"nested\":{\"a\":null,\"value\":4},\"rows\":[{\"missing\":null,\"value\":7},null]}");
        JsonElement legacy = JsonParser.parseString(new GsonBuilder().create().toJson(actual));
        assertFalse("The legacy writer omitted nullable object properties", actual.equals(legacy));
        assertTrue("Nullable object absence is semantically equivalent after reload", jsonEquivalent(actual, legacy));
        assertTrue("Future checkpoints preserve explicit nulls", actual.equals(JsonParser.parseString(new GsonBuilder().serializeNulls().create().toJson(actual))));
        assertFalse("A changed non-null measurement must remain detectable", jsonEquivalent(actual,
                JsonParser.parseString("{\"id\":1,\"nested\":{\"value\":5},\"rows\":[{\"value\":7},null]}")));
        assertFalse("A changed identifier must remain detectable", jsonEquivalent(actual,
                JsonParser.parseString("{\"id\":2,\"nested\":{\"value\":4},\"rows\":[{\"value\":7},null]}")));
        assertFalse("Array ordering must remain exact", jsonEquivalent(actual,
                JsonParser.parseString("{\"id\":1,\"nested\":{\"value\":4},\"rows\":[null,{\"value\":7}]}")));
        assertFalse("Null array elements must never be removed", jsonEquivalent(actual,
                JsonParser.parseString("{\"id\":1,\"nested\":{\"value\":4},\"rows\":[{\"value\":7}]}")));
        assertTrue("Canonicalization must not mutate the input baseline", actual.getAsJsonObject().has("optional"));
        assertTrue("Canonicalization must preserve the original null array element", actual.getAsJsonObject().getAsJsonArray("rows").get(1).isJsonNull());
    }
    private JsonArray records(String name) { return member("GET", name + "?startDate=1000-01-01&endDate=9999-12-31", null).getAsJsonArray(); }
    private JsonObject plansJson() { return member("GET", "workout-plans?date=" + today, null).getAsJsonObject(); }
    private WorkoutPlans plans() { return WorkoutPlans.parse(plansJson()); }
    private static JsonArray withoutSource(JsonObject collection, long source) {
        JsonArray result = new JsonArray(); for (JsonElement row : collection.getAsJsonArray("plans"))
            if (positive(row.getAsJsonObject(), "sourceMessageId") != source) result.add(row); return result;
    }
    private JsonElement member(String method, String suffix, JsonObject body) {
        String path = suffix.split("\\?", 2)[0];
        boolean allowed = "GET".equals(method) && (path.isEmpty() || Set.of("foods", "weights", "exercises", "workout-plans", "daily-records").contains(path)
                || path.equals("chat/rooms/" + roomId + "/messages"))
                || "POST".equals(method) && path.equals("chat/rooms") && roomId == 0
                || "POST".equals(method) && completedRecordId > 0 && path.equals("workout-plans/" + planId + "/items/" + itemId + "/complete");
        assertTrue("Verifier may only read scoped health data, create one chat and replay its confirmed item", allowed);
        return request(method, origin.resolve("api/members/" + session.memberId + (suffix.isEmpty() ? "" : "/" + suffix)), body);
    }
    private JsonElement request(String method, HttpUrl url, JsonObject body) {
        assertTrue("Credentials may only go to the configured local server", url != null && Transport.sameOrigin(origin, url));
        assertTrue("Original access token must remain valid; no test authenticator is installed", session.accessExpiresAt > System.currentTimeMillis());
        assertTrue("Original authentication must remain unchanged", sameAuthentication(session, readOnlySession()));
        Request.Builder request = new Request.Builder().url(url).header("Authorization", "Bearer " + session.accessToken);
        if ("POST".equals(method)) request.post(RequestBody.create(body.toString(), JSON)); else request.get();
        try (Response response = client.newCall(request.build()).execute()) {
            assertTrue("Scoped request failed with HTTP " + response.code() + " at " + stage + "; no body or credentials were exported", response.isSuccessful());
            assertNotNull(response.body());
            try { return JsonParser.parseString(response.body().string()); }
            catch (RuntimeException malformed) { throw new AssertionError("Invalid scoped JSON response; raw body was not exported"); }
        } catch (IOException failure) { throw new AssertionError("Scoped request failed at " + stage + ": " + failure.getClass().getSimpleName()); }
    }
    private SessionSnapshot readOnlySession() {
        try {
            String encrypted = context.getSharedPreferences("morrow_remote_session_v1", Context.MODE_PRIVATE).getString("encrypted_session", null);
            if (encrypted == null) throw new IllegalStateException();
            ByteBuffer payload = ByteBuffer.wrap(Base64.decode(encrypted, Base64.NO_WRAP)); int size = payload.getInt();
            if (size != 12 || payload.remaining() <= size + 16) throw new IllegalStateException();
            byte[] iv = new byte[size]; payload.get(iv); byte[] ciphertext = new byte[payload.remaining()]; payload.get(ciphertext);
            KeyStore keys = KeyStore.getInstance("AndroidKeyStore"); keys.load(null); java.security.Key key = keys.getKey("morrow_remote_session_aes_v1", null);
            if (!(key instanceof SecretKey)) throw new IllegalStateException();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
            cipher.updateAAD(("morrow-session-v1|" + origin).getBytes(StandardCharsets.UTF_8));
            SessionSnapshot result = new Gson().fromJson(new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8), SessionSnapshot.class);
            if (result == null || result.memberId <= 0 || result.sessionKey == null || result.member == null
                    || !validToken(result.accessToken) || !validToken(result.refreshToken) || result.refreshExpiresAt <= System.currentTimeMillis()) throw new IllegalStateException();
            return result;
        } catch (Exception invalid) { throw new AssertionError("Existing secure session is unavailable; no preferences or key were changed"); }
    }
    private static boolean validToken(String value) { return value != null && !value.isEmpty() && value.length() <= 16_384
            && value.chars().allMatch(c -> c > 32 && c < 127); }
    private static boolean sameAuthentication(SessionSnapshot first, SessionSnapshot second) { return first != null && second != null
            && first.memberId == second.memberId && first.sessionKey.equals(second.sessionKey)
            && first.accessToken.equals(second.accessToken) && first.refreshToken.equals(second.refreshToken)
            && first.accessExpiresAt == second.accessExpiresAt && first.refreshExpiresAt == second.refreshExpiresAt
            && first.menuComparisonConsentVersion == second.menuComparisonConsentVersion; }
    private void saveCheckpoint() throws IOException { writeJson(new File(context.getCacheDir(), CHECKPOINT), checkpoint); }
    private static void writeJson(File file, JsonObject value) throws IOException { try (FileOutputStream output = new FileOutputStream(file)) {
        output.write(new GsonBuilder().serializeNulls().setPrettyPrinting().create().toJson(value).getBytes(StandardCharsets.UTF_8)); } }
    private void capture(View view, String name) {
        assertNotNull(view); assertTrue(view.getWidth() > 0 && view.getHeight() > 0);
        Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
        try { view.draw(new Canvas(bitmap)); try (FileOutputStream output = new FileOutputStream(new File(context.getCacheDir(), name))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } catch (IOException failure) { throw new AssertionError("Checklist widget snapshot could not be saved"); } } finally { bitmap.recycle(); }
    }
    private static EditText findComposer(View view) { if (view instanceof EditText && "코치 메시지".equals(description(view))) return (EditText) view;
        if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++) { EditText found = findComposer(((ViewGroup) view).getChildAt(index)); if (found != null) return found; } return null; }
    private static View findDescription(View view, String description) { if (description.equals(description(view))) return view;
        if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++) { View found = findDescription(((ViewGroup) view).getChildAt(index), description); if (found != null) return found; } return null; }
    private static LiveState state(LiveActivity activity) { return new ViewModelProvider(activity).get(LiveState.class); }
    private static String description(View view) { CharSequence value = view.getContentDescription(); return value == null ? null : value.toString(); }
    private static View root(LiveActivity activity) { return activity.findViewById(android.R.id.content); }
    private static String text(JsonObject value, String key) { assertTrue("A structured text field is required", value.has(key) && !value.get(key).isJsonNull()); return value.get(key).getAsString(); }
    private static long positive(JsonObject value, String key) { long result = number(value, key, 0); assertTrue("A positive scoped server identifier is required", result > 0); return result; }
    private static long number(JsonObject value, String key, long fallback) { return value.has(key) && !value.get(key).isJsonNull() ? value.get(key).getAsLong() : fallback; }
    private static BigDecimal decimal(JsonObject value, String key) { assertTrue("An actual measurement is required", value.has(key) && !value.get(key).isJsonNull()); return value.get(key).getAsBigDecimal(); }
    private static boolean flag(JsonObject value, String key) { return value.has(key) && value.get(key).getAsBoolean(); }
}
