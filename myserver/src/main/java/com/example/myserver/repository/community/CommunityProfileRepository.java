package com.example.myserver.repository.community;
import com.example.myserver.domain.community.CommunityProfile;
import java.util.Optional;
import java.util.List;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.JpaRepository;
public interface CommunityProfileRepository extends JpaRepository<CommunityProfile,Long> {
    Optional<CommunityProfile> findByMemberId(Long memberId);
    boolean existsByNicknameKeyAndMemberIdNot(String key,Long memberId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from CommunityProfile p where p.id=:first or p.id=:second order by p.id")
    List<CommunityProfile> lockPair(@Param("first") Long first,@Param("second") Long second);
}
