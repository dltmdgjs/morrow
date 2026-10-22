package com.example.myserver.service.places;

import com.example.myserver.dto.places.NearbyRecommendationsResponse;
import com.example.myserver.dto.places.NearbyRestaurantsRequest;
import org.springframework.stereotype.Service;
import java.util.LinkedHashMap;
import java.util.List;

@Service
public class NearbyRecommendationService {
    private final PersonalDiningContextService contexts;
    private final GooglePlacesClient places;
    private final DiningRecommendationRanker ranker;
    private final MealGuidanceService guidance;
    private final AutomaticMenuPersonalizationService menuPersonalization;
    @org.springframework.beans.factory.annotation.Autowired
    public NearbyRecommendationService(PersonalDiningContextService contexts, GooglePlacesClient places,
            DiningRecommendationRanker ranker, MealGuidanceService guidance, AutomaticMenuPersonalizationService menuPersonalization) {
        this.contexts = contexts; this.places = places; this.ranker = ranker; this.guidance = guidance;
        this.menuPersonalization = menuPersonalization;
    }
    public NearbyRecommendationService(PersonalDiningContextService contexts, GooglePlacesClient places,
            DiningRecommendationRanker ranker, MealGuidanceService guidance) {
        this(contexts, places, ranker, guidance, null);
    }
    public NearbyRecommendationsResponse recommend(Long memberId, NearbyRestaurantsRequest request) {
        var context = contexts.createForMenuDiscovery(memberId); // Read transaction finishes before network I/O.
        var mealGuidance = guidance.generate(memberId, request.mealGuidanceConsentVersion(), context);
        var location = request.locationOnly();
        var original = places.searchRecommendationCandidates(location); // Google never receives health/consent.
        var types = MealGuidanceService.searchTypes(mealGuidance);
        var results = original;
        boolean lackingMenuDiversity = menuPersonalization != null
                && menuPersonalization.needsMenuDiscovery(request.mealGuidanceConsentVersion(), context, original);
        if (!types.isEmpty() && (original.restaurants().stream().filter(place -> matches(place.types(), types)).count() < 3
                || lackingMenuDiversity)) {
            try {
                // One shared supplemental slot, never a third call. Culinary discovery is not an
                // AI health endorsement, so keep those valid candidates even outside AI type groups.
                var related = lackingMenuDiversity ? places.searchMenuCoverageCandidates(location)
                        : places.searchRelatedRecommendationCandidates(location, types);
                var unique = new LinkedHashMap<String, com.example.myserver.dto.places.NearbyRestaurantsResponse.Restaurant>();
                original.restaurants().forEach(place -> unique.putIfAbsent(place.placeId(), place));
                related.restaurants().forEach(place -> unique.putIfAbsent(place.placeId(), place));
                if (lackingMenuDiversity || unique.values().stream().anyMatch(place -> matches(place.types(), types)))
                    results = new com.example.myserver.dto.places.NearbyRestaurantsResponse(original.provider(), original.attribution(),
                            original.ranking(), List.copyOf(unique.values()));
            } catch (PlacesUnavailableException ignored) {
                // Supplemental discovery must not replace a successful base search with a connection error.
            }
        }
        if (Integer.valueOf(2).equals(request.mealGuidanceConsentVersion()) && menuPersonalization != null)
            return ranker.rankWithPersonalization(results, context, mealGuidance,
                    menuPersonalization.compare(memberId, request.mealGuidanceConsentVersion(), context, results));
        return ranker.rankWithMealGuidance(results, context, mealGuidance);
    }
    private static boolean matches(List<String> placeTypes, List<String> relatedTypes) {
        return placeTypes != null && placeTypes.stream().anyMatch(relatedTypes::contains);
    }
}
