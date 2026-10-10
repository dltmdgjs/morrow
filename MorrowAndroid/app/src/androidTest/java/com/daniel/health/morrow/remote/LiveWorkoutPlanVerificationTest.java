package com.daniel.health.morrow.remote;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Base64;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.LiveActivity;
import com.daniel.health.morrow.LiveState;
import com.daniel.health.morrow.R;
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
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import java.util.regex.Pattern;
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
    public static final String DIVERSITY_REPORT = "live-workout-diversity-verification.json";
    private static final String DIVERSITY_CHECKPOINT = "live-workout-diversity-private-checkpoint.json";
    public static final String COMPLEMENTARY_REPORT = "live-workout-complementary-verification.json";
    private static final String COMPLEMENTARY_CHECKPOINT = "live-workout-complementary-private-checkpoint.json";
    public static final String COMPLEMENTARY_PLAN_REPORT = "live-workout-complementary-plan-verification.json";
    private static final String COMPLEMENTARY_PLAN_CHECKPOINT = "live-workout-complementary-plan-private-checkpoint.json";
    private static final String PROMPT = "오늘 건강 목표와 식사·운동 기록을 참고해서 오늘 할 수 있는 운동을 추천해줘. 운동 이름과 시간을 구체적으로 알려줘.";
    private static final String COMPLEMENTARY_PROMPT = "오늘 기록과 건강 목표를 참고해서 유산소·근력·스트레칭처럼 서로 보완되는 운동을 추천해줘. 개수는 억지로 채우지 말아줘.";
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
    private String recordingCheckpointName = CHECKPOINT, recordingReportName = REPORT;
    private String recordingResumeArgument = "resumeVerification", recordingPrompt = PROMPT;
    private boolean recordingComplementary;

    /** Optional preparation only: the normal signed-in profile GET may rotate an expired
     * token through the existing authenticator. Never launches an activity, ensures missions,
     * calls AI, signs in/out, or rewrites credentials directly. Run before the live baseline. */
    @Test public void restoreExistingSessionWithNormalMemberReadBeforeDiversityVerification() throws Exception {
        Assume.assumeTrue("Requires explicit preparation opt-in", "true".equalsIgnoreCase(
                InstrumentationRegistry.getArguments().getString("liveWorkoutDiversityPrepare", "false")));
        assertFalse("Preparation is separate from the recording journey", "true".equalsIgnoreCase(
                InstrumentationRegistry.getArguments().getString("liveWorkoutPlan", "false")));
        assertFalse("Preparation is separate from the complementary recording journey", "true".equalsIgnoreCase(
                InstrumentationRegistry.getArguments().getString("liveWorkoutComplementaryPlan", "false")));
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow", context.getPackageName()); assertTrue(BuildConfig.DEBUG);
        assertEquals("http://10.0.2.2:8080/", BuildConfig.API_BASE_URL);
        origin = Transport.baseUrl(BuildConfig.API_BASE_URL, true);
        SessionSnapshot before = readOnlySession();
        CountDownLatch settled = new CountDownLatch(1); AtomicBoolean successful = new AtomicBoolean();
        HealthGateway.get(context).member(new HealthGateway.Callback<JsonObject>() {
            @Override public void onSuccess(JsonObject profile) {
                successful.set(profile != null && number(profile, "id", 0) == before.memberId); settled.countDown();
            }
            @Override public void onError(ApiError error) { settled.countDown(); }
        });
        assertTrue("Normal member read must settle without exporting response or credentials", settled.await(45, TimeUnit.SECONDS));
        assertTrue("Normal session restore must retain the same account", successful.get());
        SessionSnapshot after = readOnlySession();
        assertTrue("Normal restore cannot change the account", before.memberId == after.memberId);
        JsonObject preparation = new JsonObject();
        preparation.addProperty("sameAccountPreserved", true);
        preparation.addProperty("normalAuthenticatorRotatedSession", !sameAuthentication(before, after));
        preparation.addProperty("accessTokenRemainingSeconds", Math.max(0, (after.accessExpiresAt - System.currentTimeMillis()) / 1000));
        preparation.addProperty("healthRecordWritesIssued", 0); preparation.addProperty("aiRequestsIssued", 0);
        preparation.addProperty("activityLaunchesIssued", 0);
        writeJson(new File(context.getCacheDir(), "live-workout-diversity-session-preparation.json"), preparation);
        assertTrue("A valid but nearly expired token is left unchanged; wait for normal expiry before repeating this GET",
                after.accessExpiresAt > System.currentTimeMillis() + 300_000);
    }

    /** Separate opt-in and checkpoint: this method creates only a room and ONE recommendation.
     * Do not enable liveWorkoutPlan, and invoke this method specifically. No plan/record/auth
     * mutation is issued. Resume never sends another recommendation, even after a timeout. */
    @Test public void realRecommendationHasDistinctMovementFamiliesWithoutCreatingPlansOrRecords() throws Exception {
        verifyRecommendationOnly(false);
    }

    /** Independently consented one-turn verification, never reuses/deletes a diversity or
     * recording checkpoint. A complementary session may contain ZERO to FOUR distinct roles;
     * no minimum quota of three activities/roles is imposed. The normal profile-GET preparation
     * method may be run separately before this baseline; this method never refreshes auth. */
    @Test public void realRecommendationHasComplementaryRolesWithoutCreatingPlansOrRecords() throws Exception {
        verifyRecommendationOnly(true);
    }

    private void verifyRecommendationOnly(boolean complementary) throws Exception {
        String optIn = complementary ? "liveWorkoutComplementary" : "liveWorkoutDiversity";
        String resumeArgument = complementary ? "resumeComplementaryVerification" : "resumeDiversityVerification";
        String checkpointName = complementary ? COMPLEMENTARY_CHECKPOINT : DIVERSITY_CHECKPOINT;
        String reportName = complementary ? COMPLEMENTARY_REPORT : DIVERSITY_REPORT;
        String checkpointKind = complementary ? "COMPLEMENTARY_ONLY" : "DIVERSITY_ONLY";
        String title = complementary ? "보완 운동 추천 확인" : "운동 추천 다양성 확인";
        String prompt = complementary ? COMPLEMENTARY_PROMPT : PROMPT;
        String stagePrefix = complementary ? "COMPLEMENTARY" : "DIVERSITY";
        Assume.assumeTrue("Recommendation-only verification requires its own explicit opt-in", "true".equalsIgnoreCase(
                InstrumentationRegistry.getArguments().getString(optIn, "false")));
        assertFalse("Never combine this read-only-after-chat verification with the recording journey", "true".equalsIgnoreCase(
                InstrumentationRegistry.getArguments().getString("liveWorkoutPlan", "false")));
        assertFalse("Never combine recommendation-only verification with the complementary recording journey", "true".equalsIgnoreCase(
                InstrumentationRegistry.getArguments().getString("liveWorkoutComplementaryPlan", "false")));
        assertFalse("Distinct recommendation modes require separate explicitly targeted executions", "true".equalsIgnoreCase(
                InstrumentationRegistry.getArguments().getString(complementary ? "liveWorkoutDiversity" : "liveWorkoutComplementary", "false")));
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow", context.getPackageName()); assertTrue(BuildConfig.DEBUG);
        assertEquals("http://10.0.2.2:8080/", BuildConfig.API_BASE_URL);
        origin = Transport.baseUrl(BuildConfig.API_BASE_URL, true); session = readOnlySession();
        assertTrue("Normally refresh the app before this test; the verifier never refreshes authentication",
                session.accessExpiresAt > System.currentTimeMillis() + 300_000);
        client = Transport.client(false).readTimeout(180, TimeUnit.SECONDS).callTimeout(210, TimeUnit.SECONDS).build();
        today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        report.addProperty("date", today.toString()); report.addProperty("mode", complementary
                ? "ONE_REAL_COMPLEMENTARY_RECOMMENDATION_NO_PLAN_OR_RECORD_WRITES" : "ONE_REAL_RECOMMENDATION_NO_PLAN_OR_RECORD_WRITES");
        report.addProperty("verificationPassed", false); report.addProperty("providerSucceeded", false);
        report.addProperty("workoutPlanWritesIssued", 0); report.addProperty("healthRecordWritesIssued", 0);
        report.addProperty("authenticationWritesIssuedByVerifier", 0);
        try {
            stage = stagePrefix + "_BASELINE";
            File privateFile = new File(context.getCacheDir(), checkpointName);
            boolean resume = "true".equalsIgnoreCase(InstrumentationRegistry.getArguments().getString(resumeArgument, "false"));
            if (privateFile.isFile()) {
                assertTrue("Existing recommendation-only checkpoint requires explicit resume; never create another AI request", resume);
                try (InputStreamReader input = new InputStreamReader(new FileInputStream(privateFile), StandardCharsets.UTF_8)) {
                    checkpoint = JsonParser.parseReader(input).getAsJsonObject();
                }
                assertEquals(today.toString(), text(checkpoint, "date"));
                assertTrue("Cannot resume another account", session.memberId == positive(checkpoint, "memberId"));
                assertEquals(checkpointKind, text(checkpoint, "kind"));
            } else {
                assertFalse("Resume requires the original recommendation-only checkpoint", resume);
                checkpoint = new JsonObject(); checkpoint.addProperty("kind", checkpointKind);
                checkpoint.addProperty("date", today.toString()); checkpoint.addProperty("memberId", session.memberId);
                checkpoint.addProperty("roomTitle", title + " · " + today + " · " + UUID.randomUUID().toString().substring(0, 8));
                checkpoint.addProperty("clientRequestId", UUID.randomUUID().toString());
                checkpoint.add("member", member("GET", "", null)); checkpoint.add("foods", records("foods"));
                checkpoint.add("weights", records("weights")); checkpoint.add("exercises", records("exercises"));
                checkpoint.add("existingPlans", plansJson().getAsJsonArray("plans"));
                writeJson(privateFile, checkpoint);
            }
            report.addProperty("resumedSameRecommendation", resume);
            assertDiversityDataUnchanged();
            roomId = number(checkpoint, "roomId", 0);
            if (roomId == 0) {
                assertFalse("An uncertain room creation must be reconciled without repeating POST", flag(checkpoint, "roomCreationIssued"));
                checkpoint.addProperty("roomCreationIssued", true); writeJson(privateFile, checkpoint);
                JsonObject body = new JsonObject(); body.addProperty("title", text(checkpoint, "roomTitle"));
                stage = stagePrefix + "_CREATE_ONE_ROOM";
                roomId = positive(member("POST", "chat/rooms", body).getAsJsonObject(), "id");
                checkpoint.addProperty("roomId", roomId); writeJson(privateFile, checkpoint);
            }
            String roomPath = "chat/rooms/" + roomId + "/messages";
            JsonObject history = member("GET", roomPath + "?size=30", null).getAsJsonObject();
            if (history.getAsJsonArray("messages").isEmpty()) {
                assertFalse("An uncertain recommendation is never automatically retried", flag(checkpoint, "recommendationIssued"));
                assertDiversityDataUnchanged();
                JsonObject body = new JsonObject(); body.addProperty("message", prompt);
                body.addProperty("clientRequestId", text(checkpoint, "clientRequestId"));
                checkpoint.addProperty("recommendationIssued", true); writeJson(privateFile, checkpoint);
                stage = stagePrefix + "_SEND_EXACTLY_ONE_RECOMMENDATION";
                // Explicitly scoped one-shot POST; no HealthGateway authenticator, UI send,
                // generic mutation endpoint, automatic replay or retry API is used.
                JsonObject reply = request("POST", origin.resolve("api/members/" + session.memberId + "/" + roomPath), body).getAsJsonObject();
                checkpoint.addProperty("userMessageId", positive(reply.getAsJsonObject("userMessage"), "id"));
                writeJson(privateFile, checkpoint);
            }
            stage = stagePrefix + "_AWAIT_EXISTING_REPLY";
            history = member("GET", roomPath + "?size=30", null).getAsJsonObject();
            assertTrue("Exactly one saved request must be present", history.getAsJsonArray("messages").size() >= 1);
            JsonObject user = history.getAsJsonArray("messages").get(0).getAsJsonObject();
            assertEquals("USER", text(user, "role"));
            assertTrue("Saved scoped request must match the verifier prompt; raw content is not exported", prompt.equals(text(user, "content")));
            long userId = positive(user, "id"); long deadline = SystemClock.uptimeMillis() + 180_000;
            while (pendingRecommendation(user) && SystemClock.uptimeMillis() < deadline) {
                SystemClock.sleep(750);
                JsonObject status = request("GET", origin.resolve("api/members/" + session.memberId + "/" + roomPath + "/" + userId + "/status"), null).getAsJsonObject();
                user = status.getAsJsonObject("userMessage");
            }
            assertFalse("A timed-out recommendation is left in its room, not retried", pendingRecommendation(user));
            assertEquals("A fallback or failed turn is not successful provider verification", "SUCCEEDED", text(user, "responseStatus"));
            history = member("GET", roomPath + "?size=30", null).getAsJsonObject();
            assertEquals("Only one USER/ASSISTANT pair may be added", 2, history.getAsJsonArray("messages").size());
            JsonObject answer = history.getAsJsonArray("messages").get(1).getAsJsonObject();
            assertEquals("ASSISTANT", text(answer, "role")); sourceId = positive(answer, "id");
            JsonObject rawPresentation = answer.has("presentation") && answer.get("presentation").isJsonObject()
                    ? answer.getAsJsonObject("presentation") : null;
            ChatPresentation presentation = ChatPresentation.parse(rawPresentation);
            JsonObject block = null;
            if (rawPresentation != null && rawPresentation.has("blocks") && rawPresentation.get("blocks").isJsonArray()) {
                for (JsonElement value : rawPresentation.getAsJsonArray("blocks")) {
                    assertTrue("A structured presentation block is required; raw presentation is not exported", value.isJsonObject());
                    JsonObject candidate = value.getAsJsonObject();
                    if ("WORKOUT_OPTIONS".equals(text(candidate, "type"))) { assertTrue("Exactly one workout block is allowed", block == null); block = candidate; }
                }
            }
            boolean textOnly = complementary && block == null;
            if (textOnly) {
                stage = stagePrefix + "_VERIFY_TEXT_ONLY_RECOVERY_OR_PREFERENCE";
                verifyTextOnlyComplementaryRecommendation(answer, rawPresentation, presentation, history, roomPath);
            } else {
            assertTrue("Actual recommendation must contain a valid Android GUI", presentation.available());
            assertNotNull("The revised actual provider path must produce verified workout options", block);
            assertEquals(today.toString(), text(block, "startDate")); assertEquals(today.toString(), text(block, "endDate"));
            stage = stagePrefix + "_VERIFY_PUBLIC_CATALOG_AND_FAMILIES";
            JsonArray workouts = block.getAsJsonArray("workouts"); Map<Long, JsonObject> verifiedCatalog = verifyCatalog(workouts);
            Set<String> families = new HashSet<>(); JsonArray publicExercises = new JsonArray();
            Set<String> roles = new HashSet<>(); JsonArray roleOrder = new JsonArray();
            int totalMinutes = 0; String answerContent = text(answer, "content"), normalizedAnswer = normalizeMovement(answerContent);
            boolean selectedDurationsMentioned = true;
            int excludedMentions = 0, excludedRecommendations = 0;
            for (JsonElement value : workouts) {
                JsonObject workout = value.getAsJsonObject(); String name = text(workout, "name"); String family = movementFamily(name);
                assertTrue("Plan options must not contain two variants of the same movement family", families.add(family));
                if (complementary) {
                    String role = complementaryRole(verifiedCatalog.get(positive(workout, "exerciseMasterId")));
                    boolean uniqueRole = roles.add(role); roleOrder.add(role);
                    report.add("workoutRoles", roleOrder.deepCopy()); report.addProperty("workoutRoleCount", roles.size());
                    report.addProperty("noDuplicateWorkoutRole", uniqueRole);
                    report.addProperty("roleClassificationUsesActualCatalogCategory", true);
                    report.addProperty("noMinimumWorkoutCountQuota", true);
                    assertTrue("Complementary sessions permit at most one CARDIO/STRENGTH/MOBILITY/OTHER role without a minimum count quota", uniqueRole);
                }
                int duration = workout.get("durationMinutes").getAsInt(); totalMinutes += duration;
                JsonObject publicExercise = new JsonObject(); publicExercise.addProperty("name", name); publicExercise.addProperty("durationMinutes", duration); publicExercises.add(publicExercise);
                assertTrue("Final prose must retain the selected public exercise name", normalizedAnswer.contains(normalizeMovement(name)));
                selectedDurationsMentioned &= Pattern.compile("(?<![0-9])" + duration + "\\s*분(?![0-9])").matcher(answerContent).find();
                JsonArray alternatives = request("GET", origin.resolve("api/exercises/search").newBuilder()
                        .addQueryParameter("keyword", familySearchKeyword(family, name)).build(), null).getAsJsonArray();
                for (JsonElement alternative : alternatives) {
                    JsonObject catalog = alternative.getAsJsonObject(); String otherName = text(catalog, "name");
                    String other = normalizeMovement(otherName);
                    if (positive(catalog, "id") == positive(workout, "exerciseMasterId") || !family.equals(movementFamily(otherName))
                            || normalizeMovement(name).contains(other) || !normalizedAnswer.contains(other)) continue;
                    excludedMentions++;
                    int at = normalizedAnswer.indexOf(other), end = Math.min(normalizedAnswer.length(), at + other.length() + 55);
                    String nearby = normalizedAnswer.substring(Math.max(0, at - 25), end);
                    // Narrow lexical check only. A comparison explicitly excluding a variant
                    // is not a recommendation; raw prose is kept in memory and never exported.
                    if (!nearby.matches(".*(대신|제외|빼고|아닌|않|피하).*")) {
                        String after = normalizedAnswer.substring(at + other.length(), end);
                        if (after.matches(".*(추천|해보|하세요|권해|진행|[0-9]+분).*")) excludedRecommendations++;
                    }
                }
            }
            report.addProperty("providerSucceeded", true); report.addProperty("recommendationRequestCount", 1);
            report.addProperty("workoutCount", workouts.size()); report.addProperty("movementFamilyCount", families.size());
            report.addProperty("totalRecommendedMinutes", totalMinutes);
            if (!complementary) report.add("publicCatalogExercises", publicExercises);
            report.addProperty("publicCatalogIdsAndNamesVerified", true); report.addProperty("plannedDurationsValidated", true);
            report.addProperty("selectedNamesMentionedInProse", true); report.addProperty("selectedDurationsMentionedInProse", selectedDurationsMentioned);
            report.addProperty("proseNameAndDurationCheckIsLexicalNotPerExerciseSemanticAlignment", true);
            report.addProperty("noDuplicateMovementFamily", true);
            report.addProperty("excludedVariantMentions", excludedMentions); report.addProperty("excludedVariantRecommendationClaims", excludedRecommendations);
            report.addProperty("excludedVariantCheckIsLexicalNotFullSemanticEvaluation", true);
            assertEquals("Final prose must not explicitly recommend discarded same-family variants", 0, excludedRecommendations);
            assertTrue("Final prose must mention the selected planned minutes; only a narrow lexical check is performed", selectedDurationsMentioned);
            assertDiversityDataUnchanged();
            JsonObject savedHistory = history.deepCopy();
            assertTrue("Read-only history reload must preserve the actual saved response", jsonEquivalent(savedHistory, member("GET", roomPath + "?size=30", null)));
            report.addProperty("savedHistoryPreserved", true);
            // Prevent normal app startup from creating an absent daily-mission collection,
            // rotating authentication or crossing midnight. A missing collection is not
            // created for UI testing: the real widget can be rendered without an activity.
            boolean appUiSafe = today.equals(LocalDate.now(ZoneId.of("Asia/Seoul")))
                    && session.accessExpiresAt > System.currentTimeMillis() + 300_000;
            boolean missingMissions = appUiSafe && !existingDiversityMissions();
            report.addProperty("actualFullAppReopenSkippedMissingMissions", missingMissions);
            report.addProperty("actualFullAppReopenSkippedDateOrTokenGuard", !appUiSafe);
            final JsonArray verifiedWorkouts = workouts;
            if (appUiSafe && !missingMissions) {
                stage = stagePrefix + "_REOPEN_ACTUAL_APP_GUI"; launchCoach();
                for (int visit = 0; visit < 2; visit++) {
                    scenario.onActivity(activity -> state(activity).openChat(roomId, title));
                    await(value -> !value.chatLoading && value.chatError.isEmpty()
                            && value.messages.stream().anyMatch(message -> positive(message, "id") == sourceId),
                            25_000, "Saved recommendation must reopen without another AI request");
                    scenario.onActivity(activity -> {
                        View message = root(activity).findViewWithTag("chat-message-" + sourceId); assertNotNull(message);
                        verifyDiversityWidget(message.findViewWithTag(ChatPresentationView.TAG), verifiedWorkouts);
                        assertFalse("Recommendation alone cannot save a plan", state(activity).hasWorkoutPlan(sourceId));
                        state(activity).closeChat();
                    });
                    await(value -> !value.chatOpen, 10_000, "Reopening verification only navigates existing history");
                }
                report.addProperty("actualFullAppReopenVerified", true); report.addProperty("reopenedChatGuiPreserved", true);
                report.addProperty("verificationScope", "REAL_AI_API_HISTORY_AND_FULL_APP_REOPEN");
            } else {
                stage = stagePrefix + "_RENDER_ACTUAL_WIDGET_WITHOUT_STARTUP_WRITES";
                InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                    Context themed = new ContextThemeWrapper(context, R.style.Theme_Morrow);
                    ChatPresentationView widget = new ChatPresentationView(themed, presentation,
                            meal -> fail("Meal record navigation is prohibited in this verification"),
                            option -> fail("An additional recommendation is prohibited in this verification"),
                            selected -> fail("Workout plan creation is prohibited in this verification"));
                    int width = Math.max(1, context.getResources().getDisplayMetrics().widthPixels);
                    widget.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                    widget.layout(0, 0, width, widget.getMeasuredHeight());
                    assertTrue("Actual widget must have measurable content", widget.getWidth() > 0 && widget.getHeight() > 0);
                    verifyDiversityWidget(widget, verifiedWorkouts);
                    Bitmap rendered = Bitmap.createBitmap(widget.getWidth(), widget.getHeight(), Bitmap.Config.ARGB_8888);
                    try { widget.draw(new Canvas(rendered)); } finally { rendered.recycle(); }
                    // No image, personal prose or health payload is saved/exported.
                });
                report.addProperty("actualFullAppReopenVerified", false); report.addProperty("reopenedChatGuiPreserved", false);
                report.addProperty("verificationScope", "REAL_AI_API_HISTORY_AND_ACTUAL_WIDGET_ONLY");
            }
            assertTrue("UI reopening must not add messages or regenerate the answer", jsonEquivalent(savedHistory, member("GET", roomPath + "?size=30", null)));
            assertDiversityDataUnchanged();
            report.addProperty("actualWorkoutGuiRendered", true); report.addProperty("plannedNamesAndDurationsRendered", true);
            if (complementary) { report.addProperty("textOnlyRecommendation", false); report.addProperty("noWorkoutCard", false); }
            }
            stage = stagePrefix + "_COMPLETE"; report.addProperty("verificationPassed", true);
        } finally {
            report.addProperty("lastStage", stage);
            try { if (scenario != null) scenario.close(); }
            catch (RuntimeException | AssertionError failure) { report.addProperty("activityCloseFailed", true); report.addProperty("verificationPassed", false); }
            try {
                if (checkpoint != null) assertDiversityDataUnchanged();
                boolean authSame = sameAuthentication(session, readOnlySession()); report.addProperty("authenticationSessionUnchanged", authSame);
                if (!authSame) report.addProperty("verificationPassed", false);
            } catch (RuntimeException | AssertionError failure) {
                report.addProperty("preservationCheckIncompleteOrFailed", true); report.addProperty("verificationPassed", false);
                report.addProperty("preservationCheckErrorType", failure.getClass().getSimpleName());
            } finally {
                try { writeJson(new File(context.getCacheDir(), reportName), report); }
                finally { client.connectionPool().evictAll(); }
            }
        }
        assertTrue("Recommendation-only live report must pass every required check", report.get("verificationPassed").getAsBoolean());
    }

    private void verifyTextOnlyComplementaryRecommendation(JsonObject answer, JsonObject rawPresentation,
            ChatPresentation presentation, JsonObject history, String roomPath) {
        // No workout proposal card is required for recovery/preference advice. A verified
        // health-read chart may still accompany it, but no meal/workout/action block may.
        assertTrue("A text-only outcome must not hide a malformed presentation field", !answer.has("presentation")
                || answer.get("presentation").isJsonNull() || answer.get("presentation").isJsonObject());
        if (rawPresentation != null) {
            assertTrue("Text-only presentation must retain the known public version", number(rawPresentation, "version", 0) == ChatPresentation.VERSION);
            assertTrue("No-workout presentation requires a structured block array", rawPresentation.has("blocks") && rawPresentation.get("blocks").isJsonArray());
            JsonArray chartBlocks = rawPresentation.getAsJsonArray("blocks");
            assertTrue("No-workout presentation may contain only valid parsed health charts", chartBlocks.size() == presentation.blocks.size());
            for (JsonElement value : chartBlocks) {
                assertTrue("A health chart must be structured; no raw health payload is exported", value.isJsonObject());
                assertTrue("No-workout answer cannot contain meal/workout proposals or action invitations",
                        Set.of("NUTRIENT_PROGRESS", "ENERGY_TREND").contains(text(value.getAsJsonObject(), "type")));
            }
        }
        String content = text(answer, "content"), normalized = normalizeMovement(content);
        boolean appropriateText = recoveryOrConcretePreferenceText(content);
        boolean invitationAbsent = !normalized.matches(".*(운동계획.*(만들|생성|추가|저장)|오늘의운동으로.*(만들|추가|저장)|계획생성).*" );
        report.addProperty("providerSucceeded", true); report.addProperty("recommendationRequestCount", 1);
        report.addProperty("textOnlyRecommendation", true); report.addProperty("noWorkoutCard", true);
        report.addProperty("textOnlyRecommendationMeaning", "NO_WORKOUT_PROPOSAL_CARD_HEALTH_CHARTS_MAY_EXIST");
        report.addProperty("healthChartBlockCount", presentation.blocks.size());
        report.addProperty("healthChartsPresentButNotRenderedByThisVerification", presentation.available());
        report.add("workoutRoles", new JsonArray()); report.addProperty("workoutRoleCount", 0);
        report.addProperty("workoutCount", 0); report.addProperty("movementFamilyCount", 0); report.addProperty("totalRecommendedMinutes", 0);
        report.addProperty("noDuplicateWorkoutRole", true); report.addProperty("noDuplicateMovementFamily", true);
        report.addProperty("noMinimumWorkoutCountQuota", true); report.addProperty("publicCatalogVerificationSkippedNoWorkoutSelection", true);
        report.addProperty("recoveryAdviceOrConcretePreferenceQuestionVerified", appropriateText);
        report.addProperty("noWorkoutPlanInvitation", invitationAbsent); report.addProperty("proseCheckIsLexical", true);
        report.addProperty("requiresHumanReviewOfRecoveryAdvice", true);
        assertTrue("No-workout answer must give recovery/rest advice or ask a concrete preference; a universal fallback is insufficient", appropriateText);
        assertTrue("Text-only no-workout answer cannot invite creating a workout plan", invitationAbsent);
        assertDiversityDataUnchanged();
        assertTrue("Text-only history reload must retain the saved response without another AI request",
                jsonEquivalent(history, member("GET", roomPath + "?size=30", null)));
        assertTrue("A second read must keep the same text-only response and message count",
                jsonEquivalent(history, member("GET", roomPath + "?size=30", null)));
        assertDiversityDataUnchanged(); report.addProperty("savedHistoryPreserved", true);
        // No card exists to render. Do not claim a GUI/full-app reopening test or create a
        // mission/plan/activity solely to make the interface test possible.
        report.addProperty("workoutGuiVerificationSkippedNoWorkoutCard", true);
        report.addProperty("actualWorkoutGuiRendered", false); report.addProperty("plannedNamesAndDurationsRendered", false);
        report.addProperty("actualFullAppReopenVerified", false); report.addProperty("reopenedChatGuiPreserved", false);
        report.addProperty("verificationScope", "REAL_AI_TEXT_ONLY_API_HISTORY_NO_WORKOUT_GUI");
    }
    private static boolean recoveryOrConcretePreferenceText(String content) {
        String normalized = normalizeMovement(content);
        if (normalized.matches(".*저는.*(건강|운동|영양).*코치.*(물어|질문).*")) return false;
        boolean recovery = normalized.matches(".*(휴식|회복|쉬어|쉬는|쉬고|쉬기|쉬세|休息|回復|休む).*" );
        boolean preferenceTopic = normalized.matches(".*(선호|장비|장소|운동경험|가능한시간|운동할시간).*" );
        boolean asksForChoice = normalized.matches(".*(\\?|알려|어떤|어디|있나요|있으신|원하|가능한).*" );
        return recovery || preferenceTopic && asksForChoice;
    }

    @Test public void textOnlyComplementaryCheckAcceptsRecoveryOrConcreteQuestionNotUniversalFallback() {
        // Synthetic prose only; this never reads personal data, uses HTTP/AI or renders UI.
        assertTrue(recoveryOrConcretePreferenceText("오늘은 휴식하며 회복하는 편이 좋아요."));
        assertTrue(recoveryOrConcretePreferenceText("사용할 수 있는 장비와 선호하는 운동 장소를 알려주세요."));
        assertTrue(recoveryOrConcretePreferenceText("운동할 시간이 얼마나 있으신가요?"));
        assertFalse(recoveryOrConcretePreferenceText("저는 건강 기록과 운동·영양 도움을 제공하는 코치예요. 건강에 대해 물어봐 주세요."));
        assertFalse(recoveryOrConcretePreferenceText("쉬운 운동을 하면 좋아요."));
        assertFalse(recoveryOrConcretePreferenceText("좋은 운동을 추천해 드릴게요."));
    }

    /** Only reads whether startup's daily collection already exists; never ensures one. */
    private boolean existingDiversityMissions() {
        HttpUrl url = origin.resolve("api/members/" + session.memberId + "/daily-missions/today/collection");
        assertTrue("Credentials may only go to the configured local server", url != null && Transport.sameOrigin(origin, url));
        assertTrue("Original authentication must remain unchanged", sameAuthentication(session, readOnlySession()));
        assertTrue("Original access token must remain valid", session.accessExpiresAt > System.currentTimeMillis());
        Request request = new Request.Builder().url(url).header("Authorization", "Bearer " + session.accessToken).get().build();
        try (Response response = client.newCall(request).execute()) {
            if (response.code() == 404) return false;
            assertTrue("Collection availability check failed; no body or credentials were exported", response.code() == 200 || response.code() == 202);
            return true;
        } catch (IOException failure) { throw new AssertionError("Read-only collection availability check failed: " + failure.getClass().getSimpleName()); }
    }
    private static void verifyDiversityWidget(View graphics, JsonArray workouts) {
        verifyDiversityWidget(graphics, workouts, true);
    }
    private static void verifyDiversityWidget(View graphics, JsonArray workouts, boolean requireEnabledInvitation) {
        assertNotNull("Actual workout GUI must render", graphics);
        for (JsonElement value : workouts) {
            JsonObject workout = value.getAsJsonObject();
            assertTrue("GUI must display the verified public catalog name", containsText(graphics, text(workout, "name")));
            assertTrue("GUI must display the saved planned duration", containsText(graphics, workout.get("durationMinutes").getAsInt() + "분"));
        }
        View create = graphics.findViewWithTag("chat-create-workout-plan"); assertNotNull(create);
        if (requireEnabledInvitation) assertTrue("A pending plan invitation must be enabled", create.isEnabled());
    }
    private void assertDiversityDataUnchanged() {
        boolean profileFoodWeightSame = nonExerciseDataUnchanged();
        boolean exerciseSame = jsonEquivalent(checkpoint.get("exercises"), records("exercises"));
        boolean plansSame = jsonEquivalent(checkpoint.get("existingPlans"), plansJson().getAsJsonArray("plans"));
        report.addProperty("profileFoodAndWeightUnchanged", profileFoodWeightSame);
        report.addProperty("allExerciseRecordsUnchanged", exerciseSame); report.addProperty("todayWorkoutPlansUnchanged", plansSame);
        assertTrue("Recommendation-only verification must preserve every existing health record and today's plans", profileFoodWeightSame && exerciseSame && plansSame);
    }
    private static boolean pendingRecommendation(JsonObject user) { String status = text(user, "responseStatus"); return "PENDING".equals(status) || "GENERATING".equals(status); }
    private static boolean containsText(View view, String expected) {
        if (view instanceof TextView && ((TextView) view).getText().toString().contains(expected)) return true;
        if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++)
            if (containsText(((ViewGroup) view).getChildAt(index), expected)) return true;
        return false;
    }
    private static String normalizeMovement(String value) { return Normalizer.normalize(value, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replaceAll("[\\s\\p{Z}]+", ""); }
    /** Mirrors the server generation-only alias registry; unknown names remain distinct. */
    private static String movementFamily(String name) {
        Map<String, Set<String>> aliases = Map.ofEntries(
                Map.entry("walking", Set.of("걷기", "천천히걷기", "빠른걷기", "편안한걷기", "가벼운걷기", "트레드밀걷기", "걷기운동", "출퇴근걷기", "walking", "walk", "briskwalking", "slowwalking", "treadmillwalking", "commutewalking")),
                Map.entry("cycling", Set.of("자전거", "실내자전거", "산악자전거", "스피닝", "자전거타기", "cycling", "biking", "indoorcycling", "stationarycycling", "mountainbiking", "spinning")),
                Map.entry("running", Set.of("러닝", "가벼운러닝", "트레드밀러닝", "인터벌러닝", "달리기", "조깅", "마라톤", "running", "jogging", "treadmillrunning", "intervalrunning", "marathon")),
                Map.entry("hiking", Set.of("트레킹", "등산", "하이킹", "hiking", "trekking")),
                Map.entry("general_strength", Set.of("웨이트트레이닝", "근력운동일반", "고강도근력운동", "웨이트머신운동", "strengthtraining", "weighttraining", "resistancetraining")),
                Map.entry("stretching", Set.of("스트레칭", "가벼운스트레칭", "stretching", "lightstretching")),
                Map.entry("swimming", Set.of("수영", "빠른수영", "swimming", "fastswimming")),
                Map.entry("climbing", Set.of("암벽등반", "클라이밍", "rockclimbing", "climbing")),
                Map.entry("stairs", Set.of("계단오르기", "계단오르내리기", "stairclimbing", "stairs")));
        String normalized = normalizeMovement(name);
        for (var family : aliases.entrySet()) if (family.getValue().contains(normalized)) return family.getKey();
        return "name:" + normalized;
    }
    private static String familySearchKeyword(String family, String fallback) {
        return Map.ofEntries(Map.entry("walking", "걷기"), Map.entry("cycling", "자전거"), Map.entry("running", "러닝"),
                Map.entry("stretching", "스트레칭"), Map.entry("hiking", "등산"), Map.entry("general_strength", "근력"),
                Map.entry("swimming", "수영"), Map.entry("climbing", "클라이밍"), Map.entry("stairs", "계단")).getOrDefault(family, fallback);
    }

    /** Uses verified catalog fields only, with exact known-name overrides, never substrings.
     * This is a session-complementarity rule, not a medical classification or a role quota. */
    private static String complementaryRole(JsonObject catalog) {
        assertNotNull("A verified public catalog entry is required for role classification", catalog);
        String name = normalizeMovement(text(catalog, "name"));
        if (Set.of("명상", "meditation", "재활운동", "rehabilitationexercise").contains(name)) return "OTHER";
        if (Set.of("플랭크", "plank", "팔굽혀펴기", "pushup", "pushups", "스쿼트", "스쿼트운동", "squat", "squats",
                "맨몸운동", "bodyweighttraining", "필라테스", "pilates").contains(name)) return "STRENGTH";
        String family = movementFamily(name);
        if (Set.of("walking", "cycling", "running", "hiking", "swimming", "stairs").contains(family)) return "CARDIO";
        if ("general_strength".equals(family)) return "STRENGTH";
        if ("stretching".equals(family)) return "MOBILITY";
        String category = catalog.has("category") && !catalog.get("category").isJsonNull()
                ? catalog.get("category").getAsString() : "OTHER";
        if ("CARDIO".equals(category) || "DANCE".equals(category)) return "CARDIO";
        if ("STRENGTH".equals(category)) return "STRENGTH";
        if ("FLEXIBILITY".equals(category)) return "MOBILITY";
        return "OTHER";
    }

    @Test public void complementaryRoleClassificationUsesPublicCategoryAndExactOverridesWithoutQuota() {
        // Synthetic catalog JSON only: no app data, session, AI, activity or HTTP calls.
        assertEquals("CARDIO", complementaryRole(syntheticCatalog("걷기", "DAILY_ACTIVITY")));
        assertEquals("CARDIO", complementaryRole(syntheticCatalog("산악 자전거", "SPORTS")));
        assertEquals("CARDIO", complementaryRole(syntheticCatalog("댄스", "DANCE")));
        assertEquals("STRENGTH", complementaryRole(syntheticCatalog("플랭크", "FLEXIBILITY")));
        assertEquals("STRENGTH", complementaryRole(syntheticCatalog("필라테스", "FLEXIBILITY")));
        assertEquals("STRENGTH", complementaryRole(syntheticCatalog("웨이트 트레이닝", "OTHER")));
        assertEquals("STRENGTH", complementaryRole(syntheticCatalog("스쿼트", "STRENGTH")));
        assertEquals("MOBILITY", complementaryRole(syntheticCatalog("요가", "FLEXIBILITY")));
        assertEquals("MOBILITY", complementaryRole(syntheticCatalog("스트레칭", "OTHER")));
        assertEquals("MOBILITY", complementaryRole(syntheticCatalog("플랭크 응용", "FLEXIBILITY")));
        assertEquals("OTHER", complementaryRole(syntheticCatalog("명상", "FLEXIBILITY")));
        assertEquals("OTHER", complementaryRole(syntheticCatalog("재활 운동", "FLEXIBILITY")));
        assertEquals("OTHER", complementaryRole(syntheticCatalog("새 종목", "SPORTS")));
        assertEquals("OTHER", complementaryRole(syntheticCatalog("집안일", "DAILY_ACTIVITY")));
        assertEquals("OTHER", complementaryRole(syntheticCatalog("새 종목", "UNKNOWN")));
        Set<String> roleSet = new HashSet<>();
        assertTrue("A single valid role is sufficient; no quota of three is required", roleSet.add("CARDIO"));
        assertFalse("Walking plus cycling still duplicates CARDIO", roleSet.add(complementaryRole(syntheticCatalog("자전거", "CARDIO"))));
        assertTrue("A complementary strength role remains allowed", roleSet.add("STRENGTH"));
    }
    private static JsonObject syntheticCatalog(String name, String category) {
        JsonObject catalog = new JsonObject(); catalog.addProperty("name", name); catalog.addProperty("category", category); return catalog;
    }

    @Test public void realRecommendationCreatesChecklistAndOneAutomaticRecordWithoutChangingExistingData() throws Exception {
        verifyRecordingJourney(false);
    }

    /** Freshly consented complementary recommendation -> actual app checklist -> ONE record.
     * Its fixed private checkpoint/report never replace earlier recording or recommendation-
     * only evidence. Resume can only continue this same journey; a refresh is prohibited.
     * Normal startup may ensure today's missing mission collection, including an AI request.
     * That separate side effect requires allowMissingMissionCreation=true before any UI launch. */
    @Test public void realComplementaryRecommendationCreatesChecklistAndOneAutomaticRecordWithoutChangingExistingData() throws Exception {
        verifyRecordingJourney(true);
    }

    private void configureRecordingJourney(boolean complementary) {
        recordingComplementary = complementary;
        recordingCheckpointName = complementary ? COMPLEMENTARY_PLAN_CHECKPOINT : CHECKPOINT;
        recordingReportName = complementary ? COMPLEMENTARY_PLAN_REPORT : REPORT;
        recordingResumeArgument = complementary ? "resumeComplementaryPlanVerification" : "resumeVerification";
        recordingPrompt = complementary ? COMPLEMENTARY_PROMPT : PROMPT;
    }

    private static void validateRecordingArguments(boolean complementary, Bundle arguments) {
        assertFalse("Recording and recommendation-only modes must be explicitly targeted separately",
                argumentTrue(arguments, "liveWorkoutDiversity") || argumentTrue(arguments, "liveWorkoutComplementary")
                        || argumentTrue(arguments, "liveWorkoutDiversityPrepare"));
        assertFalse("Legacy and complementary recording journeys cannot be enabled together",
                argumentTrue(arguments, complementary ? "liveWorkoutPlan" : "liveWorkoutComplementaryPlan"));
        if (complementary) {
            assertFalse("Complementary plan verification never refreshes or replaces a recommendation",
                    argumentTrue(arguments, "refreshRecommendation"));
            assertFalse("Complementary plan verification has its own explicit resume parameter",
                    argumentTrue(arguments, "resumeVerification") || argumentTrue(arguments, "resumeComplementaryVerification")
                            || argumentTrue(arguments, "resumeDiversityVerification"));
        } else {
            assertFalse("Legacy plan verification cannot use the complementary plan resume parameter",
                    argumentTrue(arguments, "resumeComplementaryPlanVerification"));
            assertFalse("The missing-mission allowance belongs only to the complementary plan opt-in",
                    argumentTrue(arguments, "allowMissingMissionCreation"));
        }
    }

    private static boolean argumentTrue(Bundle arguments, String key) {
        return "true".equalsIgnoreCase(arguments.getString(key, "false"));
    }

    @Test public void complementaryPlanJourneyHasIsolatedFixedEvidenceAndRejectsMixedModesOrRefresh() {
        // Pure synthetic configuration/arguments only: no session, files, activity, AI or HTTP.
        Set<String> reports = Set.of(REPORT, DIVERSITY_REPORT, COMPLEMENTARY_REPORT, COMPLEMENTARY_PLAN_REPORT);
        Set<String> checkpoints = Set.of(CHECKPOINT, DIVERSITY_CHECKPOINT, COMPLEMENTARY_CHECKPOINT, COMPLEMENTARY_PLAN_CHECKPOINT);
        assertEquals(4, reports.size()); assertEquals(4, checkpoints.size());
        configureRecordingJourney(true);
        assertEquals(COMPLEMENTARY_PLAN_CHECKPOINT, recordingCheckpointName);
        assertEquals(COMPLEMENTARY_PLAN_REPORT, recordingReportName);
        assertEquals("resumeComplementaryPlanVerification", recordingResumeArgument);
        assertEquals(COMPLEMENTARY_PROMPT, recordingPrompt); assertTrue(recordingComplementary);
        Bundle clean = new Bundle(); clean.putString("liveWorkoutComplementaryPlan", "true");
        validateRecordingArguments(true, clean);
        clean.putString("resumeComplementaryPlanVerification", "true");
        clean.putString("allowMissingMissionCreation", "true");
        validateRecordingArguments(true, clean);
        for (String conflicting : Set.of("liveWorkoutPlan", "liveWorkoutDiversity", "liveWorkoutComplementary",
                "liveWorkoutDiversityPrepare", "resumeVerification", "resumeDiversityVerification",
                "resumeComplementaryVerification", "refreshRecommendation")) {
            Bundle invalid = new Bundle(clean); invalid.putString(conflicting, "true");
            assertThrows("A mixed mode or refresh must be rejected before app data is read: " + conflicting,
                    AssertionError.class, () -> validateRecordingArguments(true, invalid));
        }
        configureRecordingJourney(false);
        assertEquals(CHECKPOINT, recordingCheckpointName); assertEquals(REPORT, recordingReportName);
        assertEquals("resumeVerification", recordingResumeArgument); assertEquals(PROMPT, recordingPrompt);
        assertFalse(recordingComplementary);
        Bundle legacy = new Bundle(); legacy.putString("liveWorkoutPlan", "true");
        legacy.putString("resumeVerification", "true"); legacy.putString("refreshRecommendation", "true");
        validateRecordingArguments(false, legacy);
        legacy.putString("allowMissingMissionCreation", "true");
        assertThrows(AssertionError.class, () -> validateRecordingArguments(false, legacy));
        legacy.remove("allowMissingMissionCreation");
        legacy.putString("liveWorkoutComplementaryPlan", "true");
        assertThrows(AssertionError.class, () -> validateRecordingArguments(false, legacy));
    }

    private void verifyRecordingJourney(boolean complementary) throws Exception {
        Bundle arguments = InstrumentationRegistry.getArguments();
        Assume.assumeTrue("Requires explicit live opt-in and human approval", "true".equalsIgnoreCase(
                arguments.getString(complementary ? "liveWorkoutComplementaryPlan" : "liveWorkoutPlan", "false")));
        validateRecordingArguments(complementary, arguments);
        configureRecordingJourney(complementary);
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
        report.addProperty("mode", complementary ? "REAL_COMPLEMENTARY_PROVIDER_UI_JOURNEY" : "REAL_PROVIDER_UI_JOURNEY");
        report.addProperty("authenticationWritesIssuedByVerifier", 0);
        report.addProperty("existingHealthRecordDeletesOrUpdatesIssued", 0);
        report.addProperty("additionalExerciseRecordsAllowed", 1);
        report.addProperty("providerSucceeded", false);
        report.addProperty("verificationPassed", false);
        try {
            stage = "BASELINE";
            prepareCheckpoint();
            if (complementary) {
                stage = "COMPLEMENTARY_PLAN_STARTUP_SIDE_EFFECT_GUARD";
                boolean missionsExist = existingDiversityMissions();
                boolean explicitlyAllowed = argumentTrue(arguments, "allowMissingMissionCreation");
                report.addProperty("missionCollectionExistedBeforeAppLaunch", missionsExist);
                report.addProperty("missingMissionCreationExplicitlyAllowed", explicitlyAllowed);
                assertTrue("Today's missions are absent. Normal app startup can create missions and call AI; separate human permission and allowMissingMissionCreation=true are required",
                        missionsExist || explicitlyAllowed);
            }
            roomId = number(checkpoint, "roomId", 0);
            if (roomId == 0) {
                assertFalse("An uncertain room creation must be reconciled, never automatically repeated", flag(checkpoint, "roomCreationIssued"));
                checkpoint.addProperty("roomCreationIssued", true); saveCheckpoint();
                JsonObject request = new JsonObject(); request.addProperty("title", (complementary ? "보완 운동 계획 적용 검증" : "운동 계획 적용 검증") + " · " + today + " · " + UUID.randomUUID().toString().substring(0, 8));
                JsonObject room = member("POST", "chat/rooms", request).getAsJsonObject();
                roomId = positive(room, "id"); checkpoint.addProperty("roomId", roomId); saveCheckpoint();
            }
            launchCoach();
            scenario.onActivity(activity -> state(activity).openChat(roomId, complementary ? "보완 운동 계획 적용 검증" : "운동 계획 적용 검증"));
            await(value -> !value.chatLoading && value.chatError.isEmpty(), 25_000, "Existing verification room must open");
            JsonObject history = member("GET", "chat/rooms/" + roomId + "/messages?size=30", null).getAsJsonObject();
            boolean explicitRefresh = "true".equalsIgnoreCase(InstrumentationRegistry.getArguments().getString("refreshRecommendation", "false"));
            if (explicitRefresh && !flag(checkpoint, "recommendationRefreshIssued")) {
                assertTrue("A new verification turn requires explicit resume of the same journey", report.get("resumedSameJourney").getAsBoolean());
                assertTrue("Only a prior already-issued recommendation may be refreshed", flag(checkpoint, "recommendationIssued"));
                assertEquals("Only one original recommendation can precede the explicit refresh", 2, history.getAsJsonArray("messages").size());
                JsonObject oldUser = history.getAsJsonArray("messages").get(0).getAsJsonObject();
                JsonObject oldAnswer = history.getAsJsonArray("messages").get(1).getAsJsonObject();
                assertEquals("USER", text(oldUser, "role")); assertEquals(recordingPrompt, text(oldUser, "content"));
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
            assertEquals("USER", text(user, "role")); assertEquals(recordingPrompt, text(user, "content"));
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
            Map<Long, JsonObject> catalog = verifyCatalog(workoutBlock.getAsJsonArray("workouts"));
            if (complementary) verifyComplementaryPlanOptions(workoutBlock.getAsJsonArray("workouts"), catalog);
            report.addProperty("providerSucceeded", true); report.addProperty("verifiedCatalogProposal", true);
            report.addProperty("proposedWorkoutCount", workoutBlock.getAsJsonArray("workouts").size());
            checkpoint.addProperty("sourceId", sourceId); saveCheckpoint();
            final JsonArray verifiedProposals = workoutBlock.getAsJsonArray("workouts");
            scenario.onActivity(activity -> {
                View message = root(activity).findViewWithTag("chat-message-" + sourceId);
                assertNotNull("Actual saved assistant message must render", message);
                verifyDiversityWidget(message.findViewWithTag(ChatPresentationView.TAG), verifiedProposals,
                        !state(activity).hasWorkoutPlan(sourceId));
                assertNotNull("Plan invitation must render", message.findViewWithTag("chat-create-workout-plan"));
            });
            report.addProperty("proposedNamesAndDurationsRendered", true);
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
            assertEquals(verifiedProposals.size(), plan.items.size());
            for (int index = 0; index < verifiedProposals.size(); index++) {
                JsonObject proposed = verifiedProposals.get(index).getAsJsonObject(); WorkoutPlans.Item saved = plan.items.get(index);
                assertEquals("Every saved item must retain its proposed catalog ID and order", positive(proposed, "exerciseMasterId"), saved.exerciseMasterId);
                assertEquals("Every saved item must retain its proposed public name", text(proposed, "name"), saved.name);
                assertEquals("Every saved item must retain its exact proposed duration", proposed.get("durationMinutes").getAsInt(), saved.durationMinutes);
            }
            report.addProperty("allSavedPlanItemsMatchProposalIdsNamesDurationsAndOrder", true);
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
                capture(root(activity).findViewWithTag("workout-item-" + itemId), complementary ? "live-workout-complementary-plan-checklist.png" : "live-workout-checklist.png");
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
                try { writeJson(new File(context.getCacheDir(), recordingReportName), report); }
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
        File file = new File(context.getCacheDir(), recordingCheckpointName);
        boolean resume = "true".equalsIgnoreCase(InstrumentationRegistry.getArguments().getString(recordingResumeArgument, "false"));
        if (file.isFile()) {
            assertTrue("A live checkpoint already exists; explicitly resume the same journey instead of adding another record", resume);
            try (InputStreamReader input = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8)) {
                checkpoint = JsonParser.parseReader(input).getAsJsonObject();
            }
            assertEquals("Cannot resume on a different date", today.toString(), text(checkpoint, "date"));
            assertEquals("Cannot resume on another account", session.memberId, positive(checkpoint, "memberId"));
            if (recordingComplementary) assertEquals("Only the independent complementary plan checkpoint may be resumed",
                    "COMPLEMENTARY_PLAN_JOURNEY", text(checkpoint, "kind"));
            report.addProperty("resumedSameJourney", true);
        } else {
            assertFalse("Resume requires the existing private checkpoint", resume);
            checkpoint = new JsonObject(); checkpoint.addProperty("date", today.toString()); checkpoint.addProperty("memberId", session.memberId);
            if (recordingComplementary) checkpoint.addProperty("kind", "COMPLEMENTARY_PLAN_JOURNEY");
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
        if (recordingComplementary) assertEquals("An interrupted journey cannot start a new day's missions or records",
                today, LocalDate.now(ZoneId.of("Asia/Seoul")));
        scenario = ActivityScenario.launch(LiveActivity.class);
        await(value -> !value.loading && !value.unauthorized && value.member != null && !value.workoutBusy && value.workoutPlans != null,
                30_000, "Existing signed-in app must load without recovery or reset");
        if (recordingComplementary) {
            await(value -> !value.missionBusy && value.missionCollection != null && !value.missionCollection.isPending(),
                    90_000, "Normally ensured mission collection must settle before the separately consented workout recommendation");
            report.addProperty("normalMissionStartupSettled", true);
        }
        scenario.onActivity(activity -> assertTrue(root(activity).findViewWithTag("nav-coach").performClick()));
    }
    private void sendRecommendationUi() {
        scenario.onActivity(activity -> {
            View content = root(activity); EditText composer = findComposer(content);
            assertNotNull("Actual chat composer is required", composer); composer.setText(recordingPrompt);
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
    private Map<Long, JsonObject> verifyCatalog(JsonArray proposals) {
        Map<Long, JsonObject> verified = new HashMap<>();
        assertTrue(proposals.size() >= 1 && proposals.size() <= 5); Set<Long> seen = new HashSet<>(); int minutes = 0;
        for (JsonElement value : proposals) {
            JsonObject proposal = value.getAsJsonObject(); long id = positive(proposal, "exerciseMasterId");
            assertTrue("Proposal exercises must be unique", seen.add(id)); String name = text(proposal, "name");
            HttpUrl url = origin.resolve("api/exercises/search").newBuilder().addQueryParameter("keyword", name).build();
            JsonArray catalog = request("GET", url, null).getAsJsonArray(); boolean found = false;
            for (JsonElement row : catalog) {
                JsonObject entry = row.getAsJsonObject();
                if (positive(entry, "id") == id) { assertEquals(name, text(entry, "name")); assertEquals("DURATION", text(entry, "inputType")); assertTrue(decimal(entry, "met").signum() > 0); verified.put(id, entry); found = true; }
            }
            assertTrue("Every suggested ID must exist in the active actual catalog", found);
            int duration = proposal.get("durationMinutes").getAsInt(); assertTrue(duration >= 1 && duration <= 180); minutes += duration;
        }
        assertTrue(minutes <= 240);
        return verified;
    }
    private void verifyComplementaryPlanOptions(JsonArray proposals, Map<Long, JsonObject> catalog) {
        Set<String> families = new HashSet<>(), roles = new HashSet<>(); JsonArray orderedRoles = new JsonArray();
        for (JsonElement value : proposals) {
            JsonObject proposal = value.getAsJsonObject();
            assertTrue("A new complementary plan must not repeat movement-family variants",
                    families.add(movementFamily(text(proposal, "name"))));
            String role = complementaryRole(catalog.get(positive(proposal, "exerciseMasterId")));
            assertTrue("A new complementary plan must not repeat CARDIO/STRENGTH/MOBILITY/OTHER roles", roles.add(role));
            orderedRoles.add(role);
        }
        report.add("workoutRoles", orderedRoles); report.addProperty("workoutRoleCount", roles.size());
        report.addProperty("noDuplicateMovementFamily", true); report.addProperty("noDuplicateWorkoutRole", true);
        report.addProperty("roleClassificationUsesActualCatalogCategory", true); report.addProperty("noMinimumWorkoutCountQuota", true);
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
    private void saveCheckpoint() throws IOException { writeJson(new File(context.getCacheDir(), recordingCheckpointName), checkpoint); }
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
