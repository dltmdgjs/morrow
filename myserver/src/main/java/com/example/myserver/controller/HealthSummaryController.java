package com.example.myserver.controller;

import com.example.myserver.dto.health.HealthSummaryResponse;
import com.example.myserver.service.HealthSummaryService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

@RestController
@RequestMapping("/api/members/{memberId}/health-summary")
public class HealthSummaryController {
    private final HealthSummaryService service;

    public HealthSummaryController(HealthSummaryService service) {
        this.service = service;
    }

    @GetMapping
    public HealthSummaryResponse get(
            @PathVariable Long memberId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate startDate,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate endDate) {
        return service.get(memberId, startDate, endDate);
    }
}
