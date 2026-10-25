package com.example.myserver.repository.community;
import com.example.myserver.domain.community.CommunityAnonymousAlias;
import java.util.Optional;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
public interface CommunityAnonymousAliasRepository extends JpaRepository<CommunityAnonymousAlias,Long> {
    Optional<CommunityAnonymousAlias> findByPostIdAndAuthorId(Long postId,Long authorId);
    @Query("select coalesce(max(a.anonymousNumber),0) from CommunityAnonymousAlias a where a.post.id=:postId")
    int maximumNumber(@Param("postId")Long postId);
}
