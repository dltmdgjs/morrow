package com.example.myserver.service.community;

import com.example.myserver.domain.community.*;
import com.example.myserver.dto.community.CommunityDtos.*;
import com.example.myserver.dto.community.CommunitySocialDtos.*;
import com.example.myserver.exception.ApiException;
import com.example.myserver.repository.ExerciseRecordRepository;
import com.example.myserver.repository.community.*;
import com.example.myserver.service.GamificationService;
import com.example.myserver.service.MemberService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.text.Normalizer;
import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

/** No AI, private-health inference, implicit sharing or health writes in social discovery. */
@Service
public class CommunitySocialService {
    private static final ZoneId SEOUL=ZoneId.of("Asia/Seoul");
    private static final List<Topic> TOPICS=List.of(new Topic("MEAL","식사"),new Topic("CARDIO","유산소"),new Topic("STRENGTH","근력"),new Topic("FLEXIBILITY","스트레칭"),new Topic("RECOVERY","휴식"));
    private static final Set<String> TOPIC_CODES=Set.of("MEAL","CARDIO","STRENGTH","FLEXIBILITY","RECOVERY");
    private static final List<Template> TEMPLATES=List.of(
            new Template("ACTIVE_THREE_DAYS","이번 주 10분 운동 3일","하루 운동 시간을 합해 10분 이상인 날을 세어요. 같은 날 여러 운동을 해도 하루로 표시해요.","CARDIO",3,false),
            new Template("STRENGTH_TWO_DAYS","이번 주 근력 운동 2일","근력 유형으로 연결된 운동 기록을 하루 10분 이상 남겨요. 직접 입력해 유형이 없는 운동은 포함하지 않아요.","STRENGTH",2,true));
    private final MemberService members;private final GamificationService gamification;private final CommunityService community;
    private final CommunityTopicPreferenceRepository preferences;private final CommunityChallengeParticipationRepository participations;
    private final CommunityProfileRepository profiles;private final CommunityRelationRepository relations;private final CommunityPostRepository posts;
    private final CommunityGroupRepository groups;private final CommunityGroupMembershipRepository memberships;private final CommunityGroupPostRepository groupPosts;
    private final ExerciseRecordRepository exercises;private final Clock clock;
    public CommunitySocialService(MemberService members,GamificationService gamification,CommunityService community,
            CommunityTopicPreferenceRepository preferences,CommunityChallengeParticipationRepository participations,
            CommunityProfileRepository profiles,CommunityRelationRepository relations,CommunityPostRepository posts,
            CommunityGroupRepository groups,CommunityGroupMembershipRepository memberships,CommunityGroupPostRepository groupPosts,
            ExerciseRecordRepository exercises,Clock clock){
        this.members=members;this.gamification=gamification;this.community=community;this.preferences=preferences;
        this.participations=participations;this.profiles=profiles;this.relations=relations;this.posts=posts;
        this.groups=groups;this.memberships=memberships;this.groupPosts=groupPosts;this.exercises=exercises;this.clock=clock;
    }
    @Transactional(readOnly=true) public Topics topics(Long memberId){members.require(memberId);return topicsResponse(memberId);}
    @Transactional public Topics topics(Long memberId,TopicsRequest request){
        var member=gamification.lockMember(memberId);List<String> selected=validateTopics(request.topics());
        String encoded=String.join(",",selected);var previous=preferences.findByMemberId(memberId);
        if(previous.isPresent())previous.get().replace(encoded);else preferences.save(new CommunityTopicPreference(member,encoded));
        preferences.flush();return topicsResponse(memberId);
    }
    @Transactional(readOnly=true) public Posts discover(Long memberId,String topic,Long beforeId,int size){
        members.require(memberId);List<String> selected=topic==null?selectedTopics(memberId):List.of(topic(topic));
        Set<String> categories=new LinkedHashSet<>();
        for(String code:selected){if(code.equals("MEAL"))categories.add("MEAL");else if(code.equals("RECOVERY"))categories.add("QUESTION");else categories.add("EXERCISE");}
        // Public category is deliberately coarse; it is not a claim about health suitability.
        return feed(memberId,beforeId,size,false,selected.isEmpty(),new ArrayList<>(categories),selected,null);
    }
    @Transactional(readOnly=true) public Posts following(Long memberId,Long beforeId,int size){
        return following(memberId,"ALL",beforeId,size);
    }
    @Transactional(readOnly=true) public Posts following(Long memberId,String category,Long beforeId,int size){
        members.require(memberId);String kind=choice(category==null?"ALL":category,Set.of("ALL","MEAL","EXERCISE","QUESTION"));
        return feed(memberId,beforeId,size,true,kind.equals("ALL"),kind.equals("ALL")?List.of():List.of(kind),List.of(),null);
    }
    @Transactional(readOnly=true) public AuthorProfile author(Long memberId,Long authorId){members.require(memberId);return authorResponse(memberId,visibleAuthor(memberId,authorId));}
    @Transactional public AuthorProfile follow(Long memberId,Long authorId,ActiveRequest request){
        var member=gamification.lockMember(memberId);var target=visibleAuthor(memberId,authorId);
        if(target.getMember().getId().equals(memberId))throw bad("내 계정은 팔로우할 수 없어요.");
        var actor=community.ensureProfile(member);profiles.lockPair(actor.getId(),target.getId());
        // Recheck after pair locks; BLOCK and FOLLOW must not race each other.
        if(community.blocked(memberId,target))throw missing();
        var previous=relations.findByMemberIdAndKindAndTargetId(memberId,"FOLLOW",authorId);
        if(Boolean.TRUE.equals(request.active())&&previous.isEmpty()){
            if(relations.countByMemberIdAndKind(memberId,"FOLLOW")>=500)throw limit("팔로우는 최대 500명까지 할 수 있어요.");
            relations.saveAndFlush(new CommunityRelation(member,"FOLLOW",authorId));
        }else if(Boolean.FALSE.equals(request.active())&&previous.isPresent()){relations.delete(previous.get());relations.flush();}
        return authorResponse(memberId,target);
    }
    @Transactional(readOnly=true) public Challenges challenges(Long memberId){members.require(memberId);return challengesResponse(memberId);}
    @Transactional public Challenges participate(Long memberId,String code,ParticipationRequest request){
        var member=gamification.lockMember(memberId);Template template=template(code);LocalDate week=weekStart();
        if(!week.equals(request.weekStart()))throw conflict("주가 바뀌었어요. 이번 주 챌린지를 다시 확인해 주세요.");
        var previous=participations.findByMemberIdAndCodeAndWeekStart(memberId,template.code,week);
        if(previous.isPresent())previous.get().setActive(Boolean.TRUE.equals(request.active()));
        else if(Boolean.TRUE.equals(request.active()))participations.save(new CommunityChallengeParticipation(member,code,week,clock.instant()));
        participations.flush();return challengesResponse(memberId);
    }
    @Transactional(readOnly=true) public Groups groups(Long memberId,String view,String topic,Long beforeId,int size){
        members.require(memberId);page(beforeId,size);String mode=choice(view==null?"ALL":view,Set.of("ALL","MINE","RECOMMENDED"));
        List<String> selected=topic!=null?List.of(topic(topic)):mode.equals("RECOMMENDED")?selectedTopics(memberId):List.of();
        var found=groups.visible(memberId,beforeId,selected.isEmpty(),nonempty(selected),mode.equals("MINE"),PageRequest.of(0,size+1));
        boolean more=found.size()>size;var shown=found.subList(0,Math.min(size,found.size()));
        return new Groups(shown.stream().map(group->groupResponse(memberId,group)).toList(),more,more?shown.get(shown.size()-1).getId():null);
    }
    @Transactional public Group createGroup(Long memberId,CreateGroupRequest request){
        var member=gamification.lockMember(memberId);String key=key(request.clientRequestId());
        String name=name(request.name()),description=text(request.description(),300),topic=topic(request.topic());
        String fingerprint=fingerprint(List.of(name,description,topic));
        var previous=groups.findByOwnerMemberIdAndRequestId(memberId,key);
        if(previous.isPresent()){
            if(!previous.get().getFingerprint().equals(fingerprint))throw conflict("같은 요청 식별자로 다른 모임을 만들 수 없어요.");
            return groupResponse(memberId,previous.get());
        }
        if(groups.countByOwnerMemberIdAndClosedFalse(memberId)>=5)throw limit("직접 운영하는 모임은 최대 5개까지 만들 수 있어요.");
        if(memberships.countByMemberIdAndActiveTrueAndGroupClosedFalse(memberId)>=50)throw limit("참여 모임은 최대 50개까지예요.");
        var group=groups.saveAndFlush(new CommunityGroup(community.ensureProfile(member),name,description,topic,key,fingerprint,clock.instant()));
        memberships.saveAndFlush(new CommunityGroupMembership(group,member,clock.instant()));return groupResponse(memberId,group);
    }
    @Transactional(readOnly=true) public Group group(Long memberId,Long groupId){members.require(memberId);return groupResponse(memberId,visibleGroup(memberId,groupId,false));}
    @Transactional public Group editGroup(Long memberId,Long groupId,EditGroupRequest request){
        gamification.lockMember(memberId);var group=visibleGroup(memberId,groupId,true);requireOwner(memberId,group);requireOpen(group);
        group.edit(name(request.name()),text(request.description(),300),topic(request.topic()));return groupResponse(memberId,group);
    }
    @Transactional public Group membership(Long memberId,Long groupId,ActiveRequest request){
        var member=gamification.lockMember(memberId);var group=visibleGroup(memberId,groupId,true);
        boolean active=Boolean.TRUE.equals(request.active());
        if(active)requireOpen(group);
        if(!active&&group.getOwner().getMember().getId().equals(memberId)&&!group.isClosed())throw conflict("모임 운영자는 탈퇴 대신 모임 종료를 선택해 주세요.");
        var previous=memberships.findByGroupIdAndMemberId(groupId,memberId);
        if(active&&(previous.isEmpty()||!previous.get().isActive())&&memberships.countByMemberIdAndActiveTrueAndGroupClosedFalse(memberId)>=50)throw limit("참여 모임은 최대 50개까지예요.");
        if(previous.isPresent())previous.get().setActive(active);else if(active)memberships.save(new CommunityGroupMembership(group,member,clock.instant()));
        memberships.flush();return groupResponse(memberId,group);
    }
    @Transactional public Group closeGroup(Long memberId,Long groupId){
        gamification.lockMember(memberId);var group=visibleGroup(memberId,groupId,true);
        if(!group.getOwner().getMember().getId().equals(memberId)&&!community.me(memberId).canModerate())throw forbidden("모임을 종료할 권한이 없어요.");
        group.close();return groupResponse(memberId,group);
    }
    @Transactional(readOnly=true) public Posts groupPosts(Long memberId,Long groupId,Long beforeId,int size){
        members.require(memberId);visibleGroup(memberId,groupId,false);return feed(memberId,beforeId,size,false,true,List.of(),List.of(),groupId);
    }
    @Transactional public Post createGroupPost(Long memberId,Long groupId,CreatePostRequest request,MultipartFile image){
        gamification.lockMember(memberId);var group=visibleGroup(memberId,groupId,true);requireOpen(group);
        if(!memberships.existsByGroupIdAndMemberIdAndActiveTrue(groupId,memberId))throw forbidden("모임에 가입한 뒤 글을 작성해 주세요.");
        String key=key(request.clientRequestId());var previous=posts.findByAuthorMemberIdAndClientRequestId(memberId,key);
        if(previous.isPresent()){
            var scope=groupPosts.findByPostId(previous.get().getId());
            if(scope.isEmpty()||!scope.get().getGroup().getId().equals(groupId))throw conflict("다른 곳에 사용한 요청 식별자예요. 새 글로 다시 작성해 주세요.");
        }
        // Existing creator validates owned records, disclosure, image decoding, replay and daily caps.
        Post created=community.create(memberId,request,image);
        if(previous.isEmpty())groupPosts.saveAndFlush(new CommunityGroupPost(group,posts.getReferenceById(created.id())));
        return community.detail(memberId,created.id());
    }
    private Topics topicsResponse(Long memberId){return new Topics(TOPICS,selectedTopics(memberId));}
    private List<String> selectedTopics(Long memberId){
        return preferences.findByMemberId(memberId).map(value->value.getTopics().isBlank()?List.<String>of():Arrays.asList(value.getTopics().split(","))).orElse(List.of());
    }
    private static List<String> validateTopics(List<String> values){
        if(values==null||values.size()>3||new HashSet<>(values).size()!=values.size())throw bad("관심 주제는 중복 없이 최대 3개 선택해 주세요.");
        for(String value:values)topic(value);return TOPICS.stream().map(Topic::code).filter(values::contains).toList();
    }
    private Posts feed(Long memberId,Long beforeId,int size,boolean following,boolean allTopics,List<String> categories,List<String> topics,Long groupId){
        page(beforeId,size);var found=posts.socialFeed(memberId,beforeId,following,allTopics,nonempty(categories),nonempty(topics),groupId,PageRequest.of(0,size+1));
        boolean more=found.size()>size;var shown=found.subList(0,Math.min(size,found.size()));
        return new Posts(community.postPage(memberId,shown),more,more?shown.get(shown.size()-1).getId():null);
    }
    private AuthorProfile authorResponse(Long memberId,CommunityProfile author){
        boolean mine=author.getMember().getId().equals(memberId);
        return new AuthorProfile(mine?new Author(author.getId(),author.getMember().getName(),false):community.publicAuthor(author),mine,!mine&&relations.existsByMemberIdAndKindAndTargetId(memberId,"FOLLOW",author.getId()),!mine,
                posts.countNamedPublications(author.getId()),relations.countByKindAndTargetId("FOLLOW",author.getId()),relations.countByMemberIdAndKind(author.getMember().getId(),"FOLLOW"));
    }
    private CommunityProfile visibleAuthor(Long memberId,Long authorId){
        if(authorId==null||authorId<=0)throw missing();var author=profiles.findById(authorId).orElseThrow(CommunitySocialService::missing);
        if(community.blocked(memberId,author)||!author.getMember().getId().equals(memberId)&&!community.hasNamedPublication(author))throw missing();return author;
    }
    private CommunityGroup visibleGroup(Long memberId,Long id,boolean lock){
        if(id==null||id<=0)throw missing();var group=(lock?groups.lock(id):groups.findById(id)).orElseThrow(CommunitySocialService::missing);
        if(community.blocked(memberId,group.getOwner()))throw missing();return group;
    }
    private Group groupResponse(Long memberId,CommunityGroup group){return new Group(group.getId(),group.getName(),group.getDescription(),group.getTopic(),community.groupOwner(group.getOwner()),group.getOwner().getMember().getId().equals(memberId),memberships.existsByGroupIdAndMemberIdAndActiveTrue(group.getId(),memberId),group.isClosed(),memberships.countByGroupIdAndActiveTrue(group.getId()),group.getCreatedAt());}
    private Challenges challengesResponse(Long memberId){
        LocalDate start=weekStart(),end=start.plusDays(6),through=today();List<Challenge> result=new ArrayList<>();
        for(Template template:TEMPLATES){
            boolean joined=participations.findByMemberIdAndCodeAndWeekStart(memberId,template.code,start).map(CommunityChallengeParticipation::isActive).orElse(false);
            int days=joined?(int)exercises.aggregateCommunityChallengeDays(memberId,start,through,template.strengthOnly).stream().filter(value->value.getMinutes()!=null&&value.getMinutes()>=10).count():0;
            result.add(new Challenge(template.code,template.title,template.description,template.topic,template.target,10,joined,Math.min(days,template.target),participations.countByCodeAndWeekStartAndActiveTrue(template.code,start),joined&&days>=template.target,true));
        }
        return new Challenges(start,end,List.copyOf(result));
    }
    private LocalDate today(){return LocalDate.ofInstant(clock.instant(),SEOUL);}
    private LocalDate weekStart(){return today().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));}
    private static Template template(String code){return TEMPLATES.stream().filter(value->value.code.equals(code)).findFirst().orElseThrow(()->bad("존재하지 않는 챌린지예요."));}
    private record Template(String code,String title,String description,String topic,int target,boolean strengthOnly){}
    private static void requireOwner(Long memberId,CommunityGroup group){if(!group.getOwner().getMember().getId().equals(memberId))throw forbidden("모임 운영자만 변경할 수 있어요.");}
    private static void requireOpen(CommunityGroup group){if(group.isClosed())throw conflict("종료된 모임이에요. 이전 글만 볼 수 있어요.");}
    private static String topic(String code){return choice(code,TOPIC_CODES);}
    private static List<String> nonempty(List<String> values){return values.isEmpty()?List.of("__NONE__"):values;}
    private static String name(String value){String name=text(value,40);if(name.length()<2)throw bad("모임 이름은 2~40자로 입력해 주세요.");return name;}
    private static String text(String value,int maximum){String clean=Normalizer.normalize(value==null?"":value,Normalizer.Form.NFC).replaceAll("[\\p{Cc}&&[^\\n\\t]]|\\p{Cf}","").strip();if(clean.length()>maximum)throw bad("내용 길이를 확인해 주세요.");return clean;}
    private static String choice(String value,Set<String> choices){if(value==null||!choices.contains(value))throw bad("선택 항목이 올바르지 않아요.");return value;}
    private static String key(String value){try{if(value==null||!UUID.fromString(value).toString().equals(value))throw new IllegalArgumentException();return value;}catch(IllegalArgumentException invalid){throw bad("요청 식별자가 올바르지 않아요.");}}
    private static String fingerprint(List<String> values){try{var digest=MessageDigest.getInstance("SHA-256");for(String value:values){byte[] bytes=value.getBytes(StandardCharsets.UTF_8);digest.update(Integer.toString(bytes.length).getBytes(StandardCharsets.US_ASCII));digest.update((byte)':');digest.update(bytes);}return HexFormat.of().formatHex(digest.digest());}catch(Exception impossible){throw new IllegalStateException("요청을 확인하지 못했습니다.");}}
    private static void page(Long beforeId,int size){if(beforeId!=null&&beforeId<=0||size<1||size>50)throw bad("페이지 범위가 올바르지 않아요.");}
    private static ApiException bad(String message){return new ApiException(HttpStatus.BAD_REQUEST,message);}
    private static ApiException forbidden(String message){return new ApiException(HttpStatus.FORBIDDEN,message);}
    private static ApiException conflict(String message){return new ApiException(HttpStatus.CONFLICT,message);}
    private static ApiException limit(String message){return new ApiException(HttpStatus.TOO_MANY_REQUESTS,message);}
    private static ApiException missing(){return new ApiException(HttpStatus.NOT_FOUND,"이 내용을 볼 수 없어요.");}
}
