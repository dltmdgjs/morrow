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
import java.util.List;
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
        JsonNode aPost=create(a,Map.of("clientRequestId",key(),"category","QUESTION","text","A의 질문","anonymous",false));
        JsonNode bPost=create(b,Map.of("clientRequestId",key(),"category","QUESTION","text","B의 질문","anonymous",false));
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
    @Test void removedMealImportCannotCreateRecordsOrDeleteHistoricalReceipts()throws Exception{
        Member owner=member("공유자"),reader=member("독자");
        var source=foods.saveAndFlush(new FoodRecord(owner,today(),MealType.LUNCH,"직접 입력 식사",new BigDecimal("100"),9999,new BigDecimal("100"),new BigDecimal("100"),new BigDecimal("100")));
        var post=create(owner,Map.of("clientRequestId",key(),"category","MEAL","text","식사 공유","recordType","FOOD","recordId",source.getId(),"shareNutrition",true));
        var master=foodMasters.saveAndFlush(new FoodMaster("community-"+key(),1L,"선택한 기준 식품","선택한기준식품",new BigDecimal("100"),FoodUnit.G,new BigDecimal("150"),new BigDecimal("100"),new BigDecimal("10"),new BigDecimal("5"),new BigDecimal("2"),null,null,null));
        String requestId=key();Map<String,Object> input=Map.of("clientRequestId",requestId,"date",today().toString(),"mealType","LUNCH","foodMasterId",master.getId(),"amount",150);
        var historical=foods.saveAndFlush(new FoodRecord(reader,today(),MealType.LUNCH,"이전 가져오기 기록",BigDecimal.TEN,100,BigDecimal.ONE,BigDecimal.ONE,BigDecimal.ONE));
        receipts.saveAndFlush(new com.example.myserver.domain.community.CommunityImport(reader,requestId,"0".repeat(64),"MEAL",historical.getId()));
        String path="/posts/"+post.path("id").asLong()+"/meal";
        mvc.perform(post(base(reader)+path).with(asMember(reader.getId())).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(input))).andExpect(status().isNotFound());
        assertThat(foods.countByMemberIdAndDateBetween(reader.getId(),today(),today())).isEqualTo(1);
        assertThat(foods.findById(historical.getId())).isPresent();assertThat(receipts.findByMemberIdAndClientRequestId(reader.getId(),requestId)).isPresent();
        assertThat(foods.findById(source.getId()).orElseThrow().getCalories()).isEqualTo(9999);
    }
    @Test void savedPlanSurvivesSourceDeletionAndBlockingAndOnlyCompletionCreatesOneRecipientWeightedExercise()throws Exception{
        Member owner=member("공유자"),reader=member("독자");
        var source=exercises.saveAndFlush(new ExerciseRecord(owner,today(),"수동 걷기 기록",15,9999));
        var post=create(owner,Map.of("clientRequestId",key(),"category","EXERCISE","text","운동 공유","recordType","EXERCISE","recordId",source.getId(),"shareDuration",true,"anonymous",false));
        create(owner,Map.of("clientRequestId",key(),"category","QUESTION","text","삭제 이후에도 남는 공개 글","anonymous",false));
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
        var data=new MockMultipartFile("data","data.json","application/json",json.writeValueAsBytes(Map.of("clientRequestId",key(),"category","QUESTION","text","사진 공유","anonymous",false)));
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
    @Test void multipleExercisesAreOrderedSnapshotsWithLegacyFirstAndDurationOptIn()throws Exception{
        Member owner=member("공유자"),reader=member("독자");
        ExerciseRecord first=exercise(owner,"걷기",20),second=exercise(owner,"스쿼트",10);
        var post=create(owner,Map.of("clientRequestId",key(),"category","EXERCISE","text","함께 한 운동","recordType","EXERCISE","recordIds",List.of(second.getId(),first.getId()),"shareDuration",true));
        assertThat(post.path("records")).hasSize(2);assertThat(post.path("record")).isEqualTo(post.path("records").get(0));
        assertThat(post.path("records").get(0).path("name").asText()).isEqualTo("스쿼트");
        assertThat(post.path("records").get(1).path("durationMinutes").asInt()).isEqualTo(20);
        assertThat(postRows.findById(post.path("id").asLong()).orElseThrow().getRecordSnapshot()).startsWith("[");
        for(JsonNode row:post.path("records")){assertThat(row.path("calories").isNull()).isTrue();assertThat(row.toString()).doesNotContain("recordId","date","bodyWeight");}
        exercises.deleteById(first.getId());
        assertThat(read(reader,"/posts/"+post.path("id").asLong()).path("records")).hasSize(2);
        var privateDuration=create(owner,Map.of("clientRequestId",key(),"category","EXERCISE","text","시간은 비공개","recordType","EXERCISE","recordIds",List.of(second.getId())));
        assertThat(privateDuration.path("records").get(0).path("durationMinutes").isNull()).isTrue();
        assertThat(postRows.findById(privateDuration.path("id").asLong()).orElseThrow().getRecordSnapshot()).startsWith("{");
    }
    @Test void exerciseSelectionRejectsDuplicatesLimitConflictingSelectorsAndAnyForeignRecordAtomically()throws Exception{
        Member owner=member("공유자"),other=member("타인");ExerciseRecord own=exercise(owner,"걷기",20),foreign=exercise(other,"타인의 운동",15);
        List<Map<String,Object>> invalid=List.of(
                Map.of("recordType","EXERCISE","recordIds",List.of(own.getId(),own.getId())),
                Map.of("recordType","EXERCISE","recordIds",java.util.stream.LongStream.rangeClosed(1,11).boxed().toList()),
                Map.of("recordType","EXERCISE","recordId",own.getId(),"recordIds",List.of(own.getId())),
                Map.of("recordType","EXERCISE","recordIds",List.of()));
        for(var selection:invalid){var input=new java.util.HashMap<String,Object>(selection);input.put("clientRequestId",key());input.put("category","EXERCISE");input.put("text","유효하지 않은 선택");
            mvc.perform(post(base(owner)+"/posts").with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(input))).andExpect(status().isBadRequest());}
        mvc.perform(post(base(owner)+"/posts").with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("clientRequestId",key(),"category","EXERCISE","text","유효하지 않은 선택","recordType","EXERCISE","recordIds",List.of(own.getId(),foreign.getId()))))).andExpect(status().isNotFound());
        assertThat(read(owner,"/posts?view=MINE").path("posts")).isEmpty();
        assertThat(exercises.findById(own.getId())).isPresent();assertThat(exercises.findById(foreign.getId())).isPresent();
        var ten=new java.util.ArrayList<Long>();for(int i=0;i<10;i++)ten.add(exercise(owner,"운동 "+i,10).getId());
        assertThat(create(owner,Map.of("clientRequestId",key(),"category","EXERCISE","text","열 가지 운동","recordType","EXERCISE","recordIds",ten)).path("records")).hasSize(10);
        FoodRecord firstFood=food(owner,"첫 식사"),secondFood=food(owner,"두 번째 식사");
        mvc.perform(post(base(owner)+"/posts").with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("clientRequestId",key(),"category","MEAL","text","여러 식사","recordType","FOOD","recordIds",List.of(firstFood.getId(),secondFood.getId()))))).andExpect(status().isBadRequest());
    }
    @Test void legacyObjectAndCreateFingerprintStayCompatibleAndKeepWorksAfterOriginalDeletion()throws Exception{
        Member owner=member("공유자");var source=exercise(owner,"이전 운동",15);String requestId=key();
        Map<String,Object> input=Map.of("clientRequestId",requestId,"category","EXERCISE","text","기존 공유","recordType","EXERCISE","recordId",source.getId(),"shareDuration",true);
        JsonNode created=create(owner,input);long id=created.path("id").asLong();
        String legacy=postRows.findById(id).orElseThrow().getRecordSnapshot();assertThat(legacy).startsWith("{");
        var originalShape=new java.util.LinkedHashMap<String,Object>();originalShape.put("clientRequestId",requestId);originalShape.put("category","EXERCISE");originalShape.put("text","기존 공유");originalShape.put("recordType","EXERCISE");originalShape.put("recordId",source.getId());originalShape.put("shareNutrition",null);originalShape.put("shareDuration",true);
        String oldFingerprint=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(originalShape)));
        assertThat(postRows.findById(id).orElseThrow().getFingerprint()).isEqualTo(oldFingerprint);
        assertThat(create(owner,input).path("id").asLong()).isEqualTo(id);
        exercises.deleteById(source.getId());
        JsonNode edited=edit(owner,id,Map.of("text","본문만 수정"),200);
        assertThat(edited.path("records")).hasSize(1);assertThat(edited.path("record").path("name").asText()).isEqualTo("이전 운동");
        assertThat(postRows.findById(id).orElseThrow().getRecordSnapshot()).isEqualTo(legacy);
        assertThat(edited.path("updatedAt")).isNotEqualTo(created.path("updatedAt"));
        edit(owner,id,Map.of("text","오래된 수정","expectedUpdatedAt",created.path("updatedAt").asText()),409);
        assertThat(read(owner,"/posts/"+id).path("text").asText()).isEqualTo("본문만 수정");
    }
    @Test void fullEditCanReplaceFoodWithExercisesRemoveSnapshotsAndRejectInvalidOrForeignSelectionWithoutPartialWrites()throws Exception{
        Member owner=member("공유자"),other=member("타인");var food=food(owner,"기존 식사");
        ExerciseRecord foreign=exercise(other,"타인의 운동",10),one=exercise(owner,"걷기",20),two=exercise(owner,"스트레칭",10);
        JsonNode created=create(owner,Map.of("clientRequestId",key(),"category","MEAL","text","식사 공유","recordType","FOOD","recordId",food.getId(),"shareNutrition",true));long id=created.path("id").asLong();
        edit(owner,id,Map.of("text","잘못된 분류","category","QUESTION"),400);
        edit(owner,id,Map.of("text","미반영될 본문","category","EXERCISE","recordAction","REPLACE","recordType","EXERCISE","recordIds",List.of(one.getId(),foreign.getId()),"shareDuration",true),404);
        assertThat(read(owner,"/posts/"+id).path("text").asText()).isEqualTo("식사 공유");assertThat(read(owner,"/posts/"+id).path("category").asText()).isEqualTo("MEAL");
        JsonNode changed=edit(owner,id,Map.of("text","오늘 한 운동","category","EXERCISE","recordAction","REPLACE","recordType","EXERCISE","recordIds",List.of(one.getId(),two.getId()),"shareDuration",false,"expectedUpdatedAt",created.path("updatedAt").asText()),200);
        assertThat(changed.path("records")).hasSize(2);assertThat(changed.path("records").get(0).path("durationMinutes").isNull()).isTrue();
        JsonNode removed=edit(owner,id,Map.of("text","질문으로 바꿨어요","category","QUESTION","recordAction","REMOVE"),200);
        assertThat(removed.path("records")).isEmpty();assertThat(removed.path("record").isNull()).isTrue();
        JsonNode replacedFood=edit(owner,id,Map.of("text","식사 다시 공유","category","MEAL","recordAction","REPLACE","recordType","FOOD","recordIds",List.of(food.getId()),"shareNutrition",false),200);
        assertThat(replacedFood.path("record").path("calories").isNull()).isTrue();
        edit(owner,id,Map.of("text","","recordAction","REMOVE"),400);
        assertThat(read(owner,"/posts/"+id).path("record").path("name").asText()).isEqualTo("기존 식사");
        edit(other,id,Map.of("text","타인 수정"),404);
        assertThat(foods.findById(food.getId())).isPresent();assertThat(exercises.findById(one.getId())).isPresent();
    }
    @Test void photoEditingAddsReplacesAndRemovesOnlyPublicPhotoAndInvalidEditsAreAtomic()throws Exception{
        Member owner=member("공유자");var source=exercise(owner,"사진과 교체할 운동",20);
        JsonNode created=create(owner,Map.of("clientRequestId",key(),"category","QUESTION","text","사진 전"));long id=created.path("id").asLong();
        JsonNode added=editPhoto(owner,id,Map.of("text","사진 추가","imageAction","REPLACE","expectedUpdatedAt",created.path("updatedAt").asText()),picture(4),200);
        assertThat(added.path("imageAvailable").asBoolean()).isTrue();byte[] initial=image(owner,id);
        editPhoto(owner,id,Map.of("text","잘못된 유지"),picture(8),400);
        editPhoto(owner,id,Map.of("text","잘못된 삭제","imageAction","REMOVE"),picture(8),400);
        editPhoto(owner,id,Map.of("text","잘못된 교체","imageAction","REPLACE"),"not-an-image".getBytes(java.nio.charset.StandardCharsets.UTF_8),400);
        editPhoto(owner,id,Map.of("text","기록도 미반영","category","EXERCISE","recordAction","REPLACE","recordType","EXERCISE","recordIds",List.of(source.getId()),"imageAction","REPLACE"),"bad photo".getBytes(java.nio.charset.StandardCharsets.UTF_8),400);
        edit(owner,id,Map.of("text","사진 없음","imageAction","REPLACE"),400);
        editPhoto(owner,id,Map.of("text","동시 기록 오류","category","EXERCISE","recordAction","REPLACE","recordType","EXERCISE","recordIds",List.of(Long.MAX_VALUE),"imageAction","REPLACE"),picture(8),404);
        editPhoto(owner,id,Map.of("text","오래된 사진 수정","imageAction","REPLACE","expectedUpdatedAt",created.path("updatedAt").asText()),picture(8),409);
        assertThat(read(owner,"/posts/"+id).path("text").asText()).isEqualTo("사진 추가");assertThat(image(owner,id)).isEqualTo(initial);
        assertThat(read(owner,"/posts/"+id).path("record").isNull()).isTrue();
        JsonNode replaced=editPhoto(owner,id,Map.of("text","사진 교체","category","EXERCISE","recordAction","REPLACE","recordType","EXERCISE","recordIds",List.of(source.getId()),"shareDuration",true,"imageAction","REPLACE","expectedUpdatedAt",added.path("updatedAt").asText()),picture(8),200);
        assertThat(replaced.path("imageAvailable").asBoolean()).isTrue();assertThat(ImageIO.read(new java.io.ByteArrayInputStream(image(owner,id))).getWidth()).isEqualTo(8);
        assertThat(replaced.path("records").get(0).path("durationMinutes").asInt()).isEqualTo(20);
        JsonNode removed=edit(owner,id,Map.of("text","사진 삭제","imageAction","REMOVE"),200);assertThat(removed.path("imageAvailable").asBoolean()).isFalse();
        mvc.perform(get(base(owner)+"/posts/"+id+"/image").with(asMember(owner.getId()))).andExpect(status().isNotFound());
        assertThat(imageRows.findByPostId(id)).isEmpty();
        assertThat(exercises.findById(source.getId())).isPresent();
    }
    @Test void planImportAcceptsMultiExerciseSnapshotWithoutCreatingHealthRecords()throws Exception{
        Member owner=member("공유자"),reader=member("독자");ExerciseRecord one=exercise(owner,"걷기",20),two=exercise(owner,"스쿼트",10);
        var shared=create(owner,Map.of("clientRequestId",key(),"category","EXERCISE","text","복합 운동","recordType","EXERCISE","recordIds",List.of(one.getId(),two.getId()),"shareDuration",true));
        long masterId=95_000_000L+reader.getId();exerciseMasters.saveAndFlush(new ExerciseMaster(masterId,"선택한 운동","선택한운동",ExerciseCategory.CARDIO,new BigDecimal("4"),ExerciseInputType.DURATION,true));
        JsonNode imported=write(reader,"POST","/posts/"+shared.path("id").asLong()+"/plan",Map.of("clientRequestId",key(),"date",today().toString(),"exerciseMasterId",masterId,"durationMinutes",25),201);
        assertThat(imported.path("plans")).hasSize(1);assertThat(imported.path("plans").get(0).path("exerciseMasterId").asLong()).isEqualTo(masterId);
        assertThat(exercises.countByMemberIdAndDateBetween(reader.getId(),today(),today())).isZero();
    }
    @Autowired com.example.myserver.repository.community.CommunityPostRepository postRows;
    @Autowired com.example.myserver.repository.community.CommunityImageRepository imageRows;
    @Autowired com.example.myserver.repository.community.CommunityImportRepository receipts;
    private ExerciseRecord exercise(Member owner,String name,int minutes){return exercises.saveAndFlush(new ExerciseRecord(owner,today(),name,minutes,123));}
    private FoodRecord food(Member owner,String name){return foods.saveAndFlush(new FoodRecord(owner,today(),MealType.LUNCH,name,BigDecimal.TEN,100,BigDecimal.ONE,BigDecimal.ONE,BigDecimal.ONE));}
    private JsonNode edit(Member owner,long id,Object body,int expected)throws Exception{return json.readTree(mvc.perform(patch(base(owner)+"/posts/"+id).with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body))).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString());}
    private JsonNode editPhoto(Member owner,long id,Object body,byte[] image,int expected)throws Exception{
        var data=new MockMultipartFile("data","data.json","application/json",json.writeValueAsBytes(body));
        var photo=new MockMultipartFile("image","private.png","image/png",image);
        return json.readTree(mvc.perform(multipart(org.springframework.http.HttpMethod.PATCH,base(owner)+"/posts/"+id).file(data).file(photo).with(asMember(owner.getId()))).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString());
    }
    private byte[] image(Member owner,long id)throws Exception{return mvc.perform(get(base(owner)+"/posts/"+id+"/image").with(asMember(owner.getId()))).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();}
    private static byte[] picture(int width)throws Exception{var output=new ByteArrayOutputStream();ImageIO.write(new BufferedImage(width,4,BufferedImage.TYPE_INT_RGB),"png",output);return output.toByteArray();}
    private LocalDate today(){return LocalDate.ofInstant(clock.instant(),ZoneId.of("Asia/Seoul"));}
    private Member member(String name){return members.saveAndFlush(new Member("community-"+key()+"@example.invalid","encoded",name));}
    private static String key(){return UUID.randomUUID().toString();}
    private static String base(Member member){return "/api/members/"+member.getId()+"/community";}
    private JsonNode create(Member member,Object body)throws Exception{return write(member,"POST","/posts",body,201);}
    private JsonNode read(Member member,String suffix)throws Exception{return json.readTree(mvc.perform(get(base(member)+suffix).with(asMember(member.getId()))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());}
    private JsonNode write(Member member,String method,String suffix,Object body,int expected)throws Exception{return json.readTree(mvc.perform((method.equals("PUT")?put(base(member)+suffix):post(base(member)+suffix)).with(asMember(member.getId())).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body))).andExpect(status().is(expected)).andReturn().getResponse().getContentAsString());}
}
