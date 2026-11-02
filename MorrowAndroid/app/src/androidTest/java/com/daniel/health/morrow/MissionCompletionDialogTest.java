package com.daniel.health.morrow;

import android.Manifest;
import android.app.Dialog;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;
import android.text.Layout;
import android.view.ContextThemeWrapper;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.ui.DesignUi;
import com.daniel.health.morrow.ui.MissionCompletionDialog;
import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Detached UI fixtures only: no account, mission API, rewards, GPS, record writes or AI. */
@RunWith(AndroidJUnit4.class)
public final class MissionCompletionDialogTest {
    private static final String MISSION = "합성 미션 · 물 한 잔 마시기";

    @Before public void requireDisposablePreviewWithoutProviderPermissions() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED); assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION));
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION));
    }

    @Test public void confirmationIsCenteredWithCancelOnTheLeftAndCompletionOnTheRight() throws Exception {
        AtomicInteger completed = new AtomicInteger();
        try (Fixture fixture = new Fixture(MISSION, 1f, 0, completed)) {
            fixture.check(() -> {
                Rect surface = visible(fixture.surface()), usable = fixture.usable();
                assertTrue("The central popup must fit between system bars", usable.contains(surface));
                assertEquals("Popup is centered horizontally", usable.exactCenterX(), surface.exactCenterX(), DesignUi.dp(fixture.context, 2));
                assertEquals("Popup is centered vertically, not attached to the bottom", usable.exactCenterY(), surface.exactCenterY(), DesignUi.dp(fixture.context, 8));
                assertTrue("A central popup leaves visible backdrop above", surface.top > usable.top + DesignUi.dp(fixture.context, 12));
                assertTrue("A central popup leaves visible backdrop below", surface.bottom < usable.bottom - DesignUi.dp(fixture.context, 12));
                assertNotNull(exactText(fixture.surface(), fixture.context.getString(R.string.mission_confirm_title)));
                assertNotNull(exactText(fixture.surface(), MISSION));
                assertHorizontalActions(fixture);
                assertFits(fixture.surface());
            });
            fixture.capture("mission-completion-center-synthetic.png");
            assertEquals(0, completed.get());
        }
    }

    @Test public void theLeftActionClosesWithoutCompletingTheMission() {
        AtomicInteger completed = new AtomicInteger();
        try (Fixture fixture = new Fixture(MISSION, 1f, 0, completed)) {
            fixture.tap(fixture.cancel());
            fixture.check(() -> assertFalse(fixture.dialog.isShowing()));
            assertEquals(0, completed.get());
        }
    }

    @Test public void closeOutsideAndSystemBackNeverCompleteTheMission() {
        AtomicInteger completed = new AtomicInteger();
        for (int route = 0; route < 3; route++) {
            try (Fixture fixture = new Fixture(MISSION, 1f, 0, completed)) {
                if (route == 0) fixture.tap(fixture.tag("mission-completion-close"));
                else if (route == 1) {
                    Rect[] surface = {null}, usable = {null};
                    fixture.check(() -> { surface[0] = visible(fixture.surface()); usable[0] = fixture.usable(); });
                    assertTrue(surface[0].top > usable[0].top);
                    touch(usable[0].exactCenterX(), (usable[0].top + surface[0].top) / 2f);
                    idle(250);
                } else {
                    InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
                    idle(250);
                }
                fixture.check(() -> assertFalse("Every dismiss route closes the popup", fixture.dialog.isShowing()));
                assertEquals("Dismissing a prompt is never completion", 0, completed.get());
            }
        }
    }

    @Test public void theRightActionCompletesExactlyOnceEvenWhenItsViewIsClickedAgain() {
        AtomicInteger completed = new AtomicInteger();
        try (Fixture fixture = new Fixture(MISSION, 1f, 0, completed)) {
            fixture.check(() -> {
                View confirm = fixture.confirm();
                assertTrue(confirm.performClick());
                confirm.performClick();
                assertFalse(fixture.dialog.isShowing());
            });
            assertEquals("One choice must dispatch only one completion", 1, completed.get());
        }
    }

    @Test public void narrowLargeTextKeepsLongMissionReadableAndBothActionsHorizontalAndReachable() throws Exception {
        String mission = "합성 미션 · 긴 설명이 있어도 제목을 생략하지 않고 보여주세요. "
                + "편안한 속도로 10분 걷고 가볍게 어깨와 다리를 스트레칭하기. "
                + "이 화면은 실제 추천이나 개인 기록이 아닌 큰 글씨 화면 검증 자료입니다.";
        AtomicInteger completed = new AtomicInteger();
        try (Fixture fixture = new Fixture(mission, 1.8f, 320, completed)) {
            fixture.reveal(fixture.confirm());
            fixture.check(() -> {
                assertEquals(1.8f, fixture.context.getResources().getConfiguration().fontScale, .001f);
                assertTrue(fixture.dialog.getWindow().getDecorView().getWidth() <= DesignUi.dp(fixture.context, 320));
                assertNotNull(exactText(fixture.surface(), mission));
                assertFits(fixture.surface()); assertHorizontalActions(fixture);
                assertTrue("Surface remains inside the usable display", fixture.usable().contains(visible(fixture.surface())));
            });
            fixture.capture("mission-completion-large-font-synthetic.png");
            fixture.tap(fixture.cancel());
            assertEquals(0, completed.get());
        }
    }

    private static void assertHorizontalActions(Fixture fixture) {
        View cancel = fixture.cancel(), confirm = fixture.confirm();
        Rect left = visible(cancel), right = visible(confirm);
        assertEquals(fixture.context.getString(R.string.mission_confirm_cancel), ((TextView) cancel).getText().toString());
        assertEquals(fixture.context.getString(R.string.mission_confirm_action), ((TextView) confirm).getText().toString());
        assertEquals("The two actions share one horizontal row", left.top, right.top, 1);
        assertEquals(left.bottom, right.bottom, 1);
        assertEquals("Actions have equally usable widths", cancel.getWidth(), confirm.getWidth(), 1);
        assertTrue("Completion must be on the physical right", right.left > left.left && right.left >= left.right);
        for (View action : new View[]{cancel, confirm}) {
            Rect bounds = visible(action);
            assertTrue("Action has a complete accessible touch height", action.getHeight() >= DesignUi.dp(fixture.context, 48));
            assertTrue("Action has a complete accessible touch width", action.getWidth() >= DesignUi.dp(fixture.context, 48));
            assertTrue("Whole action height remains visible", bounds.height() >= action.getHeight() - 1);
            assertTrue("Whole action width remains visible", bounds.width() >= action.getWidth() - 1);
        }
    }

    private static final class Fixture implements AutoCloseable {
        final ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class);
        Context context;
        Dialog dialog;
        MainActivity activity;
        Fixture(String mission, float scale, int widthDp, AtomicInteger completed) {
            host.onActivity(owner -> {
                activity = owner;
                if (scale == 1f) context = owner;
                else {
                    Configuration configuration = new Configuration(owner.getResources().getConfiguration());
                    configuration.fontScale = scale;
                    ContextThemeWrapper wrapper = new ContextThemeWrapper(owner, owner.getTheme());
                    wrapper.applyOverrideConfiguration(configuration); context = wrapper;
                }
                dialog = MissionCompletionDialog.show(context, mission, completed::incrementAndGet);
                assertNotNull(dialog.getWindow());
                if (widthDp > 0) dialog.getWindow().setLayout(DesignUi.dp(context, widthDp), dialog.getWindow().getAttributes().height);
            });
            idle(350); check(() -> assertTrue(dialog.isShowing()));
        }
        void check(Runnable assertion) { host.onActivity(owner -> assertion.run()); }
        View surface() { return tag("mission-completion-dialog"); }
        View confirm() { return dialog.findViewById(android.R.id.button1); }
        View cancel() { return dialog.findViewById(android.R.id.button2); }
        View tag(String tag) { View view = dialog.getWindow().getDecorView().findViewWithTag(tag); assertNotNull(tag, view); return view; }
        Rect usable() { Rect frame = new Rect(); activity.getWindow().getDecorView().getWindowVisibleDisplayFrame(frame); assertTrue(frame.height() > 0); return frame; }
        void reveal(View view) { check(() -> { assertNotNull(view); view.requestRectangleOnScreen(new Rect(0, 0, view.getWidth(), view.getHeight()), true); }); idle(200); }
        void tap(View view) { Rect[] rect = {null}; check(() -> rect[0] = visible(view)); touch(rect[0].exactCenterX(), rect[0].exactCenterY()); idle(250); }
        void capture(String name) throws Exception {
            if (!"true".equals(InstrumentationRegistry.getArguments().getString("missionCompletionScreenshots"))) return;
            Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot(); assertNotNull(bitmap);
            try (FileOutputStream output = new FileOutputStream(new File(InstrumentationRegistry.getInstrumentation().getTargetContext().getCacheDir(), name))) {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
            } finally { bitmap.recycle(); }
        }
        @Override public void close() { host.onActivity(owner -> { if (dialog != null) dialog.dismiss(); }); host.close(); }
    }

    private static View exactText(View view, String expected) {
        if (view instanceof TextView && expected.contentEquals(((TextView) view).getText())) return view;
        if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++) {
            View found = exactText(((ViewGroup) view).getChildAt(index), expected); if (found != null) return found;
        }
        return null;
    }
    private static void assertFits(View view) {
        if (view.getVisibility() != View.VISIBLE) return;
        if (view instanceof TextView) {
            TextView text = (TextView) view;
            if (text.length() > 0) {
                Layout layout = text.getLayout(); assertNotNull(layout);
                assertEquals("All text is laid out", text.length(), layout.getLineEnd(layout.getLineCount() - 1));
                int width = text.getWidth() - text.getCompoundPaddingLeft() - text.getCompoundPaddingRight();
                for (int line = 0; line < layout.getLineCount(); line++) {
                    assertEquals("No ellipsized mission text", 0, layout.getEllipsisCount(line));
                    assertTrue("Every line fits", layout.getLineMax(line) <= width + 1);
                }
                assertTrue("Text height is not clipped", layout.getHeight() <= text.getHeight() - text.getCompoundPaddingTop() - text.getCompoundPaddingBottom() + 1);
            }
        }
        if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++) assertFits(((ViewGroup) view).getChildAt(index));
    }
    private static Rect visible(View view) { Rect bounds = new Rect(); assertTrue(view != null && view.getGlobalVisibleRect(bounds)); assertTrue(bounds.width() > 0 && bounds.height() > 0); return bounds; }
    private static void touch(float x, float y) { long down = SystemClock.uptimeMillis(); inject(down, MotionEvent.ACTION_DOWN, x, y); SystemClock.sleep(80); inject(down, MotionEvent.ACTION_UP, x, y); }
    private static void inject(long down, int action, float x, float y) {
        MotionEvent event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0); event.setSource(InputDevice.SOURCE_TOUCHSCREEN);
        try { assertTrue(InstrumentationRegistry.getInstrumentation().getUiAutomation().injectInputEvent(event, true)); }
        finally { event.recycle(); }
    }
    private static void idle(long millis) { SystemClock.sleep(millis); InstrumentationRegistry.getInstrumentation().waitForIdleSync(); }
}
