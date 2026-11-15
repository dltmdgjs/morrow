package com.daniel.health.morrow;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.time.LocalDate;
import org.junit.Test;
import static org.junit.Assert.*;

/** Pure parsing/privacy boundary tests: synthetic places only, no device location or Google calls. */
public final class NearbyRestaurantsActivityTest {
    private JsonObject json(String text) { return JsonParser.parseString(text).getAsJsonObject(); }

    private JsonObject menu(String facts) {
        LocalDate today = LocalDate.now();
        return json("{\"menuId\":\"synthetic-menu\",\"name\":\"검증용 식사\","
                + "\"sourceUrl\":\"https://menu.example.invalid/synthetic\","
                + "\"checkedAt\":\"" + today + "\",\"expiresAt\":\"" + today.plusDays(30) + "\","
                + "\"reasons\":[], " + facts + "}");
    }

    @Test public void unpublishedPreviewMenuKeepsNullNutritionAndExplicitNullSource() {
        NearbyRestaurantsActivity.Menu parsed = NearbyRestaurantsActivity.Menu.parse(menu(
                "\"portionStatus\":\"UNKNOWN\",\"portion\":null,\"nutritionStatus\":\"UNAVAILABLE\","
                        + "\"calories\":null,\"carbohydrate\":null,\"protein\":null,\"fat\":null,"
                        + "\"nutritionSourceUrl\":null,\"developmentPreview\":true"));
        assertNotNull(parsed);
        assertEquals("UNKNOWN", parsed.portionStatus);
        assertEquals("", parsed.portion);
        assertEquals("", parsed.nutritionSourceUrl);
        assertTrue(parsed.developmentPreview);
        assertEquals("개발용 · 사용 검토 중", parsed.previewLabel());
        assertEquals("영양 정보 미확인 · 사용 검토 중", parsed.nutritionLabel());
        for (double number : new double[]{parsed.calories, parsed.carbohydrate, parsed.protein, parsed.fat}) {
            assertTrue(Double.isNaN(number));
            assertEquals("미확인", NearbyRestaurantsActivity.known(number, " g"));
        }
        assertFalse(parsed.completeNutrition());
    }

    @Test public void partialPreviewRetainsPublishedDecimalsAndSeparateNutritionSource() {
        NearbyRestaurantsActivity.Menu parsed = NearbyRestaurantsActivity.Menu.parse(menu(
                "\"portionStatus\":\"KNOWN\",\"portion\":\"단품 213g\",\"nutritionStatus\":\"PARTIAL\","
                        + "\"calories\":609.5,\"carbohydrate\":null,\"protein\":30.7,\"fat\":null,"
                        + "\"nutritionSourceUrl\":\"https://nutrition.example.invalid/synthetic\","
                        + "\"developmentPreview\":true"));
        assertNotNull(parsed);
        assertEquals(609.5, parsed.calories, 0.0);
        assertEquals(30.7, parsed.protein, 0.0);
        assertTrue(Double.isNaN(parsed.carbohydrate));
        assertTrue(Double.isNaN(parsed.fat));
        assertFalse(parsed.completeNutrition());
        assertEquals("https://nutrition.example.invalid/synthetic", parsed.nutritionSourceUrl);
        assertEquals("개발용 영양 정보 · 사용 검토 중", parsed.nutritionLabel());
        assertNotEquals("출처에 기재된 영양 정보", parsed.nutritionLabel());
    }

    @Test public void completePreviewStillNeverUsesTheProductionNutritionLabel() {
        NearbyRestaurantsActivity.Menu parsed = NearbyRestaurantsActivity.Menu.parse(menu(
                "\"portionStatus\":\"KNOWN\",\"portion\":\"단품 200g\",\"nutritionStatus\":\"SOURCE_REPORTED\","
                        + "\"calories\":450,\"carbohydrate\":40,\"protein\":25,\"fat\":20,"
                        + "\"developmentPreview\":true"));
        assertNotNull(parsed);
        assertTrue(parsed.completeNutrition());
        assertEquals("개발용 · 사용 검토 중", parsed.previewLabel());
        assertEquals("개발용 영양 정보 · 사용 검토 중", parsed.nutritionLabel());
    }

