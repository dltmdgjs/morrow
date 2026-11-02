package com.example.myserver;

import com.example.myserver.domain.food.FoodMaster;
import com.example.myserver.domain.food.FoodUnit;
import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.dto.member.MemberRequest;
import com.example.myserver.repository.FoodMasterRepository;
import com.example.myserver.repository.FoodRecordRepository;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.service.MemberService;
import jakarta.persistence.EntityManagerFactory;
import java.math.BigDecimal;
import java.util.List;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class FoodMasterBatchQueryBudgetIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired MemberService members;
    @Autowired FoodMasterRepository masters;
    @Autowired FoodRecordRepository records;
    @Autowired MemberRepository memberRepository;
    @Autowired EntityManagerFactory entityManagerFactory;
    @Autowired org.springframework.jdbc.core.JdbcTemplate jdbc;
    Long createdMemberId;
    List<Long> createdMasterIds = List.of();

    @AfterEach
    void cleanUp() {
        if (createdMemberId != null) {
            records.deleteAll(records.findByMemberIdAndDateOrderByIdAsc(
                    createdMemberId, java.time.LocalDate.of(2026, 8, 25)));
        }
        if (!createdMasterIds.isEmpty()) masters.deleteAllById(createdMasterIds);
        if (createdMemberId != null) {
            jdbc.update("delete from reward_events where member_id=?", createdMemberId);
            jdbc.update("delete from member_achievements where member_id=?", createdMemberId);
            jdbc.update("delete from member_progress where member_id=?", createdMemberId);
            memberRepository.deleteById(createdMemberId);
        }
    }

    @Test
    void batchUsesTwoFoodSelectsAndFixedGamificationBudgetIndependentOfItemCount() throws Exception {
        Long memberId = members.create(new MemberRequest(
                "batch-query@example.com", "password", "배치쿼리회원", Gender.OTHER, 30,
                new BigDecimal("170"), new BigDecimal("65"), 2000,
                ActivityLevel.MODERATE)).id();
        createdMemberId = memberId;
        List<FoodMaster> saved = masters.saveAll(List.of(
                master(9101, "배치쿼리A"), master(9102, "배치쿼리B"), master(9103, "배치쿼리C")));
        createdMasterIds = saved.stream().map(FoodMaster::getId).toList();
        masters.flush();

        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        boolean previouslyEnabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        String items = saved.stream()
                .map(master -> "{\"foodMasterId\":" + master.getId() + ",\"amount\":100}")
                .collect(java.util.stream.Collectors.joining(","));
        try {
            mvc.perform(post("/api/members/{memberId}/foods/from-master/batch", memberId)
                            .with(asMember(memberId))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"date\":\"2026-08-25\",\"mealType\":\"DINNER\",\"items\":["
                                    + items + "]}"))
                    .andExpect(status().isCreated());

            assertThat(statistics.getEntityInsertCount())
                    .as("three foods plus lazy progress, daily reward, FIRST_RECORD")
                    .isEqualTo(6);
            assertThat(statistics.getPrepareStatementCount() - statistics.getEntityInsertCount()
                    - statistics.getEntityUpdateCount())
                    .as("member lock + batched masters + six fixed gamification lookups + one record-feedback existence query")
                    .isEqualTo(9);
        } finally {
            statistics.setStatisticsEnabled(previouslyEnabled);
        }
    }

    private static FoodMaster master(long row, String name) {
        return new FoodMaster(
                "batch-query", row, name, name.toLowerCase(java.util.Locale.ROOT),
                new BigDecimal("100"), FoodUnit.G, new BigDecimal("100"),
                new BigDecimal("100"), new BigDecimal("20"), new BigDecimal("10"),
                new BigDecimal("5"), null, null, null);
    }
}
