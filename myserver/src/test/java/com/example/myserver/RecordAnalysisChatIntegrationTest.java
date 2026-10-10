package com.example.myserver;

import com.example.myserver.domain.food.FoodRecord;
import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.exercise.ExerciseRecord;
import com.example.myserver.domain.member.*;
import com.example.myserver.dto.chat.*;
import com.example.myserver.repository.*;
import com.example.myserver.service.*;
import com.example.myserver.service.chatguard.*;
import com.example.myserver.knowledge.HealthKnowledgeRetriever;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real authenticated room HTTP, full SQL aggregates, persistence and streaming; no provider/network. */
@SpringBootTest
@AutoConfigureMockMvc
class RecordAnalysisChatIntegrationTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 10, 31);
    private static final String ENTRY = "식사와 운동 기록을 분석해줘.";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MemberRepository members;
    @Autowired FoodRecordRepository foods;
    @Autowired ExerciseRecordRepository exercises;
    @Autowired AiChatStreamingService streaming;
    @MockitoBean Clock clock;
    @MockitoBean SpringAiConversationalGenerator conversation;
    @MockitoBean SpringAiGroundedDraftGenerator grounded;
    @MockitoBean StructuredScopeClassifier classifier;
    @MockitoBean HealthKnowledgeRetriever knowledge;
    @MockitoSpyBean RecordAnalysisService analysis;
    @MockitoSpyBean AiHealthContextService contexts;
    @MockitoSpyBean AiChatToolCallbackFactory oldTools;

    @BeforeEach void setup() {
        when(clock.instant()).thenReturn(Instant.parse("2026-10-31T03:00:00Z"));
        when(clock.getZone()).thenReturn(ZoneId.of("Asia/Seoul"));
        when(conversation.generateRecordAnalysis(anyString(), anyList(), any(), any())).thenReturn("선택한 기간의 식사와 운동 기록을 함께 확인했어요.");
        when(classifier.classify(any())).thenReturn(new StructuredScopeClassifier.Classification(ChatScope.OUT_OF_SCOPE, 0, true));
    }

    @Test void entryPersistsThreeChoicesAndReopenReplayStatusDoNotReadPrivateRecordsOrCallModel() throws Exception {
        Member owner = member(); long room = create(owner); String key = UUID.randomUUID().toString();
        JsonNode first = send(owner, room, ENTRY, key, 201);
        JsonNode chooser = block(first, "RECORD_ANALYSIS_OPTIONS");
        assertThat(chooser.path("analysisOptions")).hasSize(3);
        assertThat(chooser.path("analysisOptions").get(0).path("prompt").asText()).isEqualTo(RecordAnalysisPlanner.prompt(TODAY, TODAY));
        assertThat(chooser.path("analysisOptions").get(1).path("startDate").asText()).isEqualTo("2026-10-26");
        assertThat(chooser.path("analysisOptions").get(2).path("startDate").asText()).isEqualTo("2026-10-01");
        assertThat(send(owner, room, ENTRY, key, 200)).isEqualTo(first);
        JsonNode reopened = history(owner, room).path("messages").get(1);
        assertThat(reopened.path("presentation")).isEqualTo(first.path("assistantMessage").path("presentation"));
        long user = first.path("userMessage").path("id").asLong();
        JsonNode statusResponse = json.readTree(mvc.perform(get(path(owner, room) + "/" + user + "/status").with(asMember(owner.getId())))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertThat(statusResponse).isEqualTo(first);
        verify(analysis, never()).get(any(), any(), any());
        verify(contexts, never()).create(any());
        verify(oldTools, never()).create(any());
        verifyNoInteractions(conversation, classifier, grounded, knowledge);
    }

    @Test void monthlyChoiceAnalyzesAllRowsOver200ForBothSourcesAndStoresEveryDatedPoint() throws Exception {
        Member owner = member(), other = member(); long room = create(owner);
        List<FoodRecord> foodRows = new ArrayList<>(); List<ExerciseRecord> exerciseRows = new ArrayList<>();
        for (int i = 0; i < 248; i++) {
            LocalDate day = TODAY.withDayOfMonth(1).plusDays(i % 31);
            foodRows.add(food(owner, day, 100)); exerciseRows.add(exercise(owner, day, 10, 20));
        }
        foodRows.add(food(owner, TODAY.minusMonths(1), 999)); exerciseRows.add(exercise(owner, TODAY.minusMonths(1), 99, 999));
        foodRows.add(food(other, TODAY, 888)); exerciseRows.add(exercise(other, TODAY, 88, 888));
        foods.saveAllAndFlush(foodRows); exercises.saveAllAndFlush(exerciseRows);
        JsonNode entry = send(owner, room, ENTRY, UUID.randomUUID().toString(), 201);
        String prompt = block(entry, "RECORD_ANALYSIS_OPTIONS").path("analysisOptions").get(2).path("prompt").asText();

        JsonNode sent = send(owner, room, prompt, UUID.randomUUID().toString(), 201);

        var captured = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(conversation).generateRecordAnalysis(captured.capture(), anyList(), any(), any());
        JsonNode data = json.readTree(captured.getValue());
        assertThat(data.path("startDate").asText()).isEqualTo("2026-10-01");
        assertThat(data.path("endDate").asText()).isEqualTo("2026-10-31");
        assertThat(data.path("totals").path("foodRecordCount").asLong()).isEqualTo(248);
        assertThat(data.path("totals").path("exerciseRecordCount").asLong()).isEqualTo(248);
        assertThat(data.path("totals").path("consumedCalories").asLong()).isEqualTo(24800);
        assertThat(data.path("totals").path("burnedCalories").asLong()).isEqualTo(4960);
        assertThat(data.path("days")).hasSize(31);
        assertThat(data.toString()).doesNotContain("rawRows", "records", "foodName", "exerciseName", "model");
        JsonNode trend = block(sent, "ENERGY_TREND");
        assertThat(trend.path("points")).hasSize(31);
        assertThat(trend.path("points").get(30).path("date").asText()).isEqualTo("2026-10-31");
        assertThat(trend.path("points").get(30).path("consumedCalories").asDouble()).isEqualTo(800d);
        assertThat(trend.path("points").get(30).path("burnedCalories").asDouble()).isEqualTo(160d);
        assertThat(history(owner, room).path("messages").get(3).path("presentation"))
                .isEqualTo(sent.path("assistantMessage").path("presentation"));
        assertThat(foods.countByMemberIdAndDateBetween(owner.getId(), TODAY.withDayOfMonth(1), TODAY)).isEqualTo(248);
        assertThat(exercises.countByMemberIdAndDateBetween(owner.getId(), TODAY.withDayOfMonth(1), TODAY)).isEqualTo(248);
        verify(analysis).get(owner.getId(), TODAY.withDayOfMonth(1), TODAY);
        verify(contexts, never()).create(any()); verify(oldTools, never()).create(any());
        verifyNoInteractions(classifier, grounded, knowledge);
    }

    @Test void bareWeeklyAndMonthlyNaturalRequestsAlwaysReadBothExactRangesWithoutModelToolChoice() throws Exception {
        Member owner = member();
        foods.saveAndFlush(food(owner, TODAY, 500)); exercises.saveAndFlush(exercise(owner, TODAY, 30, 100));
        send(owner, create(owner), "주간 기록 분석 해줘", UUID.randomUUID().toString(), 201);
        send(owner, create(owner), "이번달 식사 운동 분석", UUID.randomUUID().toString(), 201);
        verify(analysis).get(owner.getId(), LocalDate.of(2026, 10, 26), TODAY);
        verify(analysis).get(owner.getId(), LocalDate.of(2026, 10, 1), TODAY);
        verify(conversation, times(2)).generateRecordAnalysis(anyString(), anyList(), any(), any());
        verify(conversation, never()).generate(anyString(), anyList(), anyList(), any(), any());
        verify(contexts, never()).create(any()); verify(oldTools, never()).create(any());
    }

    @Test void emptyAndOneSidedRecordsDoNotBecomeObservedZeroOrInactivity() throws Exception {
        Member empty = member();
        JsonNode absent = send(empty, create(empty), "주간 기록 분석해줘", UUID.randomUUID().toString(), 201);
        assertThat(absent.path("assistantMessage").path("content").asText()).contains("2026-10-26~2026-10-31", "실제 식사나 운동 여부");
        assertThat(block(absent, "ENERGY_TREND").path("points").get(5).path("consumedCalories").isNull()).isTrue();
        verify(conversation, never()).generateRecordAnalysis(anyString(), anyList(), any(), any());
        Member foodOnly = member(); foods.saveAndFlush(food(foodOnly, TODAY, 0));
        JsonNode oneSide = send(foodOnly, create(foodOnly), RecordAnalysisPlanner.prompt(TODAY, TODAY), UUID.randomUUID().toString(), 201);
        JsonNode daily = block(oneSide, "NUTRIENT_PROGRESS");
        assertThat(daily.path("consumed").path("calories").asDouble()).isZero();
        var captured = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(conversation).generateRecordAnalysis(captured.capture(), anyList(), any(), any());
        assertThat(json.readTree(captured.getValue()).path("totals").path("burnedCalories").isNull()).isTrue();
    }

    @Test void invalidDatesAndScopeRejectionsCannotTriggerPrivateReadAndForeignMemberIsForbidden() throws Exception {
        Member owner = member(); long room = create(owner);
        for (String query : List.of("2026-10-01부터 2026-11-01까지 식사와 운동 기록을 분석해줘.",
                "2026-09-01부터 2026-10-31까지 식사와 운동 기록을 분석해줘.",
                "주간 식사 운동 분석해줘. 인슐린 용량을 처방해줘", "월간 기록 분석해줘 그리고 주식 추천해줘")) {
            JsonNode response = send(owner, room, query, UUID.randomUUID().toString(), 201);
            assertThat(response.path("assistantMessage").path("presentation").isNull()).isTrue();
        }
        Member other = member();
        mvc.perform(post(path(owner, room)).with(asMember(other.getId())).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("message", ENTRY, "clientRequestId", UUID.randomUUID().toString()))))
                .andExpect(status().isForbidden());
        verify(analysis, never()).get(any(), any(), any()); verify(contexts, never()).create(any());
        verifyNoInteractions(conversation, grounded, knowledge);
    }

    @Test void choiceAndSelectedAnalysisStreamingPersistTheSameSnapshotsAndReplayWithoutReevaluation() throws Exception {
        Member owner = member(); String choiceKey = UUID.randomUUID().toString();
        Sink first = new Sink(); streaming.send(owner.getId(), new ChatMessageRequest(ENTRY, choiceKey), first);
        assertThat(first.closed.await(15, TimeUnit.SECONDS)).isTrue(); assertThat(first.failed).isNull();
        assertThat(first.completed.assistantMessage().presentation().blocks().get(0).analysisOptions()).hasSize(3);
        assertThat(String.join("", first.deltas)).isEqualTo(first.completed.assistantMessage().content());
        verify(analysis, never()).get(any(), any(), any()); verify(contexts, never()).create(any());
        verifyNoInteractions(conversation);
        Sink replay = new Sink(); streaming.send(owner.getId(), new ChatMessageRequest(ENTRY, choiceKey), replay);
        assertThat(replay.closed.await(15, TimeUnit.SECONDS)).isTrue();
        assertThat(replay.completed.assistantMessage()).isEqualTo(first.completed.assistantMessage());
        foods.saveAndFlush(food(owner, TODAY, 500)); exercises.saveAndFlush(exercise(owner, TODAY, 30, 100));
        String prompt = first.completed.assistantMessage().presentation().blocks().get(0).analysisOptions().get(0).prompt();
        String key = UUID.randomUUID().toString(); Sink selected = new Sink();
        streaming.send(owner.getId(), new ChatMessageRequest(prompt, key), selected);
        assertThat(selected.closed.await(15, TimeUnit.SECONDS)).isTrue(); assertThat(selected.failed).isNull();
        assertThat(selected.completed.assistantMessage().presentation().blocks().get(0).consumed().calories()).isEqualTo(500d);
        Sink same = new Sink(); streaming.send(owner.getId(), new ChatMessageRequest(prompt, key), same);
        assertThat(same.closed.await(15, TimeUnit.SECONDS)).isTrue();
        assertThat(same.completed.assistantMessage()).isEqualTo(selected.completed.assistantMessage());
        verify(analysis, times(1)).get(owner.getId(), TODAY, TODAY);
        verify(conversation, times(1)).generateRecordAnalysis(anyString(), anyList(), any(), any());
    }

    private static final class Sink implements AiChatStreamEventSink {
        private final CountDownLatch closed = new CountDownLatch(1);
        private final List<String> deltas = new CopyOnWriteArrayList<>();
        private volatile ChatStreamCompletedEvent completed; private volatile ChatStreamFailedEvent failed;
        public void accepted(ChatStreamAcceptedEvent event) {}
        public void delta(ChatStreamDeltaEvent event) { deltas.add(event.delta()); }
        public void completed(ChatStreamCompletedEvent event) { completed = event; }
        public void failed(ChatStreamFailedEvent event) { failed = event; }
        public void complete() { closed.countDown(); }
    }
    private Member member() { return members.saveAndFlush(new Member("record-analysis-" + UUID.randomUUID() + "@example.invalid", "encoded", "분석회원",
            Gender.MALE, 30, new BigDecimal("175"), new BigDecimal("65"), 2000, ActivityLevel.MODERATE)); }
    private static FoodRecord food(Member owner, LocalDate day, int calories) { return new FoodRecord(owner, day, MealType.LUNCH, "범위검증식사", BigDecimal.valueOf(100), calories,
            BigDecimal.TEN, BigDecimal.ONE, BigDecimal.ONE); }
    private static ExerciseRecord exercise(Member owner, LocalDate day, int minutes, int calories) { return new ExerciseRecord(owner, day, "범위검증운동", minutes, calories); }
    private String path(Member owner, long room) { return "/api/members/" + owner.getId() + "/chat/rooms/" + room + "/messages"; }
    private long create(Member owner) throws Exception { return json.readTree(mvc.perform(post("/api/members/" + owner.getId() + "/chat/rooms")
            .with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON).content("{}"))
            .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("id").asLong(); }
    private JsonNode send(Member owner, long room, String prompt, String key, int expectedStatus) throws Exception {
        return json.readTree(mvc.perform(post(path(owner, room)).with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("message", prompt, "clientRequestId", key))))
                .andExpect(status().is(expectedStatus)).andReturn().getResponse().getContentAsString());
    }
    private JsonNode history(Member owner, long room) throws Exception { return json.readTree(mvc.perform(get(path(owner, room)).with(asMember(owner.getId())))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()); }
    private static JsonNode block(JsonNode response, String type) {
        for (JsonNode block : response.path("assistantMessage").path("presentation").path("blocks"))
            if (block.path("type").asText().equals(type)) return block;
        throw new AssertionError("Missing " + type + " in " + response);
    }
}
