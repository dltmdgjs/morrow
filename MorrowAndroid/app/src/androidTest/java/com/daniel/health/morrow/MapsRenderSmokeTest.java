package com.daniel.health.morrow;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.core.view.ViewCompat;
import androidx.lifecycle.ViewModelProvider;
import androidx.lifecycle.Lifecycle;
import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.UiController;
import androidx.test.espresso.ViewAction;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.data.MapDisplayState;
import com.daniel.health.morrow.ui.DesignUi;
import com.daniel.health.morrow.ui.SwipeCardDeck;
import com.google.android.gms.maps.MapView;
import com.google.android.gms.maps.model.Marker;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.List;
import org.hamcrest.Matcher;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.is;
import static org.junit.Assert.*;
import static org.junit.Assume.assumeTrue;

/**
 * Opt-in SDK tile verification at fixed Seoul coordinates. No GPS, Places request,
 * server request, signup, session mutation, or actual restaurant recommendation.
 * Run only with mapSmoke=true on the configured debug package; ordinary suites skip it.
 */
@RunWith(AndroidJUnit4.class)
public final class MapsRenderSmokeTest {
    private static final String BANNER = "지도 표시 테스트 · 식당 검색 결과 아님";
    private static final long LOAD_TIMEOUT_MS = 40_000;

