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
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleCallback;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.RecordActivity;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.net.InetAddress;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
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
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.junit.Assert.*;

/**
 * Actual exercise/weight activities, result delivery and HTTP parsing against an in-process,
 * ephemeral IPv4 loopback server. All values, identities and credentials are synthetic. Never
 * contacts a user server or reads/writes persistent sessions, real records, or device settings.
 */
@RunWith(AndroidJUnit4.class)
public final class ExerciseWeightRecoveryJourneyTest {
    private static final String EXERCISE_NAME = "러닝 · 검사 자료";
    private static final String WEIGHT_REQUIRED_MESSAGE = "체중 기록이 없어 계산할 수 없어요. 체중을 기록해주세요.";
    private static final String ORDINARY_ERROR_MESSAGE = "검사 자료의 운동 항목을 확인해주세요.";
    private static final long MASTER_ID = 7;
    private final LocalDate exerciseDay = LocalDate.now().minusDays(14);
    private final AtomicInteger estimates = new AtomicInteger();
    private final AtomicInteger weightWrites = new AtomicInteger();
    private final AtomicInteger dailyReads = new AtomicInteger();
    private final AtomicInteger latestReads = new AtomicInteger();
    private final AtomicReference<JsonObject> savedWeight = new AtomicReference<>();
    private final AtomicReference<String> contractFailure = new AtomicReference<>();
    private final List<RecordActivity> fixtureActivities = new ArrayList<>();
    private volatile ResponseMode responseMode = ResponseMode.WEIGHT_REQUIRED;
    private MockWebServer server;
    private MemoryStore store;
    private ActivityScenario<RecordActivity> scenario;
    private ActivityLifecycleCallback activityTracker;
    private Field gatewayField;
    private HealthGateway previousGateway;
    private boolean gatewayInstalled;
    private Context target;

    private enum ResponseMode { WEIGHT_REQUIRED, NEXT_RECORD, ORDINARY_422 }

    @Before public void installOnlyDisposableLoopbackGateway() throws Exception {
        target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        // Fail before creating a server/session or launching anything outside the e2e application.
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        server = new MockWebServer();
        server.setDispatcher(new FixtureDispatcher());
        server.start(InetAddress.getByName("127.0.0.1"), 0);
        String loopback = server.url("/").newBuilder().host("127.0.0.1").build().toString();
        assertEquals("127.0.0.1", server.url("/").newBuilder().host("127.0.0.1").build().host());
        store = new MemoryStore();
        JsonObject member = new JsonObject();
        member.addProperty("id", 17);
        long now = System.currentTimeMillis();
        store.replace(new SessionSnapshot("weight-recovery-memory-only", 17,
                "synthetic-loopback-access", "synthetic-loopback-refresh",
                now + 3600000, now + 7200000, member));
        Handler main = new Handler(Looper.getMainLooper());
        HealthGateway fixture = new HealthGateway(loopback, true, store, main::post);
        gatewayField = HealthGateway.class.getDeclaredField("instance");
        gatewayField.setAccessible(true);
        onMain(() -> {
            try {
                previousGateway = (HealthGateway) gatewayField.get(null);
                gatewayField.set(null, fixture);
                gatewayInstalled = true;
            } catch (IllegalAccessException failure) { throw new AssertionError(failure); }
            activityTracker = (activity, stage) -> {
                if (!(activity instanceof RecordActivity)) return;
                Intent intent = activity.getIntent();
                if (!exerciseDay.toString().equals(intent.getStringExtra("date"))) return;
                String kind = intent.getStringExtra("type");
                if (("EXERCISE".equals(kind) || "WEIGHT".equals(kind))
                        && !fixtureActivities.contains(activity)) fixtureActivities.add((RecordActivity) activity);
            };
            ActivityLifecycleMonitorRegistry.getInstance().addLifecycleCallback(activityTracker);
        });
    }

