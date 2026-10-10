package com.example.myserver.controller;

import com.example.myserver.dto.mission.DailyMissionResponse;
import com.example.myserver.dto.mission.DailyMissionCollectionResponse;
import com.example.myserver.service.mission.DailyMissionService;
import com.example.myserver.service.mission.DailyMissionCollectionService;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/members/{memberId}/daily-missions")
public class DailyMissionController {
    private final DailyMissionService missions;
    private final DailyMissionCollectionService collections;
    public DailyMissionController(DailyMissionService missions, DailyMissionCollectionService collections) {
        this.missions = missions;
        this.collections = collections;
    }

    @GetMapping("/today/collection")
    public ResponseEntity<DailyMissionCollectionResponse> todayCollection(@PathVariable Long memberId) {
        return collectionResponse(collections.getToday(memberId));
    }

    @PostMapping("/today/collection")
    public ResponseEntity<DailyMissionCollectionResponse> ensureTodayCollection(@PathVariable Long memberId) {
        return collectionResponse(collections.ensureToday(memberId));
    }

    @PostMapping("/items/{itemId}/complete")
    public DailyMissionCollectionResponse completeItem(@PathVariable Long memberId, @PathVariable Long itemId) {
        return collections.complete(memberId, itemId);
    }

    @GetMapping("/today")
    public ResponseEntity<DailyMissionResponse> today(@PathVariable Long memberId) {
        return response(missions.getToday(memberId));
    }

    @PostMapping("/today")
    public ResponseEntity<DailyMissionResponse> ensureToday(@PathVariable Long memberId) {
        return response(missions.ensureToday(memberId));
    }

    @PostMapping("/{missionId}/complete")
    public DailyMissionResponse complete(@PathVariable Long memberId, @PathVariable Long missionId) {
        return missions.complete(memberId, missionId);
    }

    private static ResponseEntity<DailyMissionResponse> response(DailyMissionResponse mission) {
        return ResponseEntity.status("PENDING".equals(mission.status()) ? HttpStatus.ACCEPTED : HttpStatus.OK)
                .body(mission);
    }

    private static ResponseEntity<DailyMissionCollectionResponse> collectionResponse(DailyMissionCollectionResponse collection) {
        return ResponseEntity.status("PENDING".equals(collection.status()) ? HttpStatus.ACCEPTED : HttpStatus.OK)
                .body(collection);
    }
}