    @Test public void olderResponsesWithoutPreviewOrNutritionSourceRetainProductionBehavior() {
        // portionStatus is absent too: older production responses still need a real portion.
        NearbyRestaurantsActivity.Menu parsed = NearbyRestaurantsActivity.Menu.parse(menu(
                "\"portion\":\"단품 200g\",\"nutritionStatus\":\"SOURCE_REPORTED\","
                        + "\"calories\":450,\"carbohydrate\":40,\"protein\":25,\"fat\":20"));
        assertNotNull(parsed);
        assertEquals("KNOWN", parsed.portionStatus);
        assertFalse(parsed.developmentPreview);
        assertEquals("", parsed.previewLabel());
        assertEquals(parsed.sourceUrl, parsed.nutritionSourceUrl);
        assertEquals("출처에 기재된 영양 정보", parsed.nutritionLabel());

        JsonObject explicitFalse = menu("\"portion\":\"단품 200g\",\"nutritionStatus\":\"PARTIAL\","
                + "\"calories\":450,\"protein\":25,\"developmentPreview\":false");
        NearbyRestaurantsActivity.Menu partial = NearbyRestaurantsActivity.Menu.parse(explicitFalse);
        assertNotNull(partial);
        assertFalse(partial.developmentPreview);
        assertEquals("일부 영양 정보만 확인", partial.nutritionLabel());
    }

    @Test public void sourceDisclosureKeepsOriginalVerificationDatesAndSeparatesMenuAndNutritionSources() {
        String menuUrl = "https://menu.example.invalid/synthetic";
        String nutritionUrl = "https://nutrition.example.invalid/synthetic";
        JsonObject first = menu("\"portion\":\"단품 200g\",\"nutritionStatus\":\"SOURCE_REPORTED\","
                + "\"calories\":450,\"carbohydrate\":40,\"protein\":25,\"fat\":20");
        first.addProperty("name", "합성 메뉴 A"); first.addProperty("checkedAt", "2026-10-15");
        first.addProperty("nutritionSourceUrl", nutritionUrl);
        JsonObject second = first.deepCopy(); second.addProperty("name", "합성 메뉴 B");
        second.addProperty("checkedAt", "2026-10-22"); second.add("nutritionSourceUrl", com.google.gson.JsonNull.INSTANCE);
        NearbyRestaurantsActivity.Menu a = new NearbyRestaurantsActivity.Menu(first);
        NearbyRestaurantsActivity.Menu b = new NearbyRestaurantsActivity.Menu(second);
        java.util.List<NearbyRestaurantsActivity.Menu> menus = java.util.Arrays.asList(a, b, a);

        assertEquals("합성 메뉴 A · 정보 확인 2026-10-15\n합성 메뉴 B · 정보 확인 2026-10-22",
                NearbyRestaurantsActivity.menuSourceCheckedInformation(menuUrl, menus, false));
        assertEquals("합성 메뉴 A · 정보 확인 2026-10-15",
                NearbyRestaurantsActivity.menuSourceCheckedInformation(nutritionUrl, menus, true));
        assertEquals("", NearbyRestaurantsActivity.menuSourceCheckedInformation(menuUrl, menus, true));
        assertEquals("", NearbyRestaurantsActivity.menuSourceCheckedInformation("https://other.example.invalid/source", menus, false));
        assertEquals("2026-10-15", a.checkedAt); assertEquals("2026-10-22", b.checkedAt);
        assertEquals(menuUrl, a.sourceUrl); assertEquals(nutritionUrl, a.nutritionSourceUrl);
        assertEquals("", b.nutritionSourceUrl);
    }

