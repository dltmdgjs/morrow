package com.example.myserver;

import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.myserver.domain.community.*;
import com.example.myserver.domain.member.Member;
import com.example.myserver.dto.community.CommunityDtos.*;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.repository.community.*;
import com.example.myserver.service.community.CommunityService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** Synthetic H2 only: never reads a real account or calls a provider. */
@SpringBootTest @AutoConfigureMockMvc
class CommunityAnonymousIntegrationTest {
    @Autowired MockMvc mvc;@Autowired ObjectMapper json;@Autowired MemberRepository members;
    @Autowired CommunityService community;@Autowired CommunityPostRepository posts;
    @Autowired CommunityCommentRepository comments;@Autowired CommunityProfileRepository profiles;
    @Autowired CommunityPostIdentityRepository postIdentities;@Autowired CommunityCommentIdentityRepository commentIdentities;
    @Autowired CommunityAnonymousAliasRepository aliases;@Autowired CommunityRelationRepository relations;

    @Test void omittedOldClientModeIsAnonymousAndKeepsOriginalCreateAndCommentFingerprints()throws Exception{
        Member a=member("비공개 이름"),b=member("독자 이름");String requestId=key();
        Map<String,Object> body=Map.of("clientRequestId",requestId,"category","QUESTION","text","이전 앱 요청");
        JsonNode p=write(a,"POST","/posts",body,201);long postId=p.path("id").asLong();anonymous(p.path("author"),"익명");
        var oldShape=new LinkedHashMap<String,Object>();oldShape.put("clientRequestId",requestId);oldShape.put("category","QUESTION");oldShape.put("text","이전 앱 요청");
        oldShape.put("recordType",null);oldShape.put("recordId",null);oldShape.put("shareNutrition",null);oldShape.put("shareDuration",null);
        assertThat(posts.findById(postId).orElseThrow().getFingerprint()).isEqualTo(hash(oldShape));
        assertThat(write(a,"POST","/posts",body,201).path("id").asLong()).isEqualTo(postId);
        String ck=key();Map<String,Object> cb=Map.of("clientRequestId",ck,"text","이전 댓글");
        JsonNode c=write(b,"POST","/posts/"+postId+"/comments",cb,201);anonymous(c.path("author"),"익명1");
        assertThat(comments.findById(c.path("id").asLong()).orElseThrow().getFingerprint()).isEqualTo(hash(List.of(postId,"이전 댓글")));
        assertThat(write(b,"POST","/posts/"+postId+"/comments",cb,201).path("id")).isEqualTo(c.path("id"));
        assertThat(read(b,"/posts/"+postId).toString()).doesNotContain(a.getName(),a.getEmail(),"memberId");
    }

    @Test void existingRowsWithoutSidecarsAreAnonymousAndTheirDataIsNotRewritten()throws Exception{
        Member a=member("기존 사용자명"),b=member("독자");var profile=profiles.saveAndFlush(new CommunityProfile(a,"이전별명"+a.getId(),"legacy"+a.getId()));
        var p=posts.saveAndFlush(new CommunityPost(profile,"QUESTION","원본 본문",null,false,key(),"0".repeat(64),Instant.parse("2025-01-01T00:00:00Z")));
        var c=comments.saveAndFlush(new CommunityComment(p,profile,"원본 댓글",key(),"1".repeat(64),Instant.parse("2025-01-01T00:01:00Z")));
        aliases.saveAndFlush(new CommunityAnonymousAlias(p,profile,1));
        anonymous(read(b,"/posts/"+p.getId()).path("author"),"익명");
        anonymous(read(b,"/posts/"+p.getId()+"/comments").path("comments").get(0).path("author"),"익명1");
        assertThat(postIdentities.findById(p.getId())).isEmpty();assertThat(commentIdentities.findById(c.getId())).isEmpty();
        assertThat(posts.findById(p.getId()).orElseThrow().getText()).isEqualTo("원본 본문");
        assertThat(posts.findById(p.getId()).orElseThrow().getFingerprint()).isEqualTo("0".repeat(64));
        assertThat(profiles.findById(profile.getId()).orElseThrow().getNickname()).startsWith("이전별명");
        expect(b,"GET","/authors/"+profile.getId(),null,404);
        expect(b,"PUT","/authors/"+profile.getId()+"/follow",Map.of("active",true),404);
        expect(b,"PUT","/blocks/"+profile.getId(),Map.of("blocked",true),404);
    }

