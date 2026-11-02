package com.example.myserver.repository.community;
import com.example.myserver.domain.community.CommunityComment;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
public interface CommunityCommentRepository extends JpaRepository<CommunityComment,Long> {
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select c from CommunityComment c where c.id=:commentId")
    Optional<CommunityComment> lock(@Param("commentId")Long commentId);
    Optional<CommunityComment> findByAuthorMemberIdAndClientRequestId(Long memberId,String key);
    long countByAuthorMemberIdAndCreatedAtGreaterThanEqual(Long memberId,Instant since);
    @Query("""
       select c from CommunityComment c join fetch c.author a where c.post.id=:postId and c.status='ACTIVE'
       and (:beforeId is null or c.id<:beforeId)
       and not exists(select b.id from CommunityRelation b where b.kind='BLOCK' and
          ((b.member.id=:memberId and b.targetId=a.id) or
           (b.member.id=a.member.id and b.targetId in(select me.id from CommunityProfile me where me.member.id=:memberId))))
       order by c.id desc
       """)
    List<CommunityComment> visible(@Param("memberId")Long memberId,@Param("postId")Long postId,@Param("beforeId")Long beforeId,Pageable limit);
    @Query("""
       select count(c) from CommunityComment c where c.post.id=:postId and c.status='ACTIVE'
       and not exists(select b.id from CommunityRelation b where b.kind='BLOCK' and
          ((b.member.id=:memberId and b.targetId=c.author.id) or
           (b.member.id=c.author.member.id and b.targetId in(select me.id from CommunityProfile me where me.member.id=:memberId))))
       """)
    long visibleCount(@Param("memberId")Long memberId,@Param("postId")Long postId);
}
