package com.example.myserver;

import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.example.myserver.domain.exercise.*;
import com.example.myserver.domain.member.Member;
import com.example.myserver.dto.community.CommunityDtos;
import com.example.myserver.dto.community.CommunitySocialDtos;
import com.example.myserver.repository.*;
import com.example.myserver.repository.community.*;
import com.example.myserver.service.community.CommunitySocialService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.mock.web.MockMultipartFile;

/** All accounts/data are synthetic H2 rows. No provider, actual user, or primary database. */
@SpringBootTest @AutoConfigureMockMvc
class CommunitySocialIntegrationTest {
    @Autowired MockMvc mvc;@Autowired ObjectMapper json;@Autowired MemberRepository members;
    @Autowired CommunitySocialService social;@Autowired Clock clock;
    @Autowired CommunityProfileRepository profiles;@Autowired CommunityRelationRepository relations;
    @Autowired ExerciseRecordRepository exercises;@Autowired ExerciseMasterRepository masters;
    @Autowired CommunityGroupRepository groups;@Autowired CommunityGroupMembershipRepository memberships;
    @Autowired CommunityPostRepository posts;@Autowired CommunityGroupPostRepository groupPosts;
    @Autowired FoodRecordRepository foods;
    @AfterEach void restoreClock(){ReflectionTestUtils.setField(social,"clock",clock);}

