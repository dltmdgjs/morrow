package com.daniel.health.morrow;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.text.Layout;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import com.daniel.health.morrow.remote.MissionCollectionMemoryGateway;
import com.daniel.health.morrow.reminders.LocalReminderManager;
import com.daniel.health.morrow.reminders.ReminderPolicy;
import com.daniel.health.morrow.ui.DesignUi;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.InetAddress;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.withContentDescription;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;

/** Disposable local account; settings and permission UI never read or write health/server data. */
@RunWith(AndroidJUnit4.class)
public final class ReminderSettingsUiTest {
    private Context context;
    private MockWebServer server;
    private MissionCollectionMemoryGateway memory;
    private ActivityScenario<ReminderSettingsActivity> scenario;
    private final AtomicInteger requests = new AtomicInteger();

    @Before public void isolateWithoutRealSessionOrProviders() throws Exception {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        assertFalse(BuildConfig.MAPS_CONFIGURED); assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
        server = new MockWebServer();
        server.setDispatcher(new Dispatcher() {
            @Override public MockResponse dispatch(RecordedRequest request) {
                requests.incrementAndGet(); return new MockResponse().setResponseCode(500);
            }
        });
        server.start(InetAddress.getByName("127.0.0.1"), 0);
        memory = new MissionCollectionMemoryGateway(server.url("/").newBuilder().host("127.0.0.1").build().toString());
        main(memory::install);
    }

    @After public void closeOnlyDisposableActivityAndSession() throws Exception {
        if (context == null || !"com.daniel.health.morrow.e2e".equals(context.getPackageName())) return;
        try {
            if (scenario != null) scenario.close();
            main(() -> {
                LocalReminderManager reminders = LocalReminderManager.get(context);
                for (ReminderPolicy.Kind kind : ReminderPolicy.Kind.values()) reminders.setEnabled(kind, false);
                if (memory != null) memory.discard();
                reminders.synchronize();
            });
        } finally {
            if (server != null) server.shutdown();
        }
        assertEquals("Settings cannot contact a server, OpenAI or records API", 0, requests.get());
    }

    @Test public void allTypesStartOffWithoutRequestingPermissionOrSendingHealthData() throws Exception {
        launch();
        scenario.onActivity(activity -> {
            View root = activity.getWindow().getDecorView();
            for (String kind : new String[]{"record", "workout", "mission"}) {
                View toggle = required(root, "reminder-" + kind + "-toggle");
                AccessibilityNodeInfo node = AccessibilityNodeInfo.obtain();
                try {
                    toggle.onInitializeAccessibilityNodeInfo(node);
                    assertTrue(node.isCheckable()); assertFalse(node.isChecked());
                    assertEquals("android.widget.CheckBox", node.getClassName());
                } finally { node.recycle(); }
                assertNotNull(required(root, "reminder-" + kind + "-time"));
            }
            assertNotNull(findText(root, "시간은 한국 시간 기준이에요."));
            assertNotNull(findText(root, "설정은 이 기기에 계정별로 저장돼요. 로그아웃하면 알림이 중단돼요."));
            View system = required(root, "reminder-system-settings");
            assertEquals(View.VISIBLE, system.getVisibility());
            assertNotSame("Per-channel recovery cannot depend on the app-wide permission notice",
                    required(root, "reminder-permission-notice"), system.getParent());
        });
        assertEquals(0, requests.get());
        capture("reminder-settings.png");
    }