    @After public void closeActivitiesRestoreGatewayAndDiscardFixture() throws Exception {
        try {
            onMain(() -> {
                // Only close activities belonging to this fixture, including an unfinished child.
                for (int index = fixtureActivities.size() - 1; index >= 0; index--) {
                    Activity activity = fixtureActivities.get(index);
                    if (!activity.isFinishing() && !activity.isDestroyed()) activity.finish();
                }
            });
            if (scenario != null) scenario.close();
        } finally {
            try {
                onMain(() -> {
                    if (activityTracker != null)
                        ActivityLifecycleMonitorRegistry.getInstance().removeLifecycleCallback(activityTracker);
                    if (gatewayInstalled) {
                        try { gatewayField.set(null, previousGateway); }
                        catch (IllegalAccessException failure) { throw new AssertionError(failure); }
                    }
                    fixtureActivities.clear();
                });
            } finally {
                if (store != null) store.clear();
                if (server != null) server.shutdown();
                savedWeight.set(null);
            }
        }
    }

    @Test public void missingWeightRecoveryRecordsSameDayAndReturnsToUnchangedExerciseTime() {
        openExercise();
        awaitText("EXERCISE", "exercise-calorie-detail", WEIGHT_REQUIRED_MESSAGE);
        captureIfRequested("missing-weight.png");
        onCurrent("EXERCISE", activity -> {
            View action = root(activity).findViewWithTag("exercise-record-weight");
            assertEquals(View.VISIBLE, action.getVisibility());
            assertTrue(action.isEnabled());
            assertEquals("— kcal", text(activity, "exercise-calorie-value"));
            assertTrue(action.performClick());
        });
        await("Weight editor did not finish reading its empty synthetic history", () -> {
            RecordActivity activity = current("WEIGHT");
            return activity != null && "70.0".equals(text(activity, "weight-scale-value"))
                    && root(activity).findViewWithTag("record-save").isEnabled();
        });
        onCurrent("WEIGHT", activity -> {
            assertEquals(exerciseDay.toString(), activity.getIntent().getStringExtra("date"));
            assertEquals("체중 확인하고 저장", text(activity, "record-save"));
            assertTrue(containsText(root(activity), "70.0 kg은 시작 눈금이며 기록된 체중이 아닙니다. 실제 체중으로 조절하거나 저장 전에 확인해주세요."));
            assertTrue(root(activity).findViewWithTag("record-save").performClick());
        });
        // The 70.0 kg starting tick is explicitly confirmed as a synthetic measurement, never
        // silently persisted simply because the fixture's real weight history is empty.
        assertEquals("An unconfirmed starting tick must not be written", 0, weightWrites.get());
        onView(withId(android.R.id.button1)).inRoot(isDialog())
                .check(matches(withText("이 체중으로 저장"))).perform(scrollTo(), click());
        awaitText("EXERCISE", "exercise-calorie-value", "312 kcal");
        onCurrent("EXERCISE", activity -> {
            assertEquals(exerciseDay.toString(), activity.getIntent().getStringExtra("date"));
            assertEquals("30", ((EditText) root(activity).findViewWithTag("record-input-duration")).getText().toString());
            assertEquals("러닝", ((EditText) root(activity).findViewWithTag("record-input-query")).getText().toString());
            assertTrue(containsText(root(activity), EXERCISE_NAME));
            assertEquals(View.GONE, root(activity).findViewWithTag("exercise-record-weight").getVisibility());
            assertTrue(root(activity).findViewWithTag("record-save").isEnabled());
            assertTrue(text(activity, "exercise-calorie-detail").contains(displayDate(exerciseDay) + " 체중 70 kg 기준"));
        });
        assertEquals(1, weightWrites.get());
        assertEquals(1, dailyReads.get());
        assertEquals(1, latestReads.get());
        assertTrue("Returning from the actual child activity must request another estimate", estimates.get() >= 2);
        assertEquals(exerciseDay.toString(), savedWeight.get().get("date").getAsString());
        assertEquals(0, new BigDecimal("70.0").compareTo(savedWeight.get().get("weight").getAsBigDecimal()));
        assertNull(contractFailure.get());
        captureIfRequested("recovered-preview.png");
    }