    @Test void topicsAreExplicitAccountScopedAndReadsNeverCreateAProfile()throws Exception{
        Member a=member(),b=member();long prior=profiles.count();
        JsonNode initial=read(a,"/topics");assertThat(initial.path("availableTopics")).hasSize(5);assertThat(initial.path("selectedTopics")).isEmpty();
        write(a,"PUT","/topics",Map.of("topics",List.of("STRENGTH","MEAL")),200);
        assertThat(read(a,"/topics").path("selectedTopics").toString()).isEqualTo("[\"MEAL\",\"STRENGTH\"]");
        assertThat(read(b,"/topics").path("selectedTopics")).isEmpty();assertThat(profiles.count()).isEqualTo(prior);
        write(a,"PUT","/topics",Map.of("topics",List.of()),200);assertThat(read(a,"/topics").path("selectedTopics")).isEmpty();
    }
    @Test void invalidDuplicateAndTooManyTopicsAreRejectedWithoutOverwritingSelection()throws Exception{
        Member a=member();write(a,"PUT","/topics",Map.of("topics",List.of("MEAL")),200);
        for(List<String> value:List.of(List.of("MEAL","MEAL"),List.of("UNKNOWN"),List.of("MEAL","CARDIO","STRENGTH","RECOVERY")))
            write(a,"PUT","/topics",Map.of("topics",value),400);
        assertThat(read(a,"/topics").path("selectedTopics").toString()).isEqualTo("[\"MEAL\"]");
    }
    @Test void newEndpointsRequireAuthenticationAndMemberPathOwnership()throws Exception{
        Member a=member(),b=member();
        for(String path:List.of("/topics","/discover","/following","/groups","/challenges")){
            mvc.perform(get(base(a)+path)).andExpect(status().isUnauthorized());
            mvc.perform(get(base(a)+path).with(asMember(b.getId()))).andExpect(status().isForbidden());
        }
    }
    @Test void discoverUsesExplicitTopicsAndStableFilteredCursors()throws Exception{
        Member author=member(),reader=member();List<Long> meals=new ArrayList<>();
        meals.add(createPost(author,"MEAL","식사 하나").path("id").asLong());createPost(author,"EXERCISE","운동 하나");
        meals.add(createPost(author,"MEAL","식사 둘").path("id").asLong());createPost(author,"QUESTION","질문 하나");
        write(reader,"PUT","/topics",Map.of("topics",List.of("MEAL")),200);
        JsonNode first=read(reader,"/discover?size=1");assertThat(first.path("posts")).hasSize(1);assertThat(first.path("posts").get(0).path("id").asLong()).isEqualTo(meals.get(1));assertThat(first.path("hasMore").asBoolean()).isTrue();
        JsonNode next=read(reader,"/discover?size=1&beforeId="+first.path("nextBeforeId").asLong());
        assertThat(next.path("posts").get(0).path("id").asLong()).isEqualTo(meals.get(0));
        write(reader,"PUT","/topics",Map.of("topics",List.of()),200);
        assertThat(ids(read(reader,"/discover").path("posts"))).containsAll(meals);
    }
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
    @Test void invalidFollowingCategoryIsRejectedWithoutChangingFollowOrTopicSettings()throws Exception{
        Member author=member(),reader=member();JsonNode post=createPost(author,"MEAL","관심 기록 보존");long authorId=post.path("author").path("id").asLong();
        write(reader,"PUT","/authors/"+authorId+"/follow",Map.of("active",true),200);write(reader,"PUT","/topics",Map.of("topics",List.of("MEAL")),200);
        for(String category:List.of("BAD","meal","RECOVERY","MINE"))mvc.perform(get(base(reader)+"/following?category="+category).with(asMember(reader.getId()))).andExpect(status().isBadRequest());
        assertThat(read(reader,"/authors/"+authorId).path("following").asBoolean()).isTrue();assertThat(read(reader,"/topics").path("selectedTopics").toString()).isEqualTo("[\"MEAL\"]");
        assertThat(ids(read(reader,"/following").path("posts"))).containsExactly(post.path("id").asLong());
    }
    @Test void weeklyChallengesCountDistinctDaysOnlyThroughTodayAndNeverWriteHealthData()throws Exception{
        fixed("2026-10-21T03:00:00Z");Member a=member(),b=member();LocalDate monday=LocalDate.of(2026,10,19);
        addExercise(a,monday,6,null);addExercise(a,monday,4,null);addExercise(a,monday.plusDays(1),12,null);addExercise(a,monday.plusDays(2),9,null);
        addExercise(a,monday.plusDays(3),60,null);addExercise(a,monday.minusDays(1),60,null);addExercise(b,monday.plusDays(2),60,null);
        long count=exercises.count(),foodCount=foods.count();JsonNode before=read(a,"/challenges");
        assertThat(challenge(before,"ACTIVE_THREE_DAYS").path("completedDays").asInt()).isZero();
        JsonNode joined=write(a,"PUT","/challenges/ACTIVE_THREE_DAYS/participation",Map.of("active",true,"weekStart",monday.toString()),200);
        assertThat(joined.path("weekStart").asText()).isEqualTo(monday.toString());assertThat(joined.path("weekEnd").asText()).isEqualTo("2026-10-25");
        assertThat(challenge(joined,"ACTIVE_THREE_DAYS").path("completedDays").asInt()).isEqualTo(2);
        assertThat(challenge(joined,"ACTIVE_THREE_DAYS").path("completed").asBoolean()).isFalse();assertThat(exercises.count()).isEqualTo(count);assertThat(foods.count()).isEqualTo(foodCount);
        assertThat(joined.toString()).doesNotContain("exerciseName","caloriesBurned","memberId","bodyWeight","recordId");
    }
    @Test void strengthChallengeUsesStoredTypeNotGuessesFromManualNames()throws Exception{
        fixed("2026-10-21T03:00:00Z");Member a=member();LocalDate monday=LocalDate.of(2026,10,19);ExerciseMaster strength=master(a,ExerciseCategory.STRENGTH);
        addExercise(a,monday,6,strength);addExercise(a,monday,4,strength);addExercise(a,monday.plusDays(1),30,null);
        var joined=write(a,"PUT","/challenges/STRENGTH_TWO_DAYS/participation",Map.of("active",true,"weekStart",monday.toString()),200);
        assertThat(challenge(joined,"STRENGTH_TWO_DAYS").path("completedDays").asInt()).isEqualTo(1);
        addExercise(a,monday.plusDays(2),10,strength);assertThat(challenge(read(a,"/challenges"),"STRENGTH_TWO_DAYS").path("completed").asBoolean()).isTrue();
    }
    @Test void editingAndDeletingRecordsUpdatesChallengeProgressWithoutDuplicatedCompletionAwards()throws Exception{
        fixed("2026-10-21T03:00:00Z");Member a=member();LocalDate monday=LocalDate.of(2026,10,19);
        var row=addExercise(a,monday,10,null);write(a,"PUT","/challenges/ACTIVE_THREE_DAYS/participation",Map.of("active",true,"weekStart",monday.toString()),200);
        assertThat(challenge(read(a,"/challenges"),"ACTIVE_THREE_DAYS").path("completedDays").asInt()).isEqualTo(1);
        row.update(monday,"수정 운동",5,10);exercises.saveAndFlush(row);assertThat(challenge(read(a,"/challenges"),"ACTIVE_THREE_DAYS").path("completedDays").asInt()).isZero();
        exercises.delete(row);exercises.flush();assertThat(challenge(read(a,"/challenges"),"ACTIVE_THREE_DAYS").path("completedDays").asInt()).isZero();
    }
    @Test void challengeMembershipIsIdempotentAndLeavingDoesNotDeleteExerciseHistory()throws Exception{
        fixed("2026-10-21T03:00:00Z");Member a=member();LocalDate monday=LocalDate.of(2026,10,19);var row=addExercise(a,monday,15,null);
        for(int i=0;i<2;i++)write(a,"PUT","/challenges/ACTIVE_THREE_DAYS/participation",Map.of("active",true,"weekStart",monday.toString()),200);
        assertThat(challenge(read(a,"/challenges"),"ACTIVE_THREE_DAYS").path("participantCount").asLong()).isGreaterThanOrEqualTo(1);
        var left=write(a,"PUT","/challenges/ACTIVE_THREE_DAYS/participation",Map.of("active",false,"weekStart",monday.toString()),200);
        assertThat(challenge(left,"ACTIVE_THREE_DAYS").path("joined").asBoolean()).isFalse();assertThat(exercises.findById(row.getId())).isPresent();
    }
    @Test void seoulMondayBoundaryResetsWeekAndRejectsStaleParticipationRequests()throws Exception{
        fixed("2026-10-25T14:59:59Z");Member a=member();assertThat(read(a,"/challenges").path("weekStart").asText()).isEqualTo("2026-10-19");
        write(a,"PUT","/challenges/ACTIVE_THREE_DAYS/participation",Map.of("active",true,"weekStart","2026-10-19"),200);
        fixed("2026-10-25T15:00:00Z");var current=read(a,"/challenges");assertThat(current.path("weekStart").asText()).isEqualTo("2026-10-26");assertThat(challenge(current,"ACTIVE_THREE_DAYS").path("joined").asBoolean()).isFalse();
        write(a,"PUT","/challenges/ACTIVE_THREE_DAYS/participation",Map.of("active",true,"weekStart","2026-10-19"),409);
        write(a,"PUT","/challenges/UNKNOWN/participation",Map.of("active",true,"weekStart","2026-10-26"),400);
    }
    @Test void groupCreationIsIdempotentAndOwnerIsJoinedWithoutPublishingRecords()throws Exception{
        Member a=member();long health=exercises.count(),food=foods.count();String key=key();Map<String,Object> request=groupBody(key,"근력 모임","STRENGTH");
        JsonNode first=write(a,"POST","/groups",request,201),again=write(a,"POST","/groups",request,201);
        assertThat(again.path("id")).isEqualTo(first.path("id"));assertThat(first.path("mine").asBoolean()).isTrue();assertThat(first.path("joined").asBoolean()).isTrue();assertThat(first.path("memberCount").asLong()).isEqualTo(1);
        write(a,"POST","/groups",groupBody(key,"다른 모임","MEAL"),409);
        assertThat(exercises.count()).isEqualTo(health);assertThat(foods.count()).isEqualTo(food);
    }
    @Test void groupMembershipIsIdempotentAndOnlyJoinedMembersCanPost()throws Exception{
        Member a=member(),b=member();long id=createGroup(a,"식사 모임","MEAL");Map<String,Object> body=postBody("MEAL","함께 먹는 점심");
        write(b,"POST","/groups/"+id+"/posts",body,403);
        for(int i=0;i<2;i++)write(b,"PUT","/groups/"+id+"/membership",Map.of("active",true),200);
        assertThat(read(b,"/groups/"+id).path("memberCount").asLong()).isEqualTo(2);
        var post=write(b,"POST","/groups/"+id+"/posts",body,201);
        assertThat(write(b,"POST","/groups/"+id+"/posts",body,201).path("id")).isEqualTo(post.path("id"));
        assertThat(ids(read(a,"/groups/"+id+"/posts").path("posts"))).containsExactly(post.path("id").asLong());
        // Public groups are public in both scoped and global feeds; no claim of private visibility.
        assertThat(ids(read(a,"/posts").path("posts"))).contains(post.path("id").asLong());
        write(b,"PUT","/groups/"+id+"/membership",Map.of("active",false),200);write(b,"POST","/groups/"+id+"/posts",postBody("QUESTION","탈퇴 뒤 새 글"),403);
        assertThat(read(a,"/groups/"+id).path("memberCount").asLong()).isEqualTo(1);
    }
    @Test void aPostRequestCannotBeReassignedAcrossGroupsOrFromRegularFeed()throws Exception{
        Member a=member();long one=createGroup(a,"모임 하나","MEAL"),two=createGroup(a,"모임 둘","MEAL");Map<String,Object> body=postBody("QUESTION","한 번만 작성");
        var saved=write(a,"POST","/groups/"+one+"/posts",body,201);write(a,"POST","/groups/"+two+"/posts",body,409);
        Map<String,Object> normal=postBody("QUESTION","일반 글");write(a,"POST","/posts",normal,201);write(a,"POST","/groups/"+one+"/posts",normal,409);
        assertThat(groupPosts.findByPostId(saved.path("id").asLong()).orElseThrow().getGroup().getId()).isEqualTo(one);
        assertThat(read(a,"/groups/"+two+"/posts").path("posts")).isEmpty();
    }
    @Test void groupOwnerMustCloseInsteadOfLeavingAndClosedGroupCannotJoinOrPublish()throws Exception{
        Member a=member(),b=member();long id=createGroup(a,"마무리할 모임","CARDIO");
        write(a,"PUT","/groups/"+id+"/membership",Map.of("active",false),409);
        write(b,"POST","/groups/"+id+"/close",Map.of(),403);write(a,"POST","/groups/"+id+"/close",Map.of(),200);
        assertThat(write(a,"POST","/groups/"+id+"/close",Map.of(),200).path("closed").asBoolean()).isTrue();
        write(b,"PUT","/groups/"+id+"/membership",Map.of("active",true),409);write(a,"POST","/groups/"+id+"/posts",postBody("QUESTION","종료 뒤 글"),409);
        assertThat(ids(read(a,"/groups").path("groups"))).doesNotContain(id);
        assertThat(read(a,"/groups/"+id+"/posts").path("posts")).isEmpty();
    }
    @Test void onlyOwnerCanEditGroupAndInvalidEditsPreserveOriginal()throws Exception{
        Member a=member(),b=member();long id=createGroup(a,"원래 모임","CARDIO");
        write(b,"PATCH","/groups/"+id,Map.of("name","탈취 모임","description","","topic","MEAL"),403);
        write(a,"PATCH","/groups/"+id,Map.of("name","가","description","","topic","MEAL"),400);
        assertThat(read(a,"/groups/"+id).path("name").asText()).isEqualTo("원래 모임");
        write(a,"PATCH","/groups/"+id,Map.of("name","새 모임","description","점심 뒤 걷기","topic","CARDIO"),200);
        assertThat(read(a,"/groups/"+id).path("name").asText()).isEqualTo("새 모임");
    }
    @Test void recommendedAndJoinedGroupViewsUseExplicitTopicsAndStableCursors()throws Exception{
        Member owner=member(),reader=member();long meal=createGroup(owner,"식사 모임","MEAL"),strength=createGroup(owner,"근력 모임","STRENGTH"),meal2=createGroup(owner,"다른 식사","MEAL");
        write(reader,"PUT","/topics",Map.of("topics",List.of("MEAL")),200);
        var first=read(reader,"/groups?view=RECOMMENDED&size=1");assertThat(ids(first.path("groups"))).containsExactly(meal2);
        var next=read(reader,"/groups?view=RECOMMENDED&size=1&beforeId="+first.path("nextBeforeId").asLong());assertThat(ids(next.path("groups"))).contains(meal).doesNotContain(strength);
        write(reader,"PUT","/groups/"+strength+"/membership",Map.of("active",true),200);
        assertThat(ids(read(reader,"/groups?view=MINE").path("groups"))).containsExactly(strength);
    }
    @Test void blockingGroupOwnerHidesGroupAndGroupPostsStillHonorPostAuthorBlock()throws Exception{
        Member owner=member(),participant=member(),reader=member();long id=createGroup(owner,"함께 걷기","CARDIO");
        write(participant,"PUT","/groups/"+id+"/membership",Map.of("active",true),200);var p=write(participant,"POST","/groups/"+id+"/posts",postBody("EXERCISE","걷기 공유"),201);
        long author=p.path("author").path("id").asLong();write(reader,"PUT","/blocks/"+author,Map.of("blocked",true),200);
        assertThat(read(reader,"/groups/"+id+"/posts").path("posts")).isEmpty();
        long ownerAuthor=read(reader,"/groups/"+id).path("owner").path("id").asLong();write(reader,"PUT","/blocks/"+ownerAuthor,Map.of("blocked",true),200);
        assertThat(ids(read(reader,"/groups").path("groups"))).doesNotContain(id);mvc.perform(get(base(reader)+"/groups/"+id).with(asMember(reader.getId()))).andExpect(status().isNotFound());
        write(reader,"PUT","/groups/"+id+"/membership",Map.of("active",true),404);
    }
    @Test void groupSharingReusesOwnedRecordValidationAndDisclosureRatherThanPublishingPrivateHealth()throws Exception{
        Member owner=member(),other=member();long id=createGroup(owner,"기록 모임","STRENGTH");var row=addExercise(owner,LocalDate.now(),15,null);var foreign=addExercise(other,LocalDate.now(),20,null);
        Map<String,Object> invalid=new HashMap<>(postBody("EXERCISE","다른 계정 기록"));invalid.put("recordType","EXERCISE");invalid.put("recordId",foreign.getId());
        write(owner,"POST","/groups/"+id+"/posts",invalid,404);
        Map<String,Object> valid=new HashMap<>(postBody("EXERCISE","내 기록 선택"));valid.put("recordType","EXERCISE");valid.put("recordId",row.getId());valid.put("shareDuration",false);
        var shared=write(owner,"POST","/groups/"+id+"/posts",valid,201);assertThat(shared.path("record").path("durationMinutes").isNull()).isTrue();assertThat(shared.toString()).doesNotContain("bodyWeight",owner.getEmail(),"memberId","recordId");
        assertThat(exercises.findById(row.getId())).isPresent();assertThat(exercises.findById(foreign.getId())).isPresent();
    }
    @Test void groupCreateLimitsAndPaginationValidationDoNotCreateExtraGroups()throws Exception{
        Member a=member();for(int i=0;i<5;i++)createGroup(a,"모임 "+i,"MEAL");write(a,"POST","/groups",groupBody(key(),"여섯 번째","MEAL"),429);
        for(String path:List.of("/groups?size=51","/groups?beforeId=0","/following?size=0","/discover?topic=BAD","/groups?view=BAD"))mvc.perform(get(base(a)+path).with(asMember(a.getId()))).andExpect(status().isBadRequest());
        assertThat(groups.countByOwnerMemberIdAndClosedFalse(a.getId())).isEqualTo(5);
    }
    private void fixed(String instant){ReflectionTestUtils.setField(social,"clock",Clock.fixed(Instant.parse(instant),ZoneId.of("UTC")));}
    private ExerciseMaster master(Member owner,ExerciseCategory category){return masters.saveAndFlush(new ExerciseMaster(970_000_000L+owner.getId(),"검증 근력","검증근력",category,new BigDecimal("4"),ExerciseInputType.DURATION,true));}
    private ExerciseRecord addExercise(Member owner,LocalDate date,int duration,ExerciseMaster master){return exercises.saveAndFlush(master==null?new ExerciseRecord(owner,date,"수동 스쿼트",duration,99):new ExerciseRecord(owner,date,master,duration,master.getMet(),new BigDecimal("60"),99));}
    private JsonNode createPost(Member owner,String category,String text)throws Exception{return write(owner,"POST","/posts",postBody(category,text),201);}
    private static Map<String,Object> postBody(String category,String text){return Map.of("clientRequestId",key(),"category",category,"text",text);}
    private long createGroup(Member owner,String name,String topic)throws Exception{return write(owner,"POST","/groups",groupBody(key(),name,topic),201).path("id").asLong();}
    private static Map<String,Object> groupBody(String key,String name,String topic){return Map.of("clientRequestId",key,"name",name,"description","공개된 관심 모임","topic",topic);}
    private static List<Long> ids(JsonNode values){List<Long> result=new ArrayList<>();values.forEach(value->result.add(value.path("id").asLong()));return result;}
    private static JsonNode challenge(JsonNode response,String code){for(JsonNode value:response.path("challenges"))if(value.path("code").asText().equals(code))return value;throw new AssertionError("No challenge "+code);}
    private Member member(){return members.saveAndFlush(new Member("social-"+key()+"@example.invalid","encoded","가상 회원"));}
    private static String key(){return UUID.randomUUID().toString();}
    private static String base(Member member){return "/api/members/"+member.getId()+"/community";}
    private JsonNode read(Member member,String suffix)throws Exception{return json.readTree(mvc.perform(get(base(member)+suffix).with(asMember(member.getId()))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());}
    private JsonNode write(Member member,String method,String suffix,Object body,int expected)throws Exception{
        MockHttpServletRequestBuilder request=switch(method){case "PUT"->put(base(member)+suffix);case "PATCH"->patch(base(member)+suffix);default->post(base(member)+suffix);};
        String result=mvc.perform(request.with(asMember(member.getId())).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body))).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString();return result.isBlank()?json.nullNode():json.readTree(result);
    }
}
