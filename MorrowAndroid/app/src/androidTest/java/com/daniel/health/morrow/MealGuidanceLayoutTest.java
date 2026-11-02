package com.daniel.health.morrow;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.ScrollView;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.data.NearbyLocationConsent;
import com.daniel.health.morrow.remote.HealthGateway;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import java.util.ArrayDeque;
import java.time.LocalDate;
import java.io.File;
import java.io.FileOutputStream;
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
import static org.junit.Assert.*;

/** Disposable package and in-memory fixtures only. No session, GPS, Google SDK, AI or live HTTP. */
@RunWith(AndroidJUnit4.class)
public final class MealGuidanceLayoutTest {
    private Context context;
    @Before public void requireIsolatedFixturePackage() {
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        assertFalse(HealthGateway.get(context).hasSession());
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION));
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION));
        clearTestConsent();
    }
    @After public void clearFixtureConsent() { clearTestConsent(); }

    @Test public void menuLessCardShowsACompactMealDirectionReasonAndConditionalTip() throws Exception {
        try (ActivityScenario<NearbyRestaurantsActivity> host = show("READY")) {
            onView(withTagValue(is((Object) "restaurant-meal-guidance"))).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("식사 구성 살펴보기")).check(matches(isDisplayed()));
            capture(host, "meal-guidance-fixture-top.png", true);
            onView(withTagValue(is((Object) "restaurant-ordering-tip"))).perform(scrollTo()).check(matches(isDisplayed()));
            capture(host, "meal-guidance-fixture-card.png", false);
            host.onActivity(activity -> {
                assertNull(findTag(activity, "restaurant-menu-comparison"));
                assertNull(findText(activity, "메뉴별 영양 정보가 확인되지 않았어요."));
                assertNull(findText(activity, "기록 기반 안내를 확인하지 못했어요. 식당·메뉴 정보를 직접 확인해 주세요."));
                assertNotNull(findText(activity, "식사 선택 참고 유형"));
                assertNotNull(findText(activity, "★ 4.3 · Google 리뷰 25개"));
                assertTrue(state(activity).result.places.get(0).menus.isEmpty());
                assertNoNetwork(activity);
            });
        }
    }
    @Test public void typeBasedServerOrderAndCardNavigationStayUnified() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = show("READY")) {
            host.onActivity(activity -> assertEquals("far", state(activity).selected.placeId));
            onView(withContentDescription("다음 식당")).perform(scrollTo(), click());
            host.onActivity(activity -> {
                assertEquals("near", state(activity).selected.placeId);
                assertEquals("far", state(activity).result.places.get(0).placeId);
                assertEquals(1, state(activity).selectedIndex()); assertNoNetwork(activity);
            });
            onView(withContentDescription("이전 식당")).perform(scrollTo(), click());
            host.onActivity(activity -> assertEquals("far", state(activity).selected.placeId));
        }
    }
    @Test public void summaryStaysBriefAndDetailedRecordReasonsRemainBehindTheDetailsButton() {
        JsonObject response = fixture("READY");
        response.getAsJsonObject("mealGuidance").addProperty("summary", "식사 구성 살펴보기");
        response.getAsJsonObject("mealGuidance").getAsJsonArray("directions").get(0).getAsJsonObject()
                .addProperty("reason", "오늘 식사와 운동 40분을 기록한 검증 자료를 참고해 이번 식사 구성을 살펴보세요.");
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(response)) {
            onView(withTagValue(is((Object) "restaurant-meal-guidance-summary"))).perform(scrollTo())
                    .check(matches(withText("최근 기록을 참고해 식사 선택 방향을 정했어요.")));
            host.onActivity(activity -> {
                assertNull(findText(activity, "오늘 식사와 운동 40분을 기록한 검증 자료를 참고해 이번 식사 구성을 살펴보세요."));
                assertNotNull(findTag(activity, "restaurant-meal-guidance-details"));
                assertNoNetwork(activity);
            });
        }
    }
    @Test public void withdrawalRemovesGuidanceAndOrderingTipsWithoutDeletingRestaurants() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = show("READY")) {
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState value = state(activity);
                value.withdrawMealGuidance(); value.emit();
                assertEquals(2, value.result.places.size()); assertFalse(value.result.mealGuidance.ready());
                assertEquals("DISTANCE", value.result.ranking); assertEquals("near", value.selected.placeId);
                assertNull(findTag(activity, "restaurant-ordering-tip"));
                assertNull(findText(activity, "식사 선택 참고 유형"));
                assertNotNull(findText(activity, "주변 식당 후보")); assertNoNetwork(activity);
            });
            onView(withContentDescription("다음 식당")).perform(scrollTo(), click());
            host.onActivity(activity -> assertEquals("far", state(activity).selected.placeId));
        }
    }
    @Test public void providerFailureAndInsufficientRecordsDoNotTurnSearchIntoAnError() {
        for (String status : new String[]{"UNAVAILABLE", "INSUFFICIENT_RECORDS"}) {
            try (ActivityScenario<NearbyRestaurantsActivity> host = show(status)) {
                host.onActivity(activity -> {
                    assertEquals(NearbyRestaurantsActivity.Stage.RESULTS, state(activity).stage);
                    assertEquals(2, state(activity).result.places.size());
                    assertNotNull(findTag(activity, "restaurant-swipe-deck"));
                    assertNull(findTag(activity, "restaurant-menu-comparison"));
                    assertNull(findTag(activity, "restaurant-ordering-tip")); assertNoNetwork(activity);
                });
                onView(withContentDescription("다음 식당")).perform(scrollTo(), click());
                host.onActivity(activity -> assertEquals("near", state(activity).selected.placeId));
            }
        }
    }
    @Test public void automaticNamesOnlyMenusShowCompactRecordReasonsWithoutInventedNutrition() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(personalizedFixture())) {
            onView(withTagValue(is((Object) "restaurant-meal-guidance"))).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("공식 메뉴 1개를 내 기록으로 비교")).check(matches(isDisplayed()));
            onView(withTagValue(is((Object) "menu-personalization-priority"))).perform(scrollTo()).check(matches(isDisplayed()));
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.PlacesResult result = state(activity).result;
                assertEquals("COMPARED", result.menuPersonalization.status); assertFalse(result.mealGuidance.ready());
                assertEquals("far", state(activity).selected.placeId);
                assertNotNull(findText(activity, "내 기록으로 고른 메뉴"));
                assertNotNull(findText(activity, "내 기록과 메뉴 비교"));
                assertNotNull(findText(activity, "메뉴명 참고 · 1순위"));
                assertNotNull(findText(activity, "오늘 식사와 운동 기록을 공식 메뉴명과 함께 참고한 검증 근거"));
                assertNotNull(findText(activity, "영양 정보 미공개 · 메뉴명 참고"));
                assertNull(findText(activity, "열량 미확인"));
                assertNull(findText(activity, "탄수화물 미확인 · 단백질 미확인 · 지방 미확인"));
                assertNull(findText(activity, "열량 0 kcal"));
                assertFalse(result.places.get(0).menus.get(0).hasPublishedNutrition());
                assertNoNetwork(activity);
            });
        }
    }
    @Test public void withdrawingAutomaticMenuSelectionKeepsOfficialMenusAndCardNavigation() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(personalizedFixture())) {
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState value = state(activity);
                value.withdrawMealGuidance(); value.emit();
                assertEquals(2, value.result.places.size()); assertTrue(value.result.menuPersonalization.rankings.isEmpty());
                assertEquals("DISTANCE", value.result.ranking); assertEquals("near", value.selected.placeId);
                assertEquals("공식 검증용 메뉴 · 실제 추천 아님", value.result.places.get(1).menus.get(0).name);
                assertNull(findTag(activity, "menu-personalization-priority"));
                assertNull(findText(activity, "내 기록으로 고른 메뉴"));
                assertNull(findText(activity, "오늘 식사와 운동 기록을 공식 메뉴명과 함께 참고한 검증 근거"));
                assertFalse(value.result.places.get(1).menus.get(0).hasPublishedNutrition()); assertNoNetwork(activity);
            });
            onView(withContentDescription("다음 식당")).perform(scrollTo(), click());
            host.onActivity(activity -> {
                assertEquals("far", state(activity).selected.placeId);
                assertNotNull(findText(activity, "공식 검증용 메뉴 · 실제 추천 아님"));
                assertNotNull(findText(activity, "확인된 메뉴 있음"));
                assertNull(findTag(activity, "menu-personalization-priority"));
            });
        }
    }
    private ActivityScenario<NearbyRestaurantsActivity> show(String status) {
        return show(fixture(status));
    }
    private ActivityScenario<NearbyRestaurantsActivity> show(JsonObject response) {
        ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class);
        host.onActivity(activity -> {
            NearbyRestaurantsActivity.NearbyState value = state(activity);
            value.consented = true; value.initialSearchPending = false; value.stage = NearbyRestaurantsActivity.Stage.RESULTS;
            value.result = NearbyRestaurantsActivity.PlacesResult.parse(response); value.selected = value.result.places.get(0); value.emit();
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync(); return host;
    }
    private static JsonObject personalizedFixture() {
        JsonObject response = fixture("UNAVAILABLE"); response.addProperty("ranking", "PERSONALIZED_MENU_CHOICES");
        JsonObject place = response.getAsJsonArray("restaurants").get(0).getAsJsonObject();
        place.addProperty("menuAvailability", "AVAILABLE"); place.addProperty("recommendationBasis", "RECORD_MENU_GUIDANCE");
        place.addProperty("recommendationTier", "RECORD_MENU_GUIDANCE");
        JsonObject menu = new JsonObject(); menu.addProperty("menuId", "fixture-menu"); menu.addProperty("name", "공식 검증용 메뉴 · 실제 추천 아님");
        String ref = String.format(java.util.Locale.ROOT, "%064x", 1); menu.addProperty("comparisonRef", ref);
        menu.addProperty("portionStatus", "UNKNOWN"); menu.add("portion", JsonNull.INSTANCE);
        menu.addProperty("nutritionStatus", "UNAVAILABLE"); menu.add("nutritionSourceUrl", JsonNull.INSTANCE);
        menu.addProperty("sourceUrl", "https://menu.example.invalid/fixture");
        menu.addProperty("checkedAt", LocalDate.now().toString()); menu.addProperty("expiresAt", LocalDate.now().plusDays(7).toString());
        JsonArray menus = new JsonArray(); menus.add(menu); place.add("recommendedMenus", menus);
        JsonObject comparison = JsonParser.parseString("{\"status\":\"COMPARED\",\"provider\":\"OPENAI\",\"inputMenuCount\":8,\"comparedMenuCount\":5,"
                + "\"rankings\":[{\"comparisonBasis\":\"MENU_NAME\",\"reasons\":[\"오늘 식사와 운동 기록을 공식 메뉴명과 함께 참고한 검증 근거\"],"
                + "\"limitations\":[\"영양값과 분량은 공개되지 않은 검증용 자료입니다.\"]}]}").getAsJsonObject();
        comparison.getAsJsonArray("rankings").get(0).getAsJsonObject().addProperty("comparisonRef", ref);
        response.add("menuPersonalization", comparison); return response;
    }
    private static JsonObject fixture(String status) {
        return JsonParser.parseString("{\"ranking\":\"MEAL_GUIDANCE_TYPES\",\"mealGuidance\":{\"status\":\"" + status + "\","
                + "\"summary\":\"합성 화면 검증용 식사 안내 · 실제 추천 아님\",\"directions\":[{\"id\":\"BALANCED_MEAL\",\"title\":\"식사 구성 살펴보기\",\"reason\":\"최근 기록을 참고한 검증용 근거\"}]},"
                + "\"restaurants\":[{\"placeId\":\"far\",\"name\":\"검증용 유형 식당 · 실제 추천 아님\",\"distanceMeters\":900,\"rating\":4.3,\"userRatingCount\":25,"
                + "\"menuAvailability\":\"UNAVAILABLE\",\"recommendationBasis\":\"TYPE_GUIDANCE\",\"recommendationReasons\":[\"기록을 참고한 유형 탐색 안내\"],"
                + "\"orderingTips\":[\"소스를 따로 받을 수 있다면 양을 조절해 보세요.\"],\"recommendedMenus\":[]},"
                + "{\"placeId\":\"near\",\"name\":\"검증용 일반 식당 · 실제 추천 아님\",\"distanceMeters\":50,\"recommendationBasis\":\"GENERAL_DISCOVERY\"}]}").getAsJsonObject();
    }
    private void clearTestConsent() {
        if (context != null) assertTrue(context.getSharedPreferences(NearbyLocationConsent.PREFERENCES, Context.MODE_PRIVATE).edit().clear().commit());
    }
    private static NearbyRestaurantsActivity.NearbyState state(NearbyRestaurantsActivity activity) {
        return new ViewModelProvider(activity).get(NearbyRestaurantsActivity.NearbyState.class);
    }
    private static View findTag(NearbyRestaurantsActivity activity, String tag) { return find(activity, view -> tag.equals(view.getTag())); }
    private static View findText(NearbyRestaurantsActivity activity, String text) { return find(activity, view -> view instanceof TextView && text.contentEquals(((TextView) view).getText())); }
    private static View find(NearbyRestaurantsActivity activity, java.util.function.Predicate<View> matcher) {
        ArrayDeque<View> views = new ArrayDeque<>(); views.add(activity.getWindow().getDecorView());
        while (!views.isEmpty()) {
            View view = views.removeFirst(); if (matcher.test(view)) return view;
            if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++) views.add(((ViewGroup) view).getChildAt(index));
        }
        return null;
    }
    private static void assertNoNetwork(NearbyRestaurantsActivity activity) {
        assertNull(state(activity).request); assertNull(state(activity).aiRequest);
        assertTrue(Double.isNaN(state(activity).latitude)); assertTrue(Double.isNaN(state(activity).longitude));
        assertFalse(HealthGateway.get(activity).hasSession()); assertFalse(HealthGateway.get(activity).hasMealGuidanceConsent());
    }
    private void capture(ActivityScenario<NearbyRestaurantsActivity> host, String name, boolean top) throws Exception {
        host.onActivity(activity -> {
            View scroll = find(activity, view -> view instanceof ScrollView);
            if (scroll instanceof ScrollView) {
                ScrollView container = (ScrollView) scroll;
                container.scrollTo(0, top ? 0 : container.getChildAt(0).getHeight());
            }
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        // UI idleness precedes the compositor frame. Capture the committed scroll position.
        Thread.sleep(300);
        Bitmap bitmap = InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        File output = new File(context.getExternalFilesDir(null), name);
        try (FileOutputStream stream = new FileOutputStream(output)) { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)); }
        finally { bitmap.recycle(); }
    }
}