    @Test public void cancellingWeightEntryReturnsWithoutLosingExerciseOrWritingAWeight() {
        openExercise();
        awaitText("EXERCISE", "exercise-calorie-detail", WEIGHT_REQUIRED_MESSAGE);
        int beforeOpeningWeight = estimates.get();
        onCurrent("EXERCISE", activity -> {
            View action = root(activity).findViewWithTag("exercise-record-weight");
            assertEquals(View.VISIBLE, action.getVisibility());
            assertTrue(action.performClick());
        });
        await("Weight editor did not finish reading its empty synthetic history", () -> {
            RecordActivity activity = current("WEIGHT");
            return activity != null && "70.0".equals(text(activity, "weight-scale-value"))
                    && root(activity).findViewWithTag("record-save").isEnabled();
        });
        onCurrent("WEIGHT", activity -> {
            assertEquals(exerciseDay.toString(), activity.getIntent().getStringExtra("date"));
            assertEquals("체중 확인하고 저장", text(activity, "record-save"));
            // Leave the untouched starting tick without confirming or saving any measurement.
            assertTrue(root(activity).findViewWithTag("record-back").performClick());
        });
        await("Cancelling the child editor must request a fresh exercise preview",
                () -> estimates.get() > beforeOpeningWeight);
        awaitText("EXERCISE", "exercise-calorie-detail", WEIGHT_REQUIRED_MESSAGE);
        onCurrent("EXERCISE", activity -> {
            assertEquals(exerciseDay.toString(), activity.getIntent().getStringExtra("date"));
            assertEquals("30", ((EditText) root(activity).findViewWithTag("record-input-duration")).getText().toString());
            assertEquals("러닝", ((EditText) root(activity).findViewWithTag("record-input-query")).getText().toString());
            assertTrue(containsText(root(activity), EXERCISE_NAME));
            assertEquals("— kcal", text(activity, "exercise-calorie-value"));
            assertEquals(View.VISIBLE, root(activity).findViewWithTag("exercise-record-weight").getVisibility());
            assertTrue(root(activity).findViewWithTag("exercise-record-weight").isEnabled());
            assertTrue(root(activity).findViewWithTag("record-save").isEnabled());
        });
        assertEquals(0, weightWrites.get());
        assertNull(savedWeight.get());
        assertEquals(1, dailyReads.get());
        assertEquals(1, latestReads.get());
        assertNull(contractFailure.get());
    }

    @Test public void nextRecordEstimateDisplaysItsActualDateAndFallbackReason() {
        responseMode = ResponseMode.NEXT_RECORD;
        openExercise();
        awaitText("EXERCISE", "exercise-calorie-value", "312 kcal");
        onCurrent("EXERCISE", activity -> {
            assertEquals(displayDate(exerciseDay.plusDays(3)) + " 체중 70 kg 기준\n"
                    + "이전 기록이 없어 가장 가까운 이후 체중으로 계산했어요.", text(activity, "exercise-calorie-detail"));
            assertEquals(View.GONE, root(activity).findViewWithTag("exercise-record-weight").getVisibility());
            assertEquals("30", ((EditText) root(activity).findViewWithTag("record-input-duration")).getText().toString());
        });
        assertEquals(0, weightWrites.get());
        assertEquals(0, dailyReads.get());
        assertEquals(0, latestReads.get());
        assertNull(contractFailure.get());
        captureIfRequested("next-record.png");
    }

    @Test public void ordinary422DoesNotOfferAnUnrelatedWeightRecordingAction() {
        responseMode = ResponseMode.ORDINARY_422;
        openExercise();
        awaitText("EXERCISE", "exercise-calorie-detail", ORDINARY_ERROR_MESSAGE);
        onCurrent("EXERCISE", activity -> {
            assertEquals("— kcal", text(activity, "exercise-calorie-value"));
            assertEquals(View.GONE, root(activity).findViewWithTag("exercise-record-weight").getVisibility());
            assertTrue(root(activity).findViewWithTag("record-save").isEnabled());
        });
        assertEquals(0, weightWrites.get());
        assertNull(contractFailure.get());
    }

