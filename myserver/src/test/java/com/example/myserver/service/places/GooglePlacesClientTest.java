package com.example.myserver.service.places;

import com.example.myserver.dto.places.NearbyRestaurantsRequest;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.*;

class GooglePlacesClientTest {
    private final ObjectMapper json = new ObjectMapper();
    private final AtomicInteger requests = new AtomicInteger();
    private final AtomicReference<String> requestBody = new AtomicReference<>();
    private final AtomicReference<String> fieldMask = new AtomicReference<>();
    private HttpServer server;
    private ExecutorService executor;
    private volatile String payload = "{}";
    private volatile int status = 200;
    private volatile long delay;

    @BeforeEach void start() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        executor = Executors.newCachedThreadPool(); server.setExecutor(executor);
        server.createContext("/", exchange -> {
            requests.incrementAndGet();
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            fieldMask.set(exchange.getRequestHeaders().getFirst("X-Goog-FieldMask"));
            try { if (delay > 0) Thread.sleep(delay); }
            catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
            byte[] bytes = payload.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json");
            exchange.getResponseHeaders().set("Location", endpoint().toString());
            try { exchange.sendResponseHeaders(status, bytes.length); exchange.getResponseBody().write(bytes); }
            finally { exchange.close(); }
        });
        server.start();
    }
    @AfterEach void stop() { server.stop(0); executor.shutdownNow(); }

    @Test void sendsMinimalDistanceRequestAndMapsMarkersAttributionAndLinks() throws Exception {
        payload = """
                {"places":[{"id":"fixture-place","displayName":{"text":"검증 식당"},
                "formattedAddress":"검증 주소","location":{"latitude":37.501,"longitude":127.001},
                "googleMapsUri":"https://maps.google.com/?cid=123", "types":["korean_restaurant","restaurant","bad/type","restaurant"],
                "attributions":[{"provider":"Fixture Provider","providerUri":"https://example.invalid/attribution"}]}]}
                """;
        var result = client(true, "fixture-not-a-real-key", Duration.ofSeconds(2)).search(location());
        assertThat(result.provider()).isEqualTo("GOOGLE_PLACES"); assertThat(result.attribution()).isEqualTo("Google Maps");
        assertThat(result.restaurants()).hasSize(1);
        var restaurant = result.restaurants().get(0);
        assertThat(restaurant.latitude()).isEqualTo(37.501); assertThat(restaurant.longitude()).isEqualTo(127.001);
        assertThat(restaurant.distanceMeters()).isBetween(100L, 200L);
        assertThat(restaurant.attributions().get(0).provider()).isEqualTo("Fixture Provider");
        assertThat(restaurant.googleMapsUri()).isEqualTo("https://maps.google.com/?cid=123");
        assertThat(restaurant.types()).containsExactly("korean_restaurant", "restaurant");
        assertThat(restaurant.rating()).isNull(); assertThat(restaurant.userRatingCount()).isNull();
        assertThat(restaurant.photos()).isEmpty();
        var body = json.readTree(requestBody.get());
        assertThat(body.path("rankPreference").asText()).isEqualTo("DISTANCE");
        assertThat(body.path("includedTypes").get(0).asText()).isEqualTo("restaurant");
        assertThat(body.path("maxResultCount").asInt()).isEqualTo(10);
        assertThat(body.path("locationRestriction").path("circle").path("radius").asInt()).isEqualTo(1500);
        assertThat(body.has("memberId")).isFalse(); assertThat(body.has("message")).isFalse();
        assertThat(body.size()).isEqualTo(5);
        assertThat(body.has("dailyCalorieGoal")).isFalse(); assertThat(body.has("health")).isFalse();
        assertThat(fieldMask.get()).isEqualTo(GooglePlacesClient.FIELDS).contains("places.types")
                .contains("places.rating", "places.userRatingCount", "places.photos")
                .contains("places.photos.name", "places.photos.authorAttributions.displayName", "places.photos.authorAttributions.uri", "places.photos.googleMapsUri")
                .doesNotContain("reviews", "websiteUri", "generativeSummary", "photoUri", "widthPx", "heightPx");
    }

    @Test void recommendationCandidatesWidenToTwentyWithOnePopularityCallAndKeepProviderOrder() throws Exception {
        payload = json.writeValueAsString(Map.of("places", IntStream.range(0, 25)
                .mapToObj(index -> placeAtDistance("candidate-" + index, index * 5)).toList()));
        var location = new NearbyRestaurantsRequest(new BigDecimal("37.5"), new BigDecimal("127"), 500, 8);
        var result = client(true, "fixture", Duration.ofSeconds(2)).searchRecommendationCandidates(location);
        assertThat(result.ranking()).isEqualTo("POPULARITY");
        assertThat(result.restaurants()).hasSize(20);
        assertThat(result.restaurants()).extracting(item -> item.placeId())
                .containsExactlyElementsOf(IntStream.range(0, 20).mapToObj(index -> "candidate-" + index).toList());
        var body = json.readTree(requestBody.get());
        assertThat(body.path("rankPreference").asText()).isEqualTo("POPULARITY");
        assertThat(body.path("maxResultCount").asInt()).isEqualTo(20);
        assertThat(body.path("includedTypes").get(0).asText()).isEqualTo("restaurant");
        assertThat(body.path("locationRestriction").path("circle").path("radius").asInt()).isEqualTo(500);
        assertThat(body.path("locationRestriction").path("circle").path("center").path("latitude").decimalValue()).isEqualByComparingTo("37.5");
        assertThat(body.path("locationRestriction").path("circle").path("center").path("longitude").decimalValue()).isEqualByComparingTo("127");
        assertThat(body.size()).isEqualTo(5);
        assertThat(body.has("memberId")).isFalse(); assertThat(body.has("health")).isFalse();
        assertThat(body.has("dailyCalorieGoal")).isFalse(); assertThat(body.has("message")).isFalse();
        assertThat(fieldMask.get()).isEqualTo(GooglePlacesClient.FIELDS);
        assertThat(requests.get()).isEqualTo(1);
    }

    @Test void ordinarySearchStillUsesDistanceAndRequestedResultLimitInsteadOfCandidatePool() throws Exception {
        payload = json.writeValueAsString(Map.of("places", IntStream.range(0, 20)
                .mapToObj(index -> placeAtDistance("ordinary-" + index, index * 5)).toList()));
        var location = new NearbyRestaurantsRequest(new BigDecimal("37.5"), new BigDecimal("127"), 300, 8);
        var result = client(true, "fixture", Duration.ofSeconds(2)).search(location);
        assertThat(result.ranking()).isEqualTo("DISTANCE");
        assertThat(result.restaurants()).hasSize(8);
        assertThat(result.restaurants()).extracting(item -> item.placeId())
                .containsExactlyElementsOf(IntStream.range(0, 8).mapToObj(index -> "ordinary-" + index).toList());
        var body = json.readTree(requestBody.get());
        assertThat(body.path("rankPreference").asText()).isEqualTo("DISTANCE");
        assertThat(body.path("maxResultCount").asInt()).isEqualTo(8);
        assertThat(body.path("locationRestriction").path("circle").path("radius").asInt()).isEqualTo(300);
        assertThat(requests.get()).isEqualTo(1);
    }

    @Test void supplementalSearchUsesOnlyClosedTypesSameRadiusAndFiltersUnroundedOutsideAndDuplicates() throws Exception {
        payload = json.writeValueAsString(Map.of("places", List.of(placeAtDistance("inside", 99.6),
                placeAtDistance("inside", 80), placeAtDistance("outside", 100.4))));
        var location = new NearbyRestaurantsRequest(new BigDecimal("37.5"), new BigDecimal("127"), 100, 8, 1);
        var result = client(true, "fixture", Duration.ofSeconds(2)).searchRelatedRecommendationCandidates(location,
                List.of("korean_restaurant", "japanese_restaurant"));
        assertThat(result.restaurants()).extracting(item -> item.placeId()).containsExactly("inside");
        var body = json.readTree(requestBody.get());
        assertThat(body.path("includedTypes").get(0).asText()).isEqualTo("korean_restaurant");
        assertThat(body.path("includedTypes").get(1).asText()).isEqualTo("japanese_restaurant");
        assertThat(body.path("maxResultCount").asInt()).isEqualTo(20);
        assertThat(body.path("locationRestriction").path("circle").path("radius").asInt()).isEqualTo(100);
        assertThat(body.size()).isEqualTo(5); assertThat(body.has("mealGuidanceConsentVersion")).isFalse();
        assertThat(requests.get()).isEqualTo(1);
        assertThatThrownBy(() -> client(true, "fixture", Duration.ofSeconds(2)).searchRelatedRecommendationCandidates(location, List.of("AI free text")))
                .isInstanceOf(IllegalArgumentException.class);
        assertThat(requests.get()).isEqualTo(1);
    }

    @Test void menuCoverageUsesFixedCulinaryTypesWithoutHealthOrBrandTextAndSameUnroundedRadius() throws Exception {
        payload = json.writeValueAsString(Map.of("places", List.of(placeAtDistance("inside", 99.6),
                placeAtDistance("inside", 80), placeAtDistance("outside", 100.4))));
        var location = new NearbyRestaurantsRequest(new BigDecimal("37.5"), new BigDecimal("127"), 100, 1, 2);
        var result = client(true, "fixture", Duration.ofSeconds(2)).searchMenuCoverageCandidates(location);
        assertThat(result.restaurants()).extracting(item -> item.placeId()).containsExactly("inside");
        assertThat(result.ranking()).isEqualTo("POPULARITY");
        var body = json.readTree(requestBody.get());
        assertThat(body.path("includedTypes")).isEqualTo(json.valueToTree(List.of(
                "fast_food_restaurant", "sandwich_shop", "salad_shop")));
        assertThat(body.path("rankPreference").asText()).isEqualTo("POPULARITY");
        assertThat(body.path("maxResultCount").asInt()).isEqualTo(20);
        assertThat(body.path("languageCode").asText()).isEqualTo("ko");
        var circle = body.path("locationRestriction").path("circle");
        assertThat(circle.path("radius").asInt()).isEqualTo(100);
        assertThat(circle.path("center").path("latitude").decimalValue()).isEqualByComparingTo("37.5");
        assertThat(circle.path("center").path("longitude").decimalValue()).isEqualByComparingTo("127");
        assertThat(body.size()).isEqualTo(5);
        assertThat(body.toString()).doesNotContain("memberId", "dailyCalorieGoal", "health", "mealGuidanceConsentVersion",
                "brand", "query", "message", "record");
        assertThat(fieldMask.get()).isEqualTo(GooglePlacesClient.FIELDS);
        assertThat(requests.get()).isEqualTo(1);
    }

    @Test void menuCoverageBoundsResultsAndDoesNotRetryProviderFailuresOrEmptyResults() throws Exception {
        payload = json.writeValueAsString(Map.of("places", IntStream.range(0, 25)
                .mapToObj(index -> placeAtDistance("coverage-" + index, index * 5)).toList()));
        var client = client(true, "fixture", Duration.ofSeconds(2));
        assertThat(client.searchMenuCoverageCandidates(location()).restaurants()).hasSize(20);
        assertThat(requests.get()).isEqualTo(1);
        status = 429; payload = "secret-provider-body-containing-coordinates";
        assertThatThrownBy(() -> client.searchMenuCoverageCandidates(location()))
                .isInstanceOf(PlacesUnavailableException.class).hasMessageNotContaining("secret-provider-body");
        assertThat(requests.get()).isEqualTo(2);
        status = 200; payload = "{}";
        assertThat(client.searchMenuCoverageCandidates(location()).restaurants()).isEmpty();
        assertThat(requests.get()).isEqualTo(3);
    }

    @Test void recommendationSearchPreservesEverySelectedRadiusWithoutExpandingOrRepeatingRequests() throws Exception {
        for (int radius : List.of(100, 300, 500, 1000, 1500, 3000, 5000)) {
            int before = requests.get();
            var location = new NearbyRestaurantsRequest(new BigDecimal("37.501234"), new BigDecimal("127.006789"), radius, 1);
            assertThat(client(true, "fixture", Duration.ofSeconds(2)).searchRecommendationCandidates(location).restaurants()).isEmpty();
            var body = json.readTree(requestBody.get());
            assertThat(body.path("locationRestriction").path("circle").path("radius").asInt()).isEqualTo(radius);
            assertThat(body.path("locationRestriction").path("circle").path("center").path("latitude").decimalValue()).isEqualByComparingTo("37.501234");
            assertThat(body.path("locationRestriction").path("circle").path("center").path("longitude").decimalValue()).isEqualByComparingTo("127.006789");
            assertThat(body.path("maxResultCount").asInt()).isEqualTo(20);
            assertThat(requests.get()).isEqualTo(before + 1);
        }
    }

    @Test void recommendationCandidatesExcludeDuplicateAndOutsideLocationsBeforeRoundingAndKeepValidOrder() throws Exception {
        payload = json.writeValueAsString(Map.of("places", List.of(
                placeAtDistance("first", 50), placeAtDistance("first", 51), placeAtDistance("boundary", 100.4),
                placeAtDistance("outside", 1000), placeAtDistance("boundary", 99.6), placeAtDistance("last", 10))));
        var location = new NearbyRestaurantsRequest(new BigDecimal("37.5"), new BigDecimal("127"), 100, 8);
        var result = client(true, "fixture", Duration.ofSeconds(2)).searchRecommendationCandidates(location);
        assertThat(result.restaurants()).extracting(item -> item.placeId()).containsExactly("first", "boundary", "last");
        // Both 99.6m and 100.4m display as 100m; only the genuinely in-radius position is accepted.
        assertThat(result.restaurants().get(1).distanceMeters()).isEqualTo(100);
        assertThat(result.restaurants().get(1).latitude()).isEqualTo(37.5 + Math.toDegrees(99.6 / 6371000));
        assertThat(result.restaurants().get(0).latitude()).isEqualTo(37.5 + Math.toDegrees(50d / 6371000));
        assertThat(requests.get()).isEqualTo(1);
    }

    @Test void recommendationErrorsAndEmptyResultsNeverTriggerAnOrdinarySearchFallback() {
        status = 429; payload = "secret-provider-body-containing-coordinates";
        assertThatThrownBy(() -> client(true, "fixture", Duration.ofSeconds(2)).searchRecommendationCandidates(location()))
                .isInstanceOf(PlacesUnavailableException.class).hasMessageNotContaining("secret-provider-body");
        assertThat(requests.get()).isEqualTo(1);
        status = 200; payload = "{}";
        assertThat(client(true, "fixture", Duration.ofSeconds(2)).searchRecommendationCandidates(location()).restaurants()).isEmpty();
        assertThat(requests.get()).isEqualTo(2);
    }

    @Test void mapsRealRatingsAndOneSamePlacePhotoWithRequiredAttributionAndPhotoLink() {
        payload = """
                {"places":[{"id":"fixture-place","displayName":{"text":"검증 식당"},
                "location":{"latitude":37.5,"longitude":127},"rating":4.4,"userRatingCount":72,
                "googleMapsUri":"https://maps.google.com/?cid=123", "photos":[
                {"name":"places/another-place/photos/ignored","authorAttributions":[]},
                {"name":"places/fixture-place/photos/Abcd_12-","googleMapsUri":"https://www.google.com/maps/place/photo",
                 "authorAttributions":[{"displayName":"검증 작성자","uri":"//maps.google.com/maps/contrib/123","photoUri":"https://evil.invalid/avatar"}]},
                {"name":"places/fixture-place/photos/next","authorAttributions":[]}]}]}
                """;
        var restaurant = client(true, "fixture", Duration.ofSeconds(2)).search(location()).restaurants().get(0);
        assertThat(restaurant.rating()).isEqualTo(4.4); assertThat(restaurant.userRatingCount()).isEqualTo(72);
        assertThat(restaurant.photos()).hasSize(1);
        var photo = restaurant.photos().get(0);
        assertThat(photo.photoName()).isEqualTo("places/fixture-place/photos/Abcd_12-");
        assertThat(photo.googleMapsUri()).isEqualTo("https://www.google.com/maps/place/photo");
        assertThat(photo.authorAttributions().get(0).displayName()).isEqualTo("검증 작성자");
        assertThat(photo.authorAttributions().get(0).uri()).isEqualTo("https://maps.google.com/maps/contrib/123");
        assertThat(requests.get()).isEqualTo(1); // Metadata only: no photo or author-avatar prefetch.
    }

    @Test void invalidOptionalFactsAreOmittedWithoutDroppingTheRestaurant() {
        for (String invalid : java.util.List.of("\"rating\":5.01,\"userRatingCount\":-1", "\"rating\":\"4.2\",\"userRatingCount\":1.2",
                "\"rating\":0,\"userRatingCount\":2147483648")) {
            payload = "{\"places\":[{\"id\":\"fixture-place\",\"displayName\":{\"text\":\"검증 식당\"},\"location\":{\"latitude\":37.5,\"longitude\":127},"
                    + invalid + ",\"photos\":[{\"name\":\"places/fixture-place/photos/valid\",\"authorAttributions\":[{\"displayName\":\"작성자\",\"uri\":\"javascript:alert(1)\"}]}]}]}";
            var restaurant = client(true, "fixture", Duration.ofSeconds(2)).search(location()).restaurants().get(0);
            assertThat(restaurant.rating()).isNull(); assertThat(restaurant.userRatingCount()).isNull();
            assertThat(restaurant.photos()).isEmpty();
        }
    }

    @Test void legitimateTwentyPlacePhotoMetadataOverOldBoundStillLoadsAttributionAndPhotosWithOneCall() throws Exception {
        var largePlaces = IntStream.range(0, 20).mapToObj(index -> {
            String id = "large-" + index;
            return Map.of("id", id, "displayName", Map.of("text", "Synthetic large restaurant " + index),
                    "location", Map.of("latitude", 37.5, "longitude", 127),
                    "photos", IntStream.range(0, 10).mapToObj(photo -> Map.of(
                            "name", "places/" + id + "/photos/fixture-" + photo,
                            "googleMapsUri", "https://www.google.com/maps/place/photo?fixture=" + "a".repeat(260),
                            "authorAttributions", List.of(Map.of("displayName", "가".repeat(300),
                                    "uri", "https://maps.google.com/maps/contrib/" + "a".repeat(120))))).toList());
        }).toList();
        payload = json.writeValueAsString(Map.of("places", largePlaces));
        assertThat(payload.getBytes(StandardCharsets.UTF_8).length).isGreaterThan(262144).isLessThan(GooglePlacesClient.MAX_METADATA_BYTES);
        var result = client(true, "fixture", Duration.ofSeconds(2)).searchRecommendationCandidates(location());
        assertThat(result.restaurants()).hasSize(20).allSatisfy(place -> {
            assertThat(place.photos()).hasSize(1); assertThat(place.photos().get(0).authorAttributions()).hasSize(1);
            assertThat(place.photos().get(0).authorAttributions().get(0).displayName()).hasSize(300);
        });
        assertThat(requests.get()).isEqualTo(1);
    }

    @Test void photoRequiresValidResourcePresentAttributionArrayAndItsOwnSafeMapsLink() {
        for (String photo : java.util.List.of("{\"name\":\"places/fixture-place/photos/valid\"}",
                "{\"name\":\"places/fixture-place/photos/../secret\",\"authorAttributions\":[]}",
                "{\"name\":\"https://evil.invalid/photo\",\"authorAttributions\":[]}",
                "{\"name\":\"places/fixture-place/photos/valid\",\"authorAttributions\":[],\"googleMapsUri\":\"https://evil.invalid/photo\"}",
                "{\"name\":\"places/fixture-place/photos/valid\",\"authorAttributions\":[],\"googleMapsUri\":\"https://www.google.com:443/maps/photo\"}")) {
            payload = "{\"places\":[{\"id\":\"fixture-place\",\"displayName\":{\"text\":\"검증 식당\"},\"location\":{\"latitude\":37.5,\"longitude\":127},\"photos\":[" + photo + "]}]}";
            assertThat(client(true, "fixture", Duration.ofSeconds(2)).search(location()).restaurants().get(0).photos()).isEmpty();
        }
        payload = "{\"places\":[{\"id\":\"fixture-place\",\"displayName\":{\"text\":\"검증 식당\"},\"location\":{\"latitude\":37.5,\"longitude\":127},\"photos\":[{\"name\":\"places/fixture-place/photos/valid\",\"authorAttributions\":[]}]}]}";
        var restaurant = client(true, "fixture", Duration.ofSeconds(2)).search(location()).restaurants().get(0);
        assertThat(restaurant.photos()).isEmpty(); // A listing link cannot substitute for a specific photo's source.
    }

    @Test void disabledOrMissingKeyNeverCallsProvider() {
        assertThatThrownBy(() -> client(false, "fixture", Duration.ofSeconds(2)).search(location())).isInstanceOf(PlacesUnavailableException.class);
        assertThatThrownBy(() -> client(true, "", Duration.ofSeconds(2)).search(location())).isInstanceOf(PlacesUnavailableException.class);
        assertThatThrownBy(() -> client(false, "fixture", Duration.ofSeconds(2)).searchRecommendationCandidates(location())).isInstanceOf(PlacesUnavailableException.class);
        assertThatThrownBy(() -> client(true, "", Duration.ofSeconds(2)).searchRecommendationCandidates(location())).isInstanceOf(PlacesUnavailableException.class);
        assertThat(requests.get()).isZero();
    }

    @Test void providerErrorsAreUnavailableWithoutLeakingBodyOrRetrying() {
        status = 429; payload = "secret-provider-body-containing-coordinates";
        assertThatThrownBy(() -> client(true, "fixture", Duration.ofSeconds(2)).search(location()))
                .isInstanceOf(PlacesUnavailableException.class).hasMessageNotContaining("secret-provider-body");
        assertThat(requests.get()).isEqualTo(1);
    }

    @Test void redirectsNeverForwardCredentialsOrReplayRequest() {
        status = 302;
        assertThatThrownBy(() -> client(true, "fixture", Duration.ofSeconds(2)).search(location())).isInstanceOf(PlacesUnavailableException.class);
        assertThat(requests.get()).isEqualTo(1);
    }

    @Test void slowProviderHasBoundedDeadline() {
        delay = 1000;
        long started = System.nanoTime();
        assertThatThrownBy(() -> client(true, "fixture", Duration.ofMillis(150)).search(location())).isInstanceOf(PlacesUnavailableException.class);
        assertThat(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started)).isLessThan(900);
    }

    @Test void rejectsOversizedAndMalformedProviderResponses() {
        payload = "x".repeat(GooglePlacesClient.MAX_METADATA_BYTES + 1);
        assertThatThrownBy(() -> client(true, "fixture", Duration.ofSeconds(2)).search(location())).isInstanceOf(PlacesUnavailableException.class);
        assertThat(requests.get()).isEqualTo(1);
        payload = "{\"places\":{}}";
        assertThatThrownBy(() -> client(true, "fixture", Duration.ofSeconds(2)).search(location())).isInstanceOf(PlacesUnavailableException.class);
        assertThat(requests.get()).isEqualTo(2);
    }

    @Test void validEmptyResultsStayEmptyAndInvalidCoordinatesAreNotInvented() {
        assertThat(client(true, "fixture", Duration.ofSeconds(2)).search(location()).restaurants()).isEmpty();
        payload = "{\"places\":[{\"id\":\"x\",\"displayName\":{\"text\":\"x\"},\"location\":{\"latitude\":200,\"longitude\":127}}]}";
        assertThat(client(true, "fixture", Duration.ofSeconds(2)).search(location()).restaurants()).isEmpty();
    }

    @Test void unsafeProviderLinksUseEncodedGoogleMapsFallback() {
        payload = "{\"places\":[{\"id\":\"a/b\",\"displayName\":{\"text\":\"검증 식당\"},\"location\":{\"latitude\":37.5,\"longitude\":127},\"googleMapsUri\":\"https://evil.invalid\"}]}";
        String uri = client(true, "fixture", Duration.ofSeconds(2)).search(location()).restaurants().get(0).googleMapsUri();
        assertThat(uri).startsWith("https://www.google.com/maps/search/?api=1&query=").contains("query_place_id=a%2Fb");
    }

    private URI endpoint() { return URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/"); }
    private GooglePlacesClient client(boolean enabled, String key, Duration timeout) {
        return new GooglePlacesClient(json, enabled, key,
                HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER).build(), endpoint(), timeout);
    }
    private NearbyRestaurantsRequest location() { return new NearbyRestaurantsRequest(new BigDecimal("37.5"), new BigDecimal("127"), null, null); }
    private static Map<String, Object> placeAtDistance(String id, double metres) {
        return Map.of("id", id, "displayName", Map.of("text", "검증 식당 " + id),
                "location", Map.of("latitude", 37.5 + Math.toDegrees(metres / 6371000), "longitude", 127));
    }
}
