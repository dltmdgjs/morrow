package com.example.myserver;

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
import com.example.myserver.service.FoodMasterService;
import com.example.myserver.service.FoodVisionAnalyzer;
import com.example.myserver.service.MemberService;
import com.example.myserver.support.TestImageFixtures;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.hibernate.SessionFactory;
import org.hibernate.stat.Statistics;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Synthetic photo output and rollback-only H2 rows; never real images, OpenAI or user records. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class FoodVisionCatalogMatchingIntegrationTest {
    private static final LocalDate DATE = LocalDate.of(2026, 10, 14);

    @Autowired MockMvc mvc;
    @Autowired MemberService members;
    @Autowired MemberRepository memberRepository;
    @Autowired FoodMasterRepository masters;
    @Autowired FoodMasterService foodMasters;
    @Autowired FoodRecordRepository records;
    @Autowired EntityManager entityManager;
    @Autowired EntityManagerFactory entityManagerFactory;
    @Autowired ObjectMapper mapper;
    @MockitoBean FoodVisionAnalyzer analyzer;

    Long memberId;
    Long existingRecordId;
    Statistics statistics;
    boolean previouslyStatisticsEnabled;
    long row;

    @BeforeEach
    void setUp() {
        memberId = members.create(new MemberRequest(
                "vision-match-fixture@example.com", "password", "매칭검사", Gender.OTHER, 30,
                new BigDecimal("170"), new BigDecimal("65"), 2000, ActivityLevel.MODERATE)).id();
        existingRecordId = records.save(new FoodRecord(
                memberRepository.getReferenceById(memberId), DATE, MealType.BREAKFAST,
                "기존 식사 검사", new BigDecimal("73"), 120,
                new BigDecimal("12.3"), new BigDecimal("4.5"), new BigDecimal("2.6"))).getId();
        statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        previouslyStatisticsEnabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
    }

    @AfterEach
    void restoreStatisticsSetting() {
        if (statistics != null) statistics.setStatisticsEnabled(previouslyStatisticsEnabled);
    }

    @Test
    void genericEggOffersOnlyExplicitEggPreparationsNeverRiceBowlsOrOtherCompoundDishes()
            throws Exception {
        List<Long> unrelated = new ArrayList<>();
        for (String name : List.of("계란 덮밥", "달걀 덮밥", "계란말이", "날계란",
                "계란 샌드위치", "계란", "달걀", "달걀_삶은것_노른자", "계란 프라이 햄")) {
            unrelated.add(save(name).getId());
        }
        List<Long> expected = List.of(save("달걀_삶은것").getId(),
                save("달걀부침(달걀후라이)").getId(), save("달걀후라이").getId(),
                save("달걀찜").getId(), save("달걀말이").getId());

        JsonNode detection = analyze("계란");
        assertThat(detection.path("detectedName").asText()).isEqualTo("계란");
        assertThat(detection.path("confidence").asText()).isEqualTo("HIGH");
        assertThat(detection.path("preparationRequired").asBoolean()).isTrue();
        assertThat(detection.path("selectionStatus").asText()).isEqualTo("TYPE_REQUIRED");
        assertThat(detection.path("suggestedFoodMasterId").isNull()).isTrue();
        assertThat(candidateIds(detection)).containsExactlyInAnyOrderElementsOf(expected)
                .doesNotContainAnyElementsOf(unrelated);
        assertThat(detection.path("candidates").get(0).path("nutritionComplete").asBoolean()).isTrue();
        assertExistingRecordUnchanged();
    }

    @Test
    void explicitlyBoiledEggConnectsReviewedEggSynonymsButNeverFriedRawOrPartialIngredient()
            throws Exception {
        // Query aliases resolve to the reviewed catalog name; aliases are not
        // invented source rows or permission to accept a compound dish.
        List<Long> expected = List.of(save("달걀_삶은것").getId());
        List<Long> unrelated = List.of(save("달걀후라이").getId(), save("날계란").getId(),
                save("달걀_삶은것_흰자").getId(), save("삶은 계란 덮밥").getId());

        JsonNode detection = analyze("삶은 계란");
        assertThat(detection.path("preparationRequired").asBoolean()).isFalse();
        assertThat(candidateIds(detection)).containsExactlyInAnyOrderElementsOf(expected)
                .doesNotContainAnyElementsOf(unrelated);
        assertExistingRecordUnchanged();
    }

    @Test
    void noSuitableEggPreparationIsAnEmptyCandidateListNotASubstituteRiceBowl() throws Exception {
        save("계란 덮밥");
        save("계란말이");
        save("계란");

        JsonNode detection = analyze("달걀");
        assertThat(detection.path("detectedName").asText()).isEqualTo("달걀");
        assertThat(detection.path("preparationRequired").asBoolean()).isTrue();
        assertThat(candidateIds(detection)).isEmpty();
        assertExistingRecordUnchanged();
    }

    @Test
    void photoWholeNameFilterStaysStrictWhileManualSearchKeepsCompoundsAfterReviewedKinds()
            throws Exception {
        List<Long> compound = new ArrayList<>();
        for (int i = 0; i < 8; i++) compound.add(save("계란 덮밥 검사 " + i).getId());
        FoodMaster boiled = save("달걀_삶은것");

        JsonNode detection = analyze("계란");
        assertThat(candidateIds(detection)).containsExactly(boiled.getId());
        var manual = foodMasters.search("계란", 20);
        assertThat(manual).extracting(value -> value.id()).startsWith(boiled.getId()).containsAll(compound);
        // Partial, noncanonical manual searches retain ordinary discovery.
        assertThat(foodMasters.search("덮밥", 20)).extracting(value -> value.id()).containsAll(compound);
        assertExistingRecordUnchanged();
    }

    @Test
    void ordinaryPhotoLabelMatchesOnlyWholeNamesWithoutArbitrarySuffixRemoval() throws Exception {
        FoodMaster exact = save("김밥");
        List<Long> unrelated = List.of(save("계란 김밥").getId(), save("김밥 덮밥").getId(),
                save("김밥 종류").getId());

        JsonNode detection = analyze("김 밥");
        assertThat(detection.path("preparationRequired").asBoolean()).isFalse();
        assertThat(candidateIds(detection)).containsExactly(exact.getId())
                .doesNotContainAnyElementsOf(unrelated);
        assertExistingRecordUnchanged();
    }

    @Test
    void onlyCompleteAndAtMostFiveSemanticMatchesAreReturned() throws Exception {
        List<Long> complete = new ArrayList<>();
        for (int i = 0; i < 8; i++) complete.add(save("달걀_삶은것").getId());
        FoodMaster incomplete = masters.save(new FoodMaster("vision-match-fixture", ++row,
                "달걀_삶은것", "달걀_삶은것", new BigDecimal("100"), FoodUnit.G,
                new BigDecimal("60"), new BigDecimal("180"), null,
                new BigDecimal("12"), new BigDecimal("10"), null, null, null));

        JsonNode detection = analyze("삶은 계란");
        assertThat(candidateIds(detection)).hasSize(5).allMatch(complete::contains)
                .doesNotContain(incomplete.getId());
        assertExistingRecordUnchanged();
    }

    private FoodMaster save(String name) {
        return masters.save(new FoodMaster("vision-match-fixture", ++row,
                name, FoodMasterService.normalizeKeyword(name), new BigDecimal("100"), FoodUnit.G,
                new BigDecimal("60"), new BigDecimal("180"), new BigDecimal("2"),
                new BigDecimal("12"), new BigDecimal("10"), null, null, null));
    }

    private JsonNode analyze(String name) throws Exception {
        entityManager.flush();
        entityManager.clear();
        statistics.clear();
        when(analyzer.analyze(any())).thenReturn(new FoodVisionAnalysis(List.of(
                new FoodVisionDetection(name, FoodVisionConfidence.HIGH))));
        String json = mvc.perform(multipart("/api/members/{memberId}/food-vision/analyze", memberId)
                        .file(new MockMultipartFile("image", "synthetic.png", "image/png", TestImageFixtures.png()))
                        .with(asMember(memberId)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        verify(analyzer, times(1)).analyze(any());
        return mapper.readTree(json).path("detections").get(0);
    }

    private static List<Long> candidateIds(JsonNode detection) {
        List<Long> ids = new ArrayList<>();
        detection.path("candidates").forEach(candidate -> ids.add(candidate.path("id").asLong()));
        return ids;
    }

    private void assertExistingRecordUnchanged() {
        assertThat(statistics.getEntityInsertCount()).isZero();
        assertThat(statistics.getEntityUpdateCount()).isZero();
        assertThat(statistics.getEntityDeleteCount()).isZero();
        entityManager.clear();
        List<FoodRecord> existing = records.findByMemberIdAndDateOrderByIdAsc(memberId, DATE);
        assertThat(existing).hasSize(1);
        FoodRecord record = existing.get(0);
        assertThat(record.getId()).isEqualTo(existingRecordId);
        assertThat(record.getFoodName()).isEqualTo("기존 식사 검사");
        assertThat(record.getAmount()).isEqualByComparingTo("73");
        assertThat(record.getCalories()).isEqualTo(120);
        assertThat(record.getCarbohydrate()).isEqualByComparingTo("12.3");
        assertThat(record.getProtein()).isEqualByComparingTo("4.5");
        assertThat(record.getFat()).isEqualByComparingTo("2.6");
        assertThat(record.getFoodMaster()).isNull();
        assertThat(record.getAmountUnit()).isNull();
    }
}