    @Test public void customTimePickerCancelsWithoutSavingAndHasHorizontalActions() throws Exception {
        launch();
        onView(withTagValue(is("reminder-record-time"))).perform(click());
        scenario.onActivity(activity -> {
            assertNotNull("A time click must open its dialog", timeDialog(activity));
            assertTrue(timeDialog(activity).isShowing());
        });
        onView(withText("기록 알림 시간")).inRoot(isDialog()).check(matches(isDisplayed()));
        onView(withTagValue(is("reminder-hour-wheel"))).inRoot(isDialog()).check(matches(isDisplayed()));
        onView(withTagValue(is("reminder-minute-wheel"))).inRoot(isDialog()).check(matches(isDisplayed()));
        capture("reminder-time.png");
        onView(withTagValue(is("reminder-time-cancel"))).inRoot(isDialog()).perform(click());
        onView(withText("기록 알림 시간")).check(doesNotExist());
        scenario.onActivity(activity -> {
            ReminderPolicy.Settings settings = LocalReminderManager.get(activity).settings();
            assertEquals(21 * 60, settings.minute(ReminderPolicy.Kind.RECORD));
            assertFalse(settings.enabled(ReminderPolicy.Kind.RECORD));
        });
    }

    @Test public void choosingATimeDoesNotImplicitlyEnableTheReminderAndSurvivesRecreation() {
        launch();
        onView(withTagValue(is("reminder-workout-time"))).perform(click());
        // Change both wheels through visible controls, not the manager or a test-only setter.
        onView(withContentDescription("18시")).inRoot(isDialog()).perform(click());
        onView(withContentDescription("1분")).inRoot(isDialog()).perform(click());
        onView(withTagValue(is("reminder-time-save"))).inRoot(isDialog()).perform(click());
        scenario.recreate();
        scenario.onActivity(activity -> {
            ReminderPolicy.Settings settings = LocalReminderManager.get(activity).settings();
            assertEquals(18 * 60 + 1, settings.minute(ReminderPolicy.Kind.WORKOUT));
            assertFalse(settings.enabled(ReminderPolicy.Kind.WORKOUT));
            assertEquals("18:01", ((TextView) required(activity.getWindow().getDecorView(), "reminder-workout-time")).getText().toString());
        });
    }

