package com.daniel.health.morrow.remote;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;
import android.widget.EditText;
import android.widget.TextView;
import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.PhotoMealActivity;
import com.daniel.health.morrow.RecordActivity;
import com.daniel.health.morrow.data.RecordSaveEvent;
import com.daniel.health.morrow.ui.DesignUi.SegmentControl;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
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

/** Fixed-date editor routes with an in-memory session and loopback-only synthetic writes. */
@RunWith(AndroidJUnit4.class)
public final class FixedRecordDateJourneyTest {
    private static final String DATE = "2026-10-02";
    private Context context;
    private MockWebServer server;
    private ActivityScenario<RecordActivity> editor;
    private ActivityScenario<PhotoMealActivity> photo;
    private Field instance;
    private HealthGateway previous;
    private MemoryStore store;
    private final List<JsonObject> submitted = new CopyOnWriteArrayList<>();
    private final List<String> writePaths = new CopyOnWriteArrayList<>();
    private final List<String> weightReadDates = new CopyOnWriteArrayList<>();
    private final AtomicInteger unexpected = new AtomicInteger();

    @Before public void isolateAllReadsAndWrites() throws Exception {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        assertFalse(BuildConfig.MAPS_CONFIGURED); assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
        server = new MockWebServer();
        server.setDispatcher(new Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest request) {
                String path = request.getRequestUrl().encodedPath(), method = request.getMethod();
                if ("GET".equals(method) && path.equals("/api/members/17/daily-records")) {
                    String date = request.getRequestUrl().queryParameter("date"); weightReadDates.add(date);
                    return json(200, "{\"date\":\"" + date + "\"}");
                }
                if ("GET".equals(method) && path.equals("/api/members/17/weights/latest")) {
                    String date = request.getRequestUrl().queryParameter("beforeDate"); weightReadDates.add(date);
                    return json(200, "{\"id\":88,\"date\":\"" + LocalDate.parse(date).minusDays(1) + "\",\"weight\":63.2}");
                }
                if ("GET".equals(method) && path.equals("/api/foods/7"))
                    return json(200, "{\"id\":7,\"name\":\"추천 검증 음식\",\"baseUnit\":\"g\",\"baseAmount\":100,\"servingWeight\":210,\"calories\":200,\"carbohydrate\":30,\"protein\":5,\"fat\":2,\"nutritionComplete\":true}");
                if (("POST".equals(method) || "PUT".equals(method))
                        && path.matches("/api/members/17/(foods|exercises|weights)(/81|/from-master)?")) {
                    JsonObject body = JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject();
                    submitted.add(body.deepCopy()); writePaths.add(method + " " + path);
                    JsonObject result = body.deepCopy(); result.addProperty("id", "PUT".equals(method) ? 81 : 901);
                    if (path.contains("/foods")) result.addProperty("foodName", "검증 음식");
                    if (path.contains("/exercises")) result.addProperty("exerciseName", "검증 운동");
                    return json("POST".equals(method) ? 201 : 200, result.toString());
                }
                unexpected.incrementAndGet(); return json(400, "{}");
            }
        });
        server.start(); assertEquals("localhost", server.url("/").host());
        store = new MemoryStore(); JsonObject member = new JsonObject();
        member.addProperty("id", 17); member.addProperty("profileCompleted", true); member.addProperty("dailyCalorieGoal", 2000);
        store.replace(new SessionSnapshot("fixed-date-fixture", 17, "synthetic-access", "synthetic-refresh",
                System.currentTimeMillis() + 3600000, System.currentTimeMillis() + 7200000, member));
        HealthGateway fixture = new HealthGateway(server.url("/").toString(), true, store, new Handler(Looper.getMainLooper())::post);
        instance = HealthGateway.class.getDeclaredField("instance"); instance.setAccessible(true);
        main(() -> { try { previous = (HealthGateway) instance.get(null); instance.set(null, fixture); }
            catch (Exception failure) { throw new AssertionError(failure); } });
    }

    @After public void discardOnlySyntheticSession() throws Exception {
        try {
            if (editor != null) editor.close(); if (photo != null) photo.close();
            if (instance != null) main(() -> { try { instance.set(null, previous); }
                catch (Exception failure) { throw new AssertionError(failure); } });
            if (store != null) store.clear();
            assertEquals("Only the enumerated loopback endpoints may be used", 0, unexpected.get());
        } finally { if (server != null) server.shutdown(); }
    }

    @Test public void historicalFoodDateSurvivesEntryModeChangesRotationAndConfirmedSave() {
        launch("FOOD", DATE, null); assertDate(DATE);
        capture("fixed-record-date-food.png");
        mode(1); assertDate(DATE);
        editor.onActivity(activity -> assertNull(activity.getWindow().getDecorView().findViewWithTag("photo-date-context")));
        mode(2); fillManualFood(); editor.recreate(); assertDate(DATE);
        saveAndAssert("FOOD", DATE);
        assertEquals("POST /api/members/17/foods", writePaths.get(0));
    }

    @Test public void historicalExerciseDateSurvivesRotationAndManualSave() {
        launch("EXERCISE", DATE, null); mode(1);
        text("name", "검증 스트레칭"); text("duration", "15"); text("calories", "40");
        editor.recreate(); assertDate(DATE); saveAndAssert("EXERCISE", DATE);
        assertEquals("POST /api/members/17/exercises", writePaths.get(0));
        assertEquals(15, submitted.get(0).get("duration").getAsInt());
    }

    @Test public void historicalWeightReadsAndSaveUseTheSameFixedDateAfterRotation() {
        launch("WEIGHT", DATE, null); await(this::weightLoaded, "Historical weight seed should load");
        assertDate(DATE); editor.recreate(); await(this::weightLoaded, "Historical seed must remain available");
        assertDate(DATE); assertFalse(weightReadDates.isEmpty());
        for (String readDate : weightReadDates) assertEquals(DATE, readDate);
        saveAndAssert("WEIGHT", DATE);
        assertEquals("POST /api/members/17/weights", writePaths.get(0));
        assertEquals(63.2, submitted.get(0).get("weight").getAsDouble(), .0001);
    }

    @Test public void savedRecordDateIsAuthoritativeForFoodExerciseAndWeightEvenWithConflictingLaunchDate() {
        for (String type : new String[]{"FOOD", "EXERCISE", "WEIGHT"}) {
            JsonObject existing = existing(type); launch(type, "2026-10-01", existing);
            if (type.equals("WEIGHT")) await(this::weightLoaded, "Existing weight seed should load");
            assertDate(DATE); editor.recreate(); assertDate(DATE);
            if (type.equals("WEIGHT")) await(this::weightLoaded, "Existing weight seed should survive recreation");
            saveAndAssert(type, DATE);
            editor.close(); editor = null;
        }
        assertEquals(3, submitted.size());
        assertEquals("PUT /api/members/17/foods/81", writePaths.get(0));
        assertEquals("PUT /api/members/17/exercises/81", writePaths.get(1));
        assertEquals("PUT /api/members/17/weights/81", writePaths.get(2));
        for (String readDate : weightReadDates) assertEquals("Weight lookups must use the saved record's actual date", DATE, readDate);
    }

    @Test public void coachSuggestedFoodKeepsItsLaunchDateWhileResolvingAndSavingTheCatalogFood() {
        Intent intent = entry("FOOD", DATE).putExtra("suggestedFoodMasterId", 7L)
                .putExtra("suggestedAmount", 120d).putExtra("suggestedUnit", "g").putExtra("mealType", "DINNER");
        editor = ActivityScenario.launchActivityForResult(intent);
        await(() -> hasTag("record-input-amount"), "Suggested food must resolve using the synthetic catalog");
        assertDate(DATE); mode(1); mode(0); editor.recreate(); assertDate(DATE);
        saveAndAssert("FOOD", DATE);
        assertEquals("POST /api/members/17/foods/from-master", writePaths.get(0));
        assertEquals("DINNER", submitted.get(0).get("mealType").getAsString());
        assertEquals(7, submitted.get(0).get("foodMasterId").getAsInt());
        assertEquals(120, submitted.get(0).get("amount").getAsInt());
    }

    @Test public void standalonePhotoRetainsOnlyANoninteractiveDateCaptionAfterRotation() {
        photo = ActivityScenario.launch(new Intent(context, PhotoMealActivity.class).putExtra("date", DATE).putExtra("mealType", "LUNCH"));
        photo.onActivity(activity -> assertCaption(activity, "photo-date-context", DATE));
        photo.recreate(); photo.onActivity(activity -> assertCaption(activity, "photo-date-context", DATE));
        assertEquals("Opening the compatibility photo entry cannot read or write health records", 0, server.getRequestCount());
    }

    private Intent entry(String type, String date) { return new Intent(context, RecordActivity.class).putExtra("type", type).putExtra("date", date); }
    private void launch(String type, String date, JsonObject record) {
        Intent intent = entry(type, date); if (record != null) intent.putExtra("record", record.toString());
        editor = ActivityScenario.launchActivityForResult(intent);
    }
    private void assertDate(String expected) { editor.onActivity(activity -> assertCaption(activity, "record-date-context", expected)); }
    private static void assertCaption(Activity activity, String tag, String expected) {
        View root = activity.getWindow().getDecorView(); TextView caption = root.findViewWithTag(tag);
        assertNotNull("A fixed-date caption prevents an unnoticed historical write", caption);
        assertTrue(caption.isShown()); assertTrue(caption.getText().toString().contains(expected));
        assertFalse(caption.isClickable()); assertFalse(caption.isLongClickable()); assertFalse(caption.isFocusable());
        assertFalse("The caption must never open a date chooser", caption.performClick());
        assertNull(root.findViewWithTag("record-date")); assertNull(root.findViewWithTag("photo-date"));
        assertNull(root.findViewWithTag("record-calendar-confirm"));
    }
    private void mode(int position) { editor.onActivity(activity -> {
        SegmentControl modes = activity.getWindow().getDecorView().findViewWithTag("record-entry-mode");
        assertNotNull(modes); assertTrue(modes.getChildAt(position).performClick());
    }); }
    private void fillManualFood() {
        text("name", "검증 음식"); text("amount", "140"); text("calories", "280");
        text("carbohydrate", "30"); text("protein", "20"); text("fat", "8");
    }
    private void text(String key, String value) { editor.onActivity(activity -> {
        EditText field = activity.getWindow().getDecorView().findViewWithTag("record-input-" + key);
        assertNotNull(field); field.setText(value);
    }); }
    private boolean hasTag(String tag) {
        AtomicBoolean result = new AtomicBoolean(); editor.onActivity(activity -> result.set(activity.getWindow().getDecorView().findViewWithTag(tag) != null)); return result.get();
    }
    private boolean weightLoaded() {
        AtomicBoolean ready = new AtomicBoolean(); editor.onActivity(activity -> {
            View scale = activity.getWindow().getDecorView().findViewWithTag("weight-scale-card");
            View save = activity.getWindow().getDecorView().findViewWithTag("record-save");
            ready.set(scale != null && scale.isEnabled() && save != null && save.isEnabled());
        }); return ready.get();
    }
    private void saveAndAssert(String type, String date) {
        int previousWrites = submitted.size(); onView(withTagValue(is((Object) "record-save"))).perform(scrollTo(), click());
        await(() -> editor.getState() == Lifecycle.State.DESTROYED, "A confirmed synthetic save should close the editor");
        assertEquals(previousWrites + 1, submitted.size()); assertEquals(date, submitted.get(previousWrites).get("date").getAsString());
        assertEquals(Activity.RESULT_OK, editor.getResult().getResultCode());
        Intent result = editor.getResult().getResultData(); assertNotNull(result);
        assertFalse(result.getBooleanExtra("recordSaveUncertain", false));
        RecordSaveEvent event = RecordSaveEvent.fromJson(result.getStringExtra(RecordSaveEvent.RESULT_EXTRA));
        assertNotNull(event); assertEquals(type, event.recordType); assertEquals(LocalDate.parse(date), event.recordDate);
    }
    private void capture(String name) { editor.onActivity(activity -> {
        View root = activity.getWindow().getDecorView(); Bitmap pixels = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
        File directory = context.getExternalFilesDir(null); assertNotNull(directory);
        try (FileOutputStream output = new FileOutputStream(new File(directory, name))) {
            root.draw(new Canvas(pixels)); assertTrue(pixels.compress(Bitmap.CompressFormat.PNG, 100, output));
        } catch (Exception failure) { throw new AssertionError(failure); } finally { pixels.recycle(); }
    }); }
    private static JsonObject existing(String type) {
        JsonObject record = new JsonObject(); record.addProperty("id", 81); record.addProperty("date", DATE);
        record.addProperty("foodName", "기존 검증 음식"); record.addProperty("exerciseName", "기존 검증 운동");
        record.addProperty("mealType", "LUNCH"); record.addProperty("amount", 120); record.addProperty("weight", 62);
        record.addProperty("duration", 15); record.addProperty("caloriesBurned", 40); record.addProperty("calories", 280);
        record.addProperty("carbohydrate", 30); record.addProperty("protein", 20); record.addProperty("fat", 8); return record;
    }
    private static void await(BooleanSupplier ready, String message) {
        long deadline = SystemClock.uptimeMillis() + 8000;
        do { if (ready.getAsBoolean()) return; SystemClock.sleep(30); } while (SystemClock.uptimeMillis() < deadline);
        fail(message);
    }
    private static void main(Runnable task) { InstrumentationRegistry.getInstrumentation().runOnMainSync(task); }
    private static MockResponse json(int status, String body) { return new MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(body); }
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
        public synchronized SessionSnapshot clear() { SessionSnapshot previous = value; value = null; return previous; }
        public boolean lastClearWasPersistent() { return true; }
    }
}
