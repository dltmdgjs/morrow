package com.example.myserver.domain.workout;

import jakarta.persistence.*;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/** Completion is a durable tombstone, not a query for whether the user later kept the record. */
@Entity
@Table(name = "workout_plan_items", uniqueConstraints = {
        @UniqueConstraint(name = "uk_workout_item_plan_slot", columnNames = {"plan_id", "item_slot"}),
        @UniqueConstraint(name = "uk_workout_item_record", columnNames = "exercise_record_id")},
        indexes = @Index(name = "idx_workout_item_plan", columnList = "plan_id,item_slot"))
public class WorkoutPlanItem {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "plan_id", nullable = false) private WorkoutPlan plan;
    @Column(name = "item_slot", nullable = false) private int slot;
    // Catalog ID and name are snapshots; an inactive catalog entry cannot block reading the plan.
    @Column(name = "exercise_master_id", nullable = false) private Long exerciseMasterId;
    @Column(nullable = false, length = 100) private String name;
    @Column(name = "duration_minutes", nullable = false) private Integer durationMinutes;
    @Column(nullable = false, length = 200) private String reason;
    @Column(nullable = false) private boolean completed;
    // No FK to ordinary records: deleting a record never silently resurrects its completed item.
    @Column(name = "exercise_record_id") private Long exerciseRecordId;
    @Column(name = "calories_burned") private Integer caloriesBurned;
    @Column(name = "completed_at") private Instant completedAt;

    protected WorkoutPlanItem() {}

    public WorkoutPlanItem(WorkoutPlan plan, int slot, Long exerciseMasterId, String name,
            Integer durationMinutes, String reason) {
        this.plan = Objects.requireNonNull(plan);
        if (slot < 0 || slot >= 5 || exerciseMasterId == null || exerciseMasterId < 1
                || durationMinutes == null || durationMinutes < 1 || durationMinutes > 180
                || name == null || name.isBlank() || name.length() > 100
                || reason == null || reason.isBlank() || reason.length() > 200)
            throw new IllegalArgumentException("운동 계획 항목이 올바르지 않습니다.");
        this.slot = slot;
        this.exerciseMasterId = exerciseMasterId;
        this.name = name;
        this.durationMinutes = durationMinutes;
        this.reason = reason;
    }

    public void complete(Long recordId, Integer calories, Instant now) {
        if (completed) return;
        if (recordId == null || recordId < 1 || calories == null || calories < 0)
            throw new IllegalArgumentException("저장된 운동 기록이 필요합니다.");
        exerciseRecordId = recordId;
        caloriesBurned = calories;
        completedAt = Objects.requireNonNull(now).truncatedTo(ChronoUnit.MICROS);
        completed = true;
    }

    public Long getId() { return id; }
    public WorkoutPlan getPlan() { return plan; }
    public int getSlot() { return slot; }
    public Long getExerciseMasterId() { return exerciseMasterId; }
    public String getName() { return name; }
    public Integer getDurationMinutes() { return durationMinutes; }
    public String getReason() { return reason; }
    public boolean isCompleted() { return completed; }
    public Long getExerciseRecordId() { return exerciseRecordId; }
    public Integer getCaloriesBurned() { return caloriesBurned; }
    public Instant getCompletedAt() { return completedAt; }
}
