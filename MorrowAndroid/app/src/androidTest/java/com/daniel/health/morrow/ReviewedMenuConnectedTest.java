package com.daniel.health.morrow;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.core.view.ViewCompat;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.data.NearbyLocationConsent;
import com.daniel.health.morrow.remote.ApiError;
import com.daniel.health.morrow.remote.HealthGateway;
import com.daniel.health.morrow.ui.DesignUi;
import com.google.android.gms.maps.MapView;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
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
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/**
 * Opt-in real Retrofit/authentication/JSON/UI connection check against the isolated H2 service.
 * Supply verifiedPlaceId, latitude and longitude as runner arguments. No restaurant facts or
 * credentials are committed. Coordinates are explicit test input, not evidence of GPS acquisition.
 * Exactly one recommendation invocation is made. Maps, photos, external links and location
 * acquisition are disabled during rendering. Draft source-use approval is never inferred.
 */
@RunWith(AndroidJUnit4.class)
public final class ReviewedMenuConnectedTest {
    private static final String TEST_PACKAGE = "com.daniel.health.morrow.e2e";
    private static final String TEST_SERVER = "http://10.0.2.2:18090/";
    private static final String BANNER = "연결 테스트 · 검수 중 자료";
    private static final String PREVIEW_BADGE = "개발용 · 사용 검토 중";
    private Context context;
    private HealthGateway api;
    private ActivityScenario<NearbyRestaurantsActivity> host;
    private String verifiedPlaceId;
    private double latitude, longitude;
    private boolean ownsTestState, ownsSession;
    private int recommendationInvocations;

    @Before public void requireExplicitDisposableLocalConnection() throws Exception {
        verifiedPlaceId = InstrumentationRegistry.getArguments().getString("verifiedPlaceId", "").trim();
        String lat = InstrumentationRegistry.getArguments().getString("latitude", "").trim();
        String lng = InstrumentationRegistry.getArguments().getString("longitude", "").trim();
        assumeTrue("This connected check requires explicit verifiedPlaceId, latitude and longitude",
                !verifiedPlaceId.isEmpty() && !lat.isEmpty() && !lng.isEmpty());
        assertTrue("The explicit place identifier must match the API contract",
                verifiedPlaceId.matches("[A-Za-z0-9_-]{1,200}"));
        try { latitude = Double.parseDouble(lat); longitude = Double.parseDouble(lng); }
        catch (NumberFormatException invalid) { throw new AssertionError("Explicit test coordinates must be numbers"); }
        assertTrue("Explicit test coordinates must be finite and in range",
                NearbyRestaurantsActivity.Place.validCoordinates(latitude, longitude));

        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("Only the disposable app may run this connected check", TEST_PACKAGE, context.getPackageName());
        assertEquals("Only the isolated H2 service may receive this check", TEST_SERVER, BuildConfig.API_BASE_URL);
        assertTrue("This connected check must not use a release package", BuildConfig.DEBUG);
        assertFalse("This connected check must not initialize Google Maps", BuildConfig.MAPS_CONFIGURED);
        assertLocationPermissionsDenied(context);
        api = HealthGateway.get(context);
        assertEquals(TEST_SERVER, api.getBaseUrl());
        assertFalse("Do not replace an existing saved session; start with a clean disposable app", api.hasSession());
        ownsTestState = true;
        clearConsent();

        // Credentials stay in local variables, never in assertions, logs, views or screenshots.
        String email = "morrow-reviewed-" + UUID.randomUUID() + "@example.invalid";
        String password = "Aa9!" + UUID.randomUUID();
        ownsSession = true; // Also clean up if signup succeeds but a later setup assertion fails.
        JsonObject member = ReviewedMenuConnectedTest.<JsonObject>request(
                callback -> api.signup(email, password, "연결 검사", callback));
        assertTrue("The isolated signup must produce a real account-scoped session", api.hasSession());
        assertTrue(api.memberId() > 0);
        assertNotNull(member);
        assertTrue(member.has("profileCompleted"));
        assertFalse("Leave health goals and records empty; this is not a health-score check",
                member.get("profileCompleted").getAsBoolean());
    }

    @After public void releaseOnlyTheDisposableTestSession() throws Exception {
        try {
            if (host != null) { host.close(); host = null; }
            if (ownsSession && api != null && TEST_SERVER.equals(api.getBaseUrl()) && api.hasSession())
                ReviewedMenuConnectedTest.<Void>request(callback -> api.logout(callback));
        } finally {
            if (ownsTestState) {
                clearConsent();
                assertFalse("No disposable login session may remain saved", api.hasSession());
            }
        }
        // No account deletion API exists: the temporary account belongs only to this H2
        // server lifetime, not the user's MySQL. Server lifecycle cleanup is parent-owned.
    }

