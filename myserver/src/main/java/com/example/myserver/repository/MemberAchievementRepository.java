package com.example.myserver.repository;

import com.example.myserver.domain.gamification.MemberAchievement;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MemberAchievementRepository extends JpaRepository<MemberAchievement, Long> {
    List<MemberAchievement> findTop5ByMemberIdOrderByAchievedAtDescIdDesc(Long memberId);
    long countByMemberId(Long memberId);
    void deleteByMemberId(Long memberId);
}
