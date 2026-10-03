package com.daniel.health.morrow;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.time.LocalDate;
import org.junit.Test;
import static org.junit.Assert.*;

/** Synthetic metadata only: no location requests, sessions, Google calls, or health persistence. */
public final class PersonalDiningDataTest {
    private JsonObject json(String value) { return JsonParser.parseString(value).getAsJsonObject(); }
    private JsonObject menu() {
        JsonObject menu = json("{\"menuId\":\"fixture\",\"name\":\"샘플 메뉴\",\"portion\":\"1회\",\"nutritionStatus\":\"SOURCE_REPORTED\","
                + "\"sourceUrl\":\"https://menu.example/nutrition\",\"calories\":400,\"carbohydrate\":40,\"protein\":25,\"fat\":15,\"reasons\":[\"샘플 근거\"]}");
        menu.addProperty("checkedAt", LocalDate.now().minusDays(1).toString());
        menu.addProperty("expiresAt", LocalDate.now().plusDays(30).toString());
        return menu;
    }

    @Test public void personalizedRankingPreservesServerOrderInsteadOfResortingByDistance() {
        NearbyRestaurantsActivity.PlacesResult result = NearbyRestaurantsActivity.PlacesResult.parse(json(
                "{\"ranking\":\"PERSONALIZED_MENU_REFERENCE\",\"restaurants\":[{\"name\":\"먼 메뉴 참고 식당\",\"distanceMeters\":800},"
                        + "{\"name\":\"가까운 식당\",\"distanceMeters\":100}]}"));
        assertEquals("먼 메뉴 참고 식당", result.places.get(0).name);
        assertEquals("PERSONALIZED_MENU_REFERENCE", result.ranking);
    }

    @Test public void unrecordedFoodIsUnknownEvenWhenAnIncompatibleServerIncludesZeroTotals() {
        NearbyRestaurantsActivity.TodayRecords today = new NearbyRestaurantsActivity.TodayRecords(json(
                "{\"foodRecorded\":false,\"foodRecordCount\":0,\"calories\":0,\"protein\":0,\"exerciseRecorded\":false,\"exerciseMinutes\":0}"));
        assertEquals(Boolean.FALSE, today.foodRecorded);
        assertTrue(Double.isNaN(today.calories)); assertTrue(Double.isNaN(today.protein));
        assertTrue(Double.isNaN(today.exerciseMinutes));
    }

    @Test public void missingPartialAndNegativeValuesAreNotInventedAsZero() {
        NearbyRestaurantsActivity.TodayRecords today = new NearbyRestaurantsActivity.TodayRecords(json(
                "{\"foodRecorded\":true,\"calories\":null,\"carbohydrate\":30,\"protein\":-1}"));
        assertTrue(Double.isNaN(today.calories)); assertTrue(Double.isNaN(today.protein)); assertTrue(Double.isNaN(today.fat));
        assertEquals(30, today.carbohydrate, 0);
        NearbyRestaurantsActivity.RecentRecords recent = new NearbyRestaurantsActivity.RecentRecords(json(
                "{\"foodRecordedDays\":0,\"averageCaloriesPerRecordedDay\":0}"));
        assertTrue(Double.isNaN(recent.averageCalories));
    }

    @Test public void personalizationIsDetachedFromMutableResponseAndHasImmutableNotes() {
        JsonObject response = json("{\"personalization\":{\"status\":\"READY\",\"dailyCalorieGoal\":2100,\"guidance\":[\"원래 안내\"],"
                + "\"today\":{\"foodRecorded\":true,\"calories\":500},\"recent\":{\"foodRecordedDays\":2,\"averageProteinPerRecordedDay\":55}}}");
        NearbyRestaurantsActivity.Personalization copy = NearbyRestaurantsActivity.PlacesResult.parse(response).personalization;
        response.getAsJsonObject("personalization").getAsJsonObject("today").addProperty("calories", 9999);
        assertEquals(500, copy.today.calories, 0); assertEquals(55, copy.recent.averageProtein, 0);
        try { copy.guidance.clear(); fail("Guidance must be immutable"); } catch (UnsupportedOperationException expected) { }
    }

    @Test public void sourcedCurrentMenuRetainsNumbersWhilePartialNullRemainsUnknown() {
        JsonObject data = menu();
        NearbyRestaurantsActivity.Menu full = NearbyRestaurantsActivity.Menu.parse(data);
        assertNotNull(full); assertTrue(full.completeNutrition()); assertEquals(400, full.calories, 0);
        data.addProperty("nutritionStatus", "PARTIAL"); data.add("calories", com.google.gson.JsonNull.INSTANCE);
        NearbyRestaurantsActivity.Menu partial = NearbyRestaurantsActivity.Menu.parse(data);
        assertNotNull(partial); assertFalse(partial.completeNutrition()); assertTrue(Double.isNaN(partial.calories));
        assertEquals(25, partial.protein, 0);
    }

    @Test public void unknownNutritionDoesNotExposeAccidentalNumericValues() {
        JsonObject data = menu(); data.addProperty("nutritionStatus", "UNAVAILABLE");
        NearbyRestaurantsActivity.Menu parsed = NearbyRestaurantsActivity.Menu.parse(data);
        assertNotNull(parsed); assertTrue(Double.isNaN(parsed.calories)); assertTrue(Double.isNaN(parsed.protein));
    }

    @Test public void expiredFutureUncheckedOrUnsafeMenusAreNotShownAsVerified() {
        JsonObject expired = menu(); expired.addProperty("expiresAt", LocalDate.now().minusDays(1).toString());
        assertNull(NearbyRestaurantsActivity.Menu.parse(expired));
        JsonObject future = menu(); future.addProperty("checkedAt", LocalDate.now().plusDays(1).toString());
        assertNull(NearbyRestaurantsActivity.Menu.parse(future));
        JsonObject missing = menu(); missing.remove("checkedAt");
        assertNull(NearbyRestaurantsActivity.Menu.parse(missing));
        JsonObject noPortion = menu(); noPortion.addProperty("portion", " ");
        assertNull(NearbyRestaurantsActivity.Menu.parse(noPortion));
        JsonObject unsafe = menu(); unsafe.addProperty("sourceUrl", "javascript:alert(1)");
        assertNull(NearbyRestaurantsActivity.Menu.parse(unsafe));
    }
}
