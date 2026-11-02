package com.example.myserver.service.places;

import com.example.myserver.dto.places.NearbyRecommendationsResponse.*;
import com.example.myserver.dto.places.NearbyRestaurantsRequest;
import com.example.myserver.dto.places.NearbyRestaurantsResponse;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.*;

class NearbyMealGuidanceServiceTest {
    private final PersonalDiningContextService contexts = mock(PersonalDiningContextService.class);
    private final GooglePlacesClient google = mock(GooglePlacesClient.class);
    private final OfficialMenuCatalog catalog = mock(OfficialMenuCatalog.class);
    private final MealGuidanceGenerator generator = mock(MealGuidanceGenerator.class);
    private final MealGuidanceService guidance = new MealGuidanceService(generator, new ObjectMapper(),
            Clock.fixed(Instant.parse("2026-10-11T00:00:00Z"), ZoneId.of("Asia/Seoul")), true, Duration.ofSeconds(5));
    private final NearbyRecommendationService service = new NearbyRecommendationService(contexts, google, new DiningRecommendationRanker(catalog), guidance);
    @BeforeEach void fixture() {
        when(contexts.createForMenuDiscovery(1L)).thenReturn(MealGuidanceServiceTest.context(1800, true, false, "23"));
        when(generator.generate(any())).thenReturn("{\"directions\":[{\"directionId\":\"BALANCED_MEAL\",\"evidenceIds\":[\"SAVED_GOAL\",\"TODAY_FOOD\"]}]}");
        when(google.searchRelatedRecommendationCandidates(any(), anyList())).thenReturn(places(List.of()));
    }
    @AfterEach void close() { guidance.close(); }

    @Test void fewerThanThreeRelatedCandidatesTriggersOnlyOneSupplementAndKeepsSameLocationRadius() {
        when(google.searchRecommendationCandidates(any())).thenReturn(places(List.of(place("ordinary", "restaurant", 30), place("one", "korean_restaurant", 200))));
        when(google.searchRelatedRecommendationCandidates(any(), anyList())).thenReturn(places(List.of(place("one", "korean_restaurant", 200),
                place("two", "japanese_restaurant", 400), place("three", "mediterranean_restaurant", 600))));
        var result = service.recommend(1L, request(1500, 1));
        assertThat(result.ranking()).isEqualTo("MEAL_GUIDANCE_TYPES");
        assertThat(result.restaurants()).extracting(RestaurantRecommendation::placeId).containsExactly("one", "two", "three", "ordinary");
        assertThat(result.restaurants().get(0).recommendationBasis()).isEqualTo("TYPE_GUIDANCE");
        assertThat(result.restaurants().get(0).recommendedMenus()).isEmpty();
        assertThat(result.restaurants().get(0).orderingTips()).isNotEmpty().allMatch(tip -> tip.contains("있다면") || tip.contains("있는지"));
        var captured = ArgumentCaptor.forClass(NearbyRestaurantsRequest.class);
        verify(google).searchRecommendationCandidates(captured.capture());
        verify(google).searchRelatedRecommendationCandidates(captured.capture(), eq(List.of("korean_restaurant", "japanese_restaurant", "mediterranean_restaurant")));
        assertThat(captured.getAllValues()).allSatisfy(input -> {
            assertThat(input.latitude()).isEqualByComparingTo("37.5"); assertThat(input.longitude()).isEqualByComparingTo("127");
            assertThat(input.effectiveRadius()).isEqualTo(1500); assertThat(input.mealGuidanceConsentVersion()).isNull();
        });
        verifyNoMoreInteractions(google);
    }

    @Test void threeRelatedCandidatesAvoidSupplementEvenIfOriginalHasTwentyRestaurants() {
        when(google.searchRecommendationCandidates(any())).thenReturn(places(List.of(place("one", "korean_restaurant", 300),
                place("two", "japanese_restaurant", 200), place("three", "korean_restaurant", 100))));
        service.recommend(1L, request(1000, 1));
        verify(google).searchRecommendationCandidates(any()); verify(google, never()).searchRelatedRecommendationCandidates(any(), anyList());
    }

    @Test void supplementalRelatedRowsArePrioritizedBeforeFinalTwentyLimitAndDuplicateIdsAreRemoved() {
        List<NearbyRestaurantsResponse.Restaurant> original = new ArrayList<>();
        for (int index = 0; index < 20; index++) original.add(place("ordinary" + index, "restaurant", index * 10 + 1));
        when(google.searchRecommendationCandidates(any())).thenReturn(places(original));
        when(google.searchRelatedRecommendationCandidates(any(), anyList())).thenReturn(places(List.of(place("ordinary1", "restaurant", 11),
                place("related", "japanese_restaurant", 900))));
        var result = service.recommend(1L, request(1500, 1));
        assertThat(result.restaurants()).hasSize(20);
        assertThat(result.restaurants().get(0).placeId()).isEqualTo("related");
        assertThat(result.restaurants().stream().map(RestaurantRecommendation::placeId).distinct().count()).isEqualTo(20);
    }

