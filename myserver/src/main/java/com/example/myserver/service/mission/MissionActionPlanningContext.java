package com.example.myserver.service.mission;

import com.example.myserver.dto.ai.AiHealthContext;
import java.time.LocalDate;
import java.util.List;

/** Bounded health snapshot and a closed action vocabulary. No identity/contact information. */
public record MissionActionPlanningContext(LocalDate today, AiHealthContext health,
        List<MissionActionCandidate> basicActions, List<MissionActionCandidate> eligibleActions,
        List<String> recentActionCodes, int personalCount, WeightFact latestKnownWeight) {
    public MissionActionPlanningContext {
        basicActions = List.copyOf(basicActions);
        eligibleActions = List.copyOf(eligibleActions);
        recentActionCodes = List.copyOf(recentActionCodes);
    }
    public record WeightFact(java.math.BigDecimal weight, LocalDate date) {}
}
