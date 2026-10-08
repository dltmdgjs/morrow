package com.example.myserver.repository;

import com.example.myserver.domain.mission.DailyMissionItem;
import com.example.myserver.domain.mission.MissionStatus;
import java.time.LocalDate;
import java.util.List;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface DailyMissionItemRepository extends JpaRepository<DailyMissionItem, Long> {
    List<DailyMissionItem> findByMissionSetIdOrderBySlotAsc(Long missionSetId);

    @Modifying
    @Query("update DailyMissionItem item set item.status=:expired where item.missionSet.id in "
            + "(select missionSet.id from DailyMissionSet missionSet where missionSet.member.id=:memberId "
            + "and missionSet.missionDate<:today) and item.status=:active")
    int expirePrevious(@Param("memberId") Long memberId, @Param("today") LocalDate today,
                       @Param("active") MissionStatus active, @Param("expired") MissionStatus expired);

    @Query("select item.actionCode from DailyMissionItem item where item.missionSet.member.id=:memberId "
            + "and item.missionSet.missionDate>=:start and item.missionSet.missionDate<:today "
            + "order by item.missionSet.missionDate desc,item.slot asc")
    List<String> recentActionCodes(@Param("memberId") Long memberId, @Param("start") LocalDate start,
                                   @Param("today") LocalDate today, Pageable limit);
}
