package com.example.myserver;

import com.example.myserver.domain.food.*;
import com.example.myserver.domain.gamification.*;
import com.example.myserver.domain.member.*;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.dto.exercise.ExerciseRecordRequest;
import com.example.myserver.dto.food.*;
import com.example.myserver.dto.member.MemberProfileRequest;
import com.example.myserver.dto.weight.WeightRecordRequest;
import com.example.myserver.repository.*;
import com.example.myserver.service.*;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.math.BigDecimal;
import java.time.*;
import java.util.List;
import org.hibernate.SessionFactory;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.when;

@SpringBootTest
@Transactional
class GamificationIntegrationTest {
    static final LocalDate TODAY = LocalDate.of(2026, 9, 5);
    @Autowired MemberRepository members;
    @Autowired MemberService memberService;
    @Autowired FoodRecordService foods;
    @Autowired ExerciseRecordService exercises;
    @Autowired WeightRecordService weights;
    @Autowired FoodRecordRepository foodRecords;
    @Autowired WeightRecordRepository weightRecords;
    @Autowired RewardEventRepository rewards;
    @Autowired MemberAchievementRepository achievements;
    @Autowired MemberProgressRepository progresses;
    @Autowired GamificationService game;
    @Autowired EntityManager em;
    @Autowired EntityManagerFactory emf;
    @MockitoBean Clock clock;
    Member member;

    @BeforeEach void setup() {
        today(TODAY);
        member = members.save(new Member("game-" + java.util.UUID.randomUUID() + "@example.com", "fixture", "게임회원"));
    }
    void today(LocalDate date) {
        when(clock.getZone()).thenReturn(ZoneId.of("Asia/Seoul"));
        when(clock.instant()).thenReturn(date.atTime(12, 0).atZone(ZoneId.of("Asia/Seoul")).toInstant());
    }
    FoodRecordResponse food(LocalDate day) { return foods.create(member.getId(), foodRequest(day)); }
    FoodRecordRequest foodRequest(LocalDate day) {
        return new FoodRecordRequest(day, MealType.BREAKFAST, "테스트 음식", new BigDecimal("100"),
                100, new BigDecimal("10"), new BigDecimal("5"), new BigDecimal("3"));
    }
    void rawFood(LocalDate day) {
        var r = foodRequest(day);
        foodRecords.save(new FoodRecord(member, day, r.mealType(), r.foodName(), r.amount(), r.calories(),
                r.carbohydrate(), r.protein(), r.fat()));
    }
    void exercise(LocalDate day) { exercises.create(member.getId(), new ExerciseRecordRequest(day, "걷기", 30, 100)); }
    void weight(LocalDate day) { weights.save(member.getId(), new WeightRecordRequest(day, new BigDecimal("70"))); }

    @Test void foodDailyRewardSurvivesDeleteAndReregister() {
        var first = food(TODAY);
        food(TODAY);
        foods.delete(member.getId(), first.id());
        food(TODAY);
        assertThat(game.progress(member.getId()).totalXp()).isEqualTo(10);
        assertThat(rewards.countByMemberIdAndRewardType(member.getId(), RewardType.FOOD_RECORDED)).isOne();
        assertThat(achievements.countByMemberId(member.getId())).isOne();
    }

    @Test void actionTypesHaveIndependentDailyRewardsAndWeightUpsertDoesNotRewardAgain() {
        food(TODAY); exercise(TODAY); weight(TODAY);
        exercise(TODAY); weight(TODAY);
        var p = game.progress(member.getId());
        assertThat(p.totalXp()).isEqualTo(40);
        assertThat(p.currentStreak()).isOne();
        assertThat(rewards.countByMemberIdAndRewardType(member.getId(), RewardType.EXERCISE_RECORDED)).isOne();
        assertThat(rewards.countByMemberIdAndRewardType(member.getId(), RewardType.WEIGHT_RECORDED)).isOne();
    }

    @Test void exerciseDeletionAndReregisterCannotFarm() {
        var first = exercises.create(member.getId(), new ExerciseRecordRequest(TODAY, "걷기", 30, 100));
        exercises.delete(member.getId(), first.id());
        exercise(TODAY);
        assertThat(game.progress(member.getId()).totalXp()).isEqualTo(20);
    }

