package com.example.myserver;

import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.myserver.domain.food.FoodMaster;
import com.example.myserver.domain.food.FoodRecord;
import com.example.myserver.domain.food.FoodUnit;
import com.example.myserver.domain.food.MealType;
import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.dto.foodvision.FoodVisionAnalysis;
import com.example.myserver.dto.foodvision.FoodVisionConfidence;
import com.example.myserver.dto.foodvision.FoodVisionDetection;
import com.example.myserver.dto.member.MemberRequest;
import com.example.myserver.repository.FoodMasterRepository;
import com.example.myserver.repository.FoodRecordRepository;
import com.example.myserver.repository.MemberRepository;
import com.example.myserver.service.FoodCatalogPolicy;
import com.example.myserver.service.FoodIdentityCatalog;
import com.example.myserver.service.FoodMasterService;
import com.example.myserver.service.FoodVisionAnalyzer;
import com.example.myserver.service.MemberService;
import com.example.myserver.support.TestImageFixtures;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

/** Real REST/JPA reads against only synthetic H2 rows; no CSV, live account, or model call. */
@SpringBootTest(properties = {
        "spring.datasource.url=jdbc:h2:mem:food-identity-http;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.jpa.properties.hibernate.generate_statistics=true",
        "food-master.import.enabled=false",
        "exercise-master.import.enabled=false"
})
@AutoConfigureMockMvc
@Import(FoodIdentityCatalogHttpIntegrationTest.IdentityConfiguration.class)
@Transactional
class FoodIdentityCatalogHttpIntegrationTest {
    private static final long WATER = 9_610_001L, BEEF = 9_610_002L, PORK = 9_610_003L;
    private static final long BURGER = 9_610_004L, STALE_EGG = 9_610_005L, TOFU_KIMCHI = 9_610_006L;
    private static final String VERSION = "reviewed-food-identities-2026-11-07-v1";
    private static final LocalDate RECORD_DATE = LocalDate.of(2026, 10, 6);
    @Autowired MockMvc mvc;
    @Autowired MemberService members;
    @Autowired MemberRepository memberRepository;
    @Autowired FoodMasterRepository masters;
    @Autowired FoodRecordRepository records;
    @Autowired EntityManager entityManager;
    @Autowired EntityManagerFactory entityManagerFactory;
    @MockitoBean FoodVisionAnalyzer analyzer;
    private Long memberId, waterId, beefId, porkId, burgerId, staleEggId, tofuKimchiId, recordId;
    private Map<Long, String> masterSnapshot;
    private Map<Long, String> recordSnapshot;

    @BeforeEach
    void setUp() {
        memberId = members.create(new MemberRequest("identity-http@example.com", "password", "종류 검증",
                Gender.OTHER, 30, decimal("170"), decimal("65"), 2000, ActivityLevel.LIGHT)).id();
        waterId = masters.save(water()).getId();
        beefId = masters.save(food(BEEF, "소불고기", FoodUnit.G, "150")).getId();
        porkId = masters.save(food(PORK, "돼지불고기_간장", FoodUnit.G, "220")).getId();
        burgerId = masters.save(food(BURGER, "불고기버거", FoodUnit.G, "330")).getId();
        // The reviewed source key is present but one nutrient differs from the frozen reference.
        staleEggId = masters.save(food(STALE_EGG, "달걀찜", FoodUnit.ML, "241")).getId();
        tofuKimchiId = masters.save(food(TOFU_KIMCHI, "두부김치", FoodUnit.G, "145")).getId();
        FoodRecord historical = records.save(new FoodRecord(memberRepository.findById(memberId).orElseThrow(),
                RECORD_DATE, MealType.LUNCH, masters.findById(waterId).orElseThrow(), FoodUnit.ML,
                decimal("150"), 333, decimal("35"), decimal("17"), decimal("8")));
        recordId = historical.getId();
        entityManager.flush();
        entityManager.clear();
        masterSnapshot = masterState();
        recordSnapshot = recordState();
        statistics().clear();
    }

