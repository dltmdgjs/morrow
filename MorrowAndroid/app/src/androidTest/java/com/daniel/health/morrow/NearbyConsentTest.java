package com.daniel.health.morrow;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.UiController;
import androidx.test.espresso.ViewAction;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.data.NearbyLocationConsent;
import com.daniel.health.morrow.ui.RadiusSlider;
import com.daniel.health.morrow.ui.IconButton;
import com.daniel.health.morrow.ui.DesignUi;
import com.google.android.gms.maps.MapView;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.lang.reflect.Field;
import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import org.hamcrest.Matcher;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;
import okhttp3.Request;
import okio.Timeout;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;

/**
 * Disposable-package consent and denied-permission contracts. Never grants device permission,
 * obtains GPS, creates Maps, makes HTTP requests, or reads/writes an authenticated session.
 * Fresh helper/Activity instances verify persisted agreement, not an actual process restart.
 */
@RunWith(AndroidJUnit4.class)
public final class NearbyConsentTest {
    private Context consentContext;

    @Before public void requireIsolatedAppWithoutLocationPermission() {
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

    @Test public void firstEntryAndRadiusChangesDoNotPersistConsentOrAcquireLocation() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            assertToolbarIcons(host, false);
            onView(withText("현재 위치를 사용할까요?")).check(matches(isDisplayed()));
            onView(withText("동의하고 현재 위치 확인")).perform(scrollTo()).check(matches(isEnabled()));
            assertConsentRequired(host);
            onView(withTagValue(is((Object) "restaurant-radius-slider"))).perform(scrollTo(), new ViewAction() {
                @Override public Matcher<View> getConstraints() { return isAssignableFrom(RadiusSlider.class); }
                @Override public String getDescription() { return "choose a local radius without agreeing to location use"; }
                @Override public void perform(UiController controller, View view) {
                    Bundle args = new Bundle();
                    args.putFloat(AccessibilityNodeInfo.ACTION_ARGUMENT_PROGRESS_VALUE, 2);
                    assertTrue(view.performAccessibilityAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SET_PROGRESS.getId(), args));
                    controller.loopMainThreadUntilIdle();
                }
            });
            host.onActivity(activity -> assertEquals(500, state(activity).radiusMeters));
            host.recreate();
            host.onActivity(activity -> assertEquals(500, state(activity).radiusMeters));
            assertConsentRequired(host);
            assertTrue("Choosing a radius must not persist agreement", preferences().getAll().isEmpty());
        }
    }

    @Test public void decliningOrClosingFirstEntryDoesNotRememberConsent() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            assertConsentRequired(host);
            onView(withText("지금은 사용하지 않기")).perform(scrollTo(), click());
        }
        assertFalse(new NearbyLocationConsent(consentContext).isGranted());
        assertTrue(preferences().getAll().isEmpty());
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            assertConsentRequired(host);
            onView(withContentDescription("주변 식당 닫기")).perform(scrollTo(), click());
        }
        assertFalse(new NearbyLocationConsent(consentContext).isGranted());
        assertTrue(preferences().getAll().isEmpty());
    }

    @Test public void explicitAgreementPersistsOnlyItsVersionAndDeniedPermissionNeverAcquiresLocation() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            assertConsentRequired(host);
            onView(withText("동의하고 현재 위치 확인")).perform(scrollTo(), click());
            dismissPermissionWithoutGranting(host);
            assertTrue(new NearbyLocationConsent(consentContext).isGranted());
            assertEquals("Only consent metadata may be persisted", 1, preferences().getAll().size());
            assertEquals(Integer.valueOf(1), preferences().getAll().get("version"));
            host.onActivity(activity -> {
                assertTrue(state(activity).consented);
                assertEquals(NearbyRestaurantsActivity.Stage.DENIED, state(activity).stage);
            });
            onView(withText("현재 위치를 사용할까요?")).check(doesNotExist());
            assertNoLocationOrProviderRequest(host);
        }
    }

    @Test public void storedAgreementSurvivesFreshHelpersAndActivityEntriesWithoutRepeatingTheDisclosure() {
        NearbyLocationConsent first = new NearbyLocationConsent(consentContext);
        assertTrue(first.grant());
        assertTrue(first.isGranted());
        assertTrue("Agreement must not depend on the original helper object", new NearbyLocationConsent(consentContext).isGranted());
        for (int entry = 0; entry < 2; entry++) {
            try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
                dismissPermissionWithoutGranting(host);
                onView(withText("현재 위치를 사용할까요?")).check(doesNotExist());
                onView(withText("동의하고 현재 위치 확인")).check(doesNotExist());
                assertToolbarIcons(host, true);
                host.onActivity(activity -> {
                    assertTrue(state(activity).consented);
                    assertFalse("The automatic entry request must be consumed once", state(activity).initialSearchPending);
                    assertEquals(NearbyRestaurantsActivity.Stage.DENIED, state(activity).stage);
                });
                assertNoLocationOrProviderRequest(host);
                host.recreate();
                host.moveToState(Lifecycle.State.CREATED);
                host.moveToState(Lifecycle.State.RESUMED);
                host.onActivity(activity -> {
                    assertFalse(state(activity).initialSearchPending);
                    assertEquals("Recreation/resume must not automatically request permission again",
                            NearbyRestaurantsActivity.Stage.DENIED, state(activity).stage);
                });
                assertNoLocationOrProviderRequest(host);
            }
        }
    }

    @Test public void oldFutureAndMalformedStoredVersionsRequireFreshAgreement() {
        for (int version : new int[]{0, 2}) {
            assertTrue(preferences().edit().putInt("version", version).commit());
            assertFalse(new NearbyLocationConsent(consentContext).isGranted());
            try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
                assertConsentRequired(host);
            }
        }
        assertTrue(preferences().edit().putString("version", "1").commit());
        assertFalse("A corrupt preference must not count as agreement", new NearbyLocationConsent(consentContext).isGranted());
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            assertConsentRequired(host);
        }
    }

    @Test public void cancellingTheWithdrawalSheetKeepsAgreementButConfirmingRequiresConsentAgain() {
        assertTrue(new NearbyLocationConsent(consentContext).grant());
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            dismissPermissionWithoutGranting(host);
            onView(withText("위치 사용 설정")).perform(scrollTo(), click());
            onView(withId(android.R.id.button2)).inRoot(isDialog()).perform(click());
            awaitDismissedSheetTransition();
            assertTrue(new NearbyLocationConsent(consentContext).isGranted());
            assertNoLocationOrProviderRequest(host);
            onView(withText("위치 사용 설정")).perform(scrollTo(), click());
            onView(allOf(withText("동의 해제"), withId(android.R.id.button1))).inRoot(isDialog()).perform(click());
            assertFalse(new NearbyLocationConsent(consentContext).isGranted());
            assertConsentRequired(host);
            host.onActivity(activity -> {
                assertFalse(state(activity).initialSearchPending);
                assertTrue(state(activity).result.places.isEmpty());
                assertNull(state(activity).selected);
            });
            host.recreate();
            assertConsentRequired(host);
        }
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            assertConsentRequired(host);
        }
    }

    @Test public void busyAndExpiredLoginStatesKeepTheRefreshIconDisabledWithoutAdditionalRequests() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            for (NearbyRestaurantsActivity.Stage stage : new NearbyRestaurantsActivity.Stage[]{
                    NearbyRestaurantsActivity.Stage.PERMISSION, NearbyRestaurantsActivity.Stage.LOCATING,
                    NearbyRestaurantsActivity.Stage.SEARCHING, NearbyRestaurantsActivity.Stage.UNAUTHORIZED}) {
                host.onActivity(activity -> {
                    state(activity).consented = true;
                    state(activity).stage = stage;
                    state(activity).emit();
                });
                assertToolbarIcons(host, false);
                onView(withTagValue(is((Object) "restaurant-refresh"))).perform(click());
                host.onActivity(activity -> assertEquals("A disabled refresh must not change a busy state", stage, state(activity).stage));
                assertNoLocationOrProviderRequest(host);
                assertTrue("Synthetic busy fixtures must not persist agreement", preferences().getAll().isEmpty());
            }
        }
    }

    @Test public void withdrawingDuringASyntheticSearchCancelsThePendingRequestAndClearsItsMemoryOnlyData() {
        assertTrue(new NearbyLocationConsent(consentContext).grant());
        FixtureCall pending = new FixtureCall();
        int[] generation = {0};
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            dismissPermissionWithoutGranting(host);
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState value = state(activity);
                JsonObject response = new JsonObject();
                JsonArray places = new JsonArray();
                JsonObject place = new JsonObject();
                place.addProperty("name", "동의 해제 검증 · 실제 식당 추천 아님");
                places.add(place); response.add("restaurants", places);
                value.result = NearbyRestaurantsActivity.PlacesResult.parse(response);
                value.selected = value.result.places.get(0);
                value.request = pending;
                value.stage = NearbyRestaurantsActivity.Stage.SEARCHING;
                generation[0] = value.searchGeneration;
                value.emit();
            });
            onView(withTagValue(is((Object) "restaurant-location-settings"))).perform(scrollTo(), click());
            onView(allOf(withText("동의 해제"), withId(android.R.id.button1))).inRoot(isDialog()).perform(click());
            assertTrue("Withdrawal must cancel the test-owned request", pending.isCanceled());
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState value = state(activity);
                assertTrue("Cancelled search callbacks need a new generation", value.searchGeneration > generation[0]);
                assertNull(value.request);
                assertTrue(value.result.places.isEmpty());
                assertNull(value.selected);
            });
            assertFalse(new NearbyLocationConsent(consentContext).isGranted());
            assertConsentRequired(host);
        }
    }

    private SharedPreferences preferences() {
        return consentContext.getSharedPreferences(NearbyLocationConsent.PREFERENCES, Context.MODE_PRIVATE);
    }

    private void clearNearbyConsent() {
        if (consentContext != null) assertTrue("Disposable nearby consent must be cleared", preferences().edit().clear().commit());
    }

    private static void assertConsentRequired(ActivityScenario<NearbyRestaurantsActivity> host) {
        host.onActivity(activity -> {
            assertFalse(state(activity).consented);
            assertEquals(NearbyRestaurantsActivity.Stage.CONSENT, state(activity).stage);
        });
        assertNoLocationOrProviderRequest(host);
    }

    private static void assertToolbarIcons(ActivityScenario<NearbyRestaurantsActivity> host, boolean refreshEnabled) {
        onView(withTagValue(is((Object) "restaurant-back"))).perform(scrollTo()).check(matches(isDisplayed()));
        onView(withTagValue(is((Object) "restaurant-refresh"))).check(matches(isDisplayed()));
        host.onActivity(activity -> {
            View back = activity.getWindow().getDecorView().findViewWithTag("restaurant-back");
            View refresh = activity.getWindow().getDecorView().findViewWithTag("restaurant-refresh");
            assertIcon(back, activity, "주변 식당 닫기");
            assertIcon(refresh, activity, "현재 위치로 다시 찾기");
            assertTrue(back.isEnabled());
            assertEquals(refreshEnabled, refresh.isEnabled());
            ViewGroup row = (ViewGroup) refresh.getParent();
            assertSame("Refresh belongs at the far right of the radius row", refresh, row.getChildAt(row.getChildCount() - 1));
            assertEquals("The flexible space must place refresh on the row's right edge",
                    row.getWidth() - row.getPaddingRight(), refresh.getRight());
        });
    }

    private static void assertIcon(View view, Context context, String label) {
        assertNotNull(view);
        assertTrue("Nearby toolbar controls must be icon buttons", view instanceof IconButton);
        assertEquals(DesignUi.dp(context, 48), view.getWidth());
        assertEquals(DesignUi.dp(context, 48), view.getHeight());
        assertEquals(label, view.getContentDescription().toString());
        AccessibilityNodeInfo info = view.createAccessibilityNodeInfo();
        try {
            assertEquals("android.widget.Button", info.getClassName().toString());
            assertTrue(info.isClickable());
            assertTrue(info.isFocusable());
        } finally { info.recycle(); }
        ViewGroup icon = (ViewGroup) view;
        assertEquals(1, icon.getChildCount());
        assertEquals(DesignUi.dp(context, 24), icon.getChildAt(0).getWidth());
        assertEquals(DesignUi.dp(context, 24), icon.getChildAt(0).getHeight());
    }

    private static void dismissPermissionWithoutGranting(ActivityScenario<NearbyRestaurantsActivity> host) {
        long deadline = SystemClock.uptimeMillis() + 3000;
        AtomicBoolean pending = new AtomicBoolean();
        AtomicBoolean denied = new AtomicBoolean();
        do {
            host.onActivity(activity -> {
                pending.set(state(activity).stage == NearbyRestaurantsActivity.Stage.PERMISSION);
                denied.set(state(activity).stage == NearbyRestaurantsActivity.Stage.DENIED);
            });
            if (pending.get() || denied.get()) break;
            SystemClock.sleep(20);
        } while (SystemClock.uptimeMillis() < deadline);
        assertTrue("Stored or explicit agreement must enter the foreground permission gate", pending.get() || denied.get());
        assertNoLocationOrProviderRequest(host);
        if (pending.get()) {
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            // This exact disposable package is guarded in @Before. The OS input command
            // supplies valid key timestamps; a hand-built zero-time KeyEvent can be rejected.
            // Dismiss only this pending permission prompt, never select Allow or grant a permission.
            try (InputStream output = new ParcelFileDescriptor.AutoCloseInputStream(
                    InstrumentationRegistry.getInstrumentation().getUiAutomation()
                            .executeShellCommand("input keyevent KEYCODE_BACK"))) {
                byte[] buffer = new byte[128];
                while (output.read(buffer) != -1) { /* Wait for the fixed input command to finish. */ }
            } catch (IOException failure) { throw new AssertionError("Could not dismiss the disposable permission prompt", failure); }
        }
        deadline = SystemClock.uptimeMillis() + 3000;
        do {
            host.onActivity(activity -> denied.set(state(activity).stage == NearbyRestaurantsActivity.Stage.DENIED));
            if (denied.get()) break;
            SystemClock.sleep(20);
        } while (SystemClock.uptimeMillis() < deadline);
        assertTrue("Dismissing a permission prompt must leave a denied state", denied.get());
        assertNoLocationOrProviderRequest(host);
    }

    private static void assertNoLocationOrProviderRequest(ActivityScenario<NearbyRestaurantsActivity> host) {
        host.onActivity(activity -> {
            NearbyRestaurantsActivity.NearbyState value = state(activity);
            assertNull("Consent tests never submit HTTP", value.request);
            assertTrue(Double.isNaN(value.latitude));
            assertTrue(Double.isNaN(value.longitude));
            assertNull("Denied permissions must not even acquire a location manager", read(activity, "locationManager"));
            assertNull(read(activity, "locationAttempt"));
            assertNull(read(activity, "locationTimeout"));
            assertTrue(((List<?>) read(activity, "locationCancellations")).isEmpty());
            assertTrue(((List<?>) read(activity, "locationListeners")).isEmpty());
            assertNull(read(activity, "mapView"));
            assertNoMapView(activity.getWindow().getDecorView());
            assertEquals(PackageManager.PERMISSION_DENIED, activity.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION));
            assertEquals(PackageManager.PERMISSION_DENIED, activity.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION));
        });
    }

    private static void awaitDismissedSheetTransition() {
        // Espresso's application-looper idle does not cover the system's fading dim surface.
        // On API 36 the original next click was dropped by InputDispatcher ~300 ms after
        // dismiss ("Untrusted touch due to occlusion"), before a new sheet could be opened.
        // Wait for the window/accessibility transition to settle, then perform the same
        // single reopening click. Never retry a dropped click or bypass input security.
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        try { InstrumentationRegistry.getInstrumentation().getUiAutomation().waitForIdle(500, 3000); }
        catch (TimeoutException unfinishedTransition) {
            throw new AssertionError("The dismissed sheet's window transition did not settle", unfinishedTransition);
        }
    }

    private static NearbyRestaurantsActivity.NearbyState state(NearbyRestaurantsActivity activity) {
        return new ViewModelProvider(activity).get(NearbyRestaurantsActivity.NearbyState.class);
    }

    private static Object read(NearbyRestaurantsActivity activity, String name) {
        try {
            Field field = NearbyRestaurantsActivity.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(activity);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    private static void assertNoMapView(View view) {
        assertFalse(view instanceof MapView);
        if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++)
            assertNoMapView(((ViewGroup) view).getChildAt(index));
    }

    /** Cancellation-only handle: any attempt to execute it would fail this synthetic test. */
    private static final class FixtureCall implements Call<JsonObject> {
        private boolean cancelled;
        @Override public Response<JsonObject> execute() { throw new AssertionError("Consent fixtures must not execute HTTP"); }
        @Override public void enqueue(Callback<JsonObject> callback) { throw new AssertionError("Consent fixtures must not enqueue HTTP"); }
        @Override public boolean isExecuted() { return false; }
        @Override public void cancel() { cancelled = true; }
        @Override public boolean isCanceled() { return cancelled; }
        @Override public Call<JsonObject> clone() { return new FixtureCall(); }
        @Override public Request request() { return new Request.Builder().url("https://consent.example.invalid/fixture").build(); }
        @Override public Timeout timeout() { return new Timeout(); }
    }
}