    @Test void explicitNamedUsesFullNonuniqueMemberNameWithoutRenamingUniqueLegacyProfile()throws Exception{
        String name="사용자명".repeat(15);Member a=member(name),b=member(name),reader=member("독자");
        JsonNode p=create(a,false),q=create(b,false);long aid=p.path("author").path("id").asLong();
        assertThat(p.path("author").path("nickname").asText()).isEqualTo(name);assertThat(q.path("author").path("nickname").asText()).isEqualTo(name);
        assertThat(p.path("author").path("anonymous").asBoolean()).isFalse();
        assertThat(profiles.findById(aid).orElseThrow().getNickname()).startsWith("새싹").hasSize(18);
        assertThat(read(a,"/me").path("username").asText()).isEqualTo(name);
        assertThat(read(reader,"/authors/"+aid).path("author").path("nickname").asText()).isEqualTo(name);
    }

    @Test void modesCannotChangeOnEditAndModeIsPartOfExplicitRequestIdempotency()throws Exception{
        Member a=member("사용자");String requestId=key();var body=Map.of("clientRequestId",requestId,"category","QUESTION","text","공개 글","anonymous",false);
        JsonNode p=write(a,"POST","/posts",body,201);long id=p.path("id").asLong();
        expect(a,"POST","/posts",Map.of("clientRequestId",requestId,"category","QUESTION","text","공개 글","anonymous",true),409);
        expect(a,"PATCH","/posts/"+id,Map.of("text","익명으로 변경 시도","anonymous",true),409);
        assertThat(write(a,"PATCH","/posts/"+id,Map.of("text","본문 수정"),200).path("author").path("anonymous").asBoolean()).isFalse();
        var c=comment(a,id,true);long cid=c.path("id").asLong();
        expect(a,"PATCH","/comments/"+cid,Map.of("text","변경 시도","anonymous",false),409);
        anonymous(write(a,"PATCH","/comments/"+cid,Map.of("text","내용 수정"),200).path("author"),"익명1");
        String ck=key();var cb=Map.of("clientRequestId",ck,"text","이름 댓글","anonymous",false);
        var named=write(a,"POST","/posts/"+id+"/comments",cb,201);
        expect(a,"POST","/posts/"+id+"/comments",Map.of("clientRequestId",ck,"text","이름 댓글","anonymous",true),409);
        assertThat(write(a,"POST","/posts/"+id+"/comments",cb,201).path("id")).isEqualTo(named.path("id"));
    }

    @Test void sameParticipantKeepsPerPostNumberAcrossDeletionOtherUsersAndPaging()throws Exception{
        Member owner=member("작성자"),a=member("첫 사용자"),b=member("둘째 사용자"),reader=member("독자");
        long pid=create(owner,true).path("id").asLong();var c1=comment(a,pid,true);var c2=comment(b,pid,true);var c3=comment(a,pid,true);
        anonymous(c1.path("author"),"익명1");anonymous(c2.path("author"),"익명2");anonymous(c3.path("author"),"익명1");
        expect(a,"DELETE","/comments/"+c1.path("id").asLong(),null,204);
        anonymous(comment(b,pid,true).path("author"),"익명2");
        JsonNode first=read(reader,"/posts/"+pid+"/comments?size=1");assertThat(first.path("hasMore").asBoolean()).isTrue();anonymous(first.path("comments").get(0).path("author"),"익명2");
        JsonNode next=read(reader,"/posts/"+pid+"/comments?size=1&beforeId="+first.path("nextBeforeId").asLong());anonymous(next.path("comments").get(0).path("author"),"익명1");
        long other=create(owner,true).path("id").asLong();anonymous(comment(b,other,true).path("author"),"익명1");
        assertThat(aliases.findByPostIdAndAuthorId(pid,profiles.findByMemberId(a.getId()).orElseThrow().getId()).orElseThrow().getAnonymousNumber()).isEqualTo(1);
    }

