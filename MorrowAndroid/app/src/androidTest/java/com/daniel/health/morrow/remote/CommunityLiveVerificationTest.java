package com.daniel.health.morrow.remote;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.closeSoftKeyboard;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.action.ViewActions.swipeDown;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.RootMatchers.isPlatformPopup;
import static androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom;
import static androidx.test.espresso.matcher.ViewMatchers.isDescendantOfA;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.allOf;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewParent;
import android.view.ViewGroup;
import android.widget.ScrollView;
import android.widget.EditText;
import android.widget.TextView;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.espresso.UiController;
import androidx.test.espresso.ViewAction;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.LiveActivity;
import com.daniel.health.morrow.LiveState;
import com.daniel.health.morrow.data.CommunityRecords;
import com.daniel.health.morrow.data.CommunityState;
import com.daniel.health.morrow.ui.CommunityFeedFilter;
import com.daniel.health.morrow.ui.CommunityScreen;
import com.daniel.health.morrow.ui.DesignUi;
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
 * Requires active catalog fixtures: 닭가슴살 샐러드, 빠르게 걷기 (MET 4), 가벼운 스트레칭.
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
    private final List<File> fixturePhotos = new ArrayList<>();
    private Context context;
    private OkHttpClient client;
    private LocalDate today;
    private ActivityScenario<LiveActivity> scenario;
    private MemoryStore memory;
    private Field singleton;
    private HealthGateway previousGateway;
    private PreferenceSnapshot preferences;
    private Account source, recipient;
    private long foodMasterId, exerciseMasterId, stretchMasterId, foodPostId, exercisePostId,
            manualExercisePostId, publicTimedExercisePostId, sourceAuthorId;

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
            JsonObject stretch = findCatalog(recipient, "api/exercises/search?keyword=가벼운 스트레칭", "가벼운 스트레칭");
            foodMasterId = id(food); exerciseMasterId = id(exercise);
            stretchMasterId = id(stretch);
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
            long sourceStretch = id(scoped(source, "POST", "exercises/from-master", json("date", today.toString(),
                    "exerciseMasterId", stretchMasterId, "durationMinutes", 10)));
            // This is a new recipient-owned health record, not copied from somebody else's post.
            long recipientFoodId = id(scoped(recipient, "POST", "foods/from-master", json("date", today.toString(),
                    "mealType", "LUNCH", "foodMasterId", foodMasterId, "amount", 200)));
            addFillerPosts(20, "이전 페이지 보존을 확인할 가상 운동 글");
            JsonObject foodPostBody = post("MEAL", "가상 식사 기록을 나눠요. 개인 정보는 공개하지 않아요.", "FOOD", sourceFood);
            foodPostId = id(createPhotoPost(source, foodPostBody)); source.posts.add(foodPostId);
            JsonObject exercisePostBody = post("EXERCISE", "함께 가볍게 움직여요. 내 계획은 직접 정해요.", "EXERCISE", sourceExercise);
            exercisePostBody.remove("recordId"); exercisePostBody.add("recordIds", ids(sourceExercise, sourceStretch));
            exercisePostId = id(scoped(source, "POST", "community/posts", exercisePostBody)); source.posts.add(exercisePostId);
            long manualExerciseId = id(scoped(source, "POST", "exercises", json("date", today.toString(),
                    "exerciseName", "빠르게 걷기", "duration", 15, "caloriesBurned", 123)));
            JsonObject manualPost = post("EXERCISE", "직접 입력한 운동 이름도 확인해요.", "EXERCISE", manualExerciseId);
            manualPost.addProperty("shareDuration", true);
            manualExercisePostId = id(scoped(source, "POST", "community/posts", manualPost)); source.posts.add(manualExercisePostId);
            JsonObject publicTimedPost = post("EXERCISE", "공개한 25분 운동은 시간 입력 없이 확인해요.", "EXERCISE", sourceExercise);
            publicTimedPost.addProperty("shareDuration", true);
            publicTimedExercisePostId = id(scoped(source, "POST", "community/posts", publicTimedPost)); source.posts.add(publicTimedExercisePostId);
            assertEquals("Retry must return the same post", exercisePostId,
                    id(scoped(source, "POST", "community/posts", exercisePostBody)));
            JsonObject changedPost = exercisePostBody.deepCopy(); changedPost.addProperty("text", "다른 본문");
            expect(source, "POST", member(source, "community/posts"), changedPost, 409);
            // Keep the actual two-exercise post below several cards: returning to scrollY=0
            // must not accidentally pass as preservation of a genuinely scrolled viewport.
            addFillerPosts(3, "뒤로 이동 위치를 확인할 가상 운동 글");
            verifyPrivacyAndAuthentication(sourceFood);

            phase("ACTUAL_COMMUNITY_FEED_REACTIONS_AND_COMMENTS");
            installMemoryGateway(recipient.session);
            verifyRecipientFeedBeforeUi();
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
            chooseFeedCategory("EXERCISE");
            awaitTag("community-post-" + exercisePostId, false);
            scenario.onActivity(activity -> {
                ScrollView feed = activity.findViewById(android.R.id.content).findViewWithTag("community-feed-scroll");
                assertNotNull(feed); feed.fullScroll(View.FOCUS_DOWN);
            });
            await(() -> feedPostCount() > 20, "Scrolling the filtered feed must load an additional page");
            await(() -> visibleTag("community-feed-scroll-top"), "A scrolled feed must show the floating up arrow");
            capture("community-live-scroll-top");
            tap("community-feed-scroll-top", false, false);
            await(() -> feedY() == 0 && !visibleTag("community-feed-scroll-top"),
                    "The floating up arrow must return to the top and disappear");
            report.addProperty("dynamicFeedUpArrowReturnsToTopWithoutDroppingLoadedPages", true);
            int loadedBeforeDetail = feedPostCount();
            onView(tag("community-comments-" + exercisePostId)).perform(scrollTo());
            assertCommentClearOfFloatingArrow(exercisePostId);
            int feedBeforeDetail = feedY();
            assertTrue("Back navigation must be verified from a genuinely scrolled feed", feedBeforeDetail > 0);
            tap("community-comments-" + exercisePostId, false, false);
            awaitTag("community-post-detail", false);
            awaitTag("community-comment-input", false);
            type("community-comment-input", "가상 이용자의 응원 댓글입니다.", false);
            tap("community-comment-send", false, false);
            await(() -> comments(recipient, exercisePostId).size() == 1, "UI comment was not saved");
            long commentId = id(comments(recipient, exercisePostId).get(0).getAsJsonObject());
            recipient.comments.add(commentId);
            awaitTag("community-comment-" + commentId, false);
            capture("community-live-full-post-comments");
            tap("community-post-back", false, false);
            awaitTag("community-post-" + exercisePostId, false);
            int loadedAfterDetail = feedPostCount();
            assertEquals("Detail back must retain every already-loaded feed page", loadedBeforeDetail, loadedAfterDetail);
            assertTrue("Detail back must preserve the feed viewport", Math.abs(feedY() - feedBeforeDetail) <= 16);
            scenario.onActivity(activity -> assertEquals("EXERCISE",
                    ((CommunityFeedFilter) activity.findViewById(android.R.id.content).findViewWithTag("community-category-filter")).value()));
            chooseFeedCategory("ALL");
            JsonObject commentRequest = json("clientRequestId", UUID.randomUUID().toString(), "text", "중복 방지 확인용 댓글");
            long retryComment = id(scoped(recipient, "POST", "community/posts/" + exercisePostId + "/comments", commentRequest));
            recipient.comments.add(retryComment);
            assertEquals(retryComment, id(scoped(recipient, "POST", "community/posts/" + exercisePostId + "/comments", commentRequest)));
            assertEquals(2, comments(recipient, exercisePostId).size());
            report.addProperty("actualUiReactionBookmarkCommentVerified", true);
            report.addProperty("fullActivityDetailAndFeedBackStateVerified", true);
            report.addProperty("filteredPostCountBeforeDetail", loadedBeforeDetail);
            report.addProperty("filteredPostCountAfterDetail", loadedAfterDetail);
            report.addProperty("feedOffsetBeforeDetail", feedBeforeDetail);

            phase("FOOD_IMPORT_IS_REMOVED_WITHOUT_HIDDEN_HEALTH_WRITE");
            awaitTag("community-post-" + foodPostId, false);
            onView(tag("community-import-" + foodPostId)).check(doesNotExist());
            onView(tag("community-import-" + foodPostId + "-0")).check(doesNotExist());
            JsonObject removedMeal = json("clientRequestId", UUID.randomUUID().toString(), "date", today.toString(),
                    "mealType", "DINNER", "foodMasterId", foodMasterId, "amount", 100);
            expect(recipient, "POST", member(recipient, "community/posts/" + foodPostId + "/meal"), removedMeal, 404, 405);
            assertEquals("Viewing or requesting a removed meal import must not create food records", 1, records(recipient, "foods").size());
            report.addProperty("communityMealImportUiAndEndpointRemoved", true);

            phase("DIRECT_PLAN_TIME_CONFIRMATION_AND_CONFIRMED_COMPLETION_IN_ACTUAL_UI");
            assertEquals(0, records(recipient, "exercises").size());
            tap("community-import-" + publicTimedExercisePostId + "-0", false, true);
            awaitTag("community-import-name", true);
            onView(tag("community-import-search")).check(doesNotExist());
            onView(tag("community-import-amount")).inRoot(isDialog()).check((view, error) -> {
                assertNull(error); assertEquals("25", ((android.widget.TextView) view).getText().toString());
            });
            assertTrue("A linked exercise with public whole minutes is ready without typing or search",
                    enabledTag("community-import-confirm", true));
            capture("community-live-public-duration-confirmation");
            tap("community-import-cancel", true, false);
            assertEquals("Canceling a public-duration confirmation must not create a plan", 0, plans(recipient).size());
            assertEquals(0, records(recipient, "exercises").size());
            report.addProperty("linkedPublicDurationIsImmediatelyReadyWithoutTyping", true);
            tap("community-import-" + exercisePostId + "-0", false, true);
            awaitTag("community-import-name", true);
            onView(tag("community-import-search")).check(doesNotExist());
            onView(tag("community-import-date")).check(doesNotExist());
            onView(tag("community-catalog-" + exerciseMasterId)).check(doesNotExist());
            onView(tag("community-import-name")).inRoot(isDialog()).check((view, error) -> {
                assertNull(error); assertEquals("빠르게 걷기", ((android.widget.TextView) view).getText().toString());
            });
            onView(tag("community-import-amount")).inRoot(isDialog()).check((view, error) -> {
                assertNull(error); assertEquals("Hidden public duration must not invent a 30-minute default", "",
                        ((android.widget.TextView) view).getText().toString());
            });
            onView(tag("community-import-confirm")).inRoot(isDialog()).check((view, error) -> {
                assertNull(error); assertFalse("Hidden public duration requires the recipient's explicit time", view.isEnabled());
            });
            type("community-import-amount", "20");
            capture("community-live-plan-import");
            tap("community-import-confirm", true, false);
            await(() -> plans(recipient).size() == 1, "UI plan was not saved");
            assertEquals("Saving a plan must not create an exercise", 0, records(recipient, "exercises").size());
            long planId = id(plans(recipient).get(0).getAsJsonObject());
            report.addProperty("linkedExerciseUsesNameAndTimeOnlyWithoutManualSearch", true);
            // A manually entered exercise has no master ID. The UI may perform one exact-name
            // lookup, but still presents only the immutable name and editable shared minutes.
            assertNullValue(obj(detail(recipient, manualExercisePostId), "record"), "exerciseMasterId");
            tap("community-import-" + manualExercisePostId + "-0", false, true);
            awaitTag("community-import-name", true);
            onView(tag("community-import-search")).check(doesNotExist());
            onView(tag("community-import-amount")).inRoot(isDialog()).check((view, error) -> {
                assertNull(error); assertEquals("15", ((android.widget.TextView) view).getText().toString());
            });
            await(() -> enabledTag("community-import-confirm", true), "Exact unique manual name must resolve automatically");
            capture("community-live-manual-exercise-confirmation");
            tap("community-import-cancel", true, false);
            assertEquals("Canceling a resolved manual exercise must not create another plan", 1, plans(recipient).size());
            assertEquals(0, records(recipient, "exercises").size());
            report.addProperty("manualNameResolvesAutomaticallyWithoutManualSearchUi", true);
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
            scenario.recreate(); awaitActivity();
            awaitTag("community-workout-complete-" + planId, false);
            report.addProperty("communityPlanSurvivesCoachActivityRecreation", true);

            phase("ACTUAL_MULTI_EXERCISE_SHARE_PREVIEW_AND_PUBLISH");
            long recipientWalkId = id(completed);
            long recipientStretchId = id(scoped(recipient, "POST", "exercises/from-master", json("date", today.toString(),
                    "exerciseMasterId", stretchMasterId, "durationMinutes", 10)));
            clickActivity("nav-community"); awaitTag("community-compose", false);
            tap("community-compose", false, false); awaitTag("community-compose-text", true);
            segment("community-compose-category", 1, true);
            type("community-compose-text", "직접 선택한 가상 운동 두 가지를 공유합니다.");
            tap("community-compose-record", true, true);
            awaitTag("community-source-exercise-" + recipientWalkId, true);
            tap("community-source-exercise-" + recipientWalkId, true, true);
            tap("community-source-exercise-" + recipientStretchId, true, true);
            tap("community-source-selection-done", true, false);
            awaitTag("community-preview-record-0", true); awaitTag("community-preview-record-1", true);
            capture("community-live-multi-exercise-sharing-preview");
            tap("community-publish", true, false);
            await(() -> scoped(recipient, "GET", "community/posts?view=MINE&size=20", null)
                    .getAsJsonArray("posts").size() == 1, "UI shared record was not published");
            JsonObject shared = scoped(recipient, "GET", "community/posts?view=MINE&size=20", null)
                    .getAsJsonArray("posts").get(0).getAsJsonObject(); recipient.posts.add(id(shared));
            List<JsonObject> snapshots = CommunityRecords.list(shared); assertEquals(2, snapshots.size());
            for (JsonObject row : snapshots) assertNullValue(row, "durationMinutes");
            assertEquals(2, CommunityRecords.list(detail(source, id(shared))).size());
            awaitTag("community-post-" + id(shared), false); capture("community-live-shared-exercises");
            report.addProperty("actualMultiExercisePreviewAndPublishVerified", true);

            phase("ACTUAL_FULL_POST_EDITING");
            editAndVerifyPost(id(shared), recipientFoodId, recipientWalkId, recipientStretchId);

            phase("IMPORT_REPLAY_PRIVACY_REPORT_AND_BIDIRECTIONAL_BLOCK_API_ASSERTIONS");
            verifyImportsReportsAndBlocks(planId);
            if ("true".equals(InstrumentationRegistry.getArguments().getString("communitySocialVerification")))
                verifySocialFeaturesInActualUi();
            verifyAnonymousParticipationWithoutPublicIdentity();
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
    private void addFillerPosts(int count, String label) {
        for (int index = 0; index < count; index++) {
            JsonObject filler = json("clientRequestId", UUID.randomUUID().toString(), "category", "EXERCISE",
                    "text", label + " " + (index + 1), "shareNutrition", false, "shareDuration", false);
            source.posts.add(id(scoped(source, "POST", "community/posts", filler)));
        }
    }

    private void verifyPrivacyAndAuthentication(long sourceFood) {
        JsonObject visibleFood = detail(recipient, foodPostId), visibleExercise = detail(recipient, exercisePostId);
        JsonObject meal = obj(visibleFood, "record"), exercise = obj(visibleExercise, "record");
        assertEquals("MEAL", str(meal, "kind")); assertEquals("EXERCISE", str(exercise, "kind"));
        assertEquals(1, CommunityRecords.list(visibleFood).size());
        assertEquals(2, CommunityRecords.list(visibleExercise).size());
        for (String field : new String[]{"amount", "calories", "carbohydrate", "protein", "fat"}) assertNullValue(meal, field);
        for (JsonObject snapshot : CommunityRecords.list(visibleExercise)) {
            for (String field : new String[]{"durationMinutes", "calories"}) assertNullValue(snapshot, field);
            assertFalse(snapshot.has("date")); assertFalse(snapshot.has("recordId"));
        }
        for (JsonObject value : new JsonObject[]{visibleFood, visibleExercise}) {
            String wire = value.toString();
            for (String forbidden : new String[]{"email", "memberId", "recordId", "bodyWeight", "currentWeight", "goalWeight", "accessToken", "refreshToken"})
                assertFalse("Public payload must omit private field " + forbidden, wire.contains("\"" + forbidden + "\""));
            assertFalse(obj(value, "record").has("date"));
            assertEquals("Named publication uses the member name, not the legacy community nickname",
                    str(source.session.member, "name"), str(obj(value, "author"), "nickname"));
            assertFalse(bool(obj(value, "author"), "anonymous"));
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

    private void editAndVerifyPost(long postId, long foodRecordId, long walkingRecordId, long stretchRecordId) throws Exception {
        JsonObject original = detail(recipient, postId);
        openEdit(postId);
        type("community-compose-text", "두 가지 운동과 새 사진으로 수정했어요.");
        pickOwnRecords("EXERCISE", walkingRecordId, stretchRecordId);
        tap("community-share-duration", true, true);
        supplyGeneratedEditPhoto(); awaitTag("community-compose-image-preview", true);
        capture("community-live-edit-exercises-photo-preview");
        tap("community-publish", true, false);
        await(() -> "두 가지 운동과 새 사진으로 수정했어요.".equals(str(detail(recipient, postId), "text")), "UI full exercise/photo edit was not saved");
        JsonObject edited = detail(source, postId);
        assertTrue(bool(edited, "imageAvailable"));
        List<JsonObject> workouts = CommunityRecords.list(edited); assertEquals(2, workouts.size());
        assertEquals(20, workouts.get(0).get("durationMinutes").getAsInt());
        assertEquals(10, workouts.get(1).get("durationMinutes").getAsInt());
        verifyImage(source, postId);
        JsonObject stale = json("text", "오래된 수정 요청", "expectedUpdatedAt", str(original, "updatedAt"));
        expect(recipient, "PATCH", member(recipient, "community/posts/" + postId), stale, 409);

        openEdit(postId); segment("community-compose-category", 0, true);
        type("community-compose-text", "가상 식사 기록으로 바꾸고 사진을 지웠어요.");
        pickOwnRecords("FOOD", foodRecordId);
        tap("community-edit-image-remove", true, true);
        capture("community-live-edit-food-preview");
        tap("community-publish", true, false);
        await(() -> "MEAL".equals(str(detail(recipient, postId), "category")), "UI food replacement was not saved");
        JsonObject mealPost = detail(source, postId); assertFalse(bool(mealPost, "imageAvailable"));
        List<JsonObject> foods = CommunityRecords.list(mealPost); assertEquals(1, foods.size());
        assertEquals("MEAL", str(foods.get(0), "kind")); assertNullValue(foods.get(0), "calories");
        imageStatus(source, postId, 404);

        openEdit(postId); segment("community-compose-category", 1, true);
        type("community-compose-text", "운동 두 가지로 다시 바꿨어요.");
        pickOwnRecords("EXERCISE", walkingRecordId, stretchRecordId);
        tap("community-publish", true, false);
        await(() -> CommunityRecords.list(detail(recipient, postId)).size() == 2, "UI exercise replacement was not saved");
        for (JsonObject snapshot : CommunityRecords.list(detail(source, postId))) assertNullValue(snapshot, "durationMinutes");
        assertEquals("Edits must not create or alter the recipient's original meal", 1, records(recipient, "foods").size());
        assertEquals("Edits must not create or alter the recipient's original workouts", 2, records(recipient, "exercises").size());

        openEdit(postId);
        tap("community-edit-record-remove", true, true);
        segment("community-compose-category", 2, true);
        type("community-compose-text", "연결 기록 없이 질문으로 바꿨어요.");
        tap("community-publish", true, false);
        await(() -> "QUESTION".equals(str(detail(recipient, postId), "category")), "UI record unlink was not saved");
        JsonObject unlinked = detail(source, postId);
        assertTrue(unlinked.getAsJsonArray("records").isEmpty());
        assertTrue(CommunityRecords.list(unlinked).isEmpty()); assertNullValue(unlinked, "record");
        awaitTag("community-post-" + postId, false);
        capture("community-live-edited-post");
        report.addProperty("fullPostTextPhotoFoodExerciseAndRemovalUiVerified", true);
        report.addProperty("publicMultiExerciseDurationsRespectDisclosure", true);
        report.addProperty("staleEditVersionRejected", true);
        report.addProperty("editingPreservesOriginalHealthRecords", true);
    }

    private void openEdit(long postId) {
        awaitTag("community-post-" + postId, false);
        tap("community-post-menu-" + postId, false, true);
        onView(withText("글 수정")).inRoot(isDialog()).perform(scrollTo(), click());
        awaitTag("community-compose-text", true);
    }
    private void pickOwnRecords(String type, long... recordIds) {
        tap("community-compose-record", true, true);
        for (long recordId : recordIds) {
            String control = "community-source-" + ("FOOD".equals(type) ? "food-" : "exercise-") + recordId;
            awaitTag(control, true); tap(control, true, true);
        }
        tap("community-source-selection-done", true, false);
        awaitTag("community-public-preview", true);
    }
    private void supplyGeneratedEditPhoto() throws Exception {
        File file = File.createTempFile("community-synthetic-edit-", ".jpg", context.getCacheDir());
        fixturePhotos.add(file);
        try (FileOutputStream output = new FileOutputStream(file)) { output.write(generatedJpeg(Color.rgb(228, 238, 255))); }
        scenario.onActivity(activity -> {
            try {
                Field field = LiveActivity.class.getDeclaredField("communityScreen"); field.setAccessible(true);
                CommunityScreen screen = (CommunityScreen) field.get(activity); assertNotNull(screen);
                screen.setPhoto(Uri.fromFile(file));
            } catch (ReflectiveOperationException failure) { throw new AssertionError("Cannot deliver synthetic photo selection"); }
        });
        report.addProperty("photoSelectionUsesGeneratedFixtureNotPrivateGallery", true);
    }

    private void verifyImportsReportsAndBlocks(long uiPlanId) {
        JsonObject plan = json("clientRequestId", UUID.randomUUID().toString(), "date", today.toString(),
                "exerciseMasterId", exerciseMasterId, "durationMinutes", 10);
        JsonObject first = scoped(recipient, "POST", "community/posts/" + exercisePostId + "/plan", plan);
        JsonObject second = scoped(recipient, "POST", "community/posts/" + exercisePostId + "/plan", plan);
        assertEquals(first.getAsJsonArray("plans"), second.getAsJsonArray("plans"));
        assertEquals(2, plans(recipient).size());
        assertEquals("Importing another plan never auto-completes it", 2, records(recipient, "exercises").size());
        JsonObject changed = plan.deepCopy(); changed.addProperty("durationMinutes", 15);
        expect(recipient, "POST", member(recipient, "community/posts/" + exercisePostId + "/plan"), changed, 409);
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
        assertEquals(1, records(recipient, "foods").size());
        assertEquals(2, records(recipient, "exercises").size());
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
        body = body.deepCopy();
        if (!body.has("anonymous")) body.addProperty("anonymous", false);
        byte[] jpeg = generatedJpeg(Color.rgb(236, 244, 232));
        RequestBody multipart = new MultipartBody.Builder().setType(MultipartBody.FORM)
                .addFormDataPart("data", null, RequestBody.create(body.toString(), JSON))
                .addFormDataPart("image", "synthetic.jpg", RequestBody.create(jpeg, MediaType.get("image/jpeg"))).build();
        return execute(actor, "POST", member(actor, "community/posts"), multipart, 201).getAsJsonObject();
    }

    /** Real server aliases: mock rendering tests cannot establish allocation or deletion safety. */
    private void verifyAnonymousParticipationWithoutPublicIdentity() {
        phase("ANONYMOUS_POST_AND_STABLE_PER_THREAD_PARTICIPANTS");
        JsonObject body = json("clientRequestId", UUID.randomUUID().toString(), "category", "QUESTION",
                "text", "익명 참여 검증용 글입니다.", "anonymous", true);
        JsonObject ownPost = scoped(recipient, "POST", "community/posts", body);
        long postId = id(ownPost); recipient.posts.add(postId);
        assertAnonymous(obj(ownPost, "author"), "익명");
        assertEquals(postId, id(scoped(recipient, "POST", "community/posts", body)));
        assertAnonymous(obj(detail(source, postId), "author"), "익명");
        JsonObject firstBody = json("clientRequestId", UUID.randomUUID().toString(), "text", "첫 참여", "anonymous", true);
        JsonObject first = scoped(recipient, "POST", "community/posts/" + postId + "/comments", firstBody);
        recipient.comments.add(id(first)); assertAnonymous(obj(first, "author"), "익명1");
        assertEquals(id(first), id(scoped(recipient, "POST", "community/posts/" + postId + "/comments", firstBody)));
        JsonObject second = scoped(source, "POST", "community/posts/" + postId + "/comments",
                json("clientRequestId", UUID.randomUUID().toString(), "text", "다른 참여자", "anonymous", true));
        source.comments.add(id(second)); assertAnonymous(obj(second, "author"), "익명2");
        JsonObject repeated = scoped(recipient, "POST", "community/posts/" + postId + "/comments",
                json("clientRequestId", UUID.randomUUID().toString(), "text", "같은 참여자의 이어지는 댓글", "anonymous", true));
        recipient.comments.add(id(repeated)); assertAnonymous(obj(repeated, "author"), "익명1");
        JsonObject edited = scoped(recipient, "PATCH", "community/comments/" + id(repeated), json("text", "익명 유지 수정"));
        assertAnonymous(obj(edited, "author"), "익명1");
        call(recipient, "DELETE", member(recipient, "community/comments/" + id(first)), null, 204);
        JsonArray onePage = scoped(source, "GET", "community/posts/" + postId + "/comments?size=1", null).getAsJsonArray("comments");
        assertEquals(1, onePage.size()); assertAnonymous(obj(onePage.get(0).getAsJsonObject(), "author"), "익명1");
        JsonObject subsequent = scoped(source, "POST", "community/posts/" + postId + "/comments",
                json("clientRequestId", UUID.randomUUID().toString(), "text", "삭제 후에도 같은 번호", "anonymous", true));
        source.comments.add(id(subsequent)); assertAnonymous(obj(subsequent, "author"), "익명2");

        clickActivity("nav-community"); segment("community-sections", 0, false);
        chooseFeedView("ALL"); chooseFeedCategory("ALL");
        scenario.onActivity(activity -> ((CommunityScreen) activity.findViewById(android.R.id.content)
                .findViewWithTag("community-screen")).refresh());
        awaitTag("community-anonymous-post-author-" + postId, false);
        scenario.onActivity(activity -> {
            View author = activity.findViewById(android.R.id.content).findViewWithTag("community-anonymous-post-author-" + postId);
            assertNotNull(author); assertFalse("Anonymous author must not open a public profile", author.isClickable());
            assertEquals("익명", ((android.widget.TextView) author).getText().toString());
        });
        onView(allOf(tag("community-post-text-" + postId), isDescendantOfA(tag("community-feed-scroll")))).perform(scrollTo(), click());
        awaitTag("community-anonymous-comment-author-" + id(subsequent), false);
        onView(tag("community-anonymous-comment-author-" + id(subsequent))).check(
                androidx.test.espresso.assertion.ViewAssertions.matches(withText("익명2")));
        capture("community-live-anonymous-participation");
        tap("community-post-back", false, false);

        // Bypass the named-fixture convenience helper: an old client's omitted field is private.
        JsonObject omitted = json("clientRequestId", UUID.randomUUID().toString(), "category", "QUESTION", "text", "이전 앱 기본 보호");
        JsonObject compatibility = execute(recipient, "POST", member(recipient, "community/posts"),
                RequestBody.create(omitted.toString(), JSON), 201).getAsJsonObject();
        recipient.posts.add(id(compatibility)); assertAnonymous(obj(compatibility, "author"), "익명");
        JsonObject newThread = scoped(source, "POST", "community/posts/" + id(compatibility) + "/comments",
                json("clientRequestId", UUID.randomUUID().toString(), "text", "다른 글 첫 번호", "anonymous", true));
        source.comments.add(id(newThread)); assertAnonymous(obj(newThread, "author"), "익명1");
        report.addProperty("anonymousPublicIdsMaskedAndOldClientDefaultsPrivate", true);
        report.addProperty("anonymousAliasesStableAfterRetryEditDeletionAndPaging", true);
        report.addProperty("anonymousAliasScopeIsOnePostAndActualUiHasNoProfileAction", true);
    }

    private static void assertAnonymous(JsonObject author, String alias) {
        assertTrue("Anonymous state must be explicit", bool(author, "anonymous"));
        assertTrue("No globally linkable author ID may be disclosed", author.has("id") && author.get("id").isJsonNull());
        assertEquals(alias, str(author, "nickname"));
        for (String privateField : new String[]{"memberId", "authorId", "profileId", "name", "email"})
            assertFalse("Anonymous author must omit " + privateField, author.has(privateField));
    }

    /** Extension checks share only these disposable accounts, never normal-app health/session data. */
    private void verifySocialFeaturesInActualUi() {
        phase("ACTUAL_CATEGORY_DROPDOWN_FOLLOW_CHALLENGES_AND_PUBLIC_GROUPS");
        List<Long> temporaryExercises = new ArrayList<>();
        int existingExercises = records(recipient, "exercises").size();
        try {
            clickActivity("nav-community");
            awaitTag("community-sections", false); segment("community-sections", 0, false);
            onView(tag("community-topics-open")).check(doesNotExist());
            onView(tag("community-categories")).check(doesNotExist());
            awaitTag("community-category-filter",false);
            for(String category:new String[]{"MEAL","EXERCISE","QUESTION","ALL"}){
                chooseFeedCategory(category);
                await(() -> feedReady(category,"ALL",true),"The actual category dropdown did not filter "+category);
            }
            capture("community-live-category-dropdown-feed");
            tap("community-category-filter",false,false);
            capture("community-live-category-dropdown-open");
            onView(tag("community-category-option-ALL")).inRoot(isPlatformPopup()).perform(click());
            report.addProperty("personalInterestSelectionRemovedAndFourCategoryDropdownVerified",true);

            awaitTag("community-post-" + exercisePostId, false);
            scenario.onActivity(activity -> {
                View post = activity.findViewById(android.R.id.content).findViewWithTag("community-post-" + exercisePostId);
                assertNotNull(post);
                View author = post.findViewWithTag("community-author-" + sourceAuthorId);
                assertNotNull(author); assertTrue(author.performClick());
            });
            tap("community-author-follow", true, false);
            await(() -> bool(scoped(recipient, "GET", "community/authors/" + sourceAuthorId, null), "following"), "UI follow was not saved");
            scoped(recipient, "PUT", "community/authors/" + sourceAuthorId + "/follow", json("active", true));
            assertEquals(1, scoped(recipient, "GET", "community/authors/" + sourceAuthorId, null).get("followerCount").getAsInt());
            JsonArray following = scoped(recipient, "GET", "community/following?size=20", null).getAsJsonArray("posts");
            assertFalse(following.isEmpty());
            for (JsonElement item : following) assertEquals(sourceAuthorId, id(obj(item.getAsJsonObject(), "author")));
            capture("community-live-author-follow");
            onView(tag("community-social-close")).inRoot(isDialog()).perform(click());
            report.addProperty("publicAuthorFollowAndFollowingFeedVerified", true);

            chooseFeedCategory("EXERCISE");chooseFeedView("SAVED");
            await(() -> feedReady("EXERCISE","SAVED",true),"Saved view must keep the selected exercise category");
            chooseFeedCategory("MEAL");
            await(() -> feedReady("MEAL","SAVED",false)&&feedPostCount()==0,"Meal category must not show a saved exercise");
            chooseFeedView("ALL");
            await(() -> feedReady("MEAL","ALL",true),"Returning to all posts must preserve the meal category");
            chooseFeedView("MINE");chooseFeedCategory("QUESTION");
            await(() -> feedReady("QUESTION","MINE",true),"My posts and question category must work together");
            chooseFeedView("FOLLOWING");
            await(() -> feedReady("QUESTION","FOLLOWING",false)&&feedPostCount()==0,"Following must respect the selected question category");
            chooseFeedCategory("MEAL");
            await(() -> feedReady("MEAL","FOLLOWING",true),"Following must load meals from followed authors");
            chooseFeedCategory("EXERCISE");
            await(() -> feedReady("EXERCISE","FOLLOWING",true),"Following must load exercises without resetting the category");
            verifyPullRefreshWithSelectedFilters();
            capture("community-live-following-exercise-dropdown");
            chooseFeedView("ALL");chooseFeedCategory("ALL");
            await(() -> feedReady("ALL","ALL",true),"The normal feed must remain available after filtering");
            report.addProperty("categoryDropdownCombinesWithAllSavedMineAndFollowingViews",true);

            JsonObject challenges = scoped(recipient, "GET", "community/challenges", null);
            LocalDate start = LocalDate.parse(str(challenges, "weekStart"));
            Set<LocalDate> activeDays = new LinkedHashSet<>(); activeDays.add(today);
            for (LocalDate date : new LocalDate[]{start, start.plusDays(1)}) if (!date.isAfter(today)) {
                long row = id(scoped(recipient, "POST", "exercises/from-master", json("date", date.toString(),
                        "exerciseMasterId", exerciseMasterId, "durationMinutes", 10)));
                temporaryExercises.add(row); activeDays.add(date);
            }
            // A repeated record on the same day must not add a second challenge day.
            temporaryExercises.add(id(scoped(recipient, "POST", "exercises/from-master", json("date", start.toString(),
                    "exerciseMasterId", exerciseMasterId, "durationMinutes", 10))));
            segment("community-sections", 1, false);
            onView(tag("community-challenges-refresh")).check(doesNotExist());
            tap("community-challenge-join-ACTIVE_THREE_DAYS", false, true);
            await(() -> bool(challenge(scoped(recipient, "GET", "community/challenges", null), "ACTIVE_THREE_DAYS"), "joined"), "Challenge participation was not saved");
            JsonObject joined = challenge(scoped(recipient, "GET", "community/challenges", null), "ACTIVE_THREE_DAYS");
            assertEquals(Math.min(3, activeDays.size()), joined.get("completedDays").getAsInt());
            assertTrue(bool(joined, "recordLinked"));
            awaitTag("community-challenge-progress-ACTIVE_THREE_DAYS", false);
            JsonObject otherProgress = challenge(scoped(source, "GET", "community/challenges", null), "ACTIVE_THREE_DAYS");
            assertFalse(bool(otherProgress, "joined")); assertEquals(0, otherProgress.get("completedDays").getAsInt());
            capture("community-live-weekly-challenges");
            report.addProperty("weeklyChallengeUsesOwnDistinctRecordedDaysOnly", true);
            report.addProperty("challengeProgressNotDisclosedToAnotherAccount", true);

            JsonObject groupBody = json("clientRequestId", UUID.randomUUID().toString(),
                    "name", "함께 걷기 " + UUID.randomUUID().toString().substring(0, 6),
                    "description", "가상 계정의 공개 걷기 모임입니다.", "topic", "CARDIO");
            JsonObject group = scoped(source, "POST", "community/groups", groupBody); long groupId = id(group);
            assertEquals(groupId, id(scoped(source, "POST", "community/groups", groupBody)));
            JsonObject groupPostBody = json("clientRequestId", UUID.randomUUID().toString(),
                    "category", "EXERCISE", "text", "공개 모임에서 가볍게 걸어요.");
            JsonObject createdGroupPost = scoped(source, "POST", "community/groups/" + groupId + "/posts", groupPostBody);
            assertGroupOrigin(createdGroupPost, groupId, str(group, "name"));
            long initialGroupPost = id(createdGroupPost);
            source.posts.add(initialGroupPost);
            expect(recipient, "POST", member(recipient, "community/groups/" + groupId + "/posts"),
                    json("clientRequestId", UUID.randomUUID().toString(), "category", "QUESTION", "text", "가입 전 작성 시도"), 403);
            segment("community-sections", 2, false);
            awaitTag("community-group-" + groupId, false);
            tap("community-group-" + groupId, false, true);
            awaitTag("community-group-detail", false);
            tap("community-group-membership", false, false);
            await(() -> bool(scoped(recipient, "GET", "community/groups/" + groupId, null), "joined"), "Group membership was not saved");
            capture("community-live-public-group");
            tap("community-group-compose", false, false);
            type("community-compose-text", "기존 기록은 공개하지 않고 모임 글만 작성해요.");
            tap("community-publish", true, false);
            await(() -> scoped(recipient, "GET", "community/groups/" + groupId + "/posts?size=20", null)
                    .getAsJsonArray("posts").size() == 2, "Group post was not published");
            JsonObject ownGroupPost = scoped(recipient, "GET", "community/groups/" + groupId + "/posts?size=20", null)
                    .getAsJsonArray("posts").get(0).getAsJsonObject();
            recipient.posts.add(id(ownGroupPost));
            assertEquals(id(ownGroupPost), id(detail(source, id(ownGroupPost))));
            assertGroupOrigin(ownGroupPost, groupId, str(group, "name"));
            assertTrue(CommunityRecords.list(ownGroupPost).isEmpty());
            capture("community-live-group-posts");
            verifyGroupOriginInMainFeed(id(ownGroupPost), groupId, str(group, "name"));
            tap("community-group-back", false, false);
            tap("community-group-create", false, false);
            String ownGroupName = "함께 근력 " + UUID.randomUUID().toString().substring(0, 6);
            type("community-group-name", ownGroupName);
            type("community-group-description", "가상 계정의 근력 운동 모임입니다.");
            tap("community-group-topic-STRENGTH", true, true);
            tap("community-group-save", true, false);
            await(() -> scoped(recipient, "GET", "community/groups?view=MINE&size=20", null).getAsJsonArray("groups")
                    .asList().stream().anyMatch(value -> ownGroupName.equals(str(value.getAsJsonObject(), "name"))
                            && bool(value.getAsJsonObject(), "mine")), "UI-created own group unavailable");
            JsonObject mine = scoped(recipient, "GET", "community/groups?view=MINE&size=20", null).getAsJsonArray("groups")
                    .asList().stream().map(JsonElement::getAsJsonObject)
                    .filter(value -> ownGroupName.equals(str(value, "name"))).findFirst().orElseThrow(AssertionError::new);
            awaitTag("community-group-detail", false); capture("community-live-created-group");
            tap("community-group-back", false, false);
            awaitTag("community-group-" + id(mine), false);
            awaitTag("community-group-" + groupId, false);
            report.addProperty("publicGroupJoinComposeAndCreateUiVerified", true);
            report.addProperty("newGroupAndExistingListBothSurviveBackNavigation", true);

            segment("community-groups-filter", 1, false);
            awaitTag("community-group-" + groupId, false);
            tap("community-group-" + groupId, false, true);
            tap("community-group-membership", false, false);
            onView(withText("나가기")).inRoot(isDialog()).perform(click());
            await(() -> !bool(scoped(recipient, "GET", "community/groups/" + groupId, null), "joined"), "Group leave was not saved");
            tap("community-group-back", false, false);
            onView(tag("community-group-" + groupId)).check(doesNotExist());
            tap("community-group-" + id(mine), false, true);
            tap("community-group-manage", false, false);
            tap("community-group-close", true, false);
            onView(withText("종료")).inRoot(isDialog()).perform(click());
            await(() -> bool(scoped(recipient, "GET", "community/groups/" + id(mine), null), "closed"), "Owned group close was not saved");
            tap("community-group-back", false, false);
            onView(tag("community-group-" + id(mine))).check(doesNotExist());
            scoped(recipient, "PUT", "community/groups/" + groupId + "/membership", json("active", true));
            report.addProperty("leavingAndClosingRemoveGroupsFromCachedMineList", true);

            long recipientAuthorId = id(obj(scoped(recipient, "GET", "community/me", null), "author"));
            scoped(source, "PUT", "community/authors/" + recipientAuthorId + "/follow", json("active", true));
            scoped(recipient, "PUT", "community/blocks/" + sourceAuthorId, json("blocked", true));
            assertEquals(0, scoped(recipient, "GET", "community/following?size=20", null).getAsJsonArray("posts").size());
            expect(recipient, "GET", member(recipient, "community/groups/" + groupId), null, 404);
            expect(source, "GET", member(source, "community/authors/" + recipientAuthorId), null, 404);
            scoped(recipient, "PUT", "community/blocks/" + sourceAuthorId, json("blocked", false));
            assertFalse(bool(scoped(recipient, "GET", "community/authors/" + sourceAuthorId, null), "following"));
            assertFalse(bool(scoped(source, "GET", "community/authors/" + recipientAuthorId, null), "following"));
            assertTrue(bool(scoped(recipient, "GET", "community/groups/" + groupId, null), "joined"));
            assertEquals(existingExercises + temporaryExercises.stream().filter(row -> records(recipient, "exercises").asList()
                    .stream().anyMatch(value -> id(value.getAsJsonObject()) == row)).count(), records(recipient, "exercises").size());
            report.addProperty("blockingClearsBothFollowsWithoutDeletingHealthOrMembership", true);
        } finally {
            for (long row : temporaryExercises) call(recipient, "DELETE", member(recipient, "exercises/" + row), null, 204, 404);
        }
        assertEquals(existingExercises, records(recipient, "exercises").size());
    }

    private static JsonObject challenge(JsonObject response, String code) {
        for (JsonElement item : response.getAsJsonArray("challenges"))
            if (code.equals(str(item.getAsJsonObject(), "code"))) return item.getAsJsonObject();
        throw new AssertionError("Missing curated challenge " + code);
    }
    private static byte[] generatedJpeg(int background) {
        Bitmap bitmap = Bitmap.createBitmap(600, 360, Bitmap.Config.ARGB_8888);
        try {
            Canvas canvas = new Canvas(bitmap); canvas.drawColor(background);
            android.graphics.Paint paint = new android.graphics.Paint(); paint.setColor(Color.rgb(75, 136, 93));
            canvas.drawCircle(300, 180, 110, paint); paint.setColor(Color.rgb(247, 213, 124));
            canvas.drawCircle(260, 150, 45, paint); canvas.drawCircle(350, 220, 40, paint);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 85, bytes)); return bytes.toByteArray();
        } finally { bitmap.recycle(); }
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
    private void verifyRecipientFeedBeforeUi() {
        JsonObject page = scoped(recipient, "GET", "community/posts?category=ALL&view=ALL&size=20", null);
        JsonObject evidence = new JsonObject(); report.add("preUiRecipientFeed", evidence);
        evidence.addProperty("directReadSucceeded", true);
        evidence.addProperty("expectedExercisePostId", exercisePostId);
        evidence.addProperty("hasMore", bool(page, "hasMore"));
        evidence.add("rows", diagnosticRows(page.has("posts") && page.get("posts").isJsonArray()
                ? page.getAsJsonArray("posts") : new JsonArray()));
        java.util.concurrent.atomic.AtomicReference<JsonObject> gatewayPage = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.atomic.AtomicReference<ApiError> gatewayFailure = new java.util.concurrent.atomic.AtomicReference<>();
        java.util.concurrent.CountDownLatch received = new java.util.concurrent.CountDownLatch(1);
        retrofit2.Call<?> read = HealthGateway.get(context).community().feed("ALL", "ALL", null, 20, new HealthGateway.Callback<JsonObject>() {
            @Override public void onSuccess(JsonObject value) { gatewayPage.set(value); received.countDown(); }
            @Override public void onError(ApiError failure) { gatewayFailure.set(failure); received.countDown(); }
        });
        boolean gatewayReturned;
        try { gatewayReturned = received.await(15, TimeUnit.SECONDS); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); gatewayReturned = false; }
        finally { if (read != null) read.cancel(); }
        evidence.addProperty("gatewayCallbackReturned", gatewayReturned);
        evidence.addProperty("gatewaySuccess", gatewayPage.get() != null);
        if (gatewayFailure.get() != null) evidence.add("gatewayError", json("status", gatewayFailure.get().status, "message", gatewayFailure.get().message));
        if (gatewayPage.get() != null) evidence.add("gatewayRows", diagnosticRows(gatewayPage.get().has("posts")
                && gatewayPage.get().get("posts").isJsonArray() ? gatewayPage.get().getAsJsonArray("posts") : new JsonArray()));
        writeReport();
        assertTrue("The actual CommunityGateway/Gson feed callback must complete before the UI is mounted", gatewayReturned);
        assertNotNull("The actual CommunityGateway feed must not reject a directly readable page", gatewayPage.get());
        JsonObject parsedPage = gatewayPage.get();
        // Exercise the production parser separately from Activity attachment/navigation.
        CommunityState parsed = new CommunityState(new CommunityState.Source() {
            @Override public CommunityState.Cancelable feed(String category, String view, Long beforeId, int size, HealthGateway.Callback<JsonObject> callback) {
                callback.onSuccess(parsedPage.deepCopy()); return () -> {};
            }
            @Override public CommunityState.Cancelable me(HealthGateway.Callback<JsonObject> callback) { return () -> {}; }
            @Override public BooleanSupplier sessionValidity() { return () -> true; }
        }, () -> {});
        parsed.refresh();
        evidence.addProperty("productionParserError", parsed.error);
        evidence.addProperty("productionParserRowCount", parsed.posts.size());
        boolean containsExpected = parsed.posts.stream().anyMatch(value -> id(value) == exercisePostId);
        evidence.addProperty("productionParserContainsExpectedPost", containsExpected);
        writeReport();
        try {
            assertEquals("The direct recipient response must satisfy the same parser as the UI", "", parsed.error);
            assertTrue("The first recipient feed page must contain the upcoming UI fixture", containsExpected);
            JsonObject expected = parsed.posts.stream().filter(value -> id(value) == exercisePostId).findFirst().orElseThrow();
            assertEquals(sourceAuthorId, id(obj(expected, "author")));
            assertFalse(bool(obj(expected, "author"), "anonymous"));
            assertEquals(str(source.session.member, "name"), str(obj(expected, "author"), "nickname"));
        } finally { parsed.dispose(); }
    }
    private void clickActivity(String tag) {
        scenario.onActivity(activity -> {
            View view = activity.findViewById(android.R.id.content).findViewWithTag(tag);
            assertNotNull("Missing actual navigation control " + tag, view); assertTrue(view.performClick());
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }
    private int feedY() {
        java.util.concurrent.atomic.AtomicInteger value = new java.util.concurrent.atomic.AtomicInteger();
        scenario.onActivity(activity -> {
            ScrollView feed = activity.findViewById(android.R.id.content).findViewWithTag("community-feed-scroll");
            assertNotNull(feed); value.set(feed.getScrollY());
        }); return value.get();
    }
    private boolean visibleTag(String tag) {
        AtomicBoolean visible = new AtomicBoolean();
        scenario.onActivity(activity -> {
            View view = activity.findViewById(android.R.id.content).findViewWithTag(tag);
            visible.set(view != null && view.isShown() && view.getAlpha() > .95f);
        });
        return visible.get();
    }
    private static void assertGroupOrigin(JsonObject post, long groupId, String groupName) {
        JsonObject origin = obj(post, "group");
        assertEquals(groupId, id(origin)); assertEquals(groupName, str(origin, "name"));
        assertEquals("Only public group identity belongs in the post origin", 2, origin.size());
    }
    private void verifyGroupOriginInMainFeed(long postId, long groupId, String groupName) {
        JsonArray page = scoped(recipient, "GET", "community/posts?size=20", null).getAsJsonArray("posts");
        JsonObject publicGroupPost = page.asList().stream().map(JsonElement::getAsJsonObject)
                .filter(post -> id(post) == postId).findFirst().orElseThrow(AssertionError::new);
        assertGroupOrigin(publicGroupPost, groupId, groupName);
        JsonObject ordinary = page.asList().stream().map(JsonElement::getAsJsonObject)
                .filter(post -> !post.has("group") || post.get("group").isJsonNull())
                .findFirst().orElseThrow(AssertionError::new);
        JsonObject ordinaryDetail = detail(recipient, id(ordinary));
        assertFalse("A normal post must not claim a group", ordinaryDetail.has("group")
                && !ordinaryDetail.get("group").isJsonNull());

        segment("community-sections", 0, false);
        scenario.onActivity(activity -> {
            ScrollView feed = activity.findViewById(android.R.id.content).findViewWithTag("community-feed-scroll");
            assertNotNull(feed); feed.scrollTo(0, 0);
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        onView(tag("community-feed-scroll")).perform(swipeDown());
        awaitTag("community-post-group-name-" + postId, false);
        await(() -> feedReady("ALL", "ALL", true), "Group posts must keep the normal feed selection");
        assertGroupLabel(postId, groupName);
        onView(tag("community-post-" + id(ordinary))).check((post, missing) -> {
            assertNull(missing); View label = post.findViewWithTag("community-post-group-" + id(ordinary));
            assertTrue("Normal posts must not show group origin decoration", label == null || label.getVisibility() == View.GONE);
        });
        capture("community-live-group-name-in-feed");

        onView(allOf(tag("community-post-text-" + postId),
                isDescendantOfA(tag("community-feed-scroll")))).perform(scrollTo(), click());
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        awaitTag("community-post-detail", false); assertGroupLabel(postId, groupName);
        capture("community-live-group-name-in-detail");
        tap("community-post-back", false, false);
        awaitTag("community-post-group-name-" + postId, false); assertGroupLabel(postId, groupName);
        segment("community-sections", 2, false);
        awaitTag("community-group-detail", false);
        report.addProperty("groupOriginMetadataAndVisibleFeedLabelVerified", true);
        report.addProperty("regularPostsRemainWithoutGroupLabel", true);
        report.addProperty("groupNameRetainedInPostDetailAndAfterFeedBack", true);
    }
    private void assertGroupLabel(long postId, String groupName) {
        onView(tag("community-post-group-" + postId)).check((view, missing) -> {
            assertNull(missing); assertTrue("The group name must be visible on the real card", view.isShown());
        });
        onView(tag("community-post-group-name-" + postId)).check((view, missing) -> {
            assertNull(missing); assertTrue(view instanceof android.widget.TextView);
            assertEquals(groupName, ((android.widget.TextView) view).getText().toString());
        });
    }
    private void assertCommentClearOfFloatingArrow(long postId) {
        AtomicBoolean covered = new AtomicBoolean();
        scenario.onActivity(activity -> {
            View root = activity.findViewById(android.R.id.content);
            View target = root.findViewWithTag("community-comments-" + postId);
            View arrow = root.findViewWithTag("community-feed-scroll-top");
            android.graphics.Rect control = new android.graphics.Rect(), floating = new android.graphics.Rect();
            assertNotNull(target); assertTrue(target.getGlobalVisibleRect(control));
            boolean shown = arrow != null && arrow.isShown() && arrow.getGlobalVisibleRect(floating);
            JsonObject geometry = json("controlCenterX", control.centerX(), "controlCenterY", control.centerY(),
                    "arrowShown", shown, "arrowLeft", floating.left, "arrowTop", floating.top,
                    "arrowRight", floating.right, "arrowBottom", floating.bottom);
            report.add("syntheticCommentRevealGeometry", geometry);
            covered.set(shown && floating.contains(control.centerX(), control.centerY()));
        });
        if (covered.get()) capture("community-live-covered-comment");
        assertFalse("Revealing a comment control must keep its tap target above the floating up arrow", covered.get());
        report.addProperty("focusedCommentIsClearOfFloatingUpArrow", true);
    }
    private void verifyPullRefreshWithSelectedFilters() {
        onView(tag("community-refresh")).check(doesNotExist());
        JsonObject fresh = json("clientRequestId", UUID.randomUUID().toString(), "category", "EXERCISE",
                "text", "아래로 당긴 뒤 새로 보이는 가상 운동 글입니다.");
        long postId = id(scoped(source, "POST", "community/posts", fresh)); source.posts.add(postId);
        onView(tag("community-post-" + postId)).check(doesNotExist());
        scenario.onActivity(activity -> {
            ScrollView feed = activity.findViewById(android.R.id.content).findViewWithTag("community-feed-scroll");
            assertNotNull(feed); feed.scrollTo(0, 0);
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        // Dispatch a real finger swipe, not a refresh callback or the deleted toolbar button.
        onView(tag("community-feed-scroll")).perform(swipeDown());
        awaitTag("community-post-" + postId, false);
        await(() -> feedReady("EXERCISE", "FOLLOWING", true),
                "Pull refresh must keep the selected following view and exercise category");
        await(() -> !visibleTag("community-feed-pull-indicator"),
                "The pull indicator must stop after the new feed response");
        assertEquals(0, feedY());
        capture("community-live-pull-refreshed-feed");
        report.addProperty("actualPullRefreshLoadsANewPostAndPreservesSelectedFilters", true);
        report.addProperty("toolbarRefreshButtonRemovedAndPullIndicatorFinishes", true);
    }
    private int feedPostCount() {
        java.util.concurrent.atomic.AtomicInteger value = new java.util.concurrent.atomic.AtomicInteger();
        scenario.onActivity(activity -> {
            ScrollView feed = activity.findViewById(android.R.id.content).findViewWithTag("community-feed-scroll");
            assertNotNull(feed); ViewGroup rows = (ViewGroup) feed.getChildAt(0);
            int count = 0;
            for (int index = 0; index < rows.getChildCount(); index++) {
                Object tag = rows.getChildAt(index).getTag();
                if (tag instanceof String && ((String) tag).matches("community-post-[0-9]+")) count++;
            }
            value.set(count);
        }); return value.get();
    }
    private void chooseFeedCategory(String category){
        tap("community-category-filter",false,false);
        onView(tag("community-category-option-"+category)).inRoot(isPlatformPopup()).perform(click());
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }
    private void chooseFeedView(String view){
        tap("community-view-filter",false,false);
        onView(tag("community-view-option-"+view)).inRoot(isPlatformPopup()).perform(click());
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }
    /** Reads only this synthetic Activity's model, never a persisted session or real account. */
    private boolean feedReady(String category,String view,boolean requireRows){
        AtomicBoolean ready=new AtomicBoolean();
        scenario.onActivity(activity->{
            try{
                Field screenField=LiveActivity.class.getDeclaredField("communityScreen");screenField.setAccessible(true);
                CommunityScreen screen=(CommunityScreen)screenField.get(activity);
                Field stateField=CommunityScreen.class.getDeclaredField("state");stateField.setAccessible(true);
                CommunityState state=(CommunityState)stateField.get(screen);
                if(state.loading||state.loadingMore||!state.error.isEmpty()||!category.equals(state.category)||!view.equals(state.view)||requireRows&&state.posts.isEmpty())return;
                for(JsonObject post:state.posts){
                    if(!"ALL".equals(category)&&!category.equals(str(post,"category")))return;
                    if("SAVED".equals(view)&&!bool(post,"saved"))return;
                    if("MINE".equals(view)&&!bool(post,"mine"))return;
                    if("FOLLOWING".equals(view)&&sourceAuthorId!=id(obj(post,"author")))return;
                }
                CommunityFeedFilter categoryControl=activity.findViewById(android.R.id.content).findViewWithTag("community-category-filter");
                CommunityFeedFilter viewControl=activity.findViewById(android.R.id.content).findViewWithTag("community-view-filter");
                ready.set(category.equals(categoryControl.value())&&view.equals(viewControl.value()));
            }catch(ReflectiveOperationException failure){throw new AssertionError("Cannot inspect isolated community feed",failure);}
        });return ready.get();
    }
    private void segment(String value, int index, boolean dialog) {
        androidx.test.espresso.ViewInteraction control = onView(tag(value));
        if (dialog) control = control.inRoot(isDialog());
        control.perform(new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isAssignableFrom(DesignUi.SegmentControl.class); }
            @Override public String getDescription() { return "Choose the actual segmented control option"; }
            @Override public void perform(UiController controller, View view) {
                ViewGroup group = (ViewGroup) view; assertTrue(index >= 0 && index < group.getChildCount());
                assertTrue(group.getChildAt(index).performClick()); controller.loopMainThreadUntilIdle();
            }
        });
    }
    private static Matcher<View> tag(String value) { return withTagValue(is((Object) value)); }
    private void awaitTag(String value, boolean dialog) {
        java.util.concurrent.atomic.AtomicReference<String> lastFailure = new java.util.concurrent.atomic.AtomicReference<>("");
        try {
            await(() -> {
                try {
                    androidx.test.espresso.ViewInteraction control = onView(tag(value));
                    if (dialog) control = control.inRoot(isDialog());
                    control.check((view, missing) -> { if (missing != null) throw missing; assertNotNull(view); });
                    return true;
                } catch (RuntimeException | AssertionError pending) {
                    lastFailure.set(pending.getClass().getSimpleName()); return false;
                }
            }, "Actual control did not appear: " + value);
        } catch (AssertionError timeout) {
            recordControlTimeout(value, dialog, lastFailure.get());
            throw timeout;
        }
    }
    private void recordControlTimeout(String target, boolean dialog, String matcherFailure) {
        JsonObject evidence = json("target", target, "dialog", dialog, "matcherFailureType", matcherFailure);
        report.add("lastControlTimeout", evidence);
        try {
            if (scenario != null) scenario.onActivity(activity -> {
                LiveState live = new ViewModelProvider(activity).get(LiveState.class);
                evidence.add("activity", json("tab", live.tab, "loading", live.loading, "unauthorized", live.unauthorized,
                        "profileRequired", live.profileRequired, "memberPresent", live.member != null, "error", live.error));
                View root = activity.findViewById(android.R.id.content);
                JsonArray visible = new JsonArray(); collectDiagnosticViews(root, visible); evidence.add("visibleViews", visible);
                try {
                    Field screenField = LiveActivity.class.getDeclaredField("communityScreen"); screenField.setAccessible(true);
                    CommunityScreen screen = (CommunityScreen) screenField.get(activity);
                    evidence.addProperty("cachedCommunityScreenExists", screen != null);
                    if (screen == null) return;
                    evidence.addProperty("cachedCommunityScreenAttached", screen.isAttachedToWindow());
                    evidence.addProperty("cachedCommunityScreenShown", screen.isShown());
                    evidence.addProperty("cachedCommunityScreenInContentTree", root.findViewWithTag("community-screen") == screen);
                    JsonObject flags = new JsonObject();
                    for (String field : new String[]{"visible", "loaded", "released", "expired", "detailMode", "section"}) {
                        Field declared = CommunityScreen.class.getDeclaredField(field); declared.setAccessible(true);
                        Object actual = declared.get(screen);
                        if (actual instanceof Boolean) flags.addProperty(field, (Boolean) actual);
                        else if (actual instanceof Number) flags.addProperty(field, (Number) actual);
                    }
                    evidence.add("communityFlags", flags);
                    Field stateField = CommunityScreen.class.getDeclaredField("state"); stateField.setAccessible(true);
                    CommunityState state = (CommunityState) stateField.get(screen);
                    evidence.add("communityState", json("loading", state.loading, "loadingMore", state.loadingMore,
                            "category", state.category, "view", state.view, "error", state.error, "profileError", state.profileError,
                            "hasMore", state.hasMore, "nextBeforeId", state.nextBeforeId, "mePresent", state.me != null));
                    JsonArray rows = new JsonArray(); for (JsonObject post : state.posts) rows.add(post);
                    evidence.add("communityRows", diagnosticRows(rows));
                    JsonArray cachedViews = new JsonArray(); collectDiagnosticViews(screen, cachedViews);
                    evidence.add("cachedCommunityVisibleViews", cachedViews);
                } catch (ReflectiveOperationException | RuntimeException failure) {
                    evidence.addProperty("stateInspectionFailureType", failure.getClass().getSimpleName());
                }
            });
        } catch (RuntimeException | AssertionError failure) { evidence.addProperty("activityInspectionFailureType", failure.getClass().getSimpleName()); }
        try { capture("community-live-timeout-" + target.replaceAll("[^A-Za-z0-9_-]", "-") + (dialog ? "-dialog" : "")); }
        catch (RuntimeException | AssertionError failure) { evidence.addProperty("screenshotFailureType", failure.getClass().getSimpleName()); }
        try { writeReport(); } catch (RuntimeException | AssertionError ignored) { /* Keep the original timeout as the test failure. */ }
    }
    private static JsonArray diagnosticRows(JsonArray rows) {
        JsonArray safe = new JsonArray();
        for (JsonElement item : rows) {
            if (!item.isJsonObject()) { safe.add(json("object", false)); continue; }
            JsonObject post = item.getAsJsonObject(), row = new JsonObject();
            for (String field : new String[]{"id", "category"}) if (post.has(field)) row.add(field, post.get(field).deepCopy());
            JsonObject author = post.has("author") && post.get("author").isJsonObject() ? post.getAsJsonObject("author") : null;
            row.addProperty("authorPresent", author != null);
            if (author != null) {
                if (author.has("id")) row.add("authorPublicId", author.get("id").deepCopy());
                if (author.has("anonymous")) row.add("anonymous", author.get("anonymous").deepCopy());
                row.addProperty("authorDisplayNamePresent", author.has("nickname") && !str(author, "nickname").isBlank());
            }
            safe.add(row);
        }
        return safe;
    }
    private static void collectDiagnosticViews(View root, JsonArray rows) {
        if (root == null || rows.size() >= 180) return;
        if (root.isShown() && (root.getTag() != null || root instanceof TextView && !(root instanceof EditText))) {
            JsonObject view = json("class", root.getClass().getSimpleName(), "tag", root.getTag() == null ? null : root.getTag().toString(),
                    "attached", root.isAttachedToWindow(), "enabled", root.isEnabled());
            if (root instanceof TextView && !(root instanceof EditText)) {
                String text = ((TextView) root).getText().toString();
                view.addProperty("text", text.length() <= 240 ? text : text.substring(0, 240));
            }
            rows.add(view);
        }
        if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++)
            collectDiagnosticViews(((ViewGroup) root).getChildAt(i), rows);
    }
    private void tap(String value, boolean dialog, boolean scroll) {
        awaitTag(value, dialog);
        androidx.test.espresso.ViewInteraction control = onView(tag(value));
        if (dialog) control = control.inRoot(isDialog());
        if (scroll) control.perform(scrollTo());
        control.perform(click()); InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }
    private boolean enabledTag(String value, boolean dialog) {
        AtomicBoolean enabled = new AtomicBoolean();
        androidx.test.espresso.ViewInteraction control = onView(tag(value));
        if (dialog) control = control.inRoot(isDialog());
        control.check((view, error) -> { assertNull(error); enabled.set(view.isEnabled()); });
        return enabled.get();
    }
    private void type(String tag, String text) {
        type(tag, text, true);
    }
    private void type(String tag, String text, boolean dialog) {
        androidx.test.espresso.ViewInteraction input = onView(tag(tag));
        if (dialog) input = input.inRoot(isDialog());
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
        // These are synthetic named-publication fixtures. Production UI requests never pass here.
        if ("POST".equals(method) && body != null && !body.has("anonymous")
                && path.matches("api/members/[0-9]+/community/(posts|groups/[0-9]+/posts|posts/[0-9]+/comments)")) {
            body = body.deepCopy(); body.addProperty("anonymous", false);
        }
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
        for (File file : fixturePhotos) if (file.exists() && !file.delete()) failures.add("synthetic-photo-file-cleanup");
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
    private static JsonArray ids(long... ids) { JsonArray values = new JsonArray(); for (long id : ids) values.add(id); return values; }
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
