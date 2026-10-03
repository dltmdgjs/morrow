package com.example.myserver.repository;

import com.example.myserver.domain.gamification.MemberProgress;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;

public interface MemberProgressRepository extends JpaRepository<MemberProgress, Long> {
    Optional<MemberProgress> findByMemberId(Long memberId);
    void deleteByMemberId(Long memberId);
}
