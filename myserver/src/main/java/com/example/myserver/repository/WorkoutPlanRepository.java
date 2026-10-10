package com.example.myserver.repository;

import com.example.myserver.domain.workout.WorkoutPlan;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WorkoutPlanRepository extends JpaRepository<WorkoutPlan, Long> {
    List<WorkoutPlan> findByMemberIdAndDateOrderByIdAsc(Long memberId, LocalDate date);
    Optional<WorkoutPlan> findByMemberIdAndDateAndSourceMessageId(Long memberId, LocalDate date, Long sourceMessageId);
    Optional<WorkoutPlan> findByIdAndMemberId(Long id, Long memberId);
    long countByMemberIdAndDate(Long memberId, LocalDate date);
}
