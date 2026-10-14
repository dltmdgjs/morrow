package com.daniel.health.morrow;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonArray;
import java.time.LocalDate;
import org.junit.Test;
import static org.junit.Assert.*;

/** Detached synthetic response parsing, no account, location, provider or Android preferences. */
public final class MealGuidanceUiDataTest {
    private static JsonObject json(String value) { return JsonParser.parseString(value).getAsJsonObject(); }
    @Test public void guidedCategoryOrderIsPreservedAndMenusAreNotRequired() {
        NearbyRestaurantsActivity.PlacesResult value = NearbyRestaurantsActivity.PlacesResult.parse(fixture("READY"));
        assertTrue(value.mealGuidance.ready()); assertEquals("이번엔 식사 구성을 살펴보세요", value.mealGuidance.summary);
        assertEquals("far", value.places.get(0).placeId); assertEquals("near", value.places.get(1).placeId);
        NearbyRestaurantsActivity.Place place = value.places.get(0);
        assertEquals("TYPE_GUIDANCE", place.recommendationBasis); assertEquals("DISCOVERY_ONLY", place.recommendationTier);
        assertEquals(1, place.orderingTips.size()); assertTrue(place.menus.isEmpty());
        assertEquals("최근 기록을 참고한 유형입니다", place.recommendationReasons.get(0));
    }
    @Test public void withdrawalClearsTypeGuidanceReasonsAndTipsWhileKeepingTheRestaurantSurface() {
        NearbyRestaurantsActivity.PlacesResult original = NearbyRestaurantsActivity.PlacesResult.parse(fixture("READY"));
        NearbyRestaurantsActivity.PlacesResult ordinary = original.withoutMealGuidance();
        assertFalse(ordinary.mealGuidance.ready()); assertEquals("DISTANCE", ordinary.ranking);
        assertEquals(2, ordinary.places.size()); assertEquals("near", ordinary.places.get(0).placeId);
        assertEquals("far", ordinary.places.get(1).placeId);
        assertEquals("GENERAL_DISCOVERY", ordinary.places.get(1).recommendationBasis);
        assertTrue(ordinary.places.get(1).recommendationReasons.isEmpty()); assertTrue(ordinary.places.get(1).orderingTips.isEmpty());
    }
    @Test public void missingOrUnavailableGuidanceLeavesOrdinaryExplorationAvailable() {
        assertFalse(NearbyRestaurantsActivity.MealGuidance.parse(null).ready());
        NearbyRestaurantsActivity.PlacesResult unavailable = NearbyRestaurantsActivity.PlacesResult.parse(fixture("UNAVAILABLE"));
        assertFalse(unavailable.mealGuidance.ready()); assertEquals(2, unavailable.places.size());
        assertTrue(unavailable.mealGuidance.fallbackSummary().contains("계속 둘러볼"));
        NearbyRestaurantsActivity.MealGuidance missing = NearbyRestaurantsActivity.MealGuidance.parse(json("{\"status\":\"INSUFFICIENT_RECORDS\"}"));
        assertTrue(missing.fallbackSummary().contains("저장 목표를 확인"));
    }
    @Test public void directionOnlyOrEmptySummariesExposeTheSelectedRecordReasonsInsteadOfGenericCopy() {
        JsonObject data = fixture("READY").getAsJsonObject("mealGuidance");
        data.addProperty("summary", "식사 구성 선택");
        assertEquals("최근 기록을 참고해요", NearbyRestaurantsActivity.MealGuidance.parse(data).displaySummary());
        JsonObject exercise = json("{\"id\":\"EXERCISE_RECOVERY\",\"title\":\"운동 후 식사\",\"reason\":\"오늘 운동 40분을 기록해 회복을 위한 식사를 참고해요.\"}");
        data.getAsJsonArray("directions").add(exercise); data.addProperty("summary", "식사 구성 선택 · 운동 후 식사");
        assertEquals("최근 기록을 참고해요 오늘 운동 40분을 기록해 회복을 위한 식사를 참고해요.",
                NearbyRestaurantsActivity.MealGuidance.parse(data).displaySummary());
        data.addProperty("summary", "  ");
        assertEquals("최근 기록을 참고해요 오늘 운동 40분을 기록해 회복을 위한 식사를 참고해요.",
                NearbyRestaurantsActivity.MealGuidance.parse(data).displaySummary());
        data.addProperty("summary", "오늘 식사 기록과 운동 기록을 함께 참고한 별도 요약입니다.");
        assertEquals("오늘 식사 기록과 운동 기록을 함께 참고한 별도 요약입니다.",
                NearbyRestaurantsActivity.MealGuidance.parse(data).displaySummary());
    }
    @Test public void unknownDuplicateOrOversizedDirectionsAreRejectedInsteadOfCreatingFacts() {
        JsonObject data = fixture("READY").getAsJsonObject("mealGuidance");
        data.getAsJsonArray("directions").get(0).getAsJsonObject().addProperty("id", "UNVERIFIED_MENU");
        assertFalse(NearbyRestaurantsActivity.MealGuidance.parse(data).ready());
        data = fixture("READY").getAsJsonObject("mealGuidance");
        data.getAsJsonArray("directions").add(data.getAsJsonArray("directions").get(0).deepCopy());
        assertFalse(NearbyRestaurantsActivity.MealGuidance.parse(data).ready());
        data.getAsJsonArray("directions").add(data.getAsJsonArray("directions").get(0).deepCopy());
        assertFalse(NearbyRestaurantsActivity.MealGuidance.parse(data).ready());
    }
    @Test public void previewOnlyMenusNeverBecomeVerifiedEvidenceAfterWithdrawalOrOlderResponseFallback() {
        JsonObject data = fixture("READY"); JsonObject place = data.getAsJsonArray("restaurants").get(0).getAsJsonObject();
        JsonObject menu = json("{\"name\":\"검토 중인 검증용 메뉴\",\"sourceUrl\":\"https://menu.example.invalid/fixture\","
                + "\"portionStatus\":\"UNKNOWN\",\"portion\":null,\"nutritionStatus\":\"UNAVAILABLE\",\"nutritionSourceUrl\":null,\"developmentPreview\":true}");
        menu.addProperty("checkedAt", LocalDate.now().toString()); menu.addProperty("expiresAt", LocalDate.now().plusDays(30).toString());
        JsonArray menus = new JsonArray(); menus.add(menu); place.add("recommendedMenus", menus); place.addProperty("menuAvailability", "AVAILABLE");
        NearbyRestaurantsActivity.PlacesResult result = NearbyRestaurantsActivity.PlacesResult.parse(data).withoutMealGuidance();
        assertEquals("far", result.places.get(1).placeId);
        assertEquals(1, result.places.get(1).menus.size()); assertTrue(result.places.get(1).menus.get(0).developmentPreview);
        assertEquals("GENERAL_DISCOVERY", result.places.get(1).recommendationBasis); assertEquals("DISCOVERY_ONLY", result.places.get(1).recommendationTier);
        assertTrue(Double.isNaN(result.places.get(1).menus.get(0).calories));
        place.remove("recommendationBasis"); assertEquals("GENERAL_DISCOVERY", NearbyRestaurantsActivity.Place.parse(place).recommendationBasis);
        place.addProperty("recommendationBasis", "VERIFIED_MENU"); assertEquals("GENERAL_DISCOVERY", NearbyRestaurantsActivity.Place.parse(place).recommendationBasis);
    }
    private static JsonObject fixture(String status) {
        return json("{\"ranking\":\"MEAL_GUIDANCE_TYPES\",\"mealGuidance\":{\"status\":\"" + status + "\",\"title\":\"이번 식사 선택\","
                + "\"summary\":\"이번엔 식사 구성을 살펴보세요\",\"directions\":[{\"id\":\"BALANCED_MEAL\",\"title\":\"식사 구성 선택\",\"reason\":\"최근 기록을 참고해요\"}]},"
                + "\"restaurants\":[{\"name\":\"유형 참고 식당\",\"placeId\":\"far\",\"distanceMeters\":900,\"menuAvailability\":\"UNAVAILABLE\","
                + "\"recommendationBasis\":\"TYPE_GUIDANCE\",\"recommendationReasons\":[\"최근 기록을 참고한 유형입니다\"],\"orderingTips\":[\"소스를 따로 받을 수 있다면 양을 조절해 보세요.\"],\"recommendedMenus\":[]},"
                + "{\"name\":\"일반 탐색 식당\",\"placeId\":\"near\",\"distanceMeters\":50,\"recommendationBasis\":\"GENERAL_DISCOVERY\"}]}");
    }
}
