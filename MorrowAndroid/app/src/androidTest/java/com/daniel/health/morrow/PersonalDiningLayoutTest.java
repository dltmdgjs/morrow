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
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import java.io.File;
import java.io.FileOutputStream;
import java.time.LocalDate;
import java.util.ArrayDeque;
import org.hamcrest.Matcher;
import org.junit.Before;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.action.ViewActions.swipeDown;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.*;
import static org.junit.Assert.*;

/**
 * Explicitly labeled rendering fixtures, not connected journeys or actual recommendations.
 * No signup, HTTP request, location consent action, map creation, or external browser launch.
 */
@RunWith(AndroidJUnit4.class)
public final class PersonalDiningLayoutTest {
    private static final String BANNER = "레이아웃 테스트 · 실제 추천 아님";
    private static final String COMPLETE_MENU = "검증용 메뉴 A · 이름이 길어도 정보를 생략하지 않는 화면 예시";
    private static final String PARTIAL_MENU = "검증용 메뉴 B · 일부 영양 정보만 있는 예시";
    private static final String UNKNOWN_MENU = "검증용 메뉴 C · 영양 정보 없음";
    private final LocalDate today = LocalDate.now();
    private Context consentContext;

    @Before public void requireIsolatedPackageAndNoLocationPermission() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("Rendering fixtures may only use the disposable e2e application",
                "com.daniel.health.morrow.e2e", context.getPackageName());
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

