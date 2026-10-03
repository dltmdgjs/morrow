package com.example.myserver.service.mission;

import com.example.myserver.domain.mission.MissionCategory;
import com.example.myserver.domain.mission.MissionGenerationSource;
import com.example.myserver.dto.mission.DailyMissionResponse;
import com.example.myserver.exception.ApiException;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.LocalDate;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

/** Non-transactional coordinator. Only the claim holder calls the provider. */
@Service
public class DailyMissionService {
    private static final Logger log = LoggerFactory.getLogger(DailyMissionService.class);
    private final DailyMissionPersistenceService persistence;
    private final MissionPlanningContextService contexts;
    private final MissionCandidateGenerator generator;
    private final MissionCandidateValidator validator;
    private final ObjectMapper mapper;
    private final Clock clock;

    public DailyMissionService(DailyMissionPersistenceService persistence,
            MissionPlanningContextService contexts, MissionCandidateGenerator generator,
            MissionCandidateValidator validator, ObjectMapper mapper, Clock clock) {
        this.persistence = persistence;
        this.contexts = contexts;
        this.generator = generator;
        this.validator = validator;
        this.mapper = mapper;
        this.clock = clock;
    }

    public DailyMissionResponse getToday(Long memberId) {
        LocalDate today = LocalDate.now(clock);
        DailyMissionResponse response = persistence.getToday(memberId, today);
        LocalDate current = LocalDate.now(clock);
        return today.equals(current) ? response : persistence.getToday(memberId, current);
    }

    public DailyMissionResponse ensureToday(Long memberId) {
        return ensureForDate(memberId, LocalDate.now(clock), true);
    }

    private DailyMissionResponse ensureForDate(Long memberId, LocalDate today, boolean allowRollover) {
        var claim = persistence.claim(memberId, today);
        if (claim.disposition() != DailyMissionPersistenceService.Disposition.GENERATE) {
            return currentDayResponse(memberId, today, claim.response(), allowRollover);
        }

        long started = System.nanoTime();
        MissionGenerationMetrics metrics = new MissionGenerationMetrics();
        MissionGenerationSource source = MissionGenerationSource.FALLBACK;
        MissionCandidate candidate = fallback(false);
        try {
            MissionPlanningContext context = contexts.create(memberId, today);
            if (context.meaningful()) {
                try {
                    candidate = validator.validate(generator.generate(context, false, metrics), context);
                    source = MissionGenerationSource.AI;
                } catch (InvalidMissionCandidateException rejected) {
                    metrics.validationReject();
                    metrics.regenerationCall();
                    try {
                        candidate = validator.validate(generator.generate(context, true, metrics), context);
                        source = MissionGenerationSource.AI;
                    } catch (InvalidMissionCandidateException rejectedAgain) {
                        metrics.validationReject();
                        candidate = fallback(true);
                    } catch (RuntimeException failedRegeneration) {
                        candidate = fallback(true);
                    }
                } catch (RuntimeException providerFailure) {
                    candidate = fallback(true);
                }
            }
        } catch (RuntimeException contextFailure) {
            candidate = fallback(true);
        }
        try {
            DailyMissionResponse saved = persistence.finalizeClaim(memberId, claim.response().id(),
                    claim.attemptToken(), candidate, source);
            return currentDayResponse(memberId, today, saved, allowRollover);
        } finally {
            var audit = mapper.createObjectNode();
            audit.put("generationSource", source.name());
            audit.put("providerCalls", metrics.providerCalls());
            audit.put("regenerationCalls", metrics.regenerationCalls());
            audit.put("fallbackUsed", source == MissionGenerationSource.FALLBACK);
            audit.put("validationRejects", metrics.validationRejects());
            audit.put("generationLatencyMs", TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
            log.info("DAILY_MISSION_AUDIT {}", audit);
        }
    }

    private DailyMissionResponse currentDayResponse(Long memberId, LocalDate attemptedDate,
            DailyMissionResponse response, boolean allowRollover) {
        LocalDate current = LocalDate.now(clock);
        if (current.equals(attemptedDate)) return response;
        if (allowRollover) return ensureForDate(memberId, current, false);
        throw new ApiException(HttpStatus.CONFLICT, "날짜가 변경되었습니다. 오늘의 미션을 다시 요청해 주세요.");
    }

    public DailyMissionResponse complete(Long memberId, Long missionId) {
        return persistence.complete(memberId, missionId, LocalDate.now(clock));
    }

    private static MissionCandidate fallback(boolean providerOrContextFailure) {
        return new MissionCandidate(MissionCategory.RECORD,
                "오늘 건강 기록 하나 남겨보기",
                "식사, 운동, 체중 중 오늘 남길 수 있는 기록 하나를 추가해보세요.",
                providerOrContextFailure
                        ? "오늘은 부담 없이 시작할 수 있는 기록 미션을 준비했어요."
                        : "최근 앱 기록이 아직 많지 않아 먼저 기록을 쌓는 미션을 준비했어요.",
                java.util.List.of());
    }
}