    @Test public void replacingTheAccountSessionClosesTheSettingsInsteadOfEditingAnotherAccount() throws Exception {
        launch();
        scenario.onActivity(activity -> {
            memory.discard();
            required(activity.getWindow().getDecorView(), "reminder-record-time").performClick();
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        main(() -> {
            for (Activity activity : new ArrayList<>(ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)))
                assertFalse(activity instanceof ReminderSettingsActivity);
        });
        assertEquals(0, requests.get());
    }

    @Test public void settingsAndCustomTimePickerWrapAt320DpWithLargeFonts() throws Exception {
        launch();
        Configuration[] previous = new Configuration[1];
        try {
            scenario.onActivity(activity -> {
                previous[0] = new Configuration(activity.getResources().getConfiguration());
                Configuration enlarged = new Configuration(previous[0]); enlarged.fontScale = 1.5f;
                // Only this disposable Activity's resources change; no global emulator setting.
                activity.getResources().updateConfiguration(enlarged, activity.getResources().getDisplayMetrics());
                invokeBuild(activity);
                View shell = ((ViewGroup) activity.findViewById(android.R.id.content)).getChildAt(0);
                shell.setLayoutParams(new FrameLayout.LayoutParams(DesignUi.dp(activity, 320), -1, Gravity.CENTER_HORIZONTAL));
            });
            idle();
            scenario.onActivity(activity -> {
                View root = activity.getWindow().getDecorView();
                View shell = required(root, "reminder-settings-screen");
                assertEquals(DesignUi.dp(activity, 320), shell.getWidth());
                assertEquals(1.5f, activity.getResources().getConfiguration().fontScale, .001f);
                assertTextFits(shell);
                for (String kind : new String[]{"record", "workout", "mission"}) {
                    assertTrue(required(root, "reminder-" + kind + "-toggle").getHeight() >= DesignUi.dp(activity, 48));
                    View time = required(root, "reminder-" + kind + "-time");
                    assertTrue(time.getHeight() >= DesignUi.dp(activity, 48));
                    assertTrue(time.getWidth() >= DesignUi.dp(activity, 88));
                    assertTrue(time.getPaddingLeft() >= DesignUi.dp(activity, 16));
                    assertTrue(time.getPaddingRight() >= DesignUi.dp(activity, 16));
                    assertFalse(time.getContentDescription().toString().isEmpty());
                }
                required(root, "reminder-workout-time").performClick();
                Dialog dialog = timeDialog(activity);
                assertNotNull(dialog.getWindow());
                dialog.getWindow().setLayout(DesignUi.dp(activity, 320), dialog.getWindow().getAttributes().height);
            });
            idle();
            scenario.onActivity(activity -> {
                View root = timeDialog(activity).getWindow().getDecorView();
                assertTextFits(root);
                View cancel = required(root, "reminder-time-cancel"), save = required(root, "reminder-time-save");
                assertSame(cancel.getParent(), save.getParent());
                assertEquals(LinearLayout.HORIZONTAL, ((LinearLayout) save.getParent()).getOrientation());
                assertTrue("The primary action stays on the right", save.getLeft() >= cancel.getRight());
                assertTrue(cancel.getHeight() >= DesignUi.dp(activity, 48));
                assertTrue(save.getHeight() >= DesignUi.dp(activity, 48));
                assertFalse(required(root, "reminder-hour-wheel").getContentDescription().toString().isEmpty());
                assertFalse(required(root, "reminder-minute-wheel").getContentDescription().toString().isEmpty());
                timeDialog(activity).dismiss();
            });
        } finally {
            if (previous[0] != null) scenario.onActivity(activity -> activity.getResources()
                    .updateConfiguration(previous[0], activity.getResources().getDisplayMetrics()));
        }
        assertEquals(0, requests.get());
    }

    private void launch() { scenario = ActivityScenario.launch(ReminderSettingsActivity.class); }
    private void capture(String name) throws Exception {
        idle();
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull("Native UI screenshot must be available", bitmap);
        try (FileOutputStream output = new FileOutputStream(new File(context.getExternalFilesDir(null), name))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { bitmap.recycle(); }
    }
    private static void idle() {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        SystemClock.sleep(250);
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
    }
    private static void invokeBuild(ReminderSettingsActivity activity) {
        try {
            Method method = ReminderSettingsActivity.class.getDeclaredMethod("build"); method.setAccessible(true); method.invoke(activity);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }
    private static Dialog timeDialog(ReminderSettingsActivity activity) {
        try {
            Field field = ReminderSettingsActivity.class.getDeclaredField("timeDialog"); field.setAccessible(true); return (Dialog) field.get(activity);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }
    private static void assertTextFits(View root) {
        if (root.getVisibility() == View.GONE) return;
        if (root instanceof TextView) {
            TextView text = (TextView) root; Layout layout = text.getLayout();
            assertNotNull("Text must be laid out: " + text.getText(), layout);
            int width = text.getWidth() - text.getCompoundPaddingLeft() - text.getCompoundPaddingRight();
            assertTrue("Text needs positive width: " + text.getText(), width > 0);
            for (int line = 0; line < layout.getLineCount(); line++) {
                assertEquals("No hidden ellipsis: " + text.getText(), 0, layout.getEllipsisCount(line));
                // Layout.getLineWidth includes trailing spaces at wrapped line ends. Those
                // advances can extend beyond the width even when all visible text fits.
                // getLineMax retains the leading margin but excludes trailing whitespace.
                float visibleWidth = layout.getLineMax(line);
                assertTrue("Visible text must wrap inside its bounds (" + visibleWidth + " <= " + width + "): "
                        + text.getText(), visibleWidth <= width + 2);
            }
        }
        if (root instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) root).getChildCount(); index++)
            assertTextFits(((ViewGroup) root).getChildAt(index));
    }
    private static void main(Runnable action) { InstrumentationRegistry.getInstrumentation().runOnMainSync(action); }
    private static View required(View root, String tag) { View found = root.findViewWithTag(tag); assertNotNull(tag, found); return found; }
    private static TextView findText(View root, String text) {
        if (root instanceof TextView && text.contentEquals(((TextView) root).getText())) return (TextView) root;
        if (root instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) root).getChildCount(); i++) {
            TextView found = findText(((ViewGroup) root).getChildAt(i), text); if (found != null) return found;
        }
        return null;
    }
}
