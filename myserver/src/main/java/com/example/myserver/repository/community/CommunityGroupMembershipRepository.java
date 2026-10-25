package com.example.myserver.repository.community;
import com.example.myserver.domain.community.CommunityGroupMembership;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
public interface CommunityGroupMembershipRepository extends JpaRepository<CommunityGroupMembership,Long>{
    Optional<CommunityGroupMembership> findByGroupIdAndMemberId(Long groupId,Long memberId);
    boolean existsByGroupIdAndMemberIdAndActiveTrue(Long groupId,Long memberId);
    long countByGroupIdAndActiveTrue(Long groupId);
    long countByMemberIdAndActiveTrueAndGroupClosedFalse(Long memberId);
}