    @Test void nextDayAwardsAgainAndMixedTypesConnect() {
        food(TODAY.minusDays(2)); exercise(TODAY.minusDays(1)); weight(TODAY);
        var p = game.progress(member.getId());
        assertThat(p.totalXp()).isEqualTo(60);
        assertThat(p.currentStreak()).isEqualTo(3);
        assertThat(p.recentAchievements()).extracting(a -> a.type())
                .containsExactly(AchievementType.STREAK_3, AchievementType.FIRST_RECORD);
    }

    @Test void twoDaysSameTypeAwardsTwiceWithoutMilestone() {
        food(TODAY.minusDays(1)); food(TODAY);
        assertThat(game.progress(member.getId()).totalXp()).isEqualTo(20);
        assertThat(game.progress(member.getId()).currentStreak()).isEqualTo(2);
    }

    @Test void gapResetsCurrentAndYesterdayTailIsStillAlive() {
        food(TODAY.minusDays(3)); food(TODAY.minusDays(1));
        assertThat(game.progress(member.getId()).currentStreak()).isOne();
        today(TODAY.plusDays(1));
        assertThat(game.progress(member.getId()).currentStreak()).isZero();
        assertThat(game.progress(member.getId()).longestStreak()).isOne();
    }

    @Test void backdatedBridgeRecalculatesCurrentAndAwardsOnce() {
        food(TODAY.minusDays(2)); food(TODAY); food(TODAY.minusDays(1)); food(TODAY.minusDays(1));
        var p = game.progress(member.getId());
        assertThat(p.currentStreak()).isEqualTo(3);
        assertThat(p.longestStreak()).isEqualTo(3);
        assertThat(p.totalXp()).isEqualTo(50);
    }

    @Test void disconnectedHistoricalRunCanEarnAchievementAndRaiseLongest() {
        food(TODAY.minusDays(12)); food(TODAY.minusDays(10)); food(TODAY.minusDays(11));
        var p = game.progress(member.getId());
        assertThat(p.currentStreak()).isZero();
        assertThat(p.longestStreak()).isEqualTo(3);
        assertThat(p.totalXp()).isEqualTo(50);
        assertThat(p.recentAchievements()).extracting(a -> a.type()).contains(AchievementType.STREAK_3);
    }

    @Test void deletingMiddleShortensCurrentButPreservesXpAchievementAndLongest() {
        food(TODAY.minusDays(2)); var middle = food(TODAY.minusDays(1)); food(TODAY);
        foods.delete(member.getId(), middle.id());
        var p = game.progress(member.getId());
        assertThat(p.currentStreak()).isOne();
        assertThat(p.longestStreak()).isEqualTo(3);
        assertThat(p.totalXp()).isEqualTo(50);
        food(TODAY.minusDays(1));
        assertThat(game.progress(member.getId()).totalXp()).isEqualTo(50);
    }

    @Test void otherRecordTypeKeepsDayActiveAfterFoodDelete() {
        food(TODAY.minusDays(1)); var current = food(TODAY); exercise(TODAY);
        foods.delete(member.getId(), current.id());
        assertThat(game.progress(member.getId()).currentStreak()).isEqualTo(2);
    }

    @Test void deletingSoleTodayRecordFallsBackToYesterday() {
        food(TODAY.minusDays(1)); var current = food(TODAY);
        foods.delete(member.getId(), current.id());
        var p = game.progress(member.getId());
        assertThat(p.currentStreak()).isOne();
        assertThat(p.lastActiveDate()).isEqualTo(TODAY.minusDays(1));
        assertThat(p.longestStreak()).isEqualTo(2);
    }

    @Test void legacyDataSeedsDisplayWithoutXpOrAchievementBackfillAndHasNoStreakCap() {
        for (int i = 0; i < 420; i++) rawFood(TODAY.minusDays(i));
        em.flush(); em.clear();
        var p = game.progress(member.getId());
        assertThat(p.currentStreak()).isEqualTo(420);
        assertThat(p.longestStreak()).isEqualTo(420);
        assertThat(p.totalXp()).isZero();
        assertThat(p.recentAchievements()).isEmpty();
        food(TODAY);
        p = game.progress(member.getId());
        assertThat(p.totalXp()).isEqualTo(10);
        assertThat(p.recentAchievements()).extracting(a -> a.type()).containsExactly(AchievementType.FIRST_RECORD);
    }