    private void openExercise() {
        JsonObject record = new JsonObject();
        record.addProperty("id", 41);
        record.addProperty("exerciseMasterId", MASTER_ID);
        record.addProperty("exerciseName", EXERCISE_NAME);
        record.addProperty("duration", "");
        record.addProperty("caloriesBurned", 0);
        scenario = ActivityScenario.launch(new Intent(target, RecordActivity.class)
                .putExtra("type", "EXERCISE").putExtra("date", exerciseDay.toString())
                .putExtra("record", record.toString()));
        scenario.onActivity(activity -> {
            ((EditText) root(activity).findViewWithTag("record-input-query")).setText("러닝");
            ((EditText) root(activity).findViewWithTag("record-input-duration")).setText("30");
        });
    }

    private final class FixtureDispatcher extends Dispatcher {
        @Override public MockResponse dispatch(RecordedRequest request) {
            try {
                if (!"Bearer synthetic-loopback-access".equals(request.getHeader("Authorization")))
                    return violation("Request did not use the disposable memory-only session");
                String path = request.getRequestUrl().encodedPath();
                if ("GET".equals(request.getMethod()) && "/api/exercises/search".equals(path)) {
                    if (!"러닝".equals(request.getRequestUrl().queryParameter("keyword")))
                        return violation("The recovery fixture only searches its explicitly entered exercise");
                    return new MockResponse().setResponseCode(200).addHeader("Content-Type", "application/json").setBody("[]");
                }
                if ("POST".equals(request.getMethod()) && "/api/members/17/exercises/estimate".equals(path)) {
                    estimates.incrementAndGet();
                    JsonObject body = body(request);
                    if (!exerciseDay.toString().equals(body.get("date").getAsString())
                            || body.get("exerciseMasterId").getAsLong() != MASTER_ID
                            || body.get("durationMinutes").getAsInt() != 30)
                        return violation("Estimate changed the exercise, date or entered duration");
                    if (responseMode == ResponseMode.ORDINARY_422)
                        return error(422, "VALIDATION_FAILED", ORDINARY_ERROR_MESSAGE);
                    if (responseMode == ResponseMode.WEIGHT_REQUIRED && savedWeight.get() == null)
                        return error(422, ApiError.EXERCISE_WEIGHT_REQUIRED, WEIGHT_REQUIRED_MESSAGE);
                    JsonObject estimate = new JsonObject();
                    estimate.addProperty("exerciseMasterId", MASTER_ID);
                    estimate.addProperty("durationMinutes", 30);
                    estimate.addProperty("estimatedCalories", 312);
                    estimate.addProperty("bodyWeightUsed", 70);
                    estimate.addProperty("met", 8.5);
                    boolean next = responseMode == ResponseMode.NEXT_RECORD;
                    estimate.addProperty("bodyWeightRecordedDate", (next ? exerciseDay.plusDays(3) : exerciseDay).toString());
                    estimate.addProperty("bodyWeightSource", next ? "NEXT_RECORD" : "SAME_DAY");
                    return json(200, estimate);
                }
                if ("GET".equals(request.getMethod()) && "/api/members/17/daily-records".equals(path)) {
                    dailyReads.incrementAndGet();
                    if (!exerciseDay.toString().equals(request.getRequestUrl().queryParameter("date")))
                        return violation("Weight editor read a different day");
                    JsonObject day = new JsonObject();
                    day.addProperty("date", exerciseDay.toString());
                    day.add("weight", JsonNull.INSTANCE);
                    return json(200, day);
                }
                if ("GET".equals(request.getMethod()) && "/api/members/17/weights/latest".equals(path)) {
                    latestReads.incrementAndGet();
                    if (!exerciseDay.toString().equals(request.getRequestUrl().queryParameter("beforeDate")))
                        return violation("Weight editor searched history for a different day");
                    return error(404, "NOT_FOUND", "검사 자료에는 이전 체중이 없습니다.");
                }
                if ("POST".equals(request.getMethod()) && "/api/members/17/weights".equals(path)) {
                    JsonObject weight = body(request);
                    if (!exerciseDay.toString().equals(weight.get("date").getAsString())
                            || new BigDecimal("70.0").compareTo(weight.get("weight").getAsBigDecimal()) != 0)
                        return violation("Synthetic weight was not saved for the requested exercise day");
                    weightWrites.incrementAndGet();
                    savedWeight.set(weight.deepCopy());
                    JsonObject created = weight.deepCopy();
                    created.addProperty("id", 53);
                    return json(201, created);
                }
                return violation("Unexpected endpoint or mutation in isolated recovery fixture: " + path);
            } catch (RuntimeException malformed) {
                return violation("Malformed request in isolated recovery fixture");
            }
        }
    }

