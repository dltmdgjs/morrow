package com.example.myserver.repository;

import com.example.myserver.domain.mission.DailyMission;
import com.example.myserver.domain.mission.MissionGenerationStatus;
import com.example.myserver.domain.mission.MissionStatus;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DailyMissionRepository extends JpaRepository<DailyMission, Long> {
    Optional<DailyMission> findByMemberIdAndMissionDate(Long memberId, LocalDate missionDate);
    Optional<DailyMission> findByIdAndMemberId(Long id, Long memberId);
    List<DailyMission> findTop7ByMemberIdAndMissionDateBeforeOrderByMissionDateDesc(
            Long memberId, LocalDate missionDate);
    @Modifying
    @Query("update DailyMission mission set mission.status=:expired where mission.member.id=:memberId "
            + "and mission.missionDate<:today and mission.status=:active "
            + "and mission.generationStatus=:ready")
    int expirePrevious(@Param("memberId") Long memberId, @Param("today") LocalDate today,
            @Param("active") MissionStatus active, @Param("expired") MissionStatus expired,
            @Param("ready") MissionGenerationStatus ready);
    void deleteByMemberId(Long memberId);
}
