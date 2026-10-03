package com.example.myserver;

import com.example.myserver.domain.gamification.RewardType;
import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.domain.member.Member;
import com.example.myserver.domain.weight.WeightRecord;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.repository.RewardEventRepository;
import com.example.myserver.repository.WeightRecordRepository;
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
import org.springframework.transaction.annotation.Transactional;

import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Backward compatibility and record-integrity coverage for optional profile weight. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class MemberProfileWeightHttpIntegrationTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 9, 28);
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired MemberRepository members;
    @Autowired WeightRecordRepository weights;
    @Autowired RewardEventRepository rewards;
    @MockitoBean Clock clock;

    @BeforeEach void freezeClock() {
        when(clock.getZone()).thenReturn(SEOUL);
        when(clock.instant()).thenReturn(TODAY.atTime(12, 0).atZone(SEOUL).toInstant());
    }

    @Test void incompleteProfileStillRequiresWeightForBothOmittedAndExplicitNull() throws Exception {
        Member member = member(false);
        for (boolean explicitNull : new boolean[]{false, true}) {
            ObjectNode body = profile();
            if (explicitNull) body.putNull("currentWeight");
            mvc.perform(patch("/api/members/{memberId}/profile", member.getId())
                            .with(asMember(member.getId())).contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsBytes(body)))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.message").value("첫 프로필 설정에는 현재 체중이 필요합니다."));
            assertThat(member.isProfileCompleted()).isFalse();
            assertThat(member.getName()).isEqualTo("원래 이름");
            assertThat(records(member)).isEmpty();
            assertThat(rewardCount(member)).isZero();
        }
    }

    @Test void existingProfileOmittedOrNullWeightDoesNotCopyHistoricalWeightIntoToday() throws Exception {
        Member member = member(true);
        WeightRecord previous = weights.save(new WeightRecord(member, TODAY.minusDays(1), new BigDecimal("71.5")));
        for (boolean explicitNull : new boolean[]{false, true}) {
            ObjectNode body = profile();
            if (explicitNull) body.putNull("currentWeight");
            update(member, body).andExpect(jsonPath("$.currentWeight").value(71.5));
            assertThat(member.getName()).isEqualTo("수정 이름");
            assertThat(member.getGoalWeight()).isEqualByComparingTo("68");
            assertThat(weights.findByMemberIdAndDate(member.getId(), TODAY)).isEmpty();
            assertThat(records(member)).singleElement().satisfies(record -> {
                assertThat(record.getId()).isEqualTo(previous.getId());
                assertThat(record.getDate()).isEqualTo(TODAY.minusDays(1));
                assertThat(record.getWeight()).isEqualByComparingTo("71.5");
            });
            assertThat(rewardCount(member)).isZero();
        }
    }

    @Test void profileOnlyEditPreservesExistingTodayWeightAndDoesNotAwardXp() throws Exception {
        Member member = member(true);
        WeightRecord existing = weights.save(new WeightRecord(member, TODAY, new BigDecimal("70.8")));
        update(member, profile().putNull("currentWeight"))
                .andExpect(jsonPath("$.currentWeight").value(70.8));
        assertThat(records(member)).singleElement().satisfies(record -> {
            assertThat(record.getId()).isEqualTo(existing.getId());
            assertThat(record.getWeight()).isEqualByComparingTo("70.8");
        });
        assertThat(rewardCount(member)).isZero();
    }

    @Test void explicitWeightKeepsLegacyUpsertIncludingSameValueAsHistoricalRecord() throws Exception {
        Member member = member(true);
        weights.save(new WeightRecord(member, TODAY.minusDays(1), new BigDecimal("71.5")));
        update(member, profile().put("currentWeight", 71.5))
                .andExpect(jsonPath("$.currentWeight").value(71.5));
        Long todayId = weights.findByMemberIdAndDate(member.getId(), TODAY).orElseThrow().getId();
        update(member, profile().put("currentWeight", 70.9))
                .andExpect(jsonPath("$.currentWeight").value(70.9));
        assertThat(weights.findByMemberIdAndDate(member.getId(), TODAY)).get().satisfies(record -> {
            assertThat(record.getId()).isEqualTo(todayId);
            assertThat(record.getWeight()).isEqualByComparingTo("70.9");
        });
        assertThat(records(member)).hasSize(2);
        assertThat(rewardCount(member)).isEqualTo(1);
    }

    @Test void explicitWeightStillCompletesNewProfileAndCreatesInitialMeasurement() throws Exception {
        Member member = member(false);
        update(member, profile().put("currentWeight", 71.5))
                .andExpect(jsonPath("$.currentWeight").value(71.5));
        assertThat(member.isProfileCompleted()).isTrue();
        assertThat(records(member)).singleElement().satisfies(record ->
                assertThat(record.getDate()).isEqualTo(TODAY));
        assertThat(rewardCount(member)).isEqualTo(1);
    }

    @Test void explicitNonPositiveWeightStillFailsBeanValidation() throws Exception {
        Member member = member(true);
        for (double value : new double[]{0, -1}) {
            mvc.perform(patch("/api/members/{memberId}/profile", member.getId())
                            .with(asMember(member.getId())).contentType(MediaType.APPLICATION_JSON)
                            .content(json.writeValueAsBytes(profile().put("currentWeight", value))))
                    .andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.errors.currentWeight").isNotEmpty());
        }
        assertThat(records(member)).isEmpty();
    }

    @Test void completedProfileWithoutMeasurementsCanBeEditedWithoutInventingWeight() throws Exception {
        Member member = member(true);
        update(member, profile()).andExpect(jsonPath("$.currentWeight").doesNotExist());
        assertThat(records(member)).isEmpty();
        assertThat(rewardCount(member)).isZero();
    }

    private org.springframework.test.web.servlet.ResultActions update(Member member, ObjectNode body) throws Exception {
        return mvc.perform(patch("/api/members/{memberId}/profile", member.getId())
                        .with(asMember(member.getId())).contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(body)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.profileCompleted").value(true));
    }

    private Member member(boolean completed) {
        String email = "profile-weight-" + UUID.randomUUID() + "@example.invalid";
        return members.save(completed
                ? new Member(email, "isolated-test-fixture", "원래 이름", Gender.OTHER, 30,
                    new BigDecimal("170"), new BigDecimal("70"), 2000, ActivityLevel.MODERATE)
                : new Member(email, "isolated-test-fixture", "원래 이름"));
    }

    private ObjectNode profile() {
        return json.createObjectNode().put("name", "수정 이름").put("gender", "OTHER").put("age", 31)
                .put("height", 170).put("goalWeight", 68).put("dailyCalorieGoal", 2100)
                .put("activityLevel", "LIGHT");
    }

    private java.util.List<WeightRecord> records(Member member) {
        return weights.findByMemberIdAndDateBetweenOrderByDateAsc(member.getId(), TODAY.minusDays(2), TODAY);
    }

    private long rewardCount(Member member) {
        return rewards.countByMemberIdAndRewardType(member.getId(), RewardType.WEIGHT_RECORDED);
    }
}
