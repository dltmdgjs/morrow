package com.example.myserver.controller;

import com.example.myserver.dto.places.NearbyRestaurantsRequest;
import com.example.myserver.dto.places.NearbyRestaurantsResponse;
import com.example.myserver.exception.MemberNotFoundException;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.service.places.GooglePlacesClient;
import com.example.myserver.service.places.PlacesRateLimiter;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/members/{memberId}/nearby-restaurants")
public class NearbyRestaurantsController {
    private final GooglePlacesClient places;
    private final PlacesRateLimiter limiter;
    private final MemberRepository members;

    public NearbyRestaurantsController(GooglePlacesClient places, PlacesRateLimiter limiter, MemberRepository members) {
        this.places = places; this.limiter = limiter; this.members = members;
    }

    @PostMapping
    public NearbyRestaurantsResponse search(@PathVariable Long memberId,
            @Valid @RequestBody NearbyRestaurantsRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        if (!members.existsById(memberId)) throw new MemberNotFoundException();
        limiter.acquire(memberId);
        return places.search(request);
    }
}
