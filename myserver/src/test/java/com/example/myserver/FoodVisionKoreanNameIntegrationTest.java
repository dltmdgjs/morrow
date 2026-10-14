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
import com.example.myserver.service.FoodVisionAnalyzer;
import com.example.myserver.service.MemberService;
import com.example.myserver.support.TestImageFixtures;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.math.BigDecimal;
import java.time.LocalDate;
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
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.transaction.annotation.Transactional;

import static com.example.myserver.support.SecurityTestSupport.asMember;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** Generated pixels and a fake analyzer exercise the real Korean catalog without external calls. */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class FoodVisionKoreanNameIntegrationTest {
    private static final LocalDate RECORD_DATE = LocalDate.of(2026, 10, 14);

    @Autowired MockMvc mvc;
    @Autowired MemberService members;
    @Autowired MemberRepository memberRepository;
    @Autowired FoodMasterRepository masters;
    @Autowired FoodRecordRepository records;
    @Autowired EntityManager entityManager;
    @Autowired EntityManagerFactory entityManagerFactory;
    @MockitoBean FoodVisionAnalyzer analyzer;

    Long memberId;
    FoodMaster hamburger;
    FoodMaster friedRice;
    Long existingRecordId;
    Statistics statistics;
    boolean previouslyStatisticsEnabled;

    @BeforeEach
    void setUp() {
        memberId = members.create(new MemberRequest(
                "vision-korean-fixture@example.com", "password", "사진한국어검사", Gender.OTHER, 30,
                new BigDecimal("170"), new BigDecimal("65"), 2000,
                ActivityLevel.MODERATE)).id();
        hamburger = masters.save(master(10001, "햄버거", "210"));
        friedRice = masters.save(master(10002, "볶음밥", "250"));
        existingRecordId = records.save(new FoodRecord(
                memberRepository.getReferenceById(memberId), RECORD_DATE, MealType.BREAKFAST,
                "기존 식사 검사", new BigDecimal("73"), 120,
                new BigDecimal("12.3"), new BigDecimal("4.5"), new BigDecimal("2.6"))).getId();
        entityManager.flush();
        entityManager.clear();
        statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        previouslyStatisticsEnabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        statistics.clear();
    }

    @AfterEach
    void restoreStatisticsSetting() {
        if (statistics != null) statistics.setStatisticsEnabled(previouslyStatisticsEnabled);
    }

    @Test
    void englishNamesBecomeKoreanAndMatchActualCatalogIdsWithoutCreatingRecords() throws Exception {
        when(analyzer.analyze(any())).thenReturn(new FoodVisionAnalysis(List.of(
                new FoodVisionDetection("hamburger", FoodVisionConfidence.HIGH),
                new FoodVisionDetection("fried rice", FoodVisionConfidence.MEDIUM))));

        analyze()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.detections.length()").value(2))
                .andExpect(jsonPath("$.detections[0].detectedName").value("햄버거"))
                .andExpect(jsonPath("$.detections[0].confidence").value("HIGH"))
                .andExpect(jsonPath("$.detections[0].candidates[0].id").value(hamburger.getId()))
                .andExpect(jsonPath("$.detections[0].candidates[0].name").value("햄버거"))
                .andExpect(jsonPath("$.detections[0].candidates[0].servingWeight").value(210))
                .andExpect(jsonPath("$.detections[0].candidates[0].baseUnit").value("g"))
                .andExpect(jsonPath("$.detections[1].detectedName").value("볶음밥"))
                .andExpect(jsonPath("$.detections[1].confidence").value("MEDIUM"))
                .andExpect(jsonPath("$.detections[1].candidates[0].id").value(friedRice.getId()))
                .andExpect(jsonPath("$.detections[1].candidates[0].name").value("볶음밥"));

        verify(analyzer, times(1)).analyze(any());
        assertExistingRecordUnchanged();
    }

    @Test
    void koreanLocalizationNeverUpgradesLowRecognitionConfidence() throws Exception {
        when(analyzer.analyze(any())).thenReturn(new FoodVisionAnalysis(List.of(
                new FoodVisionDetection("hamburger", FoodVisionConfidence.LOW))));

        analyze()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.detections.length()").value(1))
                .andExpect(jsonPath("$.detections[0].detectedName").value("햄버거"))
                .andExpect(jsonPath("$.detections[0].confidence").value("LOW"))
                .andExpect(jsonPath("$.detections[0].candidates[0].id").value(hamburger.getId()));

        verify(analyzer, times(1)).analyze(any());
        assertExistingRecordUnchanged();
    }

    @Test
    void validKoreanFoodWithoutCatalogMatchRemainsAvailableForManualSelection() throws Exception {
        when(analyzer.analyze(any())).thenReturn(new FoodVisionAnalysis(List.of(
                new FoodVisionDetection("검사 전용 미등록 한식", FoodVisionConfidence.LOW))));

        analyze()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.detections.length()").value(1))
                .andExpect(jsonPath("$.detections[0].detectedName").value("검사 전용 미등록 한식"))
                .andExpect(jsonPath("$.detections[0].confidence").value("LOW"))
                .andExpect(jsonPath("$.detections[0].candidates").isEmpty());

        verify(analyzer, times(1)).analyze(any());
        assertExistingRecordUnchanged();
    }

    @Test
    void mixedLanguageDuplicatesKeepFirstFoodOrderAndStrongestConfidence() throws Exception {
        when(analyzer.analyze(any())).thenReturn(new FoodVisionAnalysis(List.of(
                new FoodVisionDetection("hamburger", FoodVisionConfidence.LOW),
                new FoodVisionDetection("fried rice", FoodVisionConfidence.LOW),
                new FoodVisionDetection("햄버거", FoodVisionConfidence.HIGH),
                new FoodVisionDetection("볶음밥", FoodVisionConfidence.MEDIUM),
                new FoodVisionDetection("hamburger", FoodVisionConfidence.MEDIUM))));

        analyze()
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.detections.length()").value(2))
                .andExpect(jsonPath("$.detections[0].detectedName").value("햄버거"))
                .andExpect(jsonPath("$.detections[0].confidence").value("HIGH"))
                .andExpect(jsonPath("$.detections[0].candidates[0].id").value(hamburger.getId()))
                .andExpect(jsonPath("$.detections[1].detectedName").value("볶음밥"))
                .andExpect(jsonPath("$.detections[1].confidence").value("MEDIUM"))
                .andExpect(jsonPath("$.detections[1].candidates[0].id").value(friedRice.getId()));

        verify(analyzer, times(1)).analyze(any());
        assertExistingRecordUnchanged();
    }

    @Test
    void unknownEnglishOnlyNameIs502BeforeAnyCatalogQueryOrRecordMutation() throws Exception {
        assertUnsupportedNamesFailBeforeCatalogAccess(List.of(
                new FoodVisionDetection("unlisted imaginary dish", FoodVisionConfidence.HIGH)));
    }

    @Test
    void laterUnsupportedNameRejectsWholeResponseBeforeKnownFoodIsMatched() throws Exception {
        assertUnsupportedNamesFailBeforeCatalogAccess(List.of(
                new FoodVisionDetection("hamburger", FoodVisionConfidence.HIGH),
                new FoodVisionDetection("unlisted imaginary dish", FoodVisionConfidence.LOW)));
    }

    @Test
    void englishTranslationAnnotationCannotReachKoreanCatalogSearch() throws Exception {
        assertUnsupportedNamesFailBeforeCatalogAccess(List.of(
                new FoodVisionDetection("햄버거 (hamburger)", FoodVisionConfidence.HIGH)));
    }

    private void assertUnsupportedNamesFailBeforeCatalogAccess(List<FoodVisionDetection> detections)
            throws Exception {
        when(analyzer.analyze(any())).thenReturn(new FoodVisionAnalysis(detections));
        analyze()
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.status").value(502))
                .andExpect(jsonPath("$.detections").doesNotExist());

        // The entire provider output must validate before even the first catalog lookup.
        assertThat(statistics.getPrepareStatementCount()).isZero();
        verify(analyzer, times(1)).analyze(any());
        assertExistingRecordUnchanged();
    }

    private ResultActions analyze() throws Exception {
        return mvc.perform(multipart("/api/members/{memberId}/food-vision/analyze", memberId)
                .file(new MockMultipartFile("image", "synthetic-meal.png", "image/png",
                        TestImageFixtures.png()))
                .with(asMember(memberId)));
    }

    private void assertExistingRecordUnchanged() {
        assertThat(statistics.getEntityInsertCount()).isZero();
        assertThat(statistics.getEntityUpdateCount()).isZero();
        assertThat(statistics.getEntityDeleteCount()).isZero();
        entityManager.clear();
        List<FoodRecord> existing = records.findByMemberIdAndDateOrderByIdAsc(memberId, RECORD_DATE);
        assertThat(existing).hasSize(1);
        FoodRecord record = existing.get(0);
        assertThat(record.getId()).isEqualTo(existingRecordId);
        assertThat(record.getMealType()).isEqualTo(MealType.BREAKFAST);
        assertThat(record.getFoodName()).isEqualTo("기존 식사 검사");
        assertThat(record.getAmount()).isEqualByComparingTo("73");
        assertThat(record.getCalories()).isEqualTo(120);
        assertThat(record.getCarbohydrate()).isEqualByComparingTo("12.3");
        assertThat(record.getProtein()).isEqualByComparingTo("4.5");
        assertThat(record.getFat()).isEqualByComparingTo("2.6");
        assertThat(record.getFoodMaster()).isNull();
        assertThat(record.getAmountUnit()).isNull();
    }

    private static FoodMaster master(long row, String name, String servingWeight) {
        return new FoodMaster(
                "vision-korean-fixture", row, name, name, new BigDecimal("100"), FoodUnit.G,
                new BigDecimal(servingWeight), new BigDecimal("240"), new BigDecimal("25"),
                new BigDecimal("9"), new BigDecimal("11"), null, null, null);
    }
}
