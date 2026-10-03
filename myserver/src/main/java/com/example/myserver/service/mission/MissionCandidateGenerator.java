package com.example.myserver.service.mission;

public interface MissionCandidateGenerator {
    MissionCandidate generate(MissionPlanningContext context, boolean constrained,
            MissionGenerationMetrics metrics);
}
