package com.example.myserver;

import com.example.myserver.domain.gamification.RewardType;
import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.domain.member.Member;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.dto.member.MemberProfileRequest;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.repository.RewardEventRepository;
import com.example.myserver.repository.WeightRecordRepository;
import com.example.myserver.service.AiHealthContextService;
import com.example.myserver.service.HealthSummaryService;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class GoalSetupHttpIntegrationTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 9, 28);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MemberRepository members;
    @Autowired WeightRecordRepository weights;
    @Autowired RewardEventRepository rewards;
    @Autowired HealthSummaryService summaries;
    @Autowired AiHealthContextService aiContexts;
    @MockitoBean Clock clock;

    @BeforeEach void freezeClock() {
        when(clock.getZone()).thenReturn(SEOUL);
        when(clock.instant()).thenReturn(TODAY.atTime(12, 0).atZone(SEOUL).toInstant());
    }

    @Test void previewRequiresAuthenticationOwnershipAndExistingMember() throws Exception {
        Member owner = member(false);
        Member other = member(false);
        byte[] body = json.writeValueAsBytes(input());
        mvc.perform(post(previewUrl(owner.getId())).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized());
        mvc.perform(post(previewUrl(owner.getId())).with(asMember(other.getId())).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isForbidden());
        long absent = Long.MAX_VALUE - 9;
        mvc.perform(post(previewUrl(absent)).with(asMember(absent)).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isNotFound());
    }

    @Test void previewIsReadOnlyAndReturnsStableSetupExample() throws Exception {
        Member owner = member(false);
        preview(owner, input()).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.eligible").value(true))
                .andExpect(jsonPath("$.mode").value("LOSE"))
                .andExpect(jsonPath("$.maintenanceCalories").value(2537))
                .andExpect(jsonPath("$.dailyCalorieGoal").value(2240))
                .andExpect(jsonPath("$.dailyCarbohydrateGoalGrams").value(280.0))
                .andExpect(jsonPath("$.dailyProteinGoalGrams").value(112.0))
                .andExpect(jsonPath("$.dailyFatGoalGrams").value(74.7))
                .andExpect(jsonPath("$.estimatedWeeksMin").value(7))
                .andExpect(jsonPath("$.estimatedWeeksMax").value(7))
                .andExpect(jsonPath("$.periodStatus").value("ESTIMATED"));
        assertThat(owner.isProfileCompleted()).isFalse();
        assertThat(owner.getName()).isEqualTo("원래 이름");
        assertThat(owner.getDailyCalorieGoal()).isEqualTo(1); // Compatibility placeholder remains private.
        assertNoMeasurementsOrRewards(owner);
    }

    @Test void previewRequiresEveryInputIncludingExplicitProfessionalConfirmation() throws Exception {
        Member owner = member(false);
        for (String field : new String[]{"gender", "age", "height", "currentWeight", "goalWeight", "activityLevel", "professionalGuidanceRequired"}) {
            ObjectNode body = input();
            body.remove(field);
            preview(owner, body).andExpect(status().isBadRequest());
        }
        preview(owner, input().putNull("professionalGuidanceRequired")).andExpect(status().isBadRequest());
        assertNoMeasurementsOrRewards(owner);
    }

    @Test void validButIneligibleInputsReturn200WithNullNumbersNotFakeZeroes() throws Exception {
        Member owner = member(false);
        for (ObjectNode body : new ObjectNode[]{input().put("age", 17), input().put("gender", "OTHER"),
                input().put("professionalGuidanceRequired", true), input().put("height", 99),
                input().put("currentWeight", 0), input().put("goalWeight", 40)}) {
            JsonNode result = json.readTree(preview(owner, body).andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray());
            assertThat(result.path("eligible").asBoolean()).isFalse();
            assertThat(result.path("periodStatus").asText()).isEqualTo("NOT_ELIGIBLE");
            for (String field : new String[]{"dailyCalorieGoal", "dailyCarbohydrateGoalGrams", "dailyProteinGoalGrams", "dailyFatGoalGrams", "maintenanceCalories", "estimatedWeeksMin", "estimatedWeeksMax"}) {
                assertThat(result.path(field).isNull()).as(field).isTrue();
            }
        }
        assertNoMeasurementsOrRewards(owner);
    }

    @Test void automaticSetupRecalculatesIgnoringClientCalorieAndPropagatesSavedValueToSummaryAndAi() throws Exception {
        Member owner = member(false);
        update(owner, profile().put("dailyCalorieGoal", 9999)).andExpect(status().isOk())
                .andExpect(jsonPath("$.dailyCalorieGoal").value(2240))
                .andExpect(jsonPath("$.profileCompleted").value(true))
                .andExpect(jsonPath("$.currentWeight").value(71.2));
        assertThat(owner.getDailyCalorieGoal()).isEqualTo(2240);
        assertThat(weights.findByMemberIdAndDate(owner.getId(), TODAY)).get()
                .satisfies(weight -> assertThat(weight.getWeight()).isEqualByComparingTo("71.2"));
        assertThat(rewardCount(owner)).isEqualTo(1);
        assertThat(summaries.get(owner.getId(), TODAY, TODAY).nutrition().dailyCalorieGoal()).isEqualTo(2240);
        assertThat(aiContexts.create(owner.getId()).profile().dailyCalorieGoal()).isEqualTo(2240);
    }

    @Test void automaticIneligibleRequestFailsBeforeAnyProfileWeightOrRewardMutation() throws Exception {
        Member owner = member(false);
        update(owner, profile().put("gender", "OTHER")).andExpect(status().isBadRequest());
        assertThat(owner.isProfileCompleted()).isFalse();
        assertThat(owner.getName()).isEqualTo("원래 이름");
        assertThat(owner.getDailyCalorieGoal()).isEqualTo(1);
        assertNoMeasurementsOrRewards(owner);
    }

    @Test void automaticSetupRejectsMissingConfirmationAndStillRequiresInitialWeightAndPositivePlaceholderCalories() throws Exception {
        for (String field : new String[]{"professionalGuidanceRequired", "currentWeight", "dailyCalorieGoal"}) {
            Member owner = member(false);
            ObjectNode body = profile();
            body.remove(field);
            update(owner, body).andExpect(status().isBadRequest());
            assertThat(owner.isProfileCompleted()).isFalse();
            assertNoMeasurementsOrRewards(owner);
        }
        Member owner = member(false);
        update(owner, profile().put("dailyCalorieGoal", 0)).andExpect(status().isBadRequest());
        assertNoMeasurementsOrRewards(owner);
    }

    @Test void existingAutomaticRecalculationReadsLatestNonFutureWeightWithoutCreatingTodaysRecord() throws Exception {
        Member owner = member(true);
        WeightRecord previous = weights.save(new WeightRecord(owner, TODAY.minusDays(3), new BigDecimal("71.2")));
        weights.save(new WeightRecord(owner, TODAY.plusDays(1), new BigDecimal("90")));
        ObjectNode body = profile();
        body.remove("currentWeight");
        update(owner, body).andExpect(status().isOk()).andExpect(jsonPath("$.dailyCalorieGoal").value(2240));
        assertThat(weights.findByMemberIdAndDate(owner.getId(), TODAY)).isEmpty();
        assertThat(weights.findById(previous.getId())).get().satisfies(weight -> assertThat(weight.getWeight()).isEqualByComparingTo("71.2"));
        assertThat(rewardCount(owner)).isZero();
    }

    @Test void automaticRecalculationWithoutAvailableWeightIsAtomicFailure() throws Exception {
        Member owner = member(true);
        ObjectNode body = profile();
        body.remove("currentWeight");
        update(owner, body).andExpect(status().isBadRequest());
        assertThat(owner.getName()).isEqualTo("원래 이름");
        assertThat(owner.getDailyCalorieGoal()).isEqualTo(2000);
        assertNoMeasurementsOrRewards(owner);
    }

    @Test void manualAndLegacyOmittedAutomaticFlagKeepOriginalCalorieAndOptionalWeightSemantics() throws Exception {
        for (Boolean automatic : new Boolean[]{null, false}) {
            Member owner = member(true);
            ObjectNode body = profile().put("gender", "OTHER").put("dailyCalorieGoal", 2101);
            body.remove("currentWeight");
            body.remove("professionalGuidanceRequired");
            if (automatic == null) body.remove("automaticGoals"); else body.put("automaticGoals", automatic);
            update(owner, body).andExpect(status().isOk()).andExpect(jsonPath("$.dailyCalorieGoal").value(2101));
            assertNoMeasurementsOrRewards(owner);
        }
    }

    @Test void legacyEightArgumentConstructorRemainsSourceCompatible() {
        MemberProfileRequest request = new MemberProfileRequest("이름", Gender.OTHER, 30,
                new BigDecimal("170"), null, new BigDecimal("70"), 2000, ActivityLevel.MODERATE);
        assertThat(request.automaticGoals()).isNull();
        assertThat(request.professionalGuidanceRequired()).isNull();
        assertThat(request.dailyCalorieGoal()).isEqualTo(2000);
    }

    @Test void periodReviewRequiredDoesNotPreventSavingOtherwiseEligibleCaloriePlan() throws Exception {
        Member owner = member(false);
        ObjectNode body = profile().put("age", 30).put("height", 180).put("currentWeight", 100).put("goalWeight", 80);
        preview(owner, body).andExpect(status().isOk()).andExpect(jsonPath("$.eligible").value(true))
                .andExpect(jsonPath("$.periodStatus").value("REVIEW_REQUIRED"))
                .andExpect(jsonPath("$.estimatedWeeksMin").doesNotExist());
        update(owner, body).andExpect(status().isOk()).andExpect(jsonPath("$.dailyCalorieGoal").value(2770));
    }

    private Member member(boolean completed) {
        String email = "goal-setup-" + UUID.randomUUID() + "@example.invalid";
        return members.save(completed
                ? new Member(email, "isolated-fixture", "원래 이름", Gender.MALE, 31,
                    new BigDecimal("172"), new BigDecimal("69.5"), 2000, ActivityLevel.MODERATE)
                : new Member(email, "isolated-fixture", "원래 이름"));
    }

    private ObjectNode input() {
        return json.createObjectNode().put("gender", "MALE").put("age", 31).put("height", 172)
                .put("currentWeight", 71.2).put("goalWeight", 69.5).put("activityLevel", "MODERATE")
                .put("professionalGuidanceRequired", false);
    }

    private ObjectNode profile() { return input().put("name", "설정 이름").put("dailyCalorieGoal", 2240).put("automaticGoals", true); }
    private String previewUrl(long id) { return "/api/members/" + id + "/profile/goal-preview"; }
    private ResultActions preview(Member owner, ObjectNode body) throws Exception {
        return mvc.perform(post(previewUrl(owner.getId())).with(asMember(owner.getId()))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body)));
    }
    private ResultActions update(Member owner, ObjectNode body) throws Exception {
        return mvc.perform(patch("/api/members/{memberId}/profile", owner.getId()).with(asMember(owner.getId()))
                .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsBytes(body)));
    }
    private long rewardCount(Member owner) { return rewards.countByMemberIdAndRewardType(owner.getId(), RewardType.WEIGHT_RECORDED); }
    private void assertNoMeasurementsOrRewards(Member owner) {
        assertThat(weights.findByMemberIdAndDateBetweenOrderByDateAsc(owner.getId(), TODAY.minusYears(1), TODAY.plusYears(1))).isEmpty();
        assertThat(rewardCount(owner)).isZero();
    }
}
