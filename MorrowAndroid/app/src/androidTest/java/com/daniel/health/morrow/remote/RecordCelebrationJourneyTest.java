package com.daniel.health.morrow.remote;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.LiveActivity;
import com.daniel.health.morrow.LiveState;
import com.daniel.health.morrow.RecordActivity;
import com.daniel.health.morrow.ui.DesignUi.SegmentControl;
import com.daniel.health.morrow.ui.RecordCelebrationView;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;

/** Real navigation and activity-result flow, with synthetic pixels and localhost-only records.
 * Never reads a user account, calls AI, changes GPS, or connects to the application database. */
@RunWith(AndroidJUnit4.class)
public final class RecordCelebrationJourneyTest {
    private Context context;
    private ActivityScenario<LiveActivity> home;
    private MockWebServer server;
    private Fixture fixture;
    private MemoryStore store;
    private Field gatewayField;
    private HealthGateway previous;
    private SharedPreferences receipts;
    private String previousReceipts;
    private boolean hadReceipts;

    @Before public void isolateSessionAndAllRequests() throws Exception {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        receipts = context.getSharedPreferences("morrow_record_feedback_v1", Context.MODE_PRIVATE);
        hadReceipts = receipts.contains("receipts"); previousReceipts = receipts.getString("receipts", null);
        assertTrue(receipts.edit().remove("receipts").commit());
        fixture = new Fixture(); server = new MockWebServer(); server.setDispatcher(fixture); server.start();
        assertEquals("localhost", server.url("/").host());
        store = new MemoryStore(); store.replace(new SessionSnapshot("celebration-synthetic-session", 17,
                "synthetic-access", "synthetic-refresh", System.currentTimeMillis() + 3_600_000,
                System.currentTimeMillis() + 7_200_000, fixture.member()));
        HealthGateway isolated = new HealthGateway(server.url("/").toString(), true, store,
                new Handler(Looper.getMainLooper())::post);
        gatewayField = HealthGateway.class.getDeclaredField("instance"); gatewayField.setAccessible(true);
        onMain(() -> { try { previous = (HealthGateway) gatewayField.get(null); gatewayField.set(null, isolated); }
            catch (Exception failure) { throw new AssertionError(failure); } });
    }

