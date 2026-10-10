package com.example.myserver;

import com.example.myserver.domain.exercise.ExerciseRecord;
import com.example.myserver.domain.food.FoodRecord;
import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.gamification.RewardType;
import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.domain.member.Member;
import com.example.myserver.domain.mission.MissionKind;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.dto.mission.DailyMissionCollectionResponse;
import com.example.myserver.repository.*;
import com.example.myserver.security.JwtTokenService;
import com.example.myserver.service.GamificationService;
import com.example.myserver.service.mission.MissionActionCandidate;
import com.example.myserver.service.mission.MissionActionPlanningContext;
import com.example.myserver.service.mission.MissionActionSelector;
import com.example.myserver.service.mission.PersonalizedMissionPolicy;
import com.example.myserver.support.FixedMissionClockConfiguration;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static com.example.myserver.support.FixedMissionClockConfiguration.TODAY;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Real HTTP/coordinator/context/policy/persistence/JWT with disposable H2 and a non-network AI selector. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:personalized-mission-http;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "app.google-auth.enabled=false"
})
@AutoConfigureMockMvc
@Import(FixedMissionClockConfiguration.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class PersonalizedMissionHttpIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MemberRepository members;
    @Autowired FoodRecordRepository foods;
    @Autowired ExerciseRecordRepository exercises;
    @Autowired WeightRecordRepository weights;
    @Autowired DailyMissionSetRepository sets;
    @Autowired DailyMissionItemRepository items;
    @Autowired RewardEventRepository rewards;
    @Autowired MemberProgressRepository progresses;
    @Autowired GamificationService gamification;
    @Autowired JwtTokenService jwt;
    @Autowired PersonalizedMissionPolicy policy;
    @MockitoBean MissionActionSelector selector;
    private Member member;
    private String bearer;

    @BeforeEach void setup() {
        member = profileMember();
        bearer = bearer(member);
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return defaultCodes(invocation.getArgument(0));
        }).when(selector).select(any());
    }

    @Test void completedProfileProducesFourActionsAndKeepsInitialWeightOlderThanSevenDaysInItsReason() throws Exception {
        LocalDate initialDate = TODAY.minusDays(21);
        weights.saveAndFlush(new WeightRecord(member, initialDate, bd("82")));
        var created = ensure(member.getId(), bearer);
        assertThat(created.path("status").asText()).isEqualTo("ACTIVE");
        assertThat(created.path("basicCount").asInt()).isEqualTo(2);
        assertThat(created.path("personalCount").asInt()).isEqualTo(2);
        assertThat(created.path("totalCount").asInt()).isEqualTo(4);
        assertThat(created.path("generationSource").asText()).isEqualTo("AI");
        assertThat(item(created, "BALANCED_MEAL").path("reason").asText()).contains(initialDate.toString(), "체중 82kg", "목표 70kg");
        assertThat(read(member.getId(), bearer)).isEqualTo(created);
        var captured = captureOnlyContext();
        assertThat(captured.latestKnownWeight().date()).isEqualTo(initialDate);
        assertThat(captured.latestKnownWeight().weight()).isEqualByComparingTo("82");
        assertThat(captured.health().currentPeriod().weight().latestWeight()).isNull();
        assertThat(captured.health().currentPeriod().recordSummary().foodRecordedDays()).isZero();
        assertIdentityFree(captured, member);
        assertThat(items.findByMissionSetIdOrderBySlotAsc(created.path("id").asLong())).hasSize(4);
    }

    @Test void twoFoodAndRunningDaysProduceFiveServerAuthoredActionsFromOnlyThisMembersActualContext() throws Exception {
        for (int ago : List.of(1, 2)) {
            food(member, TODAY.minusDays(ago), "내 합성 식사", "20", "100", "50");
            exercise(member, TODAY.minusDays(ago), "러닝", 30);
        }
        weights.saveAndFlush(new WeightRecord(member, TODAY.minusDays(10), bd("82")));
        Member other = profileMember();
        food(other, TODAY.minusDays(1), "OTHER_ACCOUNT_PRIVATE_FOOD", "999", "999", "999");
        exercise(other, TODAY.minusDays(1), "OTHER_ACCOUNT_PRIVATE_EXERCISE", 300);
        weights.saveAndFlush(new WeightRecord(other, TODAY, bd("999")));
        List<String> selected = List.of("EASY_RUN", "PROTEIN_WITH_MEAL", "BALANCED_MEAL");
        doAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            return selected;
        }).when(selector).select(any());
        var created = ensure(member.getId(), bearer);
        assertThat(created.path("totalCount").asInt()).isEqualTo(5);
        assertThat(created.path("basicCount").asInt()).isEqualTo(2);
        assertThat(created.path("personalCount").asInt()).isEqualTo(3);
        assertThat(created.path("generationSource").asText()).isEqualTo("AI");
        assertThat(personalCodes(created)).containsExactlyElementsOf(selected);
        var captured = captureOnlyContext();
        assertThat(captured.health().currentPeriod().recordSummary().foodRecordedDays()).isEqualTo(2);
        assertThat(captured.health().currentPeriod().nutrition().averageProteinPerRecordedDay()).isEqualByComparingTo("20");
        assertThat(captured.health().currentPeriod().exercise().exerciseDays()).isEqualTo(2);
        assertThat(captured.health().currentPeriod().exercise().totalMinutes()).isEqualTo(60);
        assertThat(captured.health().exercisePattern().exerciseTypes()).singleElement().satisfies(type -> {
            assertThat(type.exerciseName()).isEqualTo("러닝");
            assertThat(type.count()).isEqualTo(2);
            assertThat(type.totalMinutes()).isEqualTo(60);
        });
        assertThat(json.writeValueAsString(captured)).doesNotContain("OTHER_ACCOUNT_PRIVATE_FOOD", "OTHER_ACCOUNT_PRIVATE_EXERCISE", other.getEmail(), other.getName());
        assertIdentityFree(captured, member);
        var expected = policy.resolve(captured, selected);
        var actual = json.treeToValue(created, DailyMissionCollectionResponse.class);
        for (int index = 0; index < expected.size(); index++) {
            var server = expected.get(index); var stored = actual.items().get(index);
            assertThat(stored.actionCode()).isEqualTo(server.actionCode());
            assertThat(stored.kind()).isEqualTo(server.kind());
            assertThat(stored.category()).isEqualTo(server.category());
            assertThat(stored.targetValue()).isEqualByComparingTo(server.targetValue());
            assertThat(stored.targetUnit()).isEqualTo(server.targetUnit());
            assertThat(stored.title()).isEqualTo(server.title()).doesNotContain("기록", "입력", "저장");
            assertThat(stored.description()).isEqualTo(server.description());
            assertThat(stored.reason()).isEqualTo(server.reason());
        }
        assertThat(item(created, "PROTEIN_WITH_MEAL").path("reason").asText()).contains("최근 2일", "20g", "100g");
        assertThat(sets.findByMemberIdAndMissionDate(other.getId(), TODAY)).isEmpty();
    }

    @Test void incompleteProfileAndMissingRecordsProduceThreeBasicActionsWithoutAnySelectorCall() throws Exception {
        Member sparse = members.saveAndFlush(new Member("sparse-" + UUID.randomUUID() + "@example.com", "fixture-unused", "PII_SPARSE_" + UUID.randomUUID()));
        var created = ensure(sparse.getId(), bearer(sparse));
        assertThat(created.path("totalCount").asInt()).isEqualTo(3);
        assertThat(created.path("basicCount").asInt()).isEqualTo(3);
        assertThat(created.path("personalCount").asInt()).isZero();
        assertThat(created.path("generationSource").asText()).isEqualTo("POLICY");
        assertThat(json.treeToValue(created, DailyMissionCollectionResponse.class).items()).hasSize(3)
                .allMatch(action -> action.kind() == MissionKind.BASIC);
        verifyNoInteractions(selector);
    }

    @Test void unavailableProviderKeepsTwoPersonalizedPolicyActionsInsteadOfLosingTheMembersProfile() throws Exception {
        doThrow(new IllegalStateException("SECRET_PROVIDER_BODY")).when(selector).select(any());
        var created = ensure(member.getId(), bearer);
        assertThat(created.path("generationSource").asText()).isEqualTo("POLICY");
        assertThat(created.path("totalCount").asInt()).isEqualTo(4);
        assertThat(created.path("personalCount").asInt()).isEqualTo(2);
        assertThat(personalCodes(created)).containsExactly("COMFORTABLE_WALK", "BALANCED_MEAL");
        assertThat(item(created, "BALANCED_MEAL").path("reason").asText()).contains("2000kcal");
        assertThat(created.toString()).doesNotContain("SECRET_PROVIDER_BODY");
        assertThat(read(member.getId(), bearer)).isEqualTo(created);
        verify(selector, times(1)).select(any());
    }

    @Test void newRecordsAndRepeatedEnsurePreserveTheCompletedCollectionAndOnlyOneDailyReward() throws Exception {
        var created = ensure(member.getId(), bearer);
        long firstItem = created.path("items").get(2).path("id").asLong();
        var completed = complete(member.getId(), firstItem, bearer);
        assertThat(completed.path("completedCount").asInt()).isEqualTo(1);
        assertThat(completed.path("totalCount").asInt()).isEqualTo(4);
        assertThat(completed.path("items").get(2).path("status").asText()).isEqualTo("COMPLETED");
        assertThat(completed.path("items").get(0).path("status").asText()).isEqualTo("ACTIVE");
        assertThat(completed.path("dailyRewardAwarded").asBoolean()).isTrue();
        assertThat(read(member.getId(), bearer)).isEqualTo(completed);
        assertCompletionDidNotCalculateHealthActivity();
        food(member, TODAY, "나중에 추가한 합성 식사", "30", "150", "20");
        exercise(member, TODAY, "러닝", 35);
        weights.saveAndFlush(new WeightRecord(member, TODAY, bd("80")));
        List<FoodRecord> savedFoods = foods.findByMemberIdAndDateOrderByIdAsc(member.getId(), TODAY);
        List<ExerciseRecord> savedExercises = exercises.findByMemberIdAndDateOrderByIdAsc(member.getId(), TODAY);
        List<WeightRecord> savedWeights = weights.findByMemberIdAndDateBetweenOrderByDateAsc(member.getId(), TODAY, TODAY);
        assertThat(ensure(member.getId(), bearer)).isEqualTo(completed);
        assertThat(complete(member.getId(), firstItem, bearer)).isEqualTo(completed);
        long secondItem = created.path("items").get(3).path("id").asLong();
        var second = complete(member.getId(), secondItem, bearer);
        assertThat(second.path("completedCount").asInt()).isEqualTo(2);
        assertThat(read(member.getId(), bearer)).isEqualTo(second);
        assertThat(second.path("dailyRewardAwarded").asBoolean()).isTrue();
        assertThat(foods.findByMemberIdAndDateOrderByIdAsc(member.getId(), TODAY)).extracting(FoodRecord::getId)
                .containsExactlyElementsOf(savedFoods.stream().map(FoodRecord::getId).toList());
        assertThat(exercises.findByMemberIdAndDateOrderByIdAsc(member.getId(), TODAY)).extracting(ExerciseRecord::getId)
                .containsExactlyElementsOf(savedExercises.stream().map(ExerciseRecord::getId).toList());
        assertThat(weights.findByMemberIdAndDateBetweenOrderByDateAsc(member.getId(), TODAY, TODAY)).extracting(WeightRecord::getId)
                .containsExactlyElementsOf(savedWeights.stream().map(WeightRecord::getId).toList());
        assertThat(foods.findByMemberIdAndDateOrderByIdAsc(member.getId(), TODAY)).singleElement().satisfies(record -> {
            assertThat(record.getFoodName()).isEqualTo("나중에 추가한 합성 식사");
            assertThat(record.getAmount()).isEqualByComparingTo("150");
            assertThat(record.getCalories()).isEqualTo(900);
            assertThat(record.getProtein()).isEqualByComparingTo("30");
            assertThat(record.getCarbohydrate()).isEqualByComparingTo("150");
            assertThat(record.getFat()).isEqualByComparingTo("20");
        });
        assertThat(exercises.findByMemberIdAndDateOrderByIdAsc(member.getId(), TODAY)).singleElement().satisfies(record -> {
            assertThat(record.getExerciseName()).isEqualTo("러닝");
            assertThat(record.getDuration()).isEqualTo(35);
            assertThat(record.getCaloriesBurned()).isEqualTo(200);
        });
        assertThat(weights.findByMemberIdAndDateBetweenOrderByDateAsc(member.getId(), TODAY, TODAY))
                .singleElement().satisfies(record -> assertThat(record.getWeight()).isEqualByComparingTo("80"));
        assertThat(rewards.countByMemberIdAndRewardType(member.getId(), RewardType.DAILY_MISSION)).isOne();
        // Completion must leave activity calculations untouched, even with saved health records.
        assertCompletionDidNotCalculateHealthActivity();
        // The existing progress read legitimately calculates a one-day streak from those records.
        var calculated = gamification.progress(member.getId());
        assertThat(calculated.totalXp()).isEqualTo(10);
        assertThat(calculated.currentStreak()).isEqualTo(1);
        assertThat(calculated.longestStreak()).isEqualTo(1);
        assertThat(calculated.lastActiveDate()).isEqualTo(TODAY);
        assertThat(calculated.recentAchievements()).isEmpty();
        verify(selector, times(1)).select(any());
    }

    @Test void actualJwtAuthenticationProtectsCollectionAndCompletionFromMissingOrOtherMemberCredentials() throws Exception {
        Member other = profileMember(); String otherBearer = bearer(other);
        for (MockHttpServletRequestBuilder request : List.of(get(collectionPath(member.getId())), post(collectionPath(member.getId())),
                post(completionPath(member.getId(), 123L)))) {
            mvc.perform(request).andExpect(status().isUnauthorized());
        }
        mvc.perform(post(collectionPath(member.getId())).header(HttpHeaders.AUTHORIZATION, "Bearer invalid-fixture-jwt"))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(collectionPath(member.getId())).header(HttpHeaders.AUTHORIZATION, otherBearer)).andExpect(status().isForbidden());
        mvc.perform(post(collectionPath(member.getId())).header(HttpHeaders.AUTHORIZATION, otherBearer)).andExpect(status().isForbidden());
        assertThat(sets.findByMemberIdAndMissionDate(member.getId(), TODAY)).isEmpty();
        verifyNoInteractions(selector);
        var created = ensure(member.getId(), bearer);
        long itemId = created.path("items").get(0).path("id").asLong();
        mvc.perform(post(completionPath(member.getId(), itemId)).header(HttpHeaders.AUTHORIZATION, otherBearer))
                .andExpect(status().isForbidden());
        mvc.perform(post(completionPath(other.getId(), itemId)).header(HttpHeaders.AUTHORIZATION, otherBearer))
                .andExpect(status().isForbidden());
        assertThat(read(member.getId(), bearer)).isEqualTo(created);
        assertThat(rewards.countByMemberIdAndRewardType(member.getId(), RewardType.DAILY_MISSION)).isZero();
        assertThat(rewards.countByMemberIdAndRewardType(other.getId(), RewardType.DAILY_MISSION)).isZero();
        verify(selector, times(1)).select(any());
    }

    private MissionActionPlanningContext captureOnlyContext() {
        var context = ArgumentCaptor.forClass(MissionActionPlanningContext.class);
        verify(selector, times(1)).select(context.capture());
        return context.getValue();
    }
    private void assertCompletionDidNotCalculateHealthActivity() {
        assertThat(progresses.findByMemberId(member.getId())).get().satisfies(progress -> {
            assertThat(progress.getTotalXp()).isEqualTo(10);
            assertThat(progress.getCurrentStreak()).isZero();
            assertThat(progress.getLongestStreak()).isZero();
            assertThat(progress.getLastActiveDate()).isNull();
            assertThat(progress.getCalculatedOn()).isNull();
        });
    }
    private void assertIdentityFree(MissionActionPlanningContext context, Member owner) throws Exception {
        JsonNode serialized = json.valueToTree(context);
        for (String forbidden : List.of("id", "memberId", "email", "password", "name", "accessToken", "refreshToken"))
            assertThat(serialized.findValues(forbidden)).isEmpty();
        assertThat(json.writeValueAsString(context)).doesNotContain(owner.getEmail(), owner.getName(), owner.getPassword());
    }
    private List<String> defaultCodes(MissionActionPlanningContext context) {
        return policy.defaults(context).stream().filter(action -> action.kind() == MissionKind.PERSONAL)
                .map(MissionActionCandidate::actionCode).toList();
    }
    private JsonNode ensure(Long id, String token) throws Exception { return response(post(collectionPath(id)), token); }
    private JsonNode read(Long id, String token) throws Exception { return response(get(collectionPath(id)), token); }
    private JsonNode complete(Long id, long itemId, String token) throws Exception { return response(post(completionPath(id, itemId)), token); }
    private JsonNode response(MockHttpServletRequestBuilder request, String token) throws Exception {
        return json.readTree(mvc.perform(request.header(HttpHeaders.AUTHORIZATION, token)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
    }
    private static String collectionPath(Long id) { return "/api/members/" + id + "/daily-missions/today/collection"; }
    private static String completionPath(Long id, long itemId) { return "/api/members/" + id + "/daily-missions/items/" + itemId + "/complete"; }
    private String bearer(Member owner) { return "Bearer " + jwt.issueAccessToken(owner.getId()).value(); }
    private Member profileMember() {
        return members.saveAndFlush(new Member("mission-http-" + UUID.randomUUID() + "@example.com", "UNUSED_FIXTURE_PASSWORD_" + UUID.randomUUID(),
                "PII_MEMBER_" + UUID.randomUUID(), Gender.FEMALE, 30, bd("165"), bd("70"), 2000, ActivityLevel.MODERATE));
    }
    private void food(Member owner, LocalDate date, String name, String protein, String carbohydrate, String fat) {
        foods.saveAndFlush(new FoodRecord(owner, date, MealType.LUNCH, name, bd("150"), 900, bd(carbohydrate), bd(protein), bd(fat)));
    }
    private void exercise(Member owner, LocalDate date, String name, int minutes) {
        exercises.saveAndFlush(new ExerciseRecord(owner, date, name, minutes, 200));
    }
    private static List<String> personalCodes(JsonNode collection) {
        var result = new ArrayList<String>();
        for (JsonNode row : collection.path("items")) if ("PERSONAL".equals(row.path("kind").asText())) result.add(row.path("actionCode").asText());
        return result;
    }
    private static JsonNode item(JsonNode collection, String code) {
        for (JsonNode row : collection.path("items")) if (code.equals(row.path("actionCode").asText())) return row;
        throw new AssertionError("Missing expected action: " + code);
    }
    private static BigDecimal bd(String value) { return new BigDecimal(value); }
}
