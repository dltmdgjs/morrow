package com.example.myserver;

import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import com.example.myserver.domain.exercise.ExerciseRecord;
import com.example.myserver.domain.exercise.ExerciseMaster;
import com.example.myserver.domain.exercise.ExerciseCategory;
import com.example.myserver.domain.exercise.ExerciseInputType;
import com.example.myserver.domain.food.FoodRecord;
import com.example.myserver.domain.food.FoodMaster;
import com.example.myserver.domain.food.FoodUnit;
import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.member.Member;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.repository.*;
import com.example.myserver.service.community.CommunityService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import java.time.LocalDate;
import java.time.Clock;
import java.time.ZoneId;
import java.util.Set;
import java.io.ByteArrayOutputStream;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

/** Authenticated H2-only community tests; no provider, real account or application session is used. */
@SpringBootTest @AutoConfigureMockMvc
class CommunityBackendIntegrationTest {
    @Autowired MockMvc mvc;@Autowired ObjectMapper json;@Autowired MemberRepository members;
    @Autowired FoodRecordRepository foods;@Autowired ExerciseRecordRepository exercises;
    @Autowired FoodMasterRepository foodMasters;@Autowired ExerciseMasterRepository exerciseMasters;
    @Autowired WeightRecordRepository weights;@Autowired CommunityService community;@Autowired Clock clock;
    @Autowired com.example.myserver.repository.community.CommunityReportRepository reports;
    @Test void privateHealthIdentityAndUnselectedNutritionNeverBecomePublicAndSnapshotSurvivesRecordChange()throws Exception{
        Member owner=member("PRIVATE_REAL_NAME");Member reader=member("READER_PRIVATE_NAME");
        var food=foods.saveAndFlush(new FoodRecord(owner,LocalDate.now(),MealType.LUNCH,"두부 정식",new BigDecimal("400"),600,new BigDecimal("70"),new BigDecimal("30"),new BigDecimal("20")));
        var created=create(owner,Map.of("clientRequestId",key(),"category","MEAL","text","점심으로 먹었어요.","recordType","FOOD","recordId",food.getId(),"shareNutrition",false,"shareDuration",false));
        long postId=created.path("id").asLong();JsonNode visible=read(reader,"/posts/"+postId);
        assertThat(visible.path("record").path("name").asText()).isEqualTo("두부 정식");
        assertThat(visible.path("record").path("calories").isNull()).isTrue();assertThat(visible.path("record").path("amount").isNull()).isTrue();
        assertThat(visible.toString()).doesNotContain("PRIVATE_REAL_NAME","READER_PRIVATE_NAME",owner.getEmail(),"memberId","recordId");
        assertThat(visible.path("record").toString()).doesNotContain("date","recordId","bodyWeight");
        food.update(food.getDate(),food.getMealType(),"변경된 비공개 음식",BigDecimal.TEN,100,BigDecimal.ONE,BigDecimal.ONE,BigDecimal.ONE);foods.saveAndFlush(food);
        assertThat(read(reader,"/posts/"+postId).path("record").path("name").asText()).isEqualTo("두부 정식");
        assertThat(foods.findById(food.getId())).isPresent();
    }
    @Test void anotherMembersRecordCannotBeSharedAndActorPathMustMatchAuthentication()throws Exception{
        Member owner=member("회원");Member other=member("다른회원");
        var row=exercises.saveAndFlush(new ExerciseRecord(other,LocalDate.now(),"걷기",30,123));
        mvc.perform(post(base(owner)+"/posts").with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("clientRequestId",key(),"category","EXERCISE","text","공유","recordType","EXERCISE","recordId",row.getId())))).andExpect(status().isNotFound());
        mvc.perform(get(base(owner)+"/posts").with(asMember(other.getId()))).andExpect(status().isForbidden());
        mvc.perform(get(base(owner)+"/posts")).andExpect(status().isUnauthorized());
    }
    @Test void cheersBookmarksCommentsAndPostRequestsAreIdempotentAndDoNotWriteHealthRecords()throws Exception{
        Member owner=member("회원");Member reader=member("독자");String key=key();Map<String,Object> body=Map.of("clientRequestId",key,"category","QUESTION","text","걷기는 언제 하시나요?");
        JsonNode first=create(owner,body);assertThat(create(owner,body).path("id")).isEqualTo(first.path("id"));long id=first.path("id").asLong();
        for(int i=0;i<2;i++)write(reader,"PUT","/posts/"+id+"/cheer",Map.of("active",true),200);
        assertThat(read(reader,"/posts/"+id).path("cheerCount").asLong()).isEqualTo(1);
        write(reader,"PUT","/posts/"+id+"/bookmark",Map.of("active",true),200);
        JsonNode saved=read(reader,"/posts?view=SAVED");assertThat(saved.path("posts")).hasSize(1);
        String commentKey=key();JsonNode c=write(reader,"POST","/posts/"+id+"/comments",Map.of("clientRequestId",commentKey,"text","점심 뒤에 걸어요."),201);
        assertThat(write(reader,"POST","/posts/"+id+"/comments",Map.of("clientRequestId",commentKey,"text","점심 뒤에 걸어요."),201).path("id")).isEqualTo(c.path("id"));
        assertThat(read(owner,"/posts/"+id+"/comments").path("comments")).hasSize(1);
        mvc.perform(delete(base(owner)+"/comments/"+c.path("id").asLong()).with(asMember(owner.getId()))).andExpect(status().isNotFound());
        assertThat(foods.countByMemberIdAndDateBetween(reader.getId(),LocalDate.now().minusDays(1),LocalDate.now().plusDays(1))).isZero();
        assertThat(exercises.countByMemberIdAndDateBetween(reader.getId(),LocalDate.now().minusDays(1),LocalDate.now().plusDays(1))).isZero();
    }
    @Test void aBlockHidesPostsAndCommentsInBothDirectionsAndDisallowsInteractions()throws Exception{
        Member a=member("회원A"),b=member("회원B"),c=member("회원C");
        JsonNode aPost=create(a,Map.of("clientRequestId",key(),"category","QUESTION","text","A의 질문"));
        JsonNode bPost=create(b,Map.of("clientRequestId",key(),"category","QUESTION","text","B의 질문"));
        JsonNode cPost=create(c,Map.of("clientRequestId",key(),"category","QUESTION","text","C의 질문"));
        write(b,"POST","/posts/"+cPost.path("id").asLong()+"/comments",Map.of("clientRequestId",key(),"text","B의 댓글"),201);
        write(a,"PUT","/blocks/"+bPost.path("author").path("id").asLong(),Map.of("blocked",true),200);
        mvc.perform(get(base(a)+"/posts/"+bPost.path("id").asLong()).with(asMember(a.getId()))).andExpect(status().isNotFound());
        mvc.perform(get(base(b)+"/posts/"+aPost.path("id").asLong()).with(asMember(b.getId()))).andExpect(status().isNotFound());
        assertThat(read(a,"/posts/"+cPost.path("id").asLong()+"/comments").path("comments")).isEmpty();
        mvc.perform(put(base(a)+"/posts/"+bPost.path("id").asLong()+"/cheer").with(asMember(a.getId())).contentType(MediaType.APPLICATION_JSON).content("{\"active\":true}")).andExpect(status().isNotFound());
        for(JsonNode post:read(a,"/posts").path("posts"))assertThat(post.path("id").asLong()).isNotEqualTo(bPost.path("id").asLong());
        write(a,"PUT","/blocks/"+bPost.path("author").path("id").asLong(),Map.of("blocked",false),200);
        assertThat(read(a,"/posts/"+bPost.path("id").asLong()).path("id").asLong()).isEqualTo(bPost.path("id").asLong());
    }
    @Test void reportsAreStoredWithoutAutomaticallyHidingPostsAndModerationRequiresExplicitRole()throws Exception{
        Member owner=member("회원"),reader=member("독자");JsonNode p=create(owner,Map.of("clientRequestId",key(),"category","QUESTION","text","질문"));
        long id=p.path("id").asLong();JsonNode r=write(reader,"POST","/reports",Map.of("postId",id,"reason","MISINFORMATION","detail","검토를 요청합니다."),201);
        assertThat(r.path("status").asText()).isEqualTo("OPEN");
        assertThat(write(reader,"POST","/reports",Map.of("postId",id,"reason","MISINFORMATION"),201).path("id")).isEqualTo(r.path("id"));
        assertThat(read(reader,"/posts/"+id).path("id").asLong()).isEqualTo(id);
        mvc.perform(get(base(reader)+"/reports").with(asMember(reader.getId()))).andExpect(status().isForbidden());
        mvc.perform(post(base(reader)+"/reports/"+r.path("id").asLong()+"/resolve").with(asMember(reader.getId())).contentType(MediaType.APPLICATION_JSON).content("{\"action\":\"HIDE_POST\"}")).andExpect(status().isForbidden());
    }
    @Test void mealImportUsesTheExplicitRecipientsCatalogChoiceAndReplaysWithoutCopyingAuthorCalories()throws Exception{
        Member owner=member("공유자"),reader=member("독자");
        var source=foods.saveAndFlush(new FoodRecord(owner,today(),MealType.LUNCH,"직접 입력 식사",new BigDecimal("100"),9999,new BigDecimal("100"),new BigDecimal("100"),new BigDecimal("100")));
        var post=create(owner,Map.of("clientRequestId",key(),"category","MEAL","text","식사 공유","recordType","FOOD","recordId",source.getId(),"shareNutrition",true));
        var master=foodMasters.saveAndFlush(new FoodMaster("community-"+key(),1L,"선택한 기준 식품","선택한기준식품",new BigDecimal("100"),FoodUnit.G,new BigDecimal("150"),new BigDecimal("100"),new BigDecimal("10"),new BigDecimal("5"),new BigDecimal("2"),null,null,null));
        String requestId=key();Map<String,Object> input=Map.of("clientRequestId",requestId,"date",today().toString(),"mealType","LUNCH","foodMasterId",master.getId(),"amount",150);
        String path="/posts/"+post.path("id").asLong()+"/meal";JsonNode first=write(reader,"POST",path,input,201);
        assertThat(first.path("calories").asInt()).isEqualTo(150);assertThat(first.path("protein").decimalValue()).isEqualByComparingTo("7.5");
        assertThat(first.path("foodMasterId").asLong()).isEqualTo(master.getId());
        assertThat(write(reader,"POST",path,input,201).path("id")).isEqualTo(first.path("id"));
        assertThat(foods.countByMemberIdAndDateBetween(reader.getId(),today(),today())).isEqualTo(1);
        mvc.perform(post(base(reader)+path).with(asMember(reader.getId())).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("clientRequestId",requestId,"date",today().toString(),"mealType","LUNCH","foodMasterId",master.getId(),"amount",200)))).andExpect(status().isConflict());
        assertThat(foods.findById(source.getId()).orElseThrow().getCalories()).isEqualTo(9999);
    }
    @Test void savedPlanSurvivesSourceDeletionAndBlockingAndOnlyCompletionCreatesOneRecipientWeightedExercise()throws Exception{
        Member owner=member("공유자"),reader=member("독자");
        var source=exercises.saveAndFlush(new ExerciseRecord(owner,today(),"수동 걷기 기록",15,9999));
        var post=create(owner,Map.of("clientRequestId",key(),"category","EXERCISE","text","운동 공유","recordType","EXERCISE","recordId",source.getId(),"shareDuration",true));
        long masterId=90_000_000L+reader.getId();
        exerciseMasters.saveAndFlush(new ExerciseMaster(masterId,"확인한 걷기","확인한걷기",ExerciseCategory.CARDIO,new BigDecimal("4"),ExerciseInputType.DURATION,true));
        weights.saveAndFlush(new WeightRecord(reader,today(),new BigDecimal("70")));
        String requestId=key();Map<String,Object> input=Map.of("clientRequestId",requestId,"date",today().toString(),"exerciseMasterId",masterId,"durationMinutes",30);
        String path="/posts/"+post.path("id").asLong()+"/plan";JsonNode first=write(reader,"POST",path,input,201);
        assertThat(first.path("plans")).hasSize(1);JsonNode plan=first.path("plans").get(0);long planId=plan.path("id").asLong();
        assertThat(plan.path("completed").asBoolean()).isFalse();assertThat(plan.path("caloriesBurned").isNull()).isTrue();
        assertThat(exercises.countByMemberIdAndDateBetween(reader.getId(),today(),today())).isZero();
        assertThat(write(reader,"POST",path,input,201).path("plans")).hasSize(1);
        mvc.perform(post(base(reader)+path).with(asMember(reader.getId())).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("clientRequestId",requestId,"date",today().toString(),"exerciseMasterId",masterId,"durationMinutes",31)))).andExpect(status().isConflict());
        mvc.perform(delete(base(owner)+"/posts/"+post.path("id").asLong()).with(asMember(owner.getId()))).andExpect(status().isNoContent());
        write(reader,"PUT","/blocks/"+post.path("author").path("id").asLong(),Map.of("blocked",true),200);
        assertThat(read(reader,"/plans?date="+today()).path("plans")).hasSize(1);
        JsonNode completed=write(reader,"POST","/plans/"+planId+"/complete",Map.of("date",today().toString()),200);
        assertThat(completed.path("plans").get(0).path("completed").asBoolean()).isTrue();
        assertThat(completed.path("plans").get(0).path("caloriesBurned").asInt()).isEqualTo(147);
        assertThat(completed.path("recordFeedback").isObject()).isTrue();
        JsonNode replay=write(reader,"POST","/plans/"+planId+"/complete",Map.of("date",today().toString()),200);
        assertThat(replay.path("recordFeedback").isNull()).isTrue();
        assertThat(replay.path("plans").get(0).path("exerciseRecordId")).isEqualTo(completed.path("plans").get(0).path("exerciseRecordId"));
        assertThat(exercises.countByMemberIdAndDateBetween(reader.getId(),today(),today())).isEqualTo(1);
        assertThat(exercises.findByIdAndMemberId(completed.path("plans").get(0).path("exerciseRecordId").asLong(),reader.getId()).orElseThrow().getBodyWeightUsed()).isEqualByComparingTo("70");
        assertThat(exercises.findById(source.getId()).orElseThrow().getCaloriesBurned()).isEqualTo(9999);
    }
    @Test void authorizedModerationIsAuditedAndHidesContentWithoutChangingSourceHealthRecords()throws Exception{
        Member owner=member("공유자"),reader=member("독자"),moderator=member("검토자");
        JsonNode p=create(owner,Map.of("clientRequestId",key(),"category","QUESTION","text","검토할 내용"));
        JsonNode r=write(reader,"POST","/reports",Map.of("postId",p.path("id").asLong(),"reason","SPAM"),201);
        Object prior=ReflectionTestUtils.getField(community,"moderators");
        try{
            ReflectionTestUtils.setField(community,"moderators",Set.of(moderator.getId()));
            assertThat(read(moderator,"/me").path("canModerate").asBoolean()).isTrue();
            assertThat(read(moderator,"/reports").path("reports").isEmpty()).isFalse();
            JsonNode resolved=write(moderator,"POST","/reports/"+r.path("id").asLong()+"/resolve",Map.of("action","HIDE_POST"),200);
            assertThat(resolved.path("status").asText()).isEqualTo("RESOLVED");assertThat(resolved.path("resolutionAction").asText()).isEqualTo("HIDE_POST");
            var audit=reports.findById(r.path("id").asLong()).orElseThrow();
            assertThat(ReflectionTestUtils.getField(audit,"resolvedByMemberId")).isEqualTo(moderator.getId());
            assertThat(ReflectionTestUtils.getField(audit,"resolvedAt")).isNotNull();
            assertThat(write(moderator,"POST","/reports/"+r.path("id").asLong()+"/resolve",Map.of("action","HIDE_POST"),200).path("id")).isEqualTo(r.path("id"));
            mvc.perform(get(base(reader)+"/posts/"+p.path("id").asLong()).with(asMember(reader.getId()))).andExpect(status().isNotFound());
        }finally{ReflectionTestUtils.setField(community,"moderators",prior);}
    }
    @Test void photosRequireAuthenticationAndVisibilityAndAreUnavailableAfterBlockingOrDeletion()throws Exception{
        Member owner=member("공유자"),reader=member("독자");var bytes=new ByteArrayOutputStream();ImageIO.write(new BufferedImage(4,4,BufferedImage.TYPE_INT_RGB),"png",bytes);
        var data=new MockMultipartFile("data","data.json","application/json",json.writeValueAsBytes(Map.of("clientRequestId",key(),"category","QUESTION","text","사진 공유")));
        var photo=new MockMultipartFile("image","private-location-name.png","image/png",bytes.toByteArray());
        JsonNode p=json.readTree(mvc.perform(multipart(base(owner)+"/posts").file(data).file(photo).with(asMember(owner.getId()))).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        String suffix="/posts/"+p.path("id").asLong()+"/image";
        var response=mvc.perform(get(base(reader)+suffix).with(asMember(reader.getId()))).andExpect(status().isOk()).andReturn().getResponse();
        assertThat(response.getContentType()).isEqualTo("image/jpeg");assertThat(response.getHeader("Cache-Control")).contains("no-store");
        mvc.perform(get(base(reader)+suffix)).andExpect(status().isUnauthorized());
        write(reader,"PUT","/blocks/"+p.path("author").path("id").asLong(),Map.of("blocked",true),200);
        mvc.perform(get(base(reader)+suffix).with(asMember(reader.getId()))).andExpect(status().isNotFound());
        write(reader,"PUT","/blocks/"+p.path("author").path("id").asLong(),Map.of("blocked",false),200);
        mvc.perform(delete(base(owner)+"/posts/"+p.path("id").asLong()).with(asMember(owner.getId()))).andExpect(status().isNoContent());
        mvc.perform(get(base(owner)+suffix).with(asMember(owner.getId()))).andExpect(status().isNotFound());
    }
    private LocalDate today(){return LocalDate.ofInstant(clock.instant(),ZoneId.of("Asia/Seoul"));}
    private Member member(String name){return members.saveAndFlush(new Member("community-"+key()+"@example.invalid","encoded",name));}
    private static String key(){return UUID.randomUUID().toString();}
    private static String base(Member member){return "/api/members/"+member.getId()+"/community";}
    private JsonNode create(Member member,Object body)throws Exception{return write(member,"POST","/posts",body,201);}
    private JsonNode read(Member member,String suffix)throws Exception{return json.readTree(mvc.perform(get(base(member)+suffix).with(asMember(member.getId()))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());}
    private JsonNode write(Member member,String method,String suffix,Object body,int expected)throws Exception{return json.readTree(mvc.perform((method.equals("PUT")?put(base(member)+suffix):post(base(member)+suffix)).with(asMember(member.getId())).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body))).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString());}
}
