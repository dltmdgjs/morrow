package com.daniel.health.morrow.data;

import java.net.URI;
import org.junit.Test;
import static org.junit.Assert.*;

public final class MapLinksTest {
    @Test public void acceptsOnlyCanonicalGoogleMapsHttpsPages() {
        assertTrue(MapLinks.isGoogleMapsHttps("https://www.google.com/maps/search/?api=1&query=cafe"));
        assertTrue(MapLinks.isGoogleMapsHttps("https://maps.google.com/?cid=123"));
        assertTrue(MapLinks.isGoogleMapsHttps("https://google.com/maps/place/example"));
        assertTrue(MapLinks.isGoogleMapsHttps("https://www.google.com:443/maps"));
    }

    @Test public void rejectsExternalOriginsCredentialsSchemesAndRedirectPaths() {
        for (String value : new String[]{null, "", "http://www.google.com/maps", "intent://maps", "javascript:alert(1)",
                "https://evil.example/maps", "https://google.com.evil.example/maps", "https://evil@www.google.com/maps",
                "https://www.google.com/url?q=https://evil.example", "https://www.google.com:8443/maps",
                "https://www.google.com\\@evil.example/maps", "https://www.google.com/maps\n",
                "https://maps.app.goo.gl/unknownRedirect", "https://www.google.com./maps",
                "https://www.google.com/maps/../url?q=https://evil.example",
                "https://www.google.com/maps/%2e%2e/url", "https://www.google.com/maps%2f..%2furl",
                "https://www.google.com/maps/%252e%252e/url", "https://www.google.com/maps/%5c.."}) {
            assertFalse("Unsafe link accepted", MapLinks.isGoogleMapsHttps(value));
        }
    }

    @Test public void placeFallbackEncodesUntrustedTextWithoutChangingOrigin() throws Exception {
        String link = MapLinks.placeSearch("식당 & q=evil", "서울 / ?", "place&key=value");
        assertTrue(MapLinks.isGoogleMapsHttps(link));
        URI uri = new URI(link); assertEquals("www.google.com", uri.getHost());
        assertTrue(uri.getRawQuery().contains("query_place_id=place%26key%3Dvalue"));
        assertFalse(uri.getRawQuery().contains("&key=value"));
    }

    @Test public void unsafeSuppliedPlaceLinkFallsBackToGoogleMapsSearch() {
        String link = MapLinks.forPlace("https://evil.example/", "식당", "주소", "fixture-place");
        assertTrue(MapLinks.isGoogleMapsHttps(link)); assertTrue(link.contains("fixture-place"));
        assertEquals("https://maps.google.com/?cid=42",
                MapLinks.forPlace("https://maps.google.com/?cid=42", "식당", "주소", "fixture-place"));
    }

    @Test public void genericExternalSearchDoesNotContainDeviceCoordinates() {
        assertEquals("https://www.google.com/maps/search/?api=1&query=restaurants+near+me", MapLinks.nearbySearch());
        assertTrue(MapLinks.isGoogleMapsHttps(MapLinks.nearbySearch()));
    }
}
