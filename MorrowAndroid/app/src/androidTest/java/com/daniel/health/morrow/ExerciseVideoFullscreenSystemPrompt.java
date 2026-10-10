package com.daniel.health.morrow;

import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.UiAutomation;
import android.content.Context;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;
import androidx.test.platform.app.InstrumentationRegistry;
import java.util.List;
import static org.junit.Assert.fail;

/** Normal first-use fullscreen education acknowledgement, restricted to a known Android window. */
final class ExerciseVideoFullscreenSystemPrompt {
    private static final String SETTING = "immersive_mode_confirmations";
    private static final String[] SYSTEM_PACKAGES = {"android", "com.android.systemui"};

    private ExerciseVideoFullscreenSystemPrompt() { }

    static void acknowledgeFirstUseEducation() throws InterruptedException {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        if (alreadyConfirmed(context)) return;
        UiAutomation automation = InstrumentationRegistry.getInstrumentation().getUiAutomation();
        AccessibilityServiceInfo service = automation.getServiceInfo();
        int originalFlags = service.flags;
        service.flags |= AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                | AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
        automation.setServiceInfo(service);
        boolean acknowledged = false;
        try {
            // Android deliberately delays its first immersive education overlay. Do not assume
            // that the app's initially focused Dialog means this later system window won't appear.
            long deadline = SystemClock.elapsedRealtime() + 5_000;
            while (SystemClock.elapsedRealtime() < deadline) {
                if (alreadyConfirmed(context)) return;
                PromptState prompt = inspectKnownWindow(automation, !acknowledged);
                if (prompt.clicked) acknowledged = true;
                if (acknowledged && !prompt.present) return;
                Thread.sleep(100);
            }
            if (inspectKnownWindow(automation, false).present) {
                fail("Known Android fullscreen education did not become dismissible or close");
            }
            // Devices that omit this education can continue. The following Espresso operation
            // still requires the actual fullscreen app window to receive focus before interacting.
        } finally {
            service.flags = originalFlags;
            automation.setServiceInfo(service);
        }
    }

    private static boolean alreadyConfirmed(Context context) {
        try {
            // Read only: tests never suppress education or write a global/secure setting.
            return "confirmed".equals(Settings.Secure.getString(context.getContentResolver(), SETTING));
        } catch (SecurityException restricted) {
            return false;
        }
    }

    @SuppressWarnings("deprecation")
    private static PromptState inspectKnownWindow(UiAutomation automation, boolean mayClick) {
        List<AccessibilityWindowInfo> windows = automation.getWindows();
        boolean present = false;
        boolean clicked = false;
        try {
            for (AccessibilityWindowInfo window : windows) {
                if (window.getType() != AccessibilityWindowInfo.TYPE_SYSTEM || !window.isFocused()) continue;
                AccessibilityNodeInfo root = window.getRoot();
                if (root == null) continue;
                try {
                    if (!isKnownSystemPackage(root.getPackageName())) continue;
                    // The WindowManager title is ImmersiveModeConfirmation, but its accessibility
                    // title is localized. Identify only the focused OS education layout, never a
                    // generic dialog/title/OK button or translated text.
                    for (String namespace : SYSTEM_PACKAGES) {
                        if (!hasVisibleMarker(root, window.getId(), namespace + ":id/immersive_cling_title")
                                || !hasVisibleMarker(root, window.getId(), namespace + ":id/immersive_cling_description")) continue;
                        present = true;
                        if (!mayClick || clicked) break;
                        String id = namespace + ":id/ok";
                        List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByViewId(id);
                        try {
                            for (AccessibilityNodeInfo node : nodes) {
                                if (!clicked && node.getWindowId() == window.getId()
                                        && id.equals(node.getViewIdResourceName())
                                        && node.getClassName() != null && "android.widget.Button".contentEquals(node.getClassName())
                                        && node.isVisibleToUser() && node.isEnabled() && node.isClickable()) {
                                    clicked = node.performAction(AccessibilityNodeInfo.ACTION_CLICK);
                                }
                            }
                        } finally {
                            for (AccessibilityNodeInfo node : nodes) node.recycle();
                        }
                        if (clicked) break;
                    }
                } finally { root.recycle(); }
            }
        } finally {
            for (AccessibilityWindowInfo window : windows) window.recycle();
        }
        return new PromptState(present, clicked);
    }

    private static boolean isKnownSystemPackage(CharSequence packageName) {
        if (packageName == null) return false;
        for (String expected : SYSTEM_PACKAGES) if (expected.contentEquals(packageName)) return true;
        return false;
    }

    @SuppressWarnings("deprecation")
    private static boolean hasVisibleMarker(AccessibilityNodeInfo root, int windowId, String id) {
        List<AccessibilityNodeInfo> nodes = root.findAccessibilityNodeInfosByViewId(id);
        try {
            for (AccessibilityNodeInfo node : nodes) {
                if (node.getWindowId() == windowId && id.equals(node.getViewIdResourceName())
                        && node.isVisibleToUser()) return true;
            }
            return false;
        } finally { for (AccessibilityNodeInfo node : nodes) node.recycle(); }
    }

    private static final class PromptState {
        final boolean present;
        final boolean clicked;
        PromptState(boolean present, boolean clicked) { this.present = present; this.clicked = clicked; }
    }
}
