package com.example.myserver;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.myserver.domain.food.FoodMaster;
import com.example.myserver.domain.food.FoodUnit;
import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.dto.member.MemberRequest;
import com.example.myserver.repository.FoodMasterRepository;
import com.example.myserver.service.MemberService;
import java.math.BigDecimal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class FoodMasterHttpIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired FoodMasterRepository masters;
    @Autowired MemberService members;

    Long memberId;
    Long otherId;
    FoodMaster master;

    @BeforeEach
    void setUp() {
        memberId = member("food-http@example.com", "HTTP회원");
        otherId = member("food-http-other@example.com", "다른회원");
        master = masters.save(complete(100, "닭가슴살", "닭가슴살"));
    }

    @Test
    void searchContractReturnsCompleteFoodAndRejectsInvalidKeywords() throws Exception {
        mvc.perform(get("/api/foods/search").with(asMember(memberId)).param("keyword", " 닭 가슴 살 "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("닭가슴살"))
                .andExpect(jsonPath("$[0].baseUnit").value("g"))
                .andExpect(jsonPath("$[0].servingWeight").value(100))
                .andExpect(jsonPath("$[0].nutritionComplete").value(true));

        mvc.perform(get("/api/foods/search").with(asMember(memberId)).param("keyword", "   "))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/foods/search").with(asMember(memberId)).param("keyword", "가".repeat(101)))
                .andExpect(status().isBadRequest());
    }

    @Test
    void searchTreatsLikeWildcardsLiterallyAndLimitsResults() throws Exception {
        masters.save(complete(101, "100%주스", "100%주스"));
        masters.save(complete(102, "1000주스", "1000주스"));
        for (int i = 0; i < 25; i++) {
            masters.save(complete(200 + i, "테스트음식" + i, "테스트음식" + i));
        }

        mvc.perform(get("/api/foods/search").with(asMember(memberId)).param("keyword", "%"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("100%주스"))
                .andExpect(jsonPath("$.length()").value(1));
        mvc.perform(get("/api/foods/search").with(asMember(memberId)).param("keyword", "테스트음식"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(20));
    }

    @Test
    void createCalculatesNutritionAndSameFoodUpdateScalesItsSavedSnapshot() throws Exception {
        String createResponse = mvc.perform(post("/api/members/{memberId}/foods/from-master", memberId)
                        .with(asMember(memberId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(master.getId(), "150")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.foodName").value("닭가슴살"))
                .andExpect(jsonPath("$.calories").value(248))
                .andExpect(jsonPath("$.protein").value(46.5))
                .andExpect(jsonPath("$.foodMasterId").value(master.getId()))
                .andExpect(jsonPath("$.amountUnit").value("g"))
                .andReturn().getResponse().getContentAsString();
        long recordId = new com.fasterxml.jackson.databind.ObjectMapper()
                .readTree(createResponse).get("id").asLong();

        mvc.perform(put("/api/members/{memberId}/foods/{id}/from-master", memberId, recordId)
                        .with(asMember(memberId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(master.getId(), "200")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.calories").value(331))
                .andExpect(jsonPath("$.protein").value(62));

        mvc.perform(put("/api/members/{memberId}/foods/{id}/from-master", otherId, recordId)
                        .with(asMember(otherId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(master.getId(), "100")))
                .andExpect(status().isNotFound());
    }

    @Test
    void createRejectsInvalidAmountAndMissingOrIncompleteMaster() throws Exception {
        FoodMaster incomplete = masters.save(new FoodMaster(
                "http-test", 999, "불완전", "불완전", new BigDecimal("100"), FoodUnit.G,
                new BigDecimal("100"), new BigDecimal("100"), null, BigDecimal.ONE,
                BigDecimal.ONE, null, null, null));

        mvc.perform(post("/api/members/{memberId}/foods/from-master", memberId)
                        .with(asMember(memberId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(master.getId(), "0")))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/api/members/{memberId}/foods/from-master", memberId)
                        .with(asMember(memberId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(999_999L, "100")))
                .andExpect(status().isNotFound());
        mvc.perform(post("/api/members/{memberId}/foods/from-master", memberId)
                        .with(asMember(memberId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(incomplete.getId(), "100")))
                .andExpect(status().isNotFound());
    }

    private static String body(long foodMasterId, String amount) {
        return """
                {"date":"2026-08-12","mealType":"LUNCH","foodMasterId":%d,"amount":%s}
                """.formatted(foodMasterId, amount);
    }

    private Long member(String email, String name) {
        return members.create(new MemberRequest(
                email, "password", name, Gender.FEMALE, 30, new BigDecimal("165"),
                new BigDecimal("55"), 1800, ActivityLevel.LIGHT)).id();
    }

    private static FoodMaster complete(long row, String name, String searchName) {
        return new FoodMaster(
                "http-test", row, name, searchName, new BigDecimal("100"), FoodUnit.G,
                new BigDecimal("100"), new BigDecimal("165"), BigDecimal.ZERO,
                new BigDecimal("31"), new BigDecimal("3.6"), null, null, null);
    }
}
