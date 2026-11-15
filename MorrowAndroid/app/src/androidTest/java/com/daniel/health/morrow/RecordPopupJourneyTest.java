package com.daniel.health.morrow;

import android.app.Activity;
import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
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
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import com.daniel.health.morrow.remote.MissionCollectionMemoryGateway;
import com.daniel.health.morrow.ui.DesignUi;
import com.daniel.health.morrow.ui.DesignUi.SegmentControl;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.File;
import java.io.FileOutputStream;
import java.net.InetAddress;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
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
import static androidx.test.espresso.Espresso.closeSoftKeyboard;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;

/** Production home and modal editors, with only disposable in-memory sessions and
 * explicitly enumerated synthetic loopback endpoints. No user data or AI is accessed. */
@RunWith(AndroidJUnit4.class)
public final class RecordPopupJourneyTest {
    private Context context;
    private MockWebServer server;
    private Fixture fixture;
    private MissionCollectionMemoryGateway memory;
    private ActivityScenario<LiveActivity> scenario;
    private LiveActivity home;

    @Before public void isolateHomeAndEditorFromTheRealAccount() throws Exception {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED); assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
        fixture = new Fixture(); server = new MockWebServer(); server.setDispatcher(fixture);
        server.start(InetAddress.getByName("127.0.0.1"), 0);
        memory = new MissionCollectionMemoryGateway(server.url("/").newBuilder().host("127.0.0.1").build().toString());
        main(memory::install);
    }

    @After public void closeOnlySyntheticWindowsAndRestoreTheGateway() throws Exception {
        if (context == null || !"com.daniel.health.morrow.e2e".equals(context.getPackageName())) return;
        if (fixture != null) fixture.releaseSave.countDown();
        try {
            main(() -> {
                for (Activity activity : new ArrayList<>(ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)))
                    if (activity instanceof RecordActivity) activity.finish();
            });
            if (scenario != null) scenario.close();
        } finally {
            try { if (memory != null) main(memory::discard); }
            finally { if (server != null) server.shutdown(); }
        }
        assertEquals("Only explicitly allowed local fixture routes may be called", 0, fixture.unexpected.get());
        assertEquals("Opening an editor must not create a mission or send health data to AI", 0, fixture.missions.ensures.get());
        assertEquals("The fixture may never mutate mission state", 0, fixture.missions.completes.get());
    }

    @Test public void allThreeFormsAreTranslucentPopupsWithCenteredFixedDatesOverTheSameHome() throws Exception {
        launch();
        for (String type : new String[]{"FOOD", "EXERCISE", "WEIGHT"}) {
            open(type);
            main(() -> {
                RecordActivity popup = popup(); assertNotNull(popup);
                View root = root(popup), surface = required(root, "record-popup-surface");
                assertNotNull(required(root, "record-popup-root"));
                assertNotNull(required(root, "record-popup-scrim"));
                assertCenteredDate(popup, fixture.missions.day.get().toString());
                assertEquals(type, popup.getIntent().getStringExtra("type"));
                assertEquals("기록 팝업 닫기", required(root, "record-back").getContentDescription().toString());
                assertNull(exactText(root, "식사 남기기")); assertNull(exactText(root, "활동 남기기"));
                assertNull(exactText(root, "체중 기록"));
                assertNull(exactText(root, "저장 완료 후 내 기록에 반영됩니다."));
                assertNull(exactText(root, "측정한 체중을 눈금에 맞춰주세요."));
                TypedArray attributes = popup.getTheme().obtainStyledAttributes(new int[]{android.R.attr.windowIsTranslucent});
                try { assertTrue("The production home must remain visible beneath the modal", attributes.getBoolean(0, false)); }
                finally { attributes.recycle(); }
                Rect bounds = new Rect(); assertTrue(surface.getGlobalVisibleRect(bounds));
                View outer = required(root, "record-popup-root");
                assertTrue("A popup must leave visible home content above it", bounds.top > DesignUi.dp(popup, 12));
                assertTrue("The surface must not become an opaque full-screen page", surface.getHeight() <= outer.getHeight() * .89f + DesignUi.dp(popup, 4));
                assertTrue("A visible side margin distinguishes the modal from a new page", bounds.left >= DesignUi.dp(popup, 8));
                assertHomeBehindPopup();
            });
            if ("WEIGHT".equals(type)) await(this::weightReady, "Synthetic existing weight must finish loading");
            capture("record-popup-" + type.toLowerCase(Locale.ROOT) + ".png");
            main(() -> assertTrue(required(root(popup()), "record-back").performClick()));
            awaitHome();
        }
        assertEquals(0, fixture.submitted.size());
    }

    @Test public void tappingTheOutsideScrimClosesACleanPopupWithoutReplacingHome() {
        launch(); open("FOOD");
        main(() -> assertTrue(required(root(popup()), "record-popup-scrim").performClick()));
        awaitHome(); assertEquals(0, fixture.submitted.size());
    }

    @Test public void outsideAndCloseIconShareTheUnsavedDraftConfirmation() {
        launch(); open("FOOD"); mode(2); text("name", "저장하지 않을 합성 음식");
        main(() -> assertTrue(required(root(popup()), "record-popup-scrim").performClick()));
        onView(withId(android.R.id.button2)).perform(click());
        main(() -> {
            assertEquals("저장하지 않을 합성 음식", ((EditText) required(root(popup()), "record-input-name")).getText().toString());
            assertHomeBehindPopup(); assertTrue(required(root(popup()), "record-back").performClick());
        });
        onView(withId(android.R.id.button1)).perform(click());
        awaitHome(); assertEquals(0, fixture.submitted.size());
    }

    @Test public void confirmedFoodSaveReturnsToTheSameHistoricalHomeAndRefreshesOnlyTheFixture() {
        launch(); LocalDate selected = fixture.missions.day.get().minusDays(2); select(selected);
        open("FOOD"); mode(2); fillFood();
        onView(withTagValue(is((Object) "record-save"))).perform(scrollTo(), click());
        awaitHome();
        await(() -> homeReady(selected), "Confirmed fake record should refresh the selected historical home");
        assertEquals(1, fixture.submitted.size());
        assertEquals("POST /api/members/17/foods", fixture.writePaths.get(0));
        assertEquals(selected.toString(), fixture.submitted.get(0).get("date").getAsString());
        main(() -> {
            assertEquals(selected, state(home).selected);
            assertSame(home, resumedHome());
            assertNotNull(exactText(root(home), "합성 팝업 음식"));
            assertNull(root(home).findViewWithTag("record-popup-root"));
        });
    }

    @Test public void pendingSaveBlocksOutsideCloseCloseIconSystemBackAndDuplicateSave() {
        fixture.holdSave = true; launch(); open("FOOD"); mode(2); fillFood();
        onView(withTagValue(is((Object) "record-save"))).perform(scrollTo(), click());
        await(() -> fixture.submitted.size() == 1, "The controlled fake save must reach the loopback server");
        main(() -> {
            RecordActivity current = popup(); assertNotNull(current);
            assertFalse(required(root(current), "record-save").isEnabled());
            assertEquals("저장 중…", ((TextView) required(root(current), "record-save")).getText().toString());
            assertNull(exactText(root(current), "중복 저장을 방지하기 위해 결과를 기다리고 있어요."));
            assertFalse(required(root(current), "record-input-name").isEnabled());
            required(root(current), "record-popup-scrim").performClick();
            required(root(current), "record-back").performClick();
            current.getOnBackPressedDispatcher().onBackPressed();
            required(root(current), "record-save").performClick();
            assertFalse(current.isFinishing()); assertHomeBehindPopup();
        });
        assertEquals("A pending save must never be submitted twice", 1, fixture.submitted.size());
        fixture.releaseSave.countDown(); awaitHome(); assertEquals(1, fixture.submitted.size());
    }

    @Test public void editorRecreationRetainsManualDraftDateAndUnderlyingHomeInstance() {
        launch(); LocalDate selected = fixture.missions.day.get().minusDays(3); select(selected);
        open("FOOD"); mode(2); fillFood();
        AtomicReference<RecordActivity> previous = new AtomicReference<>();
        main(() -> { previous.set(popup()); previous.get().recreate(); });
        await(() -> onMainBoolean(() -> popup() != null && popup() != previous.get()), "The popup should recreate without replacing its home");
        idle();
        main(() -> {
            RecordActivity current = popup(); assertCenteredDate(current, selected.toString());
            assertEquals(2, ((SegmentControl) required(root(current), "record-entry-mode")).getSelectedIndex());
            assertEquals("합성 팝업 음식", ((EditText) required(root(current), "record-input-name")).getText().toString());
            assertEquals("140", ((EditText) required(root(current), "record-input-amount")).getText().toString());
            assertEquals("8", ((EditText) required(root(current), "record-input-fat")).getText().toString());
            assertHomeBehindPopup();
        });
        assertEquals(0, fixture.submitted.size());
    }

    @Test public void keyboardShrinksThePopupBodyWithoutHidingTheDateAndSaveRemainsReachable() {
        launch(); open("FOOD"); mode(2);
        AtomicInteger originalHeight = new AtomicInteger(), keyboardHeaderTop = new AtomicInteger();
        main(() -> {
            RecordActivity current = popup(); originalHeight.set(required(root(current), "record-popup-surface").getHeight());
            EditText input = required(root(current), "record-input-name"); input.requestFocus();
            ((InputMethodManager) current.getSystemService(Context.INPUT_METHOD_SERVICE)).showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
        });
        await(() -> onMainBoolean(() -> {
            RecordActivity current = popup(); if (current == null) return false;
            WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(current.getWindow().getDecorView());
            return insets != null && insets.isVisible(WindowInsetsCompat.Type.ime());
        }), "The synthetic editor keyboard should open");
        idle();
        main(() -> {
            RecordActivity current = popup(); View surface = required(root(current), "record-popup-surface");
            assertTrue("The popup body must shrink above the keyboard", surface.getHeight() < originalHeight.get());
            assertCenteredDate(current, fixture.missions.day.get().toString());
            TextView date = required(root(current), "record-date-context");
            Rect visible = new Rect(); assertTrue(date.getGlobalVisibleRect(visible));
            // Global screen rectangles can round one physical pixel at fractional display densities.
            assertTrue("The fixed header must remain fully visible", Math.abs(date.getHeight() - visible.height()) <= 1);
            keyboardHeaderTop.set(visible.top);
            assertFalse("The date belongs to the fixed header, not the scrolling form", hasScrollAncestor(date, surface));
            EditText focused = required(root(current), "record-input-name");
            assertTrue(focused.hasFocus()); assertTrue(focused.getGlobalVisibleRect(new Rect()));
        });
        onView(withTagValue(is((Object) "record-save"))).perform(scrollTo());
        main(() -> {
            RecordActivity current = popup();
            WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(current.getWindow().getDecorView());
            assertNotNull(insets); assertTrue("Save must be reachable before dismissing the keyboard", insets.isVisible(WindowInsetsCompat.Type.ime()));
            View save = required(root(current), "record-save"); Rect visible = new Rect();
            assertTrue(save.getGlobalVisibleRect(visible));
            assertTrue(visible.height() >= DesignUi.dp(current, 40));
            assertTrue("The entire save touch target must be visible above the keyboard", Math.abs(save.getHeight() - visible.height()) <= 1);
            assertTrue("The save touch target must not be clipped horizontally", Math.abs(save.getWidth() - visible.width()) <= 1);
            TextView date = required(root(current), "record-date-context"); Rect header = new Rect();
            assertTrue(date.getGlobalVisibleRect(header));
            assertTrue("Scrolling the form must not move the fixed date header", Math.abs(keyboardHeaderTop.get() - header.top) <= 1);
        });
        closeSoftKeyboard();
        await(() -> onMainBoolean(() -> {
            RecordActivity current = popup(); if (current == null) return false;
            WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(current.getWindow().getDecorView());
            View surface = required(root(current), "record-popup-surface");
            return insets != null && !insets.isVisible(WindowInsetsCompat.Type.ime())
                    && Math.abs(surface.getHeight() - originalHeight.get()) <= DesignUi.dp(current, 2);
        }), "Closing the keyboard should restore the popup height after inset animation");
        idle();
        main(() -> assertCenteredDate(popup(), fixture.missions.day.get().toString()));
        assertEquals(0, fixture.submitted.size());
    }

    @Test public void tappingAnExistingMealStillEditsItsSavedIdAndDateInsideThePopup() {
        launch(); LocalDate selected = fixture.missions.day.get().minusDays(1); select(selected);
        main(() -> assertTrue(required(root(home), "meal-record-701").performClick()));
        awaitPopup();
        main(() -> {
            RecordActivity current = popup(); assertCenteredDate(current, selected.toString());
            JsonObject existing = JsonParser.parseString(current.getIntent().getStringExtra("record")).getAsJsonObject();
            assertEquals(701, existing.get("id").getAsLong());
            assertEquals(selected.toString(), existing.get("date").getAsString());
            assertEquals("현미밥과 닭가슴살", ((EditText) required(root(current), "record-input-name")).getText().toString());
            assertHomeBehindPopup();
        });
        assertEquals(0, fixture.submitted.size());
    }

    private void launch() {
        scenario = ActivityScenario.launch(LiveActivity.class); scenario.onActivity(activity -> home = activity);
        await(() -> homeReady(fixture.missions.day.get()), "The synthetic home should be ready");
    }
    private void select(LocalDate date) {
        main(() -> state(home).select(date)); await(() -> homeReady(date), "The synthetic historical day should load");
    }
    private boolean homeReady(LocalDate date) { return onMainBoolean(() -> {
        if (home == null) return false; LiveState current = state(home);
        return !current.loading && current.member != null && current.missionCollection != null && !current.missionBusy
                && current.dayRecord != null && date.toString().equals(current.dayRecord.get("date").getAsString());
    }); }
    private void open(String type) {
        main(() -> assertTrue(required(root(home), "home-record-" + type.toLowerCase(Locale.ROOT)).performClick())); awaitPopup();
    }
    private void awaitPopup() { await(() -> onMainBoolean(() -> popup() != null), "The home action should open a modal editor"); idle(); }
    private void awaitHome() {
        await(() -> onMainBoolean(() -> popup() == null && resumedHome() == home), "Closing the popup should resume the same home");
        idle(); main(() -> { assertFalse(home.isDestroyed()); assertFalse(home.isFinishing()); assertSame(home, resumedHome()); });
    }
    private boolean weightReady() { return onMainBoolean(() -> {
        RecordActivity current = popup(); if (current == null) return false;
        View save = root(current).findViewWithTag("record-save"); return save != null && save.isEnabled();
    }); }
    private void mode(int index) { main(() -> assertTrue(((SegmentControl) required(root(popup()), "record-entry-mode")).getChildAt(index).performClick())); idle(); }
    private void text(String key, String value) { main(() -> ((EditText) required(root(popup()), "record-input-" + key)).setText(value)); }
    private void fillFood() {
        text("name", "합성 팝업 음식"); text("amount", "140"); text("calories", "280");
        text("carbohydrate", "30"); text("protein", "20"); text("fat", "8");
    }
    private void assertHomeBehindPopup() {
        assertNotNull(home); assertFalse(home.isDestroyed()); assertFalse(home.isFinishing());
        assertEquals("The translucent modal leaves the existing home STARTED, not destroyed or stopped", Lifecycle.State.STARTED, home.getLifecycle().getCurrentState());
        assertNotNull(required(root(home), "home-record-calendar"));
        assertNotNull(required(root(home), "home-intake-card"));
        assertEquals(0, state(home).tab);
    }
    private static void assertCenteredDate(RecordActivity activity, String expected) {
        View surface = required(root(activity), "record-popup-surface");
        TextView date = required(root(activity), "record-date-context");
        assertEquals(expected, date.getText().toString()); assertTrue(date.isShown());
        assertFalse(date.isClickable()); assertFalse(date.isFocusable());
        int[] datePosition = new int[2], surfacePosition = new int[2];
        date.getLocationOnScreen(datePosition); surface.getLocationOnScreen(surfacePosition);
        assertEquals("The date must be centered independently of the close icon", surfacePosition[0] + surface.getWidth() / 2f,
                datePosition[0] + date.getWidth() / 2f, DesignUi.dp(activity, 2));
        assertTrue("The date must stay in the upper fixed header", datePosition[1] < surfacePosition[1] + DesignUi.dp(activity, 80));
    }
    private void capture(String name) throws Exception {
        // A preceding pending-save test may have shown a short toast in the composed window.
        SystemClock.sleep(2500);
        idle(); Bitmap pixels = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull("A composed screenshot must include both the home and popup windows", pixels);
        try (FileOutputStream output = new FileOutputStream(new File(context.getCacheDir(), name))) {
            assertTrue(pixels.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { pixels.recycle(); }
    }
    private static boolean hasScrollAncestor(View view, View stop) {
        for (android.view.ViewParent parent = view.getParent(); parent != null && parent != stop; parent = parent.getParent())
            if (parent instanceof ScrollView) return true;
        return false;
    }
    private static RecordActivity popup() {
        for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED))
            if (activity instanceof RecordActivity) return (RecordActivity) activity;
        return null;
    }
    private static LiveActivity resumedHome() {
        for (Activity activity : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED))
            if (activity instanceof LiveActivity) return (LiveActivity) activity;
        return null;
    }
    private static LiveState state(LiveActivity activity) { return new ViewModelProvider(activity).get(LiveState.class); }
    private static View root(Activity activity) { return activity.getWindow().getDecorView(); }
    @SuppressWarnings("unchecked") private static <T extends View> T required(View root, String tag) {
        T result = root.findViewWithTag(tag); assertNotNull("Missing view: " + tag, result); return result;
    }
    private static TextView exactText(View view, String text) {
        if (view instanceof TextView && text.contentEquals(((TextView) view).getText())) return (TextView) view;
        if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++) {
            TextView found = exactText(((ViewGroup) view).getChildAt(index), text); if (found != null) return found;
        }
        return null;
    }
    private static boolean onMainBoolean(BooleanSupplier condition) {
        AtomicBoolean value = new AtomicBoolean(); main(() -> value.set(condition.getAsBoolean())); return value.get();
    }
    private static void await(BooleanSupplier condition, String failure) {
        long deadline = SystemClock.uptimeMillis() + 10_000;
        do { if (condition.getAsBoolean()) return; SystemClock.sleep(25); } while (SystemClock.uptimeMillis() < deadline);
        fail(failure);
    }
    private static void main(Runnable task) { InstrumentationRegistry.getInstrumentation().runOnMainSync(task); }
    private static void idle() { InstrumentationRegistry.getInstrumentation().waitForIdleSync(); }

    private static final class Fixture extends Dispatcher {
        final MissionCollectionFixture missions = new MissionCollectionFixture();
        final AtomicInteger unexpected = new AtomicInteger();
        final List<JsonObject> submitted = new CopyOnWriteArrayList<>();
        final List<String> writePaths = new CopyOnWriteArrayList<>();
        final CountDownLatch releaseSave = new CountDownLatch(1);
        volatile boolean holdSave;
        @Override public MockResponse dispatch(RecordedRequest request) {
            String path = request.getRequestUrl().encodedPath(), method = request.getMethod();
            if ("POST".equals(method) && "/api/members/17/foods".equals(path)) {
                JsonObject body = JsonParser.parseString(request.getBody().readUtf8()).getAsJsonObject();
                submitted.add(body.deepCopy()); writePaths.add(method + " " + path);
                if (holdSave) try { if (!releaseSave.await(10, TimeUnit.SECONDS)) return error(); }
                    catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); return error(); }
                JsonObject record = body.deepCopy(); record.addProperty("id", 902);
                record.addProperty("foodName", body.get("foodName").getAsString());
                return json(record).setResponseCode(201);
            }
            if (!"GET".equals(method)) { unexpected.incrementAndGet(); return error(); }
            if (path.equals("/api/members/17")) {
                JsonObject member = new JsonObject(); member.addProperty("id", 17); member.addProperty("profileCompleted", true);
                member.addProperty("dailyCalorieGoal", 2000); member.addProperty("goalWeight", 60); member.addProperty("initialWeight", 65); return json(member);
            }
            if (path.equals("/api/members/17/daily-records")) return json(daily(request.getRequestUrl().queryParameter("date")));
            if (path.equals("/api/members/17/weights/latest")) {
                String before = request.getRequestUrl().queryParameter("beforeDate");
                return json(weight(before == null ? missions.day.get().minusDays(1).toString() : LocalDate.parse(before).minusDays(1).toString()));
            }
            if (path.equals("/api/members/17/gamification/progress")) {
                JsonObject progress = new JsonObject(); progress.addProperty("currentStreak", 2); progress.addProperty("longestStreak", 7); return json(progress);
            }
            if (path.equals("/api/members/17/records/calendar")) { JsonObject calendar = new JsonObject(); calendar.add("days", new JsonArray()); return json(calendar); }
            if (path.equals("/api/members/17/statistics") || path.equals("/api/members/17/health-summary")) return json(new JsonObject());
            if (path.equals("/api/members/17/daily-missions/today/collection") || path.equals("/api/members/17/workout-plans")) return missions.dispatch(request);
            unexpected.incrementAndGet(); return error();
        }
        private JsonObject daily(String date) {
            JsonObject daily = new JsonObject(); daily.addProperty("date", date);
            JsonArray foods = new JsonArray(); JsonObject food = new JsonObject();
            food.addProperty("id", 701); food.addProperty("foodName", "현미밥과 닭가슴살");
            food.addProperty("mealType", "LUNCH"); food.addProperty("date", date); food.addProperty("calories", 620);
            food.addProperty("amount", 210); food.addProperty("carbohydrate", 70); food.addProperty("protein", 38); food.addProperty("fat", 18); foods.add(food);
            for (JsonObject submittedRecord : submitted) if (date.equals(submittedRecord.get("date").getAsString())) {
                JsonObject saved = submittedRecord.deepCopy(); saved.addProperty("id", 902); foods.add(saved);
            }
            daily.add("foods", foods); daily.add("exercises", new JsonArray()); daily.add("weight", weight(date));
            JsonObject nutrition = new JsonObject();
            String[] source = {"calories", "carbohydrate", "protein", "fat"};
            for (String key : source) {
                double total = 0;
                for (com.google.gson.JsonElement element : foods) total += element.getAsJsonObject().get(key).getAsDouble();
                nutrition.addProperty("calories".equals(key) ? "totalCalories" : key, total);
            }
            daily.add("nutritionSummary", nutrition);
            JsonObject exercise = new JsonObject(); exercise.addProperty("totalDuration", 40); exercise.addProperty("totalCaloriesBurned", 385); daily.add("exerciseSummary", exercise);
            return daily;
        }
        private static JsonObject weight(String date) { JsonObject weight = new JsonObject(); weight.addProperty("id", 901); weight.addProperty("date", date); weight.addProperty("weight", 62.2); return weight; }
        private static MockResponse json(JsonObject body) { return new MockResponse().setHeader("Content-Type", "application/json").setBody(body.toString()); }
        private static MockResponse error() { return new MockResponse().setResponseCode(422).setHeader("Content-Type", "application/json").setBody("{\"message\":\"합성 팝업 검사 오류\"}"); }
    }
}
