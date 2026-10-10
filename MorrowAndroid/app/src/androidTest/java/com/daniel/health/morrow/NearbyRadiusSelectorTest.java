package com.daniel.health.morrow;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.UiController;
import androidx.test.espresso.ViewAction;
import androidx.test.espresso.action.GeneralSwipeAction;
import androidx.test.espresso.action.GeneralClickAction;
import androidx.test.espresso.action.Tap;
import androidx.test.espresso.action.Press;
import androidx.test.espresso.action.Swipe;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.data.NearbySearchRadius;
import com.daniel.health.morrow.data.NearbyLocationConsent;
import com.daniel.health.morrow.ui.DesignUi;
import com.daniel.health.morrow.ui.RadiusSlider;
import com.google.android.gms.maps.MapView;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.hamcrest.Matcher;
import org.junit.Before;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.*;
import static org.junit.Assert.*;

/**
 * Disposable-package inline radius-bar contracts. Synthetic gesture fixtures never obtain GPS,
 * instantiate Maps, or submit HTTP. One test follows the foreground permission gate after consent
 * without granting location permission. These fixtures are not live restaurant recommendations.
 */
@RunWith(AndroidJUnit4.class)
public final class NearbyRadiusSelectorTest {
    private static final String BANNER = "반경 바 검증 · 위치·검색 미사용";
    private static final String SLIDER_TAG = "restaurant-radius-slider";
    private static final String VALUE_TAG = "restaurant-radius-value";
    private static final int[] METERS = {100, 300, 500, 1000, 1500, 3000, 5000};
    private Context consentContext;

