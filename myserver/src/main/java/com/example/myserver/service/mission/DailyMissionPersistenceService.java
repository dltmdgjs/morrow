package com.example.myserver.service.mission;

import com.example.myserver.domain.mission.*;
import com.example.myserver.dto.mission.DailyMissionResponse;
import com.example.myserver.exception.ApiException;
import com.example.myserver.repository.DailyMissionRepository;
import com.example.myserver.service.GamificationService;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Every method ends its transaction before the mission model can be called. */
@Service
public class DailyMissionPersistenceService {
    public static final int REWARD_XP = 10;
    private final DailyMissionRepository missions;
    private final GamificationService gamification;
    private final Clock clock;
    private final Duration pendingTimeout;

    public DailyMissionPersistenceService(DailyMissionRepository missions,
            GamificationService gamification, Clock clock,
            @Value("${app.ai.mission.pending-timeout:2m}") Duration pendingTimeout) {
        if (pendingTimeout == null || pendingTimeout.isZero() || pendingTimeout.isNegative()) {
            throw new IllegalArgumentException("Invalid mission pending timeout");
        }
        this.missions = missions;
        this.gamification = gamification;
        this.clock = clock;
        this.pendingTimeout = pendingTimeout;
    }

    @Transactional(readOnly = true)
    public DailyMissionResponse getToday(Long memberId, LocalDate today) {
        return missions.findByMemberIdAndMissionDate(memberId, today)
                .map(mission -> DailyMissionResponse.from(mission, REWARD_XP))
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "오늘의 미션이 없습니다."));
    }

    @Transactional
    public Claim claim(Long memberId, LocalDate today) {
        var member = gamification.lockMember(memberId); // First DB read; same lock order as record rewards.
        missions.expirePrevious(memberId, today, MissionStatus.ACTIVE, MissionStatus.EXPIRED,
                MissionGenerationStatus.READY);
        var existing = missions.findByMemberIdAndMissionDate(memberId, today).orElse(null);
        if (existing == null) {
            String token = UUID.randomUUID().toString();
            DailyMission mission = missions.saveAndFlush(new DailyMission(member, today, token, clock.instant()));
            return new Claim(Disposition.GENERATE, DailyMissionResponse.from(mission, REWARD_XP), token);
        }
        if (!existing.pending()) {
            return new Claim(Disposition.READY, DailyMissionResponse.from(existing, REWARD_XP), null);
        }
        if (!existing.getClaimedAt().isAfter(clock.instant().minus(pendingTimeout))) {
            String token = UUID.randomUUID().toString();
            existing.reclaim(token, clock.instant());
            return new Claim(Disposition.GENERATE, DailyMissionResponse.from(existing, REWARD_XP), token);
        }
        return new Claim(Disposition.PENDING, DailyMissionResponse.from(existing, REWARD_XP), null);
    }

    @Transactional
    public DailyMissionResponse finalizeClaim(Long memberId, Long missionId, String token,
            MissionCandidate candidate, MissionGenerationSource source) {
        gamification.lockMember(memberId);
        DailyMission mission = missions.findByIdAndMemberId(missionId, memberId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "미션이 없습니다."));
        if (mission.claimedBy(token)) {
            mission.ready(candidate.category(), candidate.title(), candidate.description(),
                    candidate.reason(), source, clock.instant());
        }
        return DailyMissionResponse.from(mission, REWARD_XP);
    }

    @Transactional
    public DailyMissionResponse complete(Long memberId, Long missionId, LocalDate today) {
        var member = gamification.lockMember(memberId); // Must precede mission and reward reads.
        DailyMission mission = missions.findById(missionId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "미션이 없습니다."));
        if (!mission.getMember().getId().equals(memberId)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "다른 회원의 미션에 접근할 수 없습니다.");
        }
        if (!mission.getMissionDate().equals(today)) {
            throw new ApiException(HttpStatus.CONFLICT, "지난 날짜의 미션은 완료할 수 없습니다.");
        }
        if (mission.pending() || mission.getStatus() == MissionStatus.EXPIRED) {
            throw new ApiException(HttpStatus.CONFLICT, "미션을 아직 완료할 수 없습니다.");
        }
        if (mission.getStatus() == MissionStatus.COMPLETED) {
            return DailyMissionResponse.from(mission, REWARD_XP);
        }
        mission.complete(clock.instant());
        gamification.awardDailyMission(member, mission.getMissionDate(), REWARD_XP);
        return DailyMissionResponse.from(mission, REWARD_XP);
    }

    public enum Disposition { GENERATE, PENDING, READY }
    public record Claim(Disposition disposition, DailyMissionResponse response, String attemptToken) {}
}
