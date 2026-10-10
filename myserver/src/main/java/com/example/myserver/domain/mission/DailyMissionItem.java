package com.example.myserver.domain.mission;

import jakarta.persistence.*;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

@Entity
@Table(name = "daily_mission_items", uniqueConstraints = {
        @UniqueConstraint(name = "uk_mission_item_set_slot", columnNames = {"mission_set_id", "slot"}),
        @UniqueConstraint(name = "uk_mission_item_set_action", columnNames = {"mission_set_id", "action_code"})
}, indexes = @Index(name = "idx_mission_item_set", columnList = "mission_set_id"))
public class DailyMissionItem {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "mission_set_id", nullable = false) private DailyMissionSet missionSet;
    @Column(nullable = false) private int slot;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20) private MissionKind kind;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20) private MissionActionCategory category;
    @Column(name = "action_code", nullable = false, length = 64) private String actionCode;
    @Column(name = "target_value", nullable = false, precision = 8, scale = 2) private BigDecimal targetValue;
    @Column(name = "target_unit", nullable = false, length = 20) private String targetUnit;
    @Column(nullable = false, length = 80) private String title;
    @Column(nullable = false, length = 300) private String description;
    @Column(nullable = false, length = 300) private String reason;
    @Enumerated(EnumType.STRING) @Column(nullable = false, length = 20) private MissionStatus status;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "completed_at") private Instant completedAt;

    protected DailyMissionItem() {}
    public DailyMissionItem(DailyMissionSet missionSet, int slot, MissionKind kind, MissionActionCategory category,
            String actionCode, BigDecimal targetValue, String targetUnit, String title,
            String description, String reason, Instant now) {
        this.missionSet = Objects.requireNonNull(missionSet);
        this.slot = slot;
        this.kind = Objects.requireNonNull(kind);
        this.category = Objects.requireNonNull(category);
        this.actionCode = Objects.requireNonNull(actionCode);
        this.targetValue = Objects.requireNonNull(targetValue).setScale(2);
        this.targetUnit = Objects.requireNonNull(targetUnit);
        this.title = Objects.requireNonNull(title);
        this.description = Objects.requireNonNull(description);
        this.reason = Objects.requireNonNull(reason);
        this.status = MissionStatus.ACTIVE;
        this.createdAt = Objects.requireNonNull(now).truncatedTo(ChronoUnit.MICROS);
    }
    public void complete(Instant now) {
        if (status != MissionStatus.ACTIVE) throw new IllegalStateException("Mission item is not active");
        status = MissionStatus.COMPLETED;
        completedAt = Objects.requireNonNull(now).truncatedTo(ChronoUnit.MICROS);
    }
    public Long getId() { return id; }
    public DailyMissionSet getMissionSet() { return missionSet; }
    public int getSlot() { return slot; }
    public MissionKind getKind() { return kind; }
    public MissionActionCategory getCategory() { return category; }
    public String getActionCode() { return actionCode; }
    public BigDecimal getTargetValue() { return targetValue; }
    public String getTargetUnit() { return targetUnit; }
    public String getTitle() { return title; }
    public String getDescription() { return description; }
    public String getReason() { return reason; }
    public MissionStatus getStatus() { return status; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getCompletedAt() { return completedAt; }
}
