package com.example.myserver.repository.community;
import com.example.myserver.domain.community.CommunityImage;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
public interface CommunityImageRepository extends JpaRepository<CommunityImage,Long> {
    Optional<CommunityImage> findByPostId(Long postId);
}
