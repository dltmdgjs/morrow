package com.example.myserver;

import com.example.myserver.domain.exercise.ExerciseCategory;
import com.example.myserver.domain.exercise.ExerciseInputType;
import com.example.myserver.domain.exercise.ExerciseMaster;
import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.domain.member.Member;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.knowledge.HealthKnowledgeRetriever;
import com.example.myserver.repository.*;
import com.example.myserver.service.chatguard.*;
import com.example.myserver.support.FixedMissionClockConfiguration;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static com.example.myserver.support.FixedMissionClockConfiguration.TODAY;
import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real room HTTP -> verified proposal -> checklist -> MET record; only external AI is simulated. */
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:workout-chat-journey;MODE=MySQL;DB_CLOSE_DELAY=-1")
@AutoConfigureMockMvc
@Import(FixedMissionClockConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class WorkoutRecommendationChatIntegrationTest {
    private static final AtomicLong IDS = new AtomicLong(9_990_000);
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MemberRepository members;
    @Autowired ExerciseMasterRepository masters;
    @Autowired ExerciseRecordRepository records;
    @Autowired WeightRecordRepository weights;
    @Autowired WorkoutPlanRepository plans;
    @MockitoBean SpringAiConversationalGenerator conversation;
    @MockitoBean SpringAiGroundedDraftGenerator grounded;
    @MockitoBean StructuredScopeClassifier classifier;
    @MockitoBean HealthKnowledgeRetriever knowledge;
    private Member owner;
    private ExerciseMaster walking;
    private List<String> callbackNames;
    private String healthContext;

    @BeforeEach void setup() {
        owner = members.saveAndFlush(new Member("workout-chat-" + UUID.randomUUID() + "@example.invalid",
                "fixture-unused", "합성 회원", Gender.OTHER, 30, new BigDecimal("175"),
                new BigDecimal("65"), 2000, ActivityLevel.SEDENTARY));
        walking = masters.saveAndFlush(new ExerciseMaster(IDS.incrementAndGet(), "합성 걷기", "합성걷기",
                ExerciseCategory.CARDIO, new BigDecimal("3.5"), ExerciseInputType.DURATION, true));
        weights.saveAndFlush(new WeightRecord(owner, TODAY, new BigDecimal("70")));
        when(classifier.classify(any())).thenReturn(new StructuredScopeClassifier.Classification(ChatScope.OUT_OF_SCOPE, 0, true));
        when(conversation.generate(anyString(), anyList(), anyList(), any(ChatIntentDecision.class), any(ChatAttemptAudit.class)))
                .thenAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                    List<ToolCallback> callbacks = invocation.getArgument(2);
                    ChatIntentDecision decision = invocation.getArgument(3);
                    callbackNames = callbacks.stream().map(t -> t.getToolDefinition().name()).toList();
                    healthContext = invocation.getArgument(0);
                    if (decision.needsHealthTools()) call(callbacks, "getDailyRecord", "{\"date\":\"" + TODAY + "\"}");
                    String found = call(callbacks, "searchWorkoutCatalog", "{\"keyword\":\"합성걷기\"}");
                    assertThat(found).contains(walking.getName(), walking.getId().toString());
                    call(callbacks, "showWorkoutOptions", json.writeValueAsString(Map.of("workouts", List.of(Map.of(
                            "exerciseMasterId", walking.getId(), "durationMinutes", 20, "reason", "편안한 속도로 움직여 보세요.")))));
                    return "합성 걷기를 편안한 속도로 20분 해보세요. 오늘의 운동으로 만들어 볼까요?";
                });
    }

    @ParameterizedTest
    @ValueSource(strings = {"오늘 기록을 참고해서 오늘 할 운동을 추천해줘.",
            "오늘 건강 목표와 식사·운동 기록을 참고해서 오늘 할 수 있는 운동을 추천해줘. 운동 이름과 시간을 구체적으로 알려줘."})
    void personalRecommendationSurvivesReopenAndOnlyCompletionWritesAnExercise(String question) throws Exception {
        long room = room();
        JsonNode sent = send(room, question);
        long sourceId = sent.path("assistantMessage").path("id").asLong();
        JsonNode presentation = sent.path("assistantMessage").path("presentation");
        assertWorkout(presentation);
        assertThat(callbackNames).contains("getDailyRecord", "searchWorkoutCatalog", "showWorkoutOptions");
        assertThat(healthContext).contains("[사용자 프로필]");
        assertNoWrites();
        JsonNode history = body(mvc.perform(get(chat() + "/" + room + "/messages").with(asMember(owner.getId())))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(history.path("messages").get(1).path("presentation")).isEqualTo(presentation);

        JsonNode created = create(sourceId);
        assertThat(records.findByMemberIdAndDateOrderByIdAsc(owner.getId(), TODAY)).isEmpty();
        assertThat(create(sourceId)).isEqualTo(created);
        JsonNode plan = created.path("plans").get(0);
        long planId = plan.path("id").asLong(), itemId = plan.path("items").get(0).path("id").asLong();
        JsonNode completed = complete(planId, itemId);
        assertTransientCompletionFeedback(completed, complete(planId, itemId));
        assertThat(records.findByMemberIdAndDateOrderByIdAsc(owner.getId(), TODAY)).singleElement().satisfies(record -> {
            assertThat(record.getExerciseMasterId()).isEqualTo(walking.getId());
            assertThat(record.getDuration()).isEqualTo(20);
            assertThat(record.getCaloriesBurned()).isEqualTo(86);
        });
        mvc.perform(get(memberPath() + "/daily-records").param("date", TODAY.toString()).with(asMember(owner.getId())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.exerciseSummary.totalCaloriesBurned").value(86))
                .andExpect(jsonPath("$.exerciseSummary.totalDuration").value(20));
        verifyNoInteractions(grounded, knowledge);
    }

    @Test void casualRecommendationOffersAPublicChecklistWithoutPrivateContext() throws Exception {
        JsonNode sent = send(room(), "오늘 할 운동을 추천해줘.");
        assertWorkout(sent.path("assistantMessage").path("presentation"));
        assertThat(callbackNames).containsExactlyInAnyOrder("searchWorkoutCatalog", "showWorkoutOptions");
        assertThat(healthContext).isEmpty();
        assertNoWrites();
        verifyNoInteractions(grounded, knowledge);
    }

    @Test void walkingVariantsProduceOneConsistentCardPlanAndIdempotentExerciseRecord() throws Exception {
        String searchPrefix = "다양성회귀" + IDS.incrementAndGet();
        ExerciseMaster normal = masters.saveAndFlush(new ExerciseMaster(IDS.incrementAndGet(), "걷기", searchPrefix + "걷기",
                ExerciseCategory.CARDIO, new BigDecimal("3.5"), ExerciseInputType.DURATION, true));
        ExerciseMaster fast = masters.saveAndFlush(new ExerciseMaster(IDS.incrementAndGet(), "빠른걷기", searchPrefix + "빠른걷기",
                ExerciseCategory.CARDIO, new BigDecimal("5.0"), ExerciseInputType.DURATION, true));
        ExerciseMaster slow = masters.saveAndFlush(new ExerciseMaster(IDS.incrementAndGet(), "천천히걷기", searchPrefix + "천천히걷기",
                ExerciseCategory.CARDIO, new BigDecimal("2.8"), ExerciseInputType.DURATION, true));
        WeightRecord originalWeight = weights.findByMemberIdAndDate(owner.getId(), TODAY).orElseThrow();
        Member originalProfile = members.findById(owner.getId()).orElseThrow();

        // Keep the real HTTP/tool/DB journey; only the external provider is simulated.
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            List<ToolCallback> callbacks = invocation.getArgument(2);
            ChatIntentDecision decision = invocation.getArgument(3);
            assertThat(decision.needsHealthTools()).isTrue();
            call(callbacks, "getDailyRecord", json.writeValueAsString(Map.of("date", TODAY.toString())));
            JsonNode found = body(call(callbacks, "searchWorkoutCatalog",
                    json.writeValueAsString(Map.of("keywords", List.of(searchPrefix)))));
            assertThat(found).hasSize(3);
            for (JsonNode candidate : found) assertThat(candidate.path("movementFamily").asText()).isEqualTo("walking");
            assertThat(found.toString()).contains(normal.getId().toString(), fast.getId().toString(), slow.getId().toString());

            // Model order deliberately differs from catalog order. Removed alternatives must not add their minutes.
            JsonNode selected = body(call(callbacks, "showWorkoutOptions", json.writeValueAsString(Map.of("workouts", List.of(
                    Map.of("exerciseMasterId", fast.getId(), "durationMinutes", 15, "reason", "오늘은 빠른 걸음으로 15분 움직여 보세요."),
                    Map.of("exerciseMasterId", normal.getId(), "durationMinutes", 20, "reason", "편안하게 걸어 보세요."),
                    Map.of("exerciseMasterId", slow.getId(), "durationMinutes", 10, "reason", "천천히 움직여 보세요."))))));
            assertThat(selected).hasSize(1);
            JsonNode retained = selected.get(0);
            assertThat(retained.path("exerciseMasterId").asLong()).isEqualTo(fast.getId());
            assertThat(retained.path("name").asText()).isEqualTo(fast.getName());
            assertThat(retained.path("durationMinutes").asInt()).isEqualTo(15);
            // The provider's final prose must use the normalized tool result, not the discarded alternatives.
            return retained.path("name").asText() + " " + retained.path("durationMinutes").asInt()
                    + "분을 추천해요. 오늘의 운동으로 만들어 볼까요?";
        }).when(conversation).generate(anyString(), anyList(), anyList(), any(ChatIntentDecision.class), any(ChatAttemptAudit.class));

        long room = room();
        JsonNode sent = send(room, "오늘 건강 목표와 식사·운동 기록을 참고해서 오늘 할 수 있는 운동을 추천해줘. 운동 이름과 시간을 구체적으로 알려줘.");
        JsonNode assistant = sent.path("assistantMessage");
        JsonNode presentation = assistant.path("presentation");
        JsonNode block = null;
        for (JsonNode candidate : presentation.path("blocks"))
            if (candidate.path("type").asText().equals("WORKOUT_OPTIONS")) block = candidate;
        assertThat(block).isNotNull();
        assertThat(block.path("workouts")).hasSize(1);
        JsonNode retained = block.path("workouts").get(0);
        assertThat(retained.path("exerciseMasterId").asLong()).isEqualTo(fast.getId());
        assertThat(retained.path("name").asText()).isEqualTo(fast.getName());
        assertThat(retained.path("durationMinutes").asInt()).isEqualTo(15);
        assertThat(assistant.path("content").asText()).contains(fast.getName(), "15분").doesNotContain(slow.getName(), "20분", "10분");
        assertNoWrites();
        JsonNode history = body(mvc.perform(get(chat() + "/" + room + "/messages").with(asMember(owner.getId())))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(history.path("messages").get(1).path("presentation")).isEqualTo(presentation);

        JsonNode created = create(assistant.path("id").asLong());
        assertThat(created.path("plans")).hasSize(1);
        JsonNode plan = created.path("plans").get(0);
        assertThat(plan.path("items")).hasSize(1);
        assertThat(plan.path("totalMinutes").asInt()).isEqualTo(15);
        JsonNode item = plan.path("items").get(0);
        assertThat(item.path("exerciseMasterId").asLong()).isEqualTo(fast.getId());
        assertThat(item.path("name").asText()).isEqualTo(retained.path("name").asText());
        assertThat(item.path("durationMinutes").asInt()).isEqualTo(retained.path("durationMinutes").asInt());
        assertThat(records.findByMemberIdAndDateOrderByIdAsc(owner.getId(), TODAY)).isEmpty();

        JsonNode completed = complete(plan.path("id").asLong(), item.path("id").asLong());
        assertTransientCompletionFeedback(completed, complete(plan.path("id").asLong(), item.path("id").asLong()));
        JsonNode completedItem = completed.path("plans").get(0).path("items").get(0);
        assertThat(completedItem.path("completed").asBoolean()).isTrue();
        assertThat(records.findByMemberIdAndDateOrderByIdAsc(owner.getId(), TODAY)).singleElement().satisfies(record -> {
            assertThat(record.getId()).isEqualTo(completedItem.path("exerciseRecordId").asLong());
            assertThat(record.getExerciseMasterId()).isEqualTo(fast.getId());
            assertThat(record.getExerciseName()).isEqualTo(fast.getName());
            assertThat(record.getDuration()).isEqualTo(15);
            assertThat(record.getCaloriesBurned()).isEqualTo(92);
            assertThat(record.getBodyWeightUsed()).isEqualByComparingTo("70");
        });
        mvc.perform(get(memberPath() + "/daily-records").param("date", TODAY.toString()).with(asMember(owner.getId())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.exerciseSummary.totalCaloriesBurned").value(92))
                .andExpect(jsonPath("$.exerciseSummary.totalDuration").value(15));
        WeightRecord preservedWeight = weights.findByMemberIdAndDate(owner.getId(), TODAY).orElseThrow();
        assertThat(preservedWeight.getId()).isEqualTo(originalWeight.getId());
        assertThat(preservedWeight.getWeight()).isEqualByComparingTo(originalWeight.getWeight());
        assertThat(members.findById(owner.getId()).orElseThrow()).usingRecursiveComparison().isEqualTo(originalProfile);
        verifyNoInteractions(grounded, knowledge);
    }

    @Test void complementaryRolesPersistOneCardioOneStrengthAndOneMobilityAcrossChatReopenAndPlanCreation() throws Exception {
        String prefix = "보완역할회귀" + IDS.incrementAndGet();
        ExerciseMaster walk = masters.saveAndFlush(new ExerciseMaster(IDS.incrementAndGet(), "걷기", prefix + "걷기",
                ExerciseCategory.CARDIO, new BigDecimal("3.5"), ExerciseInputType.DURATION, true));
        ExerciseMaster alternative = masters.saveAndFlush(new ExerciseMaster(IDS.incrementAndGet(), "천천히 걷기", prefix + "천천히걷기",
                ExerciseCategory.CARDIO, new BigDecimal("2.8"), ExerciseInputType.DURATION, true));
        ExerciseMaster cycling = masters.saveAndFlush(new ExerciseMaster(IDS.incrementAndGet(), "자전거", prefix + "자전거",
                ExerciseCategory.CARDIO, new BigDecimal("7.0"), ExerciseInputType.DURATION, true));
        ExerciseMaster squat = masters.saveAndFlush(new ExerciseMaster(IDS.incrementAndGet(), "스쿼트 운동", prefix + "스쿼트",
                ExerciseCategory.STRENGTH, new BigDecimal("5.0"), ExerciseInputType.DURATION, true));
        ExerciseMaster stretch = masters.saveAndFlush(new ExerciseMaster(IDS.incrementAndGet(), "스트레칭", prefix + "스트레칭",
                ExerciseCategory.FLEXIBILITY, new BigDecimal("2.3"), ExerciseInputType.DURATION, true));
        doAnswer(invocation -> {
            List<ToolCallback> callbacks = invocation.getArgument(2);
            JsonNode current = body(call(callbacks, "getDailyRecord", "{\"date\":\"" + TODAY + "\"}"));
            assertThat(current.path("data").path("date").asText()).isEqualTo(TODAY.toString());
            assertThat(current.path("data").path("exerciseRecordCount").asInt()).isZero();
            assertThat(current.path("data").path("exercises")).isEmpty();
            JsonNode offered = body(call(callbacks, "searchWorkoutCatalog", json.writeValueAsString(Map.of("keywords", List.of(prefix)))));
            assertThat(offered).hasSize(5);
            assertThat(offered).allSatisfy(candidate -> assertThat(candidate.path("workoutRole").asText())
                    .isIn("CARDIO", "STRENGTH", "MOBILITY"));
            JsonNode selected = body(call(callbacks, "showWorkoutOptions", json.writeValueAsString(Map.of("workouts", List.of(
                    Map.of("exerciseMasterId", walk.getId(), "durationMinutes", 20, "reason", "첫 유산소 활동"),
                    Map.of("exerciseMasterId", alternative.getId(), "durationMinutes", 30, "reason", "걷기 속도 대안"),
                    Map.of("exerciseMasterId", cycling.getId(), "durationMinutes", 15, "reason", "다른 유산소 대안"),
                    Map.of("exerciseMasterId", squat.getId(), "durationMinutes", 5, "reason", "근력 보완"),
                    Map.of("exerciseMasterId", stretch.getId(), "durationMinutes", 5, "reason", "이완 보완"))))));
            assertThat(selected).extracting(item -> item.path("exerciseMasterId").asLong())
                    .containsExactly(walk.getId(), squat.getId(), stretch.getId());
            assertThat(selected).extracting(item -> item.path("durationMinutes").asInt()).containsExactly(20, 5, 5);
            return "걷기 20분, 스쿼트 운동 5분, 스트레칭 5분을 제안해요. 오늘의 운동으로 만들어 볼까요?";
        }).when(conversation).generate(anyString(), anyList(), anyList(), any(ChatIntentDecision.class), any(ChatAttemptAudit.class));
        long room = room();
        JsonNode sent = send(room, "내 건강 목표와 오늘 기록을 참고해서 오늘 운동을 추천해줘.");
        JsonNode assistant = sent.path("assistantMessage"), presentation = assistant.path("presentation");
        JsonNode block = null;
        for (JsonNode candidate : presentation.path("blocks")) if ("WORKOUT_OPTIONS".equals(candidate.path("type").asText())) block = candidate;
        assertThat(block).isNotNull();
        assertThat(block.path("workouts")).extracting(item -> item.path("exerciseMasterId").asLong())
                .containsExactly(walk.getId(), squat.getId(), stretch.getId());
        assertNoWrites();
        JsonNode history = body(mvc.perform(get(chat() + "/" + room + "/messages").with(asMember(owner.getId())))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(history.path("messages").get(1).path("presentation")).isEqualTo(presentation);
        JsonNode created = create(assistant.path("id").asLong());
        assertThat(create(assistant.path("id").asLong())).isEqualTo(created);
        JsonNode plan = created.path("plans").get(0);
        assertThat(plan.path("items")).extracting(item -> item.path("exerciseMasterId").asLong())
                .containsExactly(walk.getId(), squat.getId(), stretch.getId());
        assertThat(plan.path("totalMinutes").asInt()).isEqualTo(30);
        assertThat(records.findByMemberIdAndDateOrderByIdAsc(owner.getId(), TODAY)).isEmpty();
        JsonNode completed = complete(plan.path("id").asLong(), plan.path("items").get(1).path("id").asLong());
        assertTransientCompletionFeedback(completed, complete(plan.path("id").asLong(), plan.path("items").get(1).path("id").asLong()));
        assertThat(records.findByMemberIdAndDateOrderByIdAsc(owner.getId(), TODAY)).singleElement().satisfies(record -> {
            assertThat(record.getExerciseMasterId()).isEqualTo(squat.getId());
            assertThat(record.getDuration()).isEqualTo(5);
            assertThat(record.getCaloriesBurned()).isEqualTo(31);
        });
        assertThat(completed.path("plans").get(0).path("completedCount").asInt()).isOne();
        assertThat(completed.path("plans").get(0).path("items").get(0).path("completed").asBoolean()).isFalse();
        assertThat(completed.path("plans").get(0).path("items").get(2).path("completed").asBoolean()).isFalse();
        verifyNoInteractions(grounded, knowledge);
    }

    private void assertWorkout(JsonNode presentation) {
        assertThat(presentation.path("version").asInt()).isEqualTo(1);
        JsonNode block = null;
        for (JsonNode candidate : presentation.path("blocks")) if (candidate.path("type").asText().equals("WORKOUT_OPTIONS")) block = candidate;
        assertThat(block).isNotNull();
        assertThat(block.path("startDate").asText()).isEqualTo(TODAY.toString());
        assertThat(block.path("workouts")).hasSize(1);
        assertThat(block.path("workouts").get(0).path("exerciseMasterId").asLong()).isEqualTo(walking.getId());
        assertThat(block.path("workouts").get(0).path("durationMinutes").asInt()).isEqualTo(20);
    }
    private void assertNoWrites() {
        assertThat(records.findByMemberIdAndDateOrderByIdAsc(owner.getId(), TODAY)).isEmpty();
        assertThat(plans.countByMemberIdAndDate(owner.getId(), TODAY)).isZero();
    }
    private String call(List<ToolCallback> callbacks, String name, String args) {
        return callbacks.stream().filter(t -> t.getToolDefinition().name().equals(name)).findFirst().orElseThrow().call(args);
    }
    private String memberPath() { return "/api/members/" + owner.getId(); }
    private String chat() { return memberPath() + "/chat/rooms"; }
    private long room() throws Exception {
        return body(mvc.perform(post(chat()).with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("id").asLong();
    }
    private JsonNode send(long room, String message) throws Exception {
        return body(mvc.perform(post(chat() + "/" + room + "/messages").with(asMember(owner.getId()))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("message", message,
                        "clientRequestId", UUID.randomUUID().toString()))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }
    private JsonNode create(long source) throws Exception {
        JsonNode response = body(mvc.perform(post(memberPath() + "/workout-plans").with(asMember(owner.getId()))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("sourceMessageId", source, "date", TODAY.toString()))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(response.has("recordFeedback")).as("creating a plan does not create a health record").isFalse();
        return response;
    }

    private void assertTransientCompletionFeedback(JsonNode completed, JsonNode replay) throws Exception {
        JsonNode feedback = completed.path("recordFeedback");
        assertThat(feedback.path("eventKey").asText()).isNotBlank();
        // This fixture already has a same-day weight, so exercise completion is an additional save.
        assertThat(feedback.path("kind").asText()).isEqualTo("SAVED");
        assertThat(feedback.path("recordDate").asText()).isEqualTo(TODAY.toString());
        assertThat(feedback.path("today").asText()).isEqualTo(TODAY.toString());
        assertThat(feedback.path("currentStreak").asInt()).isOne();
        assertThat(feedback.path("firstEver").asBoolean()).isFalse();
        com.fasterxml.jackson.databind.node.ObjectNode persisted = completed.deepCopy();
        persisted.remove("recordFeedback");
        assertThat(replay.has("recordFeedback")).as("idempotent completion cannot replay feedback").isFalse();
        assertThat(replay).isEqualTo(persisted);
        JsonNode retrieved = body(mvc.perform(get(memberPath() + "/workout-plans")
                        .param("date", TODAY.toString()).with(asMember(owner.getId())))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(retrieved.has("recordFeedback")).as("GET never returns a mutation receipt").isFalse();
        assertThat(retrieved).isEqualTo(persisted);
    }
    private JsonNode complete(long plan, long item) throws Exception {
        return body(mvc.perform(post(memberPath() + "/workout-plans/" + plan + "/items/" + item + "/complete")
                .with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("date", TODAY.toString()))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }
    private JsonNode body(String value) throws Exception { return json.readTree(value); }
}