    @Test public void actualReviewedMenusReachCardsAndSurviveRecreationWithoutExtraSearch() throws Exception {
        recommendationInvocations++;
        JsonObject response = request(callback ->
                api.nearbyRestaurantRecommendations(latitude, longitude, 100, 8, callback));
        assertNotNull(response);
        assertTrue("The real service must return a restaurant array",
                response.has("restaurants") && response.get("restaurants").isJsonArray());
        JsonObject rawPlace = exactRestaurant(response, verifiedPlaceId);
        assertNotNull("The exact runtime-supplied place must be returned", rawPlace);
        assertEquals("AVAILABLE", rawPlace.get("menuAvailability").getAsString());
        JsonArray rawMenus = rawPlace.getAsJsonArray("recommendedMenus");
        assertNotNull(rawMenus);
        assertTrue("The exact verified link must produce between one and three menus",
                rawMenus.size() > 0 && rawMenus.size() <= 3);
        for (JsonElement element : rawMenus) {
            assertTrue(element.isJsonObject());
            JsonElement preview = element.getAsJsonObject().get("developmentPreview");
            assertTrue("Every draft menu must be marked by the server",
                    preview != null && preview.isJsonPrimitive()
                            && preview.getAsJsonPrimitive().isBoolean() && preview.getAsBoolean());
        }

        // Preserve the real response for contract checks. Only optional photo metadata is
        // removed from the display copy to prevent background photo HTTP/decoding work.
        JsonObject display = response.deepCopy();
        for (JsonElement element : display.getAsJsonArray("restaurants"))
            if (element.isJsonObject()) element.getAsJsonObject().add("photos", new JsonArray());
        NearbyRestaurantsActivity.PlacesResult parsed = NearbyRestaurantsActivity.PlacesResult.parse(display);
        NearbyRestaurantsActivity.Place bound = exactRestaurant(parsed, verifiedPlaceId);
        assertNotNull("The real JSON parser must retain the exact verified place", bound);
        assertEquals("No returned menu may silently disappear in the Android parser", rawMenus.size(), bound.menus.size());
        assertMenuContract(rawMenus, bound.menus);

        host = ActivityScenario.launch(NearbyRestaurantsActivity.class);
        host.onActivity(activity -> {
            NearbyRestaurantsActivity.NearbyState state = state(activity);
            state.consentInitialized = true;
            state.initialSearchPending = false;
            state.consented = true; // Retained display state only; never grants permission or persists consent.
            state.radiusMeters = state.requestRadiusMeters = 100;
            state.result = parsed;
            state.selected = bound;
            state.stage = NearbyRestaurantsActivity.Stage.RESULTS;
            state.revision++; state.emit();
            addBanner(activity);
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        assertPresentation(rawMenus);
        captureIfRequested("reviewed-menu-connected.png");

        host.recreate();
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        host.onActivity(ReviewedMenuConnectedTest::addBanner);
        assertPresentation(rawMenus);
        captureIfRequested("reviewed-menu-connected-recreated.png");
        assertEquals("Rendering and recreation must not issue another recommendation invocation",
                1, recommendationInvocations);
    }

    private void assertPresentation(JsonArray rawMenus) {
        List<TextView> names = new ArrayList<>(), badges = new ArrayList<>();
        host.onActivity(activity -> {
            NearbyRestaurantsActivity.NearbyState state = state(activity);
            assertEquals(NearbyRestaurantsActivity.Stage.RESULTS, state.stage);
            assertNotNull(state.selected);
            assertEquals(verifiedPlaceId, state.selected.placeId);
            assertMenuContract(rawMenus, state.selected.menus);
            assertNull("Display state must not invoke location or another provider search", state.request);
            assertFalse(state.initialSearchPending);
            assertTrue(Double.isNaN(state.latitude));
            assertTrue(Double.isNaN(state.longitude));
            assertLocationPermissionsDenied(activity);
            View root = activity.getWindow().getDecorView();
            for (View view : views(root)) assertFalse("Maps SDK must remain uninitialized", view instanceof MapView);
            View card = root.findViewWithTag("restaurant-swipe-card");
            assertNotNull(card);
            for (View view : views(card)) if ("menu-development-preview".equals(view.getTag())) {
                assertTrue(view instanceof TextView);
                badges.add((TextView) view);
            }
            assertEquals("Each displayed draft menu needs its own review badge", state.selected.menus.size(), badges.size());
            for (int i = 0; i < badges.size(); i++) {
                NearbyRestaurantsActivity.Menu menu = state.selected.menus.get(i);
                TextView badge = badges.get(i);
                assertEquals(PREVIEW_BADGE, badge.getText().toString());
                assertTrue(badge.getParent() instanceof ViewGroup);
                ViewGroup menuCard = (ViewGroup) badge.getParent();
                TextView name = (TextView) menuCard.getChildAt(0);
                assertEquals(menu.name, name.getText().toString());
                names.add(name);
                assertTrue(hasText(menuCard, menu.nutritionLabel()));
                assertTrue("Draft facts must not use the production nutrition label",
                        !hasText(menuCard, "출처에 기재된 영양 정보"));
                if ("UNKNOWN".equals(menu.portionStatus)) assertTrue(hasText(menuCard, "분량 미공개"));
                assertTrue(hasText(menuCard, "열량 " + NearbyRestaurantsActivity.known(menu.calories, " kcal")));
                assertTrue(hasText(menuCard, "탄수화물 " + NearbyRestaurantsActivity.known(menu.carbohydrate, " g")
                        + " · 단백질 " + NearbyRestaurantsActivity.known(menu.protein, " g")
                        + " · 지방 " + NearbyRestaurantsActivity.known(menu.fat, " g")));
                if (Double.isNaN(menu.calories)) {
                    assertTrue(hasText(menuCard, "열량 미확인"));
                    assertFalse("Unpublished calories must never be displayed as zero", hasText(menuCard, "열량 0 kcal"));
                }
            }
        });
        for (int i = 0; i < names.size(); i++) {
            assertReadable(names.get(i));
            assertReadable(badges.get(i));
        }
        assertReadableBanner();
    }

    private static void assertMenuContract(JsonArray rawMenus, List<NearbyRestaurantsActivity.Menu> menus) {
        assertEquals(rawMenus.size(), menus.size());
        for (int i = 0; i < menus.size(); i++) {
            JsonObject raw = rawMenus.get(i).getAsJsonObject();
            NearbyRestaurantsActivity.Menu parsed = menus.get(i);
            assertEquals(raw.get("menuId").getAsString(), parsed.menuId);
            assertEquals(raw.get("name").getAsString(), parsed.name);
            assertTrue(parsed.developmentPreview);
            assertEquals(PREVIEW_BADGE, parsed.previewLabel());
            assertNutrition(raw, "calories", parsed.calories);
            assertNutrition(raw, "carbohydrate", parsed.carbohydrate);
            assertNutrition(raw, "protein", parsed.protein);
            assertNutrition(raw, "fat", parsed.fat);
            if ("UNKNOWN".equals(raw.get("portionStatus").getAsString())) {
                assertTrue(!raw.has("portion") || raw.get("portion").isJsonNull());
                assertEquals("UNKNOWN", parsed.portionStatus);
                assertEquals("", parsed.portion);
            }
        }
    }

    private static void assertNutrition(JsonObject raw, String key, double parsed) {
        JsonElement supplied = raw.get(key);
        if (supplied == null || supplied.isJsonNull()) assertTrue("Unpublished nutrition must remain unknown", Double.isNaN(parsed));
        else {
            assertTrue(supplied.isJsonPrimitive() && supplied.getAsJsonPrimitive().isNumber());
            assertEquals("Published server numbers must survive the actual JSON parser", supplied.getAsDouble(), parsed, 0.0);
        }
    }

    private static JsonObject exactRestaurant(JsonObject response, String placeId) {
        JsonObject result = null;
        for (JsonElement element : response.getAsJsonArray("restaurants")) if (element.isJsonObject()) {
            JsonObject place = element.getAsJsonObject();
            if (place.has("placeId") && placeId.equals(place.get("placeId").getAsString())) {
                assertNull("The real result must not duplicate the exact place identifier", result);
                result = place;
            }
        }
        return result;
    }

    private static NearbyRestaurantsActivity.Place exactRestaurant(NearbyRestaurantsActivity.PlacesResult response, String placeId) {
        for (NearbyRestaurantsActivity.Place place : response.places) if (placeId.equals(place.placeId)) return place;
        return null;
    }

    private static void assertReadable(TextView text) {
        onView(is((View) text)).perform(scrollTo()).check(matches(isDisplayed())).check((view, missing) -> {
            if (missing != null) throw missing;
            TextView shown = (TextView) view;
            assertNotNull("Menu labels must finish layout", shown.getLayout());
            for (int line = 0; line < shown.getLayout().getLineCount(); line++)
                assertEquals("Menu names and review badges must not be clipped with ellipsis", 0, shown.getLayout().getEllipsisCount(line));
            assertTrue("All laid out name lines must fit the label height",
                    shown.getLayout().getHeight() <= shown.getHeight() - shown.getCompoundPaddingTop() - shown.getCompoundPaddingBottom());
        });
    }

    private void assertReadableBanner() {
        host.onActivity(activity -> {
            TextView banner = (TextView) activity.getWindow().getDecorView().findViewWithTag("reviewed-menu-connected-banner");
            assertNotNull(banner);
            assertEquals(BANNER, banner.getText().toString());
            assertTrue(banner.isShown());
        });
    }

    private static void addBanner(NearbyRestaurantsActivity activity) {
        ScrollView scroll = firstScroll(activity.getWindow().getDecorView());
        FrameLayout root = (FrameLayout) scroll.getParent();
        if (root.findViewWithTag("reviewed-menu-connected-banner") != null) return;
        TextView banner = DesignUi.text(activity, BANNER, 13, DesignUi.INK, true);
        banner.setTag("reviewed-menu-connected-banner");
        banner.setGravity(Gravity.CENTER);
        banner.setBackgroundColor(DesignUi.PEACH);
        banner.setPadding(DesignUi.dp(activity, 8), DesignUi.dp(activity, 10), DesignUi.dp(activity, 8), DesignUi.dp(activity, 10));
        ViewCompat.setAccessibilityHeading(banner, true);
        root.addView(banner, new FrameLayout.LayoutParams(-1, DesignUi.dp(activity, 44), Gravity.TOP));
        scroll.setPadding(scroll.getPaddingLeft(), DesignUi.dp(activity, 48), scroll.getPaddingRight(), scroll.getPaddingBottom());
        scroll.setClipToPadding(true);
    }

    private void captureIfRequested(String filename) throws Exception {
        if (!"true".equalsIgnoreCase(InstrumentationRegistry.getArguments().getString("capture", "false"))) return;
        assertReadableBanner();
        File directory = context.getExternalFilesDir("verification");
        assertNotNull(directory);
        assertTrue(directory.isDirectory() || directory.mkdirs());
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        try (FileOutputStream output = new FileOutputStream(new File(directory, filename))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { bitmap.recycle(); }
    }

    private void clearConsent() {
        assertTrue("Clear only test-owned disposable location consent",
                context.getSharedPreferences(NearbyLocationConsent.PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit());
    }

    private static void assertLocationPermissionsDenied(Context context) {
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION));
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION));
    }