    @Test void concurrentDifferentMembersAllocateUniqueStableNumbersUnderPostLock()throws Exception{
        Member owner=member("작성자"),a=member("A"),b=member("B");long pid=create(owner,true).path("id").asLong();
        ExecutorService pool=Executors.newFixedThreadPool(2);CountDownLatch start=new CountDownLatch(1);
        try{
            Future<Comment> first=pool.submit(()->{start.await();return community.comment(a.getId(),pid,new CreateCommentRequest(key(),"동시 A",true));});
            Future<Comment> second=pool.submit(()->{start.await();return community.comment(b.getId(),pid,new CreateCommentRequest(key(),"동시 B",true));});start.countDown();
            Comment ca=first.get(20,TimeUnit.SECONDS),cb=second.get(20,TimeUnit.SECONDS);
            assertThat(Set.of(ca.author().nickname(),cb.author().nickname())).containsExactlyInAnyOrder("익명1","익명2");
            assertThat(ca.author().id()).isNull();assertThat(cb.author().id()).isNull();
            assertThat(community.comment(a.getId(),pid,new CreateCommentRequest(key(),"다음 A",true)).author().nickname()).isEqualTo(ca.author().nickname());
        }finally{pool.shutdownNow();}
    }

    @Test void followingFiltersAnonymousBeforePagingAndCountsOnlyNamedPublicPosts()throws Exception{
        Member a=member("공개 사용자"),reader=member("독자");JsonNode first=create(a,false);long aid=first.path("author").path("id").asLong();
        write(reader,"PUT","/authors/"+aid+"/follow",Map.of("active",true),200);long second=create(a,false).path("id").asLong();
        for(int i=0;i<3;i++)create(a,true);
        JsonNode page=read(reader,"/following?size=1");assertThat(page.path("posts")).hasSize(1);assertThat(page.path("posts").get(0).path("id").asLong()).isEqualTo(second);assertThat(page.path("hasMore").asBoolean()).isTrue();
        JsonNode next=read(reader,"/following?size=1&beforeId="+page.path("nextBeforeId").asLong());assertThat(next.path("posts").get(0).path("id")).isEqualTo(first.path("id"));assertThat(next.path("hasMore").asBoolean()).isFalse();
        assertThat(read(reader,"/authors/"+aid).path("postCount").asLong()).isEqualTo(2);
        expect(a,"DELETE","/posts/"+second,null,204);expect(a,"DELETE","/posts/"+first.path("id").asLong(),null,204);
        expect(reader,"GET","/authors/"+aid,null,404);assertThat(read(reader,"/following").path("posts")).isEmpty();
        assertThat(read(a,"/authors/"+aid).path("mine").asBoolean()).isTrue();
    }

    @Test void namedCommentOnlyAuthorHasPublicProfileButAnonymousCommentsDoNotOpenIt()throws Exception{
        Member owner=member("글쓴이"),a=member("댓글 공개 이름"),reader=member("독자");long pid=create(owner,true).path("id").asLong();
        var hidden=comment(a,pid,true);long aid=profiles.findByMemberId(a.getId()).orElseThrow().getId();expect(reader,"GET","/authors/"+aid,null,404);
        var named=comment(a,pid,false);assertThat(named.path("author").path("id").asLong()).isEqualTo(aid);
        JsonNode author=read(reader,"/authors/"+aid);assertThat(author.path("author").path("nickname").asText()).isEqualTo(a.getName());assertThat(author.path("postCount").asLong()).isZero();
        write(reader,"PUT","/authors/"+aid+"/follow",Map.of("active",true),200);assertThat(read(reader,"/following").path("posts")).isEmpty();
        expect(a,"DELETE","/comments/"+named.path("id").asLong(),null,204);expect(reader,"GET","/authors/"+aid,null,404);
        anonymous(read(reader,"/posts/"+pid+"/comments").path("comments").get(0).path("author"),"익명1");
    }