    @Test void supplementFailureAndNoRelatedTypesKeepOrdinaryPopularityInOriginalOrder() {
        var original = places(List.of(place("far", "restaurant", 900), place("near", "restaurant", 10)));
        when(google.searchRecommendationCandidates(any())).thenReturn(original);
        when(google.searchRelatedRecommendationCandidates(any(), anyList())).thenThrow(new PlacesUnavailableException());
        var result = service.recommend(1L, request(1500, 1));
        assertThat(result.ranking()).isEqualTo("POPULARITY");
        assertThat(result.restaurants()).extracting(RestaurantRecommendation::placeId).containsExactly("far", "near");
        assertThat(result.restaurants()).allSatisfy(place -> {
            assertThat(place.recommendationBasis()).isEqualTo("GENERAL_DISCOVERY"); assertThat(place.orderingTips()).isEmpty();
            assertThat(place.recommendationReasons().toString()).doesNotContain("적합", "부족", "메뉴가", "없어요");
        });
    }

    @Test void noConsentUnsupportedConsentAndAiFailureUseOnePopularitySearchOnly() {
        when(google.searchRecommendationCandidates(any())).thenReturn(places(List.of(place("ordinary", "restaurant", 100))));
        for (Integer consent : new Integer[]{null, 0, 3}) assertThat(service.recommend(1L, request(1500, consent)).ranking()).isEqualTo("POPULARITY");
        verifyNoInteractions(generator); verify(google, times(3)).searchRecommendationCandidates(any());
        when(generator.generate(any())).thenThrow(new IllegalStateException("fixture"));
        assertThat(service.recommend(1L, request(1500, 1)).mealGuidance().status()).isEqualTo("UNAVAILABLE");
        verify(google, times(4)).searchRecommendationCandidates(any()); verify(google, never()).searchRelatedRecommendationCandidates(any(), anyList());
    }

    @Test void radiusAndRefreshAlwaysSearchGoogleButReuseOnlyOwnPersonalizationUntilRecordsChange() {
        when(google.searchRecommendationCandidates(any())).thenReturn(places(List.of(place("one", "korean_restaurant", 30),
                place("two", "japanese_restaurant", 50), place("three", "korean_restaurant", 70))));
        service.recommend(1L, request(100, 1)); service.recommend(1L, request(500, 1)); service.recommend(1L, request(500, 1));
        verify(generator).generate(any()); verify(google, times(3)).searchRecommendationCandidates(any());
        when(contexts.createForMenuDiscovery(1L)).thenReturn(MealGuidanceServiceTest.context(2000, true, false, "40"));
        service.recommend(1L, request(500, 1)); verify(generator, times(2)).generate(any()); verify(google, times(4)).searchRecommendationCandidates(any());
    }

    @Test void relatedCategoryCardsUseComplementaryCategoryMixingInsteadOfRepeatingThreeTimes() {
        when(generator.generate(any())).thenReturn("{\"directions\":[{\"directionId\":\"BALANCED_MEAL\",\"evidenceIds\":[\"SAVED_GOAL\"]},"
                + "{\"directionId\":\"PROTEIN_OPTIONS\",\"evidenceIds\":[\"TODAY_FOOD\"]}]}");
        when(google.searchRecommendationCandidates(any())).thenReturn(places(List.of(place("k1", "korean_restaurant", 10), place("k2", "korean_restaurant", 20),
                place("k3", "korean_restaurant", 30), place("k4", "korean_restaurant", 40), place("s1", "seafood_restaurant", 100), place("s2", "seafood_restaurant", 110))));
        var result = service.recommend(1L, request(500, 1));
        assertThat(result.restaurants()).extracting(RestaurantRecommendation::placeId).containsExactly("k1", "k2", "s1", "k3", "k4", "s2");
        assertThat(result.restaurants()).allSatisfy(place -> assertThat(place.recommendationBasis()).isEqualTo("TYPE_GUIDANCE"));
    }

    @Test void sameDistanceBandUsesReviewCountAdjustedRatingButNeverDisplaysInventedRatings() {
        when(google.searchRecommendationCandidates(any())).thenReturn(places(List.of(rated("few", 20, 5.0, 1), rated("many", 40, 4.6, 200),
                rated("unknown", 30, null, null))));
        var result = service.recommend(1L, request(500, 1));
        assertThat(result.restaurants()).extracting(RestaurantRecommendation::placeId).containsExactly("many", "few", "unknown");
        assertThat(result.restaurants().get(2).rating()).isNull();
    }

    private static NearbyRestaurantsRequest request(int radius, Integer consent) { return new NearbyRestaurantsRequest(new BigDecimal("37.5"), new BigDecimal("127"), radius, 8, consent); }
    private static NearbyRestaurantsResponse places(List<NearbyRestaurantsResponse.Restaurant> values) { return new NearbyRestaurantsResponse("GOOGLE_PLACES", "Google Maps", "POPULARITY", values); }
    private static NearbyRestaurantsResponse.Restaurant place(String id, String type, long meters) { return new NearbyRestaurantsResponse.Restaurant(id, "Synthetic " + id, "Fixture", 37.5, 127, meters, "https://maps.google.com/", List.of(), List.of(type)); }
    private static NearbyRestaurantsResponse.Restaurant rated(String id, long meters, Double rating, Integer count) { return new NearbyRestaurantsResponse.Restaurant(id, "Synthetic " + id, "Fixture", 37.5, 127, meters, "https://maps.google.com/", List.of(), List.of("korean_restaurant"), rating, count, List.of()); }
}
