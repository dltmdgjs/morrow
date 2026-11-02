package com.example.myserver.service;
import com.example.myserver.domain.exercise.ExerciseRecord;
import com.example.myserver.domain.gamification.RewardType;
import com.example.myserver.dto.exercise.*;
import com.example.myserver.exception.RecordNotFoundException;
import com.example.myserver.repository.ExerciseRecordRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDate;
import java.util.List;

@Service public class ExerciseRecordService {
 private final ExerciseRecordRepository repo;private final MemberService members;private final ExerciseEstimateService estimates;private final GamificationService gamification;
 public ExerciseRecordService(ExerciseRecordRepository repo,MemberService members,ExerciseEstimateService estimates,GamificationService gamification){this.repo=repo;this.members=members;this.estimates=estimates;this.gamification=gamification;}
 @Transactional(readOnly=true) public ExerciseEstimateResponse estimate(Long mid,ExerciseMasterRecordRequest r){return estimates.estimate(mid,r);}
 @Transactional public ExerciseRecordResponse create(Long mid,ExerciseRecordRequest r){var m=gamification.lockMember(mid);var feedback=gamification.prepareRecordFeedback(m,r.date());var saved=repo.save(new ExerciseRecord(m,r.date(),r.exerciseName(),r.duration(),r.caloriesBurned()));int streak=gamification.onRecordCreated(m,RewardType.EXERCISE_RECORDED,r.date());return DtoMapper.exercise(saved).withRecordFeedback(gamification.createdFeedback(feedback,streak));}
 @Transactional public ExerciseRecordResponse createFromMaster(Long mid,ExerciseMasterRecordRequest r){var member=gamification.lockMember(mid);var feedback=gamification.prepareRecordFeedback(member,r.date());var calculated=estimates.resolve(mid,r);var master=calculated.master();var record=new ExerciseRecord(calculated.member(),r.date(),master,r.durationMinutes(),master.getMet(),calculated.bodyWeightUsed(),calculated.estimatedCalories());repo.save(record);int streak=gamification.onRecordCreated(member,RewardType.EXERCISE_RECORDED,r.date());return DtoMapper.exercise(record).withRecordFeedback(gamification.createdFeedback(feedback,streak));}
 @Transactional public ExerciseRecordResponse updateFromMaster(Long mid,Long id,ExerciseMasterRecordRequest r){var member=gamification.lockMember(mid);var record=repo.findByIdAndMemberId(id,mid).orElseThrow(()->new RecordNotFoundException("운동"));var calculated=estimates.resolve(mid,r);var master=calculated.master();record.updateFromMaster(r.date(),master,r.durationMinutes(),master.getMet(),calculated.bodyWeightUsed(),calculated.estimatedCalories());int streak=gamification.onRecordsChanged(member,r.date());return DtoMapper.exercise(record).withRecordFeedback(gamification.updatedFeedback(r.date(),streak));}
 @Transactional public ExerciseRecordResponse update(Long mid,Long id,ExerciseRecordRequest r){var member=gamification.lockMember(mid);var e=repo.findByIdAndMemberId(id,mid).orElseThrow(()->new RecordNotFoundException("운동"));e.update(r.date(),r.exerciseName(),r.duration(),r.caloriesBurned());int streak=gamification.onRecordsChanged(member,r.date());return DtoMapper.exercise(e).withRecordFeedback(gamification.updatedFeedback(r.date(),streak));}
 @Transactional public void delete(Long mid,Long id){var member=gamification.lockMember(mid);var e=repo.findByIdAndMemberId(id,mid).orElseThrow(()->new RecordNotFoundException("운동"));repo.delete(e);gamification.onRecordsChanged(member,null);}
 @Transactional(readOnly=true) public List<ExerciseRecordResponse> date(Long mid,LocalDate d){members.require(mid);return repo.findByMemberIdAndDateOrderByIdAsc(mid,d).stream().map(DtoMapper::exercise).toList();}
 @Transactional(readOnly=true) public List<ExerciseRecordResponse> range(Long mid,LocalDate s,LocalDate e){members.require(mid);WeightRecordService.checkRange(s,e);return repo.findByMemberIdAndDateBetweenOrderByDateAscIdAsc(mid,s,e).stream().map(DtoMapper::exercise).toList();}
}