    @Test void anonymousPostHideIsLocalAndIdempotentAndHiddenHandlesAreOwnedAndRestricted()throws Exception{
        Member owner=member("작성자"),reader=member("독자"),other=member("다른 독자");long pid=create(owner,true).path("id").asLong();long second=create(owner,true).path("id").asLong();
        for(int i=0;i<2;i++)write(reader,"PUT","/posts/"+pid+"/hidden",Map.of("active",true),200);
        expect(reader,"GET","/posts/"+pid,null,404);assertThat(read(other,"/posts/"+pid).path("id").asLong()).isEqualTo(pid);
        assertThat(read(reader,"/posts/"+second).path("id").asLong()).isEqualTo(second);
        JsonNode hidden=read(reader,"/hidden");assertThat(hidden.path("entries")).hasSize(1);JsonNode entry=hidden.path("entries").get(0);assertThat(entry.path("kind").asText()).isEqualTo("POST");
        assertThat(hidden.toString()).doesNotContain("authorId","memberId",owner.getName());long handle=entry.path("id").asLong();
        expect(other,"DELETE","/hidden/"+handle,null,404);expect(reader,"DELETE","/hidden/"+handle,null,204);
        assertThat(read(reader,"/posts/"+pid).path("id").asLong()).isEqualTo(pid);
        expect(owner,"PUT","/posts/"+pid+"/hidden",Map.of("active",true),400);
        long named=create(owner,false).path("id").asLong();expect(reader,"PUT","/posts/"+named+"/hidden",Map.of("active",true),404);
        write(reader,"PUT","/posts/"+named+"/bookmark",Map.of("active",true),200);
        long save=relations.findByMemberIdAndKindAndTargetId(reader.getId(),"SAVE",named).orElseThrow().getId();expect(reader,"DELETE","/hidden/"+save,null,404);
        assertThat(relations.existsByMemberIdAndKindAndTargetId(reader.getId(),"SAVE",named)).isTrue();
    }

    @Test void anonymousParticipantHideAffectsOnlyAnonymousCommentsInOneThreadNotNamedOrOtherPosts()throws Exception{
        Member owner=member("작성자"),a=member("같은 사람"),reader=member("독자");long first=create(owner,true).path("id").asLong(),second=create(owner,true).path("id").asLong();
        JsonNode anonymous=comment(a,first,true);long ac=anonymous.path("id").asLong();comment(a,first,true);var named=comment(a,first,false);comment(a,second,true);
        for(int i=0;i<2;i++)write(reader,"PUT","/comments/"+ac+"/anonymous-hidden",Map.of("active",true),200);
        JsonNode visible=read(reader,"/posts/"+first+"/comments");assertThat(visible.path("comments")).hasSize(1);assertThat(visible.path("comments").get(0).path("id")).isEqualTo(named.path("id"));
        assertThat(read(reader,"/posts/"+first).path("commentCount").asLong()).isEqualTo(1);assertThat(read(reader,"/posts/"+second+"/comments").path("comments")).hasSize(1);
        assertThat(relations.countByMemberIdAndKind(reader.getId(),"BLOCK")).isZero();
        expect(reader,"POST","/reports",Map.of("postId",first,"commentId",ac,"reason","SPAM"),404);
        JsonNode entry=read(reader,"/hidden").path("entries").get(0);assertThat(entry.path("kind").asText()).isEqualTo("ANONYMOUS_COMMENTS");assertThat(entry.path("label").asText()).isEqualTo("익명1 댓글");
        expect(reader,"DELETE","/hidden/"+entry.path("id").asLong(),null,204);assertThat(read(reader,"/posts/"+first+"/comments").path("comments")).hasSize(3);
        expect(a,"PUT","/comments/"+ac+"/anonymous-hidden",Map.of("active",true),400);
        expect(reader,"PUT","/comments/"+named.path("id").asLong()+"/anonymous-hidden",Map.of("active",true),404);
    }

    @Test void legacyGlobalBlocksRemainEffectiveButManagementNeverRevealsAnonymousProfiles()throws Exception{
        Member a=member("숨겨야 할 실명"),reader=member("독자");JsonNode p=create(a,true);long profileId=profiles.findByMemberId(a.getId()).orElseThrow().getId();
        relations.saveAndFlush(new CommunityRelation(reader,"BLOCK",profileId));
        assertThat(read(reader,"/blocks").path("authors")).isEmpty();expect(reader,"GET","/posts/"+p.path("id").asLong(),null,404);
        JsonNode hidden=read(reader,"/hidden");JsonNode entry=hidden.path("entries").get(0);assertThat(entry.path("kind").asText()).isEqualTo("AUTHOR");
        assertThat(entry.path("postId").isNull()).isTrue();assertThat(hidden.toString()).doesNotContain(a.getName(),"authorId","nickname");
        expect(reader,"DELETE","/hidden/"+entry.path("id").asLong(),null,204);anonymous(read(reader,"/posts/"+p.path("id").asLong()).path("author"),"익명");
    }

