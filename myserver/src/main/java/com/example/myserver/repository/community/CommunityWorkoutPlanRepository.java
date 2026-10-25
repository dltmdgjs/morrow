package com.example.myserver.repository.community;
import com.example.myserver.domain.community.CommunityWorkoutPlan;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
public interface CommunityWorkoutPlanRepository extends JpaRepository<CommunityWorkoutPlan,Long> {
    List<CommunityWorkoutPlan> findByMemberIdAndDateOrderByIdAsc(Long memberId,LocalDate date);
    Optional<CommunityWorkoutPlan> findByIdAndMemberId(Long planId,Long memberId);
    long countByMemberIdAndDate(Long memberId,LocalDate date);
}
