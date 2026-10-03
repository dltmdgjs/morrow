package com.example.myserver.controller;

import com.example.myserver.dto.mission.DailyMissionResponse;
import com.example.myserver.service.mission.DailyMissionService;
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
    public DailyMissionController(DailyMissionService missions) { this.missions = missions; }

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
}