    @Test void nestedReportsAndAnonymousGroupOwnersAreMaskedEvenWhenActorHasNamedPosts()throws Exception{
        Member a=member("공개 전환 이름"),reader=member("신고자 이름");JsonNode p=create(a,true);long pid=p.path("id").asLong();JsonNode c=comment(a,pid,true);
        create(a,false);JsonNode report=write(reader,"POST","/reports",Map.of("postId",pid,"commentId",c.path("id").asLong(),"reason","OTHER"),201);
        anonymous(report.path("post").path("author"),"익명");anonymous(report.path("comment").path("author"),"익명1");anonymous(report.path("reporter"),"익명");
        Member groupOwner=member("비공개 운영자");JsonNode group=write(groupOwner,"POST","/groups",Map.of("clientRequestId",key(),"name","익명 운영 모임","description","모임","topic","MEAL"),201);
        anonymous(group.path("owner"),"익명 운영자");assertThat(read(reader,"/groups/"+group.path("id").asLong()).toString()).doesNotContain(groupOwner.getName());
        create(groupOwner,false);JsonNode now=read(reader,"/groups/"+group.path("id").asLong());assertThat(now.path("owner").path("nickname").asText()).isEqualTo(groupOwner.getName());
    }

    @Test void newHideManagementEndpointsRequireAuthenticationAndPathOwnership()throws Exception{
        Member a=member("사용자"),b=member("타인");long postId=create(a,true).path("id").asLong();long commentId=comment(a,postId,true).path("id").asLong();
        for(String suffix:List.of("/hidden","/posts/"+postId+"/hidden","/comments/"+commentId+"/anonymous-hidden")){
            var request=suffix.equals("/hidden")?get(base(a)+suffix):put(base(a)+suffix).contentType(MediaType.APPLICATION_JSON).content("{\"active\":true}");
            mvc.perform(request).andExpect(status().isUnauthorized());
            var forged=suffix.equals("/hidden")?get(base(a)+suffix):put(base(a)+suffix).contentType(MediaType.APPLICATION_JSON).content("{\"active\":true}");
            mvc.perform(forged.with(asMember(b.getId()))).andExpect(status().isForbidden());
        }
    }

    private JsonNode create(Member owner,boolean anonymous)throws Exception{return write(owner,"POST","/posts",Map.of("clientRequestId",key(),"category","QUESTION","text","시험 글 "+key(),"anonymous",anonymous),201);}
    private JsonNode comment(Member owner,long postId,boolean anonymous)throws Exception{return write(owner,"POST","/posts/"+postId+"/comments",Map.of("clientRequestId",key(),"text","시험 댓글","anonymous",anonymous),201);}
    private static void anonymous(JsonNode author,String label){assertThat(author.path("id").isNull()).isTrue();assertThat(author.path("nickname").asText()).isEqualTo(label);assertThat(author.path("anonymous").asBoolean()).isTrue();}
    private String hash(Object value)throws Exception{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsString(value).getBytes(StandardCharsets.UTF_8)));}
    private Member member(String name){return members.saveAndFlush(new Member("anon-"+key()+"@example.invalid","encoded",name));}
    private static String key(){return UUID.randomUUID().toString();}
    private static String base(Member member){return "/api/members/"+member.getId()+"/community";}
    private JsonNode read(Member member,String suffix)throws Exception{return write(member,"GET",suffix,null,200);}
    private void expect(Member member,String method,String suffix,Object body,int status)throws Exception{write(member,method,suffix,body,status);}
    private JsonNode write(Member member,String method,String suffix,Object body,int expected)throws Exception{
        MockHttpServletRequestBuilder request=switch(method){case "GET"->get(base(member)+suffix);case "PUT"->put(base(member)+suffix);case "PATCH"->patch(base(member)+suffix);case "DELETE"->delete(base(member)+suffix);default->post(base(member)+suffix);};
        if(body!=null)request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body));
        String result=mvc.perform(request.with(asMember(member.getId()))).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();return result.isBlank()?json.nullNode():json.readTree(result);
    }
}
