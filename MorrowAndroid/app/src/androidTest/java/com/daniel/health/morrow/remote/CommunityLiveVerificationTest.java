package com.daniel.health.morrow.remote;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.closeSoftKeyboard;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewParent;
import android.widget.ScrollView;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.LiveActivity;
import com.daniel.health.morrow.LiveState;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.MultipartBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import org.hamcrest.Matcher;
import org.junit.Test;
import org.junit.runner.RunWith;

/**
 * Opt-in integration evidence, not a normal-account or AI-provider test. The caller must start a
 * disposable database at :18090 with all AI/providers disabled and remove that database afterward.
 * Requires active catalog fixtures: 닭가슴살 샐러드 and 빠르게 걷기 (DURATION, MET 4).
 * This fixture never reads a persisted session, private photo, normal package, or production URL.
 */
@RunWith(AndroidJUnit4.class)
public final class CommunityLiveVerificationTest {
    private static final String BASE = "http://10.0.2.2:18090/";
    private static final String REPORT = "community-live-verification-report.json";
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private final JsonObject report = new JsonObject();
    private final List<Account> accounts = new ArrayList<>();
    private final List<String> screenshots = new ArrayList<>();
    private Context context;
    private OkHttpClient client;
    private LocalDate today;
    private ActivityScenario<LiveActivity> scenario;
    private MemoryStore memory;
    private Field singleton;
    private HealthGateway previousGateway;
    private PreferenceSnapshot preferences;
    private Account source, recipient;
    private long foodMasterId, exerciseMasterId, foodPostId, exercisePostId, sourceAuthorId;