    @Test
    void wholeNameAliasUsesTheIntendedExactKindForTextAndPhotoAndLeavesRawValuesUntouched() throws Exception {
        mvc.perform(get("/api/foods/search").with(asMember(memberId)).param("keyword", "물 냉면"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(waterId))
                .andExpect(jsonPath("$[0].name").value("냉면_물냉면"))
                .andExpect(jsonPath("$[0].baseUnit").value("ml"))
                .andExpect(jsonPath("$[0].sourceBaseUnit").value("ml"))
                .andExpect(jsonPath("$[0].unitCorrected").value(false));

        analyze("물냉면")
                .andExpect(jsonPath("$.detections[0].detectedName").value("물냉면"))
                .andExpect(jsonPath("$.detections[0].confidence").value("HIGH"))
                .andExpect(jsonPath("$.detections[0].selectionStatus").value("REFERENCE_READY"))
                .andExpect(jsonPath("$.detections[0].canonicalFoodId").value("http-water-noodle"))
                .andExpect(jsonPath("$.detections[0].suggestedFoodMasterId").value(waterId))
                .andExpect(jsonPath("$.detections[0].catalogPolicyVersion").value(VERSION))
                .andExpect(jsonPath("$.detections[0].selectionRequired").value(false))
                .andExpect(jsonPath("$.detections[0].choices[0].candidateIds[0]").value(waterId))
                .andExpect(jsonPath("$.detections[0].candidates[0].calories").value(240));
        assertReadOnlyState();
    }

    @Test
    void knownParentsRequireFoodTypeSelectionAndNeverBorrowBurgerOrTofuKimchi() throws Exception {
        analyze("불고기")
                .andExpect(jsonPath("$.detections[0].selectionStatus").value("TYPE_REQUIRED"))
                .andExpect(jsonPath("$.detections[0].canonicalFoodId").value("http-bulgogi"))
                .andExpect(jsonPath("$.detections[0].selectionRequired").value(true))
                .andExpect(jsonPath("$.detections[0].suggestedFoodMasterId").isEmpty())
                .andExpect(jsonPath("$.detections[0].candidates[*].name")
                        .value(containsInAnyOrder("소불고기", "돼지불고기_간장")))
                .andExpect(jsonPath("$.detections[0].choices.length()").value(2));
        mvc.perform(get("/api/foods/search").with(asMember(memberId)).param("keyword", "불고기"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].id").value(beefId))
                .andExpect(jsonPath("$[1].id").value(porkId))
                // Unlike a photo proposal, manual discovery still permits
                // explicitly finding and choosing a compound dish.
                .andExpect(jsonPath("$[2].id").value(burgerId));

        analyze("두부")
                .andExpect(jsonPath("$.detections[0].selectionStatus").value("TYPE_REQUIRED"))
                .andExpect(jsonPath("$.detections[0].selectionRequired").value(true))
                .andExpect(jsonPath("$.detections[0].suggestedFoodMasterId").isEmpty())
                .andExpect(jsonPath("$.detections[0].candidates").isEmpty());
        assertReadOnlyState();
    }

    @Test
    void changedSourceFingerprintFailsClosedToManualProfileChoiceWithoutRewritingCurrentSource() throws Exception {
        analyze("계란찜")
                .andExpect(jsonPath("$.detections[0].selectionStatus").value("PROFILE_REQUIRED"))
                .andExpect(jsonPath("$.detections[0].canonicalFoodId").value("http-steamed-egg"))
                .andExpect(jsonPath("$.detections[0].suggestedFoodMasterId").isEmpty())
                .andExpect(jsonPath("$.detections[0].selectionRequired").value(true))
                .andExpect(jsonPath("$.detections[0].candidates.length()").value(1))
                .andExpect(jsonPath("$.detections[0].candidates[0].id").value(staleEggId))
                .andExpect(jsonPath("$.detections[0].candidates[0].baseUnit").value("ml"))
                .andExpect(jsonPath("$.detections[0].candidates[0].calories").value(241));
        mvc.perform(get("/api/foods/{id}", staleEggId).with(asMember(memberId)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.calories").value(241));
        assertReadOnlyState();
    }

    @Test
    void directIdsAndHistoricalFoodRecordSnapshotsRemainAccessibleAndUnchangedAfterResolution() throws Exception {
        analyze("물냉면");
        analyze("불고기");
        for (Long id : List.of(waterId, beefId, porkId, burgerId, staleEggId, tofuKimchiId)) {
            mvc.perform(get("/api/foods/{id}", id).with(asMember(memberId)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id));
        }
        mvc.perform(get("/api/members/{mid}/foods", memberId).with(asMember(memberId))
                        .param("date", RECORD_DATE.toString()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].id").value(recordId))
                .andExpect(jsonPath("$[0].foodMasterId").value(waterId))
                .andExpect(jsonPath("$[0].amountUnit").value("ml"))
                .andExpect(jsonPath("$[0].amount").value(150))
                .andExpect(jsonPath("$[0].calories").value(333))
                .andExpect(jsonPath("$[0].carbohydrate").value(35))
                .andExpect(jsonPath("$[0].protein").value(17))
                .andExpect(jsonPath("$[0].fat").value(8));
        assertReadOnlyState();
    }

    private ResultActions analyze(String name) throws Exception {
        when(analyzer.analyze(any())).thenReturn(new FoodVisionAnalysis(List.of(
                new FoodVisionDetection(name, FoodVisionConfidence.HIGH))));
        return mvc.perform(multipart("/api/members/{mid}/food-vision/analyze", memberId)
                        .file(new MockMultipartFile("image", "synthetic-food.png", "image/png", TestImageFixtures.png()))
                        .with(asMember(memberId)))
                .andExpect(status().isOk());
    }

    private void assertReadOnlyState() {
        // Flush catches a managed-entity mutation even when a transaction would otherwise roll back.
        entityManager.flush();
        assertThat(statistics().getEntityInsertCount()).isZero();
        assertThat(statistics().getEntityUpdateCount()).isZero();
        assertThat(statistics().getEntityDeleteCount()).isZero();
        entityManager.clear();
        assertThat(masterState()).isEqualTo(masterSnapshot);
        assertThat(recordState()).isEqualTo(recordSnapshot);
        assertThat(masters.countBySourceDataset(FoodCatalogPolicy.SOURCE_DATASET)).isEqualTo(6);
        assertThat(records.count()).isEqualTo(1);
    }

    private Map<Long, String> masterState() {
        Map<Long, String> result = new LinkedHashMap<>();
        masters.findAll().forEach(row -> result.put(row.getId(), row.getSourceDataset() + "|" + row.getSourceRowNumber()
                + "|" + FoodCatalogPolicy.fingerprint(row)));
        return result;
    }

    private Map<Long, String> recordState() {
        Map<Long, String> result = new LinkedHashMap<>();
        records.findAll().forEach(row -> result.put(row.getId(), row.getFoodMaster().getId() + "|" + row.getMember().getId()
                + "|" + row.getDate() + "|" + row.getMealType() + "|" + row.getFoodName() + "|" + row.getAmountUnit()
                + "|" + row.getAmount() + "|" + row.getCalories() + "|" + row.getCarbohydrate()
                + "|" + row.getProtein() + "|" + row.getFat()));
        return result;
    }

    private Statistics statistics() { return entityManagerFactory.unwrap(SessionFactory.class).getStatistics(); }
    private static BigDecimal decimal(String value) { return new BigDecimal(value); }
    private static FoodMaster water() { return food(WATER, "냉면_물냉면", FoodUnit.ML, "240"); }
    private static FoodMaster food(long sourceRow, String name, FoodUnit unit, String calories) {
        return new FoodMaster(FoodCatalogPolicy.SOURCE_DATASET, sourceRow, name, FoodMasterService.normalizeKeyword(name),
                decimal("100"), unit, decimal("200"), decimal(calories), decimal("25"), decimal("10"),
                decimal("5"), decimal("2"), decimal("3"), decimal("400"));
    }

    @TestConfiguration
    static class IdentityConfiguration {
        @Bean @Primary FoodCatalogPolicy disabledIdentityHttpUnitReview() { return FoodCatalogPolicy.disabled(); }

        @Bean @Primary FoodIdentityCatalog syntheticHttpIdentities() {
            return new FoodIdentityCatalog(VERSION, List.of(
                    leaf("http-water-noodle", "물냉면", List.of("물 냉면"), "냉면_물냉면", water()),
                    new FoodIdentityCatalog.Food("http-bulgogi", "불고기", List.of(), List.of(),
                            List.of("http-beef-bulgogi", "http-pork-bulgogi"), null),
                    leaf("http-beef-bulgogi", "소불고기", List.of("쇠고기 불고기"), "소불고기", null),
                    leaf("http-pork-bulgogi", "간장 돼지불고기", List.of(), "돼지불고기_간장", null),
                    leaf("http-steamed-egg", "달걀찜", List.of("계란찜"), "달걀찜",
                            food(STALE_EGG, "달걀찜", FoodUnit.ML, "240")),
                    new FoodIdentityCatalog.Food("http-tofu", "두부", List.of(), List.of(),
                            List.of("http-plain-tofu", "http-pan-fried-tofu"), null),
                    new FoodIdentityCatalog.Food("http-plain-tofu", "생두부", List.of(), List.of(), List.of(), null),
                    leaf("http-pan-fried-tofu", "두부부침", List.of(), "두부부침", null)));
        }

        private static FoodIdentityCatalog.Food leaf(String id, String label, List<String> aliases,
                String catalogName, FoodMaster reference) {
            return new FoodIdentityCatalog.Food(id, label, aliases, List.of(catalogName), List.of(),
                    reference == null ? null : new FoodIdentityCatalog.Representative(reference.getSourceRowNumber(),
                            FoodCatalogPolicy.fingerprint(reference), "DB 기본 참고값이며 실제 조리·분량과 다를 수 있음"));
        }
    }
}
