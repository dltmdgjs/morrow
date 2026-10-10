package com.example.myserver.dto.mission;

import com.example.myserver.domain.mission.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public record DailyMissionCollectionResponse(Long id, LocalDate missionDate, String status, List<Item> items,
        int completedCount, int totalCount, int basicCount, int personalCount, int dailyRewardXp,
        boolean dailyRewardAwarded, MissionGenerationSource generationSource) {
    public DailyMissionCollectionResponse { items = List.copyOf(items); }

    public record Item(Long id, MissionKind kind, MissionActionCategory category, String actionCode,
            BigDecimal targetValue, String targetUnit, String title, String description, String reason,
            String status, Instant completedAt) {
        public static Item from(DailyMissionItem item) {
            return new Item(item.getId(), item.getKind(), item.getCategory(), item.getActionCode(),
                    item.getTargetValue(), item.getTargetUnit(), item.getTitle(), item.getDescription(),
                    item.getReason(), item.getStatus().name(), item.getCompletedAt());
        }
    }
}
