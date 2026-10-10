package com.example.myserver.domain.mission;

import com.example.myserver.domain.member.Member;
import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

@Entity
@Table(name = "daily_mission_sets", uniqueConstraints = @UniqueConstraint(
        name = "uk_mission_set_member_date", columnNames = {"member_id", "mission_date"}),
        indexes = @Index(name = "idx_mission_set_member_date", columnList = "member_id,mission_date"))
public class DailyMissionSet {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "member_id", nullable = false) private Member member;
    @Column(name = "mission_date", nullable = false) private LocalDate missionDate;
    @Enumerated(EnumType.STRING)
    @Column(name = "generation_status", nullable = false, length = 20) private MissionGenerationStatus generationStatus;
    @Enumerated(EnumType.STRING)
    @Column(name = "generation_source", length = 20) private MissionGenerationSource generationSource;
    @Column(name = "attempt_token", length = 36) private String attemptToken;
    @Column(name = "claimed_at", nullable = false) private Instant claimedAt;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "generated_at") private Instant generatedAt;

    protected DailyMissionSet() {}
    public DailyMissionSet(Member member, LocalDate date, String token, Instant now) {
        this.member = Objects.requireNonNull(member);
        this.missionDate = Objects.requireNonNull(date);
        this.attemptToken = Objects.requireNonNull(token);
        this.claimedAt = time(now);
        this.createdAt = this.claimedAt;
        this.generationStatus = MissionGenerationStatus.PENDING;
    }
    public boolean pending() { return generationStatus == MissionGenerationStatus.PENDING; }
    public boolean claimedBy(String token) { return pending() && Objects.equals(attemptToken, token); }
    public void reclaim(String token, Instant now) {
        if (!pending()) throw new IllegalStateException("A ready mission set cannot be reclaimed");
        this.attemptToken = Objects.requireNonNull(token);
        this.claimedAt = time(now);
    }
    public void ready(MissionGenerationSource source, Instant now) {
        if (!pending()) throw new IllegalStateException("A mission set can be finalized only once");
        this.generationSource = Objects.requireNonNull(source);
        this.generatedAt = time(now);
        this.generationStatus = MissionGenerationStatus.READY;
        this.attemptToken = null;
    }
    public Long getId() { return id; }
    public Member getMember() { return member; }
    public LocalDate getMissionDate() { return missionDate; }
    public MissionGenerationStatus getGenerationStatus() { return generationStatus; }
    public MissionGenerationSource getGenerationSource() { return generationSource; }
    public Instant getClaimedAt() { return claimedAt; }
    public Instant getCreatedAt() { return createdAt; }
    public Instant getGeneratedAt() { return generatedAt; }
    private static Instant time(Instant now) { return Objects.requireNonNull(now).truncatedTo(ChronoUnit.MICROS); }
}