    @Test public void sourceDisclosureDoesNotInventDatesOrAcceptUnsafeLinks() {
        JsonObject input = menu("\"portionStatus\":\"UNKNOWN\",\"portion\":null,"
                + "\"nutritionStatus\":\"UNAVAILABLE\",\"nutritionSourceUrl\":null");
        input.addProperty("checkedAt", "not-a-date");
        java.util.List<NearbyRestaurantsActivity.Menu> menus = java.util.Collections.singletonList(new NearbyRestaurantsActivity.Menu(input));
        assertEquals("", NearbyRestaurantsActivity.menuSourceCheckedInformation("javascript:alert(1)", menus, false));
        assertEquals("", NearbyRestaurantsActivity.menuSourceCheckedInformation("https://menu.example.invalid/synthetic", menus, false));
        assertEquals("", NearbyRestaurantsActivity.menuSourceCheckedInformation("https://menu.example.invalid/synthetic", null, false));
        assertEquals("not-a-date", menus.get(0).checkedAt);
    }

    @Test public void invalidSuppliedNutritionSourcesAndPreviewMarkersFailClosed() {
        JsonObject input = menu("\"portionStatus\":\"UNKNOWN\",\"portion\":null,"
                + "\"nutritionStatus\":\"UNAVAILABLE\",\"nutritionSourceUrl\":null");
        assertNotNull(NearbyRestaurantsActivity.Menu.parse(input));
        for (String invalid : new String[]{"javascript:alert(1)", "http://menu.example.invalid/menu",
                "https://user:secret@menu.example.invalid/menu", ""}) {
            input.addProperty("nutritionSourceUrl", invalid);
            assertNull(NearbyRestaurantsActivity.Menu.parse(input));
        }
        input.add("nutritionSourceUrl", json("{}"));
        assertNull(NearbyRestaurantsActivity.Menu.parse(input));
        input.add("nutritionSourceUrl", json("{\"value\":null}").get("value"));
        input.addProperty("developmentPreview", "true");
        assertNull(NearbyRestaurantsActivity.Menu.parse(input));
        input.addProperty("developmentPreview", 1);
        assertNull(NearbyRestaurantsActivity.Menu.parse(input));
        input.add("developmentPreview", json("{\"value\":null}").get("value"));
        assertNull(NearbyRestaurantsActivity.Menu.parse(input));
    }

    @Test public void unavailableNutritionDoesNotTreatUnexpectedZeroTotalsAsKnownIntake() {
        NearbyRestaurantsActivity.Menu parsed = NearbyRestaurantsActivity.Menu.parse(menu(
                "\"portionStatus\":\"UNKNOWN\",\"portion\":null,\"nutritionStatus\":\"UNAVAILABLE\","
                        + "\"calories\":0,\"carbohydrate\":0,\"protein\":0,\"fat\":0"));
        assertNotNull(parsed);
        assertTrue(Double.isNaN(parsed.calories));
        assertTrue(Double.isNaN(parsed.protein));
        assertEquals("미확인", NearbyRestaurantsActivity.known(parsed.calories, " kcal"));
    }

    @Test public void knownAndUnknownPortionsCannotSilentlySwapAndExpiredMenusAreRejected() {
        JsonObject input = menu("\"portionStatus\":\"UNKNOWN\",\"portion\":null,"
                + "\"nutritionStatus\":\"UNAVAILABLE\",\"nutritionSourceUrl\":null");
        input.addProperty("portion", "단품 200g");
        assertNull(NearbyRestaurantsActivity.Menu.parse(input));
        input.add("portion", json("{\"value\":null}").get("value"));
        input.addProperty("portionStatus", "KNOWN");
        assertNull(NearbyRestaurantsActivity.Menu.parse(input));
        input.addProperty("portionStatus", "UNKNOWN");
        input.addProperty("checkedAt", LocalDate.now().minusDays(30).toString());
        input.addProperty("expiresAt", LocalDate.now().minusDays(1).toString());
        assertNull(NearbyRestaurantsActivity.Menu.parse(input));
    }

