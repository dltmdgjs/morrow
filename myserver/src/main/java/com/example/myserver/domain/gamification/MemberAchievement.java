package com.example.myserver.domain.gamification;

import com.example.myserver.domain.member.Member;
import jakarta.persistence.*;
import java.time.Instant;

@Entity
@Table(name = "member_achievements", uniqueConstraints = @UniqueConstraint(
        name = "uk_achievement_member_type", columnNames = {"member_id", "achievement_type"}),
        indexes = @Index(name = "idx_achievement_member_recent", columnList = "member_id,achieved_at,id"))
public class MemberAchievement {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "member_id", nullable = false) private Member member;
    @Enumerated(EnumType.STRING) @Column(name = "achievement_type", nullable = false, length = 30)
    private AchievementType achievementType;
    @Column(name = "achieved_at", nullable = false) private Instant achievedAt;
    protected MemberAchievement() {}
    public MemberAchievement(Member member, AchievementType type, Instant now) {
        this.member = member; this.achievementType = type; this.achievedAt = now;
    }
    public AchievementType getAchievementType() { return achievementType; }
    public Instant getAchievedAt() { return achievedAt; }
}
