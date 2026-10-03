package com.example.myserver.domain.mission;

import com.example.myserver.domain.member.Member;
import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Objects;

@Entity
@Table(name = "daily_missions", uniqueConstraints = @UniqueConstraint(
        name = "uk_daily_mission_member_date", columnNames = {"member_id", "mission_date"}),
        indexes = @Index(name = "idx_daily_mission_member_date", columnList = "member_id,mission_date"))
public class DailyMission {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "member_id", nullable = false) private Member member;
    @Column(name = "mission_date", nullable = false) private LocalDate missionDate;
    @Enumerated(EnumType.STRING) @Column(length = 20) private MissionCategory category;
    @Column(length = 80) private String title;
    @Column(length = 300) private String description;
    @Column(length = 300) private String reason;
    @Enumerated(EnumType.STRING) @Column(name = "generation_source", length = 20)
    private MissionGenerationSource generationSource;
    @Enumerated(EnumType.STRING) @Column(name = "generation_status", nullable = false, length = 20)
    private MissionGenerationStatus generationStatus;
    @Enumerated(EnumType.STRING) @Column(name = "status", nullable = false, length = 20)
    private MissionStatus status;
    @Column(name = "attempt_token", length = 36) private String attemptToken;
    @Column(name = "claimed_at", nullable = false) private Instant claimedAt;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "generated_at") private Instant generatedAt;
    @Column(name = "completed_at") private Instant completedAt;

    protected DailyMission() {}

    public DailyMission(Member member, LocalDate missionDate, String attemptToken, Instant now) {
        this.member = Objects.requireNonNull(member);
        this.missionDate = Objects.requireNonNull(missionDate);
        this.attemptToken = Objects.requireNonNull(attemptToken);
        this.claimedAt = Objects.requireNonNull(now);
        this.createdAt = now;
        this.generationStatus = MissionGenerationStatus.PENDING;
        this.status = MissionStatus.ACTIVE;
    }

    public boolean pending() { return generationStatus == MissionGenerationStatus.PENDING; }
    public boolean claimedBy(String token) { return pending() && Objects.equals(attemptToken, token); }
    public void reclaim(String token, Instant now) {
        if (!pending()) throw new IllegalStateException("Ready mission cannot be reclaimed");
        attemptToken = Objects.requireNonNull(token);
        claimedAt = Objects.requireNonNull(now);
    }
    public void ready(MissionCategory category, String title, String description, String reason,
            MissionGenerationSource source, Instant now) {
        if (!pending()) throw new IllegalStateException("Mission is already ready");
        this.category = Objects.requireNonNull(category);
        this.title = Objects.requireNonNull(title);
        this.description = Objects.requireNonNull(description);
        this.reason = Objects.requireNonNull(reason);
        this.generationSource = Objects.requireNonNull(source);
        this.generationStatus = MissionGenerationStatus.READY;
        this.generatedAt = Objects.requireNonNull(now);
        this.attemptToken = null;
    }
    public void complete(Instant now) {
        if (pending() || status != MissionStatus.ACTIVE) throw new IllegalStateException("Mission is not active");
        status = MissionStatus.COMPLETED;
        completedAt = Objects.requireNonNull(now);
    }
    public void expire() {
        if (!pending() && status == MissionStatus.ACTIVE) status = MissionStatus.EXPIRED;
    }

    public Long getId() { return id; }
    public Member getMember() { return member; }
    public LocalDate getMissionDate() { return missionDate; }
    public MissionCategory getCategory() { return category; }
    public String getTitle() { return title; }
    public String getDescription() { return description; }
    public String getReason() { return reason; }
    public MissionGenerationSource getGenerationSource() { return generationSource; }
    public MissionGenerationStatus getGenerationStatus() { return generationStatus; }
    public MissionStatus getStatus() { return status; }
    public Instant getClaimedAt() { return claimedAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getGeneratedAt() { return generatedAt; }
    public Instant getCompletedAt() { return completedAt; }
}
