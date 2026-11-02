package com.example.myserver.service.places;

import com.example.myserver.dto.places.NearbyRestaurantsRequest;
import com.example.myserver.dto.places.NearbyRestaurantsResponse;
import com.example.myserver.dto.places.NearbyRestaurantsResponse.Attribution;
import com.example.myserver.dto.places.NearbyRestaurantsResponse.Photo;
import com.example.myserver.dto.places.NearbyRestaurantsResponse.PhotoAuthor;
import com.example.myserver.dto.places.NearbyRestaurantsResponse.Restaurant;
import com.example.myserver.dto.places.RestaurantPhotoRequest;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

/** Google-only, no redirects/retries/cache/logging. Coordinates remain local to this invocation. */
@Component
public class GooglePlacesClient {
    static final URI ENDPOINT = URI.create("https://places.googleapis.com/v1/places:searchNearby");
    static final int MAX_RECOMMENDATION_CANDIDATES = 20;
    private static final List<String> MENU_COVERAGE_TYPES = List.of("fast_food_restaurant", "sandwich_shop", "salad_shop");
    static final int MAX_METADATA_BYTES = 512 * 1024;
    // Ratings/count trigger Nearby Search Enterprise; photo bytes are separately requested on demand.
    // Keep photo attribution/link fields, but omit unused dimensions and author-avatar URLs.
    static final String FIELDS = "places.id,places.displayName,places.formattedAddress,places.location,places.googleMapsUri,places.attributions,places.types,places.rating,places.userRatingCount,places.photos.name,places.photos.authorAttributions.displayName,places.photos.authorAttributions.uri,places.photos.googleMapsUri";
    private final ObjectMapper json;
    private final boolean enabled;
    private final String apiKey;
    private final HttpClient client;
    private final URI endpoint;
    private final Duration timeout;
    private final Semaphore inFlight = new Semaphore(8);

