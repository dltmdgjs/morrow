package com.example.myserver;

import com.example.myserver.domain.food.FoodRecord;
import com.example.myserver.domain.food.FoodUnit;
import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.domain.member.Member;
import com.example.myserver.dto.food.FoodMasterSearchResponse;
import com.example.myserver.knowledge.HealthKnowledgeRetriever;
import com.example.myserver.repository.FoodRecordRepository;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.service.FoodMasterService;
import com.example.myserver.service.chatguard.ChatAttemptAudit;
import com.example.myserver.service.chatguard.ChatIntentDecision;
import com.example.myserver.service.chatguard.ChatScope;
import com.example.myserver.service.chatguard.SpringAiConversationalGenerator;
import com.example.myserver.service.chatguard.SpringAiGroundedDraftGenerator;
import com.example.myserver.service.chatguard.StructuredScopeClassifier;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.tool.ToolCallback;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real authenticated HTTP + guards + health reads + persistence; no external providers. */
@SpringBootTest
@AutoConfigureMockMvc
class ChatNutritionGuiPipelineTest {
    private static final String PERSONAL_MEAL_REQUEST = "오늘 섭취 기록을 참고해서 다음 식사 메뉴를 추천해줘.";
    private static final long OFFERED_ID = 991234L;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MemberRepository members;
    @Autowired FoodRecordRepository records;
    @Autowired Clock clock;
    @MockitoBean SpringAiConversationalGenerator conversation;
    @MockitoBean SpringAiGroundedDraftGenerator grounded;
    @MockitoBean StructuredScopeClassifier classifier;
    @MockitoBean HealthKnowledgeRetriever knowledge;
    @MockitoBean FoodMasterService catalog;

    @BeforeEach void fixtureCatalog() {
        // This fixture is a server-returned catalog row, not a model-provided nutrition value.
        // It deliberately omits fat so the HTTP and stored snapshots must preserve null.
        when(catalog.search("검증 비빔밥", 5)).thenReturn(List.of(new FoodMasterSearchResponse(OFFERED_ID,
                "검증 비빔밥", n("100"), FoodUnit.G, n("150"), n("200"), n("20"), n("10"), null, false)));
        when(classifier.classify(any())).thenReturn(new StructuredScopeClassifier.Classification(ChatScope.OUT_OF_SCOPE, 0, true));
    }

