package com.daniel.health.morrow;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.Test;
import static org.junit.Assert.*;

/** Pure parsing/privacy boundary tests: synthetic places only, no device location or Google calls. */
public final class NearbyRestaurantsActivityTest {
    private JsonObject json(String text) { return JsonParser.parseString(text).getAsJsonObject(); }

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
