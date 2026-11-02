package com.daniel.health.morrow.remote;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.RecordActivity;
import com.daniel.health.morrow.ui.CatalogSearchResults;
import com.daniel.health.morrow.ui.DesignUi;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import okhttp3.OkHttpClient;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;

/** Real exercise editor/IME/gestures, but only an isolated package, memory session and
 * disposable localhost search/estimate responses. Never saves a record or uses real account data. */
@RunWith(AndroidJUnit4.class)
public final class BoundedExerciseSearchJourneyTest {
    private Context context;
    private ActivityScenario<RecordActivity> host;
    private MockWebServer server;
    private MemoryStore store;
    private HealthGateway fixture, previous;
    private Field instance;
    private final AtomicInteger reads = new AtomicInteger(), estimates = new AtomicInteger();
    private final AtomicInteger writes = new AtomicInteger(), unexpected = new AtomicInteger();
    private final AtomicReference<JsonObject> latestEstimate = new AtomicReference<>();

    @Before public void installLoopbackOnlyFixture() throws Exception {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        server = new MockWebServer();
        server.setDispatcher(new Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest request) {
                String path = request.getRequestUrl().encodedPath();
                if ("GET".equals(request.getMethod()) && "/api/exercises/search".equals(path)) {
                    reads.incrementAndGet(); String keyword = request.getRequestUrl().queryParameter("keyword");
                    int count = "빈 결과".equals(keyword) ? 0 : "20개".equals(keyword) ? 20 : 100;
                    int offset = "새 결과".equals(keyword) ? 1000 : 0;
                    JsonArray rows = new JsonArray();
                    for (int index = 0; index < count; index++) {
                        JsonObject exercise = new JsonObject(); exercise.addProperty("id", offset + index + 1);
                        exercise.addProperty("name", "합성 운동 " + (offset + index + 1)); exercise.addProperty("met", 3.5 + index / 100.0);
                        rows.add(exercise);
                    }
                    return json(rows.toString());
                }
                // This POST is a read-only estimate, not a record write.
                if ("POST".equals(request.getMethod()) && "/api/members/17/exercises/estimate".equals(path)) {
                    JsonObject body = JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject();
                    estimates.incrementAndGet(); latestEstimate.set(body.deepCopy());
                    JsonObject reply = new JsonObject(); reply.addProperty("exerciseMasterId", body.get("exerciseMasterId").getAsLong());
                    reply.addProperty("durationMinutes", body.get("durationMinutes").getAsInt());
                    reply.addProperty("estimatedCalories", body.get("durationMinutes").getAsInt() * 7); reply.addProperty("bodyWeightUsed", 70);
                    return json(reply.toString());
                }
                if (!"GET".equals(request.getMethod())) writes.incrementAndGet();
                unexpected.incrementAndGet(); return new MockResponse().setResponseCode(400);
            }
        });
        server.start(); assertEquals("localhost", server.url("/").host());
        store = new MemoryStore(); JsonObject member = new JsonObject(); member.addProperty("id", 17);
        member.addProperty("dailyCalorieGoal", 2000); member.addProperty("profileCompleted", true);
        long now = System.currentTimeMillis();
        store.replace(new SessionSnapshot("bounded-exercise-memory-fixture", 17, "synthetic-access", "synthetic-refresh",
                now + 3600000, now + 7200000, member));
        fixture = new HealthGateway(server.url("/").toString(), true, store, new Handler(Looper.getMainLooper())::post);
        instance = HealthGateway.class.getDeclaredField("instance"); instance.setAccessible(true);
        main(() -> { try { previous = (HealthGateway) instance.get(null); instance.set(null, fixture); }
            catch (Exception failure) { throw new AssertionError(failure); } });
        host = ActivityScenario.launch(new Intent(context, RecordActivity.class).putExtra("type", "EXERCISE").putExtra("date", "2026-10-01"));
    }

    @After public void restoreGatewayAndLeaveUserDataUntouched() throws Exception {
        if (host != null) { host.close(); host = null; }
        if (instance != null) main(() -> { try { instance.set(null, previous); }
            catch (Exception failure) { throw new AssertionError(failure); } });
        if (store != null) store.clear();
        try {
            if (fixture != null) {
                assertNotSame(previous, fixture);
                Field transport = HealthGateway.class.getDeclaredField("authenticatedClient"); transport.setAccessible(true);
                OkHttpClient client = (OkHttpClient) transport.get(fixture);
                client.dispatcher().cancelAll(); client.connectionPool().evictAll(); client.dispatcher().executorService().shutdown();
                assertTrue(client.dispatcher().executorService().awaitTermination(5, TimeUnit.SECONDS)); client.connectionPool().evictAll();
            }
        } finally { if (server != null) server.shutdown(); }
        assertEquals("Searching, selecting and estimating must not save exercise records", 0, writes.get());
        assertEquals("Only disposable localhost exercise searches and estimates are allowed", 0, unexpected.get());
    }

    @Test public void keyboardTypingUpdatesTwentyToOneHundredChoicesWithoutReplacingTheInput() throws Exception {
        AtomicReference<EditText> original = new AtomicReference<>();
        host.onActivity(activity -> {
            EditText query = query(activity); original.set(query); showKeyboard(activity, query); query.setText("20개"); query.setSelection(1);
        });
        await(() -> shown("record-search-result-19") && imeVisible(), "Twenty exercises and the real IME should appear");
        await(this::queryAndCardVisible, "The full search input and card must fit above the keyboard");
        int[] height = new int[1]; host.onActivity(activity -> {
            assertSame(original.get(), query(activity)); assertTrue(query(activity).hasFocus()); assertEquals(1, query(activity).getSelectionStart());
            assertCap(viewport(activity)); height[0] = viewport(activity).getHeight(); assertEntryHidden(activity);
            query(activity).setText("100개"); query(activity).setSelection(2);
        });
        await(() -> shown("record-search-result-99"), "The updated hundred-exercise list should arrive");
        await(this::queryAndCardVisible, "Updating choices must retain a usable card above the keyboard");
        host.onActivity(activity -> {
            assertSame(original.get(), query(activity)); assertTrue(query(activity).hasFocus()); assertEquals(2, query(activity).getSelectionStart());
            assertCap(viewport(activity)); assertEquals(height[0], viewport(activity).getHeight()); assertEntryHidden(activity);
        });
        assertEquals(2, reads.get()); assertEquals(0, estimates.get()); capture("synthetic-bounded-exercise-keyboard.png");
        hideKeyboard(); await(() -> !imeVisible(), "The keyboard should close before measuring its recovered height"); idle(250);
        int[] closedHeight = new int[1]; host.onActivity(activity -> { closedHeight[0] = viewport(activity).getHeight(); showKeyboard(activity, query(activity)); });
        await(this::imeVisible, "The real keyboard should reopen"); await(this::queryAndCardVisible, "The query and card should fit after the IME reopens"); idle(250);
        host.onActivity(activity -> { assertCap(viewport(activity)); assertTrue(viewport(activity).getHeight() <= closedHeight[0]); });
        hideKeyboard(); await(() -> !imeVisible(), "The keyboard should close again"); idle(250);
        host.onActivity(activity -> { assertCap(viewport(activity)); assertEquals(closedHeight[0], viewport(activity).getHeight()); });
        assertEquals("IME resizing must not search again", 2, reads.get()); assertEquals(0, estimates.get());
    }

    @Test public void firstAndLastChoicesRevealOnlyTheExplicitlyChosenExerciseAndItsEstimate() throws Exception {
        host.onActivity(BoundedExerciseSearchJourneyTest::assertEntryHidden);
        for (int index : new int[]{0, 99}) {
            setQuery(""); setQuery("100개"); await(() -> shown("record-search-result-99"), "The current exercise choices should be laid out");
            hideKeyboard(); onView(withTagValue(is((Object) "record-search-viewport"))).perform(scrollTo());
            host.onActivity(activity -> { if (index == 99) viewport(activity).fullScroll(View.FOCUS_DOWN); else viewport(activity).scrollTo(0, 0); }); idle(300);
            Rect[] target = new Rect[1]; host.onActivity(activity -> {
                target[0] = new Rect(); View row = view(activity, "record-search-result-" + index);
                assertNotNull(row); assertTrue(row.getGlobalVisibleRect(target[0])); assertTrue(target[0].height() > 0);
            });
            capture(index == 0 ? "synthetic-bounded-exercise-first.png" : "synthetic-bounded-exercise-last.png"); tap(target[0]);
            await(() -> shown("record-input-duration") && shown("exercise-calorie-preview") && shown("record-save"), "Explicit selection should reveal duration, preview and save");
            int minutes = index == 0 ? 20 : 25;
            host.onActivity(activity -> ((EditText) view(activity, "record-input-duration")).setText(Integer.toString(minutes)));
            await(() -> estimatedSelection(index + 1, minutes) && textEquals("exercise-calorie-value", (minutes * 7) + " kcal"), "The chosen exercise ID and duration must drive the read-only estimate");
            host.onActivity(activity -> {
                assertFalse(view(activity, "record-search-results").isShown());
                RecordActivity.Editor editor = new ViewModelProvider(activity).get(RecordActivity.Editor.class);
                try { Field catalog = RecordActivity.Editor.class.getDeclaredField("catalog"); catalog.setAccessible(true);
                    JsonObject chosen = (JsonObject) catalog.get(editor); assertEquals(index + 1, chosen.get("id").getAsInt()); }
                catch (Exception failure) { throw new AssertionError(failure); }
            });
        }
        assertTrue(estimates.get() >= 2); assertEquals(0, writes.get());
    }

    @Test public void rebindingTheSameChoicesPreservesInnerAndOuterBrowsingPositions() throws Exception {
        AtomicReference<EditText> original = new AtomicReference<>(); host.onActivity(activity -> {
            original.set(query(activity)); showKeyboard(activity, query(activity)); query(activity).setText("100개"); query(activity).setSelection(2);
        });
        await(() -> shown("record-search-result-99") && imeVisible(), "The exercise card and real keyboard should be ready");
        await(this::queryAndCardVisible, "The initial card and focused input must be fully visible"); idle(300);
        int[] positions = new int[2]; host.onActivity(activity -> viewport(activity).scrollTo(0, 1000)); idle(150);
        host.onActivity(activity -> { positions[0] = viewport(activity).getScrollY(); positions[1] = screen(activity).scroll.getScrollY(); assertEquals(1000, positions[0]); });
        for (int repeat = 0; repeat < 3; repeat++) {
            host.onActivity(activity -> {
                try { RecordActivity.Editor editor = new ViewModelProvider(activity).get(RecordActivity.Editor.class);
                    Field search = RecordActivity.Editor.class.getDeclaredField("catalogSearch"); search.setAccessible(true);
                    CatalogSearchResults results = view(activity, "record-search-results"); results.update(((CatalogSearch) search.get(editor)).snapshot(), true); }
                catch (Exception failure) { throw new AssertionError(failure); }
            }); idle(200);
            host.onActivity(activity -> {
                assertEquals(positions[0], viewport(activity).getScrollY()); assertEquals(positions[1], screen(activity).scroll.getScrollY());
                assertTrue(fullyVisible(query(activity))); assertTrue(fullyVisible(viewport(activity)));
                assertSame(original.get(), query(activity)); assertTrue(query(activity).hasFocus()); assertEquals(2, query(activity).getSelectionStart());
            });
        }
        assertEquals(1, reads.get()); assertEquals(0, estimates.get()); capture("synthetic-bounded-exercise-keyboard-scrolled.png");
    }

    @Test public void changingTheQueryResetsInnerScrollAndEmptyResultsRemoveTheViewport() {
        setQuery("100개"); await(() -> shown("record-search-result-99"), "The starting exercise list should arrive"); hideKeyboard();
        onView(withTagValue(is((Object) "record-search-viewport"))).perform(scrollTo());
        host.onActivity(activity -> viewport(activity).fullScroll(View.FOCUS_DOWN)); idle(300);
        host.onActivity(activity -> { assertTrue(viewport(activity).getScrollY() > 0); query(activity).setText("새 결과"); });
        await(() -> firstChoiceContains("합성 운동 1001"), "A new query must replace the old choices");
        host.onActivity(activity -> { assertEquals(0, viewport(activity).getScrollY()); assertEntryHidden(activity); });
        setQuery("빈 결과"); await(() -> reads.get() == 3 && !shown("record-search-result-0"), "An empty response should replace the previous choices");
        host.onActivity(activity -> assertNull(viewport(activity))); assertEquals(0, estimates.get());
    }

    private void setQuery(String value) { host.onActivity(activity -> query(activity).setText(value)); }
    private static void showKeyboard(RecordActivity activity, EditText query) {
        assertTrue(query.requestFocus()); ((InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE)).showSoftInput(query, InputMethodManager.SHOW_IMPLICIT);
    }
    private void hideKeyboard() { host.onActivity(activity -> ((InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(query(activity).getWindowToken(), 0)); idle(300); }
    private boolean shown(String tag) { AtomicBoolean result = new AtomicBoolean(); host.onActivity(activity -> { View v = view(activity, tag); result.set(v != null && v.isShown()); }); return result.get(); }
    private boolean textEquals(String tag, String text) { AtomicBoolean result = new AtomicBoolean(); host.onActivity(activity -> { TextView v = view(activity, tag); result.set(v != null && text.equals(v.getText().toString())); }); return result.get(); }
    private boolean firstChoiceContains(String text) { AtomicBoolean result = new AtomicBoolean(); host.onActivity(activity -> { View row = view(activity, "record-search-result-0"); result.set(row != null && row.getContentDescription().toString().contains(text)); }); return result.get(); }
    private boolean estimatedSelection(int id, int minutes) { JsonObject body = latestEstimate.get(); return body != null && body.get("exerciseMasterId").getAsInt() == id && body.get("durationMinutes").getAsInt() == minutes; }
    private boolean imeVisible() { AtomicBoolean result = new AtomicBoolean(); host.onActivity(activity -> { WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(activity.getWindow().getDecorView()); result.set(insets != null && insets.isVisible(WindowInsetsCompat.Type.ime())); }); return result.get(); }
    private boolean queryAndCardVisible() { AtomicBoolean result = new AtomicBoolean(); host.onActivity(activity -> {
        View second = view(activity, "record-search-result-1"); Rect visible = new Rect(); result.set(fullyVisible(query(activity)) && fullyVisible(viewport(activity)) && second != null && second.getGlobalVisibleRect(visible) && visible.height() >= DesignUi.dp(activity, 20));
    }); return result.get(); }
    private static boolean fullyVisible(View view) {
        if (view == null || !view.isShown() || view.getHeight() == 0) return false;
        Rect visible = new Rect(), window = new Rect(); int[] origin = new int[2]; view.getLocationOnScreen(origin); view.getWindowVisibleDisplayFrame(window);
        Rect bounds = new Rect(origin[0], origin[1], origin[0] + view.getWidth(), origin[1] + view.getHeight());
        // Labeled EditText may expand its global rectangle; test its actual on-screen bounds instead.
        return view.getGlobalVisibleRect(visible) && visible.contains(bounds) && window.contains(bounds);
    }
    private static void assertEntryHidden(RecordActivity activity) { for (String tag : new String[]{"record-input-duration", "exercise-calorie-preview", "record-save"}) assertNull("Choices alone must not reveal " + tag, view(activity, tag)); }
    private static void assertCap(ScrollView viewport) { assertNotNull(viewport); assertTrue(viewport.getHeight() > 0); assertTrue(viewport.getHeight() <= DesignUi.dp(viewport.getContext(), 320)); }
    private static <T extends View> T view(RecordActivity activity, String tag) { return activity.getWindow().getDecorView().findViewWithTag(tag); }
    private static EditText query(RecordActivity activity) { return view(activity, "record-input-query"); }
    private static ScrollView viewport(RecordActivity activity) { return view(activity, "record-search-viewport"); }
    private static DesignUi.Screen screen(RecordActivity activity) { try { Field f = RecordActivity.class.getDeclaredField("screen"); f.setAccessible(true); return (DesignUi.Screen) f.get(activity); } catch (Exception failure) { throw new AssertionError(failure); } }
    private static void tap(Rect target) {
        long down = SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, target.exactCenterX(), target.exactCenterY(), 0); event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            try { assertTrue(InstrumentationRegistry.getInstrumentation().getUiAutomation().injectInputEvent(event, true)); } finally { event.recycle(); } SystemClock.sleep(80);
        }
    }
    private boolean safeToCapture() {
        if (host == null || host.getState() != Lifecycle.State.RESUMED || !"com.daniel.health.morrow.e2e".equals(context.getPackageName())) return false;
        AtomicBoolean safe = new AtomicBoolean(); host.onActivity(activity -> safe.set(activity.hasWindowFocus() && "com.daniel.health.morrow.e2e".equals(activity.getPackageName()))); return safe.get();
    }
    private void capture(String name) throws Exception {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("boundedExerciseScreenshots")) || !safeToCapture()) return;
        idle(150); if (!safeToCapture()) return;
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot(); assertNotNull(bitmap);
        File directory = context.getExternalFilesDir("bounded-exercise-layout"); assertNotNull(directory);
        try (FileOutputStream output = new FileOutputStream(new File(directory, name))) { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)); } finally { bitmap.recycle(); }
    }
    private static MockResponse json(String body) { return new MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setHeader("Connection", "close").setBody(body); }
    private static void await(BooleanSupplier ready, String message) { long deadline = SystemClock.uptimeMillis() + 8000; do { if (ready.getAsBoolean()) return; idle(50); } while (SystemClock.uptimeMillis() < deadline); fail(message); }
    private static void idle(long millis) { SystemClock.sleep(millis); InstrumentationRegistry.getInstrumentation().waitForIdleSync(); }
    private static void main(Runnable action) { InstrumentationRegistry.getInstrumentation().runOnMainSync(action); }
    private static final class MemoryStore implements SessionStore {
        private SessionSnapshot value;
        public synchronized SessionSnapshot current() { return value; }
        public synchronized void replace(SessionSnapshot next) { value = next; }
        public synchronized boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next) { if (value == null || !value.sameTokens(expected)) return false; value = next; return true; }
        public synchronized boolean clearIfCurrent(SessionSnapshot expected) { if (value == null || !value.sameTokens(expected)) return false; value = null; return true; }
        public synchronized SessionSnapshot clear() { SessionSnapshot old = value; value = null; return old; }
        public boolean lastClearWasPersistent() { return true; }
    }
}
