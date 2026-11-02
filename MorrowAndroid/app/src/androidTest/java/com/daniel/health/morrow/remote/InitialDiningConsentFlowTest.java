package com.daniel.health.morrow.remote;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.View;
import android.view.accessibility.AccessibilityNodeInfo;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.BuildConfig;
import com.daniel.health.morrow.NearbyRestaurantsActivity;
import com.daniel.health.morrow.data.NearbyLocationConsent;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withContentDescription;
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;

/**
 * First-entry optional choices with an account kept only in memory. This disposable-package
 * suite never grants an OS permission, obtains GPS, sends HTTP, opens Maps, or persists a login.
 * A permission request is dismissed, never accepted, before inspecting the resulting UI.
 */
@RunWith(AndroidJUnit4.class)
public final class InitialDiningConsentFlowTest {
    private Context context;
    private Field singleton;
    private HealthGateway original;
    private HealthGateway gateway;
    private MemoryStore store;

    @Before public void installMemoryOnlyAccountBehindDisposableGuards() throws Exception {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        assertFalse("Never replace an authenticated device session", HealthGateway.get(target).hasSession());
        assertEquals(PackageManager.PERMISSION_DENIED, target.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION));
        assertEquals(PackageManager.PERMISSION_DENIED, target.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION));
        // Only assign the cleanup target after every guard has passed. @After also runs if
        // @Before fails, so a mistaken live-package invocation must not clear any preference.
        context = target;
        assertTrue(preferences().edit().clear().commit());
        store = new MemoryStore();
        store.replace(account(17, "initial-dining-consent-fixture"));
        gateway = new HealthGateway(BuildConfig.API_BASE_URL, true, store, new Handler(Looper.getMainLooper())::post);
        singleton = HealthGateway.class.getDeclaredField("instance");
        singleton.setAccessible(true);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            try { original = (HealthGateway) singleton.get(null); singleton.set(null, gateway); }
            catch (IllegalAccessException failure) { throw new AssertionError(failure); }
        });
    }

    @After public void restoreOnlyTestOwnedState() {
        try {
            if (singleton != null) InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                try { singleton.set(null, original); }
                catch (IllegalAccessException failure) { throw new AssertionError(failure); }
            });
        } finally {
            if (store != null) store.clear();
            if (context != null) {
                assertTrue(preferences().edit().clear().commit());
                assertDevicePermissionsDenied();
            }
        }
    }

    @Test public void optionalChoicesAreAbsentForGuestsAndUncheckedForTheFirstAuthenticatedEntry() {
        SessionSnapshot authenticated = store.clear();
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            onView(withText("현재 위치를 사용할까요?")).check(matches(isDisplayed()));
            onView(withTagValue(is((Object) "dining-consent-manual"))).check(doesNotExist());
            onView(withTagValue(is((Object) "dining-consent-guidance"))).check(doesNotExist());
            assertNoLocationOrNetwork(host);
        }
        store.replace(authenticated);
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            onView(withText("현재 위치를 사용할까요?")).check(matches(isDisplayed()));
            assertChoiceUnchecked("dining-consent-manual", false);
            if (BuildConfig.MEAL_GUIDANCE_ENABLED) assertChoiceUnchecked("dining-consent-guidance", false);
            else onView(withTagValue(is((Object) "dining-consent-guidance"))).check(doesNotExist());
            assertFalse(gateway.hasMenuComparisonConsent());
            assertFalse(gateway.hasMenuComparisonDecision());
            assertFalse(new NearbyLocationConsent(context).isGranted());
            assertNoLocationOrNetwork(host);
        }
    }

    @Test public void firstLocationAgreementSavesTheExplicitManualChoiceOnceWithoutGrantingGuidance() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            assertChoiceUnchecked("dining-consent-manual", false);
            onView(withTagValue(is((Object) "dining-consent-manual"))).perform(scrollTo(), click());
            assertChoiceUnchecked("dining-consent-manual", true);
            onView(withText("동의하고 현재 위치 확인")).perform(scrollTo(), click());
            dismissPermissionWithoutGranting(host);
            assertTrue(new NearbyLocationConsent(context).isGranted());
            assertTrue(gateway.hasMenuComparisonDecision());
            assertTrue(gateway.hasMenuComparisonConsent());
            assertFalse("A separate optional purpose must not be silently granted", gateway.hasMealGuidanceConsent());
            assertEquals("Only an offered purpose receives a saved choice", BuildConfig.MEAL_GUIDANCE_ENABLED,
                    gateway.hasMealGuidanceDecision());
            host.recreate();
            onView(withText("주변 식당 이용 설정")).check(doesNotExist());
            onView(withText("현재 위치를 사용할까요?")).check(doesNotExist());
            assertNoLocationOrNetwork(host);
        }
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            dismissPermissionWithoutGranting(host);
            onView(withText("주변 식당 이용 설정")).check(doesNotExist());
            assertTrue(gateway.hasMenuComparisonConsent());
            assertNoLocationOrNetwork(host);
        }
    }

    @Test public void existingLocationAgreementAsksUnaskedManualPurposeOnceAndRemembersUncheckedSave() {
        assertTrue(new NearbyLocationConsent(context).grant());
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            onView(withText("주변 식당 이용 설정")).inRoot(isDialog()).check(matches(isDisplayed()));
            assertChoiceUnchecked("dining-consent-manual", false);
            assertNoLocationOrNetwork(host);
            onView(withTagValue(is((Object) "dining-consent-save"))).inRoot(isDialog()).perform(scrollTo(), click());
            dismissPermissionWithoutGranting(host);
            assertDeclined();
            host.recreate();
            onView(withText("주변 식당 이용 설정")).check(doesNotExist());
            assertDeclined();
            assertNoLocationOrNetwork(host);
        }
        assertReentryDoesNotAskAgain();
    }

    @Test public void decliningOrClosingTheOneTimeSheetRemembersTheDecisionWithoutStoppingGeneralSearch() {
        assertTrue(new NearbyLocationConsent(context).grant());
        for (boolean close : new boolean[]{false, true}) {
            store.replace(account(17, close ? "closed-initial-consent" : "declined-initial-consent"));
            try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
                onView(withText("주변 식당 이용 설정")).inRoot(isDialog()).check(matches(isDisplayed()));
                if (close) onView(withContentDescription("닫기")).inRoot(isDialog()).perform(click());
                else onView(withTagValue(is((Object) "dining-consent-decline"))).inRoot(isDialog()).perform(scrollTo(), click());
                dismissPermissionWithoutGranting(host);
                assertDeclined();
                assertTrue(new NearbyLocationConsent(context).isGranted());
                assertNoLocationOrNetwork(host);
            }
            assertReentryDoesNotAskAgain();
        }
    }

    @Test public void rotatingAnUnresolvedInitialSheetRestoresTheChoicesBeforeAnyLocationRequest() {
        assertTrue(new NearbyLocationConsent(context).grant());
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            onView(withText("주변 식당 이용 설정")).inRoot(isDialog()).check(matches(isDisplayed()));
            assertFalse(gateway.hasMenuComparisonDecision());
            host.recreate();
            onView(withText("주변 식당 이용 설정")).inRoot(isDialog()).check(matches(isDisplayed()));
            assertChoiceUnchecked("dining-consent-manual", false);
            assertFalse("Recreation is not an agreement or refusal", gateway.hasMenuComparisonDecision());
            assertNoLocationOrNetwork(host);
            onView(withTagValue(is((Object) "dining-consent-decline"))).inRoot(isDialog()).perform(scrollTo(), click());
            dismissPermissionWithoutGranting(host);
            assertDeclined();
            assertNoLocationOrNetwork(host);
        }
    }

    @Test public void withdrawnDecisionDoesNotPromptAutomaticallyButExplicitSettingsCanEnableItAgain() {
        assertTrue(new NearbyLocationConsent(context).grant());
        assertTrue(gateway.grantMenuComparisonConsent());
        assertTrue(gateway.revokeMenuComparisonConsent());
        if (BuildConfig.MEAL_GUIDANCE_ENABLED) assertTrue(gateway.declineMealGuidanceConsent());
        assertDeclined();
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            dismissPermissionWithoutGranting(host);
            onView(withText("주변 식당 이용 설정")).check(doesNotExist());
            onView(withTagValue(is((Object) "restaurant-menu-comparison-settings"))).perform(scrollTo(), click());
            onView(withText("주변 식당 이용 설정")).inRoot(isDialog()).check(matches(isDisplayed()));
            assertFalse(gateway.hasMenuComparisonConsent());
            assertChoiceUnchecked("dining-consent-manual", false);
            onView(withTagValue(is((Object) "dining-consent-guidance"))).check(doesNotExist());
            onView(withTagValue(is((Object) "dining-consent-manual"))).inRoot(isDialog()).perform(scrollTo(), click());
            onView(withTagValue(is((Object) "dining-consent-save"))).inRoot(isDialog()).perform(scrollTo(), click());
            assertTrue(gateway.hasMenuComparisonConsent());
            assertTrue(gateway.hasMenuComparisonDecision());
            assertNoLocationOrNetwork(host);
            host.recreate();
            onView(withText("주변 식당 이용 설정")).check(doesNotExist());
            assertTrue(gateway.hasMenuComparisonConsent());
        }
    }

    @Test public void savingAnOpenSheetAfterAccountReplacementCannotGrantTheNewAccount() {
        assertTrue(new NearbyLocationConsent(context).grant());
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            onView(withText("주변 식당 이용 설정")).inRoot(isDialog()).check(matches(isDisplayed()));
            onView(withTagValue(is((Object) "dining-consent-manual"))).inRoot(isDialog()).perform(scrollTo(), click());
            store.replace(account(23, "replacement-account-never-consented"));
            onView(withTagValue(is((Object) "dining-consent-save"))).inRoot(isDialog()).perform(scrollTo(), click());
            assertEquals(23, gateway.memberId());
            assertFalse("The prior account's visible choice must not authorize another account", gateway.hasMenuComparisonConsent());
            assertFalse(gateway.hasMenuComparisonDecision());
            assertFalse(gateway.hasMealGuidanceConsent());
            assertNoLocationOrNetwork(host);
        }
    }

    @Test public void explicitSettingsBeforeLocationRebuildsTheUnsubmittedInitialChoices() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            assertChoiceUnchecked("dining-consent-manual", false);
            onView(withTagValue(is((Object) "restaurant-menu-comparison-settings"))).perform(scrollTo(), click());
            onView(withTagValue(is((Object) "dining-consent-manual"))).inRoot(isDialog()).perform(scrollTo(), click());
            onView(withTagValue(is((Object) "dining-consent-save"))).inRoot(isDialog()).perform(scrollTo(), click());
            assertTrue(gateway.hasMenuComparisonConsent());
            onView(withTagValue(is((Object) "dining-consent-manual"))).check(doesNotExist());
            assertFalse(new NearbyLocationConsent(context).isGranted());
            onView(withText("동의하고 현재 위치 확인")).perform(scrollTo(), click());
            dismissPermissionWithoutGranting(host);
            assertTrue("An old unchecked draft must not overwrite an explicit saved choice", gateway.hasMenuComparisonConsent());
            assertNoLocationOrNetwork(host);
        }
    }

    private void assertReentryDoesNotAskAgain() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            dismissPermissionWithoutGranting(host);
            onView(withText("주변 식당 이용 설정")).check(doesNotExist());
            assertDeclined();
            assertNoLocationOrNetwork(host);
        }
    }

    private void assertDeclined() {
        assertTrue("An unchecked/declined choice must be remembered", gateway.hasMenuComparisonDecision());
        assertFalse("A remembered decline never authorizes transmission", gateway.hasMenuComparisonConsent());
        assertEquals(-1, store.current().menuComparisonConsentVersion);
    }

    private static void assertChoiceUnchecked(String tag, boolean checked) {
        onView(withTagValue(is((Object) tag))).check((view, missing) -> {
            if (missing != null) throw missing;
            AccessibilityNodeInfo node = view.createAccessibilityNodeInfo();
            try {
                assertTrue("Optional disclosure must expose a checkable control", node.isCheckable());
                assertEquals(checked, node.isChecked());
                assertTrue(view.isEnabled());
            } finally { node.recycle(); }
        });
    }

    private void dismissPermissionWithoutGranting(ActivityScenario<NearbyRestaurantsActivity> host) {
        long deadline = SystemClock.uptimeMillis() + 3000;
        AtomicBoolean pending = new AtomicBoolean(), denied = new AtomicBoolean();
        do {
            host.onActivity(activity -> {
                Object value = read(activity, "state");
                pending.set("PERMISSION".equals(read(value, "stage").toString()));
                denied.set("DENIED".equals(read(value, "stage").toString()));
            });
            if (pending.get() || denied.get()) break;
            SystemClock.sleep(20);
        } while (SystemClock.uptimeMillis() < deadline);
        assertTrue("Continuing after the optional decision must reach the OS permission gate", pending.get() || denied.get());
        assertNoLocationOrNetwork(host);
        if (pending.get()) {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            try (InputStream output = new ParcelFileDescriptor.AutoCloseInputStream(
                    InstrumentationRegistry.getInstrumentation().getUiAutomation()
                            .executeShellCommand("input keyevent KEYCODE_BACK"))) {
                byte[] buffer = new byte[128];
                while (output.read(buffer) != -1) { /* Fixed command only dismisses permission. */ }
            } catch (IOException failure) { throw new AssertionError("Could not dismiss disposable permission request", failure); }
        }
        deadline = SystemClock.uptimeMillis() + 3000;
        do {
            host.onActivity(activity -> denied.set("DENIED".equals(read(read(activity, "state"), "stage").toString())));
            if (denied.get()) break;
            SystemClock.sleep(20);
        } while (SystemClock.uptimeMillis() < deadline);
        assertTrue("A dismissed permission request must not acquire location", denied.get());
        assertNoLocationOrNetwork(host);
    }

    private void assertNoLocationOrNetwork(ActivityScenario<NearbyRestaurantsActivity> host) {
        host.onActivity(activity -> {
            Object value = read(activity, "state");
            assertNull("Consent-only fixtures must never submit HTTP", read(value, "request"));
            assertTrue(Double.isNaN((double) read(value, "latitude")));
            assertTrue(Double.isNaN((double) read(value, "longitude")));
            assertNull("No location manager before OS permission", read(activity, "locationManager"));
            assertNull(read(activity, "locationAttempt"));
            assertNull(read(activity, "locationTimeout"));
            assertTrue(((List<?>) read(activity, "locationCancellations")).isEmpty());
            assertTrue(((List<?>) read(activity, "locationListeners")).isEmpty());
            assertNull("Maps must not be initialized", read(activity, "mapView"));
            assertDevicePermissionsDenied();
        });
    }

    private void assertDevicePermissionsDenied() {
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION));
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION));
    }

    private SharedPreferences preferences() {
        return context.getSharedPreferences(NearbyLocationConsent.PREFERENCES, Context.MODE_PRIVATE);
    }

    private static SessionSnapshot account(long memberId, String key) {
        JsonObject member = new JsonObject(); member.addProperty("id", memberId); member.addProperty("profileCompleted", true);
        long now = System.currentTimeMillis();
        return new SessionSnapshot(key, memberId, "synthetic-access-never-sent", "synthetic-refresh-never-sent",
                now + 3_600_000, now + 7_200_000, member);
    }

    private static Object read(Object owner, String name) {
        try {
            Field field = owner.getClass().getDeclaredField(name); field.setAccessible(true); return field.get(owner);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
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
            clear(); return true;
        }
        @Override public synchronized SessionSnapshot clear() { SessionSnapshot previous = value; value = null; return previous; }
    }
}
