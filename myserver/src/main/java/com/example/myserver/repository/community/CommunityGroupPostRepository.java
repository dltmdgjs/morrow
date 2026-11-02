package com.example.myserver.repository.community;
import com.example.myserver.domain.community.CommunityGroupPost;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
public interface CommunityGroupPostRepository extends JpaRepository<CommunityGroupPost,Long>{
    Optional<CommunityGroupPost> findByPostId(Long postId);
}