    @Before public void requireExplicitConfiguredDebugRun() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assumeTrue("Map tile checks must be explicitly requested",
                "true".equalsIgnoreCase(InstrumentationRegistry.getArguments().getString("mapSmoke", "false")));
        assumeTrue("Tile checks run only in the configured debug application",
                "com.daniel.health.morrow".equals(context.getPackageName())
                        && BuildConfig.DEBUG && BuildConfig.MAPS_CONFIGURED);
    }

    @Test public void fixedMapSharesCardSelectionAndKeepsItsSurfaceAcrossBackgroundResume() throws Exception {
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState state = state(activity);
                state.result = NearbyRestaurantsActivity.PlacesResult.parse(fixture());
                state.stage = NearbyRestaurantsActivity.Stage.RESULTS;
                state.consented = true; // Rendering fixture only: no consent button or location action.
                state.revision++;
                state.emit();
                addBanner(activity);
                assertNoLocationOrRequest(activity);
            });
            onView(isAssignableFrom(MapView.class)).perform(scrollTo()).check(matches(isDisplayed()));
            MapView original = awaitLoadedMap(host);
            onView(withText(BANNER)).check(matches(isDisplayed()));
            onView(withText("Google Maps")).check(matches(isDisplayed()));

            assertUnifiedResults(host);
            onView(withTagValue(is((Object) "restaurant-swipe-deck"))).perform(scrollTo(), new ViewAction() {
                @Override public Matcher<View> getConstraints() { return isAssignableFrom(SwipeCardDeck.class); }
                @Override public String getDescription() { return "advance the shared restaurant card with its accessible navigation action"; }
                @Override public void perform(UiController controller, View view) {
                    SwipeCardDeck deck = (SwipeCardDeck) view;
                    assertTrue(deck.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null));
                    long deadline = SystemClock.uptimeMillis() + 1500;
                    while (deck.selectedIndex() != 1 && SystemClock.uptimeMillis() < deadline)
                        controller.loopMainThreadForAtLeast(20);
                    assertEquals("The accessible card navigation must select the second fixture", 1, deck.selectedIndex());
                }
            });
            onView(withTagValue(is((Object) "restaurant-card-position"))).check(matches(withText("2 / 2")));
            onView(allOf(withText("검증용 표시 지점 B · 실제 식당 아님"), withEffectiveVisibility(Visibility.VISIBLE)))
                    .perform(scrollTo()).check(matches(isDisplayed()));
            assertSelectedPoint(host, 1);
            host.onActivity(activity -> {
                assertSame("Changing the shared card must keep the original map surface", original, read(activity, "mapView", MapView.class));
                assertNoLocationOrRequest(activity);
            });
            host.moveToState(Lifecycle.State.CREATED);
            host.moveToState(Lifecycle.State.RESUMED);
            onView(isAssignableFrom(MapView.class)).perform(scrollTo()).check(matches(isDisplayed()));
            MapView restored = awaitLoadedMap(host);
            assertSame("Background and resume must reuse the original map surface", original, restored);
            assertSelectedPoint(host, 1);
            assertUnifiedResults(host);
            host.recreate();
            host.onActivity(MapsRenderSmokeTest::addBanner);
            onView(isAssignableFrom(MapView.class)).perform(scrollTo()).check(matches(isDisplayed()));
            MapView recreated = awaitLoadedMap(host);
            assertNotSame("Activity destruction must replace the old surface, not attach a destroyed MapView", original, recreated);
            assertSelectedPoint(host, 1);
            assertUnifiedResults(host);
            captureIfRequested();
        }
    }

    private static void assertSelectedPoint(ActivityScenario<NearbyRestaurantsActivity> host, int index) {
        host.onActivity(activity -> {
            NearbyRestaurantsActivity.NearbyState value = state(activity);
            assertEquals(index, value.selectedIndex());
            assertSame(value.result.places.get(index), value.selected);
            List<Marker> markers = read(activity, "restaurantMarkers", List.class);
            assertEquals("The fixed coordinates must produce both expected markers", 2, markers.size());
            for (Marker marker : markers) assertEquals("Only the selected card's marker should be highlighted",
                    marker.getTag() == value.selected ? 1f : 0f, marker.getZIndex(), .01f);
            assertNoLocationOrRequest(activity);
        });
    }

    private static void assertUnifiedResults(ActivityScenario<NearbyRestaurantsActivity> host) {
        onView(allOf(withText("지도"), isClickable())).check(doesNotExist());
        onView(allOf(withText("카드"), isClickable())).check(doesNotExist());
        host.onActivity(activity -> {
            View root = activity.getWindow().getDecorView();
            View mapSection = tagged(root, "restaurant-map-section");
            View deck = tagged(root, "restaurant-swipe-deck");
            assertNotNull(mapSection); assertNotNull(deck);
            assertEquals(View.VISIBLE, mapSection.getVisibility());
            assertEquals(View.VISIBLE, ((View) deck.getParent()).getVisibility());
            assertSame("Map and card must share one results page", mapSection.getParent(), deck.getParent().getParent());
            assertNoLocationOrRequest(activity);
        });
    }

    private static View tagged(View root, String tag) {
        if (tag.equals(root.getTag())) return root;
        if (root instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) root).getChildCount(); index++) {
            View found = tagged(((ViewGroup) root).getChildAt(index), tag);
            if (found != null) return found;
        }
        return null;
    }

    private static MapView awaitLoadedMap(ActivityScenario<NearbyRestaurantsActivity> host) {
        long deadline = SystemClock.uptimeMillis() + LOAD_TIMEOUT_MS;
        final MapView[] loaded = {null};
        do {
            host.onActivity(activity -> {
                MapView view = read(activity, "mapView", MapView.class);
                MapDisplayState display = read(activity, "mapDisplay", MapDisplayState.class);
                if (view != null && view.getWidth() > 0 && view.getHeight() > 0
                        && view.isAttachedToWindow() && view.isShown()
                        && display.isLoaded() && display.appliedRevision() == state(activity).revision)
                    loaded[0] = view;
                assertNoLocationOrRequest(activity);
            });
            if (loaded[0] != null) return loaded[0];
            // Only the instrumentation thread waits; app callbacks remain unmodified.
            SystemClock.sleep(200);
        } while (SystemClock.uptimeMillis() < deadline);
        fail("The SDK did not report loaded tiles with a measured, camera-positioned map within 40 seconds");
        return null;
    }

    private static void assertNoLocationOrRequest(NearbyRestaurantsActivity activity) {
        NearbyRestaurantsActivity.NearbyState state = state(activity);
        assertNull("Tile verification must not enqueue a restaurant request", state.request);
        assertTrue("The fixture must not acquire a user latitude", Double.isNaN(state.latitude));
        assertTrue("The fixture must not acquire a user longitude", Double.isNaN(state.longitude));
        assertNull("The fixture must not start a GPS/location request", read(activity, "locationManager", Object.class));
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
            throw new AssertionError("Unable to observe map display field " + name, failure);
        }
    }

    private static JsonObject fixture() {
        JsonObject data = new JsonObject();
        data.addProperty("provider", "MAP_TILE_FIXTURE_NOT_A_PLACES_RESPONSE");
        data.addProperty("attribution", "Google Maps");
        data.addProperty("ranking", "DISTANCE");
        JsonArray places = new JsonArray();
        places.add(point("map-fixture-a", "검증용 표시 지점 A · 실제 식당 아님", 37.5665, 126.9780, 100));
        places.add(point("map-fixture-b", "검증용 표시 지점 B · 실제 식당 아님", 37.5683, 126.9820, 400));
        data.add("restaurants", places);
        return data;
    }

    private static JsonObject point(String id, String name, double latitude, double longitude, int distance) {
        JsonObject point = new JsonObject();
        point.addProperty("placeId", id);
        point.addProperty("name", name);
        point.addProperty("address", "지도 표시만 확인하는 고정 서울 좌표");
        point.addProperty("latitude", latitude);
        point.addProperty("longitude", longitude);
        point.addProperty("distanceMeters", distance);
        point.addProperty("menuAvailability", "UNAVAILABLE");
        point.add("recommendedMenus", new JsonArray());
        point.add("attributions", new JsonArray());
        return point;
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
        throw new AssertionError("Map screen requires a content ScrollView");
    }

    private static void captureIfRequested() throws Exception {
        if (!"true".equalsIgnoreCase(InstrumentationRegistry.getArguments().getString("capture", "false"))) return;
        onView(withText(BANNER)).check(matches(isDisplayed()));
        onView(withText("Google Maps")).check(matches(isDisplayed()));
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File directory = context.getExternalFilesDir("verification");
        assertNotNull(directory);
        assertTrue(directory.isDirectory() || directory.mkdirs());
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        try (FileOutputStream output = new FileOutputStream(new File(directory, "24-unified-map-swipe-fixture.png"))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { bitmap.recycle(); }
    }
}
