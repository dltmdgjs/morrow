package com.example.myserver.service.mission;

import com.example.myserver.domain.mission.MissionCategory;
import com.example.myserver.domain.mission.MissionStatus;
import java.time.LocalDate;
import java.util.List;

public record MissionPlanningContext(LocalDate today, List<MissionContextFact> facts,
        List<RecentMission> recentMissions, boolean meaningful, MissionCategory preferredCategory) {
    public MissionPlanningContext {
        facts = List.copyOf(facts);
        recentMissions = List.copyOf(recentMissions);
    }

    public MissionPlanningContext(LocalDate today, List<MissionContextFact> facts,
            List<RecentMission> recentMissions, boolean meaningful) {
        this(today, facts, recentMissions, meaningful, null);
    }

    public record RecentMission(MissionCategory category, String title, String description,
            MissionStatus status) {}
}
