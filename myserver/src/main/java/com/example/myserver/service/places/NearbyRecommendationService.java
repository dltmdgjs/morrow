package com.example.myserver.service.places;

import com.example.myserver.dto.places.NearbyRecommendationsResponse;
import com.example.myserver.dto.places.NearbyRestaurantsRequest;
import org.springframework.stereotype.Service;

@Service
public class NearbyRecommendationService {
    private final PersonalDiningContextService contexts;
    private final GooglePlacesClient places;
    private final DiningRecommendationRanker ranker;
    public NearbyRecommendationService(PersonalDiningContextService contexts, GooglePlacesClient places, DiningRecommendationRanker ranker) {
        this.contexts = contexts; this.places = places; this.ranker = ranker;
    }
    public NearbyRecommendationsResponse recommend(Long memberId, NearbyRestaurantsRequest request) {
        var context = contexts.create(memberId); // Read transaction finishes before network I/O.
        var results = places.search(request); // Only coordinates/radius/result count; never context or a health-derived query.
        return ranker.rank(results, context);
    }
}
