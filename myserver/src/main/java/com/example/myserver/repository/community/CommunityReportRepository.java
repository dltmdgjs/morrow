package com.example.myserver.repository.community;
import com.example.myserver.domain.community.CommunityReport;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.*;
import org.springframework.data.repository.query.Param;
public interface CommunityReportRepository extends JpaRepository<CommunityReport,Long> {
    Optional<CommunityReport> findByReporterMemberIdAndTargetKey(Long memberId,String targetKey);
    long countByReporterMemberIdAndCreatedAtGreaterThanEqual(Long memberId,Instant since);
    @Query("select r from CommunityReport r where (:beforeId is null or r.id<:beforeId) order by r.id desc")
    List<CommunityReport> page(@Param("beforeId")Long beforeId,Pageable limit);
    @Lock(LockModeType.PESSIMISTIC_WRITE) @Query("select r from CommunityReport r where r.id=:reportId")
    Optional<CommunityReport> lock(@Param("reportId")Long reportId);
}
