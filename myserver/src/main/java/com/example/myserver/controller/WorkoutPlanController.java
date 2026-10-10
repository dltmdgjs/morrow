package com.example.myserver.controller;

import com.example.myserver.dto.workout.*;
import com.example.myserver.service.WorkoutPlanService;
import jakarta.validation.Valid;
import java.time.LocalDate;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/members/{memberId}/workout-plans")
public class WorkoutPlanController {
    private final WorkoutPlanService plans;
    public WorkoutPlanController(WorkoutPlanService plans) { this.plans = plans; }

    @GetMapping
    public WorkoutPlanCollectionResponse get(@PathVariable Long memberId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return plans.get(memberId, date);
    }

    @PostMapping
    public WorkoutPlanCollectionResponse create(@PathVariable Long memberId,
            @Valid @RequestBody WorkoutPlanCreateRequest request) {
        return plans.create(memberId, request);
    }

    @PostMapping("/{planId}/items/{itemId}/complete")
    public WorkoutPlanCollectionResponse complete(@PathVariable Long memberId, @PathVariable Long planId,
            @PathVariable Long itemId, @Valid @RequestBody WorkoutPlanCompleteRequest request) {
        return plans.complete(memberId, planId, itemId, request);
    }
}
