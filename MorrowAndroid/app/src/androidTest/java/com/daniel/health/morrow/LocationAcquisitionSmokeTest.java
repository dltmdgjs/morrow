package com.daniel.health.morrow;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.location.Location;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.remote.ApiError;
import com.daniel.health.morrow.remote.HealthGateway;
import com.daniel.health.morrow.data.NearbyLocationConsent;
import com.daniel.health.morrow.ui.DesignUi;
import com.google.android.gms.maps.MapView;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import retrofit2.Call;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.allOf;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/**
 * Explicitly opted-in system GPS smoke check, not a Places/map rendering fixture.
 * The operator supplies a fixed Seoul GPS fix to the emulator outside this test.
 * This test never injects coordinates, a location callback, or a NearbyState result.
 *
 * Only the exact disposable .e2e app and isolated H2 server on 18090 are permitted;
 * that server must have Places/AI disabled. A fresh account is runtime-only and no
 * profile or health record is written. The only UI action is real location consent.
 *
 * Permission revocation can kill the instrumentation process before JUnit reports
 * its result. After pulling results/screenshots, the operator must uninstall only
 * com.daniel.health.morrow.e2e and its .test package. That removes the test-owned
 * grants without changing the user's debug app/data/permissions. Teardown publishes
 * fixed cleanup metadata and signs out the disposable account before returning.
 */
@RunWith(AndroidJUnit4.class)
public final class LocationAcquisitionSmokeTest {
    private static final String TEST_PACKAGE = "com.daniel.health.morrow.e2e";
    private static final String TEST_SERVER = "http://10.0.2.2:18090/";
    private static final String BANNER = "위치 수신 테스트 · 식당 검색 결과 아님";
    private static final String SERVICE_UNAVAILABLE = "주변 식당 정보를 지금 제공할 수 없어요. 잠시 뒤 다시 시도해 주세요.";
    private static final double TEST_LATITUDE = 37.5665;
    private static final double TEST_LONGITUDE = 126.9780;
    private static final long ACQUISITION_TIMEOUT_MS = 40_000;
    private Context targetContext;
    private HealthGateway api;
    private ActivityScenario<NearbyRestaurantsActivity> host;
    private boolean optedIn, grantedCoarse, grantedFine;
    private final LocalDate today = LocalDate.now();

    @Before public void requireIsolatedOptInAndSignUpDisposableAccount() throws Exception {
        assumeTrue("System location checks must be explicitly requested",
                "true".equalsIgnoreCase(InstrumentationRegistry.getArguments().getString("locationSmoke", "false")));
        targetContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("Only the exact disposable app may acquire the test location", TEST_PACKAGE, targetContext.getPackageName());
        assertEquals("Only the isolated H2 server may receive test requests", TEST_SERVER, BuildConfig.API_BASE_URL);
        assertTrue("The disposable app must not be a release build", BuildConfig.DEBUG);
        assertFalse("This location check must not use a configured Maps SDK key", BuildConfig.MAPS_CONFIGURED);
        optedIn = true;
        clearNearbyConsent();
        api = HealthGateway.get(targetContext);
        assertEquals(TEST_SERVER, api.getBaseUrl());
        if (api.hasSession()) LocationAcquisitionSmokeTest.<Void>request(callback -> api.logout(callback));

        // Credentials never enter a UI action, assertion, log, fixture, or screenshot.
        String email = "morrow-location-" + UUID.randomUUID() + "@example.invalid";
        String password = "Aa9!" + UUID.randomUUID();
        LocationAcquisitionSmokeTest.<JsonObject>request(callback -> api.signup(email, password, "위치 수신 테스트", callback));
        JsonObject member = request(callback -> api.member(callback));
        assertFalse("This smoke check must not complete a health profile", member.get("profileCompleted").getAsBoolean());

        grantedCoarse = grantIfMissing(Manifest.permission.ACCESS_COARSE_LOCATION);
        grantedFine = grantIfMissing(Manifest.permission.ACCESS_FINE_LOCATION);
        assertEquals(PackageManager.PERMISSION_GRANTED, ContextCompat.checkSelfPermission(targetContext, Manifest.permission.ACCESS_COARSE_LOCATION));
        assertEquals(PackageManager.PERMISSION_GRANTED, ContextCompat.checkSelfPermission(targetContext, Manifest.permission.ACCESS_FINE_LOCATION));
    }

    @After public void closeDisposableSessionAndPublishPermissionCleanup() throws Exception {
        try {
            if (host != null) { host.close(); host = null; }
            if (api != null && TEST_SERVER.equals(api.getBaseUrl()) && api.hasSession())
                LocationAcquisitionSmokeTest.<Void>request(callback -> api.logout(callback));
        } finally {
            if (optedIn) {
                clearNearbyConsent();
                Bundle metadata = new Bundle();
                metadata.putString("locationSmokePermissionCleanup", "Uninstall only com.daniel.health.morrow.e2e and com.daniel.health.morrow.e2e.test after pulling evidence");
                metadata.putBoolean("locationSmokeGrantedCoarse", grantedCoarse);
                metadata.putBoolean("locationSmokeGrantedFine", grantedFine);
                InstrumentationRegistry.getInstrumentation().addResults(metadata);
            }
        }
    }

