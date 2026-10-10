package com.daniel.health.morrow.remote;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.EditText;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.UiController;
import androidx.test.espresso.ViewAction;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.RecordActivity;
import com.daniel.health.morrow.ui.FoodNutritionCard;
import com.daniel.health.morrow.ui.IconButton;
import com.daniel.health.morrow.ui.IconView;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.time.LocalDate;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.hamcrest.Matcher;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;

/**
 * Actual editor with a disposable, in-memory session only. No HTTP, authentication, database,
 * persistent session/preferences, app-data clearing, or device settings are used or modified.
 * The existing process gateway is restored after this test's ActivityScenario is closed.
 */
@RunWith(AndroidJUnit4.class)
public final class FoodEditorPreviewJourneyTest {
    private static final String TEST_SERVER = "http://10.0.2.2:18090/";
    private static final String AMOUNT_TAG = "record-input-amount";
    private static final String CARD_TAG = "food-nutrition-preview";
    private static final String REMOVED_COPY = "입력한 양에 맞춰 서버에서 영양소를 계산해요";
    private ActivityScenario<RecordActivity> scenario;
    private MemoryStore store;
    private Field instanceField;
    private HealthGateway previousGateway;
    private boolean fixtureInstalled;

    @Before public void installMemoryOnlyFixtureAndOpenActualFoodEditor() throws Exception {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("Only the disposable package may run this fixture",
                "com.daniel.health.morrow.e2e", target.getPackageName());
        assertEquals(TEST_SERVER, BuildConfig.API_BASE_URL);
        assertFalse("Fixture must not configure Google Maps", BuildConfig.MAPS_CONFIGURED);

        store = new MemoryStore();
        long now = System.currentTimeMillis();
        store.replace(new SessionSnapshot("food-editor-memory-fixture", 17,
                "synthetic-access-never-sent", "synthetic-refresh-never-sent",
                now + 60 * 60 * 1000, now + 2 * 60 * 60 * 1000, member(2000)));
        Handler main = new Handler(Looper.getMainLooper());
        HealthGateway fixtureGateway = new HealthGateway(TEST_SERVER, true, store, main::post);
        assertEquals(TEST_SERVER, fixtureGateway.getBaseUrl());
        instanceField = HealthGateway.class.getDeclaredField("instance");
        instanceField.setAccessible(true);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            try {
                previousGateway = (HealthGateway) instanceField.get(null);
                instanceField.set(null, fixtureGateway);
                fixtureInstalled = true;
            } catch (IllegalAccessException exception) {
                throw new AssertionError(exception);
            }
        });

        Intent editor = new Intent(target, RecordActivity.class);
        editor.putExtra("type", "FOOD");
        editor.putExtra("date", LocalDate.now().toString());
        editor.putExtra("record", originalRecord().toString());
        scenario = ActivityScenario.launch(editor);
    }

    @After public void closeOnlyFixtureActivityAndRestoreGateway() {
        try {
            if (scenario != null) scenario.close();
        } finally {
            if (fixtureInstalled) {
                InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                    try {
                        instanceField.set(null, previousGateway);
                        fixtureInstalled = false;
                    } catch (IllegalAccessException exception) {
                        throw new AssertionError(exception);
                    }
                });
            }
            // This clears only this test's Java object, not AndroidSessionStore or device data.
            if (store != null) store.clear();
        }
    }

    @Test public void arrowAndActualTextWatcherUpdateSameCardWithoutLosingFieldOrCursor() {
        assertNutrient("calories", "amount", "248 kcal");
        assertNutrient("protein", "amount", "5 g");
        scenario.onActivity(activity -> {
            View root = activity.getWindow().getDecorView();
            View back = required(root, "record-back");
            assertTrue("Back must be an icon button", back instanceof IconButton);
            assertEquals("기록 화면 나가기", back.getContentDescription().toString());
            assertEquals(1, ((ViewGroup) back).getChildCount());
            assertTrue(((ViewGroup) back).getChildAt(0) instanceof IconView);
            assertNoRemovedCopy(root);

            EditText amount = amount(root);
            View card = required(root, CARD_TAG);
            View calorieText = required(root, FoodNutritionCard.tag("calories", "amount"));
            View calorieBar = required(root, FoodNutritionCard.tag("calories", "bar"));
            assertTrue(amount.requestFocus());
            amount.setSelection(1);
            // A real Editable insertion invokes the installed activity TextWatcher synchronously.
            amount.getText().insert(1, "2"); // Saved 150 -> typed 1250.
            assertEquals("1250", amount.getText().toString());
            assertSame(amount, required(root, AMOUNT_TAG));
            assertSame(card, required(root, CARD_TAG));
            assertSame(calorieText, required(root, FoodNutritionCard.tag("calories", "amount")));
            assertSame(calorieBar, required(root, FoodNutritionCard.tag("calories", "bar")));
            assertTrue("Editing must retain the existing field's focus", amount.hasFocus());
            assertEquals("Editing must retain the natural insertion cursor", 2, amount.getSelectionStart());
            assertEquals(2, amount.getSelectionEnd());
        });
        assertNutrient("calories", "amount", "2067 kcal");
        assertNutrient("calories", "comparison", "하루 목표 2000 kcal · 목표 대비 103.4%");
        assertNutrient("carbohydrate", "amount", "250 g");
        assertNutrient("protein", "amount", "41.67 g");
        assertNutrient("fat", "amount", "16.67 g");
        captureLiveEditorIfRequested();
    }

    @Test public void clearingQuantityShowsUnknownAndStaysEmptyAcrossRecreation() {
        onView(withTagValue(is((Object) AMOUNT_TAG))).perform(scrollTo(), replaceText(""));
        assertUnknownNutrition();
        scenario.recreate();
        scenario.onActivity(activity -> {
            View root = activity.getWindow().getDecorView();
            assertEquals("", amount(root).getText().toString());
            assertEquals("섭취량 (ml)", amount(root).getContentDescription().toString());
            assertNoRemovedCopy(root);
        });
        assertUnknownNutrition();
        assertSourceStillSavedSnapshot();
    }

    @Test public void editedQuantityAndOriginalSnapshotSurviveActualActivityRecreation() {
        onView(withTagValue(is((Object) AMOUNT_TAG))).perform(scrollTo(), replaceText("60"));
        assertSavedSixtyMillilitrePortion();
        scenario.recreate();
        scenario.onActivity(activity -> {
            View root = activity.getWindow().getDecorView();
            assertEquals("60", amount(root).getText().toString());
            assertEquals("섭취량 (ml)", amount(root).getContentDescription().toString());
        });
        assertSavedSixtyMillilitrePortion();
        assertSourceStillSavedSnapshot();
    }

    @Test public void sameSessionProfileGoalRefreshesOnResumeWithoutRebuildingInputOrPreview() {
        AtomicReference<View> input = new AtomicReference<>(), card = new AtomicReference<>();
        scenario.onActivity(activity -> {
            View root = activity.getWindow().getDecorView();
            input.set(required(root, AMOUNT_TAG));
            card.set(required(root, CARD_TAG));
        });
        assertNutrient("calories", "comparison", "하루 목표 2000 kcal · 목표 대비 12.4%");
        scenario.moveToState(Lifecycle.State.STARTED);
        SessionSnapshot current = store.current();
        assertTrue(store.replaceIfCurrent(current, current.withMember(member(1000))));
        scenario.moveToState(Lifecycle.State.RESUMED);
        scenario.onActivity(activity -> {
            View root = activity.getWindow().getDecorView();
            assertSame(input.get(), required(root, AMOUNT_TAG));
            assertSame(card.get(), required(root, CARD_TAG));
            assertEquals("150", amount(root).getText().toString());
        });
        assertNutrient("calories", "amount", "248 kcal");
        assertNutrient("calories", "comparison", "하루 목표 1000 kcal · 목표 대비 24.8%");
        assertNutrient("protein", "comparison", "하루 목표 50 g · 목표 대비 10%");
        assertSourceStillSavedSnapshot();
    }

    private static void assertSavedSixtyMillilitrePortion() {
        assertNutrient("calories", "amount", "99 kcal");
        assertNutrient("carbohydrate", "amount", "12 g");
        assertNutrient("protein", "amount", "2 g");
        assertNutrient("fat", "amount", "0.8 g");
    }

    private static void assertUnknownNutrition() {
        String[] nutrients = {"calories", "carbohydrate", "protein", "fat"};
        String[] targets = {"2000 kcal", "250 g", "100 g", "66.7 g"};
        for (int i = 0; i < nutrients.length; i++) {
            String nutrient = nutrients[i];
            assertNutrient(nutrient, "amount", "— " + (nutrient.equals("calories") ? "kcal" : "g"));
            assertNutrient(nutrient, "comparison", "하루 목표 " + targets[i] + " · 목표 대비 —");
        }
    }

    private static void assertSourceStillSavedSnapshot() {
        onView(withTagValue(is((Object) FoodNutritionCard.SOURCE_TAG)))
                .check(matches(withText("기존 기록의 영양 기준")));
    }

    private static void assertNutrient(String nutrient, String element, String text) {
        onView(withTagValue(is((Object) FoodNutritionCard.tag(nutrient, element))))
                .check(matches(withText(text)));
    }

    /** Opt-in synthetic pixels only; normal verification does not open the soft keyboard. */
    private void captureLiveEditorIfRequested() {
        if (!"true".equalsIgnoreCase(InstrumentationRegistry.getArguments()
                .getString("foodNutritionScreenshots", "false"))) return;
        AtomicReference<View> field = new AtomicReference<>(), card = new AtomicReference<>();
        scenario.onActivity(activity -> {
            View root = activity.getWindow().getDecorView();
            field.set(required(root, AMOUNT_TAG)); card.set(required(root, CARD_TAG));
        });
        onView(withTagValue(is((Object) AMOUNT_TAG))).perform(scrollTo(), click(), awaitSoftKeyboard());
        // UI automation gives actual display pixels; positive global visibility alone misses IME overlays.
        Bitmap display = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull("Display bounds unavailable for keyboard screenshot", display);
        int displayHeight = display.getHeight();
        display.recycle();
        onView(withTagValue(is((Object) AMOUNT_TAG))).perform(fitPreviewAboveKeyboard(displayHeight));
        scenario.onActivity(activity -> {
            View root = activity.getWindow().getDecorView();
            assertSame(field.get(), required(root, AMOUNT_TAG));
            assertSame(card.get(), required(root, CARD_TAG));
            assertTrue("Preview scrolling must keep the typed amount focused", amount(root).hasFocus());
            assertCaptureGeometry(root, displayHeight);
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull("Synthetic editor screenshot unavailable", bitmap);
        try {
            File external = InstrumentationRegistry.getInstrumentation().getTargetContext().getExternalFilesDir(null);
            assertNotNull(external);
            File folder = new File(external, "food-nutrition-synthetic");
            assertTrue(folder.isDirectory() || folder.mkdirs());
            try (FileOutputStream output = new FileOutputStream(new File(folder, "food-editor-live-synthetic.png"))) {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
            }
        } catch (java.io.IOException exception) {
            throw new AssertionError("Could not save opted-in synthetic editor screenshot", exception);
        } finally {
            bitmap.recycle();
        }
        scenario.onActivity(activity -> {
            assertTrue("Capture must retain the same field's focus", field.get().hasFocus());
            assertCaptureGeometry(activity.getWindow().getDecorView(), displayHeight);
        });
    }

    private static ViewAction awaitSoftKeyboard() {
        return new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isAssignableFrom(EditText.class); }
            @Override public String getDescription() { return "Wait for the synthetic amount field's keyboard"; }
            @Override public void perform(UiController controller, View view) {
                int previousIme = -1, previousHeight = -1, stableFrames = 0;
                for (int i = 0; i < 16; i++) {
                    WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(view);
                    if (insets != null && insets.isVisible(WindowInsetsCompat.Type.ime())) {
                        int ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom;
                        int height = enclosingScroll(view).getHeight();
                        stableFrames = ime > 0 && ime == previousIme && height == previousHeight ? stableFrames + 1 : 0;
                        previousIme = ime; previousHeight = height;
                        if (stableFrames >= 2) {
                            controller.loopMainThreadForAtLeast(200);
                            return;
                        }
                    }
                    controller.loopMainThreadForAtLeast(100);
                }
                fail("Soft keyboard and layout did not stabilize for the opted-in synthetic screenshot");
            }
        };
    }

    private static ViewAction fitPreviewAboveKeyboard(int displayHeight) {
        return new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isAssignableFrom(EditText.class); }
            @Override public String getDescription() { return "Keep the live meal graph and focused quantity above the keyboard"; }
            @Override public void perform(UiController controller, View view) {
                View root = view.getRootView();
                ScrollView scroll = enclosingScroll(view);
                for (int attempt = 0; attempt < 3; attempt++) {
                    Rect viewport = usableViewport(root, scroll, displayHeight);
                    Rect portion = screenBounds(view);
                    Rect card = screenBounds(required(root, CARD_TAG));
                    Rect target = new Rect(card);
                    target.union(portion);
                    if (target.height() > viewport.height()) {
                        // If the entire card cannot fit, preserve the complete calorie row plus quantity.
                        target = screenBounds(required(root, FoodNutritionCard.tag("calories", "row")));
                        target.union(portion);
                    }
                    assertTrue("Graph and quantity cannot fit above IME: target=" + target + ", viewport=" + viewport,
                            target.height() <= viewport.height());
                    int minimumShift = target.bottom - viewport.bottom;
                    int maximumShift = target.top - viewport.top;
                    int shift = Math.max(minimumShift, Math.min(0, maximumShift));
                    if (shift != 0) scroll.scrollTo(scroll.getScrollX(), scroll.getScrollY() + shift);
                    // Let pending focus/IME scroll requests and drawing settle before measuring again.
                    controller.loopMainThreadForAtLeast(200);
                    if (captureGeometryFits(root, displayHeight)) {
                        assertCaptureGeometry(root, displayHeight);
                        assertTrue("Intentional preview scrolling must not clear amount focus", view.hasFocus());
                        return;
                    }
                }
                assertCaptureGeometry(root, displayHeight);
            }
        };
    }

    private static boolean captureGeometryFits(View root, int displayHeight) {
        ScrollView scroll = enclosingScroll(required(root, AMOUNT_TAG));
        Rect viewport = usableViewport(root, scroll, displayHeight);
        return viewport.contains(screenBounds(required(root, AMOUNT_TAG)))
                && viewport.contains(screenBounds(required(root, FoodNutritionCard.tag("calories", "row"))))
                && viewport.contains(screenBounds(required(root, FoodNutritionCard.tag("calories", "bar"))));
    }

    private static void assertCaptureGeometry(View root, int displayHeight) {
        ScrollView scroll = enclosingScroll(required(root, AMOUNT_TAG));
        Rect viewport = usableViewport(root, scroll, displayHeight);
        Rect portion = screenBounds(required(root, AMOUNT_TAG));
        Rect row = screenBounds(required(root, FoodNutritionCard.tag("calories", "row")));
        Rect bar = screenBounds(required(root, FoodNutritionCard.tag("calories", "bar")));
        assertTrue("Full quantity field must be above IME: amount=" + portion + ", viewport=" + viewport, viewport.contains(portion));
        assertTrue("Full calorie row must be above IME: row=" + row + ", viewport=" + viewport, viewport.contains(row));
        assertTrue("Full calorie bar must be above IME: bar=" + bar + ", viewport=" + viewport, viewport.contains(bar));
        Rect card = screenBounds(required(root, CARD_TAG));
        Rect visibleCard = new Rect(card);
        assertTrue(visibleCard.intersect(viewport));
        assertTrue("Most of the graph card must remain visible: card=" + card + ", viewport=" + viewport,
                visibleCard.height() >= card.height() * .75f);
    }

    private static Rect usableViewport(View root, ScrollView scroll, int displayHeight) {
        WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(root);
        assertNotNull("Actual root insets are required", insets);
        assertTrue("The screenshot must keep the keyboard open", insets.isVisible(WindowInsetsCompat.Type.ime()));
        int imeBottom = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom;
        assertTrue("Actual keyboard height is required", imeBottom > 0);
        Rect decor = screenBounds(root);
        int imeTop = Math.min(displayHeight, decor.bottom) - imeBottom;
        int barTop = decor.top + insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()).top;
        Rect viewport = screenBounds(scroll);
        viewport.left += scroll.getPaddingLeft(); viewport.right -= scroll.getPaddingRight();
        viewport.top = Math.max(viewport.top + scroll.getPaddingTop(), barTop);
        viewport.bottom = Math.min(viewport.bottom - scroll.getPaddingBottom(), imeTop);
        assertTrue("IME leaves no usable editor viewport: " + viewport, viewport.height() > 0);
        return viewport;
    }

    private static Rect screenBounds(View view) {
        int[] location = new int[2];
        view.getLocationOnScreen(location);
        assertTrue("Measured view must have a complete nonempty rectangle", view.getWidth() > 0 && view.getHeight() > 0);
        return new Rect(location[0], location[1], location[0] + view.getWidth(), location[1] + view.getHeight());
    }

    private static ScrollView enclosingScroll(View view) {
        ViewParent parent = view.getParent();
        while (parent != null) {
            if (parent instanceof ScrollView) return (ScrollView) parent;
            parent = parent.getParent();
        }
        throw new AssertionError("Actual quantity field must belong to the editor ScrollView");
    }

    private static EditText amount(View root) {
        View input = required(root, AMOUNT_TAG);
        assertTrue(input instanceof EditText);
        return (EditText) input;
    }

    private static View required(View root, String tag) {
        View result = root.findViewWithTag(tag);
        assertNotNull("Missing actual editor view " + tag, result);
        return result;
    }

    private static void assertNoRemovedCopy(View view) {
        if (view instanceof TextView) {
            String text = ((TextView) view).getText().toString();
            assertFalse("The removed server-calculation sentence must not be rendered", text.contains(REMOVED_COPY));
            assertFalse("Old unit-correction audit text must stay removed", text.contains("고형 음식 기준으로 단위 표기 보정"));
            assertNotEquals("A text back button must not remain", "뒤로", text);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) assertNoRemovedCopy(group.getChildAt(i));
        }
    }

    private static JsonObject member(int calories) {
        JsonObject member = new JsonObject();
        member.addProperty("id", 17);
        member.addProperty("profileCompleted", true);
        member.addProperty("dailyCalorieGoal", calories);
        return member;
    }

    private static JsonObject originalRecord() {
        JsonObject record = new JsonObject();
        record.addProperty("id", 41); record.addProperty("mealType", "BREAKFAST");
        record.addProperty("foodMasterId", 1); record.addProperty("foodName", "메모리 전용 기존 음식");
        record.addProperty("amount", "150"); record.addProperty("amountUnit", "ml");
        record.addProperty("calories", 248); record.addProperty("carbohydrate", "30");
        record.addProperty("protein", "5"); record.addProperty("fat", "2");
        return record;
    }

    private static final class MemoryStore implements SessionStore {
        private SessionSnapshot value;
        @Override public synchronized SessionSnapshot current() { return value; }
        @Override public synchronized void replace(SessionSnapshot next) { value = next; }
        @Override public synchronized boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next) {
            if (value == null || !value.sameTokens(expected)) return false;
            value = next; return true;
        }
        @Override public synchronized boolean clearIfCurrent(SessionSnapshot expected) {
            if (value == null || !value.sameTokens(expected)) return false;
            value = null; return true;
        }
        @Override public synchronized SessionSnapshot clear() {
            SessionSnapshot previous = value; value = null; return previous;
        }
    }
}
