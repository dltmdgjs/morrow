package com.example.myserver.repository.community;

import com.example.myserver.domain.community.CommunityPost;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;

public interface CommunityPostRepository extends JpaRepository<CommunityPost,Long> {
    Optional<CommunityPost> findByAuthorMemberIdAndClientRequestId(Long memberId,String key);
    long countByAuthorMemberIdAndCreatedAtGreaterThanEqual(Long memberId,Instant since);
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select p from CommunityPost p where p.id=:postId")
    Optional<CommunityPost> lock(@Param("postId")Long id);
    @Query("""
        select p from CommunityPost p join fetch p.author a where p.status='ACTIVE'
        and (:beforeId is null or p.id<:beforeId)
        and (:category='ALL' or p.category=:category)
        and (:view='ALL' or (:view='MINE' and a.member.id=:memberId)
            or (:view='SAVED' and exists(select s.id from CommunityRelation s where s.member.id=:memberId and s.kind='SAVE' and s.targetId=p.id)))
        and not exists(select b.id from CommunityRelation b where b.kind='BLOCK' and
            ((b.member.id=:memberId and b.targetId=a.id) or
             (b.member.id=a.member.id and b.targetId in(select me.id from CommunityProfile me where me.member.id=:memberId))))
        order by p.id desc
        """)
    List<CommunityPost> feed(@Param("memberId")Long memberId,@Param("beforeId")Long beforeId,
            @Param("category")String category,@Param("view")String view,Pageable limit);
    @Query("""
        select p from CommunityPost p join fetch p.author a where p.status='ACTIVE'
        and (:beforeId is null or p.id<:beforeId)
        and (:following=false or exists(select f.id from CommunityRelation f where f.member.id=:memberId and f.kind='FOLLOW' and f.targetId=a.id))
        and (:allTopics=true or p.category in :categories or exists(select gp.id from CommunityGroupPost gp where gp.post.id=p.id and gp.group.topic in :topics))
        and (:groupId is null or exists(select gp.id from CommunityGroupPost gp where gp.post.id=p.id and gp.group.id=:groupId))
        and not exists(select b.id from CommunityRelation b where b.kind='BLOCK' and
            ((b.member.id=:memberId and b.targetId=a.id) or
             (b.member.id=a.member.id and b.targetId in(select me.id from CommunityProfile me where me.member.id=:memberId))))
        order by p.id desc
        """)
    List<CommunityPost> socialFeed(@Param("memberId")Long memberId,@Param("beforeId")Long beforeId,
            @Param("following")boolean following,@Param("allTopics")boolean allTopics,
            @Param("categories")List<String> categories,@Param("topics")List<String> topics,
            @Param("groupId")Long groupId,Pageable limit);
    long countByAuthorIdAndStatus(Long authorId,String status);
}
