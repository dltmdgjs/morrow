package com.example.myserver.repository.community;
import com.example.myserver.domain.community.CommunityTopicPreference;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
public interface CommunityTopicPreferenceRepository extends JpaRepository<CommunityTopicPreference,Long>{
    Optional<CommunityTopicPreference> findByMemberId(Long memberId);
}
