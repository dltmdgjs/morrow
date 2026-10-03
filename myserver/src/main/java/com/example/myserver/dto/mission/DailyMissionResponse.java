package com.example.myserver.dto.mission;

import com.example.myserver.domain.mission.*;
import java.time.Instant;
import java.time.LocalDate;

public record DailyMissionResponse(
        Long id,
        LocalDate missionDate,
        MissionCategory category,
        String title,
        String description,
        String reason,
        String status,
        int rewardXp,
        MissionGenerationSource generationSource,
        Instant completedAt) {
    public static DailyMissionResponse from(DailyMission mission, int rewardXp) {
        return new DailyMissionResponse(mission.getId(), mission.getMissionDate(), mission.getCategory(),
                mission.getTitle(), mission.getDescription(), mission.getReason(),
                mission.pending() ? "PENDING" : mission.getStatus().name(), rewardXp,
                mission.getGenerationSource(), mission.getCompletedAt());
    }
}
