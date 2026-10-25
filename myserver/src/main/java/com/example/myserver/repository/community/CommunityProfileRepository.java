package com.example.myserver.repository.community;
import com.example.myserver.domain.community.CommunityProfile;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
public interface CommunityProfileRepository extends JpaRepository<CommunityProfile,Long> {
    Optional<CommunityProfile> findByMemberId(Long memberId);
    boolean existsByNicknameKeyAndMemberIdNot(String key,Long memberId);
}