    @Test void historicalBridgeExpandsBothDirectionsBeyondWindowBoundary() {
        for (int i = 20; i <= 160; i++) if (i != 90) rawFood(TODAY.minusDays(i));
        em.flush();
        food(TODAY.minusDays(90));
        var p = game.progress(member.getId());
        assertThat(p.currentStreak()).isZero();
        assertThat(p.longestStreak()).isEqualTo(141);
        assertThat(p.totalXp()).isEqualTo(10);
    }

    @Test void futureRecordIsNotRewardedEvenWhenItBecomesCurrentAfterRollover() {
        food(TODAY.plusDays(1));
        assertThat(game.progress(member.getId()).totalXp()).isZero();
        assertThat(game.progress(member.getId()).currentStreak()).isZero();
        today(TODAY.plusDays(1));
        var p = game.progress(member.getId());
        assertThat(p.currentStreak()).isOne();
        assertThat(p.totalXp()).isZero();
        assertThat(p.recentAchievements()).isEmpty();
    }

    @Test void dateEditDoesNotAwardAndOldRewardDoesNotBridgeMissingLiveDay() {
        var first = food(TODAY.minusDays(2)); food(TODAY.minusDays(1));
        foods.update(member.getId(), first.id(), foodRequest(TODAY.minusDays(5)));
        food(TODAY.minusDays(3));
        var p = game.progress(member.getId());
        assertThat(p.totalXp()).isEqualTo(30);
        assertThat(p.currentStreak()).isOne();
        assertThat(p.recentAchievements()).extracting(a -> a.type()).containsExactly(AchievementType.FIRST_RECORD);
    }

    @Test void existingLegacyWeightUpsertDoesNotBackfillXp() {
        weightRecords.save(new WeightRecord(member, TODAY, new BigDecimal("70")));
        weight(TODAY);
        var p = game.progress(member.getId());
        assertThat(p.totalXp()).isZero();
        assertThat(p.currentStreak()).isOne();
        assertThat(p.recentAchievements()).isEmpty();
    }

    @Test void profileInitialWeightRewardsOnlyOnce() {
        var request = new MemberProfileRequest("회원", Gender.OTHER, 30, new BigDecimal("170"),
                new BigDecimal("70"), new BigDecimal("65"), 2000, ActivityLevel.MODERATE);
        memberService.updateProfile(member.getId(), request);
        memberService.updateProfile(member.getId(), request);
        assertThat(game.progress(member.getId()).totalXp()).isEqualTo(10);
        assertThat(rewards.countByMemberIdAndRewardType(member.getId(), RewardType.WEIGHT_RECORDED)).isOne();
    }

    @Test void allMilestonesAreLifetimeUniqueAndRecentListIsBounded() {
        for (int i = 29; i >= 0; i--) food(TODAY.minusDays(i));
        var p = game.progress(member.getId());
        assertThat(p.totalXp()).isEqualTo(670);
        assertThat(p.level()).isEqualTo(5);
        assertThat(p.currentXp()).isEqualTo(150);
        assertThat(p.xpForNextLevel()).isEqualTo(180);
        assertThat(p.recentAchievements()).hasSize(5);
        for (var milestone : GamificationPolicy.MILESTONES) {
            assertThat(rewards.countByMemberIdAndRewardType(member.getId(), milestone.reward())).isOne();
        }
        food(TODAY);
        assertThat(game.progress(member.getId()).totalXp()).isEqualTo(670);
        assertThat(achievements.countByMemberId(member.getId())).isEqualTo(5);
    }

    @Test void warmProgressUsesThreeSelectsAndNoWrites() {
        food(TODAY);
        game.progress(member.getId()); em.flush(); em.clear();
        var statistics = emf.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true); statistics.clear();
        try {
            game.progress(member.getId()); em.flush();
            assertThat(statistics.getPrepareStatementCount()).isEqualTo(3);
            assertThat(statistics.getEntityInsertCount()).isZero();
            assertThat(statistics.getEntityUpdateCount()).isZero();
            assertThat(statistics.getEntityDeleteCount()).isZero();
        } finally { statistics.setStatisticsEnabled(false); }
    }
}
