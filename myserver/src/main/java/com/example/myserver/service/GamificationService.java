package com.example.myserver.service;

import com.example.myserver.domain.gamification.*;
import com.example.myserver.domain.member.Member;
import com.example.myserver.dto.gamification.GamificationProgressResponse;
import com.example.myserver.dto.record.RecordFeedbackResponse;
import com.example.myserver.exception.MemberNotFoundException;
import com.example.myserver.repository.*;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GamificationService {
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private final MemberRepository members;
    private final MemberProgressRepository progresses;
    private final RewardEventRepository rewards;
    private final MemberAchievementRepository achievements;
    private final GamificationActivityRepository activity;
    private final EntityManager em;
    private final Clock clock;

    public GamificationService(MemberRepository members, MemberProgressRepository progresses,
            RewardEventRepository rewards, MemberAchievementRepository achievements,
            GamificationActivityRepository activity, EntityManager em, Clock clock) {
        this.members = members; this.progresses = progresses; this.rewards = rewards;
        this.achievements = achievements; this.activity = activity; this.em = em; this.clock = clock;
    }

    /** Must be the first database read of a record mutation, before inserts and consistent reads. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Member lockMember(Long memberId) {
        return members.findByIdForUpdate(memberId).orElseThrow(MemberNotFoundException::new);
    }

    @Transactional
    public GamificationProgressResponse progress(Long memberId) {
        Member member = lockMember(memberId);
        MemberProgress progress = requireProgress(member);
        LocalDate today = LocalDate.ofInstant(clock.instant(), SEOUL);
        if (!today.equals(progress.getCalculatedOn())) recalculate(memberId, progress, today, null);
        var recent = achievements.findTop5ByMemberIdOrderByAchievedAtDescIdDesc(memberId);
        var level = LevelPolicy.calculate(progress.getTotalXp());
        return new GamificationProgressResponse(level.level(), level.currentXp(), level.xpForNextLevel(),
                progress.getTotalXp(), progress.getCurrentStreak(), progress.getLongestStreak(),
                progress.getLastActiveDate(), recent.stream().map(a ->
                new GamificationProgressResponse.RecentAchievement(a.getAchievementType(), a.getAchievedAt())).toList());
    }

    /** Invoked once per successful create/batch, never by analysis, edits, or a pre-existing weight upsert. */
    @Transactional(propagation = Propagation.MANDATORY)
    public int onRecordCreated(Member member, RewardType type, LocalDate date) {
        em.flush();
        LocalDate today = LocalDate.ofInstant(clock.instant(), SEOUL);
        MemberProgress progress = requireProgress(member);
        recalculate(member.getId(), progress, today, date);
        if (date.isAfter(today)) return progress.getCurrentStreak();
        if (!rewards.existsByMemberIdAndRewardTypeAndRewardDate(member.getId(), type, date)) {
            int xp = GamificationPolicy.dailyXp(type);
            rewards.save(new RewardEvent(member, type, date, xp, clock.instant()));
            progress.addXp(xp, clock.instant());
        }
        // The fixed five-item catalog is bounded; no historical reward/entity collection is loaded.
        var unlocked = achievements.findTop5ByMemberIdOrderByAchievedAtDescIdDesc(member.getId()).stream()
                .map(MemberAchievement::getAchievementType).collect(Collectors.toSet());
        if (unlocked.add(AchievementType.FIRST_RECORD)) {
            achievements.save(new MemberAchievement(member, AchievementType.FIRST_RECORD, clock.instant()));
        }
        em.flush();
        int eligibleStreak = eligibleRunContaining(member.getId(), date, today);
        for (var milestone : GamificationPolicy.MILESTONES) {
            if (eligibleStreak >= milestone.days() && unlocked.add(milestone.achievement())) {
                achievements.save(new MemberAchievement(member, milestone.achievement(), clock.instant()));
                rewards.save(new RewardEvent(member, milestone.reward(), date, milestone.xp(), clock.instant()));
                progress.addXp(milestone.xp(), clock.instant());
            }
        }
        return progress.getCurrentStreak();
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public int onRecordsChanged(Member member, LocalDate affectedDate) {
        em.flush();
        MemberProgress progress = requireProgress(member);
        recalculate(member.getId(), progress, LocalDate.ofInstant(clock.instant(), SEOUL), affectedDate);
        return progress.getCurrentStreak();
    }

    /** Call immediately after lockMember, before saving any member record. No new durable state. */
    @Transactional(propagation = Propagation.MANDATORY)
    public RecordCreationContext prepareRecordFeedback(Member member, LocalDate date) {
        LocalDate today = LocalDate.ofInstant(clock.instant(), SEOUL);
        var history = activity.creationHistory(member.getId(), date);
        return new RecordCreationContext(member.getId(), date, today,
                date.equals(today) && !history.hadDayRecordOrReward(), !history.hadAnyRecordOrReward());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public RecordFeedbackResponse createdFeedback(RecordCreationContext context, int currentStreak) {
        LocalDate today = LocalDate.ofInstant(clock.instant(), SEOUL);
        boolean firstDaily = context.firstDaily() && context.today().equals(today)
                && context.recordDate().equals(today);
        return new RecordFeedbackResponse(firstDaily ? "record-day:" + today : UUID.randomUUID().toString(),
                firstDaily ? RecordFeedbackResponse.Kind.FIRST_DAILY : RecordFeedbackResponse.Kind.SAVED,
                context.recordDate(), today, currentStreak, context.firstEver());
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public RecordFeedbackResponse updatedFeedback(LocalDate date, int currentStreak) {
        return new RecordFeedbackResponse(UUID.randomUUID().toString(), RecordFeedbackResponse.Kind.UPDATED,
                date, LocalDate.ofInstant(clock.instant(), SEOUL), currentStreak, false);
    }

    public record RecordCreationContext(Long memberId, LocalDate recordDate, LocalDate today,
            boolean firstDaily, boolean firstEver) {}

    /** Self-check reward only; deliberately does not recalculate health activity or achievements. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void awardDailyMission(Member member, LocalDate date, int xp) {
        if (xp != 10) throw new IllegalArgumentException("Invalid daily mission XP");
        MemberProgress progress = requireProgress(member);
        if (rewards.existsByMemberIdAndRewardTypeAndRewardDate(member.getId(), RewardType.DAILY_MISSION, date)) {
            return;
        }
        rewards.save(new RewardEvent(member, RewardType.DAILY_MISSION, date, xp, clock.instant()));
        progress.addXp(xp, clock.instant());
    }

    private MemberProgress requireProgress(Member member) {
        return progresses.findByMemberId(member.getId())
                .orElseGet(() -> progresses.save(new MemberProgress(member, clock.instant())));
    }

    private void recalculate(Long memberId, MemberProgress progress, LocalDate today, LocalDate affectedDate) {
        LocalDate latest = activity.latestActiveDate(memberId, today);
        int current = latest != null && !latest.isBefore(today.minusDays(1))
                ? backwardRun(memberId, latest) : 0;
        int localRun = 0;
        if (affectedDate != null && !affectedDate.isAfter(today)
                && (current == 0 || !affectedDate.equals(latest))) {
            int left = backwardRun(memberId, affectedDate);
            if (left > 0) {
                localRun = left;
                if (latest != null && affectedDate.isBefore(latest)) {
                    localRun = Math.addExact(left, forwardRun(memberId, affectedDate.plusDays(1), today));
                }
            }
        }
        progress.recalculate(current, localRun, latest, today, clock.instant());
    }

    private int backwardRun(Long memberId, LocalDate anchor) {
        int length = 0;
        LocalDate cursor = anchor;
        while (true) {
            LocalDate start = cursor.minusDays(GamificationPolicy.ACTIVE_DATE_WINDOW_DAYS - 1L);
            Set<LocalDate> dates = activity.activeDates(memberId, start, cursor);
            while (!cursor.isBefore(start)) {
                if (!dates.contains(cursor)) return length;
                length = Math.addExact(length, 1);
                cursor = cursor.minusDays(1);
            }
        }
    }

    private int forwardRun(Long memberId, LocalDate anchor, LocalDate today) {
        int length = 0;
        LocalDate cursor = anchor;
        while (!cursor.isAfter(today)) {
            LocalDate end = cursor.plusDays(GamificationPolicy.ACTIVE_DATE_WINDOW_DAYS - 1L);
            if (end.isAfter(today)) end = today;
            Set<LocalDate> dates = activity.activeDates(memberId, cursor, end);
            while (!cursor.isAfter(end)) {
                if (!dates.contains(cursor)) return length;
                length = Math.addExact(length, 1);
                cursor = cursor.plusDays(1);
            }
        }
        return length;
    }

    private int eligibleRunContaining(Long memberId, LocalDate anchor, LocalDate today) {
        // At most 59 dates cover every run through the created date up to the largest milestone.
        int limit = GamificationPolicy.MAX_ACHIEVEMENT_STREAK;
        LocalDate end = anchor.plusDays(limit - 1L);
        if (end.isAfter(today)) end = today;
        Set<LocalDate> dates = activity.eligibleDates(memberId, anchor.minusDays(limit - 1L), end);
        if (!dates.contains(anchor)) return 0;
        int length = 1;
        LocalDate cursor = anchor.minusDays(1);
        while (length < limit && dates.contains(cursor)) {
            length++;
            cursor = cursor.minusDays(1);
        }
        cursor = anchor.plusDays(1);
        while (length < limit && dates.contains(cursor)) {
            length++;
            cursor = cursor.plusDays(1);
        }
        return length;
    }
}
