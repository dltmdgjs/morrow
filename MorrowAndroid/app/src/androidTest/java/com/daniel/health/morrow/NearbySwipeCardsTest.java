package com.daniel.health.morrow;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.core.view.ViewCompat;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.UiController;
import androidx.test.espresso.ViewAction;
import androidx.test.espresso.action.GeneralSwipeAction;
import androidx.test.espresso.action.Press;
import androidx.test.espresso.action.Swipe;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.ui.DesignUi;
import com.daniel.health.morrow.data.NearbyLocationConsent;
import com.google.android.gms.maps.MapView;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileOutputStream;
import java.lang.reflect.Method;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import org.hamcrest.Matcher;
import org.junit.Before;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.allOf;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.Assert.*;

/**
 * Disposable-package, synthetic card navigation fixtures. No HTTP, device location, Google SDK
 * creation, photo request, account, or external app launch. Unified-result tests exercise the shared
 * selection path only; they are not evidence that live map markers or tiles were loaded.
 */
@RunWith(AndroidJUnit4.class)
public final class NearbySwipeCardsTest {
    private static final String BANNER = "카드 스와이프 검증 · 실제 식당 추천 아님";
    private static final String[] NAMES = {
            "검증용 식당 A · 서버가 먼저 배치한 항목",
            "검증용 식당 B · 더 가깝지만 두 번째 항목",
            "검증용 식당 C · 세 번째 항목"
    };
    private static final String LONG_MENU = "검증용 메뉴 · 이름과 출처가 길어도 영양 정보를 생략하지 않는 화면 예시";
    private Context consentContext;

