package com.example.myserver.security;

import com.example.myserver.domain.member.Member;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.service.FoodVisionAnalyzer;
import com.example.myserver.service.FoodVisionMatchService;
import com.example.myserver.service.FoodVisionImageValidator;
import com.example.myserver.support.TestImageFixtures;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.core.env.Environment;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class FoodVisionSecurityIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired MemberRepository members;
    @Autowired EntityManager entityManager;
    @Autowired EntityManagerFactory entityManagerFactory;
    @Autowired Environment environment;
    @MockitoBean FoodVisionAnalyzer analyzer;
    @MockitoBean FoodVisionImageValidator imageValidator;
    @MockitoBean FoodVisionMatchService matcher;

    @Test
    void unauthenticatedMultipartStopsBeforeQueriesImageProviderOrMatcher() throws Exception {
        Statistics statistics = enableAndClearStatistics();
        try {
            mvc.perform(multipart("/api/members/1/food-vision/analyze")
                            .file(image()))
                    .andExpect(status().isUnauthorized())
                    .andExpect(jsonPath("$.status").value(401));

            assertThat(statistics.getPrepareStatementCount()).isZero();
            verifyNoInteractions(imageValidator, analyzer, matcher);
        } finally {
            statistics.setStatisticsEnabled(false);
        }
    }

    @Test
    void differentMemberMultipartStopsBeforeQueriesImageProviderOrMatcher() throws Exception {
        Member authenticated = members.save(new Member(
                "vision-security-auth@example.com", "bcrypt-placeholder", "인증회원"));
        Member requested = members.save(new Member(
                "vision-security-other@example.com", "bcrypt-placeholder", "다른회원"));
        entityManager.flush();
        entityManager.clear();
        Statistics statistics = enableAndClearStatistics();
        try {
            mvc.perform(multipart("/api/members/{memberId}/food-vision/analyze", requested.getId())
                            .file(image())
                            .with(asMember(authenticated.getId())))
                    .andExpect(status().isForbidden())
                    .andExpect(jsonPath("$.status").value(403));

            assertThat(statistics.getPrepareStatementCount()).isZero();
            verifyNoInteractions(imageValidator, analyzer, matcher);
        } finally {
            statistics.setStatisticsEnabled(false);
        }
    }

    @Test
    void multipartResolutionIsLazyAndLimitsAreExplicit() {
        assertThat(environment.getProperty("spring.servlet.multipart.resolve-lazily", Boolean.class))
                .isTrue();
        assertThat(environment.getProperty("spring.servlet.multipart.max-file-size"))
                .isEqualTo("10MB");
        assertThat(environment.getProperty("spring.servlet.multipart.max-request-size"))
                .isEqualTo("11MB");
    }

    private Statistics enableAndClearStatistics() {
        Statistics statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
        return statistics;
    }

    private static MockMultipartFile image() {
        return new MockMultipartFile("image", "private-name.png", "image/png",
                TestImageFixtures.png());
    }
}
