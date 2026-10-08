package com.example.myserver.repository;
import com.example.myserver.domain.weight.WeightRecord;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import java.time.LocalDate;
import java.util.*;
public interface WeightRecordRepository extends JpaRepository<WeightRecord,Long> {
 Optional<WeightRecord> findByMemberIdAndDate(Long memberId, LocalDate date);
 Optional<WeightRecord> findFirstByMemberIdAndDateBeforeOrderByDateDesc(Long memberId, LocalDate date);
 Optional<WeightRecord> findFirstByMemberIdAndDateLessThanEqualOrderByDateDesc(Long memberId, LocalDate date);
 Optional<WeightRecord> findFirstByMemberIdAndDateAfterAndDateLessThanEqualOrderByDateAsc(
         Long memberId, LocalDate afterDate, LocalDate throughDate);
 List<WeightRecord> findByMemberIdAndDateBetweenOrderByDateAsc(Long memberId, LocalDate start, LocalDate end);
 List<WeightRecord> findByMemberIdAndDateBetweenOrderByDateAsc(
         Long memberId, LocalDate start, LocalDate end, Pageable pageable);
 Optional<WeightRecord> findByIdAndMemberId(Long id, Long memberId);
 boolean existsByMemberIdAndDateAndIdNot(Long memberId, LocalDate date, Long id);
}