    private MockResponse violation(String message) {
        contractFailure.compareAndSet(null, message);
        return error(400, "FIXTURE_CONTRACT_FAILURE", "검사 자료 요청 오류");
    }
    private static JsonObject body(RecordedRequest request) { return JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject(); }
    private static MockResponse error(int status, String code, String message) {
        JsonObject body = new JsonObject();
        body.addProperty("code", code); body.addProperty("message", message);
        return json(status, body);
    }
    private static MockResponse json(int status, JsonObject body) {
        return new MockResponse().setResponseCode(status).addHeader("Content-Type", "application/json").setBody(body.toString());
    }
    private static void onMain(Runnable action) { InstrumentationRegistry.getInstrumentation().runOnMainSync(action); }
    private static View root(RecordActivity activity) { return activity.getWindow().getDecorView(); }
    private static String text(RecordActivity activity, String tag) {
        View view = root(activity).findViewWithTag(tag);
        return view instanceof TextView ? ((TextView) view).getText().toString() : null;
    }
    private static RecordActivity current(String kind) {
        for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED))
            if (activity instanceof RecordActivity && kind.equals(activity.getIntent().getStringExtra("type")))
                return (RecordActivity) activity;
        return null;
    }
    private static void onCurrent(String kind, Consumer<RecordActivity> action) {
        onMain(() -> { RecordActivity activity = current(kind); assertNotNull("No resumed " + kind + " editor", activity); action.accept(activity); });
    }
    private static void awaitText(String kind, String tag, String expected) {
        await("Expected " + kind + " / " + tag + " = " + expected, () -> {
            RecordActivity activity = current(kind);
            return activity != null && expected.equals(text(activity, tag));
        });
    }
    private static void await(String message, BooleanSupplier onMainCondition) {
        long deadline = SystemClock.uptimeMillis() + 10000;
        AtomicReference<Boolean> ready = new AtomicReference<>(false);
        while (SystemClock.uptimeMillis() < deadline) {
            onMain(() -> ready.set(onMainCondition.getAsBoolean()));
            if (ready.get()) return;
            SystemClock.sleep(50);
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        }
        fail(message);
    }
    private static String displayDate(LocalDate day) { return day.format(DateTimeFormatter.ofPattern("yyyy.M.d")); }
    private static boolean containsText(View view, String expected) {
        if (view instanceof TextView && expected.equals(((TextView) view).getText().toString())) return true;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++)
                if (containsText(group.getChildAt(index), expected)) return true;
        }
        return false;
    }
    private static void captureIfRequested(String filename) {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("exerciseWeightRecoveryScreenshots"))) return;
        onCurrent("EXERCISE", activity -> {
            View view = root(activity);
            Bitmap bitmap = Bitmap.createBitmap(view.getWidth(), view.getHeight(), Bitmap.Config.ARGB_8888);
            view.draw(new Canvas(bitmap));
            File directory = new File(activity.getFilesDir(), "exercise-weight-recovery-synthetic");
            assertTrue(directory.isDirectory() || directory.mkdirs());
            try (FileOutputStream output = new FileOutputStream(new File(directory, filename))) {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
            } catch (Exception failure) { throw new AssertionError(failure); }
            finally { bitmap.recycle(); }
        });
    }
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
    }
}
