package com.example.myserver.controller;

import com.example.myserver.dto.places.MenuComparisonRequest;
import com.example.myserver.dto.places.MenuComparisonResponse;
import com.example.myserver.service.places.MenuComparisonService;
import com.example.myserver.service.places.MenuComparisonRateLimiter;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/members/{memberId}/dining/menu-comparisons")
public class MenuComparisonController {
    private final MenuComparisonService comparisons;
    private final MenuComparisonRateLimiter limiter;
    public MenuComparisonController(MenuComparisonService comparisons, MenuComparisonRateLimiter limiter) {
        this.comparisons = comparisons; this.limiter = limiter;
    }
    @PostMapping public MenuComparisonResponse compare(@PathVariable Long memberId,
            @Valid @RequestBody MenuComparisonRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        limiter.acquire(memberId);
        return comparisons.compare(memberId, request);
    }
}
