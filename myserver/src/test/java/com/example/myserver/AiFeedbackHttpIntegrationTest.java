package com.example.myserver;

import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.domain.food.MealType;
import com.example.myserver.dto.ai.AiFeedbackResponse;
import com.example.myserver.dto.exercise.ExerciseRecordRequest;
import com.example.myserver.dto.food.FoodRecordRequest;
import com.example.myserver.dto.member.MemberRequest;
import com.example.myserver.dto.weight.WeightRecordRequest;
import com.example.myserver.service.AiFeedbackGenerator;
import com.example.myserver.service.ExerciseRecordService;
import com.example.myserver.service.FoodRecordService;
import com.example.myserver.service.MemberService;
import com.example.myserver.service.WeightRecordService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class AiFeedbackHttpIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired MemberService members;
    @Autowired WeightRecordService weights;
    @Autowired FoodRecordService foods;
    @Autowired ExerciseRecordService exercises;
    @Autowired Clock clock;
    @MockitoBean AiFeedbackGenerator generator;

    Long memberId;

    @BeforeEach void member() {
        memberId = members.create(new MemberRequest(
                "ai-http@example.com", "password", "AI회원", Gender.OTHER, 30,
                new BigDecimal("170"), new BigDecimal("65"), 2000,
                ActivityLevel.MODERATE)).id();
    }

    @Test void fakeProviderSuccessReturnsFiveFieldContract() throws Exception {
        when(generator.generate(anyString())).thenReturn(new AiFeedbackResponse(
                "최근 기록 요약", "체중 피드백", "식단 피드백", "운동 피드백", "데이터 안내"));

        mvc.perform(post("/api/members/{memberId}/ai-feedback", memberId)
                        .with(asMember(memberId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary").value("최근 기록 요약"))
                .andExpect(jsonPath("$.weightFeedback").value("체중 피드백"))
                .andExpect(jsonPath("$.nutritionFeedback").value("식단 피드백"))
                .andExpect(jsonPath("$.exerciseFeedback").value("운동 피드백"))
                .andExpect(jsonPath("$.dataQualityMessage").value("데이터 안내"));
    }

    @Test void missingMemberRemainsNotFoundWithoutCallingProvider() throws Exception {
        mvc.perform(post("/api/members/{memberId}/ai-feedback", Long.MAX_VALUE)
                        .with(asMember(Long.MAX_VALUE)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.message").value("회원이 존재하지 않습니다."));
        verifyNoInteractions(generator);
    }

    @Test
    void realHttpPathBuildsEveryBoundedContextSectionWithoutIdentityFields() throws Exception {
        LocalDate today = LocalDate.now(clock);
        weights.save(memberId, new WeightRecordRequest(today.minusDays(13), new BigDecimal("70")));
        weights.save(memberId, new WeightRecordRequest(today.minusDays(7), new BigDecimal("69")));
        weights.save(memberId, new WeightRecordRequest(today.minusDays(6), new BigDecimal("68.8")));
        weights.save(memberId, new WeightRecordRequest(today, new BigDecimal("68")));
        foods.create(memberId, food(today.minusDays(7), "이전 음식"));
        foods.create(memberId, food(today, "현재 음식"));
        exercises.create(memberId, new ExerciseRecordRequest(today.minusDays(7), "이전 운동", 10, 50));
        exercises.create(memberId, new ExerciseRecordRequest(today, "현재 운동", 30, 180));
        when(generator.generate(anyString())).thenReturn(new AiFeedbackResponse(
                "최근 기록 요약", "체중 피드백", "식단 피드백", "운동 피드백", "데이터 안내"));

        mvc.perform(post("/api/members/{memberId}/ai-feedback", memberId)
                        .with(asMember(memberId)))
                .andExpect(status().isOk());

        var contextCaptor = org.mockito.ArgumentCaptor.forClass(String.class);
        verify(generator).generate(contextCaptor.capture());
        assertThat(contextCaptor.getValue())
                .contains(
                        "[사용자 프로필]",
                        "[현재 7일 요약]",
                        "기간: " + today.minusDays(6) + " ~ " + today + " (7일)",
                        "[이전 7일 요약]",
                        "기간: " + today.minusDays(13) + " ~ " + today.minusDays(7) + " (7일)",
                        "[기간 비교: 현재 - 이전]",
                        "[현재 7일 일별 흐름]",
                        "[식사 기록 패턴]",
                        "현재 음식 1회",
                        "[운동 종류 패턴]",
                        "현재 운동: 1회 / 30분 / 180kcal")
                .doesNotContain("ai-http@example.com", "AI회원", "password", "null")
                .hasSizeLessThan(10_000);
    }

    private static FoodRecordRequest food(LocalDate date, String name) {
        return new FoodRecordRequest(
                date,
                MealType.LUNCH,
                name,
                BigDecimal.ONE,
                500,
                new BigDecimal("50"),
                new BigDecimal("30"),
                new BigDecimal("10"));
    }
}