    @Before public void requireDisposableAppWithoutLocationOrMaps() {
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

    private void clearNearbyConsent() {
        if (consentContext != null) assertTrue("Disposable nearby consent must be cleared",
                consentContext.getSharedPreferences(NearbyLocationConsent.PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit());
    }

    @Test public void horizontalSwipesAndButtonsKeepServerOrderAndDoNotWrapAtTheEdges() throws Exception {
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(3)) {
            assertSelected(host, 0, 3);
            onView(withContentDescription("이전 식당")).check(matches(not(isEnabled())));
            capture(host, "22-restaurant-swipe-first-fixture.png");
            swipeCard(false);
            assertSelected(host, 0, 3);
            swipeCard(true);
            assertSelected(host, 1, 3);
            capture(host, "23-restaurant-swipe-second-fixture.png");
            onView(withContentDescription("다음 식당")).perform(scrollTo(), click());
            assertSelected(host, 2, 3);
            onView(withContentDescription("다음 식당")).check(matches(not(isEnabled())));
            swipeCard(true);
            assertSelected(host, 2, 3);
            swipeCard(false);
            assertSelected(host, 1, 3);
            onView(withContentDescription("이전 식당")).perform(scrollTo(), click());
            assertSelected(host, 0, 3);
            assertStillLocal(host);
        }
    }

    @Test public void draggingAClickableSourceButtonCancelsTheClickButAnOrdinaryTapStillWorks() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(3)) {
            Matcher<View> details = allOf(withTagValue(is((Object) "restaurant-menu-source-nutrition")), isClickable());
            onView(details).perform(scrollTo(), revealPhysicalTarget(), measuredSwipe(true, false, true));
            assertSelected(host, 1, 3);
            onView(withText("외부 메뉴 정보 열기")).check(doesNotExist());
            onView(details).perform(scrollTo(), revealPhysicalTarget(), click());
            onView(withText("외부 메뉴 정보 열기")).inRoot(isDialog()).check(matches(isDisplayed()));
            onView(withId(android.R.id.button2)).inRoot(isDialog()).perform(scrollTo(), click());
            assertSelected(host, 1, 3);
            assertStillLocal(host);
        }
    }

    @Test public void verticalGesturesScrollTheDetailsWithoutChangingRestaurants() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(3)) {
            final int[] before = {0}, after = {0};
            onView(withTagValue(is((Object) "restaurant-card-position"))).perform(scrollTo());
            host.onActivity(activity -> before[0] = firstScroll(activity.getWindow().getDecorView()).getScrollY());
            onView(withTagValue(is((Object) "restaurant-swipe-card"))).perform(measuredSwipe(true, true));
            host.onActivity(activity -> after[0] = firstScroll(activity.getWindow().getDecorView()).getScrollY());
            assertTrue("A vertical drag must retain normal access to the complete card details", after[0] > before[0]);
            assertSelected(host, 0, 3);
            onView(withText(LONG_MENU)).perform(scrollTo()).check(matches(isDisplayed()));
            assertStillLocal(host);
        }
    }

    @Test public void sharedSelectionSurvivesBackgroundAndActivityRecreationInUnifiedResults() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(3)) {
            swipeCard(true);
            assertSelected(host, 1, 3);
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState value = state(activity);
                // This is the same Activity selection path used by a marker. It does not
                // instantiate the Maps SDK or claim to exercise a live marker click.
                assertTrue(value.selectPlace(2));
                synchronizeSelectedPlace(activity);
            });
            assertSelected(host, 2, 3);
            host.moveToState(Lifecycle.State.CREATED);
            host.moveToState(Lifecycle.State.RESUMED);
            assertSelected(host, 2, 3);
            host.recreate();
            assertSelected(host, 2, 3);
            assertStillLocal(host);
        }
    }

    @Test public void singleAndEmptyResultsHaveUnambiguousAccessibleNavigationBoundaries() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(1)) {
            assertSelected(host, 0, 1);
            onView(withContentDescription("이전 식당")).check(matches(not(isEnabled())));
            onView(withContentDescription("다음 식당")).check(matches(not(isEnabled())));
            onView(withTagValue(is((Object) "restaurant-card-position"))).check((view, missing) -> {
                if (missing != null) throw missing;
                assertTrue("The position must be a readable TextView", view instanceof TextView);
                assertFalse("Accessibility must have a meaningful position label",
                        view.getContentDescription() == null && ((TextView) view).getText().length() == 0);
            });
            swipeCard(true); swipeCard(false);
            assertSelected(host, 0, 1);
            assertStillLocal(host);
        }
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(0)) {
            onView(withText("이 범위에서 찾은 식당이 없어요")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withTagValue(is((Object) "restaurant-swipe-deck"))).check(doesNotExist());
            onView(withContentDescription("다음 식당")).check(doesNotExist());
            assertStillLocal(host);
        }
    }

    @Test public void aFreshResponseReturnsToTheFirstCardInsteadOfKeepingAStaleRestaurant() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(3)) {
            swipeCard(true); swipeCard(true);
            assertSelected(host, 2, 3);
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState value = state(activity);
                // Deliver a synthetic provider response through the real response handler;
                // no search method, Retrofit request, location, or account is involved.
                try {
                    Method received = NearbyRestaurantsActivity.NearbyState.class.getDeclaredMethod("received", JsonObject.class);
                    received.setAccessible(true); received.invoke(value, fixture(1));
                } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
            });
            assertSelected(host, 0, 1);
            assertStillLocal(host);
        }
    }

    @Test public void aNarrowCardKeepsLongMenuFactsAndNavigationInsideItsBounds() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(3)) {
            host.onActivity(activity -> {
                View deck = tagged(activity.getWindow().getDecorView(), "restaurant-swipe-deck");
                assertNotNull(deck);
                ViewGroup.LayoutParams params = deck.getLayoutParams();
                // A 320dp screen minus the actual 24dp horizontal page insets. Only the
                // disposable Activity's view is measured narrower; device settings stay intact.
                params.width = DesignUi.dp(activity, 272); deck.setLayoutParams(params);
            });
            onView(withText(LONG_MENU)).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withTagValue(is((Object) "restaurant-swipe-card"))).check((view, missing) -> {
                if (missing != null) throw missing;
                int[] parent = new int[2]; view.getLocationOnScreen(parent);
                assertTrue(view.getWidth() <= DesignUi.dp(view.getContext(), 272));
                for (View child : views(view)) {
                    int[] bounds = new int[2]; child.getLocationOnScreen(bounds);
                    assertTrue("Card content must not overflow the left edge", bounds[0] >= parent[0]);
                    assertTrue("Card content must not overflow the right edge", bounds[0] + child.getWidth() <= parent[0] + view.getWidth());
                    if (child instanceof TextView && !((TextView) child).getText().toString().isEmpty()) {
                        TextView text = (TextView) child;
                        assertNotNull(text.getLayout());
                        for (int line = 0; line < text.getLayout().getLineCount(); line++)
                            assertEquals("Card facts must not be ellipsized", 0, text.getLayout().getEllipsisCount(line));
                    }
                }
            });
            onView(withContentDescription("다음 식당")).perform(scrollTo()).check((view, missing) -> {
                if (missing != null) throw missing;
                assertTrue("Navigation needs a comfortable minimum touch target", view.getHeight() >= DesignUi.dp(view.getContext(), 44));
            });
            assertStillLocal(host);
        }
    }

    private static ActivityScenario<NearbyRestaurantsActivity> show(int count) {
        ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class);
        host.onActivity(activity -> {
            NearbyRestaurantsActivity.NearbyState value = state(activity);
            value.result = NearbyRestaurantsActivity.PlacesResult.parse(fixture(count));
            value.consented = true; value.stage = NearbyRestaurantsActivity.Stage.RESULTS;
            value.revision++; value.emit(); addBanner(activity);
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        if (count > 0) assertUnifiedResults(host);
        return host;
    }

    private static void assertSelected(ActivityScenario<NearbyRestaurantsActivity> host, int index, int count) {
        String expected = (index + 1) + " / " + count;
        onView(withTagValue(is((Object) "restaurant-card-position"))).perform(new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isAssignableFrom(TextView.class); }
            @Override public String getDescription() { return "wait for the selected restaurant card and counter"; }
            @Override public void perform(UiController controller, View view) {
                long deadline = SystemClock.uptimeMillis() + 1500;
                while (!expected.contentEquals(((TextView) view).getText()) && SystemClock.uptimeMillis() < deadline)
                    controller.loopMainThreadForAtLeast(20);
                assertEquals(expected, ((TextView) view).getText().toString());
            }
        }).check(matches(withText(expected)));
        host.onActivity(activity -> {
            NearbyRestaurantsActivity.NearbyState value = state(activity);
            assertEquals(count, value.result.places.size()); assertNotNull(value.selected);
            assertSame("One selection source must drive the shared map and card", value.result.places.get(index), value.selected);
            View root = activity.getWindow().getDecorView();
            assertEquals("Only the current restaurant card may be attached", 1, views(root).stream()
                    .filter(view -> "restaurant-swipe-card".equals(view.getTag())).count());
            View card = tagged(root, "restaurant-swipe-card");
            assertNotNull(card);
            assertTrue("The current card must contain the selected restaurant title", views(card).stream()
                    .anyMatch(view -> view instanceof TextView && NAMES[index].contentEquals(((TextView) view).getText())));
        });
        assertUnifiedResults(host);
    }

    private static void assertUnifiedResults(ActivityScenario<NearbyRestaurantsActivity> host) {
        onView(allOf(withText("지도"), isClickable())).check(doesNotExist());
        onView(allOf(withText("카드"), isClickable())).check(doesNotExist());
        host.onActivity(activity -> {
            View root = activity.getWindow().getDecorView();
            List<View> attached = views(root);
            assertEquals("There must be one shared map section", 1, attached.stream()
                    .filter(view -> "restaurant-map-section".equals(view.getTag())).count());
            assertEquals("There must be one shared swipe deck", 1, attached.stream()
                    .filter(view -> "restaurant-swipe-deck".equals(view.getTag())).count());
            View mapSection = tagged(root, "restaurant-map-section");
            View deck = tagged(root, "restaurant-swipe-deck");
            assertNotNull(mapSection); assertNotNull(deck);
            assertEquals(View.VISIBLE, mapSection.getVisibility());
            assertEquals(View.VISIBLE, ((View) deck.getParent()).getVisibility());
            assertSame("Map and cards must belong to the same results page",
                    mapSection.getParent(), deck.getParent().getParent());
            ViewGroup page = (ViewGroup) mapSection.getParent();
            assertTrue("The shared map section must appear above the card section",
                    page.indexOfChild(mapSection) < page.indexOfChild((View) deck.getParent()));
        });
    }

    private static void swipeCard(boolean next) {
        onView(withTagValue(is((Object) "restaurant-card-position"))).perform(scrollTo());
        onView(withTagValue(is((Object) "restaurant-swipe-card"))).perform(measuredSwipe(next, false));
    }

    private static ViewAction measuredSwipe(boolean next, boolean vertical) {
        return measuredSwipe(next, vertical, false);
    }

    private static ViewAction measuredSwipe(boolean next, boolean vertical, boolean crossCard) {
        return new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isDisplayed(); }
            @Override public String getDescription() { return vertical ? "drag vertically through visible synthetic card details" : "swipe through the physically visible restaurant card area"; }
            @Override public void perform(UiController controller, View view) {
                Rect area = new Rect(); assertTrue(view.getGlobalVisibleRect(area));
                Rect window = new Rect(); view.getWindowVisibleDisplayFrame(window); assertTrue(area.intersect(window));
                ScrollView scroll = firstScroll(view.getRootView());
                for (View child : views(view.getRootView())) if (child instanceof TextView && child.isShown()) {
                    String label = ((TextView) child).getText().toString(); int[] point = new int[2]; child.getLocationOnScreen(point);
                    if (BANNER.equals(label)) area.top = Math.max(area.top, point[1] + child.getHeight());
                    if ("Google Maps".equals(label) && child.getParent() == scroll.getParent()) area.bottom = Math.min(area.bottom, point[1]);
                }
                area.inset(DesignUi.dp(view.getContext(), 5), DesignUi.dp(view.getContext(), 5));
                assertTrue("The gesture must have a physical, unobscured target / target=" + screenBounds(view)
                                + ", gestureArea=" + area + ", viewport=" + contentViewport(view)
                                + ", window=" + window + ", scrollY=" + scroll.getScrollY(),
                        area.width() > 40 && area.height() > 10);
                float fromX = vertical ? area.exactCenterX() : area.left + area.width() * (next ? .82f : .18f);
                Rect destination = area;
                if (crossCard) {
                    View card = tagged(view.getRootView(), "restaurant-swipe-card"); assertNotNull(card);
                    destination = screenBounds(card);
                    assertTrue(destination.intersect(contentViewport(view)));
                    destination.inset(DesignUi.dp(view.getContext(), 5), 0);
                }
                // A half-width source action is narrower than the deck's swipe threshold.
                // Start on the real control and continue across the card, as a user would.
                float toX = vertical ? fromX : destination.left + destination.width() * (next ? .18f : .82f);
                if (crossCard) assertTrue("The physical gesture must cross the existing deck threshold",
                        Math.abs(fromX - toX) > DesignUi.dp(view.getContext(), 96));
                float fromY = vertical ? area.top + area.height() * .80f : area.exactCenterY();
                float toY = vertical ? area.top + area.height() * .25f : fromY;
                new GeneralSwipeAction(Swipe.SLOW, ignored -> new float[]{fromX, fromY}, ignored -> new float[]{toX, toY}, Press.FINGER).perform(controller, view);
                controller.loopMainThreadForAtLeast(400);
            }
        };
    }

    private static ViewAction revealPhysicalTarget() {
        return new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isAssignableFrom(View.class); }
            @Override public String getDescription() { return "move the complete restaurant control above the fixed footer using measured vertical drags"; }
            @Override public void perform(UiController controller, View view) {
                ScrollView scroll = firstScroll(view.getRootView());
                String geometry = "not measured";
                for (int attempt = 0; attempt < 12; attempt++) {
                    Rect viewport = contentViewport(view);
                    Rect target = screenBounds(view);
                    geometry = "target=" + target + ", viewport=" + viewport + ", scrollY=" + scroll.getScrollY();
                    assertTrue("A control must fit completely within the physical content viewport / " + geometry,
                            target.width() <= viewport.width() && target.height() <= viewport.height());
                    if (view.isShown() && viewport.contains(target)) {
                        controller.loopMainThreadForAtLeast(300);
                        if (target.equals(screenBounds(view)) && contentViewport(view).contains(screenBounds(view))) return;
                        continue;
                    }
                    float delta = target.centerY() - viewport.centerY();
                    float distance = Math.max(48, Math.min(Math.abs(delta), viewport.height() * .35f));
                    float direction = delta >= 0 ? 1 : -1;
                    float x = viewport.exactCenterX();
                    float start = viewport.exactCenterY() + direction * distance / 2;
                    float end = viewport.exactCenterY() - direction * distance / 2;
                    new GeneralSwipeAction(Swipe.SLOW, ignored -> new float[]{x, start},
                            ignored -> new float[]{x, end}, Press.FINGER).perform(controller, scroll);
                    controller.loopMainThreadForAtLeast(100);
                }
                throw new AssertionError("Restaurant control did not become fully unobscured after physical scroll gestures / " + geometry);
            }
        };
    }

    private static Rect contentViewport(View target) {
        ScrollView scroll = firstScroll(target.getRootView());
        Rect viewport = screenBounds(scroll);
        Rect window = new Rect(); target.getWindowVisibleDisplayFrame(window);
        assertTrue("The scrolling content must intersect the visible window / scroll=" + viewport + ", window=" + window,
                viewport.intersect(window));
        for (View view : views(target.getRootView())) if (view instanceof TextView && view.isShown()) {
            String label = ((TextView) view).getText().toString();
            Rect bounds = screenBounds(view);
            if (BANNER.equals(label)) viewport.top = Math.max(viewport.top, bounds.bottom);
            else if ("Google Maps".equals(label) && view.getParent() == scroll.getParent())
                viewport.bottom = Math.min(viewport.bottom, bounds.top);
        }
        viewport.inset(DesignUi.dp(target.getContext(), 8), DesignUi.dp(target.getContext(), 8));
        return viewport;
    }

    private static Rect screenBounds(View view) {
        int[] position = new int[2]; view.getLocationOnScreen(position);
        return new Rect(position[0], position[1], position[0] + view.getWidth(), position[1] + view.getHeight());
    }

    private static void synchronizeSelectedPlace(NearbyRestaurantsActivity activity) {
        try {
            Method method = NearbyRestaurantsActivity.class.getDeclaredMethod("renderSelectedPlace");
            method.setAccessible(true); method.invoke(activity);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    private static JsonObject fixture(int count) {
        JsonObject result = new JsonObject(); result.addProperty("ranking", "PERSONALIZED_MENU_REFERENCE");
        result.addProperty("attribution", "Google Maps"); result.addProperty("provider", "SWIPE_LAYOUT_FIXTURE_ONLY");
        JsonArray places = new JsonArray();
        for (int index = 0; index < count; index++) {
            JsonObject place = new JsonObject(); place.addProperty("placeId", "fixture-card-" + index);
            place.addProperty("name", NAMES[index]); place.addProperty("address", "실제 위치가 아닌 검증용 주소 · 화면 가독성 확인");
            place.addProperty("distanceMeters", index == 0 ? 900 : index == 1 ? 80 : 450);
            place.addProperty("recommendationTier", "VERIFIED_MENU_MATCH"); place.addProperty("menuAvailability", "AVAILABLE");
            place.addProperty("menuGuide", "합성 메뉴 정보이며 실제 판매 메뉴나 영양 정보가 아닙니다.");
            JsonArray reasons = new JsonArray(); reasons.add("검증용 추천 이유: 입력한 기록을 참고하는 카드의 동작만 확인합니다.");
            reasons.add("메뉴와 식당은 합성 데이터이며 실제 위치·판매·건강 판단에 사용하지 않습니다.");
            place.add("recommendationReasons", reasons); place.add("photos", new JsonArray()); place.add("attributions", new JsonArray());
            JsonObject menu = new JsonObject(); menu.addProperty("name", LONG_MENU); menu.addProperty("portion", "검증용 1회 분량 · 실제 판매 정보 아님");
            menu.addProperty("nutritionStatus", "SOURCE_REPORTED"); menu.addProperty("sourceUrl", "https://menu.example.invalid/swipe-fixture");
            menu.addProperty("checkedAt", LocalDate.now().toString()); menu.addProperty("expiresAt", LocalDate.now().plusDays(30).toString());
            menu.addProperty("calories", 570); menu.addProperty("carbohydrate", 70); menu.addProperty("protein", 35); menu.addProperty("fat", 16.7);
            menu.add("reasons", new JsonArray()); JsonArray menus = new JsonArray(); menus.add(menu); place.add("recommendedMenus", menus); places.add(place);
        }
        result.add("restaurants", places); return result;
    }

    private static NearbyRestaurantsActivity.NearbyState state(NearbyRestaurantsActivity activity) {
        return new ViewModelProvider(activity).get(NearbyRestaurantsActivity.NearbyState.class);
    }

    private static void assertStillLocal(ActivityScenario<NearbyRestaurantsActivity> host) {
        host.onActivity(activity -> {
            NearbyRestaurantsActivity.NearbyState value = state(activity);
            assertNull(value.request); assertTrue(Double.isNaN(value.latitude)); assertTrue(Double.isNaN(value.longitude));
            for (View view : views(activity.getWindow().getDecorView())) assertFalse(view instanceof MapView);
            assertEquals(PackageManager.PERMISSION_DENIED, activity.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION));
            assertEquals(PackageManager.PERMISSION_DENIED, activity.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION));
        });
    }

    private static View tagged(View root, String tag) {
        for (View view : views(root)) if (tag.equals(view.getTag())) return view;
        return null;
    }

    private static List<View> views(View root) {
        List<View> result = new ArrayList<>(); ArrayDeque<View> pending = new ArrayDeque<>(); pending.add(root);
        while (!pending.isEmpty()) {
            View view = pending.removeFirst(); result.add(view);
            if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++) pending.add(((ViewGroup) view).getChildAt(index));
        }
        return result;
    }

    private static ScrollView firstScroll(View root) {
        for (View view : views(root)) if (view instanceof ScrollView) return (ScrollView) view;
        throw new AssertionError("The card details require a content ScrollView");
    }

    private static void addBanner(NearbyRestaurantsActivity activity) {
        ScrollView scroll = firstScroll(activity.getWindow().getDecorView()); FrameLayout root = (FrameLayout) scroll.getParent();
        TextView label = DesignUi.text(activity, BANNER, 12, DesignUi.INK, true); label.setGravity(Gravity.CENTER);
        label.setBackgroundColor(DesignUi.PEACH); ViewCompat.setAccessibilityHeading(label, true);
        root.addView(label, new FrameLayout.LayoutParams(-1, DesignUi.dp(activity, 44), Gravity.TOP));
        scroll.setPadding(scroll.getPaddingLeft(), DesignUi.dp(activity, 48), scroll.getPaddingRight(), scroll.getPaddingBottom()); scroll.setClipToPadding(true);
    }

    private static void capture(ActivityScenario<NearbyRestaurantsActivity> host, String filename) throws Exception {
        if (!"true".equalsIgnoreCase(InstrumentationRegistry.getArguments().getString("capture", "false"))) return;
        onView(withTagValue(is((Object) "restaurant-card-position"))).perform(scrollTo());
        onView(isRoot()).perform(new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isRoot(); }
            @Override public String getDescription() { return "settle the explicitly labeled synthetic swipe-card capture"; }
            @Override public void perform(UiController controller, View view) { controller.loopMainThreadForAtLeast(500); }
        });
        onView(withText(BANNER)).check(matches(isDisplayed()));
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File directory = context.getExternalFilesDir("verification"); assertNotNull(directory); assertTrue(directory.isDirectory() || directory.mkdirs());
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot(); assertNotNull(bitmap);
        try (FileOutputStream output = new FileOutputStream(new File(directory, filename))) { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)); }
        finally { bitmap.recycle(); }
    }
}
