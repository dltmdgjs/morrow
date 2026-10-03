package com.example.myserver;

import com.example.myserver.domain.food.FoodRecord;
import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.gamification.MemberProgress;
import com.example.myserver.domain.gamification.RewardEvent;
import com.example.myserver.domain.gamification.RewardType;
import com.example.myserver.domain.member.Member;
import com.example.myserver.domain.mission.MissionCategory;
import com.example.myserver.domain.mission.MissionGenerationSource;
import com.example.myserver.repository.*;
import com.example.myserver.knowledge.HealthKnowledgeRetriever;
import com.example.myserver.service.GamificationService;
import com.example.myserver.service.mission.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.*;
import java.util.ArrayList;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
class DailyMissionIntegrationTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 9, 26);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    @Autowired MemberRepository members;
    @Autowired FoodRecordRepository foods;
    @Autowired DailyMissionRepository missions;
    @MockitoSpyBean RewardEventRepository rewards;
    @Autowired MemberProgressRepository progresses;
    @Autowired GamificationService gamification;
    @Autowired DailyMissionPersistenceService persistence;
    @Autowired DailyMissionService service;
    @Autowired MissionPlanningContextService contexts;
    @Autowired PlatformTransactionManager transactions;
    @Autowired EntityManager em;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @MockitoBean Clock clock;
    @MockitoBean MissionCandidateGenerator generator;
    @MockitoBean HealthKnowledgeRetriever knowledge;
    Member member;
    Long secondMemberId;

    @BeforeEach void setup() {
        now(TODAY, 12, 0);
        member = members.save(new Member("mission-" + java.util.UUID.randomUUID() + "@example.com",
                "fixture", "미션회원"));
    }

    @AfterEach void cleanup() {
        reset(rewards);
        new TransactionTemplate(transactions).executeWithoutResult(status -> {
            for (Long id : secondMemberId == null
                    ? java.util.List.of(member.getId()) : java.util.List.of(member.getId(), secondMemberId)) {
                em.createQuery("delete from DailyMission m where m.member.id=:id").setParameter("id", id).executeUpdate();
                em.createQuery("delete from FoodRecord r where r.member.id=:id").setParameter("id", id).executeUpdate();
                rewards.deleteByMemberId(id);
                progresses.deleteByMemberId(id);
                members.deleteById(id);
            }
        });
    }

    private void now(LocalDate date, int hour, int minute) {
        when(clock.getZone()).thenReturn(SEOUL);
        when(clock.instant()).thenReturn(date.atTime(hour, minute).atZone(SEOUL).toInstant());
    }

    private void food(LocalDate day) {
        foods.save(new FoodRecord(member, day, MealType.LUNCH, "테스트 식사", BigDecimal.ONE,
                100, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE));
    }

    private void sufficientFoodContext() {
        for (int i = 1; i <= 4; i++) food(TODAY.minusDays(i));
    }

    private MissionCandidate activity(MissionPlanningContext context) {
        var fact = context.facts().stream().filter(f -> f.category() == MissionCategory.ACTIVITY)
                .findFirst().orElseThrow();
        String title = context.today().equals(TODAY)
                ? "가볍게 몸 움직여보기" : "몸을 잠깐 움직여보기";
        return new MissionCandidate(MissionCategory.ACTIVITY, title,
                "부담 없는 활동을 하나 선택해보세요.", fact.reason(), java.util.List.of(fact.id()));
    }

    @Test void getIsReadOnlyAndPendingHas202Contract() throws Exception {
        mvc.perform(get("/api/members/{memberId}/daily-missions/today", member.getId())
                .with(asMember(member.getId()))).andExpect(status().isNotFound());
        verifyNoInteractions(generator);
        persistence.claim(member.getId(), TODAY);
        mvc.perform(get("/api/members/{memberId}/daily-missions/today", member.getId())
                .with(asMember(member.getId()))).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.title").isEmpty());
    }

    @Test void aiMissionUsesFactAndReusesSameMissionWithoutFurtherProviderCall() {
        sufficientFoodContext();
        when(generator.generate(any(), eq(false), any())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return activity(invocation.getArgument(0));
        });
        var first = service.ensureToday(member.getId());
        var next = service.ensureToday(member.getId());
        assertThat(first).isEqualTo(next);
        assertThat(first.generationSource()).isEqualTo(MissionGenerationSource.AI);
        assertThat(first.status()).isEqualTo("ACTIVE");
        assertThat(first.reason()).contains("앱").contains("운동 기록");
        assertThat(missions.findAll().stream().filter(m -> m.getMember().getId().equals(member.getId()))).hasSize(1);
        verify(generator, times(1)).generate(any(), eq(false), any());
        verifyNoInteractions(knowledge);
    }

    @Test void contextContainsOnlyCoarseFactsAndNeverAnotherMembersRecords() throws Exception {
        sufficientFoodContext();
        Member second = members.save(new Member("mission-" + java.util.UUID.randomUUID()
                + "@example.com", "fixture", "개인정보이름"));
        secondMemberId = second.getId();
        var first = contexts.create(member.getId(), TODAY);
        var other = contexts.create(secondMemberId, TODAY);
        assertThat(first.meaningful()).isTrue();
        assertThat(first.preferredCategory()).isEqualTo(MissionCategory.ACTIVITY);
        assertThat(other.meaningful()).isFalse();
        assertThat(other.facts()).noneMatch(fact -> fact.text().contains("4일"));
        String providerInput = mapper.writeValueAsString(first);
        assertThat(providerInput).doesNotContain(member.getEmail(), member.getName(),
                "memberId", "테스트 식사", "password", "goalWeight", "dailyCalorieGoal");
    }

    @Test void newMemberAndProviderFailureGetSafeFallbackWithoutHomeFailure() {
        var newUser = service.ensureToday(member.getId());
        assertThat(newUser.generationSource()).isEqualTo(MissionGenerationSource.FALLBACK);
        verifyNoInteractions(generator);
        assertThat(newUser.category()).isEqualTo(MissionCategory.RECORD);

        Member second = members.save(new Member("mission-" + java.util.UUID.randomUUID()
                + "@example.com", "fixture", "다른회원"));
        secondMemberId = second.getId();
        for (int i = 1; i <= 4; i++) {
            foods.save(new FoodRecord(second, TODAY.minusDays(i), MealType.LUNCH, "테스트 식사",
                    BigDecimal.ONE, 100, BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ONE));
        }
        when(generator.generate(any(), anyBoolean(), any())).thenThrow(new MissionGenerationException(
                new IllegalStateException("provider unavailable")));
        var failedProvider = service.ensureToday(secondMemberId);
        assertThat(failedProvider.generationSource()).isEqualTo(MissionGenerationSource.FALLBACK);
        assertThat(failedProvider.status()).isEqualTo("ACTIVE");
        verify(generator, times(1)).generate(any(), eq(false), any());
    }

    @Test void completionIsIdempotentGivesTenXpAndNeverCreatesHealthStreak() throws Exception {
        var mission = service.ensureToday(member.getId());
        var first = service.complete(member.getId(), mission.id());
        var repeated = service.complete(member.getId(), mission.id());
        assertThat(first).isEqualTo(repeated);
        assertThat(first.status()).isEqualTo("COMPLETED");
        assertThat(first.completedAt()).isNotNull();
        assertThat(gamification.progress(member.getId()).totalXp()).isEqualTo(10);
        assertThat(gamification.progress(member.getId()).currentStreak()).isZero();
        assertThat(gamification.progress(member.getId()).lastActiveDate()).isNull();
        assertThat(rewards.countByMemberIdAndRewardType(member.getId(), RewardType.DAILY_MISSION)).isOne();
        mvc.perform(post("/api/members/{memberId}/daily-missions/{missionId}/complete",
                member.getId(), mission.id()).with(asMember(member.getId())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("COMPLETED"));
        assertThat(gamification.progress(member.getId()).totalXp()).isEqualTo(10);
    }

    @Test void tenConcurrentCompletionRequestsIssueOnlyOneReward() throws Exception {
        var mission = service.ensureToday(member.getId());
        int callers = 10;
        var ready = new CountDownLatch(callers);
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(callers);
        try {
            var results = new ArrayList<Future<com.example.myserver.dto.mission.DailyMissionResponse>>();
            for (int i = 0; i < callers; i++) results.add(executor.submit(() -> {
                ready.countDown();
                if (!start.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("start timeout");
                return service.complete(member.getId(), mission.id());
            }));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            for (var result : results) assertThat(result.get(30, TimeUnit.SECONDS).status())
                    .isEqualTo("COMPLETED");
        } finally { executor.shutdownNow(); }
        assertThat(rewards.countByMemberIdAndRewardType(member.getId(), RewardType.DAILY_MISSION)).isOne();
        assertThat(gamification.progress(member.getId()).totalXp()).isEqualTo(10);
        assertThat(gamification.progress(member.getId()).currentStreak()).isZero();
    }

    @Test void rewardWriteFailureRollsBackMissionCompletionAndXp() {
        var mission = service.ensureToday(member.getId());
        doThrow(new IllegalStateException("injected ledger failure"))
                .when(rewards).save(any(RewardEvent.class));
        assertThatThrownBy(() -> service.complete(member.getId(), mission.id()))
                .isInstanceOf(IllegalStateException.class);
        reset(rewards);
        assertThat(missions.findById(mission.id())).get()
                .extracting(m -> m.getStatus().name()).isEqualTo("ACTIVE");
        assertThat(rewards.countByMemberIdAndRewardType(member.getId(), RewardType.DAILY_MISSION)).isZero();
        assertThat(progresses.findByMemberId(member.getId())).isEmpty();
    }

    @Test void validatorFailureAllowsOneConstrainedRegeneration() {
        sufficientFoodContext();
        when(generator.generate(any(), eq(false), any())).thenAnswer(invocation ->
                new MissionCandidate(MissionCategory.ACTIVITY, "위험한 목표", "오늘 1200kcal만 먹어보세요.",
                        "기록에 없는 사실입니다.", java.util.List.of("F99")));
        when(generator.generate(any(), eq(true), any())).thenAnswer(invocation ->
                activity(invocation.getArgument(0)));
        var result = service.ensureToday(member.getId());
        assertThat(result.generationSource()).isEqualTo(MissionGenerationSource.AI);
        verify(generator, times(1)).generate(any(), eq(false), any());
        verify(generator, times(1)).generate(any(), eq(true), any());
    }

    @Test void missionXpUsesExistingLevelCalculation() {
        var progress = new MemberProgress(member, clock.instant());
        progress.addXp(95, clock.instant());
        progresses.save(progress);
        var mission = service.ensureToday(member.getId());
        service.complete(member.getId(), mission.id());
        assertThat(gamification.progress(member.getId()).totalXp()).isEqualTo(105);
        assertThat(gamification.progress(member.getId()).level()).isEqualTo(2);
    }

    @Test void otherMemberCannotCompleteAndPreviousDateCannotBeCompleted() throws Exception {
        var mission = service.ensureToday(member.getId());
        Member second = members.save(new Member("mission-" + java.util.UUID.randomUUID()
                + "@example.com", "fixture", "다른회원"));
        secondMemberId = second.getId();
        mvc.perform(post("/api/members/{memberId}/daily-missions/{missionId}/complete",
                secondMemberId, mission.id()).with(asMember(secondMemberId)))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/members/{memberId}/daily-missions/{missionId}/complete",
                member.getId(), mission.id()).with(asMember(secondMemberId)))
                .andExpect(status().isForbidden());
        now(TODAY.plusDays(1), 12, 0);
        mvc.perform(post("/api/members/{memberId}/daily-missions/{missionId}/complete",
                member.getId(), mission.id()).with(asMember(member.getId())))
                .andExpect(status().isConflict());
        assertThat(rewards.countByMemberIdAndRewardType(member.getId(), RewardType.DAILY_MISSION)).isZero();
    }

    @Test void stalePendingLeaseCanBeReclaimedButOldAttemptCannotOverwrite() {
        sufficientFoodContext();
        var old = persistence.claim(member.getId(), TODAY);
        now(TODAY, 12, 3);
        when(generator.generate(any(), eq(false), any()))
                .thenAnswer(invocation -> activity(invocation.getArgument(0)));
        var ready = service.ensureToday(member.getId());
        var late = persistence.finalizeClaim(member.getId(), old.response().id(), old.attemptToken(),
                new MissionCandidate(MissionCategory.RECORD, "늦은 결과", "늦은 결과입니다.",
                        "늦은 결과입니다.", java.util.List.of()), MissionGenerationSource.AI);
        assertThat(late).isEqualTo(ready);
        assertThat(ready.status()).isEqualTo("ACTIVE");
        assertThat(missions.findByMemberIdAndMissionDate(member.getId(), TODAY)).isPresent();
    }

    @Test void tenConcurrentEnsureRequestsKeepOneMissionAndOneProviderCall() throws Exception {
        sufficientFoodContext();
        AtomicInteger calls = new AtomicInteger();
        when(generator.generate(any(), eq(false), any())).thenAnswer(invocation -> {
            calls.incrementAndGet();
            Thread.sleep(200);
            return activity(invocation.getArgument(0));
        });
        int callers = 10;
        var ready = new CountDownLatch(callers);
        var start = new CountDownLatch(1);
        var executor = Executors.newFixedThreadPool(callers);
        try {
            var results = new ArrayList<Future<com.example.myserver.dto.mission.DailyMissionResponse>>();
            for (int i = 0; i < callers; i++) results.add(executor.submit(() -> {
                ready.countDown();
                if (!start.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("start timeout");
                return service.ensureToday(member.getId());
            }));
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            Long id = null;
            for (var result : results) {
                var value = result.get(30, TimeUnit.SECONDS);
                if (id == null) id = value.id();
                assertThat(value.id()).isEqualTo(id);
                assertThat(value.status()).isIn("PENDING", "ACTIVE");
            }
        } finally { executor.shutdownNow(); }
        assertThat(calls).hasValue(1);
        assertThat(missions.findByMemberIdAndMissionDate(member.getId(), TODAY)).get()
                .extracting(m -> m.getGenerationStatus().name()).isEqualTo("READY");
    }

    @Test void crossingSeoulMidnightReturnsOnlyNewDateMission() {
        sufficientFoodContext();
        AtomicInteger calls = new AtomicInteger();
        when(generator.generate(any(), eq(false), any())).thenAnswer(invocation -> {
            MissionPlanningContext context = invocation.getArgument(0);
            if (calls.incrementAndGet() == 1) now(TODAY.plusDays(1), 0, 1);
            return activity(context);
        });
        var result = service.ensureToday(member.getId());
        assertThat(result.missionDate()).isEqualTo(TODAY.plusDays(1));
        assertThat(result.id()).isEqualTo(service.getToday(member.getId()).id());
        assertThat(calls).hasValue(2);
    }
}
