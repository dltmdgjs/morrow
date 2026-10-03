package com.example.myserver;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.example.myserver.repository.*;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class MemberHttpIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper objectMapper;
    @Autowired MemberRepository members;
    @Autowired WeightRecordRepository weights;

    @Test
    void signupProfileLoginAndEmptyDailyRecordFlow() throws Exception {
        String signupResponse = mvc.perform(post("/api/auth/signup")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"test@test.com","password":"password1","name":"테스트"}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.refreshToken").isNotEmpty())
                .andExpect(jsonPath("$.accessTokenExpiresAt").isNotEmpty())
                .andExpect(jsonPath("$.refreshTokenExpiresAt").isNotEmpty())
                .andExpect(jsonPath("$.member.id").isNumber())
                .andExpect(jsonPath("$.member.profileCompleted").value(false))
                .andReturn().getResponse().getContentAsString();

        Long memberId = members.findByEmail("test@test.com").orElseThrow().getId();
        JsonNode signupJson = objectMapper.readTree(signupResponse);
        assertThat(signupJson.path("member").path("id").asLong()).isEqualTo(memberId);
        String signupAccessToken = signupJson.path("accessToken").asText();

        mvc.perform(patch("/api/members/{memberId}/profile", memberId)
                        .header("Authorization", "Bearer " + signupAccessToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"name":"테스트","gender":"MALE","age":30,"height":175.0,
                                 "currentWeight":70.5,"goalWeight":65.0,"dailyCalorieGoal":2000,
                                 "activityLevel":"MODERATE"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.profileCompleted").value(true))
                .andExpect(jsonPath("$.currentWeight").value(70.5));

        assertThat(weights.findByMemberIdAndDate(memberId, LocalDate.now())).isPresent();

        String loginResponse = mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"email":"test@test.com","password":"password1"}
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.member.id").value(memberId))
                .andExpect(jsonPath("$.member.profileCompleted").value(true))
                .andReturn().getResponse().getContentAsString();
        String loginAccessToken = objectMapper.readTree(loginResponse).path("accessToken").asText();

        mvc.perform(get("/api/members/{memberId}/daily-records", memberId)
                        .header("Authorization", "Bearer " + loginAccessToken)
                        .queryParam("date", LocalDate.now().plusDays(1).toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.weight").doesNotExist())
                .andExpect(jsonPath("$.nutritionSummary.totalCalories").value(0))
                .andExpect(jsonPath("$.foods").isEmpty())
                .andExpect(jsonPath("$.exercises").isEmpty());
    }

    @Test
    void duplicateEmailReturnsConflictAndBadLoginReturnsUnauthorized() throws Exception {
        String body = "{\"email\":\"dup@test.com\",\"password\":\"password1\",\"name\":\"중복\"}";
        mvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated());
        mvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.message").value("이미 사용 중인 이메일입니다."));
        mvc.perform(post("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"dup@test.com\",\"password\":\"wrong\"}"))
                .andExpect(status().isUnauthorized());
    }
}
