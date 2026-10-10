package com.daniel.health.morrow;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.UiController;
import androidx.test.espresso.ViewAction;
import androidx.test.espresso.ViewInteraction;
import androidx.test.espresso.action.GeneralSwipeAction;
import androidx.test.espresso.action.Press;
import androidx.test.espresso.action.Swipe;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.daniel.health.morrow.ui.DesignUi;
import com.daniel.health.morrow.ui.WeightRulerView;
import com.daniel.health.morrow.ui.WeightScaleCard;
import com.google.android.gms.maps.MapView;

import org.hamcrest.Matcher;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.math.BigDecimal;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.isEnabled;
import static androidx.test.espresso.matcher.ViewMatchers.withContentDescription;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

/**
 * Local-only synthetic scale fixtures. MainActivity is only a disposable window host: these
 * tests never enter account/record routes, alter a journal, obtain location, or make HTTP calls.
 * Optional images are explicitly labeled examples, not screenshots of personal health data.
 */
@RunWith(AndroidJUnit4.class)
public final class WeightScaleLayoutTest {
    private static final String BANNER = "디자인 검증 · 예시 체중";
    private static final String CARD_TAG = "weight-scale-card";
    private static final String RULER_TAG = "weight-scale-ruler";
    private static final String VALUE_TAG = "weight-scale-value";
    private static final String REFERENCE_TAG = "weight-scale-reference";
    private static final String REFERENCE = "이전 기록 · 2026.10.05 · 72.7 kg";
    private static final String LESS = "체중 0.1킬로그램 줄이기";
    private static final String MORE = "체중 0.1킬로그램 늘리기";

    @Before public void requireDisposableLocalTarget() {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
    }

    @Test public void scaleShowsAReadableValueAndDatedReferenceWithoutAnyTextEditor() throws Exception {
        List<BigDecimal> commits = new ArrayList<>();
        try (ActivityScenario<MainActivity> host = fixture("72.4", commits)) {
            onView(withText("체중 기록")).check(matches(isDisplayed()));
            onView(withText(BANNER)).check(matches(isDisplayed()));
            assertReading("72.4");
            onView(withText("kg")).check(matches(isDisplayed()));
            onTag(REFERENCE_TAG).check(matches(withText(REFERENCE))).check(matches(isDisplayed()));
            onRuler().check(matches(isDisplayed()));
            host.onActivity(activity -> {
                WeightScaleCard card = card(activity);
                assertSame(card.ruler(), ruler(activity));
                for (View view : views(card)) assertFalse("The scale must not summon a numeric keyboard", view instanceof EditText);
                assertEquals(DesignUi.MUTED, difference(card).getCurrentTextColor());
                assertEquals("이전 기록보다 −0.3 kg", difference(card).getText().toString());
                assertTrue(commits.isEmpty());
                assertNoMaps(activity);
            });
            captureIfRequested("30-weight-scale-fixture.png");
        }
    }

