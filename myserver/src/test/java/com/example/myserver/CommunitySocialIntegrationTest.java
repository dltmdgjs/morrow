package com.example.myserver;

import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.example.myserver.domain.member.Member;
import com.example.myserver.repository.*;
import com.example.myserver.repository.community.*;
import com.example.myserver.service.community.CommunitySocialService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManagerFactory;
import java.time.Instant;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.mock.web.MockMultipartFile;

/** Synthetic H2 only. Feed/follow regressions and no-write retirement contracts; no primary database. */
@SpringBootTest @AutoConfigureMockMvc
class CommunitySocialIntegrationTest {
    @Autowired MockMvc mvc;@Autowired ObjectMapper json;@Autowired MemberRepository members;
    @Autowired CommunitySocialService social;@Autowired EntityManagerFactory entities;
    @Autowired CommunityProfileRepository profiles;@Autowired CommunityRelationRepository relations;
    @Autowired CommunityPostRepository posts;@Autowired CommunityCommentRepository comments;
    @Autowired CommunityImageRepository images;@Autowired ExerciseRecordRepository exercises;
    @Autowired FoodRecordRepository foods;@Autowired WeightRecordRepository weights;
    @Autowired CommunityWorkoutPlanRepository plans;@Autowired CommunityImportRepository imports;

