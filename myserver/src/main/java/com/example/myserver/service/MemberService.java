package com.example.myserver.service;
import com.example.myserver.domain.member.Member;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.domain.gamification.RewardType;
import com.example.myserver.dto.member.*;
import com.example.myserver.exception.*;
import com.example.myserver.repository.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.security.crypto.password.PasswordEncoder;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Clock;

@Service
public class MemberService {
 private static final String INVALID_CREDENTIALS="이메일 또는 비밀번호가 올바르지 않습니다.";
 private final MemberRepository members; private final WeightRecordRepository weights; private final PasswordEncoder passwordEncoder; private final PasswordVerificationService passwordVerification;private final GamificationService gamification;private final Clock clock;private final GoalPlanningService goalPlanning;private final MemberSocialIdentityRepository socialIdentities;
 public MemberService(MemberRepository members,WeightRecordRepository weights,PasswordEncoder passwordEncoder,PasswordVerificationService passwordVerification,GamificationService gamification,Clock clock,GoalPlanningService goalPlanning,MemberSocialIdentityRepository socialIdentities){this.members=members;this.weights=weights;this.passwordEncoder=passwordEncoder;this.passwordVerification=passwordVerification;this.gamification=gamification;this.clock=clock;this.goalPlanning=goalPlanning;this.socialIdentities=socialIdentities;}
 @Transactional public MemberResponse create(MemberCreateRequest r){return response(createForAuthentication(r.email(),r.password(),r.name()));}
 @Transactional public MemberResponse create(MemberRequest r){PasswordPolicy.requireDirectBcryptCompatible(r.password());checkDuplicateEmail(r.email());Member member=new Member(r.email(),passwordEncoder.encode(r.password()),r.name(),r.gender(),r.age(),r.height(),r.goalWeight(),r.dailyCalorieGoal(),r.activityLevel());return response(members.save(member));}
 @Transactional public MemberResponse login(MemberLoginRequest r){return response(authenticate(r.email(),r.password()));}
 @Transactional(readOnly=true) public MemberResponse get(Long id){return response(require(id));}
 @Transactional public MemberResponse update(Long id,MemberRequest r){PasswordPolicy.requireDirectBcryptCompatible(r.password());if(members.existsByEmailAndIdNot(r.email(),id))throw new ApiException(HttpStatus.CONFLICT,"이미 사용 중인 이메일입니다.");Member m=require(id);m.update(r.email(),passwordEncoder.encode(r.password()),r.name(),r.gender(),r.age(),r.height(),r.goalWeight(),r.dailyCalorieGoal(),r.activityLevel());return response(m);}
 @Transactional(readOnly=true) public GoalPreviewResponse previewGoals(Long id,GoalPreviewRequest r){require(id);return goalPlanning.calculate(r);}
 @Transactional public MemberResponse updateProfile(Long id,MemberProfileRequest r){
  Member m=gamification.lockMember(id);
  if(!m.isProfileCompleted()&&r.currentWeight()==null)
   throw new ApiException(HttpStatus.BAD_REQUEST,"첫 프로필 설정에는 현재 체중이 필요합니다.");
  Integer calorieGoal=r.dailyCalorieGoal();
  if(Boolean.TRUE.equals(r.automaticGoals())){
   if(r.professionalGuidanceRequired()==null)
    throw new ApiException(HttpStatus.BAD_REQUEST,"자동 목표 계산 전 전문가 식사 관리 필요 여부를 확인해 주세요.");
   BigDecimal calculationWeight=r.currentWeight()!=null?r.currentWeight():weights.findFirstByMemberIdAndDateLessThanEqualOrderByDateDesc(id,LocalDate.now(clock)).map(WeightRecord::getWeight).orElse(null);
   GoalPreviewResponse calculated=goalPlanning.calculate(new GoalPreviewRequest(r.gender(),r.age(),r.height(),calculationWeight,r.goalWeight(),r.activityLevel(),r.professionalGuidanceRequired()));
   if(!calculated.eligible())throw new ApiException(HttpStatus.BAD_REQUEST,calculated.message());
   calorieGoal=calculated.dailyCalorieGoal();
  }
  m.updateProfile(r.name(),r.gender(),r.age(),r.height(),r.goalWeight(),calorieGoal,r.activityLevel());
  // A profile-only edit must not copy the latest historical weight into today.
  // Explicit values, including an unchanged value, preserve the legacy upsert contract.
  if(r.currentWeight()!=null){
   LocalDate today=LocalDate.now(clock);var existing=weights.findByMemberIdAndDate(id,today);
   WeightRecord weight=existing.orElseGet(()->new WeightRecord(m,today,r.currentWeight()));
   weight.update(today,r.currentWeight());weights.save(weight);
   if(existing.isEmpty())gamification.onRecordCreated(m,RewardType.WEIGHT_RECORDED,today);else gamification.onRecordsChanged(m,today);
  }
  return response(m);
 }
 @Transactional(readOnly=true) public Member require(Long id){return members.findById(id).orElseThrow(MemberNotFoundException::new);}
 @Transactional public Member createForAuthentication(String email,String rawPassword,String name){PasswordPolicy.requireDirectBcryptCompatible(rawPassword);checkDuplicateEmail(email);Member member=new Member(email,passwordEncoder.encode(rawPassword),name);return members.save(member);}
 @Transactional public Member authenticate(String email,String rawPassword){Member member=members.findByEmail(email).orElse(null);if(member==null||socialIdentities.existsByMemberIdAndLocalPasswordAuthDisabledTrue(member.getId())){passwordVerification.performDummyVerification(rawPassword);throw invalidCredentials();}if(!passwordVerification.verifyAndUpgrade(member,rawPassword))throw invalidCredentials();return member;}
 private void checkDuplicateEmail(String email){if(members.existsByEmail(email))throw new ApiException(HttpStatus.CONFLICT,"이미 사용 중인 이메일입니다.");}
 MemberResponse response(Member m){BigDecimal current=weights.findFirstByMemberIdAndDateLessThanEqualOrderByDateDesc(m.getId(),LocalDate.now(clock)).map(x->x.getWeight()).orElse(null);boolean completed=m.isProfileCompleted();return new MemberResponse(m.getId(),m.getEmail(),m.getName(),completed?m.getGender():null,completed?m.getAge():null,completed?m.getHeight():null,completed?m.getGoalWeight():null,completed?m.getDailyCalorieGoal():null,completed?m.getActivityLevel():null,current,completed);}
 private static ApiException invalidCredentials(){return new ApiException(HttpStatus.UNAUTHORIZED,INVALID_CREDENTIALS);}
}
