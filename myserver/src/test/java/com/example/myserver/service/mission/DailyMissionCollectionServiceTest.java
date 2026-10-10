package com.example.myserver.service.mission;

import com.example.myserver.domain.mission.MissionGenerationSource;
import com.example.myserver.domain.mission.MissionKind;
import com.example.myserver.dto.mission.DailyMissionCollectionResponse;
import com.example.myserver.exception.ApiException;
import com.example.myserver.repository.WeightRecordRepository;
import com.example.myserver.service.AiHealthContextService;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static com.example.myserver.service.mission.MissionPolicyFixtures.TODAY;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DailyMissionCollectionServiceTest {
    private static final Long MEMBER = 42L;
    private final DailyMissionCollectionPersistenceService persistence = mock(DailyMissionCollectionPersistenceService.class);
    private final MissionActionContextService contexts = mock(MissionActionContextService.class);
    private final MissionActionSelector selector = mock(MissionActionSelector.class);
    private final PersonalizedMissionPolicy policy = new PersonalizedMissionPolicy();
    private final MutableClock clock = new MutableClock();
    private DailyMissionCollectionService service;
    private MissionActionPlanningContext context;

    @BeforeEach void setup() {
        service = new DailyMissionCollectionService(persistence, contexts, policy, selector, clock);
        context = policy.create(MissionPolicyFixtures.snapshot().build(), TODAY, List.of());
        when(contexts.create(MEMBER, TODAY)).thenReturn(context);
        when(persistence.claim(MEMBER, TODAY)).thenReturn(generating(101L, TODAY));
        when(persistence.finalizeClaim(eq(MEMBER), eq(101L), eq("attempt-101"), anyList(), any()))
                .thenReturn(response(101L, TODAY, "ACTIVE", MissionGenerationSource.POLICY));
    }

    @Test void successfulSelectionUsesOneOwnedSnapshotOutsideTransactionsAndFinalizesOnce() {
        when(selector.select(same(context))).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return List.of("COMFORTABLE_WALK", "BALANCED_MEAL");
        });
        service.ensureToday(MEMBER);
        var actions = actionsCaptor();
        verify(persistence).finalizeClaim(eq(MEMBER), eq(101L), eq("attempt-101"), actions.capture(), eq(MissionGenerationSource.AI));
        assertThat(actions.getValue()).containsExactlyElementsOf(policy.defaults(context));
        var ordered = inOrder(persistence, contexts, selector);
        ordered.verify(persistence).claim(MEMBER, TODAY);
        ordered.verify(contexts).create(MEMBER, TODAY);
        ordered.verify(selector).select(same(context));
        ordered.verify(persistence).finalizeClaim(eq(MEMBER), eq(101L), eq("attempt-101"), anyList(), eq(MissionGenerationSource.AI));
        verifyNoMoreInteractions(contexts, selector);
    }

    @Test void providerFailureKeepsPersonalizedPolicyActionsFromTheSameSnapshot() {
        when(selector.select(context)).thenThrow(new IllegalStateException("sensitive provider body"));
        service.ensureToday(MEMBER);
        var actions = actionsCaptor();
        verify(persistence).finalizeClaim(eq(MEMBER), eq(101L), eq("attempt-101"), actions.capture(), eq(MissionGenerationSource.POLICY));
        assertThat(actions.getValue()).hasSize(4).containsExactlyElementsOf(policy.defaults(context));
        assertThat(actions.getValue().stream().filter(a -> a.kind() == MissionKind.PERSONAL)).hasSize(2);
        verify(contexts, times(1)).create(MEMBER, TODAY);
        verify(selector, times(1)).select(same(context));
    }

    @Test void unknownDuplicateAndUnbalancedProviderChoicesFallbackWithoutNewProviderCalls() {
        for (var codes : List.of(List.of("UNKNOWN", "BALANCED_MEAL"),
                List.of("COMFORTABLE_WALK", "COMFORTABLE_WALK"), List.of("BALANCED_MEAL"))) {
            clearInvocations(persistence, contexts, selector);
            when(selector.select(context)).thenReturn(codes);
            service.ensureToday(MEMBER);
            verify(persistence).finalizeClaim(eq(MEMBER), eq(101L), eq("attempt-101"), eq(policy.defaults(context)), eq(MissionGenerationSource.POLICY));
            verify(selector, times(1)).select(context);
            verify(contexts, times(1)).create(MEMBER, TODAY);
        }
    }

    @Test void unavailableContextProducesThreeBasicFallbackActionsAndSkipsProvider() {
        when(contexts.create(MEMBER, TODAY)).thenThrow(new IllegalStateException("private context"));
        service.ensureToday(MEMBER);
        var actions = actionsCaptor();
        verify(persistence).finalizeClaim(eq(MEMBER), eq(101L), eq("attempt-101"), actions.capture(), eq(MissionGenerationSource.FALLBACK));
        assertThat(actions.getValue()).hasSize(3).allSatisfy(action -> assertThat(action.kind()).isEqualTo(MissionKind.BASIC));
        verifyNoInteractions(selector);
    }

    @Test void contextAssemblyReadsTheOwnedHealthSnapshotOnceAndUsesTheCurrentDateForWeightAndHistory() {
        var health = mock(AiHealthContextService.class);
        var weights = mock(WeightRecordRepository.class);
        var snapshot = MissionPolicyFixtures.snapshot().build();
        when(health.create(MEMBER)).thenReturn(snapshot);
        when(weights.findFirstByMemberIdAndDateLessThanEqualOrderByDateDesc(MEMBER, TODAY)).thenReturn(Optional.empty());
        when(persistence.recentActionCodes(MEMBER, TODAY)).thenReturn(List.of("BALANCED_MEAL"));
        var assembled = new MissionActionContextService(health, persistence, weights, policy).create(MEMBER, TODAY);
        assertThat(assembled.health()).isSameAs(snapshot);
        assertThat(assembled.recentActionCodes()).containsExactly("BALANCED_MEAL");
        verify(health, times(1)).create(MEMBER);
        verify(weights).findFirstByMemberIdAndDateLessThanEqualOrderByDateDesc(MEMBER, TODAY);
        verify(persistence).recentActionCodes(MEMBER, TODAY);
        verifyNoMoreInteractions(health, weights);
    }

    @Test void basicOnlyContextNeedsNoProviderButKeepsPolicySource() {
        var basic = policy.create(MissionPolicyFixtures.snapshot().noProfile().build(), TODAY, List.of());
        when(contexts.create(MEMBER, TODAY)).thenReturn(basic);
        service.ensureToday(MEMBER);
        verify(persistence).finalizeClaim(eq(MEMBER), eq(101L), eq("attempt-101"), eq(policy.basicOnly()), eq(MissionGenerationSource.POLICY));
        verifyNoInteractions(selector);
    }

    @Test void readyAndPendingCollectionsAreReturnedWithoutRegenerationOrContextReads() {
        for (var disposition : List.of(DailyMissionCollectionPersistenceService.Disposition.READY,
                DailyMissionCollectionPersistenceService.Disposition.PENDING)) {
            var current = response(101L, TODAY, disposition.name(), null);
            when(persistence.claim(MEMBER, TODAY)).thenReturn(new DailyMissionCollectionPersistenceService.Claim(disposition, current, null));
            assertThat(service.ensureToday(MEMBER)).isSameAs(current);
        }
        verifyNoInteractions(contexts, selector);
        verify(persistence, never()).finalizeClaim(anyLong(), anyLong(), anyString(), anyList(), any());
    }

    @Test void completionPassesTheCurrentDateAndReturnsTheWholeStoredCollection() {
        var completed = response(101L, TODAY, "COMPLETED", MissionGenerationSource.AI);
        when(persistence.complete(MEMBER, 301L, TODAY)).thenReturn(completed);
        assertThat(service.complete(MEMBER, 301L)).isSameAs(completed);
        verify(persistence).complete(MEMBER, 301L, TODAY);
        verifyNoInteractions(contexts, selector);
    }

    @Test void readCrossingMidnightRereadsTheNewDayOnce() {
        var old = response(101L, TODAY, "ACTIVE", MissionGenerationSource.AI);
        var current = response(102L, TODAY.plusDays(1), "PENDING", null);
        when(persistence.getToday(MEMBER, TODAY)).thenAnswer(invocation -> { clock.nextDay(); return old; });
        when(persistence.getToday(MEMBER, TODAY.plusDays(1))).thenReturn(current);
        assertThat(service.getToday(MEMBER)).isSameAs(current);
        verify(persistence).getToday(MEMBER, TODAY);
        verify(persistence).getToday(MEMBER, TODAY.plusDays(1));
        verifyNoInteractions(contexts, selector);
    }

    @Test void generationCrossingMidnightReturnsNewDayClaimAndDoesNotReusePreviousActions() {
        when(selector.select(context)).thenReturn(List.of("COMFORTABLE_WALK", "BALANCED_MEAL"));
        when(persistence.finalizeClaim(eq(MEMBER), eq(101L), eq("attempt-101"), anyList(), any()))
                .thenAnswer(invocation -> { clock.nextDay(); return response(101L, TODAY, "PENDING", null); });
        var next = response(102L, TODAY.plusDays(1), "ACTIVE", MissionGenerationSource.POLICY);
        when(persistence.claim(MEMBER, TODAY.plusDays(1))).thenReturn(new DailyMissionCollectionPersistenceService.Claim(
                DailyMissionCollectionPersistenceService.Disposition.READY, next, null));
        assertThat(service.ensureToday(MEMBER)).isSameAs(next);
        verify(persistence).claim(MEMBER, TODAY.plusDays(1));
        verify(contexts, times(1)).create(MEMBER, TODAY);
        verify(selector, times(1)).select(context);
        verify(persistence, times(1)).finalizeClaim(anyLong(), anyLong(), anyString(), anyList(), any());
    }

    @Test void repeatedDateRolloverIsBoundedAndReturnsConflict() {
        when(persistence.claim(MEMBER, TODAY)).thenAnswer(invocation -> {
            clock.nextDay();
            return new DailyMissionCollectionPersistenceService.Claim(DailyMissionCollectionPersistenceService.Disposition.PENDING,
                    response(101L, TODAY, "PENDING", null), null);
        });
        when(persistence.claim(MEMBER, TODAY.plusDays(1))).thenAnswer(invocation -> {
            clock.nextDay();
            return new DailyMissionCollectionPersistenceService.Claim(DailyMissionCollectionPersistenceService.Disposition.PENDING,
                    response(102L, TODAY.plusDays(1), "PENDING", null), null);
        });
        assertThatThrownBy(() -> service.ensureToday(MEMBER)).isInstanceOfSatisfying(ApiException.class,
                error -> assertThat(error.getStatus()).isEqualTo(HttpStatus.CONFLICT));
        verify(persistence, times(2)).claim(eq(MEMBER), any(LocalDate.class));
        verifyNoInteractions(contexts, selector);
    }

    @Test void persistenceFailurePropagatesWithoutASecondGenerationAttempt() {
        when(selector.select(context)).thenReturn(List.of("COMFORTABLE_WALK", "BALANCED_MEAL"));
        when(persistence.finalizeClaim(eq(MEMBER), eq(101L), eq("attempt-101"), anyList(), any()))
                .thenThrow(new IllegalStateException("database write failed"));
        assertThatThrownBy(() -> service.ensureToday(MEMBER)).hasMessage("database write failed");
        verify(persistence, times(1)).claim(MEMBER, TODAY);
        verify(selector, times(1)).select(context);
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static ArgumentCaptor<List<MissionActionCandidate>> actionsCaptor() { return ArgumentCaptor.forClass((Class) List.class); }
    private static DailyMissionCollectionPersistenceService.Claim generating(long id, LocalDate day) {
        return new DailyMissionCollectionPersistenceService.Claim(DailyMissionCollectionPersistenceService.Disposition.GENERATE,
                response(id, day, "PENDING", null), "attempt-" + id);
    }
    private static DailyMissionCollectionResponse response(long id, LocalDate day, String status, MissionGenerationSource source) {
        return new DailyMissionCollectionResponse(id, day, status, List.of(), 0, 0, 0, 0, 10, false, source);
    }
    private static final class MutableClock extends Clock {
        private final ZoneId zone = ZoneId.of("Asia/Seoul");
        private final AtomicReference<Instant> current = new AtomicReference<>(TODAY.atTime(12, 0).atZone(zone).toInstant());
        void nextDay() { current.updateAndGet(instant -> instant.plusSeconds(86400)); }
        @Override public ZoneId getZone() { return zone; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(current.get(), zone); }
        @Override public Instant instant() { return current.get(); }
    }
}