    @Test void followIsIdempotentAndOnlyPublicAuthorIdentityAndOwnRelationshipAreReturned()throws Exception{
        Member a=member(),b=member();JsonNode post=createPost(a,"QUESTION","팔로우할 글");long author=post.path("author").path("id").asLong();
        for(int i=0;i<2;i++)write(b,"PUT","/authors/"+author+"/follow",Map.of("active",true),200);
        JsonNode profile=read(b,"/authors/"+author);assertThat(profile.path("following").asBoolean()).isTrue();assertThat(profile.path("followerCount").asLong()).isEqualTo(1);
        assertThat(profile.toString()).doesNotContain("memberId",a.getEmail(),b.getEmail(),"bodyWeight","exerciseRecordId");
        assertThat(ids(read(b,"/following").path("posts"))).containsExactly(post.path("id").asLong());
        write(b,"PUT","/authors/"+author+"/follow",Map.of("active",false),200);assertThat(read(b,"/following").path("posts")).isEmpty();
        write(a,"PUT","/authors/"+author+"/follow",Map.of("active",true),400);
    }
    @Test void blockingClearsBothFollowDirectionsAndUnblockingDoesNotRestoreThem()throws Exception{
        Member a=member(),b=member();long aid=createPost(a,"QUESTION","A").path("author").path("id").asLong();long bid=createPost(b,"QUESTION","B").path("author").path("id").asLong();
        write(a,"PUT","/authors/"+bid+"/follow",Map.of("active",true),200);write(b,"PUT","/authors/"+aid+"/follow",Map.of("active",true),200);
        write(a,"PUT","/blocks/"+bid,Map.of("blocked",true),200);
        assertThat(relations.existsByMemberIdAndKindAndTargetId(a.getId(),"FOLLOW",bid)).isFalse();assertThat(relations.existsByMemberIdAndKindAndTargetId(b.getId(),"FOLLOW",aid)).isFalse();
        write(a,"PUT","/authors/"+bid+"/follow",Map.of("active",true),404);write(b,"PUT","/authors/"+aid+"/follow",Map.of("active",true),404);
        mvc.perform(get(base(a)+"/authors/"+bid).with(asMember(a.getId()))).andExpect(status().isNotFound());
        write(a,"PUT","/blocks/"+bid,Map.of("blocked",false),200);assertThat(read(a,"/authors/"+bid).path("following").asBoolean()).isFalse();assertThat(read(a,"/following").path("posts")).isEmpty();
    }
    @Test void hiddenAndDeletedPostsNeverAppearInFollowFeed()throws Exception{
        Member a=member(),b=member();JsonNode first=createPost(a,"QUESTION","지울 글"),second=createPost(a,"QUESTION","남길 글");
        write(b,"PUT","/authors/"+first.path("author").path("id").asLong()+"/follow",Map.of("active",true),200);
        mvc.perform(delete(base(a)+"/posts/"+first.path("id").asLong()).with(asMember(a.getId()))).andExpect(status().isNoContent());
        assertThat(ids(read(b,"/following").path("posts"))).containsExactly(second.path("id").asLong());
    }
    @Test void followingCategoryIsOptionalAndSupportsEveryExistingPublicCategory()throws Exception{
        Member author=member(),reader=member();
        JsonNode meal=createPost(author,"MEAL","식사 공유"),exercise=createPost(author,"EXERCISE","운동 공유"),question=createPost(author,"QUESTION","질문 공유");
        write(reader,"PUT","/authors/"+meal.path("author").path("id").asLong()+"/follow",Map.of("active",true),200);
        assertThat(ids(read(reader,"/following").path("posts"))).containsExactly(question.path("id").asLong(),exercise.path("id").asLong(),meal.path("id").asLong());
        assertThat(read(reader,"/following?category=ALL")).isEqualTo(read(reader,"/following"));
        assertThat(ids(read(reader,"/following?category=MEAL").path("posts"))).containsExactly(meal.path("id").asLong());
        assertThat(ids(read(reader,"/following?category=EXERCISE").path("posts"))).containsExactly(exercise.path("id").asLong());
        assertThat(ids(read(reader,"/following?category=QUESTION").path("posts"))).containsExactly(question.path("id").asLong());
        assertThat(social.following(reader.getId(),null,20)).isEqualTo(social.following(reader.getId(),"ALL",null,20));
    }
    @Test void followingCategoryFilterPrecedesCursorAndKeepsBlockHiddenAndDeletionGuards()throws Exception{
        Member author=member(),blocked=member(),reader=member();
        JsonNode first=createPost(author,"MEAL","첫 식사");createPost(author,"QUESTION","사이 질문");
        JsonNode second=createPost(author,"MEAL","두 번째 식사");createPost(author,"EXERCISE","사이 운동");
        JsonNode hidden=createPost(author,"MEAL","숨길 식사"),deleted=createPost(author,"MEAL","삭제 식사"),blockedPost=createPost(blocked,"MEAL","차단할 식사");
        write(reader,"PUT","/authors/"+first.path("author").path("id").asLong()+"/follow",Map.of("active",true),200);
        write(reader,"PUT","/authors/"+blockedPost.path("author").path("id").asLong()+"/follow",Map.of("active",true),200);
        var hiddenRow=posts.findById(hidden.path("id").asLong()).orElseThrow();hiddenRow.hide(Instant.now());posts.saveAndFlush(hiddenRow);
        mvc.perform(delete(base(author)+"/posts/"+deleted.path("id").asLong()).with(asMember(author.getId()))).andExpect(status().isNoContent());
        write(reader,"PUT","/blocks/"+blockedPost.path("author").path("id").asLong(),Map.of("blocked",true),200);
        JsonNode page=read(reader,"/following?category=MEAL&size=1");
        assertThat(ids(page.path("posts"))).containsExactly(second.path("id").asLong());assertThat(page.path("hasMore").asBoolean()).isTrue();
        assertThat(page.path("nextBeforeId").asLong()).isEqualTo(second.path("id").asLong());
        JsonNode next=read(reader,"/following?category=MEAL&size=1&beforeId="+page.path("nextBeforeId").asLong());
        assertThat(ids(next.path("posts"))).containsExactly(first.path("id").asLong());assertThat(next.path("hasMore").asBoolean()).isFalse();assertThat(next.path("nextBeforeId").isNull()).isTrue();
        assertThat(read(reader,"/following?category=QUESTION").path("posts")).hasSize(1);
    }
    @Test void invalidFollowingFiltersDoNotChangeRelationshipsOrFeed()throws Exception{
        Member author=member(),reader=member();JsonNode post=createPost(author,"MEAL","기록 보존");long authorId=post.path("author").path("id").asLong();
        write(reader,"PUT","/authors/"+authorId+"/follow",Map.of("active",true),200);
        for(String query:List.of("category=BAD","category=meal","category=RECOVERY","category=MINE","size=0","size=51","beforeId=0"))
            mvc.perform(get(base(reader)+"/following?"+query).with(asMember(reader.getId()))).andExpect(status().isBadRequest());
        assertThat(read(reader,"/authors/"+authorId).path("following").asBoolean()).isTrue();
        assertThat(ids(read(reader,"/following").path("posts"))).containsExactly(post.path("id").asLong());
    }
    @Test void retainedFollowRoutesStillRequireAuthenticationAndMemberPathOwnership()throws Exception{
        Member owner=member(),other=member();
        for(String suffix:List.of("/following","/authors/1","/authors/1/follow")){
            HttpMethod method=suffix.endsWith("follow")?HttpMethod.PUT:HttpMethod.GET;
            mvc.perform(request(method,base(owner)+suffix).contentType(MediaType.APPLICATION_JSON).content("{\"active\":true}")).andExpect(status().isUnauthorized());
            mvc.perform(request(method,base(owner)+suffix).with(asMember(other.getId())).contentType(MediaType.APPLICATION_JSON).content("{\"active\":true}")).andExpect(status().isForbidden());
        }
    }
    @Test void everyOldSocialRouteReturnsGoneWithoutBindingLegacyInputOrWritingData()throws Exception{
        Member owner=member();createPost(owner,"QUESTION","보존할 일반 글");long[] before=counts();
        for(Route route:retiredRoutes()){
            String body=mvc.perform(request(HttpMethod.valueOf(route.method),base(owner)+route.path).with(asMember(owner.getId()))
                    .contentType(MediaType.APPLICATION_JSON).content("{not valid legacy json"))
                    .andExpect(status().isGone()).andReturn().getResponse().getContentAsString();
            assertThat(json.readTree(body).path("message").asText()).contains("종료","피드");
        }
        assertThat(counts()).containsExactly(before);
    }
    @Test void retiredRoutesDoNotBypassAuthenticationOrOtherMembersOwnership()throws Exception{
        Member owner=member(),other=member();
        for(Route route:retiredRoutes()){
            mvc.perform(request(HttpMethod.valueOf(route.method),base(owner)+route.path)).andExpect(status().isUnauthorized());
            mvc.perform(request(HttpMethod.valueOf(route.method),base(owner)+route.path).with(asMember(other.getId()))).andExpect(status().isForbidden());
        }
    }
    @Test void oldMultipartGroupPublicationIsGoneAndCannotStoreAnImageOrPost()throws Exception{
        Member owner=member();long[] before=counts();
        mvc.perform(multipart(base(owner)+"/groups/7/posts").file(new MockMultipartFile("image","old.jpg","image/jpeg",new byte[]{1,2,3}))
                .file(new MockMultipartFile("data","","application/json","{bad".getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .with(asMember(owner.getId()))).andExpect(status().isGone());
        assertThat(counts()).containsExactly(before);
    }
    @Test void retiredEntitiesAreNotManagedSoStartupCannotRecreateTheirTables(){
        assertThat(entities.getMetamodel().getEntities().stream().map(value->value.getJavaType().getSimpleName()).toList())
                .doesNotContain("CommunityGroup","CommunityGroupMembership","CommunityGroupPost","CommunityChallengeParticipation","CommunityTopicPreference");
    }
    @Test void feedKeepsNullGroupCompatibilityAcrossCreateReplayDetailReactionsAndEdit()throws Exception{
        Member author=member(),reader=member();Map<String,Object> body=postBody("QUESTION","일반 피드 호환");
        JsonNode created=write(author,"POST","/posts",body,201);long id=created.path("id").asLong();
        for(JsonNode value:List.of(created,write(author,"POST","/posts",body,201),read(reader,"/posts/"+id),
                write(reader,"PUT","/posts/"+id+"/bookmark",Map.of("active",true),200),
                write(reader,"PUT","/posts/"+id+"/cheer",Map.of("active",true),200),
                write(author,"PATCH","/posts/"+id,Map.of("text","수정 후에도 일반 글","recordAction","KEEP","imageAction","KEEP"),200))){
            assertThat(value.has("group")).isTrue();assertThat(value.path("group").isNull()).isTrue();
        }
        assertThat(ids(read(reader,"/posts?view=SAVED").path("posts"))).contains(id);
    }

    private long[] counts(){return new long[]{members.count(),profiles.count(),posts.count(),comments.count(),images.count(),relations.count(),
            exercises.count(),foods.count(),weights.count(),plans.count(),imports.count()};}
    private record Route(String method,String path){}
    private static List<Route> retiredRoutes(){return List.of(new Route("GET","/topics"),new Route("PUT","/topics"),
            new Route("GET","/discover?topic=BAD"),new Route("GET","/challenges"),new Route("PUT","/challenges/ACTIVE_THREE_DAYS/participation"),
            new Route("GET","/groups"),new Route("POST","/groups"),new Route("GET","/groups/7"),new Route("PATCH","/groups/7"),
            new Route("PUT","/groups/7/membership"),new Route("POST","/groups/7/close"),new Route("GET","/groups/7/posts"),new Route("POST","/groups/7/posts"),new Route("DELETE","/groups/7"));}
    private JsonNode createPost(Member owner,String category,String text)throws Exception{return write(owner,"POST","/posts",postBody(category,text),201);}
    private static Map<String,Object> postBody(String category,String text){return Map.of("clientRequestId",key(),"category",category,"text",text,"anonymous",false);}
    private static List<Long> ids(JsonNode values){List<Long> result=new ArrayList<>();values.forEach(value->result.add(value.path("id").asLong()));return result;}
    private Member member(){return members.saveAndFlush(new Member("feed-only-"+key()+"@example.invalid","encoded","가상 회원"));}
    private static String key(){return UUID.randomUUID().toString();}
    private static String base(Member member){return "/api/members/"+member.getId()+"/community";}
    private JsonNode read(Member member,String suffix)throws Exception{return json.readTree(mvc.perform(get(base(member)+suffix).with(asMember(member.getId()))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());}
    private JsonNode write(Member member,String method,String suffix,Object body,int expected)throws Exception{
        MockHttpServletRequestBuilder request=switch(method){case "PUT"->put(base(member)+suffix);case "PATCH"->patch(base(member)+suffix);default->post(base(member)+suffix);};
        String result=mvc.perform(request.with(asMember(member.getId())).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body))).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();return result.isBlank()?json.nullNode():json.readTree(result);
    }
}