    @Test public void aLeftDragPreviewsEachTenthButCommitsExactlyOnceOnRelease() {
        List<BigDecimal> commits = new ArrayList<>();
        try (ActivityScenario<MainActivity> host = fixture("72.4", commits)) {
            onRuler().perform(scrollTo(), new ViewAction() {
                @Override public Matcher<View> getConstraints() { return isDisplayed(); }
                @Override public String getDescription() { return "drag the moving scale left through several tenth-kilogram ticks"; }
                @Override public void perform(UiController controller, View view) {
                    WeightRulerView ruler = (WeightRulerView) view;
                    WeightScaleCard card = (WeightScaleCard) ruler.getParent();
                    long down = SystemClock.uptimeMillis();
                    inject(controller, ruler, down, MotionEvent.ACTION_DOWN, 0, 0);
                    inject(controller, ruler, down, MotionEvent.ACTION_MOVE, -41, 0);
                    assertEquals("72.8", value(card).getText().toString());
                    assertWeight("72.4", ruler.selectedWeight());
                    assertTrue("Moving a draft must not commit it", commits.isEmpty());
                    inject(controller, ruler, down, MotionEvent.ACTION_MOVE, -67, 0);
                    assertEquals("73.1", value(card).getText().toString());
                    inject(controller, ruler, down, MotionEvent.ACTION_MOVE, -91, 0);
                    assertEquals("73.3", value(card).getText().toString());
                    assertTrue(commits.isEmpty());
                    AccessibilityNodeInfo info = ruler.createAccessibilityNodeInfo();
                    try { assertEquals(72.4f, info.getRangeInfo().getCurrent(), .0001f); }
                    finally { info.recycle(); }
                    inject(controller, ruler, down, MotionEvent.ACTION_UP, -91, 0);
                    assertWeight("73.3", ruler.selectedWeight());
                    assertEquals("An adjusted value must snap to tenths", 1, ruler.selectedWeight().scale());
                    assertCommits(commits, "73.3");
                }
            });
            host.onActivity(activity -> {
                WeightRulerView ruler = ruler(activity);
                long down = SystemClock.uptimeMillis();
                dispatch(ruler, down, MotionEvent.ACTION_DOWN, 0, 0);
                dispatch(ruler, down, MotionEvent.ACTION_UP, 0, 0);
                assertCommits(commits, "73.3");
                assertNoMaps(activity);
            });
        }
    }

    @Test public void cancellationAndASecondFingerRestoreTheConfirmedReadingWithoutACommit() {
        List<BigDecimal> commits = new ArrayList<>();
        try (ActivityScenario<MainActivity> host = fixture("72.4", commits)) {
            host.onActivity(activity -> {
                WeightScaleCard card = card(activity);
                WeightRulerView ruler = card.ruler();
                long down = SystemClock.uptimeMillis();
                dispatch(ruler, down, MotionEvent.ACTION_DOWN, 0, 0);
                dispatch(ruler, down, MotionEvent.ACTION_MOVE, -60, 0);
                assertEquals("73.0", value(card).getText().toString());
                dispatch(ruler, down, MotionEvent.ACTION_CANCEL, -60, 0);
                assertEquals("72.4", value(card).getText().toString());
                assertWeight("72.4", ruler.selectedWeight());
                assertTrue(commits.isEmpty());
                down = SystemClock.uptimeMillis();
                dispatch(ruler, down, MotionEvent.ACTION_DOWN, 0, 0);
                dispatch(ruler, down, MotionEvent.ACTION_MOVE, -60, 0);
                secondPointer(ruler, down, MotionEvent.ACTION_POINTER_DOWN);
                assertEquals("72.4", value(card).getText().toString());
                secondPointer(ruler, down, MotionEvent.ACTION_POINTER_UP);
                dispatch(ruler, down, MotionEvent.ACTION_UP, -60, 0);
                assertWeight("72.4", ruler.selectedWeight());
                assertTrue(commits.isEmpty());
                assertTrue("A cancelled gesture must not lock the next adjustment", ruler.adjustSteps(1));
                assertCommits(commits, "72.5");
            });
        }
    }

    @Test public void aVerticalGestureStartingOnTheScaleScrollsThePageWithoutChangingWeight() {
        List<BigDecimal> commits = new ArrayList<>();
        try (ActivityScenario<MainActivity> host = fixture("72.4", commits)) {
            host.onActivity(activity -> {
                ScrollView scroll = scroll(activity);
                ViewGroup content = (ViewGroup) scroll.getChildAt(0);
                content.addView(new View(activity), new ViewGroup.LayoutParams(-1, DesignUi.dp(activity, 1200)));
            });
            onRuler().perform(scrollTo());
            int[] before = {0};
            host.onActivity(activity -> before[0] = scroll(activity).getScrollY());
            onRuler().perform(new ViewAction() {
                @Override public Matcher<View> getConstraints() { return isDisplayed(); }
                @Override public String getDescription() { return "scroll vertically from the scale's fixed center marker"; }
                @Override public void perform(UiController controller, View view) {
                    int[] origin = new int[2]; view.getLocationOnScreen(origin);
                    float x = origin[0] + centerX(view), fromY = origin[1] + trackY(view);
                    float toY = fromY - DesignUi.dp(view.getContext(), 110);
                    new GeneralSwipeAction(Swipe.SLOW, unused -> new float[]{x, fromY},
                            unused -> new float[]{x, toY}, Press.FINGER).perform(controller, view);
                    controller.loopMainThreadForAtLeast(150);
                }
            });
            host.onActivity(activity -> {
                assertTrue("The ruler must yield a vertical gesture to its page", scroll(activity).getScrollY() > before[0]);
                assertWeight("72.4", ruler(activity).selectedWeight());
                assertEquals("72.4", value(card(activity)).getText().toString());
                assertTrue(commits.isEmpty());
            });
        }
    }

