package com.daniel.health.morrow;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.time.LocalDate;
import org.junit.Test;
import static org.junit.Assert.*;

/** Synthetic contract boundaries only; no Maps SDK, network, sessions or actual restaurant facts. */
public final class RichDiningDataTest {
    private JsonObject json(String text) { return JsonParser.parseString(text).getAsJsonObject(); }
    private JsonObject place() { return json("{\"placeId\":\"fixture-a\",\"name\":\"검증용 식당\",\"menuAvailability\":\"AVAILABLE\"}"); }
    private JsonObject photo() { return json("{\"photoName\":\"places/fixture-a/photos/fixture_photo\","
            + "\"googleMapsUri\":\"https://www.google.com/maps/place/?q=fixture_photo\",\"authorAttributions\":["
            + "{\"displayName\":\"검증용 제공자\",\"uri\":\"//maps.google.com/maps/contrib/fixture_author\"}]}"); }
    private JsonObject menu(boolean complete) {
        JsonObject value = json("{\"name\":\"검증용 메뉴\",\"portion\":\"검증용 1회\",\"nutritionStatus\":\"PARTIAL\","
                + "\"sourceUrl\":\"https://menu.example.invalid/fixture\",\"protein\":30}");
        value.addProperty("checkedAt", LocalDate.now().toString()); value.addProperty("expiresAt", LocalDate.now().plusDays(10).toString());
        if (complete) {
            value.addProperty("nutritionStatus", "SOURCE_REPORTED"); value.addProperty("calories", 600);
            value.addProperty("carbohydrate", 75); value.addProperty("fat", 20);
        }
        return value;
    }

    @Test public void missingAndMalformedRatingStayUnknownWhileExplicitZeroReviewsRemainZero() {
        JsonObject value = place(); value.addProperty("userRatingCount", 0);
        NearbyRestaurantsActivity.Place parsed = NearbyRestaurantsActivity.Place.parse(value);
        assertTrue(Double.isNaN(parsed.rating)); assertEquals(0, parsed.userRatingCount);
        for (String malformed : new String[]{"null", "true", "\"4.8\"", "0", "-1", "5.1", "{}"}) {
            value.add("rating", JsonParser.parseString(malformed));
            assertTrue("Invalid rating must not become stars: " + malformed, Double.isNaN(NearbyRestaurantsActivity.Place.parse(value).rating));
        }
        for (String malformed : new String[]{"null", "true", "\"127\"", "-1", "2.5", "2147483648"}) {
            value.add("userRatingCount", JsonParser.parseString(malformed));
            assertEquals(-1, NearbyRestaurantsActivity.Place.parse(value).userRatingCount);
        }
        value.addProperty("rating", 4.8); value.addProperty("userRatingCount", 127);
        parsed = NearbyRestaurantsActivity.Place.parse(value); assertEquals(4.8, parsed.rating, 0); assertEquals(127, parsed.userRatingCount);
    }

    @Test public void photoNeedsItsOwnSafeSourceItsPlaceAndAttributionArray() {
        JsonObject value = photo();
        NearbyRestaurantsActivity.Photo parsed = NearbyRestaurantsActivity.Photo.parse(value, "fixture-a");
        assertNotNull(parsed); assertEquals("https://maps.google.com/maps/contrib/fixture_author", parsed.authors.get(0).uri);
        assertEquals("검증용 제공자", parsed.authorLabel());
        assertNull(NearbyRestaurantsActivity.Photo.parse(value, "other-place"));
        value.addProperty("googleMapsUri", "https://www.google.com.evil.example/maps/photo");
        assertNull(NearbyRestaurantsActivity.Photo.parse(value, "fixture-a"));
        value = photo(); value.remove("googleMapsUri"); assertNull(NearbyRestaurantsActivity.Photo.parse(value, "fixture-a"));
        value = photo(); value.remove("authorAttributions"); assertNull(NearbyRestaurantsActivity.Photo.parse(value, "fixture-a"));
        value = photo(); value.addProperty("photoName", "places/fixture-a/photos/../other"); assertNull(NearbyRestaurantsActivity.Photo.parse(value, "fixture-a"));
    }

