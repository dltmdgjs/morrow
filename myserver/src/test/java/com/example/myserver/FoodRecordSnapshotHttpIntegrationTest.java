package com.example.myserver;

import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.myserver.domain.food.FoodMaster;
import com.example.myserver.domain.food.FoodRecord;
import com.example.myserver.domain.food.FoodUnit;
import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.dto.member.MemberRequest;
import com.example.myserver.repository.FoodMasterRepository;
import com.example.myserver.repository.FoodRecordRepository;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.service.MemberService;
import java.math.BigDecimal;
import java.time.LocalDate;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** Synthetic H2 fixtures only; the production catalog and saved records are never touched. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class FoodRecordSnapshotHttpIntegrationTest {
    private static final LocalDate DATE = LocalDate.of(2026, 10, 6);
    @Autowired MockMvc mvc;
    @Autowired FoodMasterRepository masters;
    @Autowired FoodRecordRepository records;
    @Autowired MemberRepository memberRepository;
    @Autowired MemberService members;
    private Long memberId;
    private FoodMaster master;
    private FoodRecord record;

    @BeforeEach
    void setUp() {
        memberId = members.create(new MemberRequest("food-snapshot-http@example.com", "password", "기록 회원",
                Gender.OTHER, 30, decimal("170"), decimal("65"), 2000, ActivityLevel.LIGHT)).id();
        master = masters.save(master(1, "과거 음식"));
        record = records.save(new FoodRecord(memberRepository.findById(memberId).orElseThrow(), DATE,
                MealType.LUNCH, master, FoodUnit.ML, decimal("150"), 248,
                decimal("30"), decimal("46.5"), decimal("5.4")));
    }

    @Test
    void omittedRefreshFlagPreservesHistoryEvenAfterTheCurrentMasterBecomesIncomplete() throws Exception {
        master.reviseNutrition(decimal("999"), null, decimal("77"), decimal("66"), null, null, null);
        masters.flush();

        mvc.perform(put("/api/members/{memberId}/foods/{id}/from-master", memberId, record.getId())
                        .with(asMember(memberId)).contentType(MediaType.APPLICATION_JSON)
                        .content(body(master.getId(), "150", "")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.date").value("2026-10-07"))
                .andExpect(jsonPath("$.mealType").value("DINNER"))
                .andExpect(jsonPath("$.foodName").value("과거 음식"))
                .andExpect(jsonPath("$.amountUnit").value("ml"))
                .andExpect(jsonPath("$.calories").value(248))
                .andExpect(jsonPath("$.carbohydrate").value(30))
                .andExpect(jsonPath("$.protein").value(46.5))
                .andExpect(jsonPath("$.fat").value(5.4));
    }

    @Test
    void falseRefreshFlagScalesTheSavedSnapshotRatherThanTheCurrentMaster() throws Exception {
        master.reviseNutrition(decimal("999"), null, decimal("77"), decimal("66"), null, null, null);
        masters.flush();

        mvc.perform(put("/api/members/{memberId}/foods/{id}/from-master", memberId, record.getId())
                        .with(asMember(memberId)).contentType(MediaType.APPLICATION_JSON)
                        .content(body(master.getId(), "200", ",\"useCurrentMaster\":false")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.amountUnit").value("ml"))
                .andExpect(jsonPath("$.calories").value(331))
                .andExpect(jsonPath("$.carbohydrate").value(40))
                .andExpect(jsonPath("$.protein").value(62))
                .andExpect(jsonPath("$.fat").value(7.2));
    }

    @Test
    void explicitRefreshUsesCurrentMasterNutritionWhileKeepingTheRecordIdentity() throws Exception {
        master.reviseNutrition(decimal("250"), decimal("40"), decimal("15"), decimal("9"), null, null, null);
        masters.flush();

        mvc.perform(put("/api/members/{memberId}/foods/{id}/from-master", memberId, record.getId())
                        .with(asMember(memberId)).contentType(MediaType.APPLICATION_JSON)
                        .content(body(master.getId(), "150", ",\"useCurrentMaster\":true")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(record.getId()))
                .andExpect(jsonPath("$.foodMasterId").value(master.getId()))
                .andExpect(jsonPath("$.calories").value(375))
                .andExpect(jsonPath("$.carbohydrate").value(60))
                .andExpect(jsonPath("$.protein").value(22.5))
                .andExpect(jsonPath("$.fat").value(13.5));
    }

    @Test
    void explicitRefreshOfAnIncompleteMasterFailsWithoutOverwritingHistory() throws Exception {
        master.reviseNutrition(decimal("999"), null, decimal("77"), decimal("66"), null, null, null);
        masters.flush();

        mvc.perform(put("/api/members/{memberId}/foods/{id}/from-master", memberId, record.getId())
                        .with(asMember(memberId)).contentType(MediaType.APPLICATION_JSON)
                        .content(body(master.getId(), "200", ",\"useCurrentMaster\":true")))
                .andExpect(status().isNotFound());

        assertThat(record.getDate()).isEqualTo(DATE);
        assertThat(record.getAmount()).isEqualByComparingTo("150");
        assertThat(record.getCalories()).isEqualTo(248);
        assertThat(record.getAmountUnit()).isEqualTo(FoodUnit.ML);
    }

    private static String body(Long masterId, String amount, String refresh) {
        return "{\"date\":\"2026-10-07\",\"mealType\":\"DINNER\",\"foodMasterId\":" + masterId
                + ",\"amount\":" + amount + refresh + "}";
    }

    private static FoodMaster master(long sourceRow, String name) {
        return new FoodMaster("snapshot-http-fixture", sourceRow, name, name.replace(" ", ""),
                decimal("100"), FoodUnit.ML, decimal("100"), decimal("165"), decimal("20"),
                decimal("31"), decimal("3.6"), null, null, null);
    }

    private static BigDecimal decimal(String value) { return new BigDecimal(value); }
}