    @Test public void talkBackProgressUsesKilogramsRejectsInvalidValuesAndKeepsTheSameControl() {
        List<BigDecimal> commits = new ArrayList<>();
        try (ActivityScenario<MainActivity> host = fixture("72.4", commits)) {
            host.onActivity(activity -> {
                WeightRulerView original = ruler(activity);
                AccessibilityNodeInfo info = original.createAccessibilityNodeInfo();
                try {
                    assertEquals("android.widget.SeekBar", info.getClassName().toString());
                    assertNotNull(info.getRangeInfo());
                    assertEquals(.01f, info.getRangeInfo().getMin(), .0001f);
                    assertEquals(9999.99f, info.getRangeInfo().getMax(), .001f);
                    assertEquals(72.4f, info.getRangeInfo().getCurrent(), .0001f);
                    assertTrue(info.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS));
                } finally { info.recycle(); }
                assertTrue(setProgress(original, 72.76f));
                assertWeight("72.8", original.selectedWeight());
                assertSame("Accessible adjustments must not replace the inline control", original, ruler(activity));
                assertFalse(setProgress(original, 72.8f));
                int action = AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId();
                assertFalse(original.performAccessibilityAction(action, null));
                assertFalse(original.performAccessibilityAction(action, new Bundle()));
                assertFalse(setProgress(original, Float.NaN));
                assertFalse(setProgress(original, Float.POSITIVE_INFINITY));
                assertFalse(setProgress(original, Float.NEGATIVE_INFINITY));
                assertWeight("72.8", original.selectedWeight());
                assertTrue(original.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null));
                assertTrue(original.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, null));
                assertCommits(commits, "72.8", "72.9", "72.8");
            });
            assertReading("72.8");
        }
    }

    @Test public void keyboardAndAccessibilityActionsRespectMinimumAndMaximum() {
        List<BigDecimal> commits = new ArrayList<>();
        try (ActivityScenario<MainActivity> host = fixture("72.4", commits)) {
            onRuler().perform(scrollTo());
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_TAB);
            host.onActivity(activity -> {
                WeightRulerView ruler = ruler(activity);
                assertTrue(ruler.requestFocus());
                assertTrue(key(ruler, KeyEvent.KEYCODE_DPAD_RIGHT));
                assertWeight("72.5", ruler.selectedWeight());
                assertTrue(key(ruler, KeyEvent.KEYCODE_DPAD_LEFT));
                assertWeight("72.4", ruler.selectedWeight());
                assertTrue(key(ruler, KeyEvent.KEYCODE_PLUS));
                assertWeight("72.5", ruler.selectedWeight());
                assertTrue(key(ruler, KeyEvent.KEYCODE_MOVE_HOME));
                assertWeight("0.1", ruler.selectedWeight());
                assertFalse(ruler.adjustSteps(-1));
                assertFalse(ruler.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD, null));
                assertFalse(setProgress(ruler, -100));
                assertTrue(key(ruler, KeyEvent.KEYCODE_MOVE_END));
                assertWeight("9999.9", ruler.selectedWeight());
                assertFalse(ruler.adjustSteps(1));
                assertFalse(ruler.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null));
                assertFalse(setProgress(ruler, Float.MAX_VALUE));
                assertTrue(ruler.isFocused());
                assertCommits(commits, "72.5", "72.4", "72.5", "0.1", "9999.9");
            });
        }
    }

    @Test public void disablingTheCardCancelsItsDraftAndBlocksTouchKeyboardAndTalkBack() {
        List<BigDecimal> commits = new ArrayList<>();
        try (ActivityScenario<MainActivity> host = fixture("72.4", commits)) {
            host.onActivity(activity -> {
                WeightScaleCard card = card(activity);
                WeightRulerView ruler = card.ruler();
                long down = SystemClock.uptimeMillis();
                dispatch(ruler, down, MotionEvent.ACTION_DOWN, 0, 0);
                dispatch(ruler, down, MotionEvent.ACTION_MOVE, -60, 0);
                assertEquals("73.0", value(card).getText().toString());
                card.setEnabled(false);
                dispatch(ruler, down, MotionEvent.ACTION_UP, -60, 0);
                assertWeight("72.4", ruler.selectedWeight());
                assertEquals("72.4", value(card).getText().toString());
                assertFalse(ruler.adjustSteps(1));
                assertFalse(setProgress(ruler, 75));
                assertFalse(key(ruler, KeyEvent.KEYCODE_DPAD_RIGHT));
                down = SystemClock.uptimeMillis();
                dispatch(ruler, down, MotionEvent.ACTION_DOWN, 0, 0);
                dispatch(ruler, down, MotionEvent.ACTION_MOVE, -60, 0);
                dispatch(ruler, down, MotionEvent.ACTION_UP, -60, 0);
                assertTrue(commits.isEmpty());
            });
            onRuler().check(matches(not(isEnabled())));
            onView(withContentDescription(LESS)).check(matches(not(isEnabled())));
            onView(withContentDescription(MORE)).check(matches(not(isEnabled())));
            host.onActivity(activity -> card(activity).setEnabled(true));
            onView(withContentDescription(MORE)).perform(scrollTo(), click());
            assertReading("72.5");
            assertCommits(commits, "72.5");
        }
    }

    @Test public void repeatedPlusAndMinusButtonsCommitOneTenthPerPressAndNoOpAtBounds() {
        List<BigDecimal> commits = new ArrayList<>();
        try (ActivityScenario<MainActivity> host = fixture("72.4", commits)) {
            for (int press = 0; press < 5; press++) onView(withContentDescription(MORE)).perform(scrollTo(), click());
            assertReading("72.9");
            for (int press = 0; press < 5; press++) onView(withContentDescription(LESS)).perform(scrollTo(), click());
            assertReading("72.4");
            assertCommits(commits, "72.5", "72.6", "72.7", "72.8", "72.9", "72.8", "72.7", "72.6", "72.5", "72.4");
            host.onActivity(activity -> card(activity).setSelectedWeight(new BigDecimal("0.1")));
            onView(withContentDescription(LESS)).perform(scrollTo(), click());
            assertReading("0.1");
            host.onActivity(activity -> card(activity).setSelectedWeight(new BigDecimal("9999.9")));
            onView(withContentDescription(MORE)).perform(scrollTo(), click());
            assertReading("9999.9");
            assertEquals("Bounds and silent synchronization must not issue callbacks", 10, commits.size());
        }
    }

    @Test public void legacyTwoDecimalSelectionsAreNotRoundedUntilAnActualAdjustment() {
        List<BigDecimal> commits = new ArrayList<>();
        try (ActivityScenario<MainActivity> host = fixture("72.34", commits)) {
            assertReading("72.34");
            host.onActivity(activity -> {
                WeightScaleCard card = card(activity);
                WeightRulerView ruler = card.ruler();
                assertWeight("72.34", ruler.selectedWeight());
                long down = SystemClock.uptimeMillis();
                dispatch(ruler, down, MotionEvent.ACTION_DOWN, 0, 0);
                dispatch(ruler, down, MotionEvent.ACTION_UP, 0, 0);
                assertWeight("72.34", ruler.selectedWeight());
                down = SystemClock.uptimeMillis();
                dispatch(ruler, down, MotionEvent.ACTION_DOWN, 0, 0);
                dispatch(ruler, down, MotionEvent.ACTION_MOVE, -60, 0);
                dispatch(ruler, down, MotionEvent.ACTION_CANCEL, -60, 0);
                assertEquals("72.34", value(card).getText().toString());
                card.setSelectedWeight(new BigDecimal("72.56"));
                assertEquals("72.56", value(card).getText().toString());
                assertTrue(commits.isEmpty());
                assertTrue(ruler.adjustSteps(1));
                assertWeight("72.7", ruler.selectedWeight());
                card.setSelectedWeight(new BigDecimal("0.01"));
                assertFalse(ruler.adjustSteps(-1));
                assertEquals("0.01", value(card).getText().toString());
                card.setSelectedWeight(new BigDecimal("9999.99"));
                assertFalse(ruler.adjustSteps(1));
                assertEquals("9999.99", value(card).getText().toString());
                assertCommits(commits, "72.7");
            });
        }
    }

    @Test public void previewDifferencesStayNeutralAndDoNotRewriteTheDatedReference() {
        List<BigDecimal> commits = new ArrayList<>();
        try (ActivityScenario<MainActivity> host = fixture("72.4", commits)) {
            host.onActivity(activity -> {
                WeightScaleCard card = card(activity);
                WeightRulerView ruler = card.ruler();
                long down = SystemClock.uptimeMillis();
                dispatch(ruler, down, MotionEvent.ACTION_DOWN, 0, 0);
                dispatch(ruler, down, MotionEvent.ACTION_MOVE, -60, 0);
                assertEquals("73.0", value(card).getText().toString());
                assertEquals("이전 기록보다 +0.3 kg", difference(card).getText().toString());
                assertEquals(DesignUi.MUTED, difference(card).getCurrentTextColor());
                assertEquals(REFERENCE, reference(card).getText().toString());
                assertWeight("72.4", ruler.selectedWeight());
                assertTrue(commits.isEmpty());
                dispatch(ruler, down, MotionEvent.ACTION_CANCEL, -60, 0);
                assertEquals("이전 기록보다 −0.3 kg", difference(card).getText().toString());
                assertEquals(DesignUi.MUTED, difference(card).getCurrentTextColor());
                card.setSelectedWeight(new BigDecimal("72.7"));
                assertEquals("이전 기록과 같아요", difference(card).getText().toString());
                assertEquals(REFERENCE, reference(card).getText().toString());
                assertTrue(commits.isEmpty());
            });
        }
    }

    @Test public void a320DpPageKeepsTheScaleAndItsControlsFullyVisible() {
        List<BigDecimal> commits = new ArrayList<>();
        try (ActivityScenario<MainActivity> host = fixture("72.4", commits, 1f, true)) {
            assertNarrowFixtureReadable();
            host.onActivity(activity -> {
                assertEquals(DesignUi.dp(activity, 272), card(activity).getWidth());
                assertTrue(ruler(activity).getHeight() >= DesignUi.dp(activity, 48));
                assertNoMaps(activity);
            });
            onView(withContentDescription(MORE)).perform(scrollTo(), click());
            assertReading("72.5");
            onView(withContentDescription(LESS)).perform(scrollTo(), click());
            assertReading("72.4");
            assertCommits(commits, "72.5", "72.4");
        }
    }

    @Test public void a320DpLargeFontFixtureKeepsTheLongestLegacyValueAndButtonsReadable() throws Exception {
        List<BigDecimal> commits = new ArrayList<>();
        // A per-fixture configuration avoids changing emulator or user accessibility settings.
        try (ActivityScenario<MainActivity> host = fixture("9999.99", commits, 1.8f, true)) {
            assertReading("9999.99");
            assertNarrowFixtureReadable();
            host.onActivity(activity -> {
                assertEquals(1.8f, card(activity).getResources().getConfiguration().fontScale, .001f);
                assertWeight("9999.99", ruler(activity).selectedWeight());
                assertTrue(commits.isEmpty());
                assertNoMaps(activity);
            });
            captureIfRequested("31-weight-scale-320dp-large-font-fixture.png");
            host.onActivity(activity -> card(activity).setSelectedWeight(new BigDecimal("72.4")));
            assertReading("72.4");
            assertUnitFits();
            assertTrue("A unit-readability fixture must not commit a weight", commits.isEmpty());
        }
    }

    private static ActivityScenario<MainActivity> fixture(String initial, List<BigDecimal> commits) {
        return fixture(initial, commits, 1f, false);
    }

    private static ActivityScenario<MainActivity> fixture(String initial, List<BigDecimal> commits, float fontScale, boolean narrow) {
        ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class);
        host.onActivity(activity -> {
            DesignUi.Screen screen = DesignUi.screen(activity);
            Context context = activity;
            if (fontScale != 1f) {
                Configuration configuration = new Configuration(activity.getResources().getConfiguration());
                configuration.fontScale = fontScale;
                context = new ContextThemeWrapper(activity.createConfigurationContext(configuration), activity.getTheme());
            }
            if (narrow) {
                FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) screen.scroll.getLayoutParams();
                params.width = DesignUi.dp(activity, 320); params.gravity = Gravity.CENTER_HORIZONTAL;
                screen.scroll.setLayoutParams(params);
            }
            // A fixed, normally sized banner remains in every captured frame, even when the
            // scale itself is scrolled or uses a larger per-fixture text configuration.
            TextView banner = DesignUi.text(activity, BANNER, 13, DesignUi.INK, true);
            banner.setGravity(Gravity.CENTER);
            banner.setPadding(DesignUi.dp(activity, 8), 0, DesignUi.dp(activity, 8), 0);
            banner.setBackgroundColor(DesignUi.PEACH);
            screen.root.addView(banner, new FrameLayout.LayoutParams(narrow ? DesignUi.dp(activity, 320) : -1,
                    DesignUi.dp(activity, 44), Gravity.TOP | Gravity.CENTER_HORIZONTAL));
            screen.scroll.setPadding(screen.scroll.getPaddingLeft(), DesignUi.dp(activity, 48),
                    screen.scroll.getPaddingRight(), screen.scroll.getPaddingBottom());
            DesignUi.add(screen.content, DesignUi.text(context, "체중 기록", 28, DesignUi.INK, true), 18);
            WeightScaleCard card = new WeightScaleCard(context, new BigDecimal(initial), commits::add);
            card.setReference(REFERENCE, new BigDecimal("72.7"));
            DesignUi.add(screen.content, card, 24);
            assertNoMaps(activity);
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        return host;
    }

    private static ViewInteraction onTag(String tag) { return onView(withTagValue(is((Object) tag))); }
    private static ViewInteraction onRuler() { return onTag(RULER_TAG); }
    private static void assertReading(String reading) { onTag(VALUE_TAG).check(matches(withText(reading))); }
    private static WeightScaleCard card(MainActivity activity) { return (WeightScaleCard) findTag(activity.getWindow().getDecorView(), CARD_TAG); }
    private static WeightRulerView ruler(MainActivity activity) { return (WeightRulerView) findTag(activity.getWindow().getDecorView(), RULER_TAG); }
    private static TextView value(WeightScaleCard card) { return (TextView) findTag(card, VALUE_TAG); }
    private static TextView reference(WeightScaleCard card) { return (TextView) findTag(card, REFERENCE_TAG); }

    private static TextView difference(WeightScaleCard card) {
        for (View view : views(card)) if (view instanceof TextView) {
            String text = ((TextView) view).getText().toString();
            if (text.startsWith("이전 기록보다 ") || text.equals("이전 기록과 같아요")) return (TextView) view;
        }
        throw new AssertionError("The neutral previous-record comparison is missing");
    }

    private static View findTag(View root, String tag) {
        for (View view : views(root)) if (tag.equals(view.getTag())) return view;
        throw new AssertionError("Fixture view is missing: " + tag);
    }

    private static List<View> views(View root) {
        List<View> result = new ArrayList<>();
        ArrayDeque<View> pending = new ArrayDeque<>(); pending.add(root);
        while (!pending.isEmpty()) {
            View view = pending.removeFirst(); result.add(view);
            if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++)
                pending.add(((ViewGroup) view).getChildAt(index));
        }
        return result;
    }

    private static ScrollView scroll(MainActivity activity) {
        for (View view : views(activity.getWindow().getDecorView())) if (view instanceof ScrollView) return (ScrollView) view;
        throw new AssertionError("The scale fixture must remain in a scrollable page");
    }

    private static void assertNoMaps(MainActivity activity) {
        for (View view : views(activity.getWindow().getDecorView())) assertFalse("A local scale fixture must not instantiate Maps", view instanceof MapView);
    }

    private static void assertWeight(String expected, BigDecimal actual) { assertEquals(expected, 0, new BigDecimal(expected).compareTo(actual)); }
    private static void assertCommits(List<BigDecimal> commits, String... expected) {
        assertEquals("Unexpected number of committed adjustments", expected.length, commits.size());
        for (int index = 0; index < expected.length; index++) assertWeight(expected[index], commits.get(index));
    }

    private static boolean key(WeightRulerView ruler, int key) { return ruler.dispatchKeyEvent(new KeyEvent(KeyEvent.ACTION_DOWN, key)); }
    private static boolean setProgress(WeightRulerView ruler, float kilograms) {
        Bundle arguments = new Bundle(); arguments.putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, kilograms);
        return ruler.performAccessibilityAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId(), arguments);
    }

    private static float centerX(View view) { return view.getPaddingLeft() + (view.getWidth() - view.getPaddingLeft() - view.getPaddingRight()) / 2f; }
    private static float trackY(View view) { return view.getPaddingTop() + DesignUi.dp(view.getContext(), 60); }

    private static void dispatch(WeightRulerView ruler, long down, int action, float dxDp, float dyDp) {
        MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                centerX(ruler) + DesignUi.dp(ruler.getContext(), dxDp), trackY(ruler) + DesignUi.dp(ruler.getContext(), dyDp), 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { ruler.dispatchTouchEvent(event); } finally { event.recycle(); }
    }

    private static void inject(UiController controller, WeightRulerView ruler, long down, int action, float dxDp, float dyDp) {
        int[] origin = new int[2]; ruler.getLocationOnScreen(origin);
        MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                origin[0] + centerX(ruler) + DesignUi.dp(ruler.getContext(), dxDp),
                origin[1] + trackY(ruler) + DesignUi.dp(ruler.getContext(), dyDp), 0);
        event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try {
            assertTrue("The physical ruler gesture must reach its window", controller.injectMotionEvent(event));
            controller.loopMainThreadUntilIdle();
        } catch (Exception failure) { throw new AssertionError(failure); }
        finally { event.recycle(); }
    }

    private static void secondPointer(WeightRulerView ruler, long down, int action) {
        MotionEvent.PointerProperties[] properties = {new MotionEvent.PointerProperties(), new MotionEvent.PointerProperties()};
        MotionEvent.PointerCoords[] coordinates = {new MotionEvent.PointerCoords(), new MotionEvent.PointerCoords()};
        for (int pointer = 0; pointer < 2; pointer++) {
            properties[pointer].id = pointer; properties[pointer].toolType = MotionEvent.TOOL_TYPE_FINGER;
            coordinates[pointer].x = centerX(ruler) - DesignUi.dp(ruler.getContext(), 60 + pointer * 10);
            coordinates[pointer].y = trackY(ruler); coordinates[pointer].pressure = 1; coordinates[pointer].size = 1;
        }
        MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action | (1 << MotionEvent.ACTION_POINTER_INDEX_SHIFT),
                2, properties, coordinates, 0, 0, 1, 1, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        try { ruler.dispatchTouchEvent(event); } finally { event.recycle(); }
    }

    private static void assertNarrowFixtureReadable() {
        assertUnitFits();
        for (String tag : new String[]{VALUE_TAG, REFERENCE_TAG}) onTag(tag).perform(scrollTo()).check(matches(isDisplayed())).check((view, missing) -> {
            if (missing != null) throw missing;
            assertTextFits((TextView) view);
        });
        for (String description : new String[]{LESS, MORE}) onView(withContentDescription(description)).perform(scrollTo()).check(matches(isDisplayed())).check((view, missing) -> {
            if (missing != null) throw missing;
            assertTrue("Adjustment controls need a 48dp touch target", view.getHeight() >= DesignUi.dp(view.getContext(), 48));
            assertTextFits((TextView) view);
        });
        onRuler().perform(scrollTo()).check(matches(isDisplayed())).check((view, missing) -> {
            if (missing != null) throw missing;
            Rect visible = new Rect(); assertTrue(view.getGlobalVisibleRect(visible));
            assertEquals("The narrow ruler must not be horizontally clipped", view.getWidth(), visible.width());
            assertEquals("The narrow ruler must not be vertically clipped", view.getHeight(), visible.height());
        });
    }

    private static void assertUnitFits() {
        onView(withText("kg")).perform(scrollTo()).check(matches(isDisplayed())).check((view, missing) -> {
            if (missing != null) throw missing;
            TextView unit = (TextView) view;
            assertTextFits(unit);
            assertEquals("The kg unit must stay on one line", 1, unit.getLayout().getLineCount());
            int contentWidth = unit.getWidth() - unit.getCompoundPaddingLeft() - unit.getCompoundPaddingRight();
            assertTrue("Both kg glyphs must fit within the unit's content width",
                    unit.getPaint().measureText(unit.getText().toString()) <= contentWidth + 1);
        });
    }

    private static void assertTextFits(TextView text) {
        assertNotNull("Every visible scale label needs a measured text layout", text.getLayout());
        int availableWidth = text.getWidth() - text.getCompoundPaddingLeft() - text.getCompoundPaddingRight();
        int availableHeight = text.getHeight() - text.getCompoundPaddingTop() - text.getCompoundPaddingBottom();
        for (int line = 0; line < text.getLayout().getLineCount(); line++) {
            assertEquals("Scale labels must not be ellipsized", 0, text.getLayout().getEllipsisCount(line));
            assertTrue("Scale text must fit horizontally: " + text.getText(), text.getLayout().getLineWidth(line) <= availableWidth + 1);
        }
        assertTrue("Scale text must fit vertically: " + text.getText(), text.getLayout().getHeight() <= availableHeight + 1);
    }

    private static void captureIfRequested(String filename) throws Exception {
        String requested = InstrumentationRegistry.getArguments().getString("captureDir");
        boolean enabled = "true".equalsIgnoreCase(InstrumentationRegistry.getArguments().getString("weightScaleCapture", "false"));
        if (!enabled && (requested == null || requested.trim().isEmpty())) return;
        onRuler().perform(scrollTo(), new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isDisplayed(); }
            @Override public String getDescription() { return "settle the labeled synthetic weight-scale fixture"; }
            @Override public void perform(UiController controller, View view) { controller.loopMainThreadForAtLeast(250); }
        });
        onView(withText(BANNER)).check(matches(isDisplayed()));
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File appDirectory = context.getExternalFilesDir(null); assertNotNull(appDirectory);
        File directory = requested == null || requested.trim().isEmpty() ? new File(appDirectory, "verification") : new File(requested);
        assertTrue("Fixture screenshots must remain within this disposable app's local files",
                directory.getCanonicalPath().startsWith(appDirectory.getCanonicalPath() + File.separator));
        assertTrue(directory.isDirectory() || directory.mkdirs());
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot(); assertNotNull(bitmap);
        try (FileOutputStream output = new FileOutputStream(new File(directory, filename))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { bitmap.recycle(); }
    }
}