    @Test void authenticatedSendReadsActualRecordsAndPersistsCatalogDerivedMealNutritionWithoutRecordingIt() throws Exception {
        Member owner = member(); LocalDate today = LocalDate.now(clock);
        records.saveAndFlush(new FoodRecord(owner, today, MealType.LUNCH, "이미 기록된 검증 식사", n("100"), 479,
                n("70"), n("25"), n("10")));
        long room = create(owner);
        selectFromServerCatalog(today, OFFERED_ID, false);

        JsonNode sent = send(owner, room, PERSONAL_MEAL_REQUEST);

        JsonNode presentation = sent.path("assistantMessage").path("presentation");
        assertThat(presentation.path("version").asInt()).isEqualTo(1);
        JsonNode progress = block(presentation, "NUTRIENT_PROGRESS");
        assertThat(progress.path("startDate").asText()).isEqualTo(today.toString());
        assertThat(progress.path("consumed").path("calories").asDouble()).isEqualTo(479.0);
        assertThat(progress.path("consumed").path("carbohydrate").asDouble()).isEqualTo(70.0);
        assertThat(progress.path("targets").path("calories").asDouble()).isEqualTo(2000.0);
        assertThat(progress.path("targets").path("protein").asDouble()).isEqualTo(100.0);
        JsonNode meals = block(presentation, "MEAL_OPTIONS");
        assertThat(meals.path("consumed").path("calories").asDouble()).isEqualTo(479.0);
        JsonNode candidate = meals.path("meals").get(0);
        assertThat(candidate.path("foodMasterId").asLong()).isEqualTo(OFFERED_ID);
        assertThat(candidate.path("amount").asDouble()).isEqualTo(150.0);
        assertThat(candidate.path("unit").asText()).isEqualTo("g");
        assertThat(candidate.path("nutrition").path("calories").asDouble()).isEqualTo(300.0);
        assertThat(candidate.path("nutrition").path("carbohydrate").asDouble()).isEqualTo(30.0);
        assertThat(candidate.path("nutrition").path("protein").asDouble()).isEqualTo(15.0);
        assertThat(candidate.path("nutrition").path("fat").isNull()).isTrue();
        assertThat(records.countByMemberIdAndDateBetween(owner.getId(), today, today)).isOne();

        // Reopening must preserve the original target, not recompute from the changed profile.
        owner.updateProfile(owner.getName(), owner.getGender(), owner.getAge(), owner.getHeight(),
                owner.getGoalWeight(), 3000, owner.getActivityLevel());
        members.saveAndFlush(owner);
        JsonNode reopened = history(owner, room).path("messages").get(1);
        assertThat(reopened.path("presentation")).isEqualTo(presentation);
        assertThat(reopened.path("content").asText()).isEqualTo("식사 후보를 비교해 보세요.");
        assertThat(records.countByMemberIdAndDateBetween(owner.getId(), today, today)).isOne();
        verify(catalog).search("검증 비빔밥", 5);
        verifyNoInteractions(classifier, grounded, knowledge);

        Member other = member();
        mvc.perform(get(path(owner) + "/" + room + "/messages").with(asMember(other.getId())))
                .andExpect(status().isForbidden());
        mvc.perform(post(path(owner) + "/" + room + "/messages").with(asMember(other.getId()))
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                                "message", PERSONAL_MEAL_REQUEST, "clientRequestId", UUID.randomUUID().toString()))))
                .andExpect(status().isForbidden());
        verify(conversation, times(1)).generate(anyString(), anyList(), anyList(), any(), any());
    }

    @Test void modelCannotCreateACardForAnIdThatTheServerNeverOffered() throws Exception {
        Member owner = member(); LocalDate today = LocalDate.now(clock); long room = create(owner);
        selectFromServerCatalog(today, OFFERED_ID + 1, false);

        JsonNode presentation = send(owner, room, PERSONAL_MEAL_REQUEST).path("assistantMessage").path("presentation");

        assertThat(presentation.path("blocks")).hasSize(1);
        assertThat(block(presentation, "NUTRIENT_PROGRESS")).isNotNull();
        assertThat(hasBlock(presentation, "MEAL_OPTIONS")).isFalse();
        assertThat(records.countByMemberIdAndDateBetween(owner.getId(), today, today)).isZero();
    }

    @Test void modelProvidedNutritionFieldsAreRejectedRatherThanCopiedIntoAGui() throws Exception {
        Member owner = member(); LocalDate today = LocalDate.now(clock); long room = create(owner);
        selectFromServerCatalog(today, OFFERED_ID, true);

        JsonNode presentation = send(owner, room, PERSONAL_MEAL_REQUEST).path("assistantMessage").path("presentation");

        assertThat(presentation.path("blocks")).hasSize(1);
        assertThat(hasBlock(presentation, "MEAL_OPTIONS")).isFalse();
        assertThat(presentation.toString()).doesNotContain("999999");
        assertThat(records.countByMemberIdAndDateBetween(owner.getId(), today, today)).isZero();
    }

    @Test void casualAdviceStaysTextOnlyAndDoesNotReadPrivateRecordsOrTheCatalog() throws Exception {
        Member owner = member(); long room = create(owner);
        when(conversation.generate(anyString(), anyList(), anyList(), any(), any())).thenAnswer(invocation -> {
            assertThat((String) invocation.getArgument(0)).isEmpty();
            List<ToolCallback> callbacks = invocation.getArgument(2);
            assertThat(callbacks).isEmpty();
            return "두부와 채소를 곁들인 식사는 어때요?";
        });

        JsonNode sent = send(owner, room, "오늘 저녁 메뉴 추천해줘");

        assertThat(sent.path("assistantMessage").path("content").asText()).contains("두부");
        assertThat(sent.path("assistantMessage").path("presentation").isNull()).isTrue();
        verify(catalog, never()).search(anyString(), anyInt());
        verifyNoInteractions(classifier, grounded, knowledge);
    }

    @Test void personalPurposeWithoutAnActualToolReadCannotProduceAPersonalizedChart() throws Exception {
        Member owner = member(); long room = create(owner);
        when(conversation.generate(anyString(), anyList(), anyList(), any(), any())).thenAnswer(invocation -> {
            List<ToolCallback> callbacks = invocation.getArgument(2);
            assertThat(callbacks).extracting(callback -> callback.getToolDefinition().name()).contains("getDailyRecord", "searchMealCatalog");
            return "분량을 확인해 주세요.";
        });

        JsonNode sent = send(owner, room, PERSONAL_MEAL_REQUEST);

        assertThat(sent.path("assistantMessage").path("presentation").isNull()).isTrue();
        verify(catalog, never()).search(anyString(), anyInt());
        assertThat(records.countByMemberIdAndDateBetween(owner.getId(), LocalDate.now(clock), LocalDate.now(clock))).isZero();
    }

    @Test void newlyRegisteredMemberWithoutFoodRecordsKeepsUnknownIntakeButCanCompareVerifiedMealValues() throws Exception {
        Member owner = member(); LocalDate today = LocalDate.now(clock); long room = create(owner);
        selectFromServerCatalog(today, OFFERED_ID, false);

        JsonNode presentation = send(owner, room, PERSONAL_MEAL_REQUEST).path("assistantMessage").path("presentation");

        JsonNode progress = block(presentation, "NUTRIENT_PROGRESS");
        for (String nutrient : List.of("calories", "carbohydrate", "protein", "fat"))
            assertThat(progress.path("consumed").path(nutrient).isNull()).as(nutrient).isTrue();
        JsonNode meals = block(presentation, "MEAL_OPTIONS");
        assertThat(meals.path("consumed").path("calories").isNull()).isTrue();
        assertThat(meals.path("meals").get(0).path("nutrition").path("calories").asDouble()).isEqualTo(300.0);
        assertThat(records.countByMemberIdAndDateBetween(owner.getId(), today, today)).isZero();
    }

    @Test void yesterdayReadForTodaysMealNeverProjectsYesterdayIntakeOrPrefillsYesterdayDate() throws Exception {
        Member owner = member(); LocalDate today = LocalDate.now(clock), yesterday = today.minusDays(1);
        records.saveAndFlush(new FoodRecord(owner, yesterday, MealType.DINNER, "어제 기록된 검증 식사", n("100"), 900,
                n("90"), n("30"), n("20")));
        long room = create(owner);
        selectFromServerCatalog(yesterday, OFFERED_ID, false);

        JsonNode presentation = send(owner, room, "어제 섭취 기록을 참고해서 오늘 저녁 식사 메뉴를 추천해줘.")
                .path("assistantMessage").path("presentation");

        JsonNode progress = block(presentation, "NUTRIENT_PROGRESS");
        assertThat(progress.path("startDate").asText()).isEqualTo(yesterday.toString());
        assertThat(progress.path("consumed").path("calories").asDouble()).isEqualTo(900d);
        JsonNode meals = block(presentation, "MEAL_OPTIONS");
        assertThat(meals.path("startDate").asText()).isEqualTo(today.toString());
        assertThat(meals.path("endDate").asText()).isEqualTo(today.toString());
        for (String nutrient : List.of("calories", "carbohydrate", "protein", "fat"))
            assertThat(meals.path("consumed").path(nutrient).isNull()).as(nutrient).isTrue();
        assertThat(meals.path("meals").get(0).path("nutrition").path("calories").asDouble()).isEqualTo(300d);
        assertThat(records.countByMemberIdAndDateBetween(owner.getId(), today, today)).isZero();
        assertThat(history(owner, room).path("messages").get(1).path("presentation")).isEqualTo(presentation);
    }

    private void selectFromServerCatalog(LocalDate date, long selectedId, boolean addFakeNutrition) {
        when(conversation.generate(anyString(), anyList(), anyList(), any(ChatIntentDecision.class), any(ChatAttemptAudit.class)))
                .thenAnswer(invocation -> {
                    assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
                    List<ToolCallback> callbacks = invocation.getArgument(2);
                    assertThat(((ChatIntentDecision) invocation.getArgument(3)).needsHealthTools()).isTrue();
                    JsonNode record = json.readTree(tool(callbacks, "getDailyRecord").call(json.writeValueAsString(Map.of("date", date.toString()))));
                    assertThat(json.treeToValue(record.path("data").path("date"), LocalDate.class)).isEqualTo(date);
                    JsonNode offered = json.readTree(tool(callbacks, "searchMealCatalog").call("{\"keyword\":\"검증 비빔밥\"}"));
                    assertThat(offered).hasSize(1);
                    assertThat(offered.get(0).path("id").asLong()).isEqualTo(OFFERED_ID);
                    var selection = new java.util.LinkedHashMap<String, Object>();
                    selection.put("foodMasterId", selectedId); selection.put("amount", 150);
                    selection.put("reason", "기록된 식사와 비교해 다음 끼니의 분량을 확인할 수 있어요.");
                    if (addFakeNutrition) selection.put("calories", 999999);
                    JsonNode result = json.readTree(tool(callbacks, "showMealOptions").call(json.writeValueAsString(Map.of("meals", List.of(selection)))));
                    if (selectedId != OFFERED_ID || addFakeNutrition) assertThat(result).isEmpty();
                    else assertThat(result).hasSize(1);
                    return "식사 후보를 비교해 보세요.";
                });
    }

    private static ToolCallback tool(List<ToolCallback> callbacks, String name) {
        return callbacks.stream().filter(callback -> callback.getToolDefinition().name().equals(name)).findFirst().orElseThrow();
    }
    private static boolean hasBlock(JsonNode presentation, String type) {
        for (JsonNode block : presentation.path("blocks")) if (block.path("type").asText().equals(type)) return true;
        return false;
    }
    private static JsonNode block(JsonNode presentation, String type) {
        for (JsonNode block : presentation.path("blocks")) if (block.path("type").asText().equals(type)) return block;
        throw new AssertionError("Missing block: " + type + " in " + presentation);
    }
    private Member member() { return members.saveAndFlush(new Member("gui-pipeline-" + UUID.randomUUID() + "@example.invalid", "encoded",
            "검증회원", Gender.MALE, 30, n("175"), n("65"), 2000, ActivityLevel.MODERATE)); }
    private static BigDecimal n(String value) { return new BigDecimal(value); }
    private String path(Member member) { return "/api/members/" + member.getId() + "/chat/rooms"; }
    private long create(Member owner) throws Exception {
        return json.readTree(mvc.perform(post(path(owner)).with(asMember(owner.getId())).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("id").asLong();
    }
    private JsonNode send(Member owner, long room, String message) throws Exception {
        return json.readTree(mvc.perform(post(path(owner) + "/" + room + "/messages").with(asMember(owner.getId()))
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("message", message, "clientRequestId", UUID.randomUUID().toString()))))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
    }
    private JsonNode history(Member owner, long room) throws Exception {
        return json.readTree(mvc.perform(get(path(owner) + "/" + room + "/messages").with(asMember(owner.getId())))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
    }
}
