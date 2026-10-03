package com.example.myserver.repository;

import com.example.myserver.domain.gamification.RewardEvent;
import com.example.myserver.domain.gamification.RewardType;
import java.time.LocalDate;
import org.springframework.data.jpa.repository.JpaRepository;

public interface RewardEventRepository extends JpaRepository<RewardEvent, Long> {
    boolean existsByMemberIdAndRewardTypeAndRewardDate(Long memberId, RewardType type, LocalDate date);
    long countByMemberIdAndRewardType(Long memberId, RewardType type);
    void deleteByMemberId(Long memberId);
}