    @Test public void fullRecommendationJsonKeepsPreviewMarkerAndTheExistingThreeMenuCap() {
        JsonObject first = menu("\"portionStatus\":\"UNKNOWN\",\"portion\":null,"
                + "\"nutritionStatus\":\"PARTIAL\",\"calories\":381,\"protein\":14.3,"
                + "\"carbohydrate\":null,\"fat\":null,\"nutritionSourceUrl\":null,\"developmentPreview\":true");
        JsonObject second = menu("\"portion\":\"단품 200g\",\"nutritionStatus\":\"UNAVAILABLE\"");
        NearbyRestaurantsActivity.PlacesResult result = NearbyRestaurantsActivity.PlacesResult.parse(json(
                "{\"ranking\":\"PERSONALIZED_MENU_REFERENCE\",\"restaurants\":[{\"placeId\":\"synthetic-place\","
                        + "\"name\":\"검증용 식당\",\"menuAvailability\":\"AVAILABLE\","
                        + "\"recommendationTier\":\"VERIFIED_MENU_AVAILABLE\",\"recommendedMenus\":["
                        + first + "," + second + "," + second + "," + second + "]}]}"));
        assertEquals(1, result.places.size());
        NearbyRestaurantsActivity.Place place = result.places.get(0);
        assertEquals(3, place.menus.size());
        assertTrue(place.menus.get(0).developmentPreview);
        assertEquals("UNKNOWN", place.menus.get(0).portionStatus);
        assertEquals(381, place.menus.get(0).calories, 0.0);
        assertFalse(place.menus.get(1).developmentPreview);
        assertEquals("VERIFIED_MENU_AVAILABLE", place.recommendationTier);
    }

    @Test public void sortsPlacesByStraightLineDistanceAndKeepsAttribution() {
        NearbyRestaurantsActivity.PlacesResult result = NearbyRestaurantsActivity.PlacesResult.parse(json(
                "{\"attribution\":\"Google Maps\",\"restaurants\":["
                + "{\"placeId\":\"far\",\"name\":\"식당 B\",\"distanceMeters\":780,\"latitude\":37.1,\"longitude\":127.1},"
                + "{\"placeId\":\"near\",\"name\":\"식당 A\",\"distanceMeters\":125,\"latitude\":37.2,\"longitude\":127.2,"
                + "\"attributions\":[{\"provider\":\"Fixture provider\",\"providerUri\":\"https://provider.example/credits\"}]}]}"));
        assertEquals("Google Maps", result.attribution);
        assertEquals("near", result.places.get(0).placeId);
        assertEquals("far", result.places.get(1).placeId);
        assertEquals("Fixture provider\nhttps://provider.example/credits", result.places.get(0).attributions.get(0).label());
    }

    @Test public void missingCoordinatesNeverBecomeAnInventedZeroZeroMarker() {
        NearbyRestaurantsActivity.Place place = NearbyRestaurantsActivity.Place.parse(json("{\"name\":\"주소만 있는 식당\",\"address\":\"예시 주소\"}"));
        assertNotNull(place);
        assertTrue(Double.isNaN(place.latitude)); assertTrue(Double.isNaN(place.longitude));
        assertFalse(NearbyRestaurantsActivity.Place.validCoordinates(place.latitude, place.longitude));
    }

    @Test public void malformedValuesStayUnknownAndSortAfterKnownDistances() {
        NearbyRestaurantsActivity.PlacesResult result = NearbyRestaurantsActivity.PlacesResult.parse(json(
                "{\"restaurants\":[null,42,{\"name\":\"\"},{\"name\":\"Unknown\",\"distanceMeters\":-5,\"latitude\":91,\"longitude\":0},"
                + "{\"name\":\"Known\",\"distanceMeters\":50,\"latitude\":0,\"longitude\":0},"
                + "{\"name\":\"Malformed\",\"distanceMeters\":{},\"latitude\":\"NaN\",\"longitude\":180}]}"));
        assertEquals(3, result.places.size());
        assertEquals("Known", result.places.get(0).name);
        assertTrue(NearbyRestaurantsActivity.Place.validCoordinates(result.places.get(0).latitude, result.places.get(0).longitude));
        assertTrue(Double.isNaN(result.places.get(1).distanceMeters));
        assertTrue(Double.isNaN(result.places.get(1).latitude));
        assertTrue(Double.isNaN(result.places.get(2).latitude));
    }

