package com.example.myserver.service;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.domain.gamification.RewardType;
import com.example.myserver.dto.weight.*;
import com.example.myserver.exception.*;
import com.example.myserver.repository.WeightRecordRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDate;
import java.util.*;

@Service
public class WeightRecordService {
 private final WeightRecordRepository repo; private final MemberService members;private final GamificationService gamification;
 public WeightRecordService(WeightRecordRepository repo,MemberService members,GamificationService gamification){this.repo=repo;this.members=members;this.gamification=gamification;}
 @Transactional public WeightRecordResponse save(Long memberId,WeightRecordRequest r){var member=gamification.lockMember(memberId);var existing=repo.findByMemberIdAndDate(memberId,r.date());var feedback=existing.isEmpty()?gamification.prepareRecordFeedback(member,r.date()):null;var entity=existing.orElseGet(()->new WeightRecord(member,r.date(),r.weight()));entity.update(r.date(),r.weight());repo.save(entity);var result=existing.isEmpty()?gamification.createdFeedback(feedback,gamification.onRecordCreated(member,RewardType.WEIGHT_RECORDED,r.date())):gamification.updatedFeedback(r.date(),gamification.onRecordsChanged(member,r.date()));return response(entity).withRecordFeedback(result);}
 @Transactional public WeightRecordResponse update(Long memberId,Long id,WeightRecordRequest r){var member=gamification.lockMember(memberId);var e=repo.findByIdAndMemberId(id,memberId).orElseThrow(()->new RecordNotFoundException("체중"));if(repo.existsByMemberIdAndDateAndIdNot(memberId,r.date(),id))throw new ApiException(HttpStatus.CONFLICT,"해당 날짜의 체중 기록이 이미 존재합니다.");e.update(r.date(),r.weight());int streak=gamification.onRecordsChanged(member,r.date());return response(e).withRecordFeedback(gamification.updatedFeedback(r.date(),streak));}
 @Transactional(readOnly=true) public Optional<WeightRecordResponse> getDate(Long memberId,LocalDate date){members.require(memberId);return repo.findByMemberIdAndDate(memberId,date).map(this::response);}
 @Transactional public void delete(Long memberId,Long id){var member=gamification.lockMember(memberId);var record=repo.findByIdAndMemberId(id,memberId).orElseThrow(()->new RecordNotFoundException("체중"));repo.delete(record);gamification.onRecordsChanged(member,null);}
 @Transactional(readOnly=true) public WeightRecordResponse getPrevious(Long memberId,LocalDate beforeDate){members.require(memberId);return repo.findFirstByMemberIdAndDateBeforeOrderByDateDesc(memberId,beforeDate).map(this::response).orElseThrow(()->new RecordNotFoundException("이전 체중"));}
 @Transactional(readOnly=true) public List<WeightRecordResponse> getRange(Long memberId,LocalDate s,LocalDate e){members.require(memberId);checkRange(s,e);return repo.findByMemberIdAndDateBetweenOrderByDateAsc(memberId,s,e).stream().map(this::response).toList();}
 WeightRecordResponse response(WeightRecord r){var prev=repo.findFirstByMemberIdAndDateBeforeOrderByDateDesc(r.getMember().getId(),r.getDate());var diff=prev.map(p->r.getWeight().subtract(p.getWeight())).orElse(null);return new WeightRecordResponse(r.getId(),r.getDate(),r.getWeight(),diff);}
 static void checkRange(LocalDate s,LocalDate e){if(s==null||e==null||s.isAfter(e))throw new IllegalArgumentException("startDate와 endDate가 필요하며 startDate는 endDate보다 늦을 수 없습니다.");}
}
