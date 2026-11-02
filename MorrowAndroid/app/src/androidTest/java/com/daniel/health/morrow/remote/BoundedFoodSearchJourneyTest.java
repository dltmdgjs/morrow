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
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.ViewModelProvider;
import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.RecordActivity;
import com.daniel.health.morrow.ui.CatalogSearchResults;
import com.daniel.health.morrow.ui.DesignUi;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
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

/** Real RecordActivity, real IME and gestures, synthetic loopback-only catalogs and memory session.
 * No saved account, AI, GPS, record creation or production storage is used. */
@RunWith(AndroidJUnit4.class)
public final class BoundedFoodSearchJourneyTest {
    private Context context;
    private ActivityScenario<RecordActivity> host;
    private MockWebServer server;
    private MemoryStore store;
    private HealthGateway gateway, previous;
    private Field gatewayInstance;
    private final AtomicInteger reads = new AtomicInteger(), writes = new AtomicInteger(), unexpected = new AtomicInteger();

    @Before public void installSyntheticReadOnlyFixture() throws Exception {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        server = new MockWebServer();
        server.setDispatcher(new Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest request) {
                if ("GET".equals(request.getMethod()) && "/api/foods/search".equals(request.getRequestUrl().encodedPath())) {
                    reads.incrementAndGet(); String keyword = request.getRequestUrl().queryParameter("keyword");
                    int count = "빈 결과".equals(keyword) ? 0 : "20개".equals(keyword) ? 20 : 100;
                    int offset = "새 결과".equals(keyword) ? 1000 : 0;
                    JsonArray rows = new JsonArray();
                    for (int index = 0; index < count; index++) rows.add(food(index, offset));
                    return new MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json")
                            .setHeader("Connection", "close").setBody(rows.toString());
                }
                if (!"GET".equals(request.getMethod())) writes.incrementAndGet();
                unexpected.incrementAndGet(); return new MockResponse().setResponseCode(400);
            }
        });
        server.start(); assertEquals("localhost", server.url("/").host());
        store = new MemoryStore(); JsonObject profile = new JsonObject();
        profile.addProperty("id", 17); profile.addProperty("dailyCalorieGoal", 2000); profile.addProperty("profileCompleted", true);
        long now = System.currentTimeMillis();
        store.replace(new SessionSnapshot("bounded-search-memory-fixture", 17, "synthetic-access", "synthetic-refresh",
                now + 3600000, now + 7200000, profile));
        gateway = new HealthGateway(server.url("/").toString(), true, store, new Handler(Looper.getMainLooper())::post);
        gatewayInstance = HealthGateway.class.getDeclaredField("instance"); gatewayInstance.setAccessible(true);
        main(() -> {
            try { previous = (HealthGateway) gatewayInstance.get(null); gatewayInstance.set(null, gateway); }
            catch (Exception failure) { throw new AssertionError(failure); }
        });
        host = ActivityScenario.launch(new Intent(context, RecordActivity.class).putExtra("type", "FOOD").putExtra("date", "2026-10-01"));
    }

    @After public void restoreMemoryFixtureWithoutChangingUserData() throws Exception {
        if (host != null) { host.close(); host = null; }
        if (gatewayInstance != null) main(() -> {
            try { gatewayInstance.set(null, previous); } catch (Exception failure) { throw new AssertionError(failure); }
        });
        if (store != null) store.clear();
        try {
            if (gateway != null) {
                assertNotSame(previous, gateway);
                Field transport = HealthGateway.class.getDeclaredField("authenticatedClient"); transport.setAccessible(true);
                OkHttpClient client = (OkHttpClient) transport.get(gateway);
                client.dispatcher().cancelAll(); client.connectionPool().evictAll(); client.dispatcher().executorService().shutdown();
                assertTrue(client.dispatcher().executorService().awaitTermination(5, TimeUnit.SECONDS)); client.connectionPool().evictAll();
            }
        } finally { if (server != null) server.shutdown(); }
        assertEquals("Searching and choosing must not create a record", 0, writes.get());
        assertEquals("Only disposable localhost food searches are permitted", 0, unexpected.get());
    }

    @Test public void keyboardSearchUpdatesTheCardInPlaceWithoutLosingFocusOrCursor() throws Exception {
        AtomicReference<EditText> typed = new AtomicReference<>();
        host.onActivity(activity -> {
            EditText query = query(activity); typed.set(query); assertTrue(query.requestFocus());
            ((InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE)).showSoftInput(query, InputMethodManager.SHOW_IMPLICIT);
            query.setText("20개"); query.setSelection(1);
        });
        await(() -> present("record-search-result-19"), "Twenty synthetic foods should appear while typing");
        await(this::imeVisible, "The real keyboard should be visible for the reduced-height card check");
        idleFor(400);
        awaitVisibleQueryAndResults("The keyboard search must show the query and the complete bounded result viewport together");
        int[] heights = new int[2];
        host.onActivity(activity -> {
            assertSame(typed.get(), query(activity)); assertTrue(query(activity).hasFocus()); assertEquals(1, query(activity).getSelectionStart());
            ScrollView viewport = viewport(activity); assertNotNull(viewport); assertCap(viewport); heights[0] = viewport.getHeight();
            assertQueryAndResultsVisible(activity);
            query(activity).setText("100개"); query(activity).setSelection(2);
        });
        await(() -> present("record-search-result-99"), "One hundred foods should update the existing card");
        awaitVisibleQueryAndResults("A result update must keep the visible query and usable card above the keyboard");
        host.onActivity(activity -> {
            assertSame("Receiving results must not replace the input", typed.get(), query(activity));
            assertTrue(query(activity).hasFocus()); assertEquals(2, query(activity).getSelectionStart());
            assertCap(viewport(activity)); heights[1] = viewport(activity).getHeight(); assertEquals(heights[0], heights[1]);
            assertQueryAndResultsVisible(activity);
            assertNull("Showing choices is not an implicit selection", activity.getWindow().getDecorView().findViewWithTag("record-input-amount"));
            assertNull(activity.getWindow().getDecorView().findViewWithTag("record-save"));
        });
        assertEquals(2, reads.get()); capture("synthetic-bounded-food-keyboard.png");
    }

    @Test public void firstAndLastResultCanBeChosenExplicitlyAndRevealOnlyTheirOwnPortion() throws Exception {
        for (int index : new int[]{0, 99}) {
            setQuery(""); setQuery("100개");
            await(() -> shown("record-search-results") && present("record-search-result-99"), "The complete current synthetic list should be laid out");
            hideKeyboard(); onView(withTagValue(is((Object) "record-search-viewport"))).perform(scrollTo());
            host.onActivity(activity -> {
                if (index == 99) viewport(activity).fullScroll(View.FOCUS_DOWN); else viewport(activity).scrollTo(0, 0);
            }); idleFor(350);
            Rect[] row = {null}; host.onActivity(activity -> row[0] = visibleBounds(activity.getWindow().getDecorView().findViewWithTag("record-search-result-" + index)));
            capture(index == 0 ? "synthetic-bounded-food-first.png" : "synthetic-bounded-food-last.png");
            tap(row[0]);
            await(() -> amountEquals(Integer.toString(150 + index)), "An explicit result tap should reveal that food's own amount");
            host.onActivity(activity -> {
                assertEquals(Integer.toString(150 + index), ((EditText) activity.getWindow().getDecorView().findViewWithTag("record-input-amount")).getText().toString());
                assertNotNull(activity.getWindow().getDecorView().findViewWithTag("record-save"));
                View results = activity.getWindow().getDecorView().findViewWithTag("record-search-results");
                assertNotNull(results); assertEquals(View.GONE, results.getVisibility());
                assertFalse("Choosing hides the previous choices without destroying retained search state", results.isShown());
            });
        }
        assertEquals(0, writes.get());
    }

    @Test public void closingTheKeyboardRestoresTheCardHeightWithoutAnotherSearch() {
        setQuery("100개"); await(() -> present("record-search-result-99"), "The long synthetic list should arrive"); hideKeyboard();
        await(() -> !imeVisible(), "The starting card should be measured without the IME"); idleFor(250);
        int[] heights = new int[3]; host.onActivity(activity -> heights[0] = viewport(activity).getHeight());
        host.onActivity(activity -> {
            EditText query = query(activity); assertTrue(query.requestFocus());
            ((InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE)).showSoftInput(query, InputMethodManager.SHOW_IMPLICIT);
        });
        await(this::imeVisible, "The keyboard should open during the card resize test"); idleFor(400);
        awaitVisibleQueryAndResults("Reopening the keyboard should bring the result card and query into view");
        host.onActivity(activity -> { heights[1] = viewport(activity).getHeight(); assertCap(viewport(activity)); assertQueryAndResultsVisible(activity); });
        hideKeyboard(); await(() -> !imeVisible(), "The keyboard should close before the recovery check"); idleFor(250);
        host.onActivity(activity -> {
            heights[2] = viewport(activity).getHeight(); assertCap(viewport(activity));
            assertTrue("The keyboard cannot make the result viewport taller", heights[1] <= heights[0]);
            assertEquals("After the IME closes the original card height must be restored", heights[0], heights[2]);
        });
        assertEquals("Window resizing is not a new catalog request", 1, reads.get());
    }

    @Test public void sameResultsRebindWhileTypingKeepsInnerAndOuterPositions() throws Exception {
        AtomicReference<EditText> typed = new AtomicReference<>();
        host.onActivity(activity -> {
            EditText query = query(activity); typed.set(query); assertTrue(query.requestFocus());
            ((InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE)).showSoftInput(query, InputMethodManager.SHOW_IMPLICIT);
            query.setText("100개"); query.setSelection(2);
        });
        await(() -> present("record-search-result-99") && imeVisible(), "A hundred results and the real keyboard should be ready");
        idleFor(400); awaitVisibleQueryAndResults("The starting query and result card should fit above the keyboard");
        int[] retained = new int[2];
        host.onActivity(activity -> viewport(activity).scrollTo(0, 1000)); idleFor(150);
        host.onActivity(activity -> {
            retained[0] = viewport(activity).getScrollY(); retained[1] = screen(activity).scroll.getScrollY();
            assertEquals("The inner list must first move away from its first rows", 1000, retained[0]);
            assertTrue(fullyVisible(query(activity))); assertTrue(fullyVisible(viewport(activity)));
        });
        for (int repeat = 0; repeat < 3; repeat++) {
            host.onActivity(activity -> {
                try {
                    RecordActivity.Editor editor = new ViewModelProvider(activity).get(RecordActivity.Editor.class);
                    Field search = RecordActivity.Editor.class.getDeclaredField("catalogSearch"); search.setAccessible(true);
                    CatalogSearch controller = (CatalogSearch) search.get(editor);
                    CatalogSearchResults results = activity.getWindow().getDecorView().findViewWithTag("record-search-results");
                    results.update(controller.snapshot(), true);
                } catch (Exception failure) { throw new AssertionError("Unable to rebind the current synthetic results", failure); }
            }); idleFor(150);
            host.onActivity(activity -> {
                assertEquals("Same-query rebinding must retain the inner browsing position", retained[0], viewport(activity).getScrollY());
                assertEquals("Revealing an already-visible card must not jump the outer page", retained[1], screen(activity).scroll.getScrollY());
                assertTrue("The focused query must remain above the keyboard", fullyVisible(query(activity)));
                assertTrue("The full card must remain above the keyboard after an inner scroll", fullyVisible(viewport(activity)));
                assertSame(typed.get(), query(activity)); assertTrue(query(activity).hasFocus()); assertEquals(2, query(activity).getSelectionStart());
            });
        }
        assertEquals("Rebinding the same results must not issue another request", 1, reads.get());
        capture("synthetic-bounded-food-keyboard-scrolled.png");
    }

    @Test public void aNewQueryResetsTheInnerPositionAndEmptyResultsRemoveTheViewport() {
        setQuery("100개"); await(() -> present("record-search-result-99"), "Initial hundred-result list should arrive"); hideKeyboard();
        onView(withTagValue(is((Object) "record-search-viewport"))).perform(scrollTo());
        host.onActivity(activity -> viewport(activity).fullScroll(View.FOCUS_DOWN)); idleFor(350);
        host.onActivity(activity -> {
            assertTrue(viewport(activity).getScrollY() > 0);
            query(activity).setText("새 결과");
        });
        await(() -> firstResultContains("합성 음식 1001"), "The new query should replace, not append to, the previous rows");
        host.onActivity(activity -> {
            assertEquals("A new result list must begin at the first item", 0, viewport(activity).getScrollY());
            assertNull(activity.getWindow().getDecorView().findViewWithTag("record-input-amount"));
        });
        setQuery("빈 결과"); await(() -> reads.get() == 3 && !present("record-search-result-0"), "Empty search should replace the card choices");
        host.onActivity(activity -> assertNull("No empty scrolling panel is left after an empty result", viewport(activity)));
        assertEquals(0, writes.get());
    }

    private void setQuery(String value) { host.onActivity(activity -> query(activity).setText(value)); }
    private void hideKeyboard() {
        host.onActivity(activity -> ((InputMethodManager) activity.getSystemService(Context.INPUT_METHOD_SERVICE))
                .hideSoftInputFromWindow(query(activity).getWindowToken(), 0)); idleFor(350);
    }
    private boolean present(String tag) {
        AtomicBoolean found = new AtomicBoolean(); host.onActivity(activity -> found.set(activity.getWindow().getDecorView().findViewWithTag(tag) != null)); return found.get();
    }
    private boolean shown(String tag) {
        AtomicBoolean shown = new AtomicBoolean(); host.onActivity(activity -> {
            View view = activity.getWindow().getDecorView().findViewWithTag(tag); shown.set(view != null && view.isShown());
        }); return shown.get();
    }
    private boolean amountEquals(String expected) {
        AtomicBoolean matches = new AtomicBoolean(); host.onActivity(activity -> {
            EditText amount = activity.getWindow().getDecorView().findViewWithTag("record-input-amount");
            matches.set(amount != null && expected.equals(amount.getText().toString()));
        }); return matches.get();
    }
    private boolean firstResultContains(String name) {
        AtomicBoolean found = new AtomicBoolean(); host.onActivity(activity -> {
            View row = activity.getWindow().getDecorView().findViewWithTag("record-search-result-0");
            found.set(row != null && row.getContentDescription().toString().contains(name));
        }); return found.get();
    }
    private boolean imeVisible() {
        AtomicBoolean visible = new AtomicBoolean(); host.onActivity(activity -> {
            WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(activity.getWindow().getDecorView());
            visible.set(insets != null && insets.isVisible(WindowInsetsCompat.Type.ime()));
        }); return visible.get();
    }
    private boolean queryAndResultsVisible() {
        AtomicBoolean visible = new AtomicBoolean(); host.onActivity(activity -> visible.set(fullyVisible(query(activity)) && fullyVisible(viewport(activity))
                && partiallyVisible(activity.getWindow().getDecorView().findViewWithTag("record-search-result-1"))));
        return visible.get();
    }
    private void awaitVisibleQueryAndResults(String message) {
        try { await(this::queryAndResultsVisible, message); }
        catch (AssertionError failure) {
            String diagnostic = visibilityDiagnostic();
            try { captureDiagnosticIfSafe(); }
            catch (Exception captureFailure) { failure.addSuppressed(captureFailure); }
            throw new AssertionError(message + "\n" + diagnostic, failure);
        }
    }
    private String visibilityDiagnostic() {
        if (host == null) return "Visibility diagnostic unavailable: fixture already closed";
        AtomicReference<String> diagnostic = new AtomicReference<>(""); host.onActivity(activity -> {
            DesignUi.Screen page = screen(activity); View decor = activity.getWindow().getDecorView();
            ScrollView results = viewport(activity); Rect window = new Rect(); decor.getWindowVisibleDisplayFrame(window);
            diagnostic.set("isolatedPackage=" + activity.getPackageName() + " lifecycle=" + activity.getLifecycle().getCurrentState() + " windowFocused=" + activity.hasWindowFocus()
                    + " windowFrame=" + window + "\nquery=" + describe(query(activity)) + "\nviewport=" + describe(results)
                    + "\nsecondResult=" + describe(decor.findViewWithTag("record-search-result-1"))
                    + "\nouter=" + describe(page.scroll) + " outerScrollY=" + page.scroll.getScrollY()
                    + " innerScrollY=" + (results == null ? "missing" : results.getScrollY()) + " contentHeight=" + page.content.getHeight()
                    + "\nroot=" + describe(page.root) + " rootPadding=" + page.root.getPaddingLeft() + "," + page.root.getPaddingTop() + "," + page.root.getPaddingRight() + "," + page.root.getPaddingBottom()
                    + "\nviewportInsets=" + imeDescription(results) + " rootInsets=" + imeDescription(page.root) + " decorInsets=" + imeDescription(decor));
        }); return diagnostic.get();
    }
    private void captureDiagnosticIfSafe() throws Exception {
        if (safeToCapture()) capture("synthetic-bounded-food-ime-failure-" + SystemClock.uptimeMillis() + ".png");
    }
    private boolean safeToCapture() {
        if (host == null || host.getState() != Lifecycle.State.RESUMED || !"com.daniel.health.morrow.e2e".equals(context.getPackageName())) return false;
        AtomicBoolean focused = new AtomicBoolean(); host.onActivity(activity -> focused.set(activity.hasWindowFocus()
                && "com.daniel.health.morrow.e2e".equals(activity.getPackageName())));
        return focused.get();
    }
    private static String describe(View view) {
        if (view == null) return "missing"; Rect visible = new Rect(); boolean hasVisible = view.getGlobalVisibleRect(visible);
        int[] location = new int[2]; view.getLocationOnScreen(location);
        return "shown=" + view.isShown() + " visibility=" + view.getVisibility() + " measured=" + view.getMeasuredWidth() + "x" + view.getMeasuredHeight()
                + " size=" + view.getWidth() + "x" + view.getHeight() + " screenOrigin=" + location[0] + "," + location[1]
                + " globalVisible=" + hasVisible + ":" + visible + " fullyVisible=" + fullyVisible(view);
    }
    private static String imeDescription(View view) {
        if (view == null) return "missing"; WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(view);
        return insets == null ? "unavailable" : "visible=" + insets.isVisible(WindowInsetsCompat.Type.ime()) + ",bottom=" + insets.getInsets(WindowInsetsCompat.Type.ime()).bottom;
    }
    private static EditText query(RecordActivity activity) { return activity.getWindow().getDecorView().findViewWithTag("record-input-query"); }
    private static ScrollView viewport(RecordActivity activity) { return activity.getWindow().getDecorView().findViewWithTag("record-search-viewport"); }
    private static DesignUi.Screen screen(RecordActivity activity) {
        try { Field field = RecordActivity.class.getDeclaredField("screen"); field.setAccessible(true); return (DesignUi.Screen) field.get(activity); }
        catch (Exception failure) { throw new AssertionError(failure); }
    }
    private static void assertCap(ScrollView viewport) {
        assertTrue(viewport.getHeight() > 0); assertTrue("Food card is capped even while the IME is visible", viewport.getHeight() <= DesignUi.dp(viewport.getContext(), 320));
    }
    private static void assertQueryAndResultsVisible(RecordActivity activity) {
        assertTrue("The complete query input must remain visible above the keyboard", fullyVisible(query(activity)));
        assertTrue("The result viewport must not be clipped below the keyboard", fullyVisible(viewport(activity)));
        assertTrue("The card should show more than a sliver of the first result", partiallyVisible(activity.getWindow().getDecorView().findViewWithTag("record-search-result-1")));
    }
    private static boolean fullyVisible(View view) {
        if (view == null || !view.isShown() || view.getHeight() == 0) return false;
        Rect visible = new Rect(), window = new Rect(); view.getWindowVisibleDisplayFrame(window);
        int[] location = new int[2]; view.getLocationOnScreen(location);
        Rect bounds = new Rect(location[0], location[1], location[0] + view.getWidth(), location[1] + view.getHeight());
        // EditText can expand its global visible rectangle for compound padding/labels.
        // Assert that its actual laid-out bounds are unclipped, not that both rectangles are identical.
        return view.getGlobalVisibleRect(visible) && visible.contains(bounds) && window.contains(bounds);
    }
    private static boolean partiallyVisible(View view) {
        if (view == null || !view.isShown()) return false; Rect visible = new Rect();
        return view.getGlobalVisibleRect(visible) && visible.height() >= DesignUi.dp(view.getContext(), 20);
    }
    private static Rect visibleBounds(View view) {
        assertNotNull(view); Rect rectangle = new Rect(); assertTrue(view.getGlobalVisibleRect(rectangle)); assertTrue(rectangle.height() > 0); return rectangle;
    }
    private static void tap(Rect rectangle) {
        long down = SystemClock.uptimeMillis();
        for (int action : new int[]{MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP}) {
            MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, rectangle.exactCenterX(), rectangle.exactCenterY(), 0);
            event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
            try { assertTrue(InstrumentationRegistry.getInstrumentation().getUiAutomation().injectInputEvent(event, true)); }
            finally { event.recycle(); }
            SystemClock.sleep(80);
        }
    }
    private void capture(String name) throws Exception {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("boundedFoodScreenshots"))) return;
        if (!safeToCapture()) return; idleFor(200); if (!safeToCapture()) return;
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot(); assertNotNull(bitmap);
        File directory = context.getExternalFilesDir("bounded-food-layout");
        assertNotNull("Synthetic screenshots need the isolated test package's external files directory", directory);
        try (FileOutputStream out = new FileOutputStream(new File(directory, name))) { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)); }
        finally { bitmap.recycle(); }
    }
    private static void await(BooleanSupplier ready, String message) {
        long end = SystemClock.uptimeMillis() + 8000;
        do { if (ready.getAsBoolean()) return; idleFor(50); } while (SystemClock.uptimeMillis() < end); fail(message);
    }
    private static void idleFor(long millis) { SystemClock.sleep(millis); InstrumentationRegistry.getInstrumentation().waitForIdleSync(); }
    private static void main(Runnable action) { InstrumentationRegistry.getInstrumentation().runOnMainSync(action); }
    private static JsonObject food(int index, int offset) {
        JsonObject food = new JsonObject(); food.addProperty("id", index + offset + 1); food.addProperty("name", "합성 음식 " + (index + offset + 1));
        food.addProperty("baseUnit", "g"); food.addProperty("baseAmount", 100); food.addProperty("servingWeight", 150 + index);
        food.addProperty("calories", 200); food.addProperty("carbohydrate", 30); food.addProperty("protein", 5); food.addProperty("fat", 2); food.addProperty("nutritionComplete", true); return food;
    }
    private static final class MemoryStore implements SessionStore {
        private SessionSnapshot current;
        public synchronized SessionSnapshot current() { return current; }
        public synchronized void replace(SessionSnapshot value) { current = value; }
        public synchronized boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot value) { if (current == null || !current.sameTokens(expected)) return false; current = value; return true; }
        public synchronized boolean clearIfCurrent(SessionSnapshot expected) { if (current == null || !current.sameTokens(expected)) return false; current = null; return true; }
        public synchronized SessionSnapshot clear() { SessionSnapshot previous = current; current = null; return previous; }
        public boolean lastClearWasPersistent() { return true; }
    }
}