    @Autowired
    public GooglePlacesClient(ObjectMapper json, @Value("${app.places.enabled:false}") boolean enabled,
                              @Value("${GOOGLE_PLACES_API_KEY:}") String apiKey) {
        this(json, enabled, apiKey, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3))
                .followRedirects(HttpClient.Redirect.NEVER).build(), ENDPOINT, Duration.ofSeconds(8));
    }

    // Package-private fixture injection: production has no configurable provider URL/SSRF surface.
    GooglePlacesClient(ObjectMapper json, boolean enabled, String apiKey, HttpClient client,
                       URI endpoint, Duration timeout) {
        this.json = json; this.enabled = enabled; this.apiKey = apiKey;
        this.client = client; this.endpoint = endpoint; this.timeout = timeout;
    }

    public NearbyRestaurantsResponse search(NearbyRestaurantsRequest location) {
        return search(location, "DISTANCE", false, List.of("restaurant"));
    }

    /** One bounded discovery call, not a claim of radius-wide coverage or nutritional suitability. */
    public NearbyRestaurantsResponse searchRecommendationCandidates(NearbyRestaurantsRequest location) {
        return search(location, "POPULARITY", true, List.of("restaurant"));
    }

    /** At most one additional call, using only closed local type IDs, never health/AI text. */
    public NearbyRestaurantsResponse searchRelatedRecommendationCandidates(NearbyRestaurantsRequest location, List<String> types) {
        if (types == null || types.isEmpty() || types.size() > 20 || types.stream().anyMatch(type -> !MealGuidanceDirections.allowedTypes().contains(type)))
            throw new IllegalArgumentException("Unsupported restaurant search types");
        return search(location, "POPULARITY", true, types.stream().distinct().toList());
    }

    /**
     * Reuses the one supplemental discovery slot with a fixed culinary group. These types improve
     * menu-candidate variety; they neither claim nutritional suitability nor guarantee brand coverage.
     * No brand name, record, model text or consent field is sent to Google.
     */
    public NearbyRestaurantsResponse searchMenuCoverageCandidates(NearbyRestaurantsRequest location) {
        return search(location, "POPULARITY", true, MENU_COVERAGE_TYPES);
    }

    private NearbyRestaurantsResponse search(NearbyRestaurantsRequest location, String rankPreference,
            boolean recommendationCandidates, List<String> includedTypes) {
        if (!enabled || apiKey == null || apiKey.isBlank() || !inFlight.tryAcquire()) throw new PlacesUnavailableException();
        try {
            int maxResults = recommendationCandidates ? MAX_RECOMMENDATION_CANDIDATES : location.effectiveMaxResults();
            byte[] body = json.writeValueAsBytes(Map.of("includedTypes", includedTypes,
                    "maxResultCount", maxResults, "rankPreference", rankPreference, "languageCode", "ko",
                    "locationRestriction", Map.of("circle", Map.of("center", Map.of(
                            "latitude", location.latitude(), "longitude", location.longitude()), "radius", location.effectiveRadius()))));
            HttpRequest request = HttpRequest.newBuilder(endpoint).timeout(timeout)
                    .header("Content-Type", "application/json").header("X-Goog-Api-Key", apiKey)
                    .header("X-Goog-FieldMask", FIELDS).POST(HttpRequest.BodyPublishers.ofByteArray(body)).build();
            var pending = client.sendAsync(request, ignored -> new BoundedPlacesBody());
            HttpResponse<byte[]> response;
            try { response = pending.get(timeout.toMillis(), TimeUnit.MILLISECONDS); }
            catch (Exception failure) { pending.cancel(true); throw failure; }
            if (response.statusCode() != 200 || response.body().length > MAX_METADATA_BYTES) throw new PlacesUnavailableException();
            JsonNode root = json.readTree(response.body());
            if (root == null || !root.isObject() || root.has("places") && !root.get("places").isArray()) throw new PlacesUnavailableException();
            List<Restaurant> results = new ArrayList<>();
            Set<String> seenPlaces = new HashSet<>();
            for (JsonNode place : root.path("places")) {
                if (results.size() >= maxResults) break;
                String id = text(place, "id"), name = text(place.path("displayName"), "text");
                JsonNode point = place.path("location");
                if (id.isBlank() || name.isBlank() || !point.path("latitude").isNumber() || !point.path("longitude").isNumber()) continue;
                double lat = point.path("latitude").asDouble(), lng = point.path("longitude").asDouble();
                if (!Double.isFinite(lat) || !Double.isFinite(lng) || lat < -90 || lat > 90 || lng < -180 || lng > 180) continue;
                double distanceMeters = distance(location.latitude().doubleValue(), location.longitude().doubleValue(), lat, lng);
                // Compare unrounded metres: 100.4m must not leak into a 100m radius as displayed "100m".
                if (recommendationCandidates && (distanceMeters > location.effectiveRadius() || !seenPlaces.add(id))) continue;
                List<Attribution> attributions = new ArrayList<>();
                for (JsonNode value : place.path("attributions")) {
                    String provider = text(value, "provider"), uri = safeHttps(text(value, "providerUri"));
                    if (!provider.isBlank()) attributions.add(new Attribution(provider, uri));
                }
                String maps = safeMapsUri(text(place, "googleMapsUri"));
                if (maps.isBlank()) maps = "https://www.google.com/maps/search/?api=1&query="
                        + URLEncoder.encode(name, StandardCharsets.UTF_8) + "&query_place_id="
                        + URLEncoder.encode(id, StandardCharsets.UTF_8);
                results.add(new Restaurant(id, name, text(place, "formattedAddress"), lat, lng,
                        Math.round(distanceMeters), maps,
                        List.copyOf(attributions), types(place), rating(place), ratingCount(place), photos(place, id)));
            }
            return new NearbyRestaurantsResponse("GOOGLE_PLACES", "Google Maps", rankPreference, List.copyOf(results));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt(); throw new PlacesUnavailableException();
        } catch (Exception failure) {
            // Never reflect provider bodies, keys, coordinates or request metadata to logs/UI.
            throw new PlacesUnavailableException();
        } finally { inFlight.release(); }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isTextual() ? value.asText() : "";
    }

    private static List<String> types(JsonNode place) {
        List<String> types = new ArrayList<>();
        for (JsonNode type : place.path("types")) {
            if (types.size() >= 30) break;
            if (type.isTextual() && type.asText().matches("[a-z_]{1,80}") && !types.contains(type.asText())) types.add(type.asText());
        }
        return List.copyOf(types);
    }

    private static Double rating(JsonNode place) {
        JsonNode value = place.path("rating");
        if (!value.isNumber()) return null;
        double number = value.asDouble();
        return Double.isFinite(number) && number >= 1 && number <= 5 ? number : null;
    }

    private static Integer ratingCount(JsonNode place) {
        JsonNode value = place.path("userRatingCount");
        return value.isIntegralNumber() && value.canConvertToInt() && value.intValue() >= 0 ? value.intValue() : null;
    }

    private static List<Photo> photos(JsonNode place, String placeId) {
        JsonNode values = place.path("photos");
        if (!values.isArray()) return List.of();
        for (JsonNode value : values) {
            String name = text(value, "name");
            if (!RestaurantPhotoRequest.validName(name) || !name.startsWith("places/" + placeId + "/photos/")) continue;
            JsonNode authors = value.path("authorAttributions");
            if (!authors.isArray() || authors.size() > 10) continue;
            List<PhotoAuthor> attributions = new ArrayList<>();
            boolean invalid = false;
            for (JsonNode author : authors) {
                String displayName = text(author, "displayName");
                String uri = text(author, "uri");
                if (uri.startsWith("//")) uri = "https:" + uri;
                uri = safeHttps(uri);
                if (displayName.isBlank() || displayName.length() > 300 || uri.isBlank()) { invalid = true; break; }
                attributions.add(new PhotoAuthor(displayName, uri));
            }
            // Do not show an image whose required author attribution cannot safely be displayed.
            if (invalid) continue;
            String photoMaps = safeMapsUri(text(value, "googleMapsUri"));
            // This must link to the specific photo, not the restaurant's generic Maps listing.
            if (photoMaps.isBlank()) continue;
            return List.of(new Photo(name, List.copyOf(attributions), photoMaps));
        }
        return List.of();
    }

    private static String safeHttps(String value) {
        try { URI uri = URI.create(value); return "https".equals(uri.getScheme()) && uri.getHost() != null
                && uri.getUserInfo() == null && uri.getPort() == -1 && uri.getFragment() == null ? value : ""; }
        catch (IllegalArgumentException ignored) { return ""; }
    }

    private static String safeMapsUri(String value) {
        if (safeHttps(value).isBlank()) return "";
        String host = URI.create(value).getHost();
        return ("maps.google.com".equals(host) || "www.google.com".equals(host) || "maps.app.goo.gl".equals(host)) ? value : "";
    }

    private static double distance(double startLat, double startLng, double lat, double lng) {
        double a = Math.pow(Math.sin(Math.toRadians(lat - startLat) / 2), 2)
                + Math.cos(Math.toRadians(startLat)) * Math.cos(Math.toRadians(lat))
                * Math.pow(Math.sin(Math.toRadians(lng - startLng) / 2), 2);
        return 6371000 * 2 * Math.atan2(Math.sqrt(Math.min(1, a)), Math.sqrt(Math.max(0, 1 - a)));
    }
}
