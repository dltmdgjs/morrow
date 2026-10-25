package com.example.myserver.service.community;

import com.example.myserver.domain.community.*;
import com.example.myserver.domain.exercise.ExerciseInputType;
import com.example.myserver.domain.member.Member;
import com.example.myserver.dto.community.CommunityDtos.*;
import com.example.myserver.dto.exercise.ExerciseMasterRecordRequest;
import com.example.myserver.exception.ApiException;
import com.example.myserver.repository.*;
import com.example.myserver.repository.community.*;
import com.example.myserver.service.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/** All public interactions are isolated from private health records until an explicit import. */
@Service
public class CommunityService {
    private final CommunityProfileRepository profiles;private final CommunityPostRepository posts;
    private final CommunityCommentRepository comments;private final CommunityRelationRepository relations;
    private final CommunityImageRepository images;private final CommunityReportRepository reports;
    private final CommunityWorkoutPlanRepository plans;private final CommunityImportRepository imports;
    private final CommunityGroupPostRepository groupPosts;
    private final CommunityPostIdentityRepository postIdentities;
    private final CommunityCommentIdentityRepository commentIdentities;
    private final CommunityAnonymousAliasRepository aliases;
    private final FoodRecordRepository foodRows;private final ExerciseRecordRepository exerciseRows;
    private final MemberService members;private final GamificationService gamification;
    private final ExerciseRecordService exercises;
    private final ExerciseMasterService exerciseMasters;private final ObjectMapper json;
    private final CommunityImageSanitizer sanitizer;private final Clock clock;private final Set<Long> moderators;
    public CommunityService(CommunityProfileRepository profiles,CommunityPostRepository posts,
            CommunityCommentRepository comments,CommunityRelationRepository relations,CommunityImageRepository images,
            CommunityReportRepository reports,CommunityWorkoutPlanRepository plans,CommunityImportRepository imports,
            CommunityGroupPostRepository groupPosts,CommunityPostIdentityRepository postIdentities,
            CommunityCommentIdentityRepository commentIdentities,CommunityAnonymousAliasRepository aliases,
            FoodRecordRepository foodRows,ExerciseRecordRepository exerciseRows,MemberService members,
            GamificationService gamification,ExerciseRecordService exercises,
            ExerciseMasterService exerciseMasters,ObjectMapper json,CommunityImageSanitizer sanitizer,Clock clock,
            @Value("${app.community.moderator-member-ids:}")String moderatorIds){
        this.profiles=profiles;this.posts=posts;this.comments=comments;this.relations=relations;this.images=images;
        this.reports=reports;this.plans=plans;this.imports=imports;this.groupPosts=groupPosts;this.foodRows=foodRows;this.exerciseRows=exerciseRows;
        this.postIdentities=postIdentities;this.commentIdentities=commentIdentities;this.aliases=aliases;
        this.members=members;this.gamification=gamification;this.exercises=exercises;
        this.exerciseMasters=exerciseMasters;this.json=json;this.sanitizer=sanitizer;this.clock=clock;
        Set<Long> configured=new HashSet<>();
        if(moderatorIds!=null&&!moderatorIds.isBlank())for(String part:moderatorIds.split(",")){
            try{long id=Long.parseLong(part.strip());if(id<=0)throw new NumberFormatException();configured.add(id);}
            catch(NumberFormatException invalid){throw new IllegalArgumentException("커뮤니티 관리자 설정이 올바르지 않습니다.");}}
        moderators=Set.copyOf(configured);
    }
    @Transactional(readOnly=true) public Me me(Long memberId){var member=members.require(memberId);return new Me(profiles.findByMemberId(memberId).map(this::namedAuthor).orElse(null),moderators.contains(memberId),member.getName());}
    @Transactional public Me profile(Long memberId,ProfileRequest request){
        Member member=gamification.lockMember(memberId);String nickname=nickname(request.nickname()),key=nicknameKey(nickname);
        if(profiles.existsByNicknameKeyAndMemberIdNot(key,memberId))throw api(HttpStatus.CONFLICT,"이미 사용 중인 닉네임이에요.");
        var profile=ensureProfile(member);profile.rename(nickname,key);profiles.flush();return new Me(namedAuthor(profile),moderators.contains(memberId),member.getName());
    }
    @Transactional(readOnly=true) public Posts feed(Long memberId,String category,String view,Long beforeId,int size){
        members.require(memberId);String kind=choice(category==null?"ALL":category,Set.of("ALL","MEAL","EXERCISE","QUESTION"));
        String filter=choice(view==null?"ALL":view,Set.of("ALL","SAVED","MINE"));int limit=page(beforeId,size);
        var found=posts.feed(memberId,beforeId,kind,filter,PageRequest.of(0,limit+1));boolean more=found.size()>limit;
        var shown=found.subList(0,Math.min(limit,found.size()));
        return new Posts(postPage(memberId,shown),more,more?shown.get(shown.size()-1).getId():null);
    }
    @Transactional(readOnly=true) public Post detail(Long memberId,Long postId){members.require(memberId);return post(visiblePost(memberId,postId,false),memberId);}
    @Transactional public Post create(Long memberId,CreatePostRequest request,MultipartFile upload){
        Member member=gamification.lockMember(memberId);String key=key(request.clientRequestId());
        String category=choice(request.category(),Set.of("MEAL","EXERCISE","QUESTION"));String text=text(request.text(),2000,true);
        byte[] photo=sanitizer.sanitize(upload);
        String fingerprint=createFingerprint(request,photo);
        var replay=posts.findByAuthorMemberIdAndClientRequestId(memberId,key);
        if(replay.isPresent()){same(replay.get().getFingerprint(),fingerprint);if(!"ACTIVE".equals(replay.get().getStatus()))throw missing();return post(replay.get(),memberId);}
        if(posts.countByAuthorMemberIdAndCreatedAtGreaterThanEqual(memberId,dayStart())>=30)throw api(HttpStatus.TOO_MANY_REQUESTS,"오늘 작성할 수 있는 글 수를 초과했어요. 잠시 쉬었다 다시 이용해 주세요.");
        var snapshot=snapshots(memberId,request.recordType(),request.recordId(),request.recordIds(),request.shareNutrition(),request.shareDuration(),category);
        if(text.isBlank()&&snapshot.isEmpty()&&photo==null)throw api(HttpStatus.BAD_REQUEST,"글이나 사진, 공유할 기록을 선택해 주세요.");
        var saved=posts.saveAndFlush(new CommunityPost(ensureProfile(member),category,text,encode(snapshot),photo!=null,key,fingerprint,clock.instant()));
        postIdentities.saveAndFlush(new CommunityPostIdentity(saved.getId(),!Boolean.FALSE.equals(request.anonymous())));
        if(photo!=null)images.save(new CommunityImage(saved,photo));return post(saved,memberId);
    }
    @Transactional public Post edit(Long memberId,Long postId,EditPostRequest request,MultipartFile upload){
        gamification.lockMember(memberId);var post=ownPost(memberId,postId);if(!"ACTIVE".equals(post.getStatus()))throw missing();
        unchangedMode(request.anonymous(),anonymous(post));
        if(request.expectedUpdatedAt()!=null&&!request.expectedUpdatedAt().equals(post.getUpdatedAt()))throw api(HttpStatus.CONFLICT,"다른 곳에서 수정된 글이에요. 최신 내용을 확인하고 다시 수정해 주세요.");
        String value=text(request.text(),2000,true);
        String category=request.category()==null?post.getCategory():choice(request.category(),Set.of("MEAL","EXERCISE","QUESTION"));
        String recordAction=action(request.recordAction()),imageAction=action(request.imageAction());
        String snapshot=post.getRecordSnapshot();
        if("REPLACE".equals(recordAction)){
            var replacements=snapshots(memberId,request.recordType(),request.recordId(),request.recordIds(),request.shareNutrition(),request.shareDuration(),category);
            if(replacements.isEmpty())throw api(HttpStatus.BAD_REQUEST,"다시 공유할 기록을 선택해 주세요.");
            snapshot=encode(replacements);
        }else{
            if(request.recordType()!=null||request.recordId()!=null||request.recordIds()!=null||Boolean.TRUE.equals(request.shareNutrition())||Boolean.TRUE.equals(request.shareDuration()))throw api(HttpStatus.BAD_REQUEST,"공유 기록을 바꾸려면 기록 교체를 선택해 주세요.");
            if("REMOVE".equals(recordAction))snapshot=null;
        }
        validateCategory(category,decode(snapshot));
        if(!"REPLACE".equals(imageAction)&&upload!=null)throw api(HttpStatus.BAD_REQUEST,"사진을 바꾸려면 사진 교체를 선택해 주세요.");
        byte[] photo=null;
        if("REPLACE".equals(imageAction)){
            if(upload==null)throw api(HttpStatus.BAD_REQUEST,"새 사진을 선택해 주세요.");
            photo=sanitizer.sanitize(upload);
        }
        boolean hasImage="REPLACE".equals(imageAction)||"KEEP".equals(imageAction)&&post.isImageAvailable();
        if(value.isBlank()&&snapshot==null&&!hasImage)throw api(HttpStatus.BAD_REQUEST,"글이나 사진, 공유할 기록을 선택해 주세요.");
        // Everything, including owned record selection and image decoding, is checked before any mutation.
        if(!"KEEP".equals(imageAction)){
            var existing=images.findByPostId(postId);
            if("REMOVE".equals(imageAction))existing.ifPresent(images::delete);
            else if(existing.isPresent())existing.get().replace(photo);
            else images.save(new CommunityImage(post,photo));
        }
        post.edit(category,value,snapshot,hasImage,clock.instant());return post(post,memberId);
    }
    @Transactional public void delete(Long memberId,Long postId){gamification.lockMember(memberId);ownPost(memberId,postId).delete(clock.instant());}
    @Transactional(readOnly=true) public byte[] image(Long memberId,Long postId){members.require(memberId);visiblePost(memberId,postId,false);return images.findByPostId(postId).orElseThrow(CommunityService::missing).getBytes();}
    @Transactional public Post react(Long memberId,Long postId,String kind,ActiveRequest request){
        Member member=gamification.lockMember(memberId);var post=visiblePost(memberId,postId,true);
        var previous=relations.findByMemberIdAndKindAndTargetId(memberId,kind,postId);
        if(Boolean.TRUE.equals(request.active())&&previous.isEmpty())relations.saveAndFlush(new CommunityRelation(member,kind,postId));
        else if(Boolean.FALSE.equals(request.active())&&previous.isPresent()){relations.delete(previous.get());relations.flush();}
        return post(post,memberId);
    }
    @Transactional(readOnly=true) public Comments comments(Long memberId,Long postId,Long beforeId,int size){
        members.require(memberId);visiblePost(memberId,postId,false);int limit=page(beforeId,size);
        var found=comments.visible(memberId,postId,beforeId,PageRequest.of(0,limit+1));boolean more=found.size()>limit;
        var shown=found.subList(0,Math.min(limit,found.size()));return new Comments(shown.stream().map(value->comment(value,memberId)).toList(),more,more?shown.get(shown.size()-1).getId():null);
    }
    @Transactional public Comment comment(Long memberId,Long postId,CreateCommentRequest request){
        Member member=gamification.lockMember(memberId);String key=key(request.clientRequestId()),value=text(request.text(),1000,false);
        var post=visiblePost(memberId,postId,true);
        // Omitted mode retains the exact durable legacy hash for old-client retries.
        String fingerprint=fingerprint(request.anonymous()==null?List.of(postId,value):List.of(postId,value,request.anonymous()),null);
        var replay=comments.findByAuthorMemberIdAndClientRequestId(memberId,key);
        if(replay.isPresent()){same(replay.get().getFingerprint(),fingerprint);if(!"ACTIVE".equals(replay.get().getStatus()))throw missing();return comment(replay.get(),memberId);}
        if(comments.countByAuthorMemberIdAndCreatedAtGreaterThanEqual(memberId,dayStart())>=100)throw api(HttpStatus.TOO_MANY_REQUESTS,"오늘 작성할 수 있는 댓글 수를 초과했어요.");
        var author=ensureProfile(member);boolean anonymous=!Boolean.FALSE.equals(request.anonymous());
        if(anonymous)ensureAlias(post,author);
        var saved=comments.saveAndFlush(new CommunityComment(post,author,value,key,fingerprint,clock.instant()));
        commentIdentities.saveAndFlush(new CommunityCommentIdentity(saved.getId(),anonymous));
        return comment(saved,memberId);
    }
    @Transactional public Comment editComment(Long memberId,Long commentId,EditCommentRequest request){
        gamification.lockMember(memberId);var comment=ownComment(memberId,commentId);visiblePost(memberId,comment.getPost().getId(),true);
        if(!"ACTIVE".equals(comment.getStatus()))throw missing();unchangedMode(request.anonymous(),anonymous(comment));
        comment.edit(text(request.text(),1000,false));return comment(comment,memberId);
    }
    @Transactional public void deleteComment(Long memberId,Long commentId){gamification.lockMember(memberId);ownComment(memberId,commentId).delete();}
    @Transactional public Report report(Long memberId,ReportRequest request){
        Member member=gamification.lockMember(memberId);var post=visiblePost(memberId,request.postId(),true);
        CommunityComment comment=null;
        if(request.commentId()!=null){comment=comments.findById(request.commentId()).orElseThrow(CommunityService::missing);
            if(!comment.getPost().getId().equals(post.getId())||!"ACTIVE".equals(comment.getStatus())||blocked(memberId,comment.getAuthor())||hiddenComment(memberId,comment))throw missing();}
        if((comment==null?post.getAuthor():comment.getAuthor()).getMember().getId().equals(memberId))throw api(HttpStatus.BAD_REQUEST,"내가 작성한 내용은 신고할 수 없어요.");
        String target=comment==null?"P:"+post.getId():"C:"+comment.getId();
        var prior=reports.findByReporterMemberIdAndTargetKey(memberId,target);if(prior.isPresent())return report(prior.get(),memberId);
        if(reports.countByReporterMemberIdAndCreatedAtGreaterThanEqual(memberId,dayStart())>=20)throw api(HttpStatus.TOO_MANY_REQUESTS,"오늘 접수할 수 있는 신고 수를 초과했어요.");
        String reason=choice(request.reason(),Set.of("SPAM","HARASSMENT","MISINFORMATION","OTHER"));
        return report(reports.saveAndFlush(new CommunityReport(ensureProfile(member),post,comment,reason,text(request.detail(),500,true),clock.instant())),memberId);
    }
    @Transactional(readOnly=true) public Blocks blocks(Long memberId){members.require(memberId);return blocksResponse(memberId);}
    @Transactional public void hidePost(Long memberId,Long postId,ActiveRequest request){
        Member member=gamification.lockMember(memberId);
        var post=posts.lock(postId).orElseThrow(CommunityService::missing);
        if(!"ACTIVE".equals(post.getStatus())||blocked(memberId,post.getAuthor())||!anonymous(post))throw missing();
        if(post.getAuthor().getMember().getId().equals(memberId))throw api(HttpStatus.BAD_REQUEST,"내 글은 숨길 수 없어요.");
        setHidden(member,"HIDE_POST",postId,request.active());
    }
    @Transactional public void hideAnonymousComments(Long memberId,Long commentId,ActiveRequest request){
        Member member=gamification.lockMember(memberId);
        var comment=comments.findById(commentId).orElseThrow(CommunityService::missing);
        visiblePost(memberId,comment.getPost().getId(),true);
        if(!"ACTIVE".equals(comment.getStatus())||blocked(memberId,comment.getAuthor())||!anonymous(comment))throw missing();
        if(comment.getAuthor().getMember().getId().equals(memberId))throw api(HttpStatus.BAD_REQUEST,"내 댓글은 숨길 수 없어요.");
        var alias=aliases.findByPostIdAndAuthorId(comment.getPost().getId(),comment.getAuthor().getId()).orElseThrow(CommunityService::missing);
        setHidden(member,"HIDE_ANON",alias.getId(),request.active());
    }
    @Transactional(readOnly=true) public Hidden hidden(Long memberId){
        members.require(memberId);
        var entries=relations.findByMemberIdAndKindInOrderByIdDesc(memberId,List.of("BLOCK","HIDE_POST","HIDE_ANON")).stream().map(value->{
            if("BLOCK".equals(value.getKind()))return new HiddenEntry(value.getId(),"AUTHOR",null,"차단한 사용자");
            if("HIDE_POST".equals(value.getKind()))return new HiddenEntry(value.getId(),"POST",value.getTargetId(),"숨긴 익명 게시글");
            return aliases.findById(value.getTargetId()).map(alias->new HiddenEntry(value.getId(),"ANONYMOUS_COMMENTS",alias.getPost().getId(),"익명"+alias.getAnonymousNumber()+" 댓글"))
                    .orElseGet(()->new HiddenEntry(value.getId(),"ANONYMOUS_COMMENTS",null,"숨긴 익명 댓글"));
        }).toList();
        return new Hidden(entries);
    }
    @Transactional public void removeHidden(Long memberId,Long entryId){
        gamification.lockMember(memberId);var entry=relations.findByIdAndMemberId(entryId,memberId).orElseThrow(CommunityService::missing);
        if(!Set.of("BLOCK","HIDE_POST","HIDE_ANON").contains(entry.getKind()))throw missing();
        relations.delete(entry);relations.flush();
    }
    private void setHidden(Member member,String kind,Long targetId,Boolean active){
        var previous=relations.findByMemberIdAndKindAndTargetId(member.getId(),kind,targetId);
        if(Boolean.TRUE.equals(active)&&previous.isEmpty())relations.saveAndFlush(new CommunityRelation(member,kind,targetId));
        else if(Boolean.FALSE.equals(active)&&previous.isPresent()){relations.delete(previous.get());relations.flush();}
    }
    @Transactional public Blocks block(Long memberId,Long authorId,BlockRequest request){
        Member member=gamification.lockMember(memberId);var target=profiles.findById(authorId).orElseThrow(CommunityService::missing);
        if(!hasNamedPublication(target))throw missing();
        if(target.getMember().getId().equals(memberId))throw api(HttpStatus.BAD_REQUEST,"내 계정은 차단할 수 없어요.");
        var actor=ensureProfile(member);profiles.lockPair(actor.getId(),target.getId());
        var prior=relations.findByMemberIdAndKindAndTargetId(memberId,"BLOCK",authorId);
        if(Boolean.TRUE.equals(request.blocked())&&prior.isEmpty())relations.saveAndFlush(new CommunityRelation(member,"BLOCK",authorId));
        else if(Boolean.FALSE.equals(request.blocked())&&prior.isPresent()){relations.delete(prior.get());relations.flush();}
        if(Boolean.TRUE.equals(request.blocked())){
            relations.deleteByMemberIdAndKindAndTargetId(memberId,"FOLLOW",authorId);
            relations.deleteByMemberIdAndKindAndTargetId(target.getMember().getId(),"FOLLOW",actor.getId());
            relations.flush();
        }
        return blocksResponse(memberId);
    }
    @Transactional(readOnly=true) public Reports reports(Long memberId,Long beforeId,int size){
        requireModerator(memberId);int limit=page(beforeId,size);var found=reports.page(beforeId,PageRequest.of(0,limit+1));boolean more=found.size()>limit;
        var shown=found.subList(0,Math.min(limit,found.size()));return new Reports(shown.stream().map(value->report(value,memberId)).toList(),more,more?shown.get(shown.size()-1).getId():null);
    }
    @Transactional public Report resolve(Long memberId,Long reportId,ResolveRequest request){
        gamification.lockMember(memberId);requireModerator(memberId);var report=reports.lock(reportId).orElseThrow(CommunityService::missing);
        String action=choice(request.action(),Set.of("DISMISS","HIDE_POST","HIDE_COMMENT"));
        if("RESOLVED".equals(report.getStatus())){if(!action.equals(report.getResolutionAction()))throw api(HttpStatus.CONFLICT,"이미 다른 조치로 처리된 신고예요.");return report(report,memberId);}
        if(action.equals("HIDE_POST"))posts.lock(report.getPost().getId()).orElseThrow(CommunityService::missing).hide(clock.instant());
        if(action.equals("HIDE_COMMENT")){
            if(report.getComment()==null)throw api(HttpStatus.BAD_REQUEST,"댓글 신고에만 사용할 수 있어요.");
            var target=comments.lock(report.getComment().getId()).orElseThrow(CommunityService::missing);
            posts.lock(report.getPost().getId()).orElseThrow(CommunityService::missing);target.hide();
        }
        report.resolve(action,memberId,clock.instant());return report(report,memberId);
    }
    @Transactional(readOnly=true) public Plans plans(Long memberId,LocalDate date){members.require(memberId);if(date==null)throw api(HttpStatus.BAD_REQUEST,"계획 날짜가 필요해요.");return plansResponse(memberId,date,null);}
    @Transactional public Plans importPlan(Long memberId,Long postId,PlanImportRequest request){
        Member member=gamification.lockMember(memberId);requireToday(request.date());String key=key(request.clientRequestId());
        String fingerprint=fingerprint(List.of("PLAN",postId,request.date(),request.exerciseMasterId(),request.durationMinutes()),null);
        var replay=imports.findByMemberIdAndClientRequestId(memberId,key);
        if(replay.isPresent()){sameImport(replay.get(),fingerprint,"PLAN");if(plans.findByIdAndMemberId(replay.get().getResultId(),memberId).isEmpty())throw api(HttpStatus.CONFLICT,"이미 담은 계획을 확인할 수 없어요.");return plansResponse(memberId,request.date(),null);}
        var post=visiblePost(memberId,postId,true);var snapshot=decode(post.getRecordSnapshot());
        if(snapshot.stream().noneMatch(value->"EXERCISE".equals(value.kind())))throw api(HttpStatus.BAD_REQUEST,"운동 기록이 연결된 글에서만 계획을 담을 수 있어요.");
        var master=exerciseMasters.requireActive(request.exerciseMasterId());
        if(master.getInputType()!=ExerciseInputType.DURATION||request.durationMinutes()==null||request.durationMinutes()<1||request.durationMinutes()>180)throw api(HttpStatus.BAD_REQUEST,"분 단위 운동과 1~180분의 시간을 선택해 주세요.");
        if(plans.countByMemberIdAndDate(memberId,request.date())>=100)throw api(HttpStatus.CONFLICT,"오늘 담을 수 있는 운동 계획 수를 초과했어요.");
        var plan=plans.saveAndFlush(new CommunityWorkoutPlan(member,postId,request.date(),master.getId(),master.getName(),request.durationMinutes()));
        imports.saveAndFlush(new CommunityImport(member,key,fingerprint,"PLAN",plan.getId()));return plansResponse(memberId,request.date(),null);
    }
    @Transactional public Plans completePlan(Long memberId,Long planId,CompletePlanRequest request){
        gamification.lockMember(memberId);requireToday(request.date());var plan=plans.findByIdAndMemberId(planId,memberId).orElseThrow(CommunityService::missing);
        if(!plan.getDate().equals(request.date()))throw api(HttpStatus.CONFLICT,"오늘의 운동 계획만 완료할 수 있어요.");
        com.example.myserver.dto.record.RecordFeedbackResponse feedback=null;
        if(!plan.isCompleted()){
            var saved=exercises.createFromMaster(memberId,new ExerciseMasterRecordRequest(plan.getDate(),plan.getExerciseMasterId(),plan.getDurationMinutes()));
            feedback=saved.recordFeedback();plan.complete(saved.id(),saved.caloriesBurned());plans.flush();
        }
        return plansResponse(memberId,request.date(),feedback);
    }
    CommunityProfile ensureProfile(Member member){return profiles.findByMemberId(member.getId()).orElseGet(()->{String nickname="새싹"+UUID.randomUUID().toString().replace("-","").substring(0,16);return profiles.saveAndFlush(new CommunityProfile(member,nickname,nicknameKey(nickname)));});}
    private List<RecordSnapshot> snapshots(Long memberId,String type,Long recordId,List<Long> recordIds,
            Boolean shareNutrition,Boolean shareDuration,String category){
        if(recordId!=null&&recordIds!=null)throw api(HttpStatus.BAD_REQUEST,"공유 기록 선택 방식은 하나만 사용해 주세요.");
        if(type==null&&recordId==null&&recordIds==null){
            if(Boolean.TRUE.equals(shareNutrition)||Boolean.TRUE.equals(shareDuration))throw api(HttpStatus.BAD_REQUEST,"먼저 공유할 기록을 선택해 주세요.");
            return List.of();
        }
        if(type==null)throw api(HttpStatus.BAD_REQUEST,"공유할 기록을 확인해 주세요.");
        List<Long> ids=recordIds!=null?recordIds:recordId==null?List.of():List.of(recordId);
        if(ids.isEmpty()||ids.size()>10||ids.stream().anyMatch(id->id==null||id<=0)||new HashSet<>(ids).size()!=ids.size())throw api(HttpStatus.BAD_REQUEST,"서로 다른 운동 기록을 1~10개 선택해 주세요.");
        if("FOOD".equals(type)&&"MEAL".equals(category)){
            if(ids.size()!=1)throw api(HttpStatus.BAD_REQUEST,"식사 기록은 한 개만 공유할 수 있어요.");
            if(Boolean.TRUE.equals(shareDuration))throw api(HttpStatus.BAD_REQUEST,"식사에는 운동 시간을 공유할 수 없어요.");
            var row=foodRows.findByIdAndMemberId(ids.get(0),memberId).orElseThrow(CommunityService::missing);
            boolean share=Boolean.TRUE.equals(shareNutrition);
            return List.of(new RecordSnapshot("MEAL",row.getFoodName(),share?row.getAmount():null,share&&row.getAmountUnit()!=null?row.getAmountUnit().value():null,
                    share?row.getCalories():null,share?row.getCarbohydrate():null,share?row.getProtein():null,share?row.getFat():null,null,
                    row.getFoodMaster()==null?null:row.getFoodMaster().getId(),null,row.getFoodMaster()==null?"USER_INPUT":"DATABASE"));
        }
        if("EXERCISE".equals(type)&&"EXERCISE".equals(category)){
            if(Boolean.TRUE.equals(shareNutrition))throw api(HttpStatus.BAD_REQUEST,"운동에서는 식사 영양정보를 공유할 수 없어요.");
            List<RecordSnapshot> result=new ArrayList<>();
            for(Long id:ids){
                var row=exerciseRows.findByIdAndMemberId(id,memberId).orElseThrow(CommunityService::missing);
                result.add(new RecordSnapshot("EXERCISE",row.getExerciseName(),null,null,null,null,null,null,
                        Boolean.TRUE.equals(shareDuration)?row.getDuration():null,null,row.getExerciseMasterId(),null));
            }
            return List.copyOf(result);
        }
        throw api(HttpStatus.BAD_REQUEST,"선택한 기록과 글 분류가 맞지 않아요.");
    }
    private static void validateCategory(String category,List<RecordSnapshot> values){
        if(values.stream().anyMatch(value->!category.equals(value.kind())))throw api(HttpStatus.BAD_REQUEST,"분류를 바꾸려면 맞는 기록으로 교체하거나 첨부를 제거해 주세요.");
    }
    private CommunityPost visiblePost(Long memberId,Long postId,boolean lock){
        if(postId==null||postId<=0)throw missing();var post=(lock?posts.lock(postId):posts.findById(postId)).orElseThrow(CommunityService::missing);
        if(!"ACTIVE".equals(post.getStatus())||blocked(memberId,post.getAuthor())||relations.existsByMemberIdAndKindAndTargetId(memberId,"HIDE_POST",postId))throw missing();return post;
    }
    private CommunityPost ownPost(Long memberId,Long postId){var post=posts.lock(postId).orElseThrow(CommunityService::missing);if(!post.getAuthor().getMember().getId().equals(memberId))throw missing();return post;}
    private CommunityComment ownComment(Long memberId,Long commentId){var comment=comments.lock(commentId).orElseThrow(CommunityService::missing);if(!comment.getAuthor().getMember().getId().equals(memberId))throw missing();return comment;}
    boolean blocked(Long memberId,CommunityProfile author){
        if(author.getMember().getId().equals(memberId))return false;
        if(relations.existsByMemberIdAndKindAndTargetId(memberId,"BLOCK",author.getId()))return true;
        return profiles.findByMemberId(memberId).map(me->relations.existsByMemberIdAndKindAndTargetId(author.getMember().getId(),"BLOCK",me.getId())).orElse(false);
    }
    private Author namedAuthor(CommunityProfile value){return new Author(value.getId(),value.getMember().getName(),false);}
    boolean hasNamedPublication(CommunityProfile value){return posts.countNamedPublications(value.getId())>0||comments.countNamedPublications(value.getId())>0;}
    Author publicAuthor(CommunityProfile value){return hasNamedPublication(value)?namedAuthor(value):new Author(null,"익명",true);}
    Author groupOwner(CommunityProfile value){return hasNamedPublication(value)?namedAuthor(value):new Author(null,"익명 운영자",true);}
    private boolean anonymous(CommunityPost value){return postIdentities.findById(value.getId()).map(CommunityPostIdentity::isAnonymous).orElse(true);}
    private boolean anonymous(CommunityComment value){return commentIdentities.findById(value.getId()).map(CommunityCommentIdentity::isAnonymous).orElse(true);}
    private Author postAuthor(CommunityPost value){return anonymous(value)?new Author(null,"익명",true):namedAuthor(value.getAuthor());}
    private Author commentAuthor(CommunityComment value){
        if(!anonymous(value))return namedAuthor(value.getAuthor());
        String label=aliases.findByPostIdAndAuthorId(value.getPost().getId(),value.getAuthor().getId())
                .map(alias->"익명"+alias.getAnonymousNumber()).orElse("익명");
        return new Author(null,label,true);
    }
    private CommunityAnonymousAlias ensureAlias(CommunityPost post,CommunityProfile author){
        // Caller holds the post's pessimistic write lock; deleted/hidden aliases are never reused.
        return aliases.findByPostIdAndAuthorId(post.getId(),author.getId()).orElseGet(()->
                aliases.saveAndFlush(new CommunityAnonymousAlias(post,author,Math.addExact(aliases.maximumNumber(post.getId()),1))));
    }
    private boolean hiddenComment(Long memberId,CommunityComment comment){
        return anonymous(comment)&&aliases.findByPostIdAndAuthorId(comment.getPost().getId(),comment.getAuthor().getId())
                .map(alias->relations.existsByMemberIdAndKindAndTargetId(memberId,"HIDE_ANON",alias.getId())).orElse(false);
    }
    private static void unchangedMode(Boolean requested,boolean existing){
        if(requested!=null&&requested.booleanValue()!=existing)throw api(HttpStatus.CONFLICT,"작성 후에는 익명 여부를 바꿀 수 없어요.");
    }
    /** Rows are already authorized by feed/socialFeed; batch optional origin metadata for this page. */
    List<Post> postPage(Long memberId,List<CommunityPost> values){
        Map<Long,GroupSummary> origins=groupSummaries(memberId,values.stream().map(CommunityPost::getId).toList());
        return values.stream().map(value->post(value,memberId,origins.get(value.getId()))).toList();
    }
    private Map<Long,GroupSummary> groupSummaries(Long memberId,List<Long> postIds){
        Map<Long,GroupSummary> result=new HashMap<>();
        if(!postIds.isEmpty())for(var origin:groupPosts.findVisibleOrigins(memberId,postIds))
            result.put(origin.getPostId(),new GroupSummary(origin.getGroupId(),origin.getGroupName()));
        return result;
    }
    private Post post(CommunityPost value,Long memberId){
        return post(value,memberId,groupSummaries(memberId,List.of(value.getId())).get(value.getId()));
    }
    private Post post(CommunityPost value,Long memberId,GroupSummary group){
        List<RecordSnapshot> snapshots=decode(value.getRecordSnapshot());
        return new Post(value.getId(),value.getCategory(),value.getText(),value.getCreatedAt(),value.getUpdatedAt(),postAuthor(value),value.getAuthor().getMember().getId().equals(memberId),value.isImageAvailable(),snapshots.isEmpty()?null:snapshots.get(0),relations.countByKindAndTargetId("CHEER",value.getId()),comments.visibleCount(memberId,value.getId()),relations.existsByMemberIdAndKindAndTargetId(memberId,"CHEER",value.getId()),relations.existsByMemberIdAndKindAndTargetId(memberId,"SAVE",value.getId()),snapshots,group);
    }
    private Comment comment(CommunityComment value,Long memberId){return new Comment(value.getId(),value.getText(),value.getCreatedAt(),commentAuthor(value),value.getAuthor().getMember().getId().equals(memberId));}
    private Blocks blocksResponse(Long memberId){return new Blocks(relations.findByMemberIdAndKindOrderByIdDesc(memberId,"BLOCK").stream().map(value->profiles.findById(value.getTargetId()).filter(this::hasNamedPublication).map(this::namedAuthor).orElse(null)).filter(Objects::nonNull).toList());}
    private Report report(CommunityReport value,Long memberId){return new Report(value.getId(),value.getPost().getId(),value.getComment()==null?null:value.getComment().getId(),value.getReason(),value.getDetail(),value.getStatus(),value.getResolutionAction(),value.getCreatedAt(),publicAuthor(value.getReporter()),post(value.getPost(),memberId),value.getComment()==null?null:comment(value.getComment(),memberId));}
    private Plans plansResponse(Long memberId,LocalDate date,com.example.myserver.dto.record.RecordFeedbackResponse feedback){return new Plans(date,plans.findByMemberIdAndDateOrderByIdAsc(memberId,date).stream().map(value->new Plan(value.getId(),value.getDate(),value.getName(),value.getDurationMinutes(),value.getExerciseMasterId(),value.isCompleted(),value.getExerciseRecordId(),value.getCaloriesBurned())).toList(),feedback);}
    private void requireModerator(Long memberId){members.require(memberId);if(!moderators.contains(memberId))throw api(HttpStatus.FORBIDDEN,"신고를 검토할 권한이 없어요.");}
    private LocalDate today(){return LocalDate.ofInstant(clock.instant(),ZoneId.of("Asia/Seoul"));}
    private Instant dayStart(){return today().atStartOfDay(ZoneId.of("Asia/Seoul")).toInstant();}
    private void requireToday(LocalDate date){if(!today().equals(date))throw api(HttpStatus.CONFLICT,"오늘 날짜의 운동 계획만 담거나 완료할 수 있어요.");}
    private static int page(Long beforeId,int size){if(beforeId!=null&&beforeId<=0||size<1||size>50)throw api(HttpStatus.BAD_REQUEST,"페이지 범위가 올바르지 않아요.");return size;}
    private static String key(String value){try{if(value==null||!UUID.fromString(value).toString().equals(value))throw new IllegalArgumentException();return value;}catch(IllegalArgumentException invalid){throw api(HttpStatus.BAD_REQUEST,"요청 식별자가 올바르지 않아요.");}}
    private static String choice(String value,Set<String> allowed){if(value==null||!allowed.contains(value))throw api(HttpStatus.BAD_REQUEST,"선택 항목이 올바르지 않아요.");return value;}
    private static String text(String value,int max,boolean empty){String clean=Normalizer.normalize(value==null?"":value,Normalizer.Form.NFC).replaceAll("[\\p{Cc}&&[^\\n\\t]]|\\p{Cf}","").strip();if(clean.length()>max||!empty&&clean.isBlank())throw api(HttpStatus.BAD_REQUEST,"내용의 길이를 확인해 주세요.");return clean;}
    private static String nickname(String value){String clean=Normalizer.normalize(value==null?"":value,Normalizer.Form.NFKC).strip().replaceAll(" +"," ");String key=nicknameKey(clean);if(!clean.matches("[\\p{L}\\p{N}_ ]{2,24}")||key.contains("운영자")||key.contains("관리자")||key.contains("공식")||key.contains("morrow"))throw api(HttpStatus.BAD_REQUEST,"닉네임은 2~24자의 글자·숫자·밑줄로 입력해 주세요. 운영자를 사칭하는 이름은 사용할 수 없어요.");return clean;}
    private static String nicknameKey(String value){return Normalizer.normalize(value,Normalizer.Form.NFKC).replace(" ","").toLowerCase(Locale.ROOT);}
    private static String action(String value){return choice(value==null?"KEEP":value,Set.of("KEEP","REPLACE","REMOVE"));}
    private String encode(List<RecordSnapshot> value){
        if(value.isEmpty())return null;
        try{return json.writeValueAsString(value.size()==1?value.get(0):value);}
        catch(Exception impossible){throw new IllegalStateException("공개 기록을 저장하지 못했습니다.");}
    }
    private List<RecordSnapshot> decode(String value){
        if(value==null)return List.of();
        try{
            var root=json.readTree(value);
            if(root.isObject())return List.of(json.treeToValue(root,RecordSnapshot.class));
            if(!root.isArray()||root.isEmpty()||root.size()>10)throw new IllegalArgumentException();
            List<RecordSnapshot> result=new ArrayList<>();
            for(var node:root){if(!node.isObject())throw new IllegalArgumentException();result.add(json.treeToValue(node,RecordSnapshot.class));}
            return List.copyOf(result);
        }catch(Exception malformed){throw new IllegalStateException("공개 기록을 확인하지 못했습니다.");}
    }
    private String createFingerprint(CreatePostRequest value,byte[] bytes){
        // The original single-record JSON shape must retain its durable request fingerprints.
        Map<String,Object> identity=new LinkedHashMap<>();
        identity.put("clientRequestId",value.clientRequestId());identity.put("category",value.category());
        identity.put("text",value.text());identity.put("recordType",value.recordType());identity.put("recordId",value.recordId());
        identity.put("shareNutrition",value.shareNutrition());identity.put("shareDuration",value.shareDuration());
        if(value.recordIds()!=null)identity.put("recordIds",value.recordIds());
        if(value.anonymous()!=null)identity.put("anonymous",value.anonymous());
        return fingerprint(identity,bytes);
    }
    private String fingerprint(Object value,byte[] bytes){try{MessageDigest digest=MessageDigest.getInstance("SHA-256");digest.update(json.writeValueAsString(value).getBytes(StandardCharsets.UTF_8));if(bytes!=null)digest.update(bytes);return HexFormat.of().formatHex(digest.digest());}catch(Exception impossible){throw new IllegalStateException("요청을 확인하지 못했습니다.");}}
    private static void same(String expected,String actual){if(!Objects.equals(expected,actual))throw api(HttpStatus.CONFLICT,"같은 요청 식별자로 다른 내용을 저장할 수 없어요.");}
    private static void sameImport(CommunityImport receipt,String fingerprint,String kind){same(receipt.getFingerprint(),fingerprint);if(!kind.equals(receipt.getKind()))throw api(HttpStatus.CONFLICT,"다른 종류의 가져오기 요청이에요.");}
    private static ApiException api(HttpStatus status,String message){return new ApiException(status,message);}
    private static ApiException missing(){return api(HttpStatus.NOT_FOUND,"이 내용을 볼 수 없어요. 삭제됐거나 공개되지 않은 글일 수 있어요.");}
}
