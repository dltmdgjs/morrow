package com.example.myserver.controller;

import com.example.myserver.dto.places.NearbyRecommendationsResponse;
import com.example.myserver.dto.places.NearbyRestaurantsRequest;
import com.example.myserver.service.places.NearbyRecommendationService;
import com.example.myserver.service.places.PlacesRateLimiter;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/members/{memberId}/nearby-restaurants/recommendations")
public class NearbyRecommendationsController {
    private final NearbyRecommendationService recommendations;
    private final PlacesRateLimiter limiter;
    public NearbyRecommendationsController(NearbyRecommendationService recommendations, PlacesRateLimiter limiter) {
        this.recommendations = recommendations; this.limiter = limiter;
    }
    @PostMapping public NearbyRecommendationsResponse recommend(@PathVariable Long memberId,
            @Valid @RequestBody NearbyRestaurantsRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        limiter.acquire(memberId);
        return recommendations.recommend(memberId, request);
    }
}
