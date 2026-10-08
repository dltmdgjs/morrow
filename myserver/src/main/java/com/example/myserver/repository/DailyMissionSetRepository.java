package com.example.myserver.repository;

import com.example.myserver.domain.mission.DailyMissionSet;
import java.time.LocalDate;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface DailyMissionSetRepository extends JpaRepository<DailyMissionSet, Long> {
    Optional<DailyMissionSet> findByMemberIdAndMissionDate(Long memberId, LocalDate date);
    Optional<DailyMissionSet> findByIdAndMemberId(Long id, Long memberId);
}
