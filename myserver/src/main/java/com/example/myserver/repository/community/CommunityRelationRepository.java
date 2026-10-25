package com.example.myserver.repository.community;
import com.example.myserver.domain.community.CommunityRelation;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
public interface CommunityRelationRepository extends JpaRepository<CommunityRelation,Long> {
    Optional<CommunityRelation> findByMemberIdAndKindAndTargetId(Long memberId,String kind,Long targetId);
    boolean existsByMemberIdAndKindAndTargetId(Long memberId,String kind,Long targetId);
    long countByKindAndTargetId(String kind,Long targetId);
    long countByMemberIdAndKind(Long memberId,String kind);
    void deleteByMemberIdAndKindAndTargetId(Long memberId,String kind,Long targetId);
    List<CommunityRelation> findByMemberIdAndKindOrderByIdDesc(Long memberId,String kind);
    List<CommunityRelation> findByMemberIdAndKindInOrderByIdDesc(Long memberId,List<String> kinds);
    Optional<CommunityRelation> findByIdAndMemberId(Long id,Long memberId);
}