    @Test public void isolatedCommunitySharingAndRecipientImportsWorkInTheActualApp() throws Exception {
        assumeTrue("Explicit opt-in only; never run against the normal app",
                "true".equals(InstrumentationRegistry.getArguments().getString("communityLiveVerification")));
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        assertTrue(BuildConfig.DEBUG);
        assertEquals("Only the disposable fixed-port server is permitted", BASE, BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
        today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        client = Transport.client(false).readTimeout(30, TimeUnit.SECONDS)
                .callTimeout(40, TimeUnit.SECONDS).build();
        preferences = new PreferenceSnapshot(context);
        report.addProperty("syntheticAccountsOnly", true);
        report.addProperty("normalAppAndExistingRecordsNeverAccessed", true);
        report.addProperty("externalAiNeverRequested", true);
        report.addProperty("disposableDatabaseRequired", true);
        report.addProperty("date", today.toString());
        boolean passed = false;
        try {
            phase("PREPARE_SYNTHETIC_ACCOUNTS_AND_CATALOG");
            source = signup("공유 실험", 80); recipient = signup("기록 실험", 60);
            JsonObject food = findCatalog(recipient, "api/foods/search?keyword=닭가슴살", "닭가슴살 샐러드");
            JsonObject exercise = findCatalog(recipient, "api/exercises/search?keyword=빠르게 걷기", "빠르게 걷기");
            foodMasterId = id(food); exerciseMasterId = id(exercise);
            assertEquals("DURATION", str(exercise, "inputType"));
            assertNotEquals(source.session.memberId, recipient.session.memberId);
            source.nickname = "가상 공유자 " + UUID.randomUUID().toString().substring(0, 8);
            recipient.nickname = "가상 이용자 " + UUID.randomUUID().toString().substring(0, 8);
            JsonObject sourceMe = scoped(source, "PUT", "community/profile", json("nickname", source.nickname));
            scoped(recipient, "PUT", "community/profile", json("nickname", recipient.nickname));
            sourceAuthorId = id(obj(sourceMe, "author"));

            JsonObject meal = json("date", today.toString(), "mealType", "LUNCH",
                    "foodMasterId", foodMasterId, "amount", 240);
            long sourceFood = id(scoped(source, "POST", "foods/from-master", meal));
            JsonObject exerciseBody = json("date", today.toString(), "exerciseMasterId", exerciseMasterId,
                    "durationMinutes", 25);
            long sourceExercise = id(scoped(source, "POST", "exercises/from-master", exerciseBody));
            JsonObject foodPostBody = post("MEAL", "가상 식사 기록을 나눠요. 개인 정보는 공개하지 않아요.", "FOOD", sourceFood);
            foodPostId = id(createPhotoPost(source, foodPostBody)); source.posts.add(foodPostId);
            JsonObject exercisePostBody = post("EXERCISE", "함께 가볍게 움직여요. 내 계획은 직접 정해요.", "EXERCISE", sourceExercise);
            exercisePostId = id(scoped(source, "POST", "community/posts", exercisePostBody)); source.posts.add(exercisePostId);
            assertEquals("Retry must return the same post", exercisePostId,
                    id(scoped(source, "POST", "community/posts", exercisePostBody)));
            JsonObject changedPost = exercisePostBody.deepCopy(); changedPost.addProperty("text", "다른 본문");
            expect(source, "POST", member(source, "community/posts"), changedPost, 409);
            verifyPrivacyAndAuthentication(sourceFood, sourceExercise);

            phase("ACTUAL_COMMUNITY_FEED_REACTIONS_AND_COMMENTS");
            installMemoryGateway(recipient.session);
            scenario = ActivityScenario.launch(LiveActivity.class);
            awaitActivity(); clickActivity("nav-community");
            awaitTag("community-post-" + exercisePostId, false);
            capture("community-live-feed");
            tap("community-cheer-" + exercisePostId, false, true);
            await(() -> bool(detail(recipient, exercisePostId), "cheered"), "UI cheer was not saved");
            tap("community-save-" + exercisePostId, false, true);
            await(() -> bool(detail(recipient, exercisePostId), "saved"), "UI bookmark was not saved");
            JsonObject active = json("active", true);
            scoped(recipient, "PUT", "community/posts/" + exercisePostId + "/cheer", active);
            scoped(recipient, "PUT", "community/posts/" + exercisePostId + "/bookmark", active);
            assertEquals("Repeated active cheer is idempotent", 1,
                    detail(recipient, exercisePostId).get("cheerCount").getAsInt());
            assertEquals(1, scoped(recipient, "GET", "community/posts?view=SAVED&size=20", null)
                    .getAsJsonArray("posts").size());
            tap("community-comments-" + exercisePostId, false, true);
            awaitTag("community-comment-input", true);
            type("community-comment-input", "가상 이용자의 응원 댓글입니다.");
            tap("community-comment-send", true, false);
            await(() -> comments(recipient, exercisePostId).size() == 1, "UI comment was not saved");
            long commentId = id(comments(recipient, exercisePostId).get(0).getAsJsonObject());
            recipient.comments.add(commentId);
            awaitTag("community-comment-" + commentId, true);
            capture("community-live-comments");
            tap("community-modal-close", true, false);
            JsonObject commentRequest = json("clientRequestId", UUID.randomUUID().toString(), "text", "중복 방지 확인용 댓글");
            long retryComment = id(scoped(recipient, "POST", "community/posts/" + exercisePostId + "/comments", commentRequest));
            recipient.comments.add(retryComment);
            assertEquals(retryComment, id(scoped(recipient, "POST", "community/posts/" + exercisePostId + "/comments", commentRequest)));
            assertEquals(2, comments(recipient, exercisePostId).size());
            report.addProperty("actualUiReactionBookmarkCommentVerified", true);

            phase("EXPLICIT_FOOD_IMPORT_IN_ACTUAL_UI");
            assertEquals(0, records(recipient, "foods").size());
            tap("community-import-" + foodPostId, false, true);
            awaitTag("community-import-search", true);
            onView(tag("community-import-confirm")).inRoot(isDialog()).check((view, error) -> {
                assertNull(error); assertFalse("An author snapshot must never auto-select a catalog item", view.isEnabled());
            });
            awaitTag("community-catalog-" + foodMasterId, true);
            tap("community-catalog-" + foodMasterId, true, true);
            type("community-import-amount", "200");
            capture("community-live-meal-import");
            tap("community-import-confirm", true, false);
            await(() -> records(recipient, "foods").size() == 1, "UI meal import did not create exactly one record");
            JsonObject imported = records(recipient, "foods").get(0).getAsJsonObject();
            assertEquals(foodMasterId, imported.get("foodMasterId").getAsLong());
            assertEquals(0, new BigDecimal("200").compareTo(imported.get("amount").getAsBigDecimal()));
            assertEquals("120 kcal per 100g fixture must be recalculated for 200g", 240, imported.get("calories").getAsInt());
            report.addProperty("uiMealUsesExplicitCatalogAndRecipientAmount", true);

            phase("EXPLICIT_PLAN_IMPORT_AND_CONFIRMED_COMPLETION_IN_ACTUAL_UI");
            assertEquals(0, records(recipient, "exercises").size());
            tap("community-import-" + exercisePostId, false, true);
            awaitTag("community-import-search", true);
            awaitTag("community-catalog-" + exerciseMasterId, true);
            tap("community-catalog-" + exerciseMasterId, true, true);
            type("community-import-amount", "20");
            capture("community-live-plan-import");
            tap("community-import-confirm", true, false);
            await(() -> plans(recipient).size() == 1, "UI plan was not saved");
            assertEquals("Saving a plan must not create an exercise", 0, records(recipient, "exercises").size());
            long planId = id(plans(recipient).get(0).getAsJsonObject());
            clickActivity("nav-coach"); awaitTag("community-workout-complete-" + planId, false);
            tap("community-workout-complete-" + planId, false, true);
            awaitTag("workout-completion-confirm", true);
            capture("community-live-completion-confirm");
            assertEquals("Opening confirmation is not completion", 0, records(recipient, "exercises").size());
            tap("workout-completion-cancel", true, false);
            assertEquals("Cancel must leave health records unchanged", 0, records(recipient, "exercises").size());
            tap("community-workout-complete-" + planId, false, true);
            tap("workout-completion-confirm", true, false);
            await(() -> bool(plans(recipient).get(0).getAsJsonObject(), "completed"), "UI plan completion was not saved");
            JsonArray recipientExercise = records(recipient, "exercises"); assertEquals(1, recipientExercise.size());
            JsonObject completed = recipientExercise.get(0).getAsJsonObject();
            assertEquals(exerciseMasterId, completed.get("exerciseMasterId").getAsLong());
            assertEquals(20, completed.get("duration").getAsInt());
            assertEquals("MET4 × 3.5 × recipient60kg / 200 ×20min", 84, completed.get("caloriesBurned").getAsInt());
            scoped(recipient, "POST", "community/plans/" + planId + "/complete", json("date", today.toString()));
            assertEquals("Repeated completion must not create duplicate records", 1, records(recipient, "exercises").size());
            SystemClock.sleep(1800); capture("community-live-plan-completed");
            report.addProperty("uiPlanSavedWithoutRecording", true);
            report.addProperty("uiCompletionConfirmationAndCancelVerified", true);
            report.addProperty("completionUsesRecipientWeightAndSelectedDuration", true);
            report.addProperty("completedCalories", completed.get("caloriesBurned").getAsInt());
            report.addProperty("completionIdempotencyVerified", true);

            phase("ACTUAL_RECORD_SHARE_PREVIEW_AND_PUBLISH");
            clickActivity("nav-community"); awaitTag("community-compose", false);
            tap("community-compose", false, false); awaitTag("community-compose-text", true);
            type("community-compose-text", "직접 선택한 가상 식사 기록을 공유합니다.");
            tap("community-compose-record", true, true);
            awaitTag("community-source-food-" + id(imported), true);
            tap("community-source-food-" + id(imported), true, true);
            awaitTag("community-public-preview", true); capture("community-live-sharing-preview");
            tap("community-publish", true, false);
            await(() -> scoped(recipient, "GET", "community/posts?view=MINE&size=20", null)
                    .getAsJsonArray("posts").size() == 1, "UI shared record was not published");
            JsonObject shared = scoped(recipient, "GET", "community/posts?view=MINE&size=20", null)
                    .getAsJsonArray("posts").get(0).getAsJsonObject(); recipient.posts.add(id(shared));
            assertNullValue(obj(shared, "record"), "calories");
            awaitTag("community-post-" + id(shared), false); capture("community-live-shared-record");
            report.addProperty("actualRecordPreviewAndPublishVerified", true);

            phase("IMPORT_REPLAY_PRIVACY_REPORT_AND_BIDIRECTIONAL_BLOCK_API_ASSERTIONS");
            verifyImportsReportsAndBlocks(planId);
            report.addProperty("allChecksPassedBeforeCleanup", true);
            passed = true;
        } finally {
            JsonArray failures = new JsonArray(); report.add("cleanupFailures", failures);
            try {
                if (scenario != null) { scenario.close(); scenario = null; }
            } finally {
                restoreMemoryGateway();
                cleanup(failures);
                boolean restored = false;
                try { preferences.restore(); restored = preferences.matches(); }
                finally {
                    report.addProperty("isolatedPreferencesRestored", restored);
                    report.addProperty("verificationPassed", passed && failures.isEmpty() && restored);
                    report.addProperty("phase", passed && failures.isEmpty() && restored ? "COMPLETE" : "STOPPED_WITH_FAILURE");
                    writeReport(); client.connectionPool().evictAll();
                }
            }
        }
        assertTrue("Synthetic cleanup and isolated preference restoration must succeed", report.get("verificationPassed").getAsBoolean());
    }

    private Account signup(String name, int weight) {
        JsonObject body = json("email", "community-" + UUID.randomUUID() + "@example.invalid",
                "password", "Fixture-" + UUID.randomUUID(), "name", name);
        Account account = new Account(SessionSnapshot.validate(call(null, "POST", "api/auth/signup", body, 200, 201).getAsJsonObject(), null));
        accounts.add(account);
        assertFalse(account.session.member.get("profileCompleted").getAsBoolean());
        JsonObject collection = scoped(account, "POST", "daily-missions/today/collection", new JsonObject());
        assertEquals("Empty context must only use safe policy missions", "POLICY", str(collection, "generationSource"));
        assertEquals(0, collection.get("personalCount").getAsInt());
        JsonObject profile = json("name", name, "gender", "FEMALE", "age", 30, "height", 165,
                "currentWeight", weight, "goalWeight", weight - 2, "dailyCalorieGoal", 1900,
                "activityLevel", "LIGHT", "automaticGoals", false, "professionalGuidanceRequired", false);
        account.session = account.session.withMember(scoped(account, "PATCH", "profile", profile));
        return account;
    }

    private void verifyPrivacyAndAuthentication(long sourceFood, long sourceExercise) {
        JsonObject visibleFood = detail(recipient, foodPostId), visibleExercise = detail(recipient, exercisePostId);
        JsonObject meal = obj(visibleFood, "record"), exercise = obj(visibleExercise, "record");
        assertEquals("MEAL", str(meal, "kind")); assertEquals("EXERCISE", str(exercise, "kind"));
        for (String field : new String[]{"amount", "calories", "carbohydrate", "protein", "fat"}) assertNullValue(meal, field);
        for (String field : new String[]{"durationMinutes", "calories"}) assertNullValue(exercise, field);
        for (JsonObject value : new JsonObject[]{visibleFood, visibleExercise}) {
            String wire = value.toString();
            for (String forbidden : new String[]{"email", "memberId", "recordId", "bodyWeight", "currentWeight", "goalWeight", "accessToken", "refreshToken"})
                assertFalse("Public payload must omit private field " + forbidden, wire.contains("\"" + forbidden + "\""));
            assertFalse(obj(value, "record").has("date"));
            assertEquals(source.nickname, str(obj(value, "author"), "nickname"));
        }
        JsonObject theft = post("MEAL", "다른 계정의 기록 연결 시도", "FOOD", sourceFood);
        expect(recipient, "POST", member(recipient, "community/posts"), theft, 404);
        expect(recipient, "PATCH", member(recipient, "community/posts/" + exercisePostId), json("text", "다른 계정 수정"), 403, 404);
        expect(recipient, "DELETE", member(recipient, "community/posts/" + foodPostId), null, 403, 404);
        expect(recipient, "GET", member(source, "community/posts"), null, 403);
        expect(null, "GET", member(recipient, "community/posts"), null, 401);
        verifyImage(recipient, foodPostId);
        report.addProperty("publicSnapshotsHideUnsharedHealthAndIdentity", true);
        report.addProperty("authenticationAndRecordOwnershipVerified", true);
    }

    private void verifyImportsReportsAndBlocks(long uiPlanId) {
        JsonObject meal = json("clientRequestId", UUID.randomUUID().toString(), "date", today.toString(),
                "mealType", "DINNER", "foodMasterId", foodMasterId, "amount", 100);
        long mealId = id(scoped(recipient, "POST", "community/posts/" + foodPostId + "/meal", meal));
        assertEquals(mealId, id(scoped(recipient, "POST", "community/posts/" + foodPostId + "/meal", meal)));
        assertEquals(2, records(recipient, "foods").size());
        JsonObject changed = meal.deepCopy(); changed.addProperty("amount", 150);
        expect(recipient, "POST", member(recipient, "community/posts/" + foodPostId + "/meal"), changed, 409);
        JsonObject plan = json("clientRequestId", UUID.randomUUID().toString(), "date", today.toString(),
                "exerciseMasterId", exerciseMasterId, "durationMinutes", 10);
        JsonObject first = scoped(recipient, "POST", "community/posts/" + exercisePostId + "/plan", plan);
        JsonObject second = scoped(recipient, "POST", "community/posts/" + exercisePostId + "/plan", plan);
        assertEquals(first.getAsJsonArray("plans"), second.getAsJsonArray("plans"));
        assertEquals(2, plans(recipient).size());
        assertEquals("Importing another plan never auto-completes it", 1, records(recipient, "exercises").size());
        JsonObject missingSelection = json("clientRequestId", UUID.randomUUID().toString(), "date", today.toString(),
                "durationMinutes", 15);
        expect(recipient, "POST", member(recipient, "community/posts/" + exercisePostId + "/plan"), missingSelection, 400);
        JsonObject complaint = scoped(recipient, "POST", "community/reports",
                json("postId", exercisePostId, "reason", "OTHER", "detail", "격리 테스트 신고입니다."));
        assertEquals("OPEN", str(complaint, "status"));
        expect(recipient, "GET", member(recipient, "community/reports"), null, 403);
        scoped(recipient, "PUT", "community/blocks/" + sourceAuthorId, json("blocked", true));
        JsonArray blocked = scoped(recipient, "GET", "community/blocks", null).getAsJsonArray("authors");
        assertEquals(1, blocked.size()); assertEquals(sourceAuthorId, id(blocked.get(0).getAsJsonObject()));
        expect(recipient, "GET", member(recipient, "community/posts/" + foodPostId), null, 404);
        expect(source, "GET", member(source, "community/posts/" + recipient.posts.iterator().next()), null, 404);
        expect(recipient, "PUT", member(recipient, "community/posts/" + exercisePostId + "/cheer"), json("active", true), 404);
        JsonObject deniedImport = plan.deepCopy(); deniedImport.addProperty("clientRequestId", UUID.randomUUID().toString());
        expect(recipient, "POST", member(recipient, "community/posts/" + exercisePostId + "/plan"), deniedImport, 404);
        imageStatus(recipient, foodPostId, 404);
        JsonArray feed = scoped(recipient, "GET", "community/posts?size=20", null).getAsJsonArray("posts");
        for (JsonElement row : feed) assertNotEquals(sourceAuthorId, id(obj(row.getAsJsonObject(), "author")));
        // Blocking a publisher must not erase the recipient's own already-imported records/plans.
        assertEquals(2, records(recipient, "foods").size());
        assertEquals(1, records(recipient, "exercises").size());
        assertEquals(2, plans(recipient).size());
        assertTrue(plans(recipient).asList().stream().anyMatch(row -> id(row.getAsJsonObject()) == uiPlanId && bool(row.getAsJsonObject(), "completed")));
        scoped(recipient, "PUT", "community/blocks/" + sourceAuthorId, json("blocked", false));
        assertEquals(foodPostId, id(detail(recipient, foodPostId)));
        report.addProperty("importIdempotencyAndExplicitSelectionVerified", true);
        report.addProperty("reportAndModeratorOwnershipVerified", true);
        report.addProperty("bidirectionalBlockAndImageGatingVerified", true);
        report.addProperty("blockPreservesRecipientHealthAndPlans", true);
    }

    private JsonObject createPhotoPost(Account actor, JsonObject body) {
        Bitmap bitmap = Bitmap.createBitmap(600, 360, Bitmap.Config.ARGB_8888);
        byte[] jpeg;
        try {
            Canvas canvas = new Canvas(bitmap); canvas.drawColor(Color.rgb(236, 244, 232));
            android.graphics.Paint paint = new android.graphics.Paint(); paint.setColor(Color.rgb(75, 136, 93));
            canvas.drawCircle(300, 180, 110, paint); paint.setColor(Color.rgb(247, 213, 124));
            canvas.drawCircle(260, 150, 45, paint); canvas.drawCircle(350, 220, 40, paint);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 85, bytes)); jpeg = bytes.toByteArray();
        } finally { bitmap.recycle(); }
        RequestBody multipart = new MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("data", null, RequestBody.create(body.toString(), JSON))
                .addFormDataPart("image", "synthetic.jpg", RequestBody.create(jpeg, MediaType.get("image/jpeg"))).build();
        return execute(actor, "POST", member(actor, "community/posts"), multipart, 201).getAsJsonObject();
    }

    private void verifyImage(Account actor, long postId) { imageStatus(actor, postId, 200); }
    private void imageStatus(Account actor, long postId, int expected) {
        Request request = request(actor, "GET", member(actor, "community/posts/" + postId + "/image"), null).build();
        try (Response response = client.newCall(request).execute()) {
            assertEquals(expected, response.code());
            if (expected == 200) {
                assertEquals("no-store", response.header("Cache-Control"));
                assertEquals("nosniff", response.header("X-Content-Type-Options"));
                assertTrue(response.header("Content-Type", "").startsWith("image/jpeg"));
                byte[] bytes = response.body().bytes(); assertTrue(bytes.length > 100 && bytes.length <= 3 * 1024 * 1024);
                assertEquals(0xff, bytes[0] & 255); assertEquals(0xd8, bytes[1] & 255);
            }
        } catch (IOException failure) { throw new AssertionError("Synthetic image unavailable: " + failure.getClass().getSimpleName()); }
    }

    private void installMemoryGateway(SessionSnapshot session) throws Exception {
        memory = new MemoryStore(); memory.replace(session);
        HealthGateway gateway = new HealthGateway(BASE, true, memory, task -> new Handler(Looper.getMainLooper()).post(task));
        singleton = HealthGateway.class.getDeclaredField("instance"); singleton.setAccessible(true);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            try { previousGateway = (HealthGateway) singleton.get(null); singleton.set(null, gateway); }
            catch (IllegalAccessException failure) { throw new AssertionError("Cannot install memory-only fixture session"); }
        });
    }
    private void restoreMemoryGateway() {
        if (singleton != null) InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            try { singleton.set(null, previousGateway); }
            catch (IllegalAccessException failure) { throw new AssertionError("Cannot restore gateway singleton"); }
        });
        if (memory != null) memory.clear();
        report.addProperty("memoryOnlySessionRemoved", true);
    }
    private void awaitActivity() {
        AtomicBoolean ready = new AtomicBoolean();
        await(() -> {
            scenario.onActivity(activity -> {
                LiveState state = new ViewModelProvider(activity).get(LiveState.class);
                ready.set(!state.loading && !state.unauthorized && state.member != null);
            }); return ready.get();
        }, "Actual synthetic LiveActivity did not load");
    }
    private void clickActivity(String tag) {
        scenario.onActivity(activity -> {
            View view = activity.findViewById(android.R.id.content).findViewWithTag(tag);
            assertNotNull("Missing actual navigation control " + tag, view); assertTrue(view.performClick());
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }
    private static Matcher<View> tag(String value) { return withTagValue(is((Object) value)); }
    private void awaitTag(String value, boolean dialog) {
        await(() -> {
            try {
                if (dialog) onView(tag(value)).inRoot(isDialog()).check((view, missing) -> { assertNull(missing); assertNotNull(view); });
                else onView(tag(value)).check((view, missing) -> { assertNull(missing); assertNotNull(view); });
                return true;
            } catch (RuntimeException | AssertionError pending) { return false; }
        }, "Actual control did not appear: " + value);
    }
    private void tap(String value, boolean dialog, boolean scroll) {
        awaitTag(value, dialog);
        androidx.test.espresso.ViewInteraction control = onView(tag(value));
        if (dialog) control = control.inRoot(isDialog());
        if (scroll) control.perform(scrollTo());
        control.perform(click()); InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }
    private void type(String tag, String text) {
        androidx.test.espresso.ViewInteraction input = onView(tag(tag)).inRoot(isDialog());
        AtomicBoolean scrollable = new AtomicBoolean();
        input.check((view, missing) -> {
            assertNull(missing);
            ViewParent ancestor = view.getParent();
            while (ancestor instanceof View) {
                if (ancestor instanceof ScrollView) { scrollable.set(true); break; }
                ancestor = ancestor.getParent();
            }
        });
        // Comment composition is intentionally fixed outside the modal's scrollable body.
        if (scrollable.get()) input.perform(scrollTo());
        input.perform(replaceText(text), closeSoftKeyboard());
    }
    private void await(BooleanSupplier condition, String failure) {
        long until = SystemClock.uptimeMillis() + 30_000;
        while (SystemClock.uptimeMillis() < until) {
            if (condition.getAsBoolean()) return;
            SystemClock.sleep(100);
        }
        fail(failure);
    }
    private void capture(String name) {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        Bitmap screenshot = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(screenshot);
        try (FileOutputStream output = new FileOutputStream(new File(context.getCacheDir(), name + ".png"))) {
            assertTrue(screenshot.compress(Bitmap.CompressFormat.PNG, 100, output));
            screenshots.add(name + ".png");
        } catch (IOException failure) { throw new AssertionError("Cannot save synthetic community screenshot"); }
        finally { screenshot.recycle(); }
    }

    private JsonObject findCatalog(Account actor, String path, String expected) {
        for (JsonElement row : call(actor, "GET", path, null, 200).getAsJsonArray())
            if (expected.equals(str(row.getAsJsonObject(), "name"))) return row.getAsJsonObject();
        throw new AssertionError("Disposable catalog fixture missing: " + expected);
    }
    private JsonObject detail(Account actor, long postId) { return scoped(actor, "GET", "community/posts/" + postId, null); }
    private JsonArray comments(Account actor, long postId) { return scoped(actor, "GET", "community/posts/" + postId + "/comments?size=20", null).getAsJsonArray("comments"); }
    private JsonArray plans(Account actor) { return scoped(actor, "GET", "community/plans?date=" + today, null).getAsJsonArray("plans"); }
    private JsonArray records(Account actor, String resource) {
        // Weight's date endpoint returns a single object, unlike food/exercise date endpoints.
        // The same-day range contract is an array for all three resources, including empty days.
        return call(actor, "GET", member(actor, resource + "?startDate=" + today + "&endDate=" + today), null, 200).getAsJsonArray();
    }
    private static String member(Account actor, String suffix) { return "api/members/" + actor.session.memberId + "/" + suffix; }
    private JsonObject scoped(Account actor, String method, String suffix, JsonObject body) { return call(actor, method, member(actor, suffix), body, 200, 201).getAsJsonObject(); }
    private void expect(Account actor, String method, String path, JsonObject body, int... statuses) { call(actor, method, path, body, statuses); }
    private JsonElement call(Account actor, String method, String path, JsonObject body, int... statuses) {
        RequestBody payload = "GET".equals(method) || "DELETE".equals(method) ? null : RequestBody.create(body == null ? "{}" : body.toString(), JSON);
        return execute(actor, method, path, payload, statuses);
    }
    private JsonElement execute(Account actor, String method, String path, RequestBody payload, int... statuses) {
        try (Response response = client.newCall(request(actor, method, path, payload).build()).execute()) {
            boolean expected = false; for (int status : statuses) expected |= response.code() == status;
            assertTrue("Synthetic request " + method + " " + path.split("\\?", 2)[0] + " returned HTTP " + response.code(), expected);
            if (response.code() == 204 || !response.isSuccessful()) return JsonNull.INSTANCE;
            assertNotNull(response.body());
            try { return JsonParser.parseString(response.body().string()); }
            catch (RuntimeException malformed) { throw new AssertionError("Synthetic JSON malformed; body intentionally not logged"); }
        } catch (IOException failure) { throw new AssertionError("Disposable community server unavailable: " + failure.getClass().getSimpleName()); }
    }
    private Request.Builder request(Account actor, String method, String path, RequestBody payload) {
        HttpUrl origin = HttpUrl.get(BASE), url = origin.resolve(path); assertNotNull(url);
        assertTrue("No fixture request may leave the disposable origin", Transport.sameOrigin(origin, url));
        if (path.startsWith("api/members/")) {
            assertTrue("Only freshly created synthetic member paths are reachable", accounts.stream()
                    .anyMatch(account -> path.startsWith("api/members/" + account.session.memberId + "/")));
        } else assertTrue("Only signup or catalog reads may be unscoped", "api/auth/signup".equals(path)
                || "GET".equals(method) && (path.startsWith("api/foods/search?") || path.startsWith("api/exercises/search?")));
        assertFalse("AI/chat endpoints are outside this fixture", path.contains("/chat") || path.contains("/ai"));
        Request.Builder request = new Request.Builder().url(url).method(method, payload);
        if (actor != null) request.header("Authorization", "Bearer " + actor.session.accessToken);
        return request;
    }

    private void cleanup(JsonArray failures) {
        if (recipient != null && sourceAuthorId > 0) try { scoped(recipient, "PUT", "community/blocks/" + sourceAuthorId, json("blocked", false)); }
        catch (RuntimeException | AssertionError failure) { failures.add("synthetic-unblock"); }
        for (Account actor : accounts) {
            for (long comment : actor.comments) cleanupDelete(actor, "community/comments/" + comment, failures);
            // Only these brand-new accounts are queried: no unrelated user's rows can be deleted.
            try {
                JsonArray own = scoped(actor, "GET", "community/posts?view=MINE&size=50", null).getAsJsonArray("posts");
                for (JsonElement row : own) actor.posts.add(id(row.getAsJsonObject()));
            } catch (RuntimeException | AssertionError failure) { failures.add("synthetic-own-post-discovery"); }
            for (long post : actor.posts) cleanupDelete(actor, "community/posts/" + post, failures);
            for (String resource : new String[]{"foods", "exercises", "weights"}) try {
                for (JsonElement row : records(actor, resource)) cleanupDelete(actor, resource + "/" + id(row.getAsJsonObject()), failures);
                assertEquals(0, records(actor, resource).size());
            } catch (RuntimeException | AssertionError failure) { failures.add("synthetic-" + resource + "-cleanup"); }
        }
        report.addProperty("syntheticHealthRecordsAndPublicPostsRemoved", failures.isEmpty());
        report.addProperty("syntheticAccountsMissionsReportsPlansRequireDatabaseDisposal", true);
    }
    private void cleanupDelete(Account actor, String suffix, JsonArray failures) {
        try { call(actor, "DELETE", member(actor, suffix), null, 204, 404); }
        catch (RuntimeException | AssertionError failure) { failures.add(suffix); }
    }
    private void phase(String value) { report.addProperty("phase", value); writeReport(); }
    private void writeReport() {
        JsonArray images = new JsonArray(); for (String file : screenshots) images.add(file); report.add("screenshots", images);
        try (OutputStreamWriter output = new OutputStreamWriter(new FileOutputStream(new File(context.getCacheDir(), REPORT)), StandardCharsets.UTF_8)) {
            new GsonBuilder().setPrettyPrinting().create().toJson(report, output);
        } catch (IOException failure) { throw new AssertionError("Cannot save sanitized community report"); }
    }
    private static JsonObject post(String category, String text, String type, long record) {
        return json("clientRequestId", UUID.randomUUID().toString(), "category", category, "text", text,
                "recordType", type, "recordId", record, "shareNutrition", false, "shareDuration", false);
    }
    private static JsonObject json(Object... fields) {
        JsonObject value = new JsonObject();
        for (int i = 0; i < fields.length; i += 2) {
            String name = (String) fields[i]; Object field = fields[i + 1];
            if (field == null) value.add(name, JsonNull.INSTANCE);
            else if (field instanceof Number) value.addProperty(name, (Number) field);
            else if (field instanceof Boolean) value.addProperty(name, (Boolean) field);
            else value.addProperty(name, field.toString());
        } return value;
    }
    private static JsonObject obj(JsonObject value, String field) { assertTrue(value.has(field) && value.get(field).isJsonObject()); return value.getAsJsonObject(field); }
    private static String str(JsonObject value, String field) { return value.has(field) && !value.get(field).isJsonNull() ? value.get(field).getAsString() : ""; }
    private static boolean bool(JsonObject value, String field) { return value.has(field) && !value.get(field).isJsonNull() && value.get(field).getAsBoolean(); }
    private static long id(JsonObject value) { long id = value.get("id").getAsLong(); assertTrue(id > 0); return id; }
    private static void assertNullValue(JsonObject value, String field) { assertTrue("Must remain undisclosed: " + field, !value.has(field) || value.get(field).isJsonNull()); }
    private static final class Account {
        SessionSnapshot session; String nickname; final Set<Long> posts = new LinkedHashSet<>(), comments = new LinkedHashSet<>();
        Account(SessionSnapshot session) { this.session = session; }
    }
    private static final class MemoryStore implements SessionStore {
        private SessionSnapshot value;
        @Override public synchronized SessionSnapshot current() { return value; }
        @Override public synchronized void replace(SessionSnapshot next) { value = next; }
        @Override public synchronized boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next) { if (value == null || !value.sameTokens(expected)) return false; value = next; return true; }
        @Override public synchronized boolean clearIfCurrent(SessionSnapshot expected) { if (value == null || !value.sameSession(expected)) return false; value = null; return true; }
        @Override public synchronized SessionSnapshot clear() { SessionSnapshot old = value; value = null; return old; }
    }
    /** Restore only this isolated package's preferences; no normal-app session/key is ever read. */
    private static final class PreferenceSnapshot {
        private final Context context;
        private final Map<String, Map<String, ?>> original = new LinkedHashMap<>();
        PreferenceSnapshot(Context context) {
            assertEquals("com.daniel.health.morrow.e2e", context.getPackageName()); this.context = context;
            for (String name : names()) original.put(name, new LinkedHashMap<>(prefs(name).getAll()));
        }
        private SharedPreferences prefs(String name) { return context.getSharedPreferences(name, Context.MODE_PRIVATE); }
        private Set<String> names() {
            Set<String> names = new LinkedHashSet<>();
            File[] files = new File(context.getApplicationInfo().dataDir, "shared_prefs").listFiles();
            if (files != null) for (File file : files) if (file.getName().endsWith(".xml")) names.add(file.getName().substring(0, file.getName().length() - 4));
            return names;
        }
        @SuppressWarnings("unchecked") void restore() {
            Set<String> names = names(); names.addAll(original.keySet());
            for (String name : names) {
                SharedPreferences.Editor edit = prefs(name).edit().clear(); Map<String, ?> old = original.get(name);
                if (old != null) for (Map.Entry<String, ?> entry : old.entrySet()) {
                    Object value = entry.getValue(); String key = entry.getKey();
                    if (value instanceof String) edit.putString(key, (String) value);
                    else if (value instanceof Boolean) edit.putBoolean(key, (Boolean) value);
                    else if (value instanceof Integer) edit.putInt(key, (Integer) value);
                    else if (value instanceof Long) edit.putLong(key, (Long) value);
                    else if (value instanceof Float) edit.putFloat(key, (Float) value);
                    else if (value instanceof Set) edit.putStringSet(key, new LinkedHashSet<>((Set<String>) value));
                    else throw new AssertionError("Unsupported isolated preference value");
                }
                assertTrue("Isolated preference restore failed", edit.commit());
            }
        }
        boolean matches() {
            for (Map.Entry<String, Map<String, ?>> entry : original.entrySet()) if (!entry.getValue().equals(prefs(entry.getKey()).getAll())) return false;
            for (String name : names()) if (!original.containsKey(name) && !prefs(name).getAll().isEmpty()) return false;
            return true;
        }
    }
}
