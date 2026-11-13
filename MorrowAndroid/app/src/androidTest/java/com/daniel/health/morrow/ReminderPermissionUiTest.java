package com.daniel.health.morrow;

import android.Manifest;
import android.app.UiAutomation;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.SystemClock;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.remote.MissionCollectionMemoryGateway;
import com.daniel.health.morrow.reminders.LocalReminderManager;
import com.daniel.health.morrow.reminders.ReminderPolicy;
import java.net.InetAddress;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import okhttp3.mockwebserver.Dispatcher;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/** Run separately with POST_NOTIFICATIONS initially denied in the disposable package.
 * The runner never grants/revokes permissions, changes accessibility flags, or uses user data. */
@RunWith(AndroidJUnit4.class)
public final class ReminderPermissionUiTest {
    private Context context;
    private MockWebServer server;
    private MissionCollectionMemoryGateway memory;
    private ActivityScenario<ReminderSettingsActivity> scenario;
    private final AtomicInteger requests = new AtomicInteger();

    @Before public void requireDeniedPermissionAndAnIsolatedSyntheticAccount() throws Exception {
        assumeTrue(Build.VERSION.SDK_INT >= 33);
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        assertFalse(BuildConfig.MAPS_CONFIGURED); assertFalse(BuildConfig.GOOGLE_LOGIN_CONFIGURED);
        assertEquals("Root must prepare the disposable permission before starting instrumentation",
                PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS));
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

    @After public void restoreOnlyTheSyntheticSession() throws Exception {
        if (context == null || !"com.daniel.health.morrow.e2e".equals(context.getPackageName())) return;
        try {
            if (scenario != null) scenario.close();
            main(() -> {
                LocalReminderManager reminders = LocalReminderManager.get(context);
                for (ReminderPolicy.Kind kind : ReminderPolicy.Kind.values()) reminders.setEnabled(kind, false);
                if (memory != null) memory.discard();
                reminders.synchronize();
            });
        } finally { if (server != null) server.shutdown(); }
        assertEquals("Permission UI cannot contact records, an external provider or AI", 0, requests.get());
    }

    @Test public void denyingTheNativePermissionKeepsRecordReminderOffAndSettingsUsable() {
        scenario = ActivityScenario.launch(ReminderSettingsActivity.class);
        scenario.onActivity(activity -> {
            View toggle = activity.getWindow().getDecorView().findViewWithTag("reminder-record-toggle");
            assertNotNull(toggle); assertTrue(toggle.performClick());
        });
        clickObservedNativeDenyButton();
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        scenario.onActivity(activity -> {
            assertNotNull(activity.getWindow().getDecorView().findViewWithTag("reminder-settings-screen"));
            assertFalse(activity.isFinishing());
            LocalReminderManager reminders = LocalReminderManager.get(activity);
            assertFalse(reminders.settings().enabled(ReminderPolicy.Kind.RECORD));
            assertFalse(reminders.notificationsAllowed());
            View time = activity.getWindow().getDecorView().findViewWithTag("reminder-record-time");
            assertNotNull(time); assertTrue(time.isEnabled());
        });
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS));
        assertEquals(0, requests.get());
    }

    private static void clickObservedNativeDenyButton() {
        UiAutomation automation = InstrumentationRegistry.getInstrumentation().getUiAutomation();
        long deadline = SystemClock.uptimeMillis() + 7_000;
        while (SystemClock.uptimeMillis() < deadline) {
            AccessibilityNodeInfo root = automation.getRootInActiveWindow();
            if (root != null) {
                try {
                    CharSequence owner = root.getPackageName();
                    String packageName = owner == null ? "" : owner.toString();
                    if (packageName.contains("permissioncontroller") || packageName.contains("packageinstaller")) {
                        AccessibilityNodeInfo deny = findDeny(root, true);
                        if (deny == null) deny = findDeny(root, false);
                        if (deny != null) {
                            try {
                                assertTrue("The observed native Deny control must accept a click",
                                        deny.performAction(AccessibilityNodeInfo.ACTION_CLICK));
                                return;
                            } finally { deny.recycle(); }
                        }
                    }
                } finally { root.recycle(); }
            }
            SystemClock.sleep(80);
        }
        fail("No visible native permission Deny control was observed; no guessed coordinate was clicked");
    }

    /** Read the live accessibility tree first; never click an assumed position or unrelated app. */
    private static AccessibilityNodeInfo findDeny(AccessibilityNodeInfo node, boolean byId) {
        String viewId = node.getViewIdResourceName();
        CharSequence text = node.getText();
        boolean matched = byId ? viewId != null && viewId.endsWith("/permission_deny_button")
                : text != null && Set.of("Don't allow", "Don’t allow", "허용 안 함", "허용안함", "허용하지 않음").contains(text.toString());
        if (matched && node.isVisibleToUser() && node.isEnabled() && node.isClickable())
            return AccessibilityNodeInfo.obtain(node);
        for (int i = 0; i < node.getChildCount(); i++) {
            AccessibilityNodeInfo child = node.getChild(i);
            if (child == null) continue;
            try {
                AccessibilityNodeInfo found = findDeny(child, byId); if (found != null) return found;
            } finally { child.recycle(); }
        }
        return null;
    }

    private static void main(Runnable action) { InstrumentationRegistry.getInstrumentation().runOnMainSync(action); }
}
