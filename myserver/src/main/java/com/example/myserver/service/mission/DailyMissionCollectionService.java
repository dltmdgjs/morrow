package com.example.myserver.service.mission;

import com.example.myserver.domain.mission.MissionGenerationSource;
import com.example.myserver.dto.mission.DailyMissionCollectionResponse;
import com.example.myserver.exception.ApiException;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** Generation runs outside DB transactions; only a claimed daily collection calls the provider. */
@Service
public class DailyMissionCollectionService {
    private static final Logger log = LoggerFactory.getLogger(DailyMissionCollectionService.class);
    private final DailyMissionCollectionPersistenceService persistence;
    private final MissionActionContextService contexts;
    private final PersonalizedMissionPolicy policy;
    private final MissionActionSelector selector;
    private final Clock clock;
    public DailyMissionCollectionService(DailyMissionCollectionPersistenceService persistence,
            MissionActionContextService contexts, PersonalizedMissionPolicy policy,
            MissionActionSelector selector, Clock clock) {
        this.persistence = persistence; this.contexts = contexts; this.policy = policy; this.selector = selector; this.clock = clock;
    }
    public DailyMissionCollectionResponse getToday(Long memberId) {
        LocalDate date = LocalDate.now(clock);
        var result = persistence.getToday(memberId, date);
        return date.equals(LocalDate.now(clock)) ? result : persistence.getToday(memberId, LocalDate.now(clock));
    }
    public DailyMissionCollectionResponse ensureToday(Long memberId) { return ensure(memberId, LocalDate.now(clock), true); }
    private DailyMissionCollectionResponse ensure(Long memberId, LocalDate date, boolean rollover) {
        var claim = persistence.claim(memberId, date);
        if (claim.disposition() != DailyMissionCollectionPersistenceService.Disposition.GENERATE) return current(memberId, date, claim.response(), rollover);
        long started = System.nanoTime();
        MissionGenerationSource source = MissionGenerationSource.POLICY;
        List<MissionActionCandidate> actions;
        int providerCalls = 0;
        try {
            var context = contexts.create(memberId, date);
            actions = policy.defaults(context);
            if (context.personalCount() > 0) {
                try {
                    providerCalls = 1;
                    actions = policy.resolve(context, selector.select(context));
                    source = MissionGenerationSource.AI;
                } catch (RuntimeException invalidOrUnavailable) {
                    // Rules still use this member's snapshot; never turn a provider failure into a recording task.
                }
            }
        } catch (RuntimeException unavailableContext) {
            actions = policy.basicOnly(); source = MissionGenerationSource.FALLBACK;
        }
        var response = persistence.finalizeClaim(memberId, claim.response().id(), claim.attemptToken(), actions, source);
        log.info("DAILY_MISSION_COLLECTION_AUDIT source={} count={} selectionAttempts={} elapsedMs={}",
                source, actions.size(), providerCalls, (System.nanoTime() - started) / 1_000_000);
        return current(memberId, date, response, rollover);
    }
    private DailyMissionCollectionResponse current(Long memberId, LocalDate attempted, DailyMissionCollectionResponse response, boolean rollover) {
        LocalDate now = LocalDate.now(clock);
        if (attempted.equals(now)) return response;
        if (rollover) return ensure(memberId, now, false);
        throw new ApiException(HttpStatus.CONFLICT, "날짜가 변경되었습니다. 오늘의 실천을 다시 확인해 주세요.");
    }
    public DailyMissionCollectionResponse complete(Long memberId, Long itemId) { return persistence.complete(memberId, itemId, LocalDate.now(clock)); }
}
