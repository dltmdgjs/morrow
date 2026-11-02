package com.example.myserver.repository.community;
import com.example.myserver.domain.community.CommunityChallengeParticipation;
import java.time.LocalDate;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
public interface CommunityChallengeParticipationRepository extends JpaRepository<CommunityChallengeParticipation,Long>{
    Optional<CommunityChallengeParticipation> findByMemberIdAndCodeAndWeekStart(Long memberId,String code,LocalDate weekStart);
    long countByCodeAndWeekStartAndActiveTrue(String code,LocalDate weekStart);
}
