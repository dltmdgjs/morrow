package com.example.myserver.service.community;

import com.example.myserver.domain.community.CommunityProfile;
import com.example.myserver.domain.community.CommunityRelation;
import com.example.myserver.dto.community.CommunityDtos.*;
import com.example.myserver.dto.community.CommunitySocialDtos.AuthorProfile;
import com.example.myserver.exception.ApiException;
import com.example.myserver.repository.community.CommunityPostRepository;
import com.example.myserver.repository.community.CommunityProfileRepository;
import com.example.myserver.repository.community.CommunityRelationRepository;
import com.example.myserver.service.GamificationService;
import com.example.myserver.service.MemberService;
import java.util.Set;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Public author/follow discovery for the feed. Retired social features cannot read or write data. */
@Service
public class CommunitySocialService {
    private final MemberService members;
    private final GamificationService gamification;
    private final CommunityService community;
    private final CommunityProfileRepository profiles;
    private final CommunityRelationRepository relations;
    private final CommunityPostRepository posts;

    public CommunitySocialService(MemberService members,GamificationService gamification,CommunityService community,
            CommunityProfileRepository profiles,CommunityRelationRepository relations,CommunityPostRepository posts){
        this.members=members;this.gamification=gamification;this.community=community;
        this.profiles=profiles;this.relations=relations;this.posts=posts;
    }
    /** Keep an authenticated, explicit retirement response for installed older clients. */
    @Transactional(readOnly=true) public void retired(Long memberId){
        members.require(memberId);
        throw new ApiException(HttpStatus.GONE,"이 기능은 종료됐어요. 커뮤니티 피드를 이용해 주세요.");
    }
    @Transactional(readOnly=true) public Posts following(Long memberId,Long beforeId,int size){
        return following(memberId,"ALL",beforeId,size);
    }
    @Transactional(readOnly=true) public Posts following(Long memberId,String category,Long beforeId,int size){
        members.require(memberId);page(beforeId,size);
        String kind=choice(category==null?"ALL":category,Set.of("ALL","MEAL","EXERCISE","QUESTION"));
        var found=posts.followingFeed(memberId,beforeId,kind,PageRequest.of(0,size+1));
        boolean more=found.size()>size;var shown=found.subList(0,Math.min(size,found.size()));
        return new Posts(community.postPage(memberId,shown),more,more?shown.get(shown.size()-1).getId():null);
    }
    @Transactional(readOnly=true) public AuthorProfile author(Long memberId,Long authorId){
        members.require(memberId);return authorResponse(memberId,visibleAuthor(memberId,authorId));
    }
    @Transactional public AuthorProfile follow(Long memberId,Long authorId,ActiveRequest request){
        var member=gamification.lockMember(memberId);var target=visibleAuthor(memberId,authorId);
        if(target.getMember().getId().equals(memberId))throw bad("내 계정은 팔로우할 수 없어요.");
        var actor=community.ensureProfile(member);profiles.lockPair(actor.getId(),target.getId());
        if(community.blocked(memberId,target))throw missing();
        var previous=relations.findByMemberIdAndKindAndTargetId(memberId,"FOLLOW",authorId);
        if(Boolean.TRUE.equals(request.active())&&previous.isEmpty()){
            if(relations.countByMemberIdAndKind(memberId,"FOLLOW")>=500)
                throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,"팔로우는 최대 500명까지 할 수 있어요.");
            relations.saveAndFlush(new CommunityRelation(member,"FOLLOW",authorId));
        }else if(Boolean.FALSE.equals(request.active())&&previous.isPresent()){
            relations.delete(previous.get());relations.flush();
        }
        return authorResponse(memberId,target);
    }
    private AuthorProfile authorResponse(Long memberId,CommunityProfile author){
        boolean mine=author.getMember().getId().equals(memberId);
        return new AuthorProfile(mine?new Author(author.getId(),author.getMember().getName(),false):community.publicAuthor(author),mine,
                !mine&&relations.existsByMemberIdAndKindAndTargetId(memberId,"FOLLOW",author.getId()),!mine,
                posts.countNamedPublications(author.getId()),relations.countByKindAndTargetId("FOLLOW",author.getId()),
                relations.countByMemberIdAndKind(author.getMember().getId(),"FOLLOW"));
    }
    private CommunityProfile visibleAuthor(Long memberId,Long authorId){
        if(authorId==null||authorId<=0)throw missing();
        var author=profiles.findById(authorId).orElseThrow(CommunitySocialService::missing);
        if(community.blocked(memberId,author)||!author.getMember().getId().equals(memberId)&&!community.hasNamedPublication(author))throw missing();
        return author;
    }
    private static String choice(String value,Set<String> choices){
        if(value==null||!choices.contains(value))throw bad("선택 항목이 올바르지 않아요.");return value;
    }
    private static void page(Long beforeId,int size){
        if(beforeId!=null&&beforeId<=0||size<1||size>50)throw bad("페이지 범위가 올바르지 않아요.");
    }
    private static ApiException bad(String message){return new ApiException(HttpStatus.BAD_REQUEST,message);}
    private static ApiException missing(){return new ApiException(HttpStatus.NOT_FOUND,"이 내용을 볼 수 없어요.");}
}
