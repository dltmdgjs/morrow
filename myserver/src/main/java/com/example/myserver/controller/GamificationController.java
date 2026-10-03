package com.example.myserver.controller;

import com.example.myserver.dto.gamification.GamificationProgressResponse;
import com.example.myserver.service.GamificationService;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/members/{memberId}/gamification")
public class GamificationController {
    private final GamificationService service;
    public GamificationController(GamificationService service) { this.service = service; }
    @GetMapping("/progress")
    public GamificationProgressResponse progress(@PathVariable Long memberId) {
        return service.progress(memberId);
    }
}
