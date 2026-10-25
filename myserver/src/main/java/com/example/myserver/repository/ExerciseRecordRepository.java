package com.example.myserver.repository;
import com.example.myserver.domain.exercise.ExerciseRecord;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import java.time.LocalDate;
import java.util.*;
public interface ExerciseRecordRepository extends JpaRepository<ExerciseRecord,Long> {
 @org.springframework.data.jpa.repository.Query("select e.date as date, count(e) as recordCount, sum(e.duration) as minutes from ExerciseRecord e left join e.exerciseMaster master where e.member.id=:memberId and e.date between :start and :end and e.duration>0 and (:strengthOnly=false or master.category=com.example.myserver.domain.exercise.ExerciseCategory.STRENGTH) group by e.date order by e.date")
 List<DailyTotals> aggregateCommunityChallengeDays(@org.springframework.data.repository.query.Param("memberId") Long memberId,
         @org.springframework.data.repository.query.Param("start") LocalDate start,
         @org.springframework.data.repository.query.Param("end") LocalDate end,
         @org.springframework.data.repository.query.Param("strengthOnly") boolean strengthOnly);
 @org.springframework.data.jpa.repository.Query("select e.date as date, count(e) as recordCount, sum(e.duration) as minutes from ExerciseRecord e where e.member.id = :memberId and e.date between :start and :end group by e.date order by e.date")
 List<DailyTotals> aggregateDays(@org.springframework.data.repository.query.Param("memberId") Long memberId,
         @org.springframework.data.repository.query.Param("start") LocalDate start,
         @org.springframework.data.repository.query.Param("end") LocalDate end);
 interface DailyTotals { LocalDate getDate(); long getRecordCount(); Long getMinutes(); }
 @org.springframework.data.jpa.repository.Query("select e.date as date, count(e) as recordCount, sum(e.duration) as minutes, count(e.duration) as minutesCount, sum(e.caloriesBurned) as caloriesBurned, count(e.caloriesBurned) as caloriesBurnedCount from ExerciseRecord e where e.member.id = :memberId and e.date between :start and :end group by e.date order by e.date")
 List<RecordAnalysisDailyTotals> aggregateAnalysisDays(@org.springframework.data.repository.query.Param("memberId") Long memberId,
         @org.springframework.data.repository.query.Param("start") LocalDate start,
         @org.springframework.data.repository.query.Param("end") LocalDate end);
 interface RecordAnalysisDailyTotals extends DailyTotals {
  long getMinutesCount(); Long getCaloriesBurned(); long getCaloriesBurnedCount();
 }
 List<ExerciseRecord> findByMemberIdAndDateOrderByIdAsc(Long memberId, LocalDate date);
 List<ExerciseRecord> findByMemberIdAndDateBetweenOrderByDateAscIdAsc(Long memberId, LocalDate start, LocalDate end);
 List<ExerciseRecord> findByMemberIdAndDateBetweenOrderByDateAscIdAsc(
         Long memberId, LocalDate start, LocalDate end, Pageable pageable);
 long countByMemberIdAndDateBetween(Long memberId, LocalDate start, LocalDate end);
 Optional<ExerciseRecord> findByIdAndMemberId(Long id, Long memberId);
 @org.springframework.data.jpa.repository.Query("select e.date as date, e.exerciseName as exerciseName, e.duration as durationMinutes, e.caloriesBurned as caloriesBurned, master.category as category from ExerciseRecord e left join e.exerciseMaster master where e.member.id = :memberId and e.date between :start and :end order by e.date desc, e.id desc")
 List<DiningExerciseObservation> findDiningObservations(@org.springframework.data.repository.query.Param("memberId") Long memberId,
         @org.springframework.data.repository.query.Param("start") LocalDate start,
         @org.springframework.data.repository.query.Param("end") LocalDate end, Pageable pageable);
 interface DiningExerciseObservation {
  LocalDate getDate(); String getExerciseName(); Integer getDurationMinutes(); Integer getCaloriesBurned();
  com.example.myserver.domain.exercise.ExerciseCategory getCategory();
 }
}
