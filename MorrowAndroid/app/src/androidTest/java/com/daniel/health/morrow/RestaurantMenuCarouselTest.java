package com.daniel.health.morrow;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Rect;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.ScrollView;
import android.widget.TextView;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.espresso.UiController;
import androidx.test.espresso.ViewAction;
import androidx.test.espresso.action.GeneralSwipeAction;
import androidx.test.espresso.action.Press;
import androidx.test.espresso.action.Swipe;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.data.NearbyLocationConsent;
import com.daniel.health.morrow.ui.DesignUi;
import com.daniel.health.morrow.ui.SwipeCardDeck;
import com.google.android.gms.maps.MapView;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.lang.reflect.Method;
import java.time.LocalDate;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import org.hamcrest.Matcher;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.junit.Assert.*;

/** Synthetic, memory-only menu navigation; no account, HTTP, GPS, Maps or external app use. */
@RunWith(AndroidJUnit4.class)
public final class RestaurantMenuCarouselTest {
    private Context context;

    @Before public void requireIsolatedApp() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION));
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION));
        clearTestConsent();
    }

    @After public void clearTestConsent() {
        if (context != null) assertTrue(context.getSharedPreferences(NearbyLocationConsent.PREFERENCES,
                Context.MODE_PRIVATE).edit().clear().commit());
    }

    @Test public void arrowsAndSwipesShowOneMenuWithoutChangingTheRestaurant() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(3)) {
            assertMenu(host, 0, 0, 3);
            onView(withTagValue(is((Object) "menu-previous"))).check(matches(not(isEnabled())));
            menuArrow(true); assertMenu(host, 0, 1, 3);
            swipeMenu(true, false); assertMenu(host, 0, 2, 3);
            onView(withTagValue(is((Object) "menu-next"))).check(matches(not(isEnabled())));
            swipeMenu(true, false); assertMenu(host, 0, 2, 3);
            swipeMenu(false, false); assertMenu(host, 0, 1, 3);
            menuArrow(false); assertMenu(host, 0, 0, 3);
            swipeMenu(false, false); assertMenu(host, 0, 0, 3);
            assertLocal(host);
        }
    }

    @Test public void verticalGesturesOnAMenuKeepNormalPageScrolling() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(3)) {
            onView(withTagValue(is((Object) "menu-card-position"))).perform(scrollTo());
            int[] before = {0}, after = {0};
            host.onActivity(activity -> before[0] = firstScroll(activity.getWindow().getDecorView()).getScrollY());
            swipeMenu(true, true);
            host.onActivity(activity -> after[0] = firstScroll(activity.getWindow().getDecorView()).getScrollY());
            assertTrue("A vertical menu drag must scroll the page instead of moving either deck", after[0] > before[0]);
            assertMenu(host, 0, 0, 3);
            assertLocal(host);
        }
    }

    @Test public void eachRestaurantRemembersItsMenuAcrossReturnAndRecreation() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(3)) {
            menuArrow(true); menuArrow(true); assertMenu(host, 0, 2, 3);
            restaurantArrow(true); assertMenu(host, 1, 0, 3);
            menuArrow(true); assertMenu(host, 1, 1, 3);
            restaurantArrow(false); assertMenu(host, 0, 2, 3);
            host.recreate(); assertMenu(host, 0, 2, 3);
            restaurantArrow(true); assertMenu(host, 1, 1, 3);
            assertLocal(host);
        }
    }

    @Test public void annotationUpdatesDoNotRecreateTheCurrentMenuOrSourceFooter() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(3)) {
            menuArrow(true);
            host.onActivity(activity -> {
                View root = activity.getWindow().getDecorView();
                View selected = root.findViewWithTag("menu-swipe-card");
                View footer = root.findViewWithTag("restaurant-menu-sources-footer");
                assertNotNull(selected); assertNotNull(footer);
                state(activity).emitAi();
                assertSame(selected, root.findViewWithTag("menu-swipe-card"));
                assertSame(footer, root.findViewWithTag("restaurant-menu-sources-footer"));
            });
            assertMenu(host, 0, 1, 3);
            assertLocal(host);
        }
    }

    @Test public void newResultsAndAccountScopeResetPreviouslySelectedMenus() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(3)) {
            menuArrow(true); menuArrow(true); assertMenu(host, 0, 2, 3);
            host.onActivity(activity -> receive(state(activity), fixture(3)));
            assertMenu(host, 0, 0, 3);
            menuArrow(true); assertMenu(host, 0, 1, 3);
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState value = state(activity);
                value.attachAccount(901);
                assertTrue(value.attachAccount(902));
                receive(value, fixture(3));
            });
            assertMenu(host, 0, 0, 3);
            assertLocal(host);
        }
    }

    @Test public void emptyAndSingleMenusDoNotExposeUnnecessaryNavigation() {
        for (int count : new int[]{0, 1}) {
            try (ActivityScenario<NearbyRestaurantsActivity> host = show(count)) {
                host.onActivity(activity -> {
                    View root = activity.getWindow().getDecorView();
                    View deck = root.findViewWithTag("menu-swipe-deck");
                    if (count == 0) assertNull(deck);
                    else {
                        assertNotNull(deck);
                        assertEquals(1, ((SwipeCardDeck) deck).count());
                        assertNotNull(root.findViewWithTag("menu-swipe-card"));
                    }
                    for (String tag : new String[]{"menu-previous", "menu-next", "menu-card-position"}) {
                        View control = root.findViewWithTag(tag);
                        assertTrue("A single/empty menu needs no carousel navigation: " + tag,
                                control == null || control.getVisibility() != View.VISIBLE);
                    }
                });
                if (count == 1) { swipeMenu(true, false); assertMenu(host, 0, 0, 1); }
                assertLocal(host);
            }
        }
    }

    @Test public void menuAccessibilityActionsStayInsideTheMenuDeck() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(3)) {
            host.onActivity(activity -> {
                SwipeCardDeck deck = activity.getWindow().getDecorView().findViewWithTag("menu-swipe-deck");
                AccessibilityNodeInfo info = AccessibilityNodeInfo.obtain();
                try {
                    deck.onInitializeAccessibilityNodeInfo(info);
                    assertTrue(info.isScrollable());
                    assertEquals("메뉴 1 / 3", info.getContentDescription().toString());
                    assertTrue(deck.performAccessibilityAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD, null));
                } finally { info.recycle(); }
            });
            waitForMenuPosition("2 / 3"); assertMenu(host, 0, 1, 3);
            assertLocal(host);
        }
    }

    @Test public void narrowMenuKeepsNavigationAndSingleSourceFooterInsideTheRestaurant() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(3)) {
            host.onActivity(activity -> {
                View root = activity.getWindow().getDecorView();
                View deck = root.findViewWithTag("restaurant-swipe-deck");
                ViewGroup.LayoutParams params = deck.getLayoutParams();
                params.width = DesignUi.dp(activity, 272); deck.setLayoutParams(params);
            });
            onView(withTagValue(is((Object) "menu-card-position"))).perform(scrollTo());
            host.onActivity(activity -> {
                View root = activity.getWindow().getDecorView();
                View card = root.findViewWithTag("restaurant-swipe-card");
                int[] bounds = new int[2]; card.getLocationOnScreen(bounds);
                for (String tag : new String[]{"menu-previous", "menu-next", "menu-card-position"}) {
                    View view = root.findViewWithTag(tag); assertNotNull(view);
                    int[] position = new int[2]; view.getLocationOnScreen(position);
                    assertTrue(position[0] >= bounds[0]);
                    assertTrue(position[0] + view.getWidth() <= bounds[0] + card.getWidth());
                    if (!"menu-card-position".equals(tag)) assertTrue(view.getHeight() >= DesignUi.dp(activity, 44));
                }
                View footer = root.findViewWithTag("restaurant-menu-sources-footer");
                assertEquals(1, count(root, "restaurant-menu-sources-footer"));
                assertEquals(1, count(root, "restaurant-menu-source-menu"));
                assertEquals(1, count(root, "restaurant-menu-source-nutrition"));
                assertSame(footer, ((ViewGroup) card).getChildAt(((ViewGroup) card).getChildCount() - 1));
            });
            menuArrow(true); assertMenu(host, 0, 1, 3);
            assertLocal(host);
        }
    }

    private static ActivityScenario<NearbyRestaurantsActivity> show(int menuCount) {
        ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class);
        host.onActivity(activity -> {
            NearbyRestaurantsActivity.NearbyState value = state(activity);
            value.consented = true; value.initialSearchPending = false;
            value.stage = NearbyRestaurantsActivity.Stage.RESULTS;
            value.result = NearbyRestaurantsActivity.PlacesResult.parse(fixture(menuCount));
            value.selected = value.result.places.get(0); value.revision++; value.emit();
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        return host;
    }

    private static JsonObject fixture(int menuCount) {
        JsonObject response = new JsonObject();
        response.addProperty("ranking", "PERSONALIZED_MENU_REFERENCE");
        response.addProperty("provider", "MENU_CAROUSEL_LAYOUT_FIXTURE_ONLY");
        response.addProperty("attribution", "Google Maps");
        JsonArray restaurants = new JsonArray();
        for (int restaurant = 0; restaurant < 2; restaurant++) {
            JsonObject place = new JsonObject();
            place.addProperty("placeId", "fixture-carousel-" + restaurant);
            place.addProperty("name", "검증용 식당 " + (restaurant + 1) + " · 실제 추천 아님");
            place.addProperty("address", "실제 위치가 아닌 메뉴 탐색 검증 주소");
            place.addProperty("distanceMeters", 100 + restaurant * 100);
            place.addProperty("menuAvailability", menuCount == 0 ? "UNAVAILABLE" : "AVAILABLE");
            JsonArray menus = new JsonArray();
            for (int menuIndex = 0; menuIndex < menuCount; menuIndex++) {
                JsonObject menu = new JsonObject();
                menu.addProperty("menuId", "fixture-menu-" + restaurant + "-" + menuIndex);
                menu.addProperty("name", menuName(restaurant, menuIndex));
                menu.addProperty("portion", "화면 검증용 1인분 · 실제 판매 정보 아님");
                menu.addProperty("nutritionStatus", "PARTIAL");
                menu.addProperty("calories", 400 + menuIndex * 25);
                menu.addProperty("protein", 20 + menuIndex * 5);
                menu.addProperty("sourceUrl", "https://menu.example.invalid/carousel");
                menu.addProperty("nutritionSourceUrl", "https://nutrition.example.invalid/carousel");
                menu.addProperty("checkedAt", LocalDate.now().toString());
                menu.addProperty("expiresAt", LocalDate.now().plusDays(30).toString());
                // Additional rows make vertical scrolling measurable without inventing nutrition.
                JsonArray reasons = new JsonArray();
                reasons.add("검증용 메뉴 설명이며 실제 건강 조언이나 판매 메뉴가 아닙니다.");
                reasons.add("분량·영양 수치와 메뉴 선택이 페이지 전환 뒤에도 연결되는지 확인합니다.");
                menu.add("reasons", reasons); menus.add(menu);
            }
            place.add("recommendedMenus", menus); restaurants.add(place);
        }
        response.add("restaurants", restaurants); return response;
    }

    private static String menuName(int restaurant, int menu) {
        return "검증용 메뉴 " + (restaurant + 1) + "-" + (menu + 1) + " · 실제 추천 아님";
    }

    private static void assertMenu(ActivityScenario<NearbyRestaurantsActivity> host, int restaurant, int menu, int total) {
        if (total > 1) waitForMenuPosition((menu + 1) + " / " + total);
        host.onActivity(activity -> {
            View root = activity.getWindow().getDecorView();
            NearbyRestaurantsActivity.NearbyState value = state(activity);
            assertEquals(restaurant, value.selectedIndex());
            assertEquals((restaurant + 1) + " / 2", ((TextView) root.findViewWithTag("restaurant-card-position")).getText().toString());
            SwipeCardDeck deck = root.findViewWithTag("menu-swipe-deck");
            assertNotNull(deck); assertEquals(menu, deck.selectedIndex()); assertEquals(total, deck.count());
            assertEquals(1, count(root, "restaurant-swipe-card"));
            assertEquals(1, count(root, "menu-swipe-card"));
            assertEquals(0, count(root, "menu-swipe-card-preview"));
            View selected = root.findViewWithTag("menu-swipe-card");
            assertTrue(views(selected).stream().anyMatch(view -> view instanceof TextView
                    && menuName(restaurant, menu).contentEquals(((TextView) view).getText())));
            for (int index = 0; index < total; index++) if (index != menu) {
                final String hidden = menuName(restaurant, index);
                assertFalse("Other menu contents must not remain attached as a vertical list", views(root).stream()
                        .anyMatch(view -> view instanceof TextView && hidden.contentEquals(((TextView) view).getText())));
            }
        });
    }

    private static void menuArrow(boolean next) {
        onView(withTagValue(is((Object) (next ? "menu-next" : "menu-previous")))).perform(scrollTo(), revealTarget(), click());
        settle();
    }

    private static void restaurantArrow(boolean next) {
        onView(withContentDescription(next ? "다음 식당" : "이전 식당")).perform(scrollTo(), revealTarget(), click());
        settle();
    }

    private static void waitForMenuPosition(String expected) {
        onView(withTagValue(is((Object) "menu-card-position"))).perform(new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isAssignableFrom(TextView.class); }
            @Override public String getDescription() { return "wait for the selected menu counter"; }
            @Override public void perform(UiController controller, View view) {
                long deadline = SystemClock.uptimeMillis() + 1800;
                while (!expected.contentEquals(((TextView) view).getText()) && SystemClock.uptimeMillis() < deadline)
                    controller.loopMainThreadForAtLeast(20);
                assertEquals(expected, ((TextView) view).getText().toString());
                controller.loopMainThreadForAtLeast(30);
            }
        });
    }

    private static void swipeMenu(boolean next, boolean vertical) {
        if (!vertical) {
            onView(withTagValue(is((Object) "menu-swipe-deck"))).perform(new ViewAction() {
                @Override public Matcher<View> getConstraints() { return isAssignableFrom(View.class); }
                @Override public String getDescription() { return "reveal the nested menu deck for a physical gesture"; }
                @Override public void perform(UiController controller, View view) {
                    ScrollView scroll = firstScroll(view.getRootView());
                    int[] target = new int[2], parent = new int[2]; view.getLocationOnScreen(target); scroll.getLocationOnScreen(parent);
                    scroll.scrollBy(0, target[1] - parent[1] - DesignUi.dp(view.getContext(), 32));
                    controller.loopMainThreadForAtLeast(100);
                }
            });
        }
        onView(withTagValue(is((Object) "menu-swipe-card"))).perform(new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isDisplayed(); }
            @Override public String getDescription() { return vertical ? "drag the visible menu vertically" : "swipe the visible menu horizontally"; }
            @Override public void perform(UiController controller, View view) {
                Rect area = new Rect(); assertTrue(view.getGlobalVisibleRect(area));
                assertTrue(area.intersect(viewport(view)));
                area.inset(DesignUi.dp(view.getContext(), 8), DesignUi.dp(view.getContext(), 8));
                assertTrue(area.width() > DesignUi.dp(view.getContext(), 120));
                assertTrue(area.height() > DesignUi.dp(view.getContext(), 30));
                float fromX = vertical ? area.exactCenterX() : area.left + area.width() * (next ? .85f : .15f);
                float toX = vertical ? fromX : area.left + area.width() * (next ? .15f : .85f);
                float fromY = vertical ? area.top + area.height() * .85f : area.exactCenterY();
                float toY = vertical ? area.top + area.height() * .15f : fromY;
                new GeneralSwipeAction(Swipe.SLOW, ignored -> new float[]{fromX, fromY},
                        ignored -> new float[]{toX, toY}, Press.FINGER).perform(controller, view);
                controller.loopMainThreadForAtLeast(400);
            }
        });
    }

    private static ViewAction revealTarget() {
        return new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isAssignableFrom(View.class); }
            @Override public String getDescription() { return "reveal the entire navigation action above the fixed footer"; }
            @Override public void perform(UiController controller, View view) {
                ScrollView scroll = firstScroll(view.getRootView());
                int[] point = new int[2]; view.getLocationOnScreen(point);
                Rect area = viewport(view);
                if (point[1] < area.top || point[1] + view.getHeight() > area.bottom)
                    scroll.scrollBy(0, point[1] + view.getHeight() / 2 - area.centerY());
                controller.loopMainThreadForAtLeast(100);
            }
        };
    }

    private static Rect viewport(View view) {
        ScrollView scroll = firstScroll(view.getRootView());
        Rect area = new Rect(); assertTrue(scroll.getGlobalVisibleRect(area));
        for (View child : views(view.getRootView())) if (child instanceof TextView
                && "Google Maps".contentEquals(((TextView) child).getText()) && child.getParent() == scroll.getParent()) {
            int[] point = new int[2]; child.getLocationOnScreen(point); area.bottom = Math.min(area.bottom, point[1]);
        }
        return area;
    }

    private static void settle() {
        onView(isRoot()).perform(new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isRoot(); }
            @Override public String getDescription() { return "settle menu and restaurant deck animations"; }
            @Override public void perform(UiController controller, View view) { controller.loopMainThreadForAtLeast(400); }
        });
    }

    private static void receive(NearbyRestaurantsActivity.NearbyState value, JsonObject response) {
        try {
            Method method = NearbyRestaurantsActivity.NearbyState.class.getDeclaredMethod("received", JsonObject.class);
            method.setAccessible(true); method.invoke(value, response);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    private static NearbyRestaurantsActivity.NearbyState state(NearbyRestaurantsActivity activity) {
        return new ViewModelProvider(activity).get(NearbyRestaurantsActivity.NearbyState.class);
    }

    private static void assertLocal(ActivityScenario<NearbyRestaurantsActivity> host) {
        host.onActivity(activity -> {
            NearbyRestaurantsActivity.NearbyState value = state(activity);
            assertNull(value.request); assertNull(value.aiRequest);
            assertTrue(Double.isNaN(value.latitude)); assertTrue(Double.isNaN(value.longitude));
            for (View view : views(activity.getWindow().getDecorView())) assertFalse(view instanceof MapView);
            assertEquals(PackageManager.PERMISSION_DENIED, activity.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION));
            assertEquals(PackageManager.PERMISSION_DENIED, activity.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION));
        });
    }

    private static int count(View root, String tag) {
        return (int) views(root).stream().filter(view -> tag.equals(view.getTag())).count();
    }

    private static ScrollView firstScroll(View root) {
        for (View view : views(root)) if (view instanceof ScrollView) return (ScrollView) view;
        throw new AssertionError("Expected one scrolling result page");
    }

    private static List<View> views(View root) {
        List<View> result = new ArrayList<>(); ArrayDeque<View> queue = new ArrayDeque<>(); queue.add(root);
        while (!queue.isEmpty()) {
            View view = queue.removeFirst(); result.add(view);
            if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++)
                queue.add(((ViewGroup) view).getChildAt(index));
        }
        return result;
    }
}