    @Test public void missingFoodAndMenusAreNotPresentedAsZeroIntakeOrInventedNutrition() throws Exception {
        JsonObject data = fixture(false);
        JsonObject restaurant = restaurant("fixture-empty", "검증용 식당 · 확인된 메뉴 없음", 120);
        restaurant.addProperty("menuAvailability", "UNAVAILABLE");
        restaurant.addProperty("menuGuide", "화면 검증용 안내: 확인된 메뉴 정보가 없어 메뉴명과 영양값을 만들지 않습니다.");
        data.getAsJsonArray("restaurants").add(restaurant);
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(data)) {
            onView(withText(BANNER)).check(matches(isDisplayed()));
            assertReadable(withText("내 기록 기준"));
            assertReadable(withText("오늘 식사 기록 없음"));
            assertReadable(withText("주변 식당을 둘러보고 원하는 메뉴를 선택해 보세요."));
            onView(withText("Google Maps")).check(matches(isDisplayed()));
            assertNoShownMatch(withText(startsWith("오늘 기록한 식사 0")));
            assertNoShownMatch(withText(startsWith("기록일 평균 0")));
            assertNoShownMatch(withText("메뉴 출처 보기"));
            assertNoShownMatch(withText("확인된 메뉴 참고"));
            assertNoShownMatch(withText("메뉴별 영양 정보가 확인되지 않았어요."));
            assertNoShownMatch(withText("메뉴 비교"));
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState state = state(activity);
                assertTrue(Double.isNaN(state.result.personalization.today.calories));
                assertTrue(Double.isNaN(state.result.personalization.recent.averageCalories));
                assertTrue(state.result.places.get(0).menus.isEmpty());
                assertEquals("GENERAL_DISCOVERY", state.result.places.get(0).recommendationBasis);
            });
            onView(allOf(withText("추천 기준과 한계"), isClickable())).perform(scrollTo(), click());
            onView(withText(containsString("오늘 운동 기록 없음"))).inRoot(isDialog()).check(matches(isDisplayed()));
            onView(withText(containsString("업종이나 식당 이름만으로 메뉴 영양소를 추정하지 않습니다.")))
                    .inRoot(isDialog()).check(matches(isDisplayed()));
            onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(scrollTo(), click());
            capture(host, "17-personal-dining-empty-fixture.png", null);
            assertStillLocal(host);
        }
    }

    @Test public void officialAndPartialMenuFactsPreserveServerOrderAndRequireExternalConfirmation() throws Exception {
        JsonObject data = fixture(true);
        data.addProperty("ranking", "PERSONALIZED_MENU_REFERENCE");
        JsonObject farther = restaurant("fixture-first", "검증용 식당 A · 서버가 먼저 배치한 항목", 900);
        farther.addProperty("menuAvailability", "AVAILABLE");
        JsonObject complete = menu("menu-a", COMPLETE_MENU, "SOURCE_REPORTED", today);
        complete.addProperty("calories", 570);
        complete.addProperty("carbohydrate", 70);
        complete.addProperty("protein", 35);
        complete.addProperty("fat", 16.7);
        farther.getAsJsonArray("recommendedMenus").add(complete);
        JsonObject nearer = restaurant("fixture-second", "검증용 식당 B · 더 가깝지만 두 번째 항목", 80);
        nearer.addProperty("menuAvailability", "AVAILABLE");
        JsonObject partial = menu("menu-b", PARTIAL_MENU, "PARTIAL", today.minusDays(1));
        partial.addProperty("protein", 18);
        nearer.getAsJsonArray("recommendedMenus").add(partial);
        data.getAsJsonArray("restaurants").add(farther);
        data.getAsJsonArray("restaurants").add(nearer);
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(data)) {
            host.onActivity(activity -> {
                assertEquals("fixture-first", state(activity).result.places.get(0).placeId);
                assertEquals("fixture-second", state(activity).result.places.get(1).placeId);
            });
            assertReadable(withText("반경 1.5km · 확인된 메뉴 참고 순"));
            assertReadable(withText("오늘 기록한 식사 640 kcal · 2건"));
            assertReadable(withText(COMPLETE_MENU));
            assertReadable(withText("열량 570 kcal"));
            assertReadable(withText("탄수화물 70 g · 단백질 35 g · 지방 16.7 g"));
            assertReadable(withText("정보 확인 " + today));
            navigateCard("다음 식당", "2 / 2");
            assertReadable(withText(PARTIAL_MENU));
            assertReadable(withText("일부 영양 정보만 확인"));
            assertReadable(withText("열량 미확인"));
            assertReadable(withText("탄수화물 미확인 · 단백질 18 g · 지방 미확인"));
            assertNoShownMatch(withText("열량 0 kcal"));

            navigateCard("이전 식당", "1 / 2");
            onView(allOf(withText("메뉴 출처 보기"), hasSibling(withText(COMPLETE_MENU))))
                    .perform(scrollTo(), click());
            onView(withText("외부 메뉴 정보 열기")).inRoot(isDialog()).check(matches(isDisplayed()));
            onView(withText(containsString("menu.example.invalid"))).inRoot(isDialog()).check(matches(isDisplayed()));
            // Never follow the fixture URL, even though it is deliberately non-resolving.
            onView(withId(android.R.id.button2)).inRoot(isDialog()).perform(click());
            Matcher<View> details = allOf(withText("추천 기준과 한계"), isClickable());
            swipeBackTo(details);
            onView(details).check(matches(isDisplayed())).perform(click());
            onView(withText(containsString("기록하지 않은 식사는 0 kcal로 계산하지 않습니다.")))
                    .inRoot(isDialog()).check(matches(isDisplayed()));
            onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(scrollTo(), click());
            capture(host, "16-personal-dining-layout-fixture.png", withText(COMPLETE_MENU));
            assertStillLocal(host);
        }
    }

    @Test public void unavailableNutritionRemainsUnknownAndUnsafeOrExpiredMenusAreOmitted() {
        JsonObject data = fixture(false);
        JsonObject restaurant = restaurant("fixture-unknown", "검증용 식당 C · 응답 경계 검증", 100);
        restaurant.addProperty("menuAvailability", "AVAILABLE");
        JsonObject unavailable = menu("menu-c", UNKNOWN_MENU, "UNAVAILABLE", today);
        // Incompatible numbers must remain unknown when the response explicitly says unavailable.
        unavailable.addProperty("calories", 123);
        unavailable.addProperty("carbohydrate", 12);
        unavailable.addProperty("protein", 8);
        unavailable.addProperty("fat", 3);
        restaurant.getAsJsonArray("recommendedMenus").add(unavailable);
        JsonObject unsafe = unavailable.deepCopy();
        unsafe.addProperty("menuId", "unsafe-menu");
        unsafe.addProperty("name", "제외되어야 하는 안전하지 않은 메뉴");
        unsafe.addProperty("sourceUrl", "javascript:layoutFixtureOnly()");
        restaurant.getAsJsonArray("recommendedMenus").add(unsafe);
        JsonObject expired = menu("expired-menu", "제외되어야 하는 만료된 메뉴", "SOURCE_REPORTED", today.minusDays(2));
        expired.addProperty("expiresAt", today.minusDays(1).toString());
        restaurant.getAsJsonArray("recommendedMenus").add(expired);
        data.getAsJsonArray("restaurants").add(restaurant);
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(data)) {
            assertReadable(withText(UNKNOWN_MENU));
            assertReadable(withText("영양 정보 미공개 · 메뉴명 참고"));
            assertNoShownMatch(withText("열량 미확인"));
            assertNoShownMatch(withText("탄수화물 미확인 · 단백질 미확인 · 지방 미확인"));
            assertNoShownMatch(withText("열량 123 kcal"));
            assertNoShownMatch(withText("제외되어야 하는 안전하지 않은 메뉴"));
            assertNoShownMatch(withText("제외되어야 하는 만료된 메뉴"));
            host.onActivity(activity -> {
                assertEquals("Only the safe, unexpired menu may be presented", 1, state(activity).result.places.get(0).menus.size());
                assertEquals("menu-c", state(activity).result.places.get(0).menus.get(0).menuId);
            });
            assertStillLocal(host);
        }
    }

    @Test public void undisclosedPortionAndProteinOnlyMenuHaveSeparateConfirmedNutritionSource() {
        JsonObject data = fixture(false);
        JsonObject restaurant = restaurant("fixture-undisclosed", "검증용 식당 · 분량 미공개", 100);
        restaurant.addProperty("menuAvailability", "AVAILABLE");
        JsonObject partial = menu("menu-undisclosed", "검증용 공식 메뉴 · 단백질만 공개", "PARTIAL", today);
        partial.remove("portion");
        partial.addProperty("portionStatus", "UNKNOWN");
        partial.addProperty("protein", 35);
        partial.addProperty("nutritionSourceUrl", "https://nutrition.example.invalid/official/fixture");
        restaurant.getAsJsonArray("recommendedMenus").add(partial);
        data.getAsJsonArray("restaurants").add(restaurant);
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(data)) {
            assertReadable(withText("검증용 공식 메뉴 · 단백질만 공개"));
            assertReadable(withText("분량 미공개"));
            assertReadable(withText("일부 영양 정보만 확인"));
            assertReadable(withText("열량 미확인"));
            assertReadable(withText("탄수화물 미확인 · 단백질 35 g · 지방 미확인"));
            assertReadable(withText("메뉴 출처 보기"));
            assertReadable(withText("영양 정보 출처 보기"));
            assertNoShownMatch(withText("열량 0 kcal"));
            onView(withText("영양 정보 출처 보기")).perform(scrollTo(), click());
            onView(withText("외부 메뉴 정보 열기")).inRoot(isDialog()).check(matches(isDisplayed()));
            onView(withText(containsString("nutrition.example.invalid"))).inRoot(isDialog()).check(matches(isDisplayed()));
            // Close the confirmation without any provider or external browser request.
            onView(withId(android.R.id.button2)).inRoot(isDialog()).perform(click());
            assertStillLocal(host);
        }
    }

    @Test public void legacyOrIdenticalSourcesDoNotAddAnotherSourceButton() {
        JsonObject data = fixture(false);
        JsonObject restaurant = restaurant("fixture-same-source", "검증용 식당 · 동일 출처", 100);
        restaurant.addProperty("menuAvailability", "AVAILABLE");
        JsonObject partial = menu("menu-same-source", "검증용 메뉴 · 동일 출처", "PARTIAL", today);
        partial.addProperty("nutritionSourceUrl", partial.get("sourceUrl").getAsString());
        partial.addProperty("protein", 35);
        restaurant.getAsJsonArray("recommendedMenus").add(partial);
        data.getAsJsonArray("restaurants").add(restaurant);
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(data)) {
            assertReadable(withText("검증용 메뉴 · 동일 출처"));
            assertReadable(withText("메뉴 출처 보기"));
            assertNoShownMatch(withText("영양 정보 출처 보기"));
            assertStillLocal(host);
        }
    }

    private ActivityScenario<NearbyRestaurantsActivity> show(JsonObject data) {
        ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class);
        host.onActivity(activity -> {
            NearbyRestaurantsActivity.NearbyState state = state(activity);
            state.result = NearbyRestaurantsActivity.PlacesResult.parse(data);
            state.consented = true;
            state.stage = NearbyRestaurantsActivity.Stage.RESULTS;
            // The disposable build has Maps disabled, including on the unified results screen.
            state.revision++;
            state.emit();
            addFixtureBanner(activity);
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        return host;
    }

    private static NearbyRestaurantsActivity.NearbyState state(NearbyRestaurantsActivity activity) {
        return new ViewModelProvider(activity).get(NearbyRestaurantsActivity.NearbyState.class);
    }

    private static void addFixtureBanner(NearbyRestaurantsActivity activity) {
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

    private JsonObject fixture(boolean recorded) {
        JsonObject root = new JsonObject();
        root.addProperty("provider", "LAYOUT_FIXTURE_NOT_A_PROVIDER_RESPONSE");
        root.addProperty("attribution", "Google Maps");
        root.addProperty("ranking", "DISTANCE");
        root.add("restaurants", new JsonArray());
        JsonObject context = new JsonObject();
        context.addProperty("status", "READY");
        context.addProperty("asOfDate", today.toString());
        context.addProperty("dailyCalorieGoal", 2100);
        context.addProperty("goalWeight", 70);
        context.addProperty("proteinComparisonBasis", recorded ? "TODAY_RECORDS" : "NONE");
        context.add("guidance", strings("화면 검증용 수치이며 실제 건강 기록이 아닙니다.", "한 끼 비교 기준은 처방이나 섭취 제한이 아닙니다."));
        context.add("limitations", strings("메뉴와 수치는 레이아웃 검증용 샘플입니다.", "기록되지 않은 식사는 섭취 0으로 판단하지 않습니다."));
        JsonObject current = new JsonObject();
        current.addProperty("foodRecorded", recorded);
        current.addProperty("foodRecordCount", recorded ? 2 : 0);
        current.addProperty("calories", recorded ? 640 : 0);
        current.addProperty("carbohydrate", recorded ? 85 : 0);
        current.addProperty("protein", recorded ? 35 : 0);
        current.addProperty("fat", recorded ? 18 : 0);
        current.addProperty("exerciseRecorded", false);
        current.addProperty("exerciseMinutes", 0);
        context.add("today", current);
        JsonObject recent = new JsonObject();
        recent.addProperty("days", 7);
        recent.addProperty("foodRecordedDays", recorded ? 3 : 0);
        recent.addProperty("averageCaloriesPerRecordedDay", recorded ? 1500 : 0);
        recent.addProperty("averageProteinPerRecordedDay", recorded ? 60 : 0);
        recent.addProperty("exerciseRecordedDays", 0);
        recent.addProperty("exerciseMinutes", 0);
        context.add("recent", recent);
        root.add("personalization", context);
        return root;
    }

    private static JsonObject restaurant(String id, String name, int distance) {
        JsonObject result = new JsonObject();
        result.addProperty("placeId", id);
        result.addProperty("name", name);
        result.addProperty("address", "실제 위치가 아닌 레이아웃 검증 주소");
        result.addProperty("distanceMeters", distance);
        result.addProperty("menuGuide", "화면 검증용 메뉴이며 현재 판매·재고·알레르기 안전성을 보장하지 않습니다.");
        result.add("recommendedMenus", new JsonArray());
        result.add("attributions", new JsonArray());
        return result;
    }

    private static JsonObject menu(String id, String name, String status, LocalDate checked) {
        JsonObject menu = new JsonObject();
        menu.addProperty("menuId", id);
        menu.addProperty("name", name);
        menu.addProperty("portion", "검증용 1인분 · 실제 판매 정보 아님");
        menu.addProperty("nutritionStatus", status);
        menu.addProperty("sourceUrl", "https://menu.example.invalid/fixture/" + id);
        menu.addProperty("checkedAt", checked.toString());
        menu.addProperty("expiresAt", checked.plusDays(30).toString());
        for (String key : new String[]{"calories", "carbohydrate", "protein", "fat"}) menu.add(key, JsonNull.INSTANCE);
        menu.add("reasons", strings("확인된 항목만 표시하는 화면 검증이며 누락된 영양값은 추정하지 않습니다."));
        return menu;
    }

    private static JsonArray strings(String... values) {
        JsonArray array = new JsonArray();
        for (String value : values) array.add(value);
        return array;
    }

    private static void assertReadable(Matcher<View> matcher) {
        onView(matcher).perform(scrollTo()).check(matches(isDisplayed())).check((view, missing) -> {
            if (missing != null) throw missing;
            assertTrue(view instanceof TextView);
            TextView text = (TextView) view;
            assertNotNull("Text must finish layout", text.getLayout());
            for (int line = 0; line < text.getLayout().getLineCount(); line++)
                assertEquals("Source details and long menu names must not be ellipsized", 0, text.getLayout().getEllipsisCount(line));
        });
    }

    private static void navigateCard(String description, String expectedPosition) {
        onView(withContentDescription(description)).perform(revealPhysicalTarget(), click());
        onView(withTagValue(is((Object) "restaurant-card-position"))).perform(new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isAssignableFrom(TextView.class); }
            @Override public String getDescription() { return "wait for the restaurant card transition to finish"; }
            @Override public void perform(UiController controller, View view) {
                long deadline = SystemClock.uptimeMillis() + 1500;
                while (!expectedPosition.contentEquals(((TextView) view).getText()) && SystemClock.uptimeMillis() < deadline)
                    controller.loopMainThreadForAtLeast(20);
                assertEquals(expectedPosition, ((TextView) view).getText().toString());
            }
        }).check(matches(withText(expectedPosition)));
    }

    private static ViewAction revealPhysicalTarget() {
        return new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isAssignableFrom(View.class); }
            @Override public String getDescription() { return "return to the unobscured restaurant navigation button using measured physical scroll gestures"; }
            @Override public void perform(UiController controller, View view) {
                ScrollView scroll = firstScroll(view.getRootView());
                String geometry = "not measured";
                for (int attempt = 0; attempt < 12; attempt++) {
                    Rect viewport = captureViewport(view);
                    Rect target = screenBounds(view);
                    Rect window = new Rect(); view.getWindowVisibleDisplayFrame(window);
                    geometry = "target=" + target + ", viewport=" + viewport + ", window=" + window
                            + ", scrollY=" + scroll.getScrollY() + ", shown=" + view.isShown();
                    assertTrue("The navigation button must fit completely inside the physical viewport / " + geometry,
                            target.width() <= viewport.width() && target.height() <= viewport.height());
                    if (view.isShown() && viewport.contains(target)) {
                        controller.loopMainThreadForAtLeast(300);
                        if (target.equals(screenBounds(view)) && captureViewport(view).contains(screenBounds(view))) return;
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
                throw new AssertionError("Restaurant navigation never became fully visible above the footer and below the fixture banner / " + geometry);
            }
        };
    }

    private static void swipeBackTo(Matcher<View> matcher) {
        // ScrollToAction requests a rectangle while sheet dismissal restores focus to the
        // source button. The summary now follows the card, so determine the actual target
        // direction rather than assuming it is always above the current viewport.
        onView(matcher).perform(revealPhysicalTarget()).check(matches(isDisplayingAtLeast(90)));
    }

    private static void swipeTo(Matcher<View> matcher, ViewAction gesture) {
        for (int swipe = 0; swipe < 8; swipe++) {
            final boolean[] visible = {false};
            onView(matcher).check((view, missing) -> {
                if (missing != null) throw missing;
                visible[0] = isDisplayingAtLeast(90).matches(view);
            });
            if (visible[0]) return;
            onView(isAssignableFrom(ScrollView.class)).perform(gesture);
        }
        onView(matcher).check(matches(isDisplayingAtLeast(90)));
    }

    private static void assertNoShownMatch(Matcher<View> matcher) {
        onView(isRoot()).check((root, missing) -> {
            if (missing != null) throw missing;
            for (View view : views(root))
                assertFalse("Unexpected fixture presentation: " + matcher, view.isShown() && matcher.matches(view));
        });
    }

    private static void assertStillLocal(ActivityScenario<NearbyRestaurantsActivity> host) {
        host.onActivity(activity -> {
            NearbyRestaurantsActivity.NearbyState state = state(activity);
            assertNull("Layout fixtures never start a provider request", state.request);
            assertTrue(Double.isNaN(state.latitude));
            assertTrue(Double.isNaN(state.longitude));
            for (View view : views(activity.getWindow().getDecorView())) assertFalse(view instanceof MapView);
            assertEquals(PackageManager.PERMISSION_DENIED, activity.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION));
            assertEquals(PackageManager.PERMISSION_DENIED, activity.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION));
        });
    }

    private static java.util.List<View> views(View root) {
        java.util.List<View> result = new java.util.ArrayList<>();
        ArrayDeque<View> remaining = new ArrayDeque<>();
        remaining.add(root);
        while (!remaining.isEmpty()) {
            View view = remaining.removeFirst();
            result.add(view);
            if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++)
                remaining.add(((ViewGroup) view).getChildAt(i));
        }
        return result;
    }

    private static ScrollView firstScroll(View root) {
        for (View view : views(root)) if (view instanceof ScrollView) return (ScrollView) view;
        throw new AssertionError("The fixture screen must have a scrolling content view");
    }

    private static void capture(ActivityScenario<NearbyRestaurantsActivity> host, String filename, Matcher<View> focus) throws Exception {
        if (!"true".equalsIgnoreCase(InstrumentationRegistry.getArguments().getString("capture", "false"))) return;
        // Let sheet dismissal finish restoring focus before choosing the evidence viewport.
        settleCapture();
        if (focus == null) host.onActivity(activity -> firstScroll(activity.getWindow().getDecorView()).scrollTo(0, 0));
        else revealCaptureFocus(focus);
        settleCapture();
        if (focus != null) onView(focus).check((view, missing) -> {
            if (missing != null) throw missing;
            assertTrue("The complete menu evidence must fit in the physical content viewport above the fixed footer / " + captureGeometry(view),
                    captureViewport(view).contains(captureBounds(view)));
        });
        onView(withText(BANNER)).check(matches(isDisplayed()));
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File directory = context.getExternalFilesDir("verification");
        assertNotNull(directory);
        assertTrue(directory.isDirectory() || directory.mkdirs());
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        try (FileOutputStream output = new FileOutputStream(new File(directory, filename))) {
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { bitmap.recycle(); }
    }

    private static void settleCapture() {
        onView(isRoot()).perform(new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isRoot(); }
            @Override public String getDescription() { return "settle the explicitly labeled personal dining layout fixture"; }
            @Override public void perform(UiController controller, View view) { controller.loopMainThreadForAtLeast(1000); }
        });
    }

    private static void revealCaptureFocus(Matcher<View> focus) {
        for (int attempt = 0; attempt < 8; attempt++) {
            final boolean[] visible = {false};
            final Rect[] viewport = {null};
            final Rect[] target = {null};
            onView(focus).check((view, missing) -> {
                if (missing != null) throw missing;
                viewport[0] = captureViewport(view);
                target[0] = captureBounds(view);
                assertTrue("The menu must be small enough to fit in one evidence viewport / " + captureGeometry(view),
                        target[0].width() <= viewport[0].width() && target[0].height() <= viewport[0].height());
                visible[0] = view.isShown() && viewport[0].contains(target[0]);
            });
            if (visible[0]) return;
            float delta = target[0].centerY() - viewport[0].centerY();
            float distance = Math.max(48, Math.min(Math.abs(delta), viewport[0].height() * .35f));
            float direction = delta >= 0 ? 1 : -1;
            float x = viewport[0].exactCenterX();
            float startY = viewport[0].exactCenterY() + direction * distance / 2;
            float endY = viewport[0].exactCenterY() - direction * distance / 2;
            // Slow, measured drags avoid FAST swipes flinging past the small menu card
            // and repeatedly alternating between the top and bottom of the long list.
            onView(isAssignableFrom(ScrollView.class)).perform(new GeneralSwipeAction(Swipe.SLOW,
                    ignored -> new float[]{x, startY}, ignored -> new float[]{x, endY}, Press.FINGER));
        }
        onView(focus).check((view, missing) -> {
            if (missing != null) throw missing;
            assertTrue("Menu capture must show the full menu in the physical viewport / " + captureGeometry(view),
                    captureViewport(view).contains(captureBounds(view)));
        });
    }

    private static String captureGeometry(View focus) {
        ScrollView scroll = firstScroll(focus.getRootView());
        Rect window = new Rect();
        focus.getRootView().getWindowVisibleDisplayFrame(window);
        return "menu=" + captureBounds(focus) + ", title=" + screenBounds(focus)
                + ", viewport=" + captureViewport(focus) + ", window=" + window
                + ", scroll=" + screenBounds(scroll) + ", scrollY=" + scroll.getScrollY()
                + ", shown=" + focus.isShown();
    }

    private static Rect captureBounds(View focus) {
        // The menu title's parent contains its portion, facts, source date and source button.
        View menu = focus.getParent() instanceof View ? (View) focus.getParent() : focus;
        return screenBounds(menu);
    }

    private static Rect captureViewport(View focus) {
        View root = focus.getRootView();
        ScrollView scroll = firstScroll(root);
        Rect viewport = screenBounds(scroll);
        Rect window = new Rect();
        root.getWindowVisibleDisplayFrame(window);
        assertTrue("The scrolling screen must intersect its visible window", viewport.intersect(window));
        for (View view : views(root)) if (view instanceof TextView && view.isShown()) {
            String label = ((TextView) view).getText().toString();
            Rect overlay = screenBounds(view);
            if (BANNER.equals(label)) viewport.top = Math.max(viewport.top, overlay.bottom);
            else if ("Google Maps".equals(label) && view.getParent() == scroll.getParent())
                viewport.bottom = Math.min(viewport.bottom, overlay.top);
        }
        int margin = DesignUi.dp(focus.getContext(), 8);
        viewport.inset(margin, margin);
        assertFalse("The fixture content viewport must have a positive area", viewport.isEmpty());
        return viewport;
    }

    private static Rect screenBounds(View view) {
        assertTrue("Capture views must be laid out", view.getWidth() > 0 && view.getHeight() > 0);
        int[] position = new int[2];
        view.getLocationOnScreen(position);
        return new Rect(position[0], position[1], position[0] + view.getWidth(), position[1] + view.getHeight());
    }
}
