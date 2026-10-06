package com.example.myserver;

import com.example.myserver.domain.food.FoodMaster;
import com.example.myserver.domain.food.FoodUnit;
import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.dto.foodvision.FoodVisionAnalysis;
import com.example.myserver.dto.foodvision.FoodVisionConfidence;
import com.example.myserver.dto.foodvision.FoodVisionDetection;
import com.example.myserver.dto.member.MemberRequest;
import com.example.myserver.repository.FoodMasterRepository;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.service.FoodVisionAnalyzer;
import com.example.myserver.service.MemberService;
import com.example.myserver.support.TestImageFixtures;
import jakarta.persistence.EntityManagerFactory;
import java.math.BigDecimal;
import java.util.List;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.junit.jupiter.api.AfterEach;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
class FoodVisionTransactionAndQueryBudgetIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired MemberService members;
    @Autowired FoodMasterRepository masters;
    @Autowired MemberRepository memberRepository;
    @Autowired EntityManagerFactory entityManagerFactory;
    @MockitoBean FoodVisionAnalyzer analyzer;
    Long createdMemberId;
    List<Long> createdMasterIds = List.of();

    @AfterEach
    void cleanUp() {
        if (!createdMasterIds.isEmpty()) masters.deleteAllById(createdMasterIds);
        if (createdMemberId != null) memberRepository.deleteById(createdMemberId);
    }

    @Test
    void providerRunsOutsideTransactionThenDetectionsUseTwoBoundedReadQueriesEachAndNoMutations()
            throws Exception {
        Long memberId = members.create(new MemberRequest(
                "vision-query@example.com", "password", "쿼리회원", Gender.OTHER, 30,
                new BigDecimal("170"), new BigDecimal("65"), 2000,
                ActivityLevel.MODERATE)).id();
        createdMemberId = memberId;
        List<FoodMaster> savedMasters = masters.saveAll(List.of(
                master(8001, "사진쿼리음식A", "사진쿼리음식a"),
                master(8002, "사진쿼리음식B", "사진쿼리음식b"),
                master(8003, "사진쿼리음식C", "사진쿼리음식c")));
        createdMasterIds = savedMasters.stream().map(FoodMaster::getId).toList();
        masters.flush();

        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        boolean previouslyEnabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        when(analyzer.analyze(any())).thenAnswer(invocation -> {
            assertThat(TransactionSynchronizationManager.isActualTransactionActive()).isFalse();
            assertThat(statistics.getPrepareStatementCount()).isZero();
            return new FoodVisionAnalysis(List.of(
                    new FoodVisionDetection("사진쿼리음식A", FoodVisionConfidence.HIGH),
                    new FoodVisionDetection("사진쿼리음식B", FoodVisionConfidence.MEDIUM),
                    new FoodVisionDetection("사진쿼리음식C", FoodVisionConfidence.LOW)));
        });

        try {
            mvc.perform(multipart("/api/members/{memberId}/food-vision/analyze", memberId)
                            .file(new MockMultipartFile("image", "food.png", "image/png",
                                    TestImageFixtures.png()))
                            .with(asMember(memberId)))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.detections.length()").value(3))
                    .andExpect(jsonPath("$.detections[0].candidates[0].name")
                            .value("사진쿼리음식A"));

            // Each search validates the fixed reviewed duplicate keys, then queries
            // visible results with the LIMIT applied after exclusion. No per-result lookup.
            assertThat(statistics.getPrepareStatementCount()).isEqualTo(6);
            assertThat(statistics.getEntityInsertCount()).isZero();
            assertThat(statistics.getEntityUpdateCount()).isZero();
            assertThat(statistics.getEntityDeleteCount()).isZero();
        } finally {
            statistics.setStatisticsEnabled(previouslyEnabled);
        }
    }

    private static FoodMaster master(long row, String name, String searchName) {
        return new FoodMaster(
                "vision-query", row, name, searchName, new BigDecimal("100"), FoodUnit.G,
                new BigDecimal("100"), new BigDecimal("100"), new BigDecimal("20"),
                new BigDecimal("10"), new BigDecimal("5"), null, null, null);
    }
}
