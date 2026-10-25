package com.daniel.health.morrow;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.text.LineBreaker;
import android.text.Layout;
import android.view.ContextThemeWrapper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.ui.DesignUi;
import com.daniel.health.morrow.ui.RecordCelebrationView;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;

/** Local design-preview host only: no real account, record, preferences, location, or HTTP. */
@RunWith(AndroidJUnit4.class)
public final class RecordCelebrationLayoutTest {
    @Before public void requireDisposablePackageWithoutLocationPermissions() {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
        assertEquals(PackageManager.PERMISSION_DENIED,
                target.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION));
        assertEquals(PackageManager.PERMISSION_DENIED,
                target.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION));
    }

    @Test public void beginsHiddenAndDoesNotPersistTheAcknowledgmentInViewState() {
        main(() -> {
            RecordCelebrationView view = new RecordCelebrationView(context(1f));
            assertEquals(View.GONE, view.getVisibility());
            assertEquals("record-save-feedback", view.getTag());
            assertFalse(view.isSaveEnabled());
            assertFalse(view.isClickable());
            assertFalse(view.isCelebrating());
            assertEquals(LineBreaker.BREAK_STRATEGY_HIGH_QUALITY, title(view).getBreakStrategy());
            assertEquals(View.GONE, view.findViewWithTag("record-feedback-sparks").getVisibility());
        });
    }

    @Test public void firstTodayRecordUsesTheCompactCelebrationWhileRepeatAndEditStayQuiet() {
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            host.onActivity(activity -> {
                TestView view = attach(activity, true, false);
                view.show("4일 연속 기록했어요!", "오늘 첫 기록을 남겼어요.", true, false, null);
                assertEquals(View.VISIBLE, view.getVisibility());
                assertTrue(view.isCelebrating());
                assertEquals(View.VISIBLE, view.findViewWithTag("record-feedback-sparks").getVisibility());
                assertEquals("4일 연속 기록했어요!", title(view).getText().toString());
                assertEquals("오늘 첫 기록을 남겼어요.", subtitle(view).getText().toString());
                view.show("기록을 저장했어요", "", false, false, null);
                assertFalse(view.isCelebrating());
                assertEquals(View.GONE, view.findViewWithTag("record-feedback-sparks").getVisibility());
                assertEquals(View.GONE, subtitle(view).getVisibility());
                assertEquals("기록을 저장했어요", title(view).getText().toString());
                view.show("기록을 수정했어요", null, false, false, null);
                assertFalse(view.isCelebrating());
                assertEquals("기록을 수정했어요", title(view).getText().toString());
                view.dismiss();
            });
        }
    }

    @Test public void reducedMotionAndTouchExplorationUseAStaticCheckWithoutSparks() {
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            host.onActivity(activity -> {
                for (int mode = 0; mode < 2; mode++) {
                    TestView view = attach(activity, mode == 1, mode == 1);
                    view.show("첫 기록을 남겼어요!", "오늘도 한 걸음 나아갔어요.", true, true, null);
                    assertFalse(view.isCelebrating());
                    assertEquals(View.GONE, view.findViewWithTag("record-feedback-sparks").getVisibility());
                    assertEquals(1f, view.getAlpha(), 0f);
                    assertEquals(0f, view.getTranslationY(), 0f);
                    assertEquals("첫 기록을 남겼어요!. 오늘도 한 걸음 나아갔어요.",
                            view.getContentDescription().toString());
                    assertEquals(View.ACCESSIBILITY_LIVE_REGION_NONE, view.getAccessibilityLiveRegion());
                    view.dismiss();
                }
            });
        }
    }

    @Test public void narrowLargeTextWrapsWithoutEllipsisOrFixedHeightClipping() {
        main(() -> {
            TestView view = new TestView(context(1.8f), false, false);
            view.show("365일 연속 기록했어요!", "오늘 첫 기록을 남겼어요.", true, true, null);
            measure(view, 288);
            assertReadable(title(view));
            assertReadable(subtitle(view));
            assertTrue(title(view).getLineCount() > 1);
            assertTrue(view.getHeight() >= title(view).getHeight() + subtitle(view).getHeight());
            assertTrue(view.getHeight() < DesignUi.dp(view.getContext(), 220));
            view.dismiss();
        });
    }

    @Test public void simpleSaveIsSlimAndDoesNotCreateAnExtraConfirmationButton() {
        main(() -> {
            TestView view = new TestView(context(1f), false, false);
            view.show("기록을 저장했어요", "", false, false, null);
            measure(view, 320);
            assertTrue(view.getHeight() <= DesignUi.dp(view.getContext(), 72));
            assertEquals(View.GONE, subtitle(view).getVisibility());
            assertFalse(view.isClickable());
            assertFalse(view.isFocusable());
            assertReadable(title(view));
            view.dismiss();
        });
    }

    @Test public void explicitDismissAndSubsequentDetachCompleteExactlyOnce() {
        AtomicInteger count = new AtomicInteger();
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            host.onActivity(activity -> {
                TestView view = attach(activity, true, false);
                view.show("7일 연속 기록했어요!", "", true, true, count::incrementAndGet);
                view.dismiss();
                view.dismiss();
                ((ViewGroup) view.getParent()).removeView(view);
                assertEquals(View.GONE, view.getVisibility());
                assertFalse(view.isCelebrating());
                assertEquals(View.GONE, view.findViewWithTag("record-feedback-sparks").getVisibility());
                assertEquals(1, count.get());
            });
        }
        assertEquals(1, count.get());
    }

    @Test public void detachCancelsPresentationAndReattachingDoesNotReplayIt() {
        AtomicInteger count = new AtomicInteger();
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            host.onActivity(activity -> {
                TestView view = attach(activity, true, false);
                view.show("4일 연속 기록했어요!", "", true, false, count::incrementAndGet);
                ViewGroup parent = (ViewGroup) view.getParent();
                parent.removeView(view);
                assertEquals(1, count.get());
                parent.addView(view, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
                assertEquals(View.GONE, view.getVisibility());
                assertFalse(view.isCelebrating());
                assertEquals(1, count.get());
            });
        }
        assertEquals(1, count.get());
    }

    @Test public void windowHiddenStopsTheAnimationAndDoesNotResumeWhenVisible() {
        AtomicInteger count = new AtomicInteger();
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            host.onActivity(activity -> {
                TestView view = attach(activity, true, false);
                view.show("4일 연속 기록했어요!", "", true, false, count::incrementAndGet);
                view.windowVisibility(View.INVISIBLE);
                assertEquals(1, count.get());
                view.windowVisibility(View.VISIBLE);
                assertEquals(View.GONE, view.getVisibility());
                assertFalse(view.isCelebrating());
                assertEquals(1, count.get());
            });
        }
    }

    @Test public void replacingTheMessageFinishesThePreviousPresentationOnlyOnce() {
        AtomicInteger first = new AtomicInteger(), second = new AtomicInteger();
        main(() -> {
            TestView view = new TestView(context(1f), false, false);
            view.show("첫 기록을 남겼어요!", "", true, false, first::incrementAndGet);
            view.show("기록을 저장했어요", "", false, false, second::incrementAndGet);
            assertEquals(1, first.get());
            assertEquals(0, second.get());
            view.dismiss();
            view.dismiss();
            assertEquals(1, first.get());
            assertEquals(1, second.get());
        });
    }

    @Test public void messageExpiresWithoutAUserActionAndCompletesOnce() throws Exception {
        CountDownLatch expired = new CountDownLatch(1);
        AtomicInteger count = new AtomicInteger();
        RecordCelebrationView[] view = {null};
        try (ActivityScenario<MainActivity> host = ActivityScenario.launch(MainActivity.class)) {
            host.onActivity(activity -> {
                view[0] = attach(activity, false, false);
                view[0].show("기록을 저장했어요", "", false, false, () -> {
                    count.incrementAndGet();
                    expired.countDown();
                });
            });
            assertTrue("Feedback should disappear without a confirmation button", expired.await(5, TimeUnit.SECONDS));
            host.onActivity(activity -> {
                assertEquals(View.GONE, view[0].getVisibility());
                view[0].dismiss();
                assertEquals(1, count.get());
            });
        }
        assertEquals(1, count.get());
    }

    private static TestView attach(MainActivity activity, boolean motion, boolean accessible) {
        TestView view = new TestView(activity, motion, accessible);
        ((ViewGroup) activity.getWindow().getDecorView()).addView(view,
                new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        assertTrue(view.isAttachedToWindow());
        return view;
    }

    private static Context context(float fontScale) {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        ContextThemeWrapper context = new ContextThemeWrapper(target, R.style.Theme_Morrow);
        Configuration configuration = new Configuration(target.getResources().getConfiguration());
        configuration.fontScale = fontScale;
        context.applyOverrideConfiguration(configuration);
        return context;
    }

    private static TextView title(RecordCelebrationView view) { return view.findViewWithTag("record-feedback-title"); }
    private static TextView subtitle(RecordCelebrationView view) { return view.findViewWithTag("record-feedback-subtitle"); }

    private static void measure(View view, int widthDp) {
        int width = DesignUi.dp(view.getContext(), widthDp);
        view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        view.layout(0, 0, width, view.getMeasuredHeight());
    }

    private static void assertReadable(TextView copy) {
        Layout layout = copy.getLayout();
        assertNotNull(layout);
        assertTrue(copy.getHeight() >= layout.getHeight());
        for (int line = 0; line < layout.getLineCount(); line++) {
            assertEquals(0, layout.getEllipsisCount(line));
            assertTrue(layout.getLineWidth(line) <= copy.getWidth() + 1f);
        }
    }

    private static void main(Runnable action) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(action);
    }

    private static final class TestView extends RecordCelebrationView {
        private final boolean motion;
        private final boolean accessible;
        TestView(Context context, boolean motion, boolean accessible) {
            super(context);
            this.motion = motion;
            this.accessible = accessible;
        }
        @Override protected boolean motionAllowed() { return motion; }
        @Override protected boolean accessibilityMode() { return accessible; }
        void windowVisibility(int visibility) { onWindowVisibilityChanged(visibility); }
    }
}
