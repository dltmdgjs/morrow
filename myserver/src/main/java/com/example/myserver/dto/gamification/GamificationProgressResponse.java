package com.example.myserver.dto.gamification;

import com.example.myserver.domain.gamification.AchievementType;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

public record GamificationProgressResponse(
        int level, long currentXp, long xpForNextLevel, long totalXp,
        int currentStreak, int longestStreak, LocalDate lastActiveDate,
        List<RecentAchievement> recentAchievements) {
    public record RecentAchievement(AchievementType type, Instant achievedAt) {}
}
