package com.daniel.health.morrow.remote;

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
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.RecordActivity;
import com.daniel.health.morrow.ui.FoodNutritionCard;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import okhttp3.OkHttpClient;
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

/** Actual editors and HTTP callbacks, but only synthetic local catalogs and a memory session.
 * Never launches the home/coach, uses a saved account, sends AI/GPS data, or writes a record. */
@RunWith(AndroidJUnit4.class)
public final class LiveCatalogSearchJourneyTest {
    private Context context;
    private ActivityScenario<RecordActivity> host;
    private MockWebServer server;
    private MemoryStore store;
    private Field instance;
    private HealthGateway previous;
    private HealthGateway fixtureGateway;
    private final List<String> keywords = Collections.synchronizedList(new ArrayList<>());
    private final AtomicInteger searchCalls = new AtomicInteger(), estimates = new AtomicInteger();
    private final AtomicInteger writes = new AtomicInteger(), unexpected = new AtomicInteger(), failedAttempts = new AtomicInteger();
    private final CountDownLatch oldResponseGate = new CountDownLatch(1);
    private final AtomicInteger heldRequests = new AtomicInteger();

    @Before public void installDisposableLoopbackFixture() throws Exception {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        server = new MockWebServer();
        server.setDispatcher(new Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest request) {
                String path = request.getRequestUrl().encodedPath();
                if ("GET".equals(request.getMethod()) && (path.equals("/api/foods/search") || path.equals("/api/exercises/search"))) {
                    String keyword = request.getRequestUrl().queryParameter("keyword");
                    searchCalls.incrementAndGet(); keywords.add(keyword);
                    if ("old".equals(keyword)) {
                        heldRequests.incrementAndGet();
                        try { oldResponseGate.await(10, TimeUnit.SECONDS); }
                        catch (InterruptedException stopped) { Thread.currentThread().interrupt(); }
                    }
                    if ("failure".equals(keyword) && failedAttempts.getAndIncrement() == 0) return json(503, "{}");
                    if ("missing".equals(keyword)) return json(200, "[]");
                    return json(200, "[" + (path.equals("/api/foods/search") ? food(keyword) : exercise(keyword)) + "]");
                }
                if ("POST".equals(request.getMethod()) && path.equals("/api/members/17/exercises/estimate")) {
                    estimates.incrementAndGet();
                    JsonObject body = JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject();
                    JsonObject response = new JsonObject();
                    response.addProperty("exerciseMasterId", body.get("exerciseMasterId").getAsLong());
                    response.addProperty("durationMinutes", body.get("durationMinutes").getAsInt());
                    response.addProperty("estimatedCalories", body.get("durationMinutes").getAsInt() * 7);
                    response.addProperty("bodyWeightUsed", 70);
                    return json(200, response.toString());
                }
                if ("POST".equals(request.getMethod()) || "PUT".equals(request.getMethod()) || "DELETE".equals(request.getMethod())) writes.incrementAndGet();
                unexpected.incrementAndGet(); return json(400, "{}");
            }
        });
        server.start(); assertEquals("localhost", server.url("/").host());
        store = new MemoryStore();
        JsonObject member = new JsonObject(); member.addProperty("id", 17);
        member.addProperty("dailyCalorieGoal", 2000); member.addProperty("profileCompleted", true);
        long now = System.currentTimeMillis();
        store.replace(new SessionSnapshot("catalog-search-memory-fixture", 17, "synthetic-access", "synthetic-refresh", now + 3600000, now + 7200000, member));
        fixtureGateway = new HealthGateway(server.url("/").toString(), true, store, new Handler(Looper.getMainLooper())::post);
        instance = HealthGateway.class.getDeclaredField("instance"); instance.setAccessible(true);
        onMain(() -> {
            try { previous = (HealthGateway) instance.get(null); instance.set(null, fixtureGateway); }
            catch (Exception failure) { throw new AssertionError(failure); }
        });
    }

    @After public void restoreFixtureWithoutChangingAppData() throws Exception {
        oldResponseGate.countDown(); closeEditor();
        if (instance != null) onMain(() -> {
            try { instance.set(null, previous); }
            catch (Exception failure) { throw new AssertionError(failure); }
        });
        if (store != null) store.clear();
        try { closeFixtureClient(); }
        finally { if (server != null) server.shutdown(); }
        assertEquals("Typing or selecting a search result must never save a record", 0, writes.get());
        assertEquals("Only catalog queries and read-only exercise estimates are permitted", 0, unexpected.get());
    }

    @Test public void foodTypingIsDebouncedAndKeepsTheFocusedQueryViewAndCursor() {
        rapidTyping("FOOD", "rice", "Synthetic rice"); captureIfRequested("synthetic-food-live-search.png");
    }

    @Test public void exerciseTypingIsDebouncedAndKeepsTheFocusedQueryViewAndCursor() {
        rapidTyping("EXERCISE", "walking", "Synthetic walking");
    }

    @Test public void olderFoodResponseCannotReplaceTheNewestTypedResult() {
        staleReply("FOOD", "rice", "Synthetic rice");
    }

    @Test public void olderExerciseResponseCannotReplaceTheNewestTypedResult() {
        staleReply("EXERCISE", "walking", "Synthetic walking");
    }

    @Test public void blankQueryClearsRowsWithoutSendingAnyRequestForEitherCatalog() {
        for (String kind : new String[]{"FOOD", "EXERCISE"}) {
            launch(kind); int before = searchCalls.get();
            setQuery("  \t  "); idleFor(400);
            assertEquals(before, searchCalls.get()); assertFalse(visible("record-search-result-0"));
            setQuery("rice"); await(() -> visible("record-search-result-0"), "A nonblank query should display a result");
            int complete = searchCalls.get(); setQuery("");
            assertFalse(visible("record-search-result-0")); idleFor(400); assertEquals(complete, searchCalls.get());
            closeEditor();
        }
    }

    @Test public void zeroResultsStayInlineAndDoNotOpenAnUnrequestedDialog() {
        for (String kind : new String[]{"FOOD", "EXERCISE"}) {
            launch(kind); int before = searchCalls.get(); setQuery("missing");
            await(() -> searchCalls.get() == before + 1, "The empty query response should be fetched once");
            await(() -> statusContains("없"), "An empty result should be explained within the editor");
            assertFalse(visible("record-search-result-0")); assertFalse(visible("record-search-retry"));
            assertFalse(allText().contains("검색 결과 · 선택해주세요")); assertFalse(allText().contains("검색 결과 없음"));
            assertEquals(Lifecycle.State.RESUMED, host.getState()); closeEditor();
        }
    }

    @Test public void searchErrorsOfferAnExplicitRetryWithoutAnAutomaticReplay() {
        for (String kind : new String[]{"FOOD", "EXERCISE"}) {
            failedAttempts.set(0); launch(kind); int before = searchCalls.get();
            setQuery("failure"); await(() -> visible("record-search-retry") && enabled("record-search-retry"), "A failed search should offer an inline retry");
            idleFor(400); assertEquals("Errors are not automatically retried", before + 1, searchCalls.get());
            assertEquals("failure", text("record-input-query"));
            clickTag("record-search-retry"); await(() -> visible("record-search-result-0"), "An explicit retry should show recovered results");
            assertEquals(before + 2, searchCalls.get()); assertFalse(visible("record-search-retry")); closeEditor();
        }
    }

    @Test public void selectingFoodIsExplicitAndFurtherTypingAndRotationPreserveAmountAndGauge() {
        launch("FOOD"); setQuery("rice"); await(() -> visible("record-search-result-0"), "Food search result should appear");
        assertEquals(0, writes.get()); clickTag("record-search-result-0");
        await(() -> "210".equals(text("record-input-amount")), "Selecting a food should use its actual default portion");
        assertFalse(visible("record-search-result-0")); assertEquals(0, writes.get());
        setInput("record-input-amount", "60");
        assertEquals("120 kcal", text(FoodNutritionCard.tag("calories", "amount")));
        setQuery("soup"); await(() -> visible("record-search-result-0"), "Another query should show options without replacing the selected food");
        assertEquals("60", text("record-input-amount")); assertEquals("120 kcal", text(FoodNutritionCard.tag("calories", "amount")));
        assertTrue(allText().contains("Synthetic rice"));
        int completed = searchCalls.get(); host.recreate();
        assertEquals("soup", text("record-input-query")); assertEquals("60", text("record-input-amount"));
        assertEquals("120 kcal", text(FoodNutritionCard.tag("calories", "amount"))); idleFor(400);
        assertEquals("Rotation should retain completed results, not repeat the same request", completed, searchCalls.get());
        assertEquals(0, writes.get());
    }

    @Test public void selectingExerciseIsExplicitAndFurtherTypingAndRotationPreserveMinutesAndEstimate() {
        launch("EXERCISE"); assertFalse(visible("record-input-duration")); setQuery("walking");
        await(() -> visible("record-search-result-0"), "Exercise search result should appear");
        assertFalse("Results are not a selection", visible("record-input-duration"));
        assertEquals(0, estimates.get()); clickTag("record-search-result-0"); setInput("record-input-duration", "20");
        await(() -> "140 kcal".equals(text("exercise-calorie-value")), "The selected activity should estimate automatically for entered minutes");
        assertEquals("20", text("record-input-duration")); assertEquals(0, writes.get()); assertFalse(visible("record-search-result-0"));
        setQuery("stretch"); await(() -> visible("record-search-result-0"), "Further typing should only update alternatives");
        assertEquals("20", text("record-input-duration")); assertEquals("140 kcal", text("exercise-calorie-value"));
        int completed = searchCalls.get(); host.recreate();
        await(() -> "140 kcal".equals(text("exercise-calorie-value")), "Rotation should restore the selected activity estimate");
        assertEquals("stretch", text("record-input-query")); assertEquals("20", text("record-input-duration"));
        idleFor(400); assertEquals(completed, searchCalls.get()); assertEquals(0, writes.get());
    }

    @Test public void switchingToManualInputCancelsThePendingDebounceForBothCatalogs() {
        for (String kind : new String[]{"FOOD", "EXERCISE"}) {
            launch(kind); int before = searchCalls.get();
            // Run both edits within one main-thread turn, before the delayed query can start.
            host.onActivity(activity -> {
                query(activity).setText("rice");
                View mode = findText(activity.getWindow().getDecorView(), "직접 입력");
                assertNotNull(mode); assertTrue(mode.performClick());
            });
            idleFor(400); assertEquals(before, searchCalls.get()); assertFalse(visible("record-input-query"));
            assertTrue(visible("record-input-name")); closeEditor();
        }
    }

    @Test public void anOffScreenEditorCancelsItsPendingSearchWithoutStartingAnyBackgroundRequest() {
        for (String kind : new String[]{"FOOD", "EXERCISE"}) {
            launch(kind); int before = searchCalls.get();
            AtomicReference<Runnable> heldTimer = new AtomicReference<>();
            AtomicReference<RecordActivity.Editor> editor = new AtomicReference<>();
            AtomicBoolean timerCancelled = new AtomicBoolean();
            host.onActivity(activity -> {
                try {
                    RecordActivity.Editor state = new ViewModelProvider(activity).get(RecordActivity.Editor.class);
                    editor.set(state);
                    Field controllerField = state.getClass().getDeclaredField("catalogSearch"); controllerField.setAccessible(true);
                    CatalogSearch previousSearch = (CatalogSearch) controllerField.get(state);
                    Field searcherField = CatalogSearch.class.getDeclaredField("searcher"); searcherField.setAccessible(true);
                    Field validityField = CatalogSearch.class.getDeclaredField("sessionValid"); validityField.setAccessible(true);
                    Field listenerField = CatalogSearch.class.getDeclaredField("listener"); listenerField.setAccessible(true);
                    @SuppressWarnings("unchecked") Consumer<CatalogSearch.Snapshot> listener =
                            (Consumer<CatalogSearch.Snapshot>) listenerField.get(previousSearch);
                    CatalogSearch controlled = new CatalogSearch((action, delay) -> {
                        assertEquals("The real debounce contract remains 250 milliseconds", 250, delay);
                        assertNull("Only one pending query is expected", heldTimer.getAndSet(action));
                        return () -> timerCancelled.set(true);
                    }, (CatalogSearch.Searcher) searcherField.get(previousSearch),
                            (BooleanSupplier) validityField.get(previousSearch), listener);
                    previousSearch.close(); controllerField.set(state, controlled);
                    // Actual EditText watcher and unchanged controller; only the clock is held.
                    query(activity).setText("rice"); assertNotNull(heldTimer.get());
                    assertFalse(timerCancelled.get());
                } catch (Exception failure) { throw new AssertionError("Unable to install the controlled debounce clock", failure); }
            });
            host.moveToState(Lifecycle.State.CREATED);
            onMain(() -> {
                assertTrue("The actual activity onStop must cancel its pending timer", timerCancelled.get());
                try {
                    Field active = editor.get().getClass().getDeclaredField("catalogSearchActive"); active.setAccessible(true);
                    assertFalse("The editor must be marked inactive by onStop", active.getBoolean(editor.get()));
                } catch (Exception failure) { throw new AssertionError(failure); }
                // Simulate a queue delivering an already-cancelled message: generation guards
                // must reject it even when the scheduler fails to remove the runnable.
                heldTimer.get().run();
            });
            idleFor(100);
            assertEquals("A hidden editor should not issue its pending query", before, searchCalls.get()); closeEditor();
        }
    }

    private void rapidTyping(String kind, String finalQuery, String expectedName) {
        launch(kind); assertEquals(0, searchCalls.get()); AtomicReference<EditText> typed = new AtomicReference<>();
        host.onActivity(activity -> {
            EditText query = query(activity); typed.set(query); assertTrue(query.requestFocus());
            query.setText(finalQuery.substring(0, 1)); query.setText(finalQuery.substring(0, 2)); query.setText(finalQuery);
            query.setSelection(2);
        });
        await(() -> visible("record-search-result-0") && rowText().contains(expectedName), "Typing should show current results without a search button");
        assertEquals(1, searchCalls.get()); assertEquals(Collections.singletonList(finalQuery), new ArrayList<>(keywords));
        host.onActivity(activity -> {
            assertSame("A search response must not replace the focused input", typed.get(), query(activity));
            assertTrue(query(activity).hasFocus()); assertEquals(2, query(activity).getSelectionStart());
            assertNull("Normal catalog search needs no submit button; the Search input mode is navigation only",
                    findTextOutsideEntryModes(activity.getWindow().getDecorView(), "검색"));
        }); assertEquals(0, writes.get());
    }

    private void staleReply(String kind, String newestQuery, String expectedName) {
        launch(kind); setQuery("old"); await(() -> heldRequests.get() == 1, "The older request must be in flight before changing the input");
        setQuery(newestQuery); await(() -> visible("record-search-result-0") && rowText().contains(expectedName), "The newest query should display its response first");
        oldResponseGate.countDown(); idleFor(400);
        assertTrue(rowText().contains(expectedName)); assertFalse(rowText().contains("Stale"));
        assertEquals(newestQuery, text("record-input-query")); assertEquals(2, searchCalls.get()); assertEquals(0, writes.get());
    }

    private void launch(String kind) {
        closeEditor(); host = ActivityScenario.launch(new Intent(context, RecordActivity.class).putExtra("type", kind).putExtra("date", "2026-10-01"));
    }
    private void closeEditor() { if (host != null) { host.close(); host = null; } }
    private void setQuery(String value) { setInput("record-input-query", value); }
    private void setInput(String tag, String value) { host.onActivity(activity -> ((EditText) activity.getWindow().getDecorView().findViewWithTag(tag)).setText(value)); }
    private void clickTag(String tag) { onView(withTagValue(is((Object) tag))).perform(scrollTo(), click()); }
    private boolean visible(String tag) {
        AtomicBoolean shown = new AtomicBoolean(); host.onActivity(activity -> {
            View view = activity.getWindow().getDecorView().findViewWithTag(tag); shown.set(view != null && view.isShown());
        }); return shown.get();
    }
    private boolean enabled(String tag) {
        AtomicBoolean enabled = new AtomicBoolean(); host.onActivity(activity -> {
            View view = activity.getWindow().getDecorView().findViewWithTag(tag); enabled.set(view != null && view.isEnabled());
        }); return enabled.get();
    }
    private String text(String tag) {
        AtomicReference<String> value = new AtomicReference<>(""); host.onActivity(activity -> {
            View view = activity.getWindow().getDecorView().findViewWithTag(tag); if (view instanceof TextView) value.set(((TextView) view).getText().toString());
        }); return value.get();
    }
    private String rowText() { return subtreeText("record-search-result-0"); }
    private boolean statusContains(String value) { return subtreeText("record-search-status").contains(value); }
    private String subtreeText(String tag) {
        AtomicReference<String> value = new AtomicReference<>(""); host.onActivity(activity -> value.set(flattenText(activity.getWindow().getDecorView().findViewWithTag(tag)))); return value.get();
    }
    private String allText() {
        AtomicReference<String> value = new AtomicReference<>(""); host.onActivity(activity -> value.set(flattenText(activity.getWindow().getDecorView()))); return value.get();
    }
    private static String flattenText(View view) {
        if (view == null || view.getVisibility() != View.VISIBLE) return "";
        StringBuilder text = new StringBuilder(); if (view instanceof TextView) text.append(((TextView) view).getText()).append('\n');
        if (view instanceof ViewGroup) { ViewGroup group = (ViewGroup) view; for (int i = 0; i < group.getChildCount(); i++) text.append(flattenText(group.getChildAt(i))); }
        return text.toString();
    }
    private static View findText(View root, String value) {
        if (root instanceof TextView && value.equals(((TextView) root).getText().toString())) return root;
        if (root instanceof ViewGroup) { ViewGroup group = (ViewGroup) root; for (int i = 0; i < group.getChildCount(); i++) { View match = findText(group.getChildAt(i), value); if (match != null) return match; } }
        return null;
    }
    private static View findTextOutsideEntryModes(View root, String value) {
        if ("record-entry-mode".equals(root.getTag())) return null;
        if (root instanceof TextView && value.equals(((TextView) root).getText().toString())) return root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                View match = findTextOutsideEntryModes(group.getChildAt(i), value);
                if (match != null) return match;
            }
        }
        return null;
    }
    private static EditText query(RecordActivity activity) { return activity.getWindow().getDecorView().findViewWithTag("record-input-query"); }
    private static void await(BooleanSupplier ready, String message) {
        long end = SystemClock.uptimeMillis() + 8000;
        do { if (ready.getAsBoolean()) return; idleFor(50); } while (SystemClock.uptimeMillis() < end); fail(message);
    }
    private static void idleFor(long millis) { SystemClock.sleep(millis); InstrumentationRegistry.getInstrumentation().waitForIdleSync(); }
    private static void onMain(Runnable action) { InstrumentationRegistry.getInstrumentation().runOnMainSync(action); }
    private void closeFixtureClient() throws Exception {
        if (fixtureGateway == null) return;
        assertNotSame("Never close the restored shared gateway", previous, fixtureGateway);
        assertEquals("Only this fixture's loopback transport may be closed", server.url("/").toString(), fixtureGateway.getBaseUrl());
        Field field = HealthGateway.class.getDeclaredField("authenticatedClient"); field.setAccessible(true);
        OkHttpClient client = (OkHttpClient) field.get(fixtureGateway);
        // Closing the ActivityScenario already cancels its controllers. Also close this
        // fixture-owned HTTP dispatcher and idle sockets before stopping MockWebServer,
        // so cancelled reads cannot leave keep-alive workers from earlier tests behind.
        client.dispatcher().cancelAll(); client.connectionPool().evictAll();
        client.dispatcher().executorService().shutdown();
        assertTrue("The fixture HTTP dispatcher must terminate after its calls are cancelled",
                client.dispatcher().executorService().awaitTermination(5, TimeUnit.SECONDS));
        client.connectionPool().evictAll();
    }
    private void captureIfRequested(String name) {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("liveSearchScreenshots"))) return;
        host.onActivity(activity -> {
            View root = activity.getWindow().getDecorView(); Bitmap bitmap = Bitmap.createBitmap(root.getWidth(), root.getHeight(), Bitmap.Config.ARGB_8888);
            try (FileOutputStream output = new FileOutputStream(new File(context.getFilesDir(), name))) {
                root.draw(new Canvas(bitmap)); assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
            } catch (Exception failure) { throw new AssertionError("Synthetic live-search capture failed", failure); }
            finally { bitmap.recycle(); }
        });
    }
    private static String food(String keyword) {
        boolean soup = "soup".equals(keyword); int id = soup ? 8 : "old".equals(keyword) ? 9 : 7;
        String name = "old".equals(keyword) ? "Stale food" : soup ? "Synthetic soup" : "Synthetic rice";
        return "{\"id\":" + id + ",\"name\":\"" + name + "\",\"baseUnit\":\"" + (soup ? "ml" : "g") + "\",\"baseAmount\":100,\"servingWeight\":" + (soup ? 150 : 210)
                + ",\"calories\":200,\"carbohydrate\":30,\"protein\":5,\"fat\":2,\"nutritionComplete\":true}";
    }
    private static String exercise(String keyword) {
        String name = "old".equals(keyword) ? "Stale exercise" : "stretch".equals(keyword) ? "Synthetic stretch" : "Synthetic walking";
        return "{\"id\":" + ("stretch".equals(keyword) ? 8 : 7) + ",\"name\":\"" + name + "\",\"met\":3.5}";
    }
    private static MockResponse json(int code, String body) {
        return new MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json")
                .setHeader("Connection", "close").setBody(body);
    }
    private static final class MemoryStore implements SessionStore {
        private SessionSnapshot current;
        public synchronized SessionSnapshot current() { return current; }
        public synchronized void replace(SessionSnapshot next) { current = next; }
        public synchronized boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next) { if (current == null || !current.sameTokens(expected)) return false; current = next; return true; }
        public synchronized boolean clearIfCurrent(SessionSnapshot expected) { if (current == null || !current.sameTokens(expected)) return false; current = null; return true; }
        public synchronized SessionSnapshot clear() { SessionSnapshot old = current; current = null; return old; }
        public boolean lastClearWasPersistent() { return true; }
    }
}
