package com.example.myserver.repository.community;
import com.example.myserver.domain.community.CommunityGroupPost;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
public interface CommunityGroupPostRepository extends JpaRepository<CommunityGroupPost,Long>{
    Optional<CommunityGroupPost> findByPostId(Long postId);
    interface Origin {
        Long getPostId();
        Long getGroupId();
        String getGroupName();
    }
    /** Public origin only; hide a blocked owner's group identity without changing post visibility. */
    @Query("""
        select gp.post.id as postId,g.id as groupId,g.name as groupName
        from CommunityGroupPost gp join gp.group g join g.owner owner
        where gp.post.id in :postIds and (owner.member.id=:memberId or not exists(
            select b.id from CommunityRelation b where b.kind='BLOCK' and
            ((b.member.id=:memberId and b.targetId=owner.id) or
             (b.member.id=owner.member.id and b.targetId in
                (select me.id from CommunityProfile me where me.member.id=:memberId)))))
        """)
    List<Origin> findVisibleOrigins(@Param("memberId")Long memberId,@Param("postIds")Collection<Long> postIds);
}
