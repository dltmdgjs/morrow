package com.example.myserver.domain.gamification;

import com.example.myserver.domain.member.Member;
import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;

/** Immutable reward ledger: deleting a health record never deletes or reverses its reward. */
@Entity
@Table(name = "reward_events", uniqueConstraints = @UniqueConstraint(
        name = "uk_reward_member_type_date", columnNames = {"member_id", "reward_type", "reward_date"}),
        indexes = @Index(name = "idx_reward_member_date", columnList = "member_id,reward_date"))
public class RewardEvent {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "member_id", nullable = false) private Member member;
    @Enumerated(EnumType.STRING) @Column(name = "reward_type", nullable = false, length = 30)
    private RewardType rewardType;
    @Column(name = "reward_date", nullable = false) private LocalDate rewardDate;
    @Column(nullable = false) private int xp;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    protected RewardEvent() {}
    public RewardEvent(Member member, RewardType type, LocalDate date, int xp, Instant now) {
        this.member = member; this.rewardType = type; this.rewardDate = date;
        this.xp = xp; this.createdAt = now;
    }
    public Long getId() { return id; }
    public RewardType getRewardType() { return rewardType; }
    public LocalDate getRewardDate() { return rewardDate; }
    public int getXp() { return xp; }
}
