package com.example.myserver.domain.gamification;

import com.example.myserver.domain.member.Member;
import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;

@Entity
@Table(name = "member_progress", uniqueConstraints = @UniqueConstraint(
        name = "uk_progress_member", columnNames = "member_id"))
public class MemberProgress {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "member_id", nullable = false) private Member member;
    @Column(name = "total_xp", nullable = false) private long totalXp;
    @Column(name = "current_streak", nullable = false) private int currentStreak;
    @Column(name = "longest_streak", nullable = false) private int longestStreak;
    @Column(name = "last_active_date") private LocalDate lastActiveDate;
    @Column(name = "calculated_on") private LocalDate calculatedOn;
    @Column(name = "created_at", nullable = false) private Instant createdAt;
    @Column(name = "updated_at", nullable = false) private Instant updatedAt;

    protected MemberProgress() {}
    public MemberProgress(Member member, Instant now) {
        this.member = member;
        this.createdAt = now;
        this.updatedAt = now;
    }
    public void addXp(long xp, Instant now) {
        if (xp < 0) throw new IllegalArgumentException("XP must not be negative");
        totalXp = Math.addExact(totalXp, xp);
        updatedAt = now;
    }
    public void recalculate(int current, int localRun, LocalDate lastActive, LocalDate today, Instant now) {
        currentStreak = current;
        longestStreak = Math.max(longestStreak, Math.max(current, localRun));
        lastActiveDate = lastActive;
        calculatedOn = today;
        updatedAt = now;
    }
    public Long getId() { return id; }
    public long getTotalXp() { return totalXp; }
    public int getCurrentStreak() { return currentStreak; }
    public int getLongestStreak() { return longestStreak; }
    public LocalDate getLastActiveDate() { return lastActiveDate; }
    public LocalDate getCalculatedOn() { return calculatedOn; }
}
