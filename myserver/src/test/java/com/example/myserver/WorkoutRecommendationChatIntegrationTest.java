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
        assertThat(complete(planId, itemId)).isEqualTo(completed);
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
        return body(mvc.perform(post(memberPath() + "/workout-plans").with(asMember(owner.getId()))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("sourceMessageId", source, "date", TODAY.toString()))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }
    private JsonNode complete(long plan, long item) throws Exception {
        return body(mvc.perform(post(memberPath() + "/workout-plans/" + plan + "/items/" + item + "/complete")
                .with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("date", TODAY.toString()))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }
    private JsonNode body(String value) throws Exception { return json.readTree(value); }
}