    @After public void restoreOnlyDisposableFixtureState() throws Exception {
        if (context == null || !"com.daniel.health.morrow.e2e".equals(context.getPackageName())) return;
        if (fixture != null) fixture.release();
        onMain(() -> {
            for (Activity activity : new ArrayList<>(ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)))
                if (activity instanceof RecordActivity) activity.finish();
        });
        if (home != null) home.close();
        if (gatewayField != null) onMain(() -> { try { gatewayField.set(null, previous); }
            catch (Exception failure) { throw new AssertionError(failure); } });
        if (store != null) store.clear();
        if (receipts != null) {
            SharedPreferences.Editor restore = receipts.edit();
            if (hadReceipts) restore.putString("receipts", previousReceipts); else restore.remove("receipts");
            assertTrue(restore.commit());
        }
        if (server != null) server.shutdown();
        if (fixture != null) assertEquals("Only the explicit synthetic meal writes and local read routes are allowed", 0, fixture.unexpected.get());
    }

    @Test public void firstDailySaveWaitsForFreshProgressThenShowsOnceAcrossRendersAndRecreation() throws Exception {
        fixture.holdProgress = true; launch(); openNewManualMeal(); fillMeal("검증 식사 1", "300"); save();
        await(() -> fixture.progressStarted.getCount() == 0 && resumedHome(), "Post-save progress should be pending");
        await(() -> totalCalories() == 300, "The newly saved record must already be on the actual home screen");
        assertNoOverlay(); fixture.progressReleased.countDown();
        awaitOverlay("4일 연속 기록했어요!");
        assertEquals(1, fixture.creates.get()); assertEquals(0, fixture.updates.get());
        capture("record-celebration-first.png");
        AtomicReference<View> first = new AtomicReference<>();
        home.onActivity(activity -> {
            first.set(decor(activity).findViewWithTag("record-save-feedback"));
            decor(activity).findViewWithTag("nav-statistics").performClick();
            assertSame("A normal screen render must retain, not restart, the decor overlay", first.get(),
                    decor(activity).findViewWithTag("record-save-feedback"));
            ((RecordCelebrationView) first.get()).dismiss();
            decor(activity).findViewWithTag("nav-today").performClick();
        });
        assertNoOverlay(); home.recreate(); awaitReady(); assertNoOverlay();
        assertEquals("Recreation must never repeat the mutation", 1, fixture.creates.get());
    }

    @Test public void firstDailySaveWaitsForFreshDailyRecordEvenWhenProgressArrivesFirst() {
        fixture.holdDaily = true; launch(); openNewManualMeal(); fillMeal("검증 식사 1", "300"); save();
        await(() -> fixture.dailyStarted.getCount() == 0 && fixture.postWriteProgress.get() > 0 && resumedHome(),
                "Fresh progress may arrive while the refreshed record is pending");
        assertEquals(0, totalCalories()); assertNoOverlay(); fixture.dailyReleased.countDown();
        awaitOverlay("4일 연속 기록했어요!"); assertEquals(300, totalCalories());
        assertEquals(1, fixture.creates.get());
    }

    @Test public void additionalSaveAndExistingRecordUpdateUseCompactConfirmation() throws Exception {
        fixture.seedMeal(); launch(); openNewManualMeal(); fillMeal("검증 식사 2", "300"); save();
        awaitOverlay("기록을 저장했어요");
        capture("record-celebration-additional.png");
        home.onActivity(activity -> {
            RecordCelebrationView view = decor(activity).findViewWithTag("record-save-feedback");
            assertFalse(view.isCelebrating()); view.dismiss();
        });
        openExistingMeal("검증 식사 1"); setEditorText("calories", "450"); save();
        awaitOverlay("기록을 수정했어요");
        home.onActivity(activity -> assertFalse(((RecordCelebrationView) decor(activity)
                .findViewWithTag("record-save-feedback")).isCelebrating()));
        assertEquals(1, fixture.creates.get()); assertEquals(1, fixture.updates.get());
        assertEquals(750, totalCalories()); capture("record-celebration-updated.png");
    }

    @Test public void failedSaveStaysInEditorAndNeverShowsSuccessOrChangesHome() {
        fixture.failNextSave = true; launch(); openNewManualMeal(); fillMeal("검증 식사 1", "300"); save();
        await(() -> fixture.createAttempts.get() == 1 && editorContains("합성 저장 오류"), "A validation failure should stay visible in the editor");
        assertEquals(0, fixture.creates.get()); assertEquals(0, totalCalories()); assertNoOverlay();
        onMain(() -> {
            RecordActivity editor = currentEditor(); assertNotNull(editor);
            assertNull(decor(editor).findViewWithTag("record-save-feedback"));
        });
    }

    @Test public void malformedSuccessRefreshesRecordsWithoutAnyCelebration() {
        fixture.malformedNextSave = true; launch(); openNewManualMeal(); fillMeal("검증 식사 1", "300"); save();
        await(() -> resumedHome() && totalCalories() == 300 && !loading(), "The caller should reconcile the stored record after an uncertain response");
        assertEquals(1, fixture.creates.get()); assertNoOverlay();
        home.onActivity(activity -> {
            assertEquals("Uncertainty must return to the unified home, never claim a celebration", 0, state(activity).tab);
            assertEquals(fixture.today, state(activity).selected);
            assertNotNull(decor(activity).findViewWithTag("home-records-page"));
            assertNotNull("The reconciled meal must be visible in the home record list", decor(activity).findViewWithTag("meal-record-801"));
            assertFalse(state(activity).recordSaved);
        });
    }

    private void launch() { home = ActivityScenario.launch(new Intent(context, LiveActivity.class)); awaitReady(); assertNoOverlay(); }
    private void awaitReady() { await(() -> !loading() && hasMember(), "Synthetic home reads should complete"); }
    private boolean loading() { AtomicReference<Boolean> result = new AtomicReference<>(true); home.onActivity(a -> result.set(state(a).loading)); return result.get(); }
    private boolean hasMember() { AtomicReference<Boolean> result = new AtomicReference<>(false); home.onActivity(a -> result.set(state(a).member != null)); return result.get(); }
    private int totalCalories() {
        AtomicInteger result = new AtomicInteger(); home.onActivity(a -> {
            JsonObject day = state(a).todayRecord;
            if (day != null && day.has("nutritionSummary")) result.set(day.getAsJsonObject("nutritionSummary").get("totalCalories").getAsInt());
        }); return result.get();
    }
    private boolean resumedHome() {
        AtomicReference<Boolean> result = new AtomicReference<>(false);
        onMain(() -> { for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED))
            if (activity instanceof LiveActivity) result.set(true); }); return result.get();
    }
    private void openNewManualMeal() {
        home.onActivity(activity -> {
            View button = byDescription(decor(activity), "식사 기록", false); assertNotNull(button); assertTrue(button.performClick());
        });
        await(() -> editorPresent(), "The production home launcher should open RecordActivity");
        onMain(() -> {
            RecordActivity editor = currentEditor(); assertNotNull(editor);
            SegmentControl modes = decor(editor).findViewWithTag("record-entry-mode"); assertNotNull(modes);
            assertTrue(modes.getChildAt(2).performClick());
        });
    }
    private void openExistingMeal(String name) {
        home.onActivity(activity -> {
            View row = byDescription(decor(activity), name + ",", true); assertNotNull(row); assertTrue(row.performClick());
        }); await(() -> editorPresent(), "A saved meal row should reopen the actual editor");
    }
    private boolean editorPresent() { AtomicReference<Boolean> result = new AtomicReference<>(false); onMain(() -> result.set(currentEditor() != null)); return result.get(); }
    private void fillMeal(String name, String calories) {
        setEditorText("name", name); setEditorText("amount", "120"); setEditorText("calories", calories);
        setEditorText("carbohydrate", "35"); setEditorText("protein", "20"); setEditorText("fat", "10");
    }
    private void setEditorText(String key, String value) {
        onMain(() -> { RecordActivity editor = currentEditor(); assertNotNull(editor);
            EditText input = decor(editor).findViewWithTag("record-input-" + key); assertNotNull(input); input.setText(value); });
    }
    private void save() { onView(withTagValue(is("record-save"))).perform(scrollTo(), click()); }
    private boolean editorContains(String text) {
        AtomicReference<Boolean> result = new AtomicReference<>(false); onMain(() -> {
            RecordActivity editor = currentEditor(); if (editor != null) result.set(allText(decor(editor)).contains(text));
        }); return result.get();
    }
    private void awaitOverlay(String expected) {
        await(() -> {
            AtomicReference<Boolean> found = new AtomicReference<>(false); home.onActivity(activity -> {
                TextView title = decor(activity).findViewWithTag("record-feedback-title");
                found.set(title != null && expected.contentEquals(title.getText()));
            }); return found.get();
        }, "Expected one visible confirmation: " + expected);
    }
    private void assertNoOverlay() { home.onActivity(activity -> assertNull(decor(activity).findViewWithTag("record-save-feedback"))); }
    private void capture(String name) throws Exception {
        await(() -> {
            AtomicReference<Boolean> visible = new AtomicReference<>(false);
            home.onActivity(activity -> { View card = decor(activity).findViewWithTag("record-save-feedback"); visible.set(card != null && card.getAlpha() >= .95f); });
            return visible.get();
        }, "The synthetic confirmation should be fully visible before capturing pixels");
        AtomicReference<Bitmap> image = new AtomicReference<>();
        home.onActivity(activity -> {
            View decor = decor(activity); Bitmap bitmap = Bitmap.createBitmap(decor.getWidth(), decor.getHeight(), Bitmap.Config.ARGB_8888);
            decor.draw(new Canvas(bitmap)); image.set(bitmap);
        });
        try (FileOutputStream output = new FileOutputStream(new File(context.getCacheDir(), name))) { assertTrue(image.get().compress(Bitmap.CompressFormat.PNG, 100, output)); }
        finally { image.get().recycle(); }
    }
    private static LiveState state(LiveActivity activity) {
        try { Field field = LiveActivity.class.getDeclaredField("state"); field.setAccessible(true); return (LiveState) field.get(activity); }
        catch (Exception failure) { throw new AssertionError(failure); }
    }
    private static RecordActivity currentEditor() { for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED))
        if (activity instanceof RecordActivity) return (RecordActivity) activity; return null; }
    private static View decor(Activity activity) { return activity.getWindow().getDecorView(); }
    private static View byDescription(View view, String expected, boolean prefix) {
        CharSequence label = view.getContentDescription();
        if (label != null && (prefix ? label.toString().startsWith(expected) : expected.contentEquals(label))) return view;
        if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++) {
            View found = byDescription(((ViewGroup) view).getChildAt(index), expected, prefix); if (found != null) return found;
        } return null;
    }
    private static String allText(View view) {
        StringBuilder result = new StringBuilder(view instanceof TextView ? ((TextView) view).getText().toString() : "");
        if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++) result.append('\n').append(allText(((ViewGroup) view).getChildAt(index)));
        return result.toString();
    }
    private static void await(BooleanSupplier condition, String message) {
        long deadline = SystemClock.uptimeMillis() + 10_000;
        while (!condition.getAsBoolean() && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(20);
        assertTrue(message, condition.getAsBoolean());
    }
    private static void onMain(Runnable action) { InstrumentationRegistry.getInstrumentation().runOnMainSync(action); }

    private static final class MemoryStore implements SessionStore {
        private SessionSnapshot value;
        public synchronized SessionSnapshot current() { return value; }
        public synchronized void replace(SessionSnapshot next) { value = next; }
        public synchronized boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next) {
            if (value == null || !value.sameTokens(expected)) return false; value = next; return true;
        }
        public synchronized boolean clearIfCurrent(SessionSnapshot expected) {
            if (value == null || !value.sameTokens(expected)) return false; value = null; return true;
        }
        public synchronized SessionSnapshot clear() { SessionSnapshot old = value; value = null; return old; }
    }

    private static final class Fixture extends Dispatcher {
        final LocalDate today = LocalDate.now(ZoneId.of("Asia/Seoul"));
        final List<JsonObject> meals = new ArrayList<>();
        final AtomicInteger createAttempts = new AtomicInteger(), creates = new AtomicInteger(), updates = new AtomicInteger(), unexpected = new AtomicInteger();
        final AtomicInteger postWriteProgress = new AtomicInteger();
        final CountDownLatch progressStarted = new CountDownLatch(1), progressReleased = new CountDownLatch(1);
        final CountDownLatch dailyStarted = new CountDownLatch(1), dailyReleased = new CountDownLatch(1);
        volatile boolean holdProgress, holdDaily, failNextSave, malformedNextSave;
        @Override public MockResponse dispatch(RecordedRequest request) {
            String path = request.getRequestUrl().encodedPath(), method = request.getMethod();
            if ("GET".equals(method)) {
                if (path.equals("/api/members/17")) return json(member());
                if (path.equals("/api/members/17/daily-records")) {
                    if (creates.get() > 0 && holdDaily) gate(dailyStarted, dailyReleased);
                    return json(daily(request.getRequestUrl().queryParameter("date")));
                }
                if (path.equals("/api/members/17/gamification/progress")) {
                    if (creates.get() > 0) { postWriteProgress.incrementAndGet(); if (holdProgress) gate(progressStarted, progressReleased); }
                    JsonObject value = new JsonObject(); boolean active = mealCount() > 0;
                    value.addProperty("currentStreak", active ? 4 : 3); value.addProperty("longestStreak", 9);
                    value.addProperty("lastActiveDate", (active ? today : today.minusDays(1)).toString());
                    value.addProperty("level", 4); value.addProperty("currentXp", 20); value.addProperty("xpForNextLevel", 400);
                    return json(value);
                }
                if (path.equals("/api/members/17/records/calendar")) {
                    JsonObject value = new JsonObject(); JsonArray days = new JsonArray();
                    if (mealCount() > 0) { JsonObject day = new JsonObject(); day.addProperty("date", today.toString());
                        day.addProperty("hasFood", true); day.addProperty("hasExercise", false); day.addProperty("hasWeight", false); days.add(day); }
                    value.add("days", days); return json(value);
                }
                if (path.equals("/api/members/17/workout-plans")) {
                    JsonObject value = new JsonObject(); value.addProperty("date", today.toString()); value.add("plans", new JsonArray()); return json(value);
                }
                if (path.equals("/api/members/17/daily-missions/today/collection")) return json(missions());
                if (path.equals("/api/members/17/statistics") || path.equals("/api/members/17/health-summary")) return json(new JsonObject());
            }
            if (path.equals("/api/members/17/foods") && "POST".equals(method)) {
                createAttempts.incrementAndGet();
                if (failNextSave) { failNextSave = false; return new MockResponse().setResponseCode(422).setHeader("Content-Type", "application/json")
                        .setBody("{\"message\":\"합성 저장 오류\"}"); }
                JsonObject body = JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject();
                boolean first = mealCount() == 0; JsonObject stored = body.deepCopy(); stored.addProperty("id", 801 + mealCount());
                synchronized (meals) { meals.add(stored.deepCopy()); } creates.incrementAndGet();
                JsonObject response = stored.deepCopy(); response.add("recordFeedback", feedback(first ? "FIRST_DAILY" : "SAVED"));
                if (malformedNextSave) { malformedNextSave = false; response.addProperty("date", today.minusDays(1).toString()); }
                return json(response).setResponseCode(201);
            }
            if (path.startsWith("/api/members/17/foods/") && "PUT".equals(method)) {
                JsonObject body = JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject();
                long id = Long.parseLong(path.substring(path.lastIndexOf('/') + 1)); body.addProperty("id", id);
                synchronized (meals) { for (int index = 0; index < meals.size(); index++)
                    if (meals.get(index).get("id").getAsLong() == id) { meals.set(index, body.deepCopy()); break; } }
                updates.incrementAndGet(); body.add("recordFeedback", feedback("UPDATED")); return json(body);
            }
            unexpected.incrementAndGet(); return new MockResponse().setResponseCode(400).setBody("{}");
        }
        JsonObject member() {
            JsonObject value = new JsonObject(); value.addProperty("id", 17); value.addProperty("name", "검증 계정");
            value.addProperty("profileCompleted", true); value.addProperty("dailyCalorieGoal", 2000);
            value.addProperty("goalWeight", 65); value.addProperty("currentWeight", 70); return value;
        }
        void seedMeal() {
            JsonObject value = new JsonObject(); value.addProperty("id", 800); value.addProperty("date", today.toString());
            value.addProperty("foodName", "검증 식사 1"); value.addProperty("mealType", "BREAKFAST");
            value.addProperty("amount", 120); value.addProperty("calories", 300); value.addProperty("carbohydrate", 35);
            value.addProperty("protein", 20); value.addProperty("fat", 10); synchronized (meals) { meals.add(value); }
        }
        int mealCount() { synchronized (meals) { return meals.size(); } }
        JsonObject daily(String date) {
            JsonObject value = new JsonObject(); value.addProperty("date", date); JsonArray foods = new JsonArray();
            int calories = 0; double carbohydrate = 0, protein = 0, fat = 0;
            synchronized (meals) { for (JsonObject meal : meals) if (date.equals(meal.get("date").getAsString())) {
                foods.add(meal.deepCopy()); calories += meal.get("calories").getAsInt();
                carbohydrate += meal.get("carbohydrate").getAsDouble(); protein += meal.get("protein").getAsDouble(); fat += meal.get("fat").getAsDouble();
            } }
            value.add("foods", foods); value.add("exercises", new JsonArray()); value.add("weight", JsonNull.INSTANCE);
            JsonObject nutrition = new JsonObject(); nutrition.addProperty("totalCalories", calories); nutrition.addProperty("carbohydrate", carbohydrate);
            nutrition.addProperty("protein", protein); nutrition.addProperty("fat", fat); value.add("nutritionSummary", nutrition);
            JsonObject exercise = new JsonObject(); exercise.addProperty("totalDuration", 0); exercise.addProperty("totalCaloriesBurned", 0);
            value.add("exerciseSummary", exercise); return value;
        }
        JsonObject feedback(String kind) {
            JsonObject value = new JsonObject(); value.addProperty("eventKey", "record-day:" + today); value.addProperty("kind", kind);
            value.addProperty("recordDate", today.toString()); value.addProperty("today", today.toString());
            value.addProperty("currentStreak", 4); value.addProperty("firstEver", false); return value;
        }
        JsonObject missions() {
            JsonObject value = new JsonObject(); value.addProperty("id", 31); value.addProperty("missionDate", today.toString());
            value.addProperty("status", "ACTIVE"); value.addProperty("completedCount", 0); value.addProperty("totalCount", 3);
            value.addProperty("basicCount", 1); value.addProperty("personalCount", 2); value.addProperty("dailyRewardXp", 10);
            value.addProperty("dailyRewardAwarded", false); value.addProperty("generationSource", "POLICY"); JsonArray items = new JsonArray();
            for (int index = 0; index < 3; index++) {
                JsonObject item = new JsonObject(); item.addProperty("id", 101 + index); item.addProperty("kind", index == 0 ? "BASIC" : "PERSONAL");
                item.addProperty("category", "ACTIVITY"); item.addProperty("actionCode", "SYNTHETIC_" + index); item.addProperty("targetValue", 10);
                item.addProperty("targetUnit", "분"); item.addProperty("title", "가볍게 걷기 " + index); item.addProperty("description", "합성 검사 미션입니다.");
                item.addProperty("reason", ""); item.addProperty("status", "ACTIVE"); item.add("completedAt", JsonNull.INSTANCE); items.add(item);
            } value.add("items", items); return value;
        }
        void release() { dailyReleased.countDown(); progressReleased.countDown(); }
        private static void gate(CountDownLatch started, CountDownLatch released) {
            started.countDown(); try { released.await(15, TimeUnit.SECONDS); } catch (InterruptedException cancelled) { Thread.currentThread().interrupt(); }
        }
        private static MockResponse json(JsonObject value) { return new MockResponse().setHeader("Content-Type", "application/json").setBody(value.toString()); }
    }
}
