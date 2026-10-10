package com.example.myserver.domain.workout;

import com.example.myserver.domain.member.Member;
import jakarta.persistence.*;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Objects;

/** User-confirmed snapshot. Chat deletion never deletes or invalidates an existing plan. */
@Entity
@Table(name = "workout_plans", uniqueConstraints = @UniqueConstraint(
        name = "uk_workout_plan_member_date_source", columnNames = {"member_id", "plan_date", "source_message_id"}),
        indexes = @Index(name = "idx_workout_plan_member_date", columnList = "member_id,plan_date"))
public class WorkoutPlan {
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) private Long id;
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "member_id", nullable = false) private Member member;
    @Column(name = "plan_date", nullable = false) private LocalDate date;
    // Deliberately not a FK: a saved plan survives deleting its source chat room.
    @Column(name = "source_message_id", nullable = false) private Long sourceMessageId;
    @Column(nullable = false, length = 100) private String title;
    @Column(name = "created_at", nullable = false) private Instant createdAt;

    protected WorkoutPlan() {}

    public WorkoutPlan(Member member, LocalDate date, Long sourceMessageId, String title, Instant now) {
        this.member = Objects.requireNonNull(member);
        this.date = Objects.requireNonNull(date);
        if (sourceMessageId == null || sourceMessageId < 1) throw new IllegalArgumentException("추천 메시지가 필요합니다.");
        if (title == null || title.isBlank() || title.length() > 100) throw new IllegalArgumentException("운동 계획 제목이 필요합니다.");
        this.sourceMessageId = sourceMessageId;
        this.title = title.strip();
        this.createdAt = Objects.requireNonNull(now).truncatedTo(ChronoUnit.MICROS);
    }

    public Long getId() { return id; }
    public Member getMember() { return member; }
    public LocalDate getDate() { return date; }
    public Long getSourceMessageId() { return sourceMessageId; }
    public String getTitle() { return title; }
    public Instant getCreatedAt() { return createdAt; }
}
