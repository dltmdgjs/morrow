package com.example.myserver.service;
import com.example.myserver.domain.food.*;
import com.example.myserver.domain.gamification.RewardType;
import com.example.myserver.dto.food.*;
import com.example.myserver.exception.RecordNotFoundException;
import com.example.myserver.repository.FoodRecordRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import java.time.LocalDate;
import java.util.List;
import java.util.LinkedHashSet;

@Service public class FoodRecordService {
 private final FoodRecordRepository repo;private final MemberService members;private final FoodMasterService masters;private final FoodNutritionCalculationService nutrition;private final GamificationService gamification;
 public FoodRecordService(FoodRecordRepository repo,MemberService members,FoodMasterService masters,FoodNutritionCalculationService nutrition,GamificationService gamification){this.repo=repo;this.members=members;this.masters=masters;this.nutrition=nutrition;this.gamification=gamification;}
 @Transactional public FoodRecordResponse create(Long mid,FoodRecordRequest r){var m=gamification.lockMember(mid);var feedback=gamification.prepareRecordFeedback(m,r.date());var saved=repo.save(new FoodRecord(m,r.date(),r.mealType(),r.foodName(),r.amount(),r.calories(),r.carbohydrate(),r.protein(),r.fat()));int streak=gamification.onRecordCreated(m,RewardType.FOOD_RECORDED,r.date());return DtoMapper.food(saved).withRecordFeedback(gamification.createdFeedback(feedback,streak));}
 @Transactional public FoodRecordResponse createFromMaster(Long mid,FoodMasterRecordRequest r){var m=gamification.lockMember(mid);var feedback=gamification.prepareRecordFeedback(m,r.date());var master=masters.requireComplete(r.foodMasterId());var calculated=nutrition.calculate(master,r.amount());var record=new FoodRecord(m,r.date(),r.mealType(),master,masters.effectiveUnit(master),r.amount(),nutrition.persistedCalories(calculated.calories()),calculated.carbohydrate(),calculated.protein(),calculated.fat());repo.save(record);int streak=gamification.onRecordCreated(m,RewardType.FOOD_RECORDED,r.date());return DtoMapper.food(record).withRecordFeedback(gamification.createdFeedback(feedback,streak));}
 @Transactional public List<FoodRecordResponse> createBatchFromMaster(Long mid,FoodMasterBatchRecordRequest r){var member=gamification.lockMember(mid);var feedback=gamification.prepareRecordFeedback(member,r.date());var ids=r.items().stream().map(FoodMasterBatchItemRequest::foodMasterId).collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new));var masterById=masters.requireComplete(ids);var records=r.items().stream().map(item->{var master=masterById.get(item.foodMasterId());var calculated=nutrition.calculate(master,item.amount());return new FoodRecord(member,r.date(),r.mealType(),master,masters.effectiveUnit(master),item.amount(),nutrition.persistedCalories(calculated.calories()),calculated.carbohydrate(),calculated.protein(),calculated.fat());}).toList();repo.saveAll(records);int streak=gamification.onRecordCreated(member,RewardType.FOOD_RECORDED,r.date());var result=new java.util.ArrayList<>(records.stream().map(DtoMapper::food).toList());if(!result.isEmpty())result.set(0,result.get(0).withRecordFeedback(gamification.createdFeedback(feedback,streak)));return List.copyOf(result);}
 @Transactional
 public FoodRecordResponse updateFromMaster(Long mid,Long id,FoodMasterRecordRequest r) {
  var member=gamification.lockMember(mid);
  var record=repo.findByIdAndMemberId(id,mid).orElseThrow(()->new RecordNotFoundException("음식"));
  boolean sameFood=record.getFoodMaster()!=null && r.foodMasterId()!=null
    && java.util.Objects.equals(record.getFoodMaster().getId(),r.foodMasterId());
  if(sameFood && !Boolean.TRUE.equals(r.useCurrentMaster())) {
   // Do not reread the current catalog: the saved snapshot is the historical authority.
   record.updateSnapshot(r.date(),r.mealType(),r.amount());
  } else {
   var master=masters.requireComplete(r.foodMasterId());
   var calculated=nutrition.calculate(master,r.amount());
   record.updateFromMaster(r.date(),r.mealType(),master,masters.effectiveUnit(master),r.amount(),
     nutrition.persistedCalories(calculated.calories()),calculated.carbohydrate(),calculated.protein(),calculated.fat());
  }
  int streak=gamification.onRecordsChanged(member,r.date());
  return DtoMapper.food(record).withRecordFeedback(gamification.updatedFeedback(r.date(),streak));
 }
 @Transactional public FoodRecordResponse update(Long mid,Long id,FoodRecordRequest r){var member=gamification.lockMember(mid);var e=repo.findByIdAndMemberId(id,mid).orElseThrow(()->new RecordNotFoundException("음식"));e.update(r.date(),r.mealType(),r.foodName(),r.amount(),r.calories(),r.carbohydrate(),r.protein(),r.fat());int streak=gamification.onRecordsChanged(member,r.date());return DtoMapper.food(e).withRecordFeedback(gamification.updatedFeedback(r.date(),streak));}
 @Transactional public void delete(Long mid,Long id){var member=gamification.lockMember(mid);var e=repo.findByIdAndMemberId(id,mid).orElseThrow(()->new RecordNotFoundException("음식"));repo.delete(e);gamification.onRecordsChanged(member,null);}
 @Transactional(readOnly=true) public List<FoodRecordResponse> date(Long mid,LocalDate d,MealType type){members.require(mid);var list=type==null?repo.findByMemberIdAndDateOrderByIdAsc(mid,d):repo.findByMemberIdAndDateAndMealTypeOrderByIdAsc(mid,d,type);return list.stream().map(DtoMapper::food).toList();}
 @Transactional(readOnly=true) public List<FoodRecordResponse> range(Long mid,LocalDate s,LocalDate e){members.require(mid);WeightRecordService.checkRange(s,e);return repo.findByMemberIdAndDateBetweenOrderByDateAscIdAsc(mid,s,e).stream().map(DtoMapper::food).toList();}
}
