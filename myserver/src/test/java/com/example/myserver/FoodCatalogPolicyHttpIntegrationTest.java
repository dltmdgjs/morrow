package com.example.myserver;

import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import com.example.myserver.service.FoodCatalogPolicy;
import com.example.myserver.service.MemberService;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

/** The complete HTTP/JPA path with fixed synthetic review keys, never production rows. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(FoodCatalogPolicyHttpIntegrationTest.ReviewConfiguration.class)
@Transactional
class FoodCatalogPolicyHttpIntegrationTest {
    private static final long FIRST = 9_600_001L, DUPLICATE = 9_600_002L;
    private static final String NAME = "단위대표화HTTP합성음식";
    @Autowired MockMvc mvc;
    @Autowired MemberService members;
    @Autowired MemberRepository memberRepository;
    @Autowired FoodMasterRepository masters;
    @Autowired FoodRecordRepository records;
    private Long memberId;
    private FoodMaster original, duplicate;

    @BeforeEach void setUp() {
        memberId = members.create(new MemberRequest("reviewed-food-http@example.com", "password", "검수 검사",
                Gender.OTHER, 30, decimal("170"), decimal("65"), 2000, ActivityLevel.LIGHT)).id();
        original = masters.save(food(FIRST));
        duplicate = masters.save(food(DUPLICATE));
    }

    @Test void searchUsesReviewedUnitAndOneRepresentativeButDuplicateIdRemainsAccessible() throws Exception {
        mvc.perform(get("/api/foods/search").with(asMember(memberId)).param("keyword", NAME))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(original.getId()))
                .andExpect(jsonPath("$[0].baseUnit").value("g"))
                .andExpect(jsonPath("$[0].sourceBaseUnit").value("ml"))
                .andExpect(jsonPath("$[0].unitCorrected").value(true))
                .andExpect(jsonPath("$[0].unitPolicyVersion").value("synthetic-review-v1"));
        mvc.perform(get("/api/foods/{id}", duplicate.getId()).with(asMember(memberId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(duplicate.getId()));
        assertThat(original.getBaseUnit()).isEqualTo(FoodUnit.ML);
        assertThat(masters.countBySourceDataset("food-db-v1")).isEqualTo(2);
    }

    @Test void newRecordPersistsEffectiveUnitWithoutMutatingMasterValues() throws Exception {
        mvc.perform(post("/api/members/{mid}/foods/from-master", memberId).with(asMember(memberId))
                        .contentType(MediaType.APPLICATION_JSON).content(body(false)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.amountUnit").value("g"))
                .andExpect(jsonPath("$.amount").value(150)).andExpect(jsonPath("$.calories").value(360))
                .andExpect(jsonPath("$.foodMasterId").value(original.getId()));
        assertThat(original.getBaseUnit()).isEqualTo(FoodUnit.ML);
        assertThat(original.getCalories()).isEqualByComparingTo("240");
        assertThat(records.findAll()).singleElement().satisfies(record -> assertThat(record.getAmountUnit()).isEqualTo(FoodUnit.G));
    }

    @Test void oldRecordKeepsMlUntilCurrentBasisIsExplicitlyRequested() throws Exception {
        FoodRecord old = records.save(new FoodRecord(memberRepository.findById(memberId).orElseThrow(),
                LocalDate.of(2026, 10, 6), MealType.LUNCH, original, decimal("150"), 333,
                decimal("35"), decimal("17"), decimal("8")));
        mvc.perform(put("/api/members/{mid}/foods/{id}/from-master", memberId, old.getId()).with(asMember(memberId))
                        .contentType(MediaType.APPLICATION_JSON).content(body(false)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.amountUnit").value("ml"))
                .andExpect(jsonPath("$.calories").value(333));
        mvc.perform(put("/api/members/{mid}/foods/{id}/from-master", memberId, old.getId()).with(asMember(memberId))
                        .contentType(MediaType.APPLICATION_JSON).content(body(true)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(old.getId()))
                .andExpect(jsonPath("$.amountUnit").value("g")).andExpect(jsonPath("$.calories").value(360));
        assertThat(original.getBaseUnit()).isEqualTo(FoodUnit.ML);
    }

    private String body(boolean refresh) {
        return "{\"date\":\"2026-10-07\",\"mealType\":\"DINNER\",\"foodMasterId\":" + original.getId()
                + ",\"amount\":150" + (refresh ? ",\"useCurrentMaster\":true" : "") + "}";
    }
    private static FoodMaster food(long sourceRow) {
        return new FoodMaster("food-db-v1", sourceRow, NAME, NAME.toLowerCase(java.util.Locale.ROOT), decimal("100"), FoodUnit.ML,
                decimal("200"), decimal("240"), decimal("25"), decimal("10"), decimal("5"), null, null, null);
    }
    private static BigDecimal decimal(String value) { return new BigDecimal(value); }

    @TestConfiguration static class ReviewConfiguration {
        @Bean @Primary FoodCatalogPolicy reviewedHttpPolicy() {
            String hash = FoodCatalogPolicy.fingerprint(food(FIRST));
            return new FoodCatalogPolicy(List.of(new FoodCatalogPolicy.UnitCorrection(FIRST, hash, FoodUnit.G),
                    new FoodCatalogPolicy.UnitCorrection(DUPLICATE, hash, FoodUnit.G)),
                    List.of(new FoodCatalogPolicy.DuplicateAlias(DUPLICATE, FIRST, hash)));
        }
    }
}