    @Before public void requireIsolatedTargetWithoutLocationPermission() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION));
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION));
        consentContext = context;
        clearNearbyConsent();
    }

    @After public void clearTestOwnedConsent() { clearNearbyConsent(); }

    private void clearNearbyConsent() {
        if (consentContext != null) assertTrue("Disposable nearby consent must be cleared",
                consentContext.getSharedPreferences(NearbyLocationConsent.PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit());
    }

    @Test public void allSevenInlineStopsBeforeConsentOnlyChangeRadiusAndSurviveRecreation() throws Exception {
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            if (captureRequested()) host.onActivity(NearbyRadiusSelectorTest::addFixtureBanner);
            onView(withContentDescription("검색 반경 선택")).check(matches(isEnabled()));
            assertRadiusValue(1500);
            captureBar();
            for (int index = 0; index < METERS.length; index++) {
                tapStop(index);
                assertRadiusValue(METERS[index]);
                assertNoLocationOrRequest(host, METERS[index]);
                assertRange(host, METERS[index]);
            }
            onView(withTagValue(is((Object) "choice-index-0"))).check(doesNotExist());
            onView(withText("첫 검색에 사용할 반경을 선택하세요.")).check(doesNotExist());
            host.recreate();
            assertRadiusValue(5000);
            assertRange(host, 5000);
            assertNoLocationOrRequest(host, 5000);
        }
    }

    @Test public void draggingPreviewsButCommitsOnlyOnceOnReleaseAndNotForTheSameStop() {
        List<Integer> commits = new ArrayList<>();
        AtomicInteger preview = new AtomicInteger(1500);
        try (ActivityScenario<NearbyRestaurantsActivity> host = sliderFixture(commits, preview)) {
            onSlider().perform(scrollTo(), new ViewAction() {
                @Override public Matcher<View> getConstraints() { return isDisplayed(); }
                @Override public String getDescription() { return "drag across several radius stops and release once"; }
                @Override public void perform(UiController controller, View view) {
                    RadiusSlider slider = (RadiusSlider) view;
                    long down = SystemClock.uptimeMillis();
                    inject(controller, view, down, MotionEvent.ACTION_DOWN, 4, 0);
                    inject(controller, view, down, MotionEvent.ACTION_MOVE, 0, 0);
                    assertEquals(100, preview.get());
                    assertEquals("A draft must not become the committed radius", 1500, slider.selectedMeters());
                    assertTrue("Dragging must not repeatedly commit changes", commits.isEmpty());
                    inject(controller, view, down, MotionEvent.ACTION_MOVE, 2, 0);
                    assertEquals(500, preview.get());
                    inject(controller, view, down, MotionEvent.ACTION_MOVE, 6, 0);
                    assertEquals(5000, preview.get());
                    assertTrue(commits.isEmpty());
                    inject(controller, view, down, MotionEvent.ACTION_UP, 6, 0);
                    assertEquals(Arrays.asList(5000), commits);
                    assertEquals(5000, slider.selectedMeters());
                }
            });
            tapStop(6);
            assertEquals("Tapping the selected stop must not commit again", Arrays.asList(5000), commits);
            tapStop(2);
            assertEquals(Arrays.asList(5000, 500), commits);
            assertNoLocationOrRequest(host, 1500);
        }
    }

    @Test public void beforeConsentAccessibleAdjustmentsKeepTheSameFocusedInlineControl() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            onSlider().perform(scrollTo());
            // Keyboard input leaves touch mode; do not change the device's accessibility settings.
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_TAB);
            host.onActivity(activity -> {
                RadiusSlider original = slider(activity);
                assertTrue(original.requestFocus());
                assertTrue(original.isFocused());
                assertTrue(setProgress(original, 1));
                assertEquals(300, state(activity).radiusMeters);
                assertSame("An accessible adjustment must not replace its focused control", original, slider(activity));
                assertTrue(original.isFocused());
                assertTrue(original.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null));
                assertEquals(500, state(activity).radiusMeters);
                assertSame(original, slider(activity));
                assertTrue(original.isFocused());
                assertTrue(original.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MOVE_END)));
                assertEquals(5000, state(activity).radiusMeters);
                assertSame(original, slider(activity));
                assertTrue(original.isFocused());
            });
            assertRadiusValue(5000);
            assertNoLocationOrRequest(host, 5000);
        }
    }

    @Test public void cancelledAndMultiTouchGesturesRestoreTheCommittedRadiusWithoutCallbacks() {
        List<Integer> commits = new ArrayList<>();
        AtomicInteger preview = new AtomicInteger(1500);
        try (ActivityScenario<NearbyRestaurantsActivity> host = sliderFixture(commits, preview)) {
            host.onActivity(activity -> {
                RadiusSlider slider = slider(activity);
                long down = SystemClock.uptimeMillis();
                dispatch(slider, down, MotionEvent.ACTION_DOWN, 4, 0);
                dispatch(slider, down, MotionEvent.ACTION_MOVE, 0, 0);
                assertEquals(100, preview.get());
                dispatch(slider, down, MotionEvent.ACTION_CANCEL, 0, 0);
                assertEquals(1500, preview.get());
                assertEquals(1500, slider.selectedMeters());
                assertTrue(commits.isEmpty());
                down = SystemClock.uptimeMillis();
                dispatch(slider, down, MotionEvent.ACTION_DOWN, 4, 0);
                dispatch(slider, down, MotionEvent.ACTION_MOVE, 6, 0);
                dispatchSecondPointer(slider, down, MotionEvent.ACTION_POINTER_DOWN, 6);
                assertEquals("A second finger must cancel the draft", 1500, preview.get());
                dispatchSecondPointer(slider, down, MotionEvent.ACTION_POINTER_UP, 6);
                dispatch(slider, down, MotionEvent.ACTION_UP, 6, 0);
                assertEquals(1500, slider.selectedMeters());
                assertTrue(commits.isEmpty());
            });
            tapStop(1);
            assertEquals("Cancellation must not lock the next ordinary gesture", Arrays.asList(300), commits);
            assertNoLocationOrRequest(host, 1500);
        }
    }

    @Test public void aVerticalGestureRetainsPageScrollingWithoutChangingTheRadius() {
        List<Integer> commits = new ArrayList<>();
        AtomicInteger preview = new AtomicInteger(1500);
        try (ActivityScenario<NearbyRestaurantsActivity> host = sliderFixture(commits, preview)) {
            host.onActivity(activity -> {
                ScrollView scroll = firstScroll(activity.getWindow().getDecorView());
                ViewGroup page = (ViewGroup) scroll.getChildAt(0);
                View filler = new View(activity);
                page.addView(filler, new ViewGroup.LayoutParams(-1, DesignUi.dp(activity, 1200)));
            });
            int[] before = {0}, after = {0};
            onSlider().perform(scrollTo());
            host.onActivity(activity -> before[0] = firstScroll(activity.getWindow().getDecorView()).getScrollY());
            onSlider().perform(new ViewAction() {
                @Override public Matcher<View> getConstraints() { return isDisplayed(); }
                @Override public String getDescription() { return "scroll vertically starting on the radius thumb"; }
                @Override public void perform(UiController controller, View view) {
                    int[] origin = new int[2]; view.getLocationOnScreen(origin);
                    float x = origin[0] + stopX(view, 4);
                    float fromY = origin[1] + trackY(view);
                    float toY = fromY - DesignUi.dp(view.getContext(), 110);
                    new GeneralSwipeAction(Swipe.SLOW, ignored -> new float[]{x, fromY},
                            ignored -> new float[]{x, toY}, Press.FINGER).perform(controller, view);
                    controller.loopMainThreadForAtLeast(150);
                }
            });
            host.onActivity(activity -> {
                after[0] = firstScroll(activity.getWindow().getDecorView()).getScrollY();
                assertEquals(1500, slider(activity).selectedMeters());
            });
            assertTrue("A bar must not trap a vertical page gesture", after[0] > before[0]);
            assertTrue(commits.isEmpty());
            assertEquals(1500, preview.get());
            assertNoLocationOrRequest(host, 1500);
        }
    }

    @Test public void accessibilityAndKeyboardActionsUseDiscreteStopsAndRespectBounds() {
        List<Integer> commits = new ArrayList<>();
        AtomicInteger preview = new AtomicInteger(1500);
        try (ActivityScenario<NearbyRestaurantsActivity> host = sliderFixture(commits, preview)) {
            host.onActivity(activity -> {
                RadiusSlider slider = slider(activity);
                AccessibilityNodeInfo info = slider.createAccessibilityNodeInfo();
                try {
                    AccessibilityNodeInfo.RangeInfo range = info.getRangeInfo();
                    assertNotNull("TalkBack must have a discrete slider range", range);
                    assertEquals(0f, range.getMin(), 0f);
                    assertEquals(6f, range.getMax(), 0f);
                    assertEquals(4f, range.getCurrent(), 0f);
                    assertTrue(info.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS));
                } finally { info.recycle(); }
                assertTrue(slider.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, null));
                assertEquals(1000, slider.selectedMeters());
                assertTrue(slider.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null));
                assertEquals(1500, slider.selectedMeters());
                assertTrue(setProgress(slider, 6));
                assertEquals(5000, slider.selectedMeters());
                assertFalse(slider.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null));
                assertTrue(setProgress(slider, 0));
                assertEquals(100, slider.selectedMeters());
                assertFalse(slider.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, null));
                assertFalse(slider.performAccessibilityAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId(), null));
                assertFalse(setProgress(slider, Float.NaN));
                assertFalse(setProgress(slider, Float.POSITIVE_INFINITY));
                assertEquals(100, slider.selectedMeters());
                assertTrue(slider.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT)));
                assertEquals(300, slider.selectedMeters());
                assertTrue(slider.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MOVE_END)));
                assertEquals(5000, slider.selectedMeters());
                assertTrue(slider.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MOVE_HOME)));
                assertEquals(100, slider.selectedMeters());
                assertEquals(Arrays.asList(1000, 1500, 5000, 100, 300, 5000, 100), commits);
            });
            assertNoLocationOrRequest(host, 1500);
        }
    }

    @Test public void disablingOrBackgroundingTheBarCancelsAnUncommittedGesture() {
        List<Integer> commits = new ArrayList<>();
        AtomicInteger preview = new AtomicInteger(1500);
        try (ActivityScenario<NearbyRestaurantsActivity> host = sliderFixture(commits, preview)) {
            host.onActivity(activity -> {
                RadiusSlider slider = slider(activity);
                long down = SystemClock.uptimeMillis();
                dispatch(slider, down, MotionEvent.ACTION_DOWN, 4, 0);
                dispatch(slider, down, MotionEvent.ACTION_MOVE, 6, 0);
                assertEquals(5000, preview.get());
                slider.setEnabled(false);
                dispatch(slider, down, MotionEvent.ACTION_UP, 6, 0);
                assertEquals(1500, slider.selectedMeters());
                assertEquals(1500, preview.get());
                assertTrue(commits.isEmpty());
                assertFalse(setProgress(slider, 0));
                slider.setEnabled(true);
            });
            tapStop(0);
            assertEquals(Arrays.asList(100), commits);
            assertNoLocationOrRequest(host, 1500);
        }
        // The second fixture uses the real Activity-owned bar and its lifecycle gate.
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            long down = SystemClock.uptimeMillis();
            host.onActivity(activity -> {
                dispatch(slider(activity), down, MotionEvent.ACTION_DOWN, 4, 0);
                dispatch(slider(activity), down, MotionEvent.ACTION_MOVE, 6, 0);
                assertEquals("A draft must not become Activity state", 1500, state(activity).radiusMeters);
            });
            host.moveToState(Lifecycle.State.CREATED);
            host.moveToState(Lifecycle.State.RESUMED);
            host.onActivity(activity -> dispatch(slider(activity), down, MotionEvent.ACTION_UP, 6, 0));
            assertRadiusValue(1500);
            assertNoLocationOrRequest(host, 1500);
        }
    }

    @Test public void a320DpPageKeepsTheEntireBarAndAllSevenStopsUsable() {
        List<Integer> commits = new ArrayList<>();
        AtomicInteger preview = new AtomicInteger(1500);
        try (ActivityScenario<NearbyRestaurantsActivity> host = sliderFixture(commits, preview)) {
            host.onActivity(activity -> {
                RadiusSlider slider = slider(activity);
                ViewGroup.LayoutParams params = slider.getLayoutParams();
                // 320dp phone minus the existing 24dp page insets; device settings stay unchanged.
                params.width = DesignUi.dp(activity, 272); slider.setLayoutParams(params);
            });
            onSlider().perform(scrollTo()).check((view, missing) -> {
                if (missing != null) throw missing;
                assertEquals(DesignUi.dp(view.getContext(), 272), view.getWidth());
                assertTrue("The complete bar needs a 44dp touch target", view.getHeight() >= DesignUi.dp(view.getContext(), 44));
                Rect visible = new Rect(); assertTrue(view.getGlobalVisibleRect(visible));
                assertEquals(view.getWidth(), visible.width()); assertEquals(view.getHeight(), visible.height());
                assertTrue(stopX(view, 0) > 0); assertTrue(stopX(view, 6) < view.getWidth());
            });
            for (int index = 0; index < METERS.length; index++) {
                tapStop(index);
                final int expected = METERS[index];
                host.onActivity(activity -> assertEquals(expected, slider(activity).selectedMeters()));
            }
            assertEquals(Arrays.asList(100, 300, 500, 1000, 1500, 3000, 5000), commits);
            assertNoLocationOrRequest(host, 1500);
        }
    }

    @Test public void changingRadiusAfterConsentStartsAFreshPermissionGateWithoutUsingLocation() {
        AtomicBoolean permissionGateObserved = new AtomicBoolean();
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState state = state(activity);
                state.consented = true; // Fixture only: never grant device permission.
                state.stage = NearbyRestaurantsActivity.Stage.RESULTS;
                state.changed.observe(activity, ignored -> {
                    if (state.stage == NearbyRestaurantsActivity.Stage.PERMISSION) permissionGateObserved.set(true);
                });
                state.emit();
            });
            tapStop(2);
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState state = state(activity);
                assertTrue("A new stop must use the normal foreground permission path", permissionGateObserved.get());
                assertEquals(500, state.radiusMeters); assertEquals(1500, state.requestRadiusMeters);
                assertTrue("Previous results must not be relabeled as newly searched",
                        state.stage == NearbyRestaurantsActivity.Stage.PERMISSION || state.stage == NearbyRestaurantsActivity.Stage.DENIED);
            });
            assertNoProviderRequests(host);
            // Close this disposable app's permission prompt; never allow a permission.
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        }
    }

    @Test public void busyAndExpiredLoginStatesDisableTouchAccessibilityAndStateChanges() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            for (NearbyRestaurantsActivity.Stage stage : new NearbyRestaurantsActivity.Stage[]{
                    NearbyRestaurantsActivity.Stage.PERMISSION, NearbyRestaurantsActivity.Stage.LOCATING,
                    NearbyRestaurantsActivity.Stage.SEARCHING, NearbyRestaurantsActivity.Stage.UNAUTHORIZED}) {
                host.onActivity(activity -> {
                    NearbyRestaurantsActivity.NearbyState state = state(activity);
                    state.consented = true; state.stage = stage; state.emit();
                    assertFalse(state.changeRadius(300)); assertEquals(1500, state.radiusMeters);
                    RadiusSlider slider = slider(activity);
                    assertFalse(setProgress(slider, 0));
                    long down = SystemClock.uptimeMillis();
                    dispatch(slider, down, MotionEvent.ACTION_DOWN, 0, 0);
                    dispatch(slider, down, MotionEvent.ACTION_UP, 0, 0);
                    assertEquals(1500, slider.selectedMeters()); assertEquals(1500, state.radiusMeters);
                });
                onSlider().check(matches(not(isEnabled())));
            }
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState state = state(activity);
                state.stage = NearbyRestaurantsActivity.Stage.CONSENT; state.consented = false;
                assertFalse(state.changeRadius(1500));
                assertThrows(IllegalArgumentException.class, () -> state.changeRadius(200)); state.emit();
            });
            onSlider().check(matches(isEnabled()));
            assertNoLocationOrRequest(host, 1500);
        }
    }

    @Test public void existingResultsKeepTheActuallySearchedRadiusSeparateFromTheBarDraft() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState state = state(activity);
                JsonObject fixture = new JsonObject(); fixture.addProperty("ranking", "PERSONALIZED_MENU_REFERENCE");
                fixture.add("restaurants", new JsonArray());
                state.result = NearbyRestaurantsActivity.PlacesResult.parse(fixture);
                state.consented = true; state.stage = NearbyRestaurantsActivity.Stage.RESULTS;
                state.requestRadiusMeters = 1500;
                assertTrue(state.changeRadius(500)); state.emit();
            });
            assertRadiusValue(500);
            onView(withText("반경 1.5km · 확인된 메뉴 참고 순")).check(matches(isDisplayed()));
            host.onActivity(activity -> assertEquals(1500, state(activity).requestRadiusMeters));
            assertNoProviderRequests(host);
        }
    }

    private static androidx.test.espresso.ViewInteraction onSlider() {
        return onView(withTagValue(is((Object) SLIDER_TAG)));
    }

    private static void tapStop(int index) {
        onSlider().perform(scrollTo(), new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isDisplayed(); }
            @Override public String getDescription() { return "tap the inline radius stop " + NearbySearchRadius.label(METERS[index]); }
            @Override public void perform(UiController controller, View view) {
                // Espresso's click keeps down/up timing coherent on a busy emulator. Waiting
                // for idleness between manually injected events could cancel an otherwise valid tap.
                new GeneralClickAction(Tap.SINGLE, target -> {
                    int[] origin = new int[2]; target.getLocationOnScreen(origin);
                    return new float[]{origin[0] + stopX(target, index), origin[1] + trackY(target)};
                }, Press.FINGER, android.view.InputDevice.SOURCE_TOUCHSCREEN, MotionEvent.BUTTON_PRIMARY).perform(controller, view);
                controller.loopMainThreadUntilIdle();
            }
        });
    }

    private static float stopX(View view, int index) {
        float inset = DesignUi.dp(view.getContext(), 24);
        float left = view.getPaddingLeft() + inset, right = view.getWidth() - view.getPaddingRight() - inset;
        return left + (right - left) * index / 6f;
    }

    private static float trackY(View view) { return view.getPaddingTop() + DesignUi.dp(view.getContext(), 24); }

    private static void inject(UiController controller, View view, long down, int action, int index, float dy) {
        int[] origin = new int[2]; view.getLocationOnScreen(origin);
        MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                origin[0] + stopX(view, index), origin[1] + trackY(view) + dy, 0);
        event.setSource(android.view.InputDevice.SOURCE_TOUCHSCREEN);
        try {
            assertTrue("Physical radius input must reach the window", controller.injectMotionEvent(event));
            controller.loopMainThreadUntilIdle();
        } catch (Exception failure) { throw new AssertionError(failure); }
        finally { event.recycle(); }
    }

    private static void dispatch(RadiusSlider slider, long down, int action, int index, float dy) {
        MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, stopX(slider, index), trackY(slider) + dy, 0);
        try { slider.dispatchTouchEvent(event); } finally { event.recycle(); }
    }

    private static void dispatchSecondPointer(RadiusSlider slider, long down, int action, int index) {
        MotionEvent.PointerProperties[] properties = {new MotionEvent.PointerProperties(), new MotionEvent.PointerProperties()};
        MotionEvent.PointerCoords[] coordinates = {new MotionEvent.PointerCoords(), new MotionEvent.PointerCoords()};
        for (int pointer = 0; pointer < 2; pointer++) {
            properties[pointer].id = pointer; properties[pointer].toolType = MotionEvent.TOOL_TYPE_FINGER;
            coordinates[pointer].x = stopX(slider, index) - DesignUi.dp(slider.getContext(), pointer * 10);
            coordinates[pointer].y = trackY(slider); coordinates[pointer].pressure = 1; coordinates[pointer].size = 1;
        }
        MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                2, properties, coordinates, 0, 0, 1, 1, 0, 0, android.view.InputDevice.SOURCE_TOUCHSCREEN, 0);
        try { slider.dispatchTouchEvent(event); } finally { event.recycle(); }
    }

    private static ActivityScenario<NearbyRestaurantsActivity> sliderFixture(List<Integer> commits, AtomicInteger preview) {
        ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class);
        host.onActivity(activity -> {
            RadiusSlider original = slider(activity);
            ViewGroup parent = (ViewGroup) original.getParent(); int index = parent.indexOfChild(original);
            ViewGroup.LayoutParams params = original.getLayoutParams(); parent.removeView(original);
            RadiusSlider fixture = new RadiusSlider(activity, 1500, commits::add);
            fixture.setOnPreviewChanged(preview::set); parent.addView(fixture, index, params);
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync(); return host;
    }

    private static boolean setProgress(RadiusSlider slider, float ordinal) {
        Bundle args = new Bundle(); args.putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, ordinal);
        return slider.performAccessibilityAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId(), args);
    }

    private static void assertRadiusValue(int radius) {
        onView(withTagValue(is((Object) VALUE_TAG))).check(matches(withText(NearbySearchRadius.label(radius))));
    }

    private static void assertRange(ActivityScenario<NearbyRestaurantsActivity> host, int radius) {
        host.onActivity(activity -> {
            RadiusSlider slider = slider(activity); assertEquals(radius, slider.selectedMeters());
            AccessibilityNodeInfo info = slider.createAccessibilityNodeInfo();
            try { assertEquals(NearbySearchRadius.indexOf(radius), info.getRangeInfo().getCurrent(), 0f); }
            finally { info.recycle(); }
        });
    }

    private static RadiusSlider slider(NearbyRestaurantsActivity activity) {
        for (View view : views(activity.getWindow().getDecorView())) if (SLIDER_TAG.equals(view.getTag())) {
            assertTrue("The radius bar must be a custom control, not a platform SeekBar", view instanceof RadiusSlider);
            return (RadiusSlider) view;
        }
        throw new AssertionError("The inline radius slider is missing");
    }

    private static List<View> views(View root) {
        List<View> result = new ArrayList<>(); ArrayDeque<View> pending = new ArrayDeque<>(); pending.add(root);
        while (!pending.isEmpty()) {
            View view = pending.removeFirst(); result.add(view);
            if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++)
                pending.add(((ViewGroup) view).getChildAt(index));
        }
        return result;
    }

    private static ScrollView firstScroll(View root) {
        for (View view : views(root)) if (view instanceof ScrollView) return (ScrollView) view;
        throw new AssertionError("The radius fixture requires a content ScrollView");
    }

    private static NearbyRestaurantsActivity.NearbyState state(NearbyRestaurantsActivity activity) {
        return new ViewModelProvider(activity).get(NearbyRestaurantsActivity.NearbyState.class);
    }

    private static void assertNoLocationOrRequest(ActivityScenario<NearbyRestaurantsActivity> host, int selected) {
        host.onActivity(activity -> {
            NearbyRestaurantsActivity.NearbyState state = state(activity);
            assertEquals(selected, state.radiusMeters); assertEquals(1500, state.requestRadiusMeters);
            assertEquals(NearbyRestaurantsActivity.Stage.CONSENT, state.stage); assertFalse(state.consented);
            assertTrue(state.result.places.isEmpty());
        });
        assertNoProviderRequests(host);
    }

    private static void assertNoProviderRequests(ActivityScenario<NearbyRestaurantsActivity> host) {
        host.onActivity(activity -> {
            NearbyRestaurantsActivity.NearbyState state = state(activity);
            assertNull(state.request); assertTrue(Double.isNaN(state.latitude)); assertTrue(Double.isNaN(state.longitude));
            for (View view : views(activity.getWindow().getDecorView())) assertFalse(view instanceof MapView);
            assertEquals(PackageManager.PERMISSION_DENIED, activity.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION));
            assertEquals(PackageManager.PERMISSION_DENIED, activity.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION));
        });
    }

    private static boolean captureRequested() {
        return "true".equalsIgnoreCase(InstrumentationRegistry.getArguments().getString("radiusCapture", "false"));
    }

    private static void addFixtureBanner(NearbyRestaurantsActivity activity) {
        ScrollView scroll = firstScroll(activity.getWindow().getDecorView());
        FrameLayout root = (FrameLayout) scroll.getParent();
        TextView banner = DesignUi.text(activity, BANNER, 13, DesignUi.INK, true);
        banner.setGravity(Gravity.CENTER); banner.setBackgroundColor(DesignUi.PEACH);
        root.addView(banner, new FrameLayout.LayoutParams(-1, DesignUi.dp(activity, 44), Gravity.TOP));
        scroll.setPadding(scroll.getPaddingLeft(), DesignUi.dp(activity, 48), scroll.getPaddingRight(), scroll.getPaddingBottom());
    }

    private static void captureBar() throws Exception {
        if (!captureRequested()) return;
        onSlider().perform(scrollTo(), new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isDisplayed(); }
            @Override public String getDescription() { return "settle the labeled inline radius-bar fixture"; }
            @Override public void perform(UiController controller, View view) { controller.loopMainThreadForAtLeast(500); }
        });
        onView(withText(BANNER)).check(matches(isDisplayed()));
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File directory = context.getExternalFilesDir("verification"); assertNotNull(directory);
        assertTrue(directory.isDirectory() || directory.mkdirs());
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot(); assertNotNull(bitmap);
        try (FileOutputStream output = new FileOutputStream(new File(directory, "25-radius-slider-fixture.png"))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { bitmap.recycle(); }
    }
}
