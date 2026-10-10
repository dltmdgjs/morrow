package com.example.myserver.repository;

import com.example.myserver.domain.workout.WorkoutPlanItem;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface WorkoutPlanItemRepository extends JpaRepository<WorkoutPlanItem, Long> {
    List<WorkoutPlanItem> findByPlanIdOrderBySlotAsc(Long planId);
    Optional<WorkoutPlanItem> findByIdAndPlanId(Long id, Long planId);
}
