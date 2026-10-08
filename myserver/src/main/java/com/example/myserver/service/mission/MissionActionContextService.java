package com.example.myserver.service.mission;

import com.example.myserver.repository.WeightRecordRepository;
import com.example.myserver.service.AiHealthContextService;
import java.time.LocalDate;
import org.springframework.stereotype.Service;

@Service
public class MissionActionContextService {
    private final AiHealthContextService health;
    private final DailyMissionCollectionPersistenceService persistence;
    private final WeightRecordRepository weights;
    private final PersonalizedMissionPolicy policy;

    public MissionActionContextService(AiHealthContextService health,
            DailyMissionCollectionPersistenceService persistence, WeightRecordRepository weights,
            PersonalizedMissionPolicy policy) {
        this.health = health; this.persistence = persistence; this.weights = weights; this.policy = policy;
    }
    public MissionActionPlanningContext create(Long memberId, LocalDate today) {
        var snapshot = health.create(memberId);
        var latest = weights.findFirstByMemberIdAndDateLessThanEqualOrderByDateDesc(memberId, today)
                .map(w -> new MissionActionPlanningContext.WeightFact(w.getWeight(), w.getDate())).orElse(null);
        return policy.create(snapshot, today, persistence.recentActionCodes(memberId, today), latest);
    }
}
