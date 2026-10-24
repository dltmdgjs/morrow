package com.daniel.health.morrow.remote;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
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
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
import static androidx.test.espresso.matcher.ViewMatchers.withTagValue;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;

/**
 * Account-scoped first-entry/settings journeys using only synthetic in-memory logins and decisions.
 * The disposable package never grants OS location, reads GPS, calls HTTP, initializes Maps, or
 * changes the installed user's login, health records, or consent preferences.
 */
@RunWith(AndroidJUnit4.class)
public final class AccountDiningConsentFlowTest {
    private Context context;
    private Field singleton;
    private HealthGateway original;
    private HealthGateway gateway;
    private AccountConsentSessionStore store;
    private int loginNumber;

    @Before public void installSyntheticAccountOnlyAfterDisposableGuardsPass() throws Exception {
        Context target = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", target.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        assertTrue("Account personalized-consent journeys require the feature-enabled e2e build", BuildConfig.MEAL_GUIDANCE_ENABLED);
        assertFalse("Never replace an authenticated device session", HealthGateway.get(target).hasSession());
        assertEquals(PackageManager.PERMISSION_DENIED, target.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION));
        assertEquals(PackageManager.PERMISSION_DENIED, target.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION));
        // @After also runs after a failed guard: do not set its cleanup target until every guard passes.
        context = target;
        assertTrue(preferences().edit().clear().commit());
        assertTrue(new NearbyLocationConsent(context).grant());
        store = new AccountConsentSessionStore(new MemoryStore(), new MemoryDiningConsentStore());
        store.replace(authenticated(17, ++loginNumber));
        gateway = new HealthGateway(BuildConfig.API_BASE_URL, true, store,
                new Handler(Looper.getMainLooper())::post);
        singleton = HealthGateway.class.getDeclaredField("instance");
        singleton.setAccessible(true);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            try { original = (HealthGateway) singleton.get(null); singleton.set(null, gateway); }
            catch (IllegalAccessException failure) { throw new AssertionError(failure); }
        });
    }

    @After public void restoreOnlyDisposableState() {
        try {
            if (singleton != null) InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
                try { singleton.set(null, original); }
                catch (IllegalAccessException failure) { throw new AssertionError(failure); }
            });
        } finally {
            if (store != null) store.clear();
            if (context != null) {
                assertTrue(preferences().edit().clear().commit());
                assertPermissionsDenied();
            }
        }
    }

    @Test public void explicitGrantSurvivesLogoutAndSameAccountLoginWithoutAnotherPrompt() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            assertInitialChoices(host);
            onView(withTagValue(is((Object) "dining-consent-guidance"))).inRoot(isDialog()).perform(scrollTo(), click());
            onView(withTagValue(is((Object) "dining-consent-save"))).inRoot(isDialog()).perform(scrollTo(), click());
            dismissPermissionWithoutGranting(host);
            assertTrue(gateway.hasMealGuidanceConsent());
            assertTrue(gateway.hasMealGuidanceDecision());
            assertEquals("The retired manual purpose is untouched", 0, store.current().menuComparisonConsentVersion);
        }
        logoutAndLogin(17);
        assertRememberedEntry(true, 0);
    }

    @Test public void explicitDeclineSurvivesLogoutAndSameAccountLoginWithoutAnotherPrompt() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            assertInitialChoices(host);
            onView(withTagValue(is((Object) "dining-consent-decline"))).inRoot(isDialog()).perform(scrollTo(), click());
            dismissPermissionWithoutGranting(host);
            assertTrue(gateway.hasMealGuidanceDecision());
            assertFalse(gateway.hasMealGuidanceConsent());
            assertEquals(0, store.current().menuComparisonConsentVersion);
        }
        logoutAndLogin(17);
        assertRememberedEntry(false, 0);
    }

    @Test public void anotherAccountStartsUnaskedAndReturningToTheFirstAccountRestoresItsOwnChoice() {
        saveDecisions(true, true);
        logoutAndLogin(23);
        assertFalse(gateway.hasMenuComparisonDecision());
        assertFalse(gateway.hasMealGuidanceDecision());
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            assertInitialChoices(host);
            onView(withTagValue(is((Object) "dining-consent-decline"))).inRoot(isDialog()).perform(scrollTo(), click());
            dismissPermissionWithoutGranting(host);
            assertFalse(gateway.hasMealGuidanceConsent());
            assertEquals(0, store.current().menuComparisonConsentVersion);
        }
        logoutAndLogin(17);
        assertRememberedEntry(true, HealthGateway.MENU_COMPARISON_CONSENT_VERSION);
        logoutAndLogin(23);
        assertRememberedEntry(false, 0);
    }

    @Test public void withdrawingTheUnifiedPermissionPreservesManualAgreementAndRemainsWithdrawnAfterLogin() {
        saveDecisions(true, true);
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            dismissPermissionWithoutGranting(host);
            assertUnifiedFooter();
            onView(withTagValue(is((Object) "restaurant-meal-guidance-settings"))).perform(scrollTo(), click());
            onView(withText("전송 동의 해제")).inRoot(isDialog()).perform(scrollTo(), click());
            assertTrue(gateway.hasMealGuidanceDecision());
            assertFalse(gateway.hasMealGuidanceConsent());
            assertEquals(-1, store.current().mealGuidanceConsentVersion);
            assertEquals(HealthGateway.MENU_COMPARISON_CONSENT_VERSION, store.current().menuComparisonConsentVersion);
            assertNoLocationOrNetwork(host);
        }
        logoutAndLogin(17);
        assertRememberedEntry(false, HealthGateway.MENU_COMPARISON_CONSENT_VERSION);
    }

    @Test public void enablingTheUnifiedPermissionPreservesManualDeclineAndRemainsEnabledAfterLogin() {
        saveDecisions(false, false);
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            dismissPermissionWithoutGranting(host);
            assertUnifiedFooter();
            onView(withTagValue(is((Object) "restaurant-meal-guidance-settings"))).perform(scrollTo(), click());
            onView(withText("주변 식당 이용 설정")).inRoot(isDialog()).check(matches(isDisplayed()));
            assertChoiceUnchecked("dining-consent-guidance");
            onView(withTagValue(is((Object) "dining-consent-manual"))).check(doesNotExist());
            onView(withTagValue(is((Object) "dining-consent-guidance"))).inRoot(isDialog()).perform(scrollTo(), click());
            onView(withTagValue(is((Object) "dining-consent-save"))).inRoot(isDialog()).perform(scrollTo(), click());
            // A saved automatic setting resumes the permission-gated search; never leave
            // that system window pending when closing this fixture or testing re-login.
            dismissPermissionWithoutGranting(host);
            assertTrue(gateway.hasMealGuidanceConsent());
            assertEquals(-1, store.current().menuComparisonConsentVersion);
            assertNoLocationOrNetwork(host);
        }
        logoutAndLogin(17);
        assertRememberedEntry(true, -1);
    }

    @Test public void anOldUnifiedWithdrawalSheetCannotWithdrawConsentAfterSameAccountRelogin() {
        saveDecisions(true, true);
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            dismissPermissionWithoutGranting(host);
            onView(withTagValue(is((Object) "restaurant-meal-guidance-settings"))).perform(scrollTo(), click());
            onView(withText("맞춤 식당·메뉴 추천")).inRoot(isDialog()).check(matches(isDisplayed()));
            logoutAndLogin(17);
            SessionSnapshot newLogin = store.current();
            assertTrue(gateway.hasMealGuidanceConsent());
            onView(withText("전송 동의 해제")).inRoot(isDialog()).perform(scrollTo(), click());
            assertTrue("A withdrawal opened by the old login must not change the new login's restored choice",
                    gateway.hasMealGuidanceConsent());
            assertTrue(gateway.hasMealGuidanceDecision());
            assertTrue(newLogin.sameTokens(store.current()));
            assertEquals(HealthGateway.MENU_COMPARISON_CONSENT_VERSION, store.current().menuComparisonConsentVersion);
            assertNoLocationOrNetwork(host);
        }
        assertRememberedEntry(true, HealthGateway.MENU_COMPARISON_CONSENT_VERSION);
    }

    @Test public void aLegacyManualAgreementIsNeverPromotedIntoAutomaticConsent() {
        assertTrue(gateway.grantMenuComparisonConsent());
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            assertInitialChoices(host);
            assertFalse(gateway.hasMealGuidanceConsent());
            assertEquals(0, store.current().mealGuidanceConsentVersion);
            onView(withTagValue(is((Object) "dining-consent-guidance"))).inRoot(isDialog()).perform(scrollTo(), click());
            onView(withTagValue(is((Object) "dining-consent-save"))).inRoot(isDialog()).perform(scrollTo(), click());
            dismissPermissionWithoutGranting(host);
            assertTrue(gateway.hasMenuComparisonConsent());
            assertTrue(gateway.hasMealGuidanceConsent());
            assertEquals(HealthGateway.MENU_COMPARISON_CONSENT_VERSION, store.current().menuComparisonConsentVersion);
        }
        logoutAndLogin(17);
        assertRememberedEntry(true, HealthGateway.MENU_COMPARISON_CONSENT_VERSION);
        assertTrue(gateway.hasMealGuidanceConsent());
    }

    @Test public void automaticGuidanceWithdrawalInSettingsSurvivesLoginWithoutChangingManualDecline() {
        saveDecisions(false, true);
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            dismissPermissionWithoutGranting(host);
            onView(withTagValue(is((Object) "restaurant-meal-guidance-settings"))).perform(scrollTo(), click());
            onView(withText("전송 동의 해제")).inRoot(isDialog()).perform(scrollTo(), click());
            assertFalse(gateway.hasMenuComparisonConsent());
            assertEquals(-1, store.current().menuComparisonConsentVersion);
            assertTrue(gateway.hasMealGuidanceDecision());
            assertFalse(gateway.hasMealGuidanceConsent());
            assertNoLocationOrNetwork(host);
        }
        logoutAndLogin(17);
        assertRememberedEntry(false, -1);
        assertFalse(gateway.hasMealGuidanceConsent());
        assertEquals(-1, store.current().mealGuidanceConsentVersion);
    }

    @Test public void automaticOnlyKnownGrantAndDeclineSurviveLoginWithoutAskingTheUnknownManualPurpose() {
        for (boolean grant : new boolean[]{true, false}) {
            store.clear();
            store = new AccountConsentSessionStore(new MemoryStore(), new MemoryDiningConsentStore());
            store.replace(authenticated(17, ++loginNumber));
            gateway = new HealthGateway(BuildConfig.API_BASE_URL, true, store, new Handler(Looper.getMainLooper())::post);
            installCurrentGateway();
            assertTrue(grant ? gateway.grantMealGuidanceConsent() : gateway.declineMealGuidanceConsent());
            assertEquals(0, store.current().menuComparisonConsentVersion);
            logoutAndLogin(17); assertRememberedEntry(grant, 0);
        }
    }

    @Test public void anOldGrantSheetCannotAuthorizeTheNewLoginEvenForTheSameAccount() {
        saveDecisions(true, false);
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            dismissPermissionWithoutGranting(host);
            onView(withTagValue(is((Object) "restaurant-meal-guidance-settings"))).perform(scrollTo(), click());
            assertChoiceUnchecked("dining-consent-guidance");
            onView(withTagValue(is((Object) "dining-consent-guidance"))).inRoot(isDialog()).perform(scrollTo(), click());
            logoutAndLogin(17); SessionSnapshot current = store.current();
            onView(withTagValue(is((Object) "dining-consent-save"))).inRoot(isDialog()).perform(scrollTo(), click());
            assertFalse("A checked control from a prior login is not consent by the new login", gateway.hasMealGuidanceConsent());
            assertEquals(-1, store.current().mealGuidanceConsentVersion);
            assertEquals(HealthGateway.MENU_COMPARISON_CONSENT_VERSION, store.current().menuComparisonConsentVersion);
            assertTrue(current.sameTokens(store.current())); assertNoLocationOrNetwork(host);
        }
        assertRememberedEntry(false, HealthGateway.MENU_COMPARISON_CONSENT_VERSION);
    }

    private void installCurrentGateway() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            try { singleton.set(null, gateway); }
            catch (IllegalAccessException failure) { throw new AssertionError(failure); }
        });
    }

    private void saveDecisions(boolean manual, boolean automatic) {
        assertTrue(manual ? gateway.grantMenuComparisonConsent() : gateway.declineMenuComparisonConsent());
        assertTrue(automatic ? gateway.grantMealGuidanceConsent() : gateway.declineMealGuidanceConsent());
    }

    private void logoutAndLogin(long memberId) {
        SessionSnapshot before = store.clear();
        assertNotNull(before);
        assertFalse(gateway.hasSession());
        assertFalse(gateway.hasMenuComparisonConsent());
        assertFalse(gateway.hasMealGuidanceConsent());
        store.replace(authenticated(memberId, ++loginNumber));
        assertTrue(gateway.hasSession());
        assertEquals(memberId, gateway.memberId());
        assertFalse("Restored account choices must not revive the prior login scope", before.sameSession(store.current()));
        assertTrue("The device location agreement is not erased by account logout", new NearbyLocationConsent(context).isGranted());
    }

    private void assertRememberedEntry(boolean automaticGranted, int manualVersion) {
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            dismissPermissionWithoutGranting(host);
            onView(withText("주변 식당 이용 설정")).check(doesNotExist());
            onView(withText("현재 위치를 사용할까요?")).check(doesNotExist());
            assertTrue(gateway.hasMealGuidanceDecision());
            assertEquals(automaticGranted, gateway.hasMealGuidanceConsent());
            assertEquals("Unified consent never rewrites the retired purpose", manualVersion, store.current().menuComparisonConsentVersion);
            assertUnifiedFooter();
            assertNoLocationOrNetwork(host);
            host.recreate();
            onView(withText("주변 식당 이용 설정")).check(doesNotExist());
            assertEquals(automaticGranted, gateway.hasMealGuidanceConsent());
            assertEquals(manualVersion, store.current().menuComparisonConsentVersion);
            assertNoLocationOrNetwork(host);
        }
    }

    private void assertInitialChoices(ActivityScenario<NearbyRestaurantsActivity> host) {
        onView(withText("주변 식당 이용 설정")).inRoot(isDialog()).check(matches(isDisplayed()));
        assertChoiceUnchecked("dining-consent-guidance");
        onView(withTagValue(is((Object) "dining-consent-manual"))).check(doesNotExist());
        assertFalse(gateway.hasMealGuidanceDecision());
        assertNoLocationOrNetwork(host);
    }

    private static void assertUnifiedFooter() {
        onView(withTagValue(is((Object) "restaurant-menu-comparison-settings"))).check(doesNotExist());
        onView(withText("메뉴 비교 전송 설정")).check(doesNotExist());
        onView(withText("식사 선택 안내 전송 설정")).check(doesNotExist());
        onView(withTagValue(is((Object) "restaurant-meal-guidance-settings"))).perform(scrollTo())
                .check(matches(withText("맞춤 식당·메뉴 추천")));
    }

    private static void assertChoiceUnchecked(String tag) {
        onView(withTagValue(is((Object) tag))).check((view, missing) -> {
            if (missing != null) throw missing;
            AccessibilityNodeInfo node = view.createAccessibilityNodeInfo();
            try {
                assertTrue(node.isCheckable());
                assertFalse(node.isChecked());
                assertTrue(view.isEnabled());
            } finally { node.recycle(); }
        });
    }

    private void dismissPermissionWithoutGranting(ActivityScenario<NearbyRestaurantsActivity> host) {
        long deadline = SystemClock.uptimeMillis() + 3000;
        AtomicBoolean pending = new AtomicBoolean(), denied = new AtomicBoolean();
        do {
            host.onActivity(activity -> {
                String stage = read(read(activity, "state"), "stage").toString();
                pending.set("PERMISSION".equals(stage));
                denied.set("DENIED".equals(stage));
            });
            if (pending.get() || denied.get()) break;
            SystemClock.sleep(20);
        } while (SystemClock.uptimeMillis() < deadline);
        assertTrue("Remembered choices must reach the OS permission gate without another consent sheet",
                pending.get() || denied.get());
        assertNoLocationOrNetwork(host);
        if (pending.get()) {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            try (InputStream output = new ParcelFileDescriptor.AutoCloseInputStream(
                    InstrumentationRegistry.getInstrumentation().getUiAutomation()
                            .executeShellCommand("input keyevent KEYCODE_BACK"))) {
                byte[] buffer = new byte[128];
                while (output.read(buffer) != -1) { /* Dismiss, never grant, the disposable permission request. */ }
            } catch (IOException failure) { throw new AssertionError("Could not dismiss permission request", failure); }
        }
        deadline = SystemClock.uptimeMillis() + 3000;
        do {
            host.onActivity(activity -> denied.set("DENIED".equals(read(read(activity, "state"), "stage").toString())));
            if (denied.get()) break;
            SystemClock.sleep(20);
        } while (SystemClock.uptimeMillis() < deadline);
        assertTrue("A dismissed OS permission request must not acquire location", denied.get());
        assertNoLocationOrNetwork(host);
    }

    private void assertNoLocationOrNetwork(ActivityScenario<NearbyRestaurantsActivity> host) {
        host.onActivity(activity -> {
            Object state = read(activity, "state");
            assertNull("Consent fixtures must never submit HTTP", read(state, "request"));
            assertTrue(Double.isNaN((double) read(state, "latitude")));
            assertTrue(Double.isNaN((double) read(state, "longitude")));
            assertNull(read(activity, "locationManager"));
            assertNull(read(activity, "locationAttempt"));
            assertNull(read(activity, "locationTimeout"));
            assertTrue(((List<?>) read(activity, "locationCancellations")).isEmpty());
            assertTrue(((List<?>) read(activity, "locationListeners")).isEmpty());
            assertNull("Maps must not be initialized", read(activity, "mapView"));
            assertPermissionsDenied();
        });
    }

    private void assertPermissionsDenied() {
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION));
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION));
    }

    private SharedPreferences preferences() {
        return context.getSharedPreferences(NearbyLocationConsent.PREFERENCES, Context.MODE_PRIVATE);
    }

    private static SessionSnapshot authenticated(long memberId, int login) {
        JsonObject member = new JsonObject();
        member.addProperty("id", memberId);
        member.addProperty("profileCompleted", true);
        JsonObject response = new JsonObject();
        response.add("member", member);
        response.addProperty("accessToken", "synthetic-access-never-sent-" + login);
        response.addProperty("refreshToken", "synthetic-refresh-never-sent-" + login);
        response.addProperty("accessTokenExpiresAt", Instant.now().plusSeconds(3600).toString());
        response.addProperty("refreshTokenExpiresAt", Instant.now().plusSeconds(7200).toString());
        return SessionSnapshot.validate(response, null);
    }

    private static Object read(Object owner, String name) {
        try {
            Field field = owner.getClass().getDeclaredField(name);
            field.setAccessible(true);
            return field.get(owner);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    private static final class MemoryDiningConsentStore implements DiningConsentStore {
        private final Map<Long, Decisions> values = new HashMap<>();
        @Override public synchronized Decisions read(long memberId) { return values.get(memberId); }
        @Override public synchronized void write(long memberId, Decisions decisions) { values.put(memberId, decisions); }
    }

    private static final class MemoryStore implements SessionStore {
        private SessionSnapshot value;
        @Override public synchronized SessionSnapshot current() { return value; }
        @Override public synchronized void replace(SessionSnapshot next) { value = next; }
        @Override public synchronized boolean replaceIfCurrent(SessionSnapshot expected, SessionSnapshot next) {
            if (value == null || !value.sameTokens(expected)) return false;
            value = next;
            return true;
        }
        @Override public synchronized boolean clearIfCurrent(SessionSnapshot expected) {
            if (value == null || !value.sameTokens(expected)) return false;
            clear();
            return true;
        }
        @Override public synchronized SessionSnapshot clear() {
            SessionSnapshot previous = value;
            value = null;
            return previous;
        }
    }
}
