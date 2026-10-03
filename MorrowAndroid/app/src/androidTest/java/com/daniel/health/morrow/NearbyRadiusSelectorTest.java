package com.daniel.health.morrow;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.UiController;
import androidx.test.espresso.ViewAction;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.data.NearbySearchRadius;
import com.daniel.health.morrow.ui.DesignUi;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.atomic.AtomicBoolean;
import org.hamcrest.Matcher;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.*;
import static org.junit.Assert.*;

/**
 * Radius selector UI contracts in a disposable package only. One test follows the OS permission
 * gate without granting it. No GPS fix, Maps SDK, restaurant request, or production data is used.
 */
@RunWith(AndroidJUnit4.class)
public final class NearbyRadiusSelectorTest {
    private static final String BANNER = "반경 선택 테스트 · 위치·검색 미사용";
    @Before public void requireIsolatedTargetWithoutLocationPermission() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION));
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION));
    }

    @Test public void choicesBeforeConsentChangeOnlyTheRadiusAndSurviveRecreation() throws Exception {
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            if (captureRequested()) host.onActivity(NearbyRadiusSelectorTest::addFixtureBanner);
            onView(withContentDescription("검색 반경 선택")).check(matches(isEnabled()));
            onView(withText("검색 반경 · 1.5km")).check(matches(isDisplayed()));
            openChoices();
            onView(withText("첫 검색에 사용할 반경을 선택하세요.")).inRoot(isDialog()).check(matches(isDisplayed()));
            captureChoices(host);
            for (int index = 0; index < NearbySearchRadius.labels().length; index++) {
                onView(withTagValue(is((Object) ("choice-index-" + index)))).inRoot(isDialog()).perform(scrollTo())
                        .check(matches(isDisplayed()));
            }
            onView(withTagValue(is((Object) "choice-index-0"))).inRoot(isDialog()).perform(scrollTo(), click());
            onView(withText("검색 반경 · 100m")).check(matches(isDisplayed()));
            assertNoLocationOrRequest(host, 100);
            host.recreate();
            onView(withText("검색 반경 · 100m")).check(matches(isDisplayed()));
            assertNoLocationOrRequest(host, 100);
            openChoices();
            onView(withTagValue(is((Object) "choice-index-0"))).inRoot(isDialog()).check(matches(isSelected()));
            onView(withTagValue(is((Object) "choice-index-6"))).inRoot(isDialog()).perform(scrollTo(), click());
            onView(withText("검색 반경 · 5km")).check(matches(isDisplayed()));
            assertNoLocationOrRequest(host, 5000);
        }
    }

    @Test public void changingRadiusAfterConsentStartsAFreshPermissionGateWithoutUsingLocation() {
        AtomicBoolean permissionGateObserved = new AtomicBoolean();
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState state = state(activity);
                state.consented = true; // Fixture state only: do not grant device permission.
                state.stage = NearbyRestaurantsActivity.Stage.RESULTS;
                state.tab = 1;
                state.changed.observe(activity, ignored -> {
                    if (state.stage == NearbyRestaurantsActivity.Stage.PERMISSION) permissionGateObserved.set(true);
                });
                state.emit();
            });
            openChoices();
            onView(withText("선택한 반경으로 현재 위치에서 다시 검색합니다."))
                    .inRoot(isDialog()).check(matches(isDisplayed()));
            onView(withTagValue(is((Object) "choice-index-2"))).inRoot(isDialog()).perform(scrollTo(), click());
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState state = state(activity);
                assertTrue("A new choice must start the normal foreground permission path", permissionGateObserved.get());
                assertEquals(500, state.radiusMeters);
                assertEquals(1500, state.requestRadiusMeters);
                assertTrue("No previous result may be presented as a newly searched radius",
                        state.stage == NearbyRestaurantsActivity.Stage.PERMISSION
                                || state.stage == NearbyRestaurantsActivity.Stage.DENIED);
                assertNull(state.request);
                assertTrue(Double.isNaN(state.latitude));
                assertTrue(Double.isNaN(state.longitude));
                assertEquals(PackageManager.PERMISSION_DENIED, activity.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION));
                assertEquals(PackageManager.PERMISSION_DENIED, activity.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION));
            });
            // Close the disposable app's OS permission prompt without allowing a permission.
            // If Android already denied it, back only closes this test Activity.
            InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        }
    }

    @Test public void busyAndExpiredLoginStatesDisableChoiceAndRejectProgrammaticChanges() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            for (NearbyRestaurantsActivity.Stage stage : new NearbyRestaurantsActivity.Stage[]{
                    NearbyRestaurantsActivity.Stage.PERMISSION, NearbyRestaurantsActivity.Stage.LOCATING,
                    NearbyRestaurantsActivity.Stage.SEARCHING, NearbyRestaurantsActivity.Stage.UNAUTHORIZED}) {
                host.onActivity(activity -> {
                    NearbyRestaurantsActivity.NearbyState state = state(activity);
                    state.consented = true;
                    state.stage = stage;
                    state.emit();
                    assertFalse(state.changeRadius(300));
                    assertEquals(NearbySearchRadius.DEFAULT_METERS, state.radiusMeters);
                    assertNull(state.request);
                });
                onView(withContentDescription("검색 반경 선택")).check(matches(not(isEnabled())));
            }
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState state = state(activity);
                state.stage = NearbyRestaurantsActivity.Stage.CONSENT;
                state.consented = false;
                assertFalse(state.changeRadius(NearbySearchRadius.DEFAULT_METERS));
                assertThrows(IllegalArgumentException.class, () -> state.changeRadius(200));
                state.emit();
            });
            onView(withContentDescription("검색 반경 선택")).check(matches(isEnabled()));
            assertNoLocationOrRequest(host, NearbySearchRadius.DEFAULT_METERS);
        }
    }

    @Test public void existingResultsDescribeTheRadiusActuallySearchedNotADifferentDraft() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class)) {
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState state = state(activity);
                JsonObject fixture = new JsonObject();
                fixture.addProperty("ranking", "PERSONALIZED_MENU_REFERENCE");
                fixture.add("restaurants", new JsonArray());
                state.result = NearbyRestaurantsActivity.PlacesResult.parse(fixture);
                state.consented = true;
                state.stage = NearbyRestaurantsActivity.Stage.RESULTS;
                state.tab = 1;
                state.requestRadiusMeters = NearbySearchRadius.DEFAULT_METERS;
                assertTrue(state.changeRadius(500)); // A draft alone must not relabel existing data.
                state.emit();
            });
            onView(withText("검색 반경 · 500m")).check(matches(isDisplayed()));
            onView(withText("반경 1.5km · 확인된 메뉴 참고 순")).check(matches(isDisplayed()));
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState state = state(activity);
                assertEquals(1500, state.requestRadiusMeters);
                assertNull(state.request);
                assertTrue(Double.isNaN(state.latitude));
                assertTrue(Double.isNaN(state.longitude));
            });
        }
    }

    private static void openChoices() {
        onView(withContentDescription("검색 반경 선택")).perform(scrollTo(), click());
        onView(withText("검색 반경")).inRoot(isDialog()).check(matches(isDisplayed()));
    }

    private static boolean captureRequested() {
        return "true".equalsIgnoreCase(InstrumentationRegistry.getArguments().getString("radiusCapture", "false"));
    }

    private static void addFixtureBanner(NearbyRestaurantsActivity activity) {
        ScrollView scroll = firstScroll(activity.getWindow().getDecorView());
        FrameLayout root = (FrameLayout) scroll.getParent();
        TextView banner = DesignUi.text(activity, BANNER, 13, DesignUi.INK, true);
        banner.setGravity(Gravity.CENTER);
        banner.setBackgroundColor(DesignUi.PEACH);
        root.addView(banner, new FrameLayout.LayoutParams(-1, DesignUi.dp(activity, 44), Gravity.TOP));
        scroll.setPadding(scroll.getPaddingLeft(), DesignUi.dp(activity, 48), scroll.getPaddingRight(), scroll.getPaddingBottom());
    }

    private static ScrollView firstScroll(View root) {
        if (root instanceof ScrollView) return (ScrollView) root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int index = 0; index < group.getChildCount(); index++) {
                ScrollView found = findScroll(group.getChildAt(index));
                if (found != null) return found;
            }
        }
        throw new AssertionError("The radius fixture must have a content ScrollView");
    }

    private static ScrollView findScroll(View root) {
        if (root instanceof ScrollView) return (ScrollView) root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int index = 0; index < group.getChildCount(); index++) {
                ScrollView found = findScroll(group.getChildAt(index));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void captureChoices(ActivityScenario<NearbyRestaurantsActivity> host) throws Exception {
        if (!captureRequested()) return;
        onView(withText("검색 반경")).inRoot(isDialog()).perform(new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isDisplayed(); }
            @Override public String getDescription() { return "settle the explicitly labeled radius fixture sheet"; }
            @Override public void perform(UiController controller, View view) { controller.loopMainThreadForAtLeast(750); }
        });
        int[] bottomInset = {0};
        host.onActivity(activity -> {
            assertTrue(firstScroll(activity.getWindow().getDecorView()).getParent() instanceof FrameLayout);
            WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(activity.getWindow().getDecorView());
            assertNotNull("The physical capture must know the device's system bars", insets);
            bottomInset[0] = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom;
        });
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        try {
            int safeBottom = bitmap.getHeight() - bottomInset[0];
            for (int index = 0; index < NearbySearchRadius.labels().length; index++) {
                onView(withTagValue(is((Object) ("choice-index-" + index)))).inRoot(isDialog()).check((view, missing) -> {
                    if (missing != null) throw missing;
                    Rect visible = new Rect();
                    assertTrue("Every radius choice must fit in the evidence viewport", view.getGlobalVisibleRect(visible));
                    assertEquals(view.getHeight(), visible.height());
                    assertTrue("Radius choices must stay above the physical gesture navigation area",
                            visible.bottom <= safeBottom);
                });
            }
            Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
            File directory = context.getExternalFilesDir(null);
            assertNotNull(directory);
            assertTrue(directory.isDirectory() || directory.mkdirs());
            try (FileOutputStream output = new FileOutputStream(new File(directory, "20-radius-selector-fixture.png"))) {
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
            }
        } finally { bitmap.recycle(); }
    }

    private static void assertNoLocationOrRequest(ActivityScenario<NearbyRestaurantsActivity> host, int selected) {
        host.onActivity(activity -> {
            NearbyRestaurantsActivity.NearbyState state = state(activity);
            assertEquals(selected, state.radiusMeters);
            assertEquals(NearbySearchRadius.DEFAULT_METERS, state.requestRadiusMeters);
            assertEquals(NearbyRestaurantsActivity.Stage.CONSENT, state.stage);
            assertFalse(state.consented);
            assertNull(state.request);
            assertTrue(Double.isNaN(state.latitude));
            assertTrue(Double.isNaN(state.longitude));
            assertTrue(state.result.places.isEmpty());
        });
    }

    private static NearbyRestaurantsActivity.NearbyState state(NearbyRestaurantsActivity activity) {
        return new ViewModelProvider(activity).get(NearbyRestaurantsActivity.NearbyState.class);
    }
}
