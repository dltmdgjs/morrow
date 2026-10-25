package com.example.myserver.repository.community;
import com.example.myserver.domain.community.CommunityImport;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
public interface CommunityImportRepository extends JpaRepository<CommunityImport,Long> {
    Optional<CommunityImport> findByMemberIdAndClientRequestId(Long memberId,String key);
}