    @Test public void unsafeAttributionExcludesThatPhotoAndAllValidCreditsStayDetachedAndBounded() {
        JsonObject value = place(); JsonArray photos = new JsonArray(); JsonObject photo = photo();
        photo.getAsJsonArray("authorAttributions").get(0).getAsJsonObject().addProperty("uri", "//evil.example/maps/contrib/user");
        JsonObject valid = photo(); photos.add(photo); photos.add(valid); value.add("photos", photos);
        NearbyRestaurantsActivity.Place parsed = NearbyRestaurantsActivity.Place.parse(value);
        assertEquals(1, parsed.photos.size()); assertEquals("https://maps.google.com/maps/contrib/fixture_author", parsed.photos.get(0).authors.get(0).uri);
        assertEquals("검증용 제공자", parsed.photos.get(0).authors.get(0).displayName);
        valid.addProperty("photoName", "changed"); assertEquals("places/fixture-a/photos/fixture_photo", parsed.photos.get(0).photoName);
        try { parsed.photos.clear(); fail("Photos must be immutable"); } catch (UnsupportedOperationException expected) { }
        try { parsed.photos.get(0).authors.clear(); fail("Credits must be immutable"); } catch (UnsupportedOperationException expected) { }
        JsonObject full = photo(); JsonArray credits = new JsonArray();
        for (int i = 0; i < 10; i++) { JsonObject author = new JsonObject(); author.addProperty("displayName", "검증용 제공자 " + i); credits.add(author); }
        full.add("authorAttributions", credits); assertEquals(10, NearbyRestaurantsActivity.Photo.parse(full, "fixture-a").authors.size());
        credits.add(credits.get(0).deepCopy()); assertNull(NearbyRestaurantsActivity.Photo.parse(full, "fixture-a"));
    }

    @Test public void aClaimedMatchNeedsVerifiedCalorieFactsAndKeepsUnreportedMacrosUnknown() {
        JsonObject value = place(); value.addProperty("recommendationTier", "VERIFIED_MENU_MATCH");
        assertEquals("DISCOVERY_ONLY", NearbyRestaurantsActivity.Place.parse(value).recommendationTier);
        JsonArray menus = new JsonArray(); menus.add(menu(false)); value.add("recommendedMenus", menus);
        assertEquals("VERIFIED_MENU_AVAILABLE", NearbyRestaurantsActivity.Place.parse(value).recommendationTier);
        menus.get(0).getAsJsonObject().addProperty("calories", 600);
        NearbyRestaurantsActivity.Place partialMatch = NearbyRestaurantsActivity.Place.parse(value);
        assertEquals("VERIFIED_MENU_MATCH", partialMatch.recommendationTier);
        assertTrue(Double.isNaN(partialMatch.menus.get(0).carbohydrate));
        assertTrue(Double.isNaN(partialMatch.menus.get(0).fat));
        menus.set(0, menu(true)); assertEquals("VERIFIED_MENU_MATCH", NearbyRestaurantsActivity.Place.parse(value).recommendationTier);
        value.addProperty("recommendationTier", "unknown");
        assertEquals("VERIFIED_MENU_AVAILABLE", NearbyRestaurantsActivity.Place.parse(value).recommendationTier);
        menus.get(0).getAsJsonObject().addProperty("sourceUrl", "javascript:fixture()");
        assertEquals("DISCOVERY_ONLY", NearbyRestaurantsActivity.Place.parse(value).recommendationTier);
    }

    @Test public void balancedDiscoveryPreservesServerOrderAndPolicyUnknownCountsAreNotZero() {
        NearbyRestaurantsActivity.PlacesResult result = NearbyRestaurantsActivity.PlacesResult.parse(json("{\"ranking\":\"DISCOVERY_BALANCED\","
                + "\"policy\":{\"version\":\"2.0\",\"criteria\":[\"검증용 기준\"],\"comparedMenuRestaurantCount\":0},"
                + "\"restaurants\":[{\"name\":\"먼 검증용 식당\",\"distanceMeters\":900},{\"name\":\"가까운 검증용 식당\",\"distanceMeters\":80}]}"));
        assertEquals("먼 검증용 식당", result.places.get(0).name);
        assertEquals(-1, result.policy.verifiedMenuRestaurantCount); assertEquals(0, result.policy.comparedMenuRestaurantCount);
        try { result.policy.criteria.clear(); fail("Criteria must be immutable"); } catch (UnsupportedOperationException expected) { }
    }
}
