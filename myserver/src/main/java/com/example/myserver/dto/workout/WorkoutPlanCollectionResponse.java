package com.example.myserver.dto.workout;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import com.example.myserver.dto.record.RecordFeedbackResponse;
import com.fasterxml.jackson.annotation.JsonInclude;

public record WorkoutPlanCollectionResponse(LocalDate date, List<Plan> plans,
        @JsonInclude(JsonInclude.Include.NON_NULL) RecordFeedbackResponse recordFeedback) {
    public WorkoutPlanCollectionResponse(LocalDate date, List<Plan> plans) { this(date, plans, null); }
    public WorkoutPlanCollectionResponse { plans = List.copyOf(plans); }
    public WorkoutPlanCollectionResponse withRecordFeedback(RecordFeedbackResponse feedback) {
        return new WorkoutPlanCollectionResponse(date, plans, feedback);
    }

    public record Plan(Long id, LocalDate date, Long sourceMessageId, String title, List<Item> items,
            int completedCount, int totalCount, int totalMinutes) {
        public Plan { items = List.copyOf(items); }
    }

    public record Item(Long id, Long exerciseMasterId, String name, Integer durationMinutes, String reason,
            boolean completed, Long exerciseRecordId, Integer caloriesBurned, Instant completedAt) {}
}
