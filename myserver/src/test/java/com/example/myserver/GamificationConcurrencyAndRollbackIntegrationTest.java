package com.example.myserver;

import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.gamification.*;
import com.example.myserver.domain.member.Member;
import com.example.myserver.dto.food.FoodRecordRequest;
import com.example.myserver.repository.*;
import com.example.myserver.service.*;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.*;
import java.util.ArrayList;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@SpringBootTest
class GamificationConcurrencyAndRollbackIntegrationTest {
    static final LocalDate TODAY = LocalDate.of(2026, 9, 5);
    @Autowired MemberRepository members;
    @Autowired FoodRecordRepository records;
    @Autowired RewardEventRepository rewards;
    @Autowired MemberAchievementRepository achievements;
    @Autowired MemberProgressRepository progresses;
    @Autowired FoodRecordService foods;
    @Autowired GamificationService game;
    @Autowired PlatformTransactionManager transactions;
    @Autowired EntityManager em;
    @MockitoBean Clock clock;
    @MockitoSpyBean GamificationActivityRepository activity;
    Long memberId;

    @BeforeEach void setup() {
        when(clock.getZone()).thenReturn(ZoneId.of("Asia/Seoul"));
        when(clock.instant()).thenReturn(Instant.parse("2026-09-05T03:00:00Z"));
        memberId = members.save(new Member("race-" + java.util.UUID.randomUUID() + "@example.com", "fixture", "동시성회원")).getId();
    }
    @AfterEach void cleanup() {
        reset(activity);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            em.createQuery("delete from FoodRecord r where r.member.id=:id").setParameter("id", memberId).executeUpdate();
            rewards.deleteByMemberId(memberId);
            achievements.deleteByMemberId(memberId);
            progresses.deleteByMemberId(memberId);
            members.deleteById(memberId);
        });
    }
    FoodRecordRequest request() {
        return new FoodRecordRequest(TODAY, MealType.BREAKFAST, "테스트 음식", new BigDecimal("100"),
                100, BigDecimal.TEN, BigDecimal.ONE, BigDecimal.ONE);
    }

    @Test void eightConcurrentCreatesWithLazyProgressPayExactlyOnce() throws Exception {
        int callers = 8;
        var ready = new CountDownLatch(callers);
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(callers);
        try {
            var results = new ArrayList<Future<com.example.myserver.dto.food.FoodRecordResponse>>();
            for (int i = 0; i < callers; i++) results.add(executor.submit(() -> {
                ready.countDown();
                if (!start.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("start timeout");
                return foods.create(memberId, request());
            }));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            var responses = new ArrayList<com.example.myserver.dto.food.FoodRecordResponse>();
            for (var result : results) {
                var response = result.get(20, TimeUnit.SECONDS);
                assertThat(response.id()).isPositive();
                responses.add(response);
            }
            assertThat(responses.stream().filter(response -> response.recordFeedback().kind()
                    == com.example.myserver.dto.record.RecordFeedbackResponse.Kind.FIRST_DAILY)).hasSize(1);
            assertThat(responses.stream().filter(response -> response.recordFeedback().firstEver())).hasSize(1);
        } finally { executor.shutdownNow(); }
        assertThat(records.findByMemberIdAndDateOrderByIdAsc(memberId, TODAY)).hasSize(callers);
        assertThat(rewards.countByMemberIdAndRewardType(memberId, RewardType.FOOD_RECORDED)).isOne();
        assertThat(achievements.countByMemberId(memberId)).isOne();
        assertThat(game.progress(memberId).totalXp()).isEqualTo(10);
    }

    @Test void failureAfterRecordAndRewardInsertRollsBackEntireApplicationTransaction() {
        doThrow(new IllegalStateException("injected reward failure"))
                .when(activity).eligibleDates(eq(memberId), any(), any());
        assertThatThrownBy(() -> foods.create(memberId, request()))
                .isInstanceOf(org.springframework.dao.InvalidDataAccessApiUsageException.class)
                .hasRootCauseInstanceOf(IllegalStateException.class);
        assertThat(records.findByMemberIdAndDateOrderByIdAsc(memberId, TODAY)).isEmpty();
        assertThat(rewards.countByMemberIdAndRewardType(memberId, RewardType.FOOD_RECORDED)).isZero();
        assertThat(achievements.countByMemberId(memberId)).isZero();
        assertThat(progresses.findByMemberId(memberId)).isEmpty();
        reset(activity);
        var retry = foods.create(memberId, request()).recordFeedback();
        assertThat(retry.kind()).isEqualTo(com.example.myserver.dto.record.RecordFeedbackResponse.Kind.FIRST_DAILY);
        assertThat(retry.firstEver()).isTrue();
    }

    @Test void databaseUniqueConstraintsAreFinalDefenseForRewardAndAchievement() {
        foods.create(memberId, request());
        Member member = members.findById(memberId).orElseThrow();
        assertThatThrownBy(() -> rewards.saveAndFlush(new RewardEvent(member, RewardType.FOOD_RECORDED,
                TODAY, 10, clock.instant()))).isInstanceOf(DataIntegrityViolationException.class);
        assertThatThrownBy(() -> achievements.saveAndFlush(new MemberAchievement(member,
                AchievementType.FIRST_RECORD, clock.instant()))).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(game.progress(memberId).totalXp()).isEqualTo(10);
        assertThat(achievements.countByMemberId(memberId)).isOne();
    }
}
