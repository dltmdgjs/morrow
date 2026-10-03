package com.example.myserver.service;

import com.example.myserver.domain.gamification.AchievementType;
import com.example.myserver.domain.gamification.RewardType;
import java.util.List;

public final class GamificationPolicy {
    public static final int ACTIVE_DATE_WINDOW_DAYS = 64;
    public static final int MAX_ACHIEVEMENT_STREAK = 30;
    public static final List<Milestone> MILESTONES = List.of(
            new Milestone(3, AchievementType.STREAK_3, RewardType.STREAK_3, 20),
            new Milestone(7, AchievementType.STREAK_7, RewardType.STREAK_7, 50),
            new Milestone(14, AchievementType.STREAK_14, RewardType.STREAK_14, 100),
            new Milestone(30, AchievementType.STREAK_30, RewardType.STREAK_30, 200));
    private GamificationPolicy() {}
    public static int dailyXp(RewardType type) {
        return switch (type) {
            case FOOD_RECORDED, WEIGHT_RECORDED -> 10;
            case EXERCISE_RECORDED -> 20;
            default -> throw new IllegalArgumentException("Not a daily record reward");
        };
    }
    public record Milestone(int days, AchievementType achievement, RewardType reward, int xp) {}
}