    private static NearbyRestaurantsActivity.NearbyState state(NearbyRestaurantsActivity activity) {
        return new ViewModelProvider(activity).get(NearbyRestaurantsActivity.NearbyState.class);
    }

    private static boolean hasText(View root, String expected) {
        for (View view : views(root)) if (view instanceof TextView && expected.contentEquals(((TextView) view).getText())) return true;
        return false;
    }

    private static List<View> views(View root) {
        List<View> result = new ArrayList<>();
        ArrayDeque<View> remaining = new ArrayDeque<>(); remaining.add(root);
        while (!remaining.isEmpty()) {
            View view = remaining.removeFirst(); result.add(view);
            if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
                remaining.addLast(((ViewGroup) view).getChildAt(i));
        }
        return result;
    }

    private static ScrollView firstScroll(View root) {
        for (View view : views(root)) if (view instanceof ScrollView) return (ScrollView) view;
        throw new AssertionError("The connected recommendation screen must contain its ScrollView");
    }

    private interface Request<T> { Call<?> start(HealthGateway.Callback<T> callback); }

    private static <T> T request(Request<T> work) throws Exception {
        CountDownLatch done = new CountDownLatch(1);
        AtomicReference<T> result = new AtomicReference<>();
        AtomicReference<ApiError> error = new AtomicReference<>();
        AtomicReference<Call<?>> pending = new AtomicReference<>();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() ->
                pending.set(work.start(new HealthGateway.Callback<T>() {
                    @Override public void onSuccess(T value) { result.set(value); done.countDown(); }
                    @Override public void onError(ApiError failure) { error.set(failure); done.countDown(); }
                })));
        if (!done.await(30, TimeUnit.SECONDS)) {
            if (pending.get() != null) pending.get().cancel();
            fail("The isolated connected request timed out");
        }
        if (error.get() != null) throw new AssertionError("The isolated connected request failed: HTTP "
                + error.get().status + " / " + error.get().code);
        return result.get();
    }
}
