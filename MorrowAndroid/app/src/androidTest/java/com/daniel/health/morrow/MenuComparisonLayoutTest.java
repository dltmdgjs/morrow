package com.daniel.health.morrow;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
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
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.daniel.health.morrow.data.NearbyLocationConsent;
import com.daniel.health.morrow.remote.HealthGateway;
import com.daniel.health.morrow.ui.DesignUi;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.lang.reflect.Field;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayDeque;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import org.hamcrest.Matcher;
import okhttp3.Request;
import okio.Timeout;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import retrofit2.Call;
import retrofit2.Callback;
import retrofit2.Response;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.allOf;
import static org.junit.Assert.*;

/**
 * Synthetic, disposable-package comparison UI only. Never grants consent for OpenAI,
 * requests location, creates Maps, changes an authenticated session, or makes HTTP calls.
 */
@RunWith(AndroidJUnit4.class)
public final class MenuComparisonLayoutTest {
    private static final String BANNER = "메뉴 비교 화면 테스트 · 실제 추천 아님";
    private Context consentContext;

    @Before public void requireIsolatedAppWithoutLocationPermission() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        assertEquals("com.daniel.health.morrow.e2e", context.getPackageName());
        assertEquals("http://10.0.2.2:18090/", BuildConfig.API_BASE_URL);
        assertFalse(BuildConfig.MAPS_CONFIGURED);
        assertFalse("Rendering fixtures must not reuse a signed-in disposable account", HealthGateway.get(context).hasSession());
        assertFalse(HealthGateway.get(context).hasMenuComparisonConsent());
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION));
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION));
        consentContext = context;
        clearTestConsent();
    }

    @After public void clearTestOwnedConsent() { clearTestConsent(); }

    @Test public void comparingWithoutConsentNeverReopensADisclosureOrStartsComparison() {
        SurfaceSnapshot[] surface = {null};
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(fixture(false, true))) {
            host.onActivity(activity -> {
                surface[0] = new SurfaceSnapshot(activity);
                assertEquals(NearbyRestaurantsActivity.AiStage.IDLE, state(activity).aiStage);
                assertNull(state(activity).aiRequest);
            });
            // Retain the legacy state guard without reintroducing its removed page control.
            host.onActivity(activity -> state(activity).compareMenus(HealthGateway.get(activity)));
            onView(withText("기록 기반 메뉴 비교 전송 동의")).check(androidx.test.espresso.assertion.ViewAssertions.doesNotExist());
            onView(withTagValue(is((Object) "dining-consent-save"))).check(androidx.test.espresso.assertion.ViewAssertions.doesNotExist());
            host.onActivity(activity -> state(activity).compareMenus(HealthGateway.get(activity)));
            host.onActivity(activity -> {
                assertEquals(NearbyRestaurantsActivity.AiStage.ERROR, state(activity).aiStage);
                assertFalse(state(activity).aiConsented);
                assertEquals(NearbyRestaurantsActivity.Stage.RESULTS, state(activity).stage);
                assertEquals(2, state(activity).result.places.size());
                assertNull(state(activity).aiRequest);
                assertNotNull(findTag(activity.getWindow().getDecorView(), "restaurant-meal-guidance-settings"));
                assertNotNull(findTag(activity.getWindow().getDecorView(), "restaurant-refresh"));
                surface[0].assertUnchanged(activity);
            });
            assertNoLocationOrProviderRequest(host);
        }
    }

    @Test public void standaloneComparisonCardIsAbsentWhileAutomaticMenusAndFooterSettingsRemain() {
        JsonObject data = fixture(false, true), automatic = comparison();
        // Automatic v2 responses require an explicit basis, unlike the retained legacy contract.
        for (com.google.gson.JsonElement item : automatic.getAsJsonArray("rankings"))
            item.getAsJsonObject().addProperty("comparisonBasis", "NUTRITION");
        data.addProperty("ranking", "PERSONALIZED_MENU_CHOICES"); data.add("menuPersonalization", automatic);
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(data)) {
            host.onActivity(activity -> {
                View root = activity.getWindow().getDecorView();
                assertNoStandaloneComparisonCard(root);
                assertEquals("COMPARED", state(activity).result.menuPersonalization.status);
                assertEquals("fixture-first", state(activity).selected.placeId);
                assertNotNull(findTag(root, "menu-personalization-priority"));
                assertNotNull(findTag(root, "menu-personalization-details"));
                assertNotNull(findText(root, "열량 450.5 kcal"));
                SurfaceSnapshot surface = new SurfaceSnapshot(activity);
                View settings = findTag(root, "restaurant-meal-guidance-settings"); assertNotNull(settings);
                View map = (View) SurfaceSnapshot.field(activity, "mapSection");
                View cards = (View) SurfaceSnapshot.field(activity, "cardSection");
                ViewGroup page = (ViewGroup) map.getParent();
                assertTrue("Consent settings stay below the restaurant cards", page.indexOfChild(settings) > page.indexOfChild(cards));
                state(activity).emitAi(); surface.assertUnchanged(activity);
            });
            onView(withTagValue(is((Object) "menu-personalization-details"))).perform(scrollTo(), click());
            openFullMenuEvidence(); assertFullMenuEvidenceContains("공식 영양 근거 4");
            onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(scrollTo(), click());
            onView(withTagValue(is((Object) "restaurant-meal-guidance-settings"))).perform(scrollTo()).check(matches(isDisplayed()));
            assertNoLocationOrProviderRequest(host);
        }
    }

    @Test public void previewAndLegacyMenusRemainVisibleButCannotBeCompared() {
        for (boolean preview : new boolean[]{false, true}) {
            try (ActivityScenario<NearbyRestaurantsActivity> host = show(fixture(preview, false))) {
                host.onActivity(activity -> {
                    NearbyRestaurantsActivity.NearbyState value = state(activity);
                    assertTrue(value.comparisonRefs().isEmpty());
                    assertEquals(450.5, value.result.places.get(0).menus.get(0).calories, 0.0);
                    assertTrue(Double.isNaN(value.result.places.get(0).menus.get(0).carbohydrate));
                    assertNotNull(findText(activity.getWindow().getDecorView(), "열량 450.5 kcal"));
                    assertNotNull(findText(activity.getWindow().getDecorView(), "탄수화물 미확인 · 단백질 25.5 g · 지방 미확인"));
                    assertNotNull(findText(activity.getWindow().getDecorView(), "메뉴 출처 보기"));
                    if (preview) assertNotNull(findTag(activity.getWindow().getDecorView(), "menu-development-preview"));
                    assertNull(findTag(activity.getWindow().getDecorView(), "restaurant-menu-comparison"));
                    assertNull(findTag(activity.getWindow().getDecorView(), "restaurant-meal-guidance"));
                    assertNull(findTag(activity.getWindow().getDecorView(), "menu-comparison-priority"));
                });
                assertNoLocationOrProviderRequest(host);
            }
        }
    }

    @Test public void completedComparisonAddsAnnotationsWithoutChangingOrderOrOfficialFacts() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(fixture(false, true))) {
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState value = state(activity);
                SurfaceSnapshot surface = new SurfaceSnapshot(activity);
                value.aiResult = NearbyRestaurantsActivity.MenuComparisonResult.parse(comparison(), value.comparisonRefs());
                assertEquals("COMPARED", value.aiResult.status);
                value.aiStage = NearbyRestaurantsActivity.AiStage.COMPARED;
                value.emitAi(); surface.assertUnchanged(activity);
                assertEquals("fixture-first", value.result.places.get(0).placeId);
                assertEquals("fixture-second", value.result.places.get(1).placeId);
                assertEquals("fixture-first", value.selected.placeId);
                assertEquals("fixture-menu-1", value.result.places.get(0).menus.get(0).menuId);
                assertEquals("fixture-menu-2", value.result.places.get(1).menus.get(0).menuId);
                assertEquals(450.5, value.result.places.get(0).menus.get(0).calories, 0.0);
                assertNotNull(findText(activity.getWindow().getDecorView(), "내 기록 비교 · 2순위"));
                assertNotNull(findText(activity.getWindow().getDecorView(), "열량 450.5 kcal"));
                assertNotNull(findText(activity.getWindow().getDecorView(), "메뉴 출처 보기"));
                assertNotNull(findText(activity.getWindow().getDecorView(), "찾은 식당 2곳 · 좌우로 넘겨보세요"));
            });
            onView(withTagValue(is((Object) "menu-comparison-details"))).perform(scrollTo(), click());
            openFullMenuEvidence();
            assertFullMenuEvidenceContains("공식 영양 근거 4");
            assertFullMenuEvidenceContains("<b>서버 문자열은 문자 그대로 표시</b>");
            onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(scrollTo(), click());
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState value = state(activity);
                assertTrue(value.selectPlace(1)); value.emit();
                assertEquals("fixture-first", value.result.places.get(0).placeId);
                assertEquals("fixture-second", value.result.places.get(1).placeId);
                assertNotNull(findText(activity.getWindow().getDecorView(), "내 기록 비교 · 1순위"));
                assertEquals(450.5, value.result.places.get(1).menus.get(0).calories, 0.0);
                assertTrue(Double.isNaN(value.result.places.get(1).menus.get(0).carbohydrate));
            });
            assertReadable("화면 검증용 공식 메뉴 2 · 실제 추천 아님");
            assertNoLocationOrProviderRequest(host);
        }
    }

    @Test public void conciseWhyAppearsOnceAndCalculationsAndAllCautionsStayInDetails() {
        String summary = "오늘 식사 기록을 살펴보고, 단백질을 보탤 수 있는 메뉴를 골랐어요.";
        String calculation = "화면 검증용 계산 · 오늘 단백질 35 g + 메뉴 25.5 g = 60.5 g";
        JsonObject data = fixture(false, true), automatic = comparison();
        for (com.google.gson.JsonElement item : automatic.getAsJsonArray("rankings")) {
            JsonObject selection = item.getAsJsonObject(); selection.addProperty("comparisonBasis", "NUTRITION");
            JsonObject why = explanation("PROTEIN_PLAN_PROGRESS", summary);
            JsonArray details = new JsonArray(); details.add(calculation); why.add("details", details);
            selection.add("explanation", why);
        }
        data.add("menuPersonalization", automatic);
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(data)) {
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState value = state(activity);
                assertEquals("COMPARED", value.result.menuPersonalization.status);
                assertEquals("목표와 최근 기록을 참고해 메뉴를 골랐어요.", value.result.mealSummary());
                View root = activity.getWindow().getDecorView();
                assertNotNull(findTag(root, "menu-personalization-explanation"));
                assertNotNull(findTag(root, "menu-personalization-reason"));
                assertNotNull(findText(root, "이 메뉴를 고른 이유"));
                assertEquals(1, countText(root, summary));
                assertNull(findText(root, calculation));
                assertNull(findText(root, "검증용 한계 1 · 실제 건강 조언 아님"));
                assertNull(findText(root, "검증용 한계 2 · 실제 건강 조언 아님"));
                assertNull(findText(root, "일부 영양 항목은 미확인인 검증용 자료입니다."));
                assertNull(findText(root, "화면 검증용 선택 이유 · 실제 건강 조언 아님"));
                assertNotNull(findText(root, "열량 450.5 kcal"));
                assertNotNull(findText(root, "탄수화물 미확인 · 단백질 25.5 g · 지방 미확인"));
                SurfaceSnapshot surface = new SurfaceSnapshot(activity);
                value.emitAi(); surface.assertUnchanged(activity);
            });
            onView(allOf(withTagValue(is((Object) "menu-personalization-reason")), withText(summary)))
                    .perform(scrollTo()).check(matches(isDisplayed())).check((view, missing) -> {
                        if (missing != null) throw missing;
                        TextView text = (TextView) view; assertNotNull(text.getLayout());
                        for (int line = 0; line < text.getLayout().getLineCount(); line++)
                            assertEquals("Relationship conclusion must remain readable", 0, text.getLayout().getEllipsisCount(line));
                    });
            onView(withTagValue(is((Object) "menu-personalization-details"))).perform(scrollTo(), click());
            openFullMenuEvidence();
            for (String expected : new String[]{"이 메뉴를 고른 이유", "비교에 사용한 사실", "공식 영양 근거 4",
                    "검증용 한계 1", "검증용 한계 2", calculation, "<b>서버 문자열은 문자 그대로 표시</b>"})
                assertFullMenuEvidenceContains(expected);
            onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(scrollTo(), click());
            assertNoLocationOrProviderRequest(host);
        }
    }

    @Test public void identicalMenuSummariesAreShownOnceButEachMenuKeepsItsOwnDetails() {
        String summary = "오늘 식사 기록을 참고해 단백질을 보탤 수 있는 메뉴를 골랐어요.";
        JsonObject data = fixture(false, true), automatic = comparison();
        JsonArray places = data.getAsJsonArray("restaurants");
        JsonObject secondMenu = places.get(1).getAsJsonObject().getAsJsonArray("recommendedMenus").get(0).getAsJsonObject().deepCopy();
        places.get(0).getAsJsonObject().getAsJsonArray("recommendedMenus").add(secondMenu);
        for (com.google.gson.JsonElement item : automatic.getAsJsonArray("rankings")) {
            JsonObject selection = item.getAsJsonObject();
            selection.addProperty("comparisonBasis", "NUTRITION");
            selection.add("explanation", explanation("PROTEIN_PLAN_PROGRESS", summary));
        }
        data.add("menuPersonalization", automatic);
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(data)) {
            host.onActivity(activity -> {
                assertEquals("COMPARED", state(activity).result.menuPersonalization.status);
                assertEquals(2, state(activity).selected.menus.size());
                View root = activity.getWindow().getDecorView();
                assertEquals(1, countText(root, summary));
                assertEquals("Only the selected menu has an attached detail action", 1, countTag(root, "menu-personalization-details"));
                assertEquals(1, countTag(root, "menu-personalization-priority"));
            });
            for (int index = 0; index < 2; index++) {
                if (index > 0) {
                    onView(withTagValue(is((Object) "menu-next"))).perform(scrollTo(), click());
                    awaitMenuPosition("2 / 2");
                    host.onActivity(activity -> {
                        View root = activity.getWindow().getDecorView();
                        assertEquals("A shared summary must still appear on the second selected menu", 1, countText(root, summary));
                        assertEquals(1, countTag(root, "menu-personalization-details"));
                    });
                }
                String name = places.get(0).getAsJsonObject().getAsJsonArray("recommendedMenus").get(index).getAsJsonObject().get("name").getAsString();
                onView(withContentDescription(name + " 추천 상세 보기")).perform(scrollTo(), click());
                openFullMenuEvidence();
                assertFullMenuEvidenceContains(summary);
                assertFullMenuEvidenceContains("검증용 한계 1");
                onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(scrollTo(), click());
            }
            assertNoLocationOrProviderRequest(host);
        }
    }

    @Test public void exerciseAndPreviousDayReasonsStayConciseWithActivityMathOnlyInDetails() {
        String summary = "운동 기록과 식사 목표를 함께 살펴, 부담 없이 고를 수 있는 메뉴예요.";
        String activityDetail = "어제 기록한 ‘화면 검증용 걷기’ 30분 · 예상 소모량 150 kcal";
        String calculation = "화면 검증용 계산 · 섭취 기록 400 kcal + 메뉴 450.5 kcal = 850.5 kcal";
        for (String type : new String[]{"ACTIVITY_PROTEIN_PLAN", "ACTIVITY_CALORIE_PLAN", "PREVIOUS_DAY_PROTEIN_PLAN", "PREVIOUS_DAY_VARIETY"}) {
            JsonObject data = fixture(false, true), automatic = comparison();
            for (com.google.gson.JsonElement item : automatic.getAsJsonArray("rankings")) {
                JsonObject selection = item.getAsJsonObject(); selection.addProperty("comparisonBasis", "NUTRITION");
                JsonObject why = explanation(type, summary); JsonArray details = new JsonArray();
                details.add(activityDetail); details.add(calculation); why.add("details", details);
                selection.add("explanation", why);
            }
            data.add("menuPersonalization", automatic);
            try (ActivityScenario<NearbyRestaurantsActivity> host = show(data)) {
                host.onActivity(activity -> {
                    assertEquals(type, state(activity).result.menuPersonalization.rankings.get(0).explanation.type);
                    View root = activity.getWindow().getDecorView();
                    assertNotNull(findText(root, summary));
                    assertEquals(1, countText(root, summary));
                    assertNull(findText(root, activityDetail)); assertNull(findText(root, calculation));
                    assertNull(findTag(root, "menu-personalization-tradeoff"));
                    assertNotNull(findText(root, "탄수화물 미확인 · 단백질 25.5 g · 지방 미확인"));
                    assertNotNull(findTag(root, "menu-personalization-details"));
                    SurfaceSnapshot before = new SurfaceSnapshot(activity);
                    state(activity).emitAi(); before.assertUnchanged(activity);
                });
                onView(allOf(withTagValue(is((Object) "menu-personalization-reason")), withText(summary)))
                        .perform(scrollTo()).check(matches(isDisplayed())).check((view, missing) -> {
                            if (missing != null) throw missing;
                            TextView text = (TextView) view;
                            for (int line = 0; line < text.getLayout().getLineCount(); line++)
                                assertEquals("Concise menu conclusion must not be cut off", 0, text.getLayout().getEllipsisCount(line));
                        });
                onView(withTagValue(is((Object) "menu-personalization-details"))).perform(scrollTo(), click());
                openFullMenuEvidence();
                assertFullMenuEvidenceContains(activityDetail);
                assertFullMenuEvidenceContains(calculation);
                onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(scrollTo(), click());
                assertNoLocationOrProviderRequest(host);
            }
        }
    }

    @Test public void automaticSameSnapshotOpensTheRealPartialNutritionSheetWithSeparateYesterdayAndUnchangedFacts() {
        String summary = "어제와 오늘 식사 기록을 살펴보고, 단백질을 보탤 수 있는 메뉴를 골랐어요.";
        String calculation = "오늘 단백질 20 g + 합성 메뉴 30 g = 50 g / 하루 목표 100 g";
        JsonObject data = fixture(false, true), automatic = comparison();
        for (com.google.gson.JsonElement item : data.getAsJsonArray("restaurants")) {
            JsonObject menu = item.getAsJsonObject().getAsJsonArray("recommendedMenus").get(0).getAsJsonObject();
            menu.addProperty("portionStatus", "KNOWN"); menu.addProperty("calories", 500); menu.addProperty("protein", 30);
            menu.addProperty("nutritionStatus", "PARTIAL");
            menu.add("carbohydrate", com.google.gson.JsonNull.INSTANCE); menu.add("fat", com.google.gson.JsonNull.INSTANCE);
        }
        JsonObject context = new JsonObject(); context.addProperty("status", "READY"); context.addProperty("dailyCalorieGoal", 2000);
        context.addProperty("asOfDate", LocalDate.now(ZoneId.of("Asia/Seoul")).toString());
        JsonObject today = new JsonObject(); today.addProperty("foodRecorded", true); today.addProperty("foodRecordCount", 1);
        today.addProperty("calories", 700); today.addProperty("protein", 20); today.addProperty("carbohydrate", 80); today.addProperty("fat", 20);
        today.addProperty("exerciseRecorded", false); context.add("today", today);
        JsonObject details = new JsonObject(), targets = new JsonObject();
        targets.addProperty("basis", "SAVED_CALORIE_GOAL_PLAN"); targets.addProperty("calories", 2000);
        targets.addProperty("carbohydrateGrams", 250); targets.addProperty("proteinGrams", 100); targets.addProperty("fatGrams", 66.7);
        details.add("targets", targets); details.add("exerciseRecords", new JsonArray());
        JsonObject previous = new JsonObject(); previous.addProperty("foodRecorded", true); previous.addProperty("foodRecordCount", 1);
        previous.addProperty("protein", 35); previous.addProperty("exerciseRecorded", true); previous.addProperty("exerciseRecordCount", 1);
        JsonObject exercise = new JsonObject(); exercise.addProperty("daysAgo", 1); exercise.addProperty("exerciseName", "합성 걷기");
        exercise.addProperty("durationMinutes", 25); exercise.addProperty("caloriesBurned", 180);
        JsonArray exercises = new JsonArray(); exercises.add(exercise); previous.add("exerciseRecords", exercises);
        details.add("previousDay", previous); context.add("diningRecordContext", details); data.add("personalization", context);
        for (com.google.gson.JsonElement item : automatic.getAsJsonArray("rankings")) {
            JsonObject selection = item.getAsJsonObject(); selection.addProperty("comparisonBasis", "NUTRITION");
            JsonObject why = explanation("PREVIOUS_DAY_PROTEIN_PLAN", summary);
            JsonArray arithmetic = new JsonArray(); arithmetic.add(calculation); arithmetic.add("어제 단백질 35 g은 오늘 합계와 별개예요.");
            why.add("details", arithmetic); selection.add("explanation", why);
        }
        data.add("menuPersonalization", automatic);
        final SurfaceSnapshot[] original = {null};
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(data)) {
            host.onActivity(activity -> {
                assertEquals("COMPARED", state(activity).result.menuPersonalization.status);
                original[0] = new SurfaceSnapshot(activity);
                assertEquals(30, state(activity).selected.menus.get(0).protein, 0);
                assertTrue(Double.isNaN(state(activity).selected.menus.get(0).carbohydrate));
            });
            onView(withTagValue(is((Object) "menu-personalization-details"))).perform(scrollTo(), click());
            onView(withTagValue(is((Object) "menu-detail-protein-projected"))).inRoot(isDialog())
                    .check(matches(withText("50 g")));
            onView(withTagValue(is((Object) "menu-detail-protein-target"))).inRoot(isDialog())
                    .check(matches(withText("/ 목표 100 g")));
            onView(withTagValue(is((Object) "menu-detail-protein-previous"))).inRoot(isDialog())
                    .check(matches(withText("어제 기록 35 g")));
            onView(withTagValue(is((Object) "menu-detail-calories-projected"))).inRoot(isDialog())
                    .check(matches(withText("1200 kcal")));
            onView(withId(android.R.id.button1)).inRoot(isDialog()).check((view, missing) -> {
                if (missing != null) throw missing;
                View root = view.getRootView();
                assertNotNull(findTag(root, "menu-detail-gauge-protein"));
                assertNull(findTag(root, "menu-detail-row-carbohydrate")); assertNull(findTag(root, "menu-detail-row-fat"));
                assertNotNull(find(root, item -> item instanceof TextView && ((TextView) item).getText().toString()
                        .contains("탄수화물·지방은 미공개예요.")));
                assertNotNull(find(root, item -> item instanceof TextView && ((TextView) item).getText().toString()
                        .contains("어제 섭취량은 오늘 합계와 별개예요. 운동 소모량은 추가 섭취 허용량이 아니에요.")));
            });
            openFullMenuEvidence(); assertFullMenuEvidenceContains(calculation);
            assertFullMenuEvidenceContains("어제 단백질 35 g은 오늘 합계와 별개예요.");
            assertFullMenuEvidenceContains("공식 영양 근거 4"); assertFullMenuEvidenceContains("검증용 한계 1");
            onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(scrollTo(), click());
            host.onActivity(activity -> {
                original[0].assertUnchanged(activity);
                assertEquals(500, state(activity).selected.menus.get(0).calories, 0);
                assertEquals(30, state(activity).selected.menus.get(0).protein, 0);
                assertTrue(Double.isNaN(state(activity).selected.menus.get(0).fat));
            });
            assertNoLocationOrProviderRequest(host);
        }
    }

    @Test public void manualNameOnlyWhyStaysPlainAndDoesNotTurnUnknownValuesIntoZero() {
        String summary = "<b>확인된 메뉴명을 최근 기록과 대조한 화면 설명</b> · 실제 추천 아님";
        JsonObject data = fixture(false, true);
        for (com.google.gson.JsonElement item : data.getAsJsonArray("restaurants")) {
            JsonObject menu = item.getAsJsonObject().getAsJsonArray("recommendedMenus").get(0).getAsJsonObject();
            menu.addProperty("portionStatus", "UNKNOWN"); menu.add("portion", com.google.gson.JsonNull.INSTANCE);
            menu.addProperty("nutritionStatus", "UNAVAILABLE");
            for (String key : new String[]{"calories", "carbohydrate", "protein", "fat"}) menu.add(key, com.google.gson.JsonNull.INSTANCE);
        }
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(data)) {
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState value = state(activity);
                JsonObject comparison = comparison();
                for (com.google.gson.JsonElement item : comparison.getAsJsonArray("rankings")) {
                    JsonObject selection = item.getAsJsonObject(); selection.addProperty("comparisonBasis", "MENU_NAME");
                    selection.add("explanation", explanation("NAME_VARIETY", summary));
                }
                SurfaceSnapshot surface = new SurfaceSnapshot(activity);
                value.aiResult = NearbyRestaurantsActivity.MenuComparisonResult.parse(comparison, value.comparisonRefs());
                assertEquals("COMPARED", value.aiResult.status);
                value.aiStage = NearbyRestaurantsActivity.AiStage.COMPARED; value.emitAi(); surface.assertUnchanged(activity);
                View root = activity.getWindow().getDecorView();
                assertNotNull(findTag(root, "menu-comparison-explanation"));
                assertNotNull(findText(root, summary));
                assertNull(findTag(root, "menu-comparison-basis-note"));
                assertNotNull(findText(root, "분량 미공개"));
                assertNotNull(findText(root, "영양 정보 미공개 · 메뉴명 참고"));
                assertNull(findText(root, "열량 0 kcal"));
                assertTrue(Double.isNaN(value.result.places.get(0).menus.get(0).protein));
                assertEquals("fixture-first", value.selected.placeId);
            });
            onView(withTagValue(is((Object) "menu-comparison-details"))).perform(scrollTo(), click());
            openFullMenuEvidence();
            assertFullMenuEvidenceContains(summary);
            assertFullMenuEvidenceContains("공식 영양 근거 4");
            assertFullMenuEvidenceContains("메뉴명만 참고한 안내예요.");
            onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(scrollTo(), click());
            assertNoLocationOrProviderRequest(host);
        }
    }

    @Test public void malformedOptionalWhyKeepsLegacyFactsAndExistingMenuDetails() {
        JsonObject data = fixture(false, true), automatic = comparison();
        for (com.google.gson.JsonElement item : automatic.getAsJsonArray("rankings")) {
            JsonObject selection = item.getAsJsonObject(); selection.addProperty("comparisonBasis", "NUTRITION");
            JsonObject malformed = explanation("UNKNOWN_FUTURE_TYPE", "검수하지 않은 설명");
            selection.add("explanation", malformed);
        }
        data.add("menuPersonalization", automatic);
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(data)) {
            host.onActivity(activity -> {
                assertEquals("COMPARED", state(activity).result.menuPersonalization.status);
                View root = activity.getWindow().getDecorView();
                assertNull(findTag(root, "menu-personalization-explanation"));
                assertNotNull(findTag(root, "menu-personalization-reason"));
                assertNotNull(findText(root, "화면 검증용 선택 이유 · 실제 건강 조언 아님"));
                assertNull(findText(root, "검수하지 않은 설명"));
                assertNotNull(findTag(root, "menu-personalization-details"));
            });
            assertNoLocationOrProviderRequest(host);
        }
    }

    @Test public void publicFactsShowSeparateAiReasonsWithoutRedundantLabelsSourceProseOrMenuPhotos() {
        JsonObject data = fixture(false, true);
        for (com.google.gson.JsonElement item : data.getAsJsonArray("restaurants")) {
            JsonObject menu = item.getAsJsonObject().getAsJsonArray("recommendedMenus").get(0).getAsJsonObject();
            menu.addProperty("useBasis", "PUBLIC_FACTS_ONLY");
            menu.addProperty("description", "복제하면 안 되는 원본 소개문구");
            menu.addProperty("imageUrl", "https://menu.example.invalid/original-photo.jpg");
            menu.addProperty("originalTable", "복제하면 안 되는 원본 영양표");
            JsonArray prose = new JsonArray(); prose.add("복제하면 안 되는 menu.reasons 소개문구"); menu.add("reasons", prose);
            JsonArray photos = new JsonArray();
            photos.add(JsonParser.parseString("{\"imageUrl\":\"https://menu.example.invalid/menu-original.jpg\"}"));
            menu.add("photos", photos);
        }
        JsonObject automatic = comparison();
        for (com.google.gson.JsonElement item : automatic.getAsJsonArray("rankings")) {
            JsonObject selection = item.getAsJsonObject(); selection.addProperty("comparisonBasis", "NUTRITION");
            JsonArray reasons = new JsonArray(); reasons.add("내 기록을 참고한 별도의 검증용 비교 근거"); selection.add("reasons", reasons);
        }
        data.add("menuPersonalization", automatic);
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(data)) {
            host.onActivity(activity -> {
                assertEquals("COMPARED", state(activity).result.menuPersonalization.status);
                assertNull(findTag(activity.getWindow().getDecorView(), "menu-public-facts"));
                assertNull(findText(activity.getWindow().getDecorView(), "공개 메뉴 정보"));
                assertNull(findText(activity.getWindow().getDecorView(), "출처에 기재된 영양 정보"));
                assertNotNull(findText(activity.getWindow().getDecorView(), "내 기록을 참고한 별도의 검증용 비교 근거"));
                assertNotNull(findText(activity.getWindow().getDecorView(), "열량 450.5 kcal"));
                assertNotNull(findText(activity.getWindow().getDecorView(), "메뉴 출처 보기"));
                for (String excluded : new String[]{"복제하면 안 되는 원본 소개문구", "복제하면 안 되는 원본 영양표",
                        "복제하면 안 되는 menu.reasons 소개문구"})
                    assertNull(findText(activity.getWindow().getDecorView(), excluded));
                assertNull(find(activity.getWindow().getDecorView(), view -> view instanceof RestaurantPhotoPanel));
                SurfaceSnapshot surface = new SurfaceSnapshot(activity);
                state(activity).emitAi(); surface.assertUnchanged(activity);
            });
            assertNoLocationOrProviderRequest(host);
        }
    }

    @Test public void brandStandardMenusShowExplicitScopeAndBranchVariationWithoutChangingComparisonOrPhotos() {
        JsonObject data = fixture(false, true);
        for (com.google.gson.JsonElement item : data.getAsJsonArray("restaurants")) {
            JsonObject menu = item.getAsJsonObject().getAsJsonArray("recommendedMenus").get(0).getAsJsonObject();
            menu.addProperty("useBasis", "PUBLIC_FACTS_ONLY"); menu.addProperty("menuScope", "BRAND_STANDARD");
            menu.addProperty("brandId", "fixture-brand-kr");
            JsonArray prose = new JsonArray(); prose.add("지점 판매를 확정하는 원문 소개는 표시하지 않음"); menu.add("reasons", prose);
        }
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(data)) {
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState value = state(activity);
                assertTrue(value.selected.hasBrandStandardMenus());
                assertNotNull(findTag(activity.getWindow().getDecorView(), "menu-brand-standard"));
                assertNotNull(findText(activity.getWindow().getDecorView(), "브랜드 공식 표준 메뉴"));
                assertNotNull(findTag(activity.getWindow().getDecorView(), "menu-brand-variation-note"));
                assertNotNull(findText(activity.getWindow().getDecorView(), "지점 별로 메뉴가 상이할 수 있습니다."));
                assertNotNull(findText(activity.getWindow().getDecorView(), "열량 450.5 kcal"));
                assertNull(findText(activity.getWindow().getDecorView(), "지점 판매를 확정하는 원문 소개는 표시하지 않음"));
                assertEquals(2, value.comparisonRefs().size());
                SurfaceSnapshot surface = new SurfaceSnapshot(activity);
                value.aiResult = NearbyRestaurantsActivity.MenuComparisonResult.parse(comparison(), value.comparisonRefs());
                assertEquals("COMPARED", value.aiResult.status); value.aiStage = NearbyRestaurantsActivity.AiStage.COMPARED;
                value.emitAi(); surface.assertUnchanged(activity);
                assertNotNull(findText(activity.getWindow().getDecorView(), "브랜드 공식 표준 메뉴"));
                assertNotNull(findText(activity.getWindow().getDecorView(), "지점 별로 메뉴가 상이할 수 있습니다."));
                assertNotNull(findText(activity.getWindow().getDecorView(), "내 기록 비교 · 2순위"));
                assertNull(find(activity.getWindow().getDecorView(), view -> view instanceof RestaurantPhotoPanel));
            });
            assertNoLocationOrProviderRequest(host);
        }
    }

    @Test public void legacyExactBranchMenusDoNotAcquireABrandStandardLabel() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(fixture(false, true))) {
            host.onActivity(activity -> {
                assertFalse(state(activity).selected.hasBrandStandardMenus());
                assertEquals("BRANCH_REVIEWED", state(activity).selected.menus.get(0).menuScope);
                assertNull(findTag(activity.getWindow().getDecorView(), "menu-brand-standard"));
                assertNull(findText(activity.getWindow().getDecorView(), "브랜드 공식 표준 메뉴"));
                assertNull(findTag(activity.getWindow().getDecorView(), "menu-brand-variation-note"));
                assertNotNull(findText(activity.getWindow().getDecorView(), "확인된 메뉴 참고"));
            });
            assertNoLocationOrProviderRequest(host);
        }
    }

    @Test public void noUsefulSelectionKeepsOrdinaryMenusWithoutARedundantComparisonPanel() {
        JsonObject data = fixture(false, true);
        JsonObject empty = comparison(); empty.addProperty("status", "NO_USEFUL_SELECTION");
        empty.addProperty("comparedMenuCount", 0); empty.add("rankings", new JsonArray());
        data.add("menuPersonalization", empty);
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(data)) {
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState value = state(activity);
                assertEquals("NO_USEFUL_SELECTION", value.result.menuPersonalization.status);
                assertNoStandaloneComparisonCard(activity.getWindow().getDecorView());
                assertNotNull(findText(activity.getWindow().getDecorView(), "열량 450.5 kcal"));
                assertNull(findText(activity.getWindow().getDecorView(), "지금은 메뉴를 비교할 수 없어요. 식당 검색과 공식 메뉴 정보는 계속 이용할 수 있어요."));
                assertNull(findTag(activity.getWindow().getDecorView(), "menu-personalization-priority"));
                SurfaceSnapshot surface = new SurfaceSnapshot(activity);
                value.aiResult = NearbyRestaurantsActivity.MenuComparisonResult.parse(empty, value.comparisonRefs());
                value.aiStage = NearbyRestaurantsActivity.AiStage.NO_USEFUL_SELECTION; value.emitAi(); surface.assertUnchanged(activity);
                assertEquals(2, value.aiResult.inputMenuCount); assertTrue(value.aiResult.rankings.isEmpty());
                assertNoStandaloneComparisonCard(activity.getWindow().getDecorView());
                assertNotNull(findText(activity.getWindow().getDecorView(), "열량 450.5 kcal"));
                assertNull(findTag(activity.getWindow().getDecorView(), "menu-comparison-priority"));
            });
            assertNoLocationOrProviderRequest(host);
        }
    }

    @Test public void menuNameComparisonKeepsUnknownNutritionAndTheExistingResultSurface() {
        JsonObject data = fixture(false, true);
        for (com.google.gson.JsonElement item : data.getAsJsonArray("restaurants")) {
            JsonObject menu = item.getAsJsonObject().getAsJsonArray("recommendedMenus").get(0).getAsJsonObject();
            menu.addProperty("portionStatus", "UNKNOWN"); menu.add("portion", com.google.gson.JsonNull.INSTANCE);
            menu.addProperty("nutritionStatus", "UNAVAILABLE"); menu.add("nutritionSourceUrl", com.google.gson.JsonNull.INSTANCE);
            for (String key : new String[]{"calories", "carbohydrate", "protein", "fat"}) menu.add(key, com.google.gson.JsonNull.INSTANCE);
        }
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(data)) {
            onView(withTagValue(is((Object) "restaurant-menu-comparison"))).check(androidx.test.espresso.assertion.ViewAssertions.doesNotExist());
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState value = state(activity);
                SurfaceSnapshot surface = new SurfaceSnapshot(activity);
                assertEquals(2, value.comparisonRefs().size());
                JsonObject result = comparison();
                for (com.google.gson.JsonElement item : result.getAsJsonArray("rankings")) {
                    JsonObject selection = item.getAsJsonObject(); selection.addProperty("comparisonBasis", "MENU_NAME");
                    JsonArray reasons = new JsonArray(); reasons.add("메뉴명만 참고한 화면 검증용 선택 이유 · 실제 건강 조언 아님");
                    reasons.add("영양 수치와 분량을 추정하지 않는 검증용 설명입니다."); selection.add("reasons", reasons);
                }
                value.aiResult = NearbyRestaurantsActivity.MenuComparisonResult.parse(result, value.comparisonRefs());
                assertEquals("COMPARED", value.aiResult.status);
                value.aiStage = NearbyRestaurantsActivity.AiStage.COMPARED; value.emitAi(); surface.assertUnchanged(activity);
                assertNotNull(findText(activity.getWindow().getDecorView(), "메뉴명 기준 참고 · 2순위"));
                assertNull(findTag(activity.getWindow().getDecorView(), "menu-comparison-basis-note"));
                assertNotNull(findText(activity.getWindow().getDecorView(), "분량 미공개"));
                assertNotNull(findText(activity.getWindow().getDecorView(), "영양 정보 미공개 · 메뉴명 참고"));
                assertNull(findText(activity.getWindow().getDecorView(), "열량 미확인"));
                assertNull(findText(activity.getWindow().getDecorView(), "탄수화물 미확인 · 단백질 미확인 · 지방 미확인"));
                assertNull(findText(activity.getWindow().getDecorView(), "열량 0 kcal"));
                assertNotNull(findText(activity.getWindow().getDecorView(), "메뉴 출처 보기"));
                assertEquals("fixture-first", value.selected.placeId);
                assertTrue(Double.isNaN(value.result.places.get(0).menus.get(0).calories));
                assertEquals("", value.result.places.get(0).menus.get(0).nutritionSourceUrl);
                assertNull(value.aiRequest);
            });
            assertNoLocationOrProviderRequest(host);
        }
    }

    @Test public void unlinkedMenuDataIsNotDescribedAsTheRestaurantHavingNoMenu() {
        JsonObject data = fixture(false, false);
        for (com.google.gson.JsonElement item : data.getAsJsonArray("restaurants"))
            item.getAsJsonObject().add("recommendedMenus", new JsonArray());
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(data)) {
            host.onActivity(activity -> {
                assertNull(findTag(activity.getWindow().getDecorView(), "restaurant-menu-comparison"));
                assertNull(findTag(activity.getWindow().getDecorView(), "restaurant-meal-guidance"));
                assertNull(findText(activity.getWindow().getDecorView(), "메뉴별 영양 정보가 확인되지 않았어요."));
                assertEquals(2, state(activity).result.places.size());
            });
            assertNoLocationOrProviderRequest(host);
        }
    }

    @Test public void comparisonWithoutAnAccountFailsClosedAndKeepsSearchVisible() {
        SurfaceSnapshot[] surface = {null};
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(fixture(false, true))) {
            host.onActivity(activity -> surface[0] = new SurfaceSnapshot(activity));
            host.onActivity(activity -> state(activity).compareMenus(HealthGateway.get(activity)));
            onView(withText("동의하고 비교")).check(androidx.test.espresso.assertion.ViewAssertions.doesNotExist());
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState value = state(activity);
                assertEquals(NearbyRestaurantsActivity.AiStage.ERROR, value.aiStage);
                assertFalse(value.aiConsented); assertNull(value.aiRequest);
                assertEquals(NearbyRestaurantsActivity.Stage.RESULTS, value.stage);
                assertEquals(2, value.result.places.size());
                assertNotNull(findText(activity.getWindow().getDecorView(), "화면 검증용 공식 메뉴 1 · 실제 추천 아님"));
                assertTrue(value.aiError.contains("로그인"));
                surface[0].assertUnchanged(activity);
            });
            onView(withTagValue(is((Object) "restaurant-menu-comparison"))).check(androidx.test.espresso.assertion.ViewAssertions.doesNotExist());
            assertNoLocationOrProviderRequest(host);
        }
    }

    @Test public void transmissionSettingsExplainOptionalAgreementWithoutGrantingAnything() {
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(fixture(false, true))) {
            onView(withTagValue(is((Object) "restaurant-meal-guidance-settings"))).perform(scrollTo(), click());
            onView(withText(containsString("맞춤 추천은 로그인한 뒤 사용할 수 있어요."))).inRoot(isDialog()).check(matches(isDisplayed()));
            onView(withText(containsString("식당 검색은 계속 이용할 수 있어요."))).inRoot(isDialog()).check(matches(isDisplayed()));
            onView(withId(android.R.id.button1)).inRoot(isDialog()).perform(scrollTo(), click());
            host.onActivity(activity -> {
                assertEquals(NearbyRestaurantsActivity.Stage.RESULTS, state(activity).stage);
                assertFalse(state(activity).aiConsented);
            });
            assertNoLocationOrProviderRequest(host);
        }
    }

    @Test public void stoppingSyntheticComparisonKeepsSearchWithoutRecreatingRemovedControls() {
        FixtureCall pending = new FixtureCall(); int[] generation = {0};
        SurfaceSnapshot[] surface = {null};
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(fixture(false, true))) {
            host.onActivity(activity -> {
                surface[0] = new SurfaceSnapshot(activity);
                NearbyRestaurantsActivity.NearbyState value = state(activity);
                value.aiStage = NearbyRestaurantsActivity.AiStage.COMPARING; value.aiRequest = pending;
                generation[0] = value.aiGeneration; value.emitAi(); surface[0].assertUnchanged(activity);
            });
            host.onActivity(activity -> state(activity).stopPendingComparison());
            assertTrue(pending.isCanceled());
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState value = state(activity);
                assertEquals(NearbyRestaurantsActivity.AiStage.STOPPED, value.aiStage);
                assertTrue(value.aiGeneration > generation[0]); assertNull(value.aiRequest);
                assertEquals(NearbyRestaurantsActivity.Stage.RESULTS, value.stage);
                assertEquals("fixture-first", value.selected.placeId);
                assertEquals(2, value.result.places.size());
                surface[0].assertUnchanged(activity);
            });
            onView(withTagValue(is((Object) "restaurant-menu-comparison"))).check(androidx.test.espresso.assertion.ViewAssertions.doesNotExist());
            assertNoLocationOrProviderRequest(host);
        }
    }

    @Test public void aPreviewMenuNeverReceivesAnAiAnnotationWhenAnotherMenuIsComparable() {
        JsonObject data = fixture(false, true);
        data.getAsJsonArray("restaurants").get(0).getAsJsonObject().getAsJsonArray("recommendedMenus")
                .get(0).getAsJsonObject().addProperty("developmentPreview", true);
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(data)) {
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState value = state(activity);
                SurfaceSnapshot surface = new SurfaceSnapshot(activity);
                assertEquals(java.util.Collections.singletonList(ref(2)), value.comparisonRefs());
                JsonObject result = comparison(); result.addProperty("inputMenuCount", 1); result.addProperty("comparedMenuCount", 1);
                result.getAsJsonArray("rankings").remove(1);
                value.aiResult = NearbyRestaurantsActivity.MenuComparisonResult.parse(result, value.comparisonRefs());
                assertEquals("COMPARED", value.aiResult.status);
                value.aiStage = NearbyRestaurantsActivity.AiStage.COMPARED; value.emitAi(); surface.assertUnchanged(activity);
                assertNotNull(findTag(activity.getWindow().getDecorView(), "menu-development-preview"));
                assertNull(findTag(activity.getWindow().getDecorView(), "menu-comparison-priority"));
                assertTrue(value.selectPlace(1)); value.emit();
                assertNotNull(findText(activity.getWindow().getDecorView(), "내 기록 비교 · 1순위"));
                assertEquals("fixture-first", value.result.places.get(0).placeId);
            });
            assertNoLocationOrProviderRequest(host);
        }
    }

    @Test public void leavingTheScreenCancelsTheIndependentRequestAndDoesNotRestartOnResume() {
        FixtureCall pending = new FixtureCall();
        int[] previousGeneration = {0};
        try (ActivityScenario<NearbyRestaurantsActivity> host = show(fixture(false, true))) {
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState value = state(activity);
                value.aiStage = NearbyRestaurantsActivity.AiStage.COMPARING;
                value.aiRequest = pending;
                previousGeneration[0] = value.aiGeneration;
                value.emitAi();
            });
            host.moveToState(Lifecycle.State.CREATED);
            assertTrue(pending.isCanceled());
            host.moveToState(Lifecycle.State.RESUMED);
            host.onActivity(activity -> {
                NearbyRestaurantsActivity.NearbyState value = state(activity);
                assertTrue(value.aiGeneration > previousGeneration[0]);
                assertEquals(NearbyRestaurantsActivity.AiStage.STOPPED, value.aiStage);
                assertNull(value.aiRequest);
                assertTrue(value.aiResult.rankings.isEmpty());
                assertEquals(NearbyRestaurantsActivity.Stage.RESULTS, value.stage);
                assertFalse(value.initialSearchPending);
            });
            assertNoLocationOrProviderRequest(host);
        }
    }

    private ActivityScenario<NearbyRestaurantsActivity> show(JsonObject fixture) {
        ActivityScenario<NearbyRestaurantsActivity> host = ActivityScenario.launch(NearbyRestaurantsActivity.class);
        host.onActivity(activity -> {
            NearbyRestaurantsActivity.NearbyState value = state(activity);
            value.consented = true; // In-memory fixture only; no permission or agreement action.
            value.initialSearchPending = false;
            value.stage = NearbyRestaurantsActivity.Stage.RESULTS;
            value.result = NearbyRestaurantsActivity.PlacesResult.parse(fixture);
            value.selected = value.result.places.get(0);
            value.aiForeground = true;
            value.emit();
            addFixtureBanner(activity);
            assertNoStandaloneComparisonCard(activity.getWindow().getDecorView());
        });
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        return host;
    }

    private void clearTestConsent() {
        if (consentContext != null) assertTrue(consentContext.getSharedPreferences(NearbyLocationConsent.PREFERENCES,
                Context.MODE_PRIVATE).edit().clear().commit());
    }
    private static NearbyRestaurantsActivity.NearbyState state(NearbyRestaurantsActivity activity) {
        return new ViewModelProvider(activity).get(NearbyRestaurantsActivity.NearbyState.class);
    }
    private static JsonObject fixture(boolean preview, boolean includeRefs) {
        JsonObject response = new JsonObject();
        response.addProperty("ranking", "POPULARITY");
        response.addProperty("provider", "SYNTHETIC_LAYOUT_NOT_A_PROVIDER_RESPONSE");
        JsonArray places = new JsonArray();
        for (int index = 1; index <= 2; index++) {
            JsonObject place = new JsonObject();
            place.addProperty("placeId", index == 1 ? "fixture-first" : "fixture-second");
            place.addProperty("name", "화면 검증용 식당 " + index + " · 실제 추천 아님");
            place.addProperty("distanceMeters", index == 1 ? 900 : 80);
            place.addProperty("menuAvailability", "AVAILABLE");
            JsonObject menu = new JsonObject();
            menu.addProperty("menuId", "fixture-menu-" + index);
            menu.addProperty("name", "화면 검증용 공식 메뉴 " + index + " · 실제 추천 아님");
            menu.addProperty("portion", "검증용 1인분");
            menu.addProperty("nutritionStatus", "PARTIAL");
            menu.addProperty("calories", 450.5); menu.addProperty("protein", 25.5);
            menu.addProperty("sourceUrl", "https://menu.example.invalid/fixture");
            menu.addProperty("checkedAt", LocalDate.now().toString());
            menu.addProperty("expiresAt", LocalDate.now().plusDays(30).toString());
            menu.addProperty("developmentPreview", preview);
            if (includeRefs || preview) menu.addProperty("comparisonRef", ref(index));
            JsonArray menus = new JsonArray(); menus.add(menu); place.add("recommendedMenus", menus);
            places.add(place);
        }
        response.add("restaurants", places);
        return response;
    }
    private static JsonObject comparison() {
        JsonObject result = new JsonObject(); result.addProperty("status", "COMPARED"); result.addProperty("provider", "OPENAI");
        result.addProperty("inputMenuCount", 2); result.addProperty("comparedMenuCount", 2);
        JsonArray rankings = new JsonArray();
        for (int id : new int[]{2, 1}) {
            JsonObject selection = new JsonObject(); selection.addProperty("comparisonRef", ref(id));
            JsonArray reasons = new JsonArray();
            reasons.add("화면 검증용 선택 이유 · 실제 건강 조언 아님");
            for (int index = 1; index <= 3; index++) reasons.add("공식 영양 근거 " + index);
            reasons.add("공식 영양 근거 4 · <b>서버 문자열은 문자 그대로 표시</b>");
            selection.add("reasons", reasons);
            JsonArray limitations = new JsonArray(); limitations.add("일부 영양 항목은 미확인인 검증용 자료입니다.");
            selection.add("limitations", limitations); rankings.add(selection);
        }
        result.add("rankings", rankings); return result;
    }
    private static JsonObject explanation(String type, String summary) {
        JsonObject result = new JsonObject(); result.addProperty("type", type); result.addProperty("summary", summary);
        JsonArray tradeoffs = new JsonArray();
        tradeoffs.add("검증용 한계 1 · 실제 건강 조언 아님"); tradeoffs.add("검증용 한계 2 · 실제 건강 조언 아님");
        result.add("tradeoffs", tradeoffs); return result;
    }
    private static String ref(int id) { return String.format(Locale.ROOT, "%064x", id); }
    private static View findTag(View root, String tag) { return find(root, view -> tag.equals(view.getTag())); }
    private static View findText(View root, String text) {
        return find(root, view -> view instanceof TextView && text.contentEquals(((TextView) view).getText()));
    }
    private static void assertNoStandaloneComparisonCard(View root) {
        for (String tag : new String[]{"restaurant-menu-comparison-section", "restaurant-menu-comparison",
                "restaurant-menu-comparison-status", "restaurant-menu-comparison-enable", "restaurant-menu-comparison-cancel"})
            assertNull("Removed comparison controls must not return on result or AI updates: " + tag, findTag(root, tag));
        assertNull(findText(root, "내 기록으로 메뉴 비교"));
        assertNull(findTag(root, "restaurant-menu-comparison-settings"));
        assertNull(findText(root, "메뉴 비교 전송 설정"));
        assertNull(findText(root, "식사 선택 안내 전송 설정"));
        assertEquals("Only the existing automatic purpose has a settings entry", 1,
                countTag(root, "restaurant-meal-guidance-settings"));
        assertEquals(1, countText(root, "맞춤 식당·메뉴 추천"));
    }
    private static int countText(View root, String text) {
        int count = root instanceof TextView && text.contentEquals(((TextView) root).getText()) ? 1 : 0;
        if (root instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) root;
            for (int index = 0; index < group.getChildCount(); index++) count += countText(group.getChildAt(index), text);
        }
        return count;
    }
    private static void awaitMenuPosition(String expected) {
        onView(withTagValue(is((Object) "menu-card-position"))).perform(new ViewAction() {
            @Override public Matcher<View> getConstraints() { return isAssignableFrom(TextView.class); }
            @Override public String getDescription() { return "wait for the selected menu transition"; }
            @Override public void perform(UiController controller, View view) {
                long deadline = SystemClock.uptimeMillis() + 1800;
                while (!expected.contentEquals(((TextView) view).getText()) && SystemClock.uptimeMillis() < deadline)
                    controller.loopMainThreadForAtLeast(20);
                assertEquals(expected, ((TextView) view).getText().toString());
            }
        });
    }
    private static int countTag(View root, String tag) {
        int count = tag.equals(root.getTag()) ? 1 : 0;
        if (root instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) root;
            for (int index = 0; index < group.getChildCount(); index++) count += countTag(group.getChildAt(index), tag);
        }
        return count;
    }
    private static View find(View root, java.util.function.Predicate<View> predicate) {
        ArrayDeque<View> pending = new ArrayDeque<>(); pending.add(root);
        while (!pending.isEmpty()) {
            View view = pending.removeFirst();
            if (predicate.test(view)) return view;
            if (view instanceof ViewGroup) for (int index = 0; index < ((ViewGroup) view).getChildCount(); index++)
                pending.add(((ViewGroup) view).getChildAt(index));
        }
        return null;
    }
    private static void assertNoLocationOrProviderRequest(ActivityScenario<NearbyRestaurantsActivity> host) {
        host.onActivity(activity -> {
            assertNull(state(activity).request); assertNull(state(activity).aiRequest);
            assertTrue(Double.isNaN(state(activity).latitude)); assertTrue(Double.isNaN(state(activity).longitude));
            assertFalse(HealthGateway.get(activity).hasSession()); assertFalse(HealthGateway.get(activity).hasMenuComparisonConsent());
            assertNoStandaloneComparisonCard(activity.getWindow().getDecorView());
            for (String field : new String[]{"locationAttempt", "mapView"}) {
                try { Field declared = NearbyRestaurantsActivity.class.getDeclaredField(field); declared.setAccessible(true); assertNull(declared.get(activity)); }
                catch (ReflectiveOperationException problem) { throw new AssertionError(problem); }
            }
            assertFalse(new NearbyLocationConsent(activity).isGranted());
        });
    }
    private static void assertReadable(String label) {
        onView(withText(label)).perform(scrollTo()).check(matches(isDisplayed())).check((view, missing) -> {
            if (missing != null) throw missing;
            TextView text = (TextView) view; assertNotNull(text.getLayout());
            for (int line = 0; line < text.getLayout().getLineCount(); line++)
                assertEquals("Menu names must not be ellipsized by comparison annotations", 0, text.getLayout().getEllipsisCount(line));
        });
    }
    private static void openFullMenuEvidence() {
        onView(withTagValue(is((Object) "menu-detail-evidence-body"))).inRoot(isDialog())
                .check(matches(withEffectiveVisibility(Visibility.GONE)));
        onView(withTagValue(is((Object) "menu-detail-evidence-toggle"))).inRoot(isDialog()).perform(scrollTo(), click());
        onView(withTagValue(is((Object) "menu-detail-evidence-body"))).inRoot(isDialog())
                .check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
    }
    private static void assertFullMenuEvidenceContains(String expected) {
        onView(withTagValue(is((Object) "menu-detail-evidence-body"))).inRoot(isDialog()).check((view, missing) -> {
            if (missing != null) throw missing;
            assertTrue("Original validated facts must remain accessible after opening the evidence", view instanceof TextView);
            assertTrue("No validated fact or caution may be lost while compacting the sheet",
                    ((TextView) view).getText().toString().contains(expected));
        });
    }
    private static void addFixtureBanner(NearbyRestaurantsActivity activity) {
        View scrollView = find(activity.getWindow().getDecorView(), view -> view instanceof ScrollView);
        assertNotNull(scrollView); ScrollView scroll = (ScrollView) scrollView;
        FrameLayout root = (FrameLayout) scroll.getParent();
        TextView banner = DesignUi.text(activity, BANNER, 12, DesignUi.INK, true);
        banner.setGravity(Gravity.CENTER); banner.setBackgroundColor(DesignUi.PEACH);
        banner.setPadding(DesignUi.dp(activity, 8), DesignUi.dp(activity, 8), DesignUi.dp(activity, 8), DesignUi.dp(activity, 8));
        ViewCompat.setAccessibilityHeading(banner, true);
        root.addView(banner, new FrameLayout.LayoutParams(-1, DesignUi.dp(activity, 44), Gravity.TOP));
        scroll.setPadding(scroll.getPaddingLeft(), DesignUi.dp(activity, 48), scroll.getPaddingRight(), scroll.getPaddingBottom());
        scroll.setClipToPadding(true);
    }
    /** Proves AI updates annotate the existing result surface instead of rebuilding it. */
    private static final class SurfaceSnapshot {
        private final Object mapSection, cardDeck, cardSection, radiusSlider, photoPanels;
        private final View selectedCard;
        private final NearbyRestaurantsActivity.PlacesResult places;
        SurfaceSnapshot(NearbyRestaurantsActivity activity) {
            mapSection = field(activity, "mapSection"); cardDeck = field(activity, "cardDeck");
            cardSection = field(activity, "cardSection"); radiusSlider = field(activity, "radiusSlider");
            photoPanels = field(activity, "photoPanels");
            selectedCard = findTag(activity.getWindow().getDecorView(), "restaurant-swipe-card");
            places = state(activity).result;
            assertNotNull(mapSection); assertNotNull(cardDeck); assertNotNull(cardSection); assertNotNull(radiusSlider);
            assertNotNull(selectedCard);
            View map = (View) mapSection, cards = (View) cardSection;
            assertSame("Map and restaurant cards remain on one surface", map.getParent(), cards.getParent());
            ViewGroup page = (ViewGroup) map.getParent();
            assertEquals("Cards must follow the map without a comparison panel between them",
                    page.indexOfChild(map) + 1, page.indexOfChild(cards));
            assertNoStandaloneComparisonCard(activity.getWindow().getDecorView());
            assertTrue("No photo fixture may enqueue a provider request", ((java.util.List<?>) photoPanels).isEmpty());
        }
        void assertUnchanged(NearbyRestaurantsActivity activity) {
            assertSame("AI updates must preserve the existing map section", mapSection, field(activity, "mapSection"));
            assertSame("AI updates must preserve swipe selection and the deck", cardDeck, field(activity, "cardDeck"));
            assertSame(cardSection, field(activity, "cardSection")); assertSame(radiusSlider, field(activity, "radiusSlider"));
            assertNoStandaloneComparisonCard(activity.getWindow().getDecorView());
            assertSame(selectedCard, findTag(activity.getWindow().getDecorView(), "restaurant-swipe-card"));
            assertSame(places, state(activity).result);
            assertSame(photoPanels, field(activity, "photoPanels"));
            assertTrue(((java.util.List<?>) photoPanels).isEmpty());
        }
        private static Object field(NearbyRestaurantsActivity activity, String name) {
            try { Field field = NearbyRestaurantsActivity.class.getDeclaredField(name); field.setAccessible(true); return field.get(activity); }
            catch (ReflectiveOperationException problem) { throw new AssertionError(problem); }
        }
    }
    private static final class FixtureCall implements Call<JsonObject> {
        private final AtomicBoolean cancelled = new AtomicBoolean();
        @Override public Response<JsonObject> execute() { throw new AssertionError("No HTTP in comparison rendering tests"); }
        @Override public void enqueue(Callback<JsonObject> callback) { throw new AssertionError("No HTTP in comparison rendering tests"); }
        @Override public boolean isExecuted() { return false; }
        @Override public void cancel() { cancelled.set(true); }
        @Override public boolean isCanceled() { return cancelled.get(); }
        @Override public Call<JsonObject> clone() { return new FixtureCall(); }
        @Override public Request request() { return new Request.Builder().url("https://fixture.example.invalid/menu-comparison").build(); }
        @Override public Timeout timeout() { return new Timeout(); }
    }
}
