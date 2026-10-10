package com.example.myserver;

import com.example.myserver.domain.gamification.RewardEvent;
import com.example.myserver.domain.gamification.RewardType;
import com.example.myserver.domain.member.Member;
import com.example.myserver.domain.mission.*;
import com.example.myserver.dto.mission.DailyMissionCollectionResponse;
import com.example.myserver.exception.ApiException;
import com.example.myserver.repository.*;
import com.example.myserver.service.GamificationService;
import com.example.myserver.service.mission.*;
import jakarta.persistence.EntityManager;
import java.math.BigDecimal;
import java.time.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpStatus;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Persistence-only fixtures: isolated in-memory H2, fake Seoul clock, no provider or live database calls. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:mission-collection-persistence;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.hibernate.ddl-auto=create-drop"
})
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class DailyMissionCollectionPersistenceIntegrationTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 9);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    @Autowired MemberRepository members;
    @MockitoSpyBean DailyMissionSetRepository sets;
    @Autowired DailyMissionItemRepository items;
    @Autowired MemberProgressRepository progresses;
    @Autowired MemberAchievementRepository achievements;
    @MockitoSpyBean RewardEventRepository rewards;
    @Autowired GamificationService gamification;
    @Autowired DailyMissionPersistenceService legacy;
    @Autowired DailyMissionCollectionPersistenceService persistence;
    @MockitoSpyBean DailyMissionCollectionService collections;
    @Autowired MockMvc mvc;
    @Autowired PlatformTransactionManager transactions;
    @Autowired EntityManager entityManager;
    @MockitoBean Clock clock;
    Member member;

    @BeforeEach void setup() {
        now(TODAY, 12, 0);
        member = members.saveAndFlush(new Member("collection-" + UUID.randomUUID() + "@example.com", "fixture", "실천회원"));
    }

    @Test void getIsReadOnlyAndAbsentCollectionRemains404() throws Exception {
        mvc.perform(get("/api/members/{memberId}/daily-missions/today/collection", member.getId())
                .with(asMember(member.getId()))).andExpect(status().isNotFound());
        assertThat(sets.findByMemberIdAndMissionDate(member.getId(), TODAY)).isEmpty();
        assertThat(rewards.countByMemberIdAndRewardType(member.getId(), RewardType.DAILY_MISSION)).isZero();
    }

    @Test void pendingGetAndEnsurePostReturn202WithAnEmptyListAndStableId() throws Exception {
        var claim = persistence.claim(member.getId(), TODAY);
        assertThat(claim.disposition()).isEqualTo(DailyMissionCollectionPersistenceService.Disposition.GENERATE);
        assertThat(claim.response().status()).isEqualTo("PENDING");
        assertThat(claim.response().items()).isEmpty();
        doReturn(claim.response()).when(collections).ensureToday(member.getId());
        mvc.perform(get("/api/members/{memberId}/daily-missions/today/collection", member.getId())
                .with(asMember(member.getId()))).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.id").value(claim.response().id()))
                .andExpect(jsonPath("$.items").isEmpty()).andExpect(jsonPath("$.totalCount").value(0));
        mvc.perform(post("/api/members/{memberId}/daily-missions/today/collection", member.getId())
                .with(asMember(member.getId()))).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.id").value(claim.response().id()));
        assertThat(persistence.claim(member.getId(), TODAY).disposition())
                .isEqualTo(DailyMissionCollectionPersistenceService.Disposition.PENDING);
    }

    @Test void aReadCommittedPendingSnapshotStaysEmptyWhenGenerationCommitsBeforeResponseAssembly() throws Exception {
        var claim = persistence.claim(member.getId(), TODAY);
        final Long memberId = member.getId();
        var pendingRead = new CountDownLatch(1);
        var generationCommitted = new CountDownLatch(1);
        var readerThread = new AtomicReference<Thread>();
        var executor = Executors.newFixedThreadPool(2);
        var readTransaction = new TransactionTemplate(transactions);
        readTransaction.setReadOnly(true);
        // Explicitly exercise statement-level visibility even if a production DB defaults to REPEATABLE_READ.
        readTransaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        doAnswer(invocation -> {
            // Spring Data's derived method is abstract to Mockito. Execute its equivalent
            // query in this reader's real transaction before pausing at the snapshot boundary.
            Optional<DailyMissionSet> result = entityManager.createQuery(
                    "select s from DailyMissionSet s where s.member.id = :memberId and s.missionDate = :date",
                    DailyMissionSet.class)
                    .setParameter("memberId", invocation.getArgument(0))
                    .setParameter("date", invocation.getArgument(1))
                    .getResultStream().findFirst();
            // Do not delay claim/finalize, other members/dates, or a subsequent fresh GET.
            if (Thread.currentThread() == readerThread.get()
                    && memberId.equals(invocation.getArgument(0))
                    && TODAY.equals(invocation.getArgument(1))) {
                Optional<?> pending = (Optional<?>) result;
                assertThat(pending).isPresent();
                assertThat(((DailyMissionSet) pending.orElseThrow()).pending()).isTrue();
                pendingRead.countDown();
                if (!generationCommitted.await(30, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("isolated finalize interleave timeout");
                }
            }
            return result;
        }).when(sets).findByMemberIdAndMissionDate(memberId, TODAY);
        try {
            Future<DailyMissionCollectionResponse> reader = executor.submit(() -> {
                readerThread.set(Thread.currentThread());
                return readTransaction.execute(status -> persistence.getToday(memberId, TODAY));
            });
            if (!pendingRead.await(10, TimeUnit.SECONDS)) {
                // Surface an early reader failure instead of hiding it behind a latch timeout.
                reader.get(1, TimeUnit.SECONDS);
                fail("Reader did not reach the pending snapshot interleave");
            }
            Future<DailyMissionCollectionResponse> writer = executor.submit(() -> persistence.finalizeClaim(
                    memberId, claim.response().id(), claim.attemptToken(), candidates(4, true), MissionGenerationSource.POLICY));
            // The proxied transaction has committed when this worker call returns.
            DailyMissionCollectionResponse generated = writer.get(20, TimeUnit.SECONDS);
            assertThat(generated.status()).isEqualTo("ACTIVE");
            assertThat(items.findByMissionSetIdOrderBySlotAsc(claim.response().id())).hasSize(4);
            generationCommitted.countDown();

            DailyMissionCollectionResponse pending = reader.get(20, TimeUnit.SECONDS);
            assertThat(pending.id()).isEqualTo(claim.response().id());
            assertThat(pending.missionDate()).isEqualTo(TODAY);
            assertThat(pending.status()).isEqualTo("PENDING");
            assertThat(pending.items()).isEmpty();
            assertThat(pending.totalCount()).isZero();
            assertThat(pending.completedCount()).isZero();
            assertThat(pending.basicCount()).isZero();
            assertThat(pending.personalCount()).isZero();
            assertThat(pending.generationSource()).isNull();
            assertThat(persistence.getToday(memberId, TODAY)).isEqualTo(generated);
        } finally {
            // Release a blocked reader even after a failed assertion and remove only this repository stub.
            generationCommitted.countDown();
            executor.shutdownNow();
            try { assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).isTrue(); }
            finally { reset(sets); }
        }
    }

    @Test void readyCollectionContainsThreeToFiveConcreteActionsAndAccurateKinds() {
        for (int count = 3; count <= 5; count++) {
            Member another = freshMember();
            var ready = ready(another.getId(), TODAY, candidates(count, true));
            assertThat(ready.items()).hasSize(count);
            assertThat(ready.status()).isEqualTo("ACTIVE");
            assertThat(ready.basicCount()).isEqualTo(2);
            assertThat(ready.personalCount()).isEqualTo(count - 2);
            assertThat(ready.completedCount()).isZero();
            assertThat(ready.dailyRewardXp()).isEqualTo(10);
            assertThat(ready.dailyRewardAwarded()).isFalse();
            assertThat(ready.items()).allSatisfy(item -> {
                assertThat(item.id()).isPositive();
                assertThat(item.targetValue()).isPositive();
                assertThat(item.targetUnit()).isNotBlank();
                assertThat(item.category().name()).isNotEqualTo("RECORD");
            });
            var repeated = persistence.claim(another.getId(), TODAY);
            assertThat(repeated.disposition()).isEqualTo(DailyMissionCollectionPersistenceService.Disposition.READY);
            assertThat(repeated.response()).isEqualTo(ready);
            assertThat(items.findByMissionSetIdOrderBySlotAsc(ready.id())).hasSize(count);
        }
    }

    @Test void dataSparseCollectionDoesNotInventPersonalItems() {
        var ready = ready(member.getId(), TODAY, candidates(3, false));
        assertThat(ready.basicCount()).isEqualTo(3);
        assertThat(ready.personalCount()).isZero();
        assertThat(ready.items()).allMatch(item -> item.kind() == MissionKind.BASIC);
    }

    @Test void invalidCollectionsNeverPartiallyPersistItemsOrFinalizeTheClaim() {
        var valid = candidates(3, false);
        List<List<MissionActionCandidate>> invalid = new ArrayList<>();
        invalid.add(valid.subList(0, 2));
        invalid.add(candidates(6, false));
        invalid.add(List.of(valid.get(0), valid.get(0), valid.get(2)));
        invalid.add(List.of(valid.get(0), copy(valid.get(1), MissionKind.BASIC, "action_0", BigDecimal.ONE,
                valid.get(1).title()), valid.get(2)));
        invalid.add(valid.stream().map(candidate -> copy(candidate, MissionKind.PERSONAL,
                candidate.actionCode(), candidate.targetValue(), candidate.title())).toList());
        invalid.add(List.of(copy(valid.get(0), MissionKind.BASIC, "RECORD_MEAL", BigDecimal.ONE,
                "오늘 식사 기록하기"), valid.get(1), valid.get(2)));
        invalid.add(List.of(copy(valid.get(0), MissionKind.BASIC, "CODE_0", BigDecimal.ZERO,
                valid.get(0).title()), valid.get(1), valid.get(2)));
        invalid.add(List.of(copy(valid.get(0), MissionKind.BASIC, "CODE_0", new BigDecimal("1001"),
                valid.get(0).title()), valid.get(1), valid.get(2)));
        invalid.add(List.of(copy(valid.get(0), MissionKind.BASIC, "CODE_0", new BigDecimal("0.001"),
                valid.get(0).title()), valid.get(1), valid.get(2)));
        invalid.add(List.of(copy(valid.get(0), MissionKind.BASIC, "CODE_0", BigDecimal.ONE,
                "가".repeat(81)), valid.get(1), valid.get(2)));
        for (List<MissionActionCandidate> bad : invalid) {
            Member another = freshMember();
            var claim = persistence.claim(another.getId(), TODAY);
            assertThatThrownBy(() -> persistence.finalizeClaim(another.getId(), claim.response().id(),
                    claim.attemptToken(), bad, MissionGenerationSource.POLICY))
                    .isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
            assertThat(items.findByMissionSetIdOrderBySlotAsc(claim.response().id())).isEmpty();
            assertThat(persistence.getToday(another.getId(), TODAY).status()).isEqualTo("PENDING");
        }
    }

    @Test void staleLeaseCannotOverwriteTheCurrentFinalizedCollection() {
        var first = persistence.claim(member.getId(), TODAY);
        now(TODAY, 12, 3);
        var replacement = persistence.claim(member.getId(), TODAY);
        assertThat(replacement.attemptToken()).isNotEqualTo(first.attemptToken());
        var ready = persistence.finalizeClaim(member.getId(), replacement.response().id(), replacement.attemptToken(),
                candidates(4, true), MissionGenerationSource.POLICY);
        var late = persistence.finalizeClaim(member.getId(), first.response().id(), first.attemptToken(),
                candidates(5, false), MissionGenerationSource.FALLBACK);
        assertThat(late).isEqualTo(ready);
        assertThat(late.items()).hasSize(4);
    }

    @Test void lateProviderResponseCrossingSeoulMidnightCannotFinalizePreviousDay() {
        now(TODAY, 23, 59);
        var old = persistence.claim(member.getId(), TODAY);
        now(TODAY.plusDays(1), 0, 1);
        var late = persistence.finalizeClaim(member.getId(), old.response().id(), old.attemptToken(),
                candidates(3, false), MissionGenerationSource.POLICY);
        assertThat(late.status()).isEqualTo("PENDING");
        assertThat(late.items()).isEmpty();
        var today = persistence.claim(member.getId(), TODAY.plusDays(1));
        assertThat(today.response().id()).isNotEqualTo(old.response().id());
        assertThat(today.response().missionDate()).isEqualTo(TODAY.plusDays(1));
    }

    @Test void individualCompletionReturnsTheWholeCollectionAndIsIdempotent() throws Exception {
        var ready = ready(member.getId(), TODAY, candidates(4, true));
        long selected = ready.items().get(2).id();
        mvc.perform(post("/api/members/{memberId}/daily-missions/items/{itemId}/complete", member.getId(), selected)
                .with(asMember(member.getId()))).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(ready.id()))
                .andExpect(jsonPath("$.totalCount").value(4))
                .andExpect(jsonPath("$.completedCount").value(1))
                .andExpect(jsonPath("$.items[2].status").value("COMPLETED"))
                .andExpect(jsonPath("$.items[0].status").value("ACTIVE"))
                .andExpect(jsonPath("$.dailyRewardAwarded").value(true));
        var first = persistence.getToday(member.getId(), TODAY);
        var repeat = persistence.complete(member.getId(), selected, TODAY);
        assertThat(repeat).isEqualTo(first);
        assertThat(gamification.progress(member.getId()).totalXp()).isEqualTo(10);
        assertThat(gamification.progress(member.getId()).currentStreak()).isZero();
        assertThat(gamification.progress(member.getId()).lastActiveDate()).isNull();
        assertThat(achievements.findTop5ByMemberIdOrderByAchievedAtDescIdDesc(member.getId())).isEmpty();
    }

    @Test void completingAllItemsPaysOnlyOnceAndMarksTheCollectionCompleted() {
        var ready = ready(member.getId(), TODAY, candidates(5, true));
        DailyMissionCollectionResponse completed = ready;
        for (var item : ready.items()) completed = persistence.complete(member.getId(), item.id(), TODAY);
        assertThat(completed.status()).isEqualTo("COMPLETED");
        assertThat(completed.completedCount()).isEqualTo(5);
        assertThat(completed.items()).allMatch(item -> item.completedAt() != null);
        assertThat(rewards.countByMemberIdAndRewardType(member.getId(), RewardType.DAILY_MISSION)).isOne();
        assertThat(gamification.progress(member.getId()).totalXp()).isEqualTo(10);
    }

    @Test void tenConcurrentClaimsProduceOnlyOneGenerationLease() throws Exception {
        var claims = concurrently(10, index -> persistence.claim(member.getId(), TODAY));
        assertThat(claims.stream().map(claim -> claim.response().id()).distinct()).hasSize(1);
        assertThat(claims.stream().filter(claim -> claim.disposition()
                == DailyMissionCollectionPersistenceService.Disposition.GENERATE)).hasSize(1);
        assertThat(sets.findByMemberIdAndMissionDate(member.getId(), TODAY)).isPresent();
    }

    @Test void concurrentSameAndDifferentItemsShareOneDailyReward() throws Exception {
        var ready = ready(member.getId(), TODAY, candidates(5, true));
        var completions = concurrently(10, index -> persistence.complete(member.getId(),
                ready.items().get(index % ready.items().size()).id(), TODAY));
        assertThat(completions).allMatch(response -> response.dailyRewardAwarded());
        var saved = persistence.getToday(member.getId(), TODAY);
        assertThat(saved.completedCount()).isEqualTo(5);
        assertThat(saved.status()).isEqualTo("COMPLETED");
        assertThat(rewards.countByMemberIdAndRewardType(member.getId(), RewardType.DAILY_MISSION)).isOne();
        assertThat(gamification.progress(member.getId()).totalXp()).isEqualTo(10);
    }

    @Test void rewardLedgerFailureRollsBackCompletionAndXpThenAllowsRetry() {
        var ready = ready(member.getId(), TODAY, candidates(3, false));
        long selected = ready.items().get(1).id();
        doThrow(new IllegalStateException("isolated reward failure")).when(rewards).save(any(RewardEvent.class));
        try {
            assertThatThrownBy(() -> persistence.complete(member.getId(), selected, TODAY))
                    .isInstanceOf(IllegalStateException.class);
        } finally { reset(rewards); }
        assertThat(persistence.getToday(member.getId(), TODAY).completedCount()).isZero();
        assertThat(items.findById(selected)).get().satisfies(item -> {
            assertThat(item.getStatus()).isEqualTo(MissionStatus.ACTIVE);
            assertThat(item.getCompletedAt()).isNull();
        });
        assertThat(progresses.findByMemberId(member.getId())).isEmpty();
        assertThat(rewards.countByMemberIdAndRewardType(member.getId(), RewardType.DAILY_MISSION)).isZero();
        assertThat(persistence.complete(member.getId(), selected, TODAY).dailyRewardAwarded()).isTrue();
    }

    @Test void completedLegacySingleMissionPreventsCollectionFromPayingASecondDailyReward() {
        var old = legacyReady();
        legacy.complete(member.getId(), old.id(), TODAY);
        var ready = ready(member.getId(), TODAY, candidates(3, false));
        assertThat(ready.dailyRewardAwarded()).isTrue();
        persistence.complete(member.getId(), ready.items().get(0).id(), TODAY);
        assertThat(rewards.countByMemberIdAndRewardType(member.getId(), RewardType.DAILY_MISSION)).isOne();
        assertThat(gamification.progress(member.getId()).totalXp()).isEqualTo(10);
    }

    @Test void collectionCompletionPreventsLegacySingleMissionFromPayingASecondDailyReward() {
        var ready = ready(member.getId(), TODAY, candidates(3, false));
        persistence.complete(member.getId(), ready.items().get(0).id(), TODAY);
        var old = legacyReady();
        legacy.complete(member.getId(), old.id(), TODAY);
        assertThat(rewards.countByMemberIdAndRewardType(member.getId(), RewardType.DAILY_MISSION)).isOne();
        assertThat(gamification.progress(member.getId()).totalXp()).isEqualTo(10);
    }

    @Test void pastFutureAndCrossMemberCompletionCannotChangeItemOrReward() throws Exception {
        var yesterday = ready(member.getId(), TODAY.minusDays(1), candidates(3, false));
        var tomorrow = ready(member.getId(), TODAY.plusDays(1), candidates(3, false));
        var today = ready(member.getId(), TODAY, candidates(3, false));
        assertStatus(() -> persistence.complete(member.getId(), yesterday.items().get(0).id(), TODAY), HttpStatus.CONFLICT);
        assertStatus(() -> persistence.complete(member.getId(), tomorrow.items().get(0).id(), TODAY), HttpStatus.CONFLICT);
        Member other = freshMember();
        assertStatus(() -> persistence.complete(other.getId(), today.items().get(0).id(), TODAY), HttpStatus.FORBIDDEN);
        mvc.perform(post("/api/members/{memberId}/daily-missions/items/{itemId}/complete",
                member.getId(), today.items().get(0).id()).with(asMember(other.getId())))
                .andExpect(status().isForbidden());
        assertThat(persistence.getToday(member.getId(), TODAY).completedCount()).isZero();
        assertThat(rewards.countByMemberIdAndRewardType(member.getId(), RewardType.DAILY_MISSION)).isZero();
    }

    @Test void unauthenticatedAndCrossMemberCollectionRequestsRemainProtected() throws Exception {
        mvc.perform(get("/api/members/{memberId}/daily-missions/today/collection", member.getId()))
                .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/members/{memberId}/daily-missions/today/collection", member.getId()))
                .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/members/{memberId}/daily-missions/today/collection", member.getId())
                .with(asMember(member.getId() + 100))).andExpect(status().isForbidden());
        assertThat(sets.findByMemberIdAndMissionDate(member.getId(), TODAY)).isEmpty();
    }

    @Test void claimsWithPastOrFutureDateAreRejectedBeforeCreatingCollections() {
        assertStatus(() -> persistence.claim(member.getId(), TODAY.minusDays(1)), HttpStatus.CONFLICT);
        assertStatus(() -> persistence.claim(member.getId(), TODAY.plusDays(1)), HttpStatus.CONFLICT);
        assertThat(sets.findByMemberIdAndMissionDate(member.getId(), TODAY.minusDays(1))).isEmpty();
        assertThat(sets.findByMemberIdAndMissionDate(member.getId(), TODAY.plusDays(1))).isEmpty();
    }

    @Test void historyUsesOnlyTheSameMembersPreviousSevenDaysAndNeverMoreThan35Actions() {
        for (int day = 8; day >= 0; day--) ready(member.getId(), TODAY.minusDays(day), candidates(5, true));
        Member other = freshMember();
        var uniqueOther = candidates(3, false).stream().map(candidate -> copy(candidate, candidate.kind(),
                "OTHER_" + candidate.actionCode(), candidate.targetValue(), candidate.title())).toList();
        ready(other.getId(), TODAY.minusDays(1), uniqueOther);
        now(TODAY, 12, 0);
        List<String> recent = persistence.recentActionCodes(member.getId(), TODAY);
        assertThat(recent).hasSize(35);
        assertThat(recent).noneMatch(code -> code.startsWith("OTHER_"));
        assertThat(recent.stream().filter(code -> code.equals("ACTION_0"))).hasSize(7);
    }

    private DailyMissionCollectionResponse ready(Long memberId, LocalDate day, List<MissionActionCandidate> candidates) {
        now(day, 12, 0);
        var claim = persistence.claim(memberId, day);
        return persistence.finalizeClaim(memberId, claim.response().id(), claim.attemptToken(), candidates, MissionGenerationSource.POLICY);
    }
    private com.example.myserver.dto.mission.DailyMissionResponse legacyReady() {
        var claim = legacy.claim(member.getId(), TODAY);
        return legacy.finalizeClaim(member.getId(), claim.response().id(), claim.attemptToken(),
                new MissionCandidate(MissionCategory.ACTIVITY, "식후 가볍게 걷기", "오늘 식후 10분 걸어보세요.",
                        "누구나 시작할 수 있는 기본 행동입니다.", List.of()), MissionGenerationSource.FALLBACK);
    }
    private Member freshMember() {
        return members.saveAndFlush(new Member("collection-" + UUID.randomUUID() + "@example.com", "fixture", "실천회원"));
    }
    private void now(LocalDate day, int hour, int minute) {
        when(clock.getZone()).thenReturn(SEOUL);
        when(clock.instant()).thenReturn(day.atTime(hour, minute).atZone(SEOUL).toInstant());
    }
    private List<MissionActionCandidate> candidates(int count, boolean personalized) {
        var result = new ArrayList<MissionActionCandidate>();
        for (int index = 0; index < count; index++) {
            boolean personal = personalized && index >= 2;
            result.add(new MissionActionCandidate(personal ? MissionKind.PERSONAL : MissionKind.BASIC,
                    MissionActionCategory.values()[index % MissionActionCategory.values().length], "ACTION_" + index,
                    BigDecimal.ONE, "TIMES", "구체적인 건강 행동 " + index,
                    "오늘 부담 없는 건강 행동을 한 번 실천해보세요.", personal
                            ? "회원의 최근 생활 패턴을 참고한 행동입니다." : "누구나 시작할 수 있는 기본 행동입니다."));
        }
        return result;
    }
    private MissionActionCandidate copy(MissionActionCandidate candidate, MissionKind kind, String actionCode,
            BigDecimal value, String title) {
        return new MissionActionCandidate(kind, candidate.category(), actionCode, value, candidate.targetUnit(),
                title, candidate.description(), candidate.reason());
    }
    private void assertStatus(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, HttpStatus status) {
        assertThatThrownBy(call).isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.getStatus()).isEqualTo(status));
    }
    private <T> List<T> concurrently(int count, java.util.function.IntFunction<T> action) throws Exception {
        var executor = Executors.newFixedThreadPool(count);
        var ready = new CountDownLatch(count);
        var start = new CountDownLatch(1);
        var futures = new ArrayList<Future<T>>();
        try {
            for (int index = 0; index < count; index++) {
                final int slot = index;
                futures.add(executor.submit(() -> {
                    ready.countDown();
                    if (!start.await(5, TimeUnit.SECONDS)) throw new IllegalStateException("isolated start timeout");
                    return action.apply(slot);
                }));
            }
            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            var results = new ArrayList<T>();
            for (var future : futures) results.add(future.get(30, TimeUnit.SECONDS));
            return results;
        } finally { executor.shutdownNow(); }
    }
}