    private void clearNearbyConsent() {
        if (optedIn) assertTrue("Disposable nearby consent must be cleared",
                targetContext.getSharedPreferences(NearbyLocationConsent.PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit());
    }

    @Test public void realConsentAcquiresSystemGpsAndReachesDisabledPlacesWithoutChangingRecords() throws Exception {
        JsonObject before = daily();
        assertEmptyDaily(before);
        host = ActivityScenario.launch(NearbyRestaurantsActivity.class);
        host.onActivity(activity -> {
            NearbyRestaurantsActivity.NearbyState state = state(activity);
            assertEquals(NearbyRestaurantsActivity.Stage.CONSENT, state.stage);
            assertFalse(state.consented);
            assertNull(state.request);
            assertTrue(Double.isNaN(state.latitude));
            assertTrue(Double.isNaN(state.longitude));
            assertNull("No map SDK surface belongs to a location acquisition check", read(activity, "mapView", MapView.class));
            addBanner(activity);
        });
        onView(allOf(withText("동의하고 현재 위치 확인"), isClickable())).perform(scrollTo(), click());
        awaitActualLocationAndServiceFailure();
        onView(withText(SERVICE_UNAVAILABLE)).perform(scrollTo()).check(matches(isDisplayed()));
        onView(withContentDescription("현재 위치로 다시 찾기")).check(matches(isEnabled()));
        onView(withText(BANNER)).check(matches(isDisplayed()));
        assertFreshSystemGpsFix();

        JsonObject after = daily();
        assertEmptyDaily(after);
        assertEquals("A failed restaurant search must not mutate any health record", before, after);
        JsonObject member = request(callback -> api.member(callback));
        assertFalse("Location consent must not complete or save a health profile", member.get("profileCompleted").getAsBoolean());
        captureIfRequested();
    }

    private void awaitActualLocationAndServiceFailure() {
        long deadline = SystemClock.uptimeMillis() + ACQUISITION_TIMEOUT_MS;
        AtomicReference<NearbyRestaurantsActivity.Stage> observed = new AtomicReference<>();
        do {
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState state = state(activity);
                observed.set(state.stage);
                if (state.stage == NearbyRestaurantsActivity.Stage.ERROR) {
                    assertTrue("Only an actual consent action may start acquisition", state.consented);
                    assertTrue("The actual system location must match the synthetic Seoul GPS fix", isExpectedFix(state.latitude, state.longitude));
                    assertFalse("The explicit fine permission must remain effective", state.approximate);
                    assertEquals("The request must reach the real isolated disabled-Places endpoint", SERVICE_UNAVAILABLE, state.error);
                    assertNull("The completed request must not remain active or be replayed", state.request);
                    assertFalse(state.busy());
                    assertFalse("A 503 must not invoke the old API fallback", state.legacyFallback);
                    assertTrue("The disabled provider must not produce restaurant results", state.result.places.isEmpty());
                    assertNull("No map may be created before restaurant results exist", read(activity, "mapView", MapView.class));
                }
            });
            if (observed.get() == NearbyRestaurantsActivity.Stage.ERROR) return;
            NearbyRestaurantsActivity.Stage current = observed.get();
            if (current == NearbyRestaurantsActivity.Stage.TIMEOUT || current == NearbyRestaurantsActivity.Stage.LOCATION_OFF
                    || current == NearbyRestaurantsActivity.Stage.DENIED || current == NearbyRestaurantsActivity.Stage.UNAUTHORIZED
                    || current == NearbyRestaurantsActivity.Stage.STOPPED)
                fail("System location acquisition ended before reaching the isolated endpoint: " + current);
            // Wait only on the instrumentation thread. No artificial provider fallback,
            // callback injection, consent retry, or automatic API reissue is performed.
            SystemClock.sleep(100);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("System location acquisition did not reach the isolated endpoint within 40 seconds; final stage=" + observed.get());
    }

    @SuppressLint("MissingPermission") // Exact disposable app permissions checked immediately above.
    private void assertFreshSystemGpsFix() {
        LocationManager manager = (LocationManager) targetContext.getSystemService(Context.LOCATION_SERVICE);
        assertNotNull("The system location manager must exist", manager);
        assertTrue("The emulator GPS provider must be enabled", manager.isProviderEnabled(LocationManager.GPS_PROVIDER));
        Location fix = manager.getLastKnownLocation(LocationManager.GPS_PROVIDER);
        assertNotNull("The actual system GPS provider must retain the operator-supplied fix", fix);
        long age = SystemClock.elapsedRealtimeNanos() - fix.getElapsedRealtimeNanos();
        assertTrue("The system GPS fix must be recent, nonfuture, and timestamped", fix.getElapsedRealtimeNanos() > 0 && age >= 0 && age <= 60_000_000_000L);
        assertTrue("The system GPS fix must match the synthetic Seoul coordinates", isExpectedFix(fix.getLatitude(), fix.getLongitude()));
    }

