package com.daniel.health.morrow;

import static org.junit.Assert.*;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;
import android.text.Layout;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.ui.CommunityExerciseRow;
import com.daniel.health.morrow.ui.DesignUi;
import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Real compact row views with synthetic text only: no session, catalog, server, or health writes. */
@RunWith(AndroidJUnit4.class)
public final class CommunityExerciseRowLayoutTest {
    private static final String LONG_NAME = "가상 운동 · 실내에서 편안한 속도로 걷고 팔과 다리를 함께 움직이는 긴 이름의 운동";

    @Before public void onlyTheIsolatedPreviewPackageIsAllowed() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
    }

    @Test public void shortWorkoutAndTimeKeepThePlusInsideTheRightEdgeAt320Dp() throws Exception {
        checkLayout(1f, "빠르게 걷기", "20분", true, "community-plan-plus-320dp.png");
    }

    @Test public void longNameAndLargeFontDoNotOverlapThePlusOrClipTime() throws Exception {
        checkLayout(1.8f, LONG_NAME, "시간 비공개", false, "community-plan-plus-320dp-large-font.png");
    }

    @Test public void eachRealPlusTapUsesOnlyItsOwnActionAndNeverOpensTheParentPost() {
        ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class);
        Fixture[] fixture = {null}; Rect[] first = {null}, second = {null};
        try {
            host.onActivity(activity -> {
                fixture[0] = new Fixture(activity, 1f, "빠르게 걷기", "20분");
                fixture[0].second = new CommunityExerciseRow(activity, "가벼운 스트레칭", "10분", fixture[0].secondCalls::incrementAndGet);
                LinearLayout.LayoutParams gap = new LinearLayout.LayoutParams(-1, -2);
                gap.topMargin = DesignUi.dp(activity, 8); fixture[0].card.addView(fixture[0].second, gap);
            });
            idle();
            host.onActivity(activity -> {
                Fixture f = fixture[0]; first[0] = bounds(f.row.addButton()); second[0] = bounds(f.second.addButton());
                assertEquals(0, f.firstCalls.get()); assertEquals(0, f.secondCalls.get()); assertEquals(0, f.postOpens.get());
            });
            tap(first[0].exactCenterX(), first[0].exactCenterY()); idle();
            host.onActivity(activity -> {
                assertEquals(1, fixture[0].firstCalls.get()); assertEquals(0, fixture[0].secondCalls.get());
                assertEquals("The nested plus must consume the touch instead of opening the post", 0, fixture[0].postOpens.get());
            });
            tap(second[0].exactCenterX(), second[0].exactCenterY()); idle();
            host.onActivity(activity -> {
                assertEquals(1, fixture[0].firstCalls.get()); assertEquals(1, fixture[0].secondCalls.get());
                assertEquals(0, fixture[0].postOpens.get());
            });
        } finally { host.close(); }
    }

    @Test public void theFull48DpHitAreaRemainsTappableOutsideTheSmallVisualIcon() {
        ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class);
        Fixture[] fixture = {null}; Rect[] target = {null};
        try {
            host.onActivity(activity -> fixture[0] = new Fixture(activity, 1f, "가벼운 스트레칭", "10분"));
            idle(); host.onActivity(activity -> target[0] = bounds(fixture[0].row.addButton()));
            // Two physical pixels inside the target's edge is deliberately outside its 20dp glyph.
            tap(target[0].left + 2, target[0].exactCenterY()); idle();
            host.onActivity(activity -> {
                assertEquals("The full touch target must work, not just the plus glyph", 1, fixture[0].firstCalls.get());
                assertEquals(0, fixture[0].postOpens.get());
            });
        } finally { host.close(); }
    }

    private static void checkLayout(float scale, String name, String time, boolean compact, String capture) throws Exception {
        ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class);
        Fixture[] fixture = {null};
        try {
            host.onActivity(activity -> fixture[0] = new Fixture(activity, scale, name, time)); idle();
            host.onActivity(activity -> {
                Fixture f = fixture[0]; View plus = f.row.addButton();
                assertEquals(DesignUi.dp(activity, 320), f.row.getWidth());
                assertTrue("A small icon still needs a 48dp wide touch area", plus.getWidth() >= DesignUi.dp(activity, 48));
                assertTrue("A small icon still needs a 48dp tall touch area", plus.getHeight() >= DesignUi.dp(activity, 48));
                assertTrue(plus.isClickable()); assertTrue(plus.isFocusable());
                assertNotNull(plus.getContentDescription());
                assertTrue("The accessible action must say what adding does", plus.getContentDescription().toString().contains("계획"));
                Rect row = bounds(f.row), button = bounds(plus);
                assertTrue("The plus must be inside the exercise surface", row.contains(button));
                int contentRight = row.right - f.row.getPaddingRight();
                assertTrue("The plus belongs to the far right edge of the box", Math.abs(contentRight - button.right) <= 1);
                TextView heading = findText(f.row, name), amount = findText(f.row, time);
                assertNotNull("Exercise name must remain visible", heading); assertNotNull("Time/status must remain visible", amount);
                assertTrue("The name cannot overlap the plus", bounds(heading).right <= button.left);
                assertTrue("The time/status cannot overlap the plus", bounds(amount).right <= button.left);
                assertTextFits(heading); assertTextFits(amount);
                assertEquals(scale, heading.getResources().getConfiguration().fontScale, .001f);
                if (compact) {
                    assertTrue("A short exercise should fit in one compact box", f.row.getHeight() <= DesignUi.dp(activity, 84));
                    assertTrue("The row must contain the complete touch target", f.row.getHeight() >= plus.getHeight());
                }
                assertNull("The former full-width text button must be absent", findText(f.row, "내 운동 계획에 담기"));
                assertEquals("Rendering cannot add a plan", 0, f.firstCalls.get());
            });
            captureIfRequested(capture);
        } finally { host.close(); }
    }

    private static final class Fixture {
        final LinearLayout card;
        final CommunityExerciseRow row;
        CommunityExerciseRow second;
        final AtomicInteger firstCalls = new AtomicInteger(), secondCalls = new AtomicInteger(), postOpens = new AtomicInteger();
        Fixture(MainActivity activity, float fontScale, String name, String time) {
            Context context = fontContext(activity, fontScale);
            FrameLayout root = new FrameLayout(activity); root.setBackgroundColor(DesignUi.BG);
            card = DesignUi.column(context); card.setOnClickListener(view -> postOpens.incrementAndGet());
            FrameLayout.LayoutParams position = new FrameLayout.LayoutParams(DesignUi.dp(activity, 320), -2, Gravity.CENTER);
            root.addView(card, position); activity.setContentView(root);
            row = new CommunityExerciseRow(context, name, time, firstCalls::incrementAndGet);
            card.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
    }

    private static Context fontContext(MainActivity activity, float scale) {
        Configuration configuration = new Configuration(activity.getResources().getConfiguration()); configuration.fontScale = scale;
        ContextThemeWrapper context = new ContextThemeWrapper(activity, activity.getTheme()); context.applyOverrideConfiguration(configuration); return context;
    }
    private static TextView findText(View view, String text) {
        if (view instanceof TextView && text.equals(((TextView) view).getText().toString())) return (TextView) view;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
            TextView match = findText(((ViewGroup) view).getChildAt(i), text); if (match != null) return match;
        }
        return null;
    }
    private static void assertTextFits(TextView text) {
        Layout layout = text.getLayout(); assertNotNull(layout);
        int width = text.getWidth() - text.getCompoundPaddingLeft() - text.getCompoundPaddingRight();
        for (int line = 0; line < layout.getLineCount(); line++) assertTrue(layout.getLineMax(line) <= width + 1);
        assertTrue("Visible text lines must not clip vertically", layout.getHeight() <= text.getHeight()
                - text.getCompoundPaddingTop() - text.getCompoundPaddingBottom() + 1);
    }
    private static Rect bounds(View view) {
        Rect value = new Rect(); assertTrue("The exercise control must be on screen", view.getGlobalVisibleRect(value)); return value;
    }
    private static void idle() { InstrumentationRegistry.getInstrumentation().waitForIdleSync(); SystemClock.sleep(180); }
    private static void tap(float x, float y) {
        long start = SystemClock.uptimeMillis(); inject(start, start, MotionEvent.ACTION_DOWN, x, y);
        SystemClock.sleep(60); inject(start, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y);
    }
    private static void inject(long down, long event, int action, float x, float y) {
        MotionEvent input = MotionEvent.obtain(down, event, action, x, y, 0); input.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { assertTrue(InstrumentationRegistry.getInstrumentation().getUiAutomation().injectInputEvent(input, true)); }
        finally { input.recycle(); }
    }
    private static void captureIfRequested(String name) throws Exception {
        if (!"true".equals(InstrumentationRegistry.getArguments().getString("captureCommunityPlanPlus"))) return;
        Bitmap image = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot(); assertNotNull(image);
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        try (FileOutputStream output = new FileOutputStream(new File(context.getCacheDir(), name))) {
            assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { image.recycle(); }
    }
}