    @Test public void detachedResultDoesNotRetainMutableResponseObjects() {
        JsonObject response = json("{\"restaurants\":[{\"name\":\"Original\",\"attributions\":[{\"provider\":\"Attribution\"}]}]}");
        NearbyRestaurantsActivity.PlacesResult result = NearbyRestaurantsActivity.PlacesResult.parse(response);
        response.getAsJsonArray("restaurants").get(0).getAsJsonObject().addProperty("name", "Changed");
        assertEquals("Original", result.places.get(0).name);
        try { result.places.clear(); fail("Places must be immutable"); } catch (UnsupportedOperationException expected) { }
        try { result.places.get(0).attributions.clear(); fail("Attributions must be immutable"); } catch (UnsupportedOperationException expected) { }
    }

    @Test public void emptyOrInvalidResponseDoesNotInventRestaurants() {
        assertTrue(NearbyRestaurantsActivity.PlacesResult.parse(null).places.isEmpty());
        assertTrue(NearbyRestaurantsActivity.PlacesResult.parse(json("{\"restaurants\":{}}" )).places.isEmpty());
        assertTrue(NearbyRestaurantsActivity.PlacesResult.parse(json("{\"restaurants\":[]}" )).places.isEmpty());
    }

    @Test public void coordinateBoundaryRejectsNonFiniteAndOutOfRangeValues() {
        assertTrue(NearbyRestaurantsActivity.Place.validCoordinates(-90, -180));
        assertTrue(NearbyRestaurantsActivity.Place.validCoordinates(90, 180));
        assertFalse(NearbyRestaurantsActivity.Place.validCoordinates(Double.NaN, 0));
        assertFalse(NearbyRestaurantsActivity.Place.validCoordinates(0, Double.POSITIVE_INFINITY));
        assertFalse(NearbyRestaurantsActivity.Place.validCoordinates(90.1, 0));
        assertFalse(NearbyRestaurantsActivity.Place.validCoordinates(0, -180.1));
    }

    @Test public void cardSelectionUsesCurrentResultsAndRejectsInvalidOrClearedIndexes() {
        NearbyRestaurantsActivity.NearbyState state = new NearbyRestaurantsActivity.NearbyState();
        assertEquals(-1, state.selectedIndex());
        assertFalse(state.selectPlace(0));
        state.result = NearbyRestaurantsActivity.PlacesResult.parse(json(
                "{\"ranking\":\"PERSONALIZED_MENU_REFERENCE\",\"restaurants\":["
                        + "{\"placeId\":\"first\",\"name\":\"Synthetic A\",\"distanceMeters\":900},"
                        + "{\"placeId\":\"second\",\"name\":\"Synthetic B\",\"distanceMeters\":80}]}"));
        assertEquals(0, state.selectedIndex());
        assertTrue(state.selectPlace(1));
        assertSame(state.result.places.get(1), state.selected);
        assertEquals(1, state.selectedIndex());
        assertFalse(state.selectPlace(-1));
        assertFalse(state.selectPlace(2));
        assertSame(state.result.places.get(1), state.selected);
        state.selected = NearbyRestaurantsActivity.Place.parse(json("{\"name\":\"Old response item\"}"));
        assertEquals("An item from another response must never produce a stale index", 0, state.selectedIndex());
        assertTrue(state.selectPlace(0));
        state.cleared = true;
        assertFalse(state.selectPlace(1));
        assertSame(state.result.places.get(0), state.selected);
        state.result = NearbyRestaurantsActivity.PlacesResult.empty();
        assertEquals(-1, state.selectedIndex());
    }
}
