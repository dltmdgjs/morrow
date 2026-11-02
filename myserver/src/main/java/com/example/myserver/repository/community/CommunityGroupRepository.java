package com.example.myserver.repository.community;
import com.example.myserver.domain.community.CommunityGroup;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
public interface CommunityGroupRepository extends JpaRepository<CommunityGroup,Long>{
    Optional<CommunityGroup> findByOwnerMemberIdAndRequestId(Long memberId,String requestId);
    long countByOwnerMemberIdAndClosedFalse(Long memberId);
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select g from CommunityGroup g join fetch g.owner where g.id=:id")
    Optional<CommunityGroup> lock(@Param("id") Long id);
    @Query("""
        select g from CommunityGroup g join fetch g.owner a where g.closed=false
        and (:beforeId is null or g.id<:beforeId)
        and (:allTopics=true or g.topic in :topics)
        and (:mine=false or exists(select m.id from CommunityGroupMembership m where m.group.id=g.id and m.member.id=:memberId and m.active=true))
        and not exists(select b.id from CommunityRelation b where b.kind='BLOCK' and
            ((b.member.id=:memberId and b.targetId=a.id) or
             (b.member.id=a.member.id and b.targetId in(select me.id from CommunityProfile me where me.member.id=:memberId))))
        order by g.id desc
        """)
    List<CommunityGroup> visible(@Param("memberId") Long memberId,@Param("beforeId") Long beforeId,
            @Param("allTopics") boolean allTopics,@Param("topics") List<String> topics,@Param("mine") boolean mine,Pageable page);
}