    private static boolean isExpectedFix(double latitude, double longitude) {
        return Double.isFinite(latitude) && Double.isFinite(longitude)
                && Math.abs(latitude - TEST_LATITUDE) <= 0.0001
                && Math.abs(longitude - TEST_LONGITUDE) <= 0.0001;
    }

    private boolean grantIfMissing(String permission) {
        if (ContextCompat.checkSelfPermission(targetContext, permission) == PackageManager.PERMISSION_GRANTED) return false;
        InstrumentationRegistry.getInstrumentation().getUiAutomation().grantRuntimePermission(TEST_PACKAGE, permission);
        return true;
    }

    private JsonObject daily() throws Exception { return request(callback -> api.daily(today, callback)); }

    private static void assertEmptyDaily(JsonObject day) {
        assertEquals(0, day.getAsJsonArray("foods").size());
        assertEquals(0, day.getAsJsonArray("exercises").size());
        assertTrue("This check must not create a weight record", !day.has("weight") || day.get("weight").isJsonNull());
    }

    private interface Request<T> { Call<?> start(HealthGateway.Callback<T> callback); }
    private static <T> T request(Request<T> work) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<ApiError> failure = new AtomicReference<>();
        AtomicReference<Call<?>> call = new AtomicReference<>();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> call.set(work.start(new HealthGateway.Callback<T>() {
            @Override public void onSuccess(T value) { result.set(value); done.countDown(); }
            @Override public void onError(ApiError error) { failure.set(error); done.countDown(); }
        })));
        if (!done.await(25, TimeUnit.SECONDS)) {
            if (call.get() != null) call.get().cancel();
            fail("The isolated server check timed out");
        }
        if (failure.get() != null)
            throw new AssertionError("The isolated server check failed: HTTP " + failure.get().status + " / " + failure.get().code);
        return result.get();
    }

    private static NearbyRestaurantsActivity.NearbyState state(NearbyRestaurantsActivity activity) {
        return new ViewModelProvider(activity).get(NearbyRestaurantsActivity.NearbyState.class);
    }

    private static <T> T read(NearbyRestaurantsActivity activity, String name, Class<T> type) {
        try {
            Field field = NearbyRestaurantsActivity.class.getDeclaredField(name);
            field.setAccessible(true);
            return type.cast(field.get(activity));
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("Unable to observe the location check display field " + name, failure);
        }
    }

    private static void addBanner(NearbyRestaurantsActivity activity) {
        ScrollView scroll = firstScroll(activity.getWindow().getDecorView());
        FrameLayout root = (FrameLayout) scroll.getParent();
        TextView banner = DesignUi.text(activity, BANNER, 13, DesignUi.INK, true);
        banner.setGravity(Gravity.CENTER);
        banner.setBackgroundColor(DesignUi.PEACH);
        banner.setPadding(DesignUi.dp(activity, 8), DesignUi.dp(activity, 10), DesignUi.dp(activity, 8), DesignUi.dp(activity, 10));
        ViewCompat.setAccessibilityHeading(banner, true);
        root.addView(banner, new FrameLayout.LayoutParams(-1, DesignUi.dp(activity, 44), Gravity.TOP));
        scroll.setPadding(scroll.getPaddingLeft(), DesignUi.dp(activity, 48), scroll.getPaddingRight(), scroll.getPaddingBottom());
        scroll.setClipToPadding(true);
    }

    private static ScrollView firstScroll(View root) {
        ArrayDeque<View> pending = new ArrayDeque<>();
        pending.add(root);
        while (!pending.isEmpty()) {
            View view = pending.removeFirst();
            if (view instanceof ScrollView) return (ScrollView) view;
            if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++)
                pending.add(((ViewGroup) view).getChildAt(index));
        }
        throw new AssertionError("The nearby screen requires a content ScrollView");
    }

    private void captureIfRequested() throws Exception {
        if (!"true".equalsIgnoreCase(InstrumentationRegistry.getArguments().getString("capture", "false"))) return;
        onView(withText(BANNER)).check(matches(isDisplayed()));
        onView(withText(SERVICE_UNAVAILABLE)).check(matches(isDisplayed()));
        File directory = targetContext.getExternalFilesDir("verification");
        assertNotNull(directory);
        assertTrue(directory.isDirectory() || directory.mkdirs());
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        try (FileOutputStream output = new FileOutputStream(new File(directory, "19-location-acquisition-smoke.png"))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { bitmap.recycle(); }
    }
}
