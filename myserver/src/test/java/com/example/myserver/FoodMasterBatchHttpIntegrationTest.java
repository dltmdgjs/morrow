package com.example.myserver;

import com.example.myserver.domain.food.FoodMaster;
import com.example.myserver.domain.food.FoodUnit;
import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.dto.member.MemberRequest;
import com.example.myserver.repository.FoodMasterRepository;
import com.example.myserver.repository.FoodRecordRepository;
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

import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class FoodMasterBatchHttpIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired MemberService members;
    @Autowired FoodMasterRepository masters;
    @Autowired FoodRecordRepository records;

    Long memberId;
    FoodMaster rice;
    FoodMaster kimchi;

    @BeforeEach
    void setUp() {
        memberId = members.create(new MemberRequest(
                "food-batch@example.com", "password", "배치회원", Gender.OTHER, 30,
                new BigDecimal("170"), new BigDecimal("65"), 2000,
                ActivityLevel.MODERATE)).id();
        rice = masters.save(master(9001, "현미밥", "현미밥", "165", "35", "3", "1"));
        kimchi = masters.save(master(9002, "배추김치", "배추김치", "30", "5", "2", "0.5"));
    }

    @Test
    void genericBatchCreatesAllItemsAtomicallyWithServerCalculatedNutrition() throws Exception {
        mvc.perform(post("/api/members/{memberId}/foods/from-master/batch", memberId)
                        .with(asMember(memberId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(rice.getId(), "150", kimchi.getId(), "50")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].date").value("2026-08-25"))
                .andExpect(jsonPath("$[0].mealType").value("LUNCH"))
                .andExpect(jsonPath("$[0].foodMasterId").value(rice.getId()))
                .andExpect(jsonPath("$[0].amount").value(150))
                .andExpect(jsonPath("$[0].calories").value(248))
                .andExpect(jsonPath("$[0].carbohydrate").value(52.5))
                .andExpect(jsonPath("$[0].protein").value(4.5))
                .andExpect(jsonPath("$[0].recordFeedback.kind").value("SAVED"))
                .andExpect(jsonPath("$[0].recordFeedback.recordDate").value("2026-08-25"))
                .andExpect(jsonPath("$[1].foodMasterId").value(kimchi.getId()))
                .andExpect(jsonPath("$[1].recordFeedback").doesNotExist())
                .andExpect(jsonPath("$[1].calories").value(15));

        assertThat(records.findByMemberIdAndDateOrderByIdAsc(
                memberId, java.time.LocalDate.of(2026, 8, 25))).hasSize(2);
    }

    @Test
    void missingMasterRollsBackWholeBatchBeforeAnyInsert() throws Exception {
        mvc.perform(post("/api/members/{memberId}/foods/from-master/batch", memberId)
                        .with(asMember(memberId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body(rice.getId(), "100", Long.MAX_VALUE, "100")))
                .andExpect(status().isNotFound());

        assertThat(records.findByMemberIdAndDateOrderByIdAsc(
                memberId, java.time.LocalDate.of(2026, 8, 25))).isEmpty();
    }

    @Test
    void batchValidatesOneToTenItemsAndEachAmount() throws Exception {
        mvc.perform(post("/api/members/{memberId}/foods/from-master/batch", memberId)
                        .with(asMember(memberId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"date":"2026-08-25","mealType":"LUNCH","items":[]}
                                """))
                .andExpect(status().isBadRequest());

        String eleven = java.util.stream.IntStream.range(0, 11)
                .mapToObj(index -> "{\"foodMasterId\":" + rice.getId() + ",\"amount\":100}")
                .collect(java.util.stream.Collectors.joining(","));
        mvc.perform(post("/api/members/{memberId}/foods/from-master/batch", memberId)
                        .with(asMember(memberId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"date\":\"2026-08-25\",\"mealType\":\"LUNCH\",\"items\":["
                                + eleven + "]}"))
                .andExpect(status().isBadRequest());

        mvc.perform(post("/api/members/{memberId}/foods/from-master/batch", memberId)
                        .with(asMember(memberId))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"date":"2026-08-25","mealType":"LUNCH",
                                 "items":[{"foodMasterId":%d,"amount":0}]}
                                """.formatted(rice.getId())))
                .andExpect(status().isBadRequest());
    }

    private static String body(long firstId, String firstAmount, long secondId, String secondAmount) {
        return """
                {"date":"2026-08-25","mealType":"LUNCH","items":[
                  {"foodMasterId":%d,"amount":%s},
                  {"foodMasterId":%d,"amount":%s}
                ]}
                """.formatted(firstId, firstAmount, secondId, secondAmount);
    }

    private static FoodMaster master(
            long row, String name, String searchName, String calories, String carbohydrate,
            String protein, String fat) {
        return new FoodMaster(
                "food-batch", row, name, searchName, new BigDecimal("100"), FoodUnit.G,
                new BigDecimal("100"), new BigDecimal(calories), new BigDecimal(carbohydrate),
                new BigDecimal(protein), new BigDecimal(fat), null, null, null);
    }
}
