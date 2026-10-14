package com.example.myserver.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.myserver.domain.food.FoodMaster;
import com.example.myserver.domain.food.FoodUnit;
import com.example.myserver.dto.foodvision.FoodVisionAnalysis;
import com.example.myserver.dto.foodvision.FoodVisionConfidence;
import com.example.myserver.dto.foodvision.FoodVisionDetection;
import com.example.myserver.repository.FoodMasterRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

class FoodMasterPhotoSearchTest {
    private static final String DATASET = FoodCatalogPolicy.SOURCE_DATASET;
    private static final long REPRESENTATIVE_ROW = 9_200_000L;
    private static final long HIDDEN_ROW = 9_200_001L;

    private FoodMasterRepository masters;
    private FoodCatalogPolicy policy;
    private FoodMasterService catalog;

    @BeforeEach
    void setUp() {
        masters = mock(FoodMasterRepository.class);
        policy = mock(FoodCatalogPolicy.class);
        catalog = new FoodMasterService(masters, policy);
        when(policy.unitFor(any(FoodMaster.class))).thenAnswer(invocation ->
                ((FoodMaster) invocation.getArgument(0)).getBaseUnit());
    }

    @Test
    void reviewedHiddenRowsAreFilteredWithExactKeysBeforeCandidateLimitAndUnitsRemainEffective() {
        FoodMaster representative = master(9_100_000L, REPRESENTATIVE_ROW, "달걀부침(달걀후라이)", FoodUnit.ML);
        FoodMaster duplicate = master(9_100_001L, HIDDEN_ROW, "달걀부침(달걀후라이)", FoodUnit.ML);
        Set<Long> reviewed = Set.of(REPRESENTATIVE_ROW, HIDDEN_ROW);
        List<FoodMaster> current = List.of(representative, duplicate);
        Set<Long> hidden = Set.of(HIDDEN_ROW);
        var match = FoodVisionCatalogMatchPolicy.resolve("계란 프라이");
        PageRequest page = PageRequest.of(0, 5);
        when(policy.enabled()).thenReturn(true);
        when(policy.reviewedSourceRows()).thenReturn(reviewed);
        when(masters.findAllBySourceDatasetAndSourceRowNumberIn(DATASET, reviewed)).thenReturn(current);
        when(policy.hiddenSourceRows(current)).thenReturn(hidden);
        when(masters.searchPhotoCompleteReviewed(match.normalizedName(), match.eligibleSearchNames(), DATASET,
                hidden, page)).thenReturn(List.of(representative));
        when(policy.unitFor(representative)).thenReturn(FoodUnit.G);
        when(policy.version()).thenReturn("synthetic-photo-review-v1");

        assertThat(catalog.searchForPhoto("계란 프라이", 5)).singleElement().satisfies(food -> {
            assertThat(food.id()).isEqualTo(representative.getId());
            assertThat(food.baseUnit()).isEqualTo(FoodUnit.G);
            assertThat(food.sourceBaseUnit()).isEqualTo(FoodUnit.ML);
            assertThat(food.unitCorrected()).isTrue();
            assertThat(food.unitPolicyVersion()).isEqualTo("synthetic-photo-review-v1");
            assertThat(food.servingWeight()).isEqualByComparingTo("60");
            assertThat(food.calories()).isEqualByComparingTo(representative.getCalories());
        });

        var sequence = inOrder(masters);
        sequence.verify(masters).findAllBySourceDatasetAndSourceRowNumberIn(DATASET, reviewed);
        sequence.verify(masters).searchPhotoCompleteReviewed(match.normalizedName(), match.eligibleSearchNames(),
                DATASET, hidden, page);
        verify(masters, never()).searchComplete(anyString(), anyString(), any());
        verify(masters, never()).searchCompleteReviewed(anyString(), anyString(), anyString(), anyCollection(), any());
        verify(masters, never()).searchPhotoComplete(anyString(), anyCollection(), any());
        assertThat(representative.getBaseUnit()).isEqualTo(FoodUnit.ML);
    }

    @Test
    void disabledReviewStillUsesWholeNamePhotoQueryAndRequestedLimit() {
        FoodMaster food = master(9_100_000L, REPRESENTATIVE_ROW, "김밥", FoodUnit.G);
        when(policy.enabled()).thenReturn(false);
        when(masters.searchPhotoComplete("김밥", List.of("김밥"), PageRequest.of(0, 2)))
                .thenReturn(List.of(food));

        assertThat(catalog.searchForPhoto(" 김 밥 ", 2)).singleElement()
                .satisfies(candidate -> assertThat(candidate.name()).isEqualTo("김밥"));

        verify(masters).searchPhotoComplete("김밥", List.of("김밥"), PageRequest.of(0, 2));
        verify(policy, never()).reviewedSourceRows();
        verify(masters, never()).searchComplete(anyString(), anyString(), any());
        verify(masters, never()).findAllBySourceDatasetAndSourceRowNumberIn(anyString(), anyCollection());
    }

    @Test
    void changedOrMissingReviewedRowsNeverRelaxPhotoNameFiltering() {
        Set<Long> reviewed = Set.of(REPRESENTATIVE_ROW, HIDDEN_ROW);
        List<FoodMaster> changedRows = List.of(master(9_100_000L, REPRESENTATIVE_ROW, "김밥", FoodUnit.G));
        when(policy.enabled()).thenReturn(true);
        when(policy.reviewedSourceRows()).thenReturn(reviewed);
        when(masters.findAllBySourceDatasetAndSourceRowNumberIn(DATASET, reviewed)).thenReturn(changedRows);
        when(policy.hiddenSourceRows(changedRows)).thenReturn(Set.of());
        when(masters.searchPhotoComplete("김밥", List.of("김밥"), PageRequest.of(0, 5)))
                .thenReturn(changedRows);

        assertThat(catalog.searchForPhoto("김밥", 5)).hasSize(1);

        verify(masters).searchPhotoComplete("김밥", List.of("김밥"), PageRequest.of(0, 5));
        verify(masters, never()).searchPhotoCompleteReviewed(anyString(), anyCollection(), anyString(), anyCollection(), any());
        verify(masters, never()).searchComplete(anyString(), anyString(), any());
    }

    @Test
    void invalidPhotoInputIsRejectedWithoutRepositoryOrReviewQueries() {
        assertThatThrownBy(() -> catalog.searchForPhoto("계란", 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> catalog.searchForPhoto("계란", 21)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> catalog.searchForPhoto("  ", 5)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> catalog.searchForPhoto("가".repeat(101), 5)).isInstanceOf(IllegalArgumentException.class);

        verifyNoInteractions(masters);
        verify(policy, never()).enabled();
    }

    @Test
    void manualSearchRemainsBroadAndDoesNotApplyPhotoPreparationAliases() {
        FoodMaster food = master(9_100_000L, REPRESENTATIVE_ROW, "계란 덮밥", FoodUnit.G);
        when(masters.searchComplete("계란", "계란", PageRequest.of(0, 20))).thenReturn(List.of(food));

        assertThat(catalog.search("계란")).singleElement()
                .satisfies(candidate -> assertThat(candidate.name()).isEqualTo("계란 덮밥"));

        verify(masters).searchComplete("계란", "계란", PageRequest.of(0, 20));
        verify(masters, never()).searchPhotoComplete(anyString(), anyCollection(), any());
        verify(masters, never()).searchPhotoCompleteReviewed(anyString(), anyCollection(), anyString(), anyCollection(), any());
    }

    @Test
    void responseMarksGenericEggPreparationWithoutChangingRecognitionConfidence() {
        FoodMasterService photoCatalog = mock(FoodMasterService.class);
        when(photoCatalog.searchForPhoto(anyString(), org.mockito.ArgumentMatchers.eq(5)))
                .thenReturn(List.of());
        FoodVisionMatchService matching = new FoodVisionMatchService(photoCatalog);

        var response = matching.match(new FoodVisionAnalysis(List.of(
                new FoodVisionDetection("계란", FoodVisionConfidence.HIGH),
                new FoodVisionDetection("삶은 달걀", FoodVisionConfidence.LOW),
                new FoodVisionDetection("김밥", FoodVisionConfidence.MEDIUM))));

        assertThat(response.detections()).hasSize(3);
        assertThat(response.detections().get(0).preparationRequired()).isTrue();
        assertThat(response.detections().get(0).confidence()).isEqualTo(FoodVisionConfidence.HIGH);
        assertThat(response.detections().get(1).preparationRequired()).isFalse();
        assertThat(response.detections().get(1).confidence()).isEqualTo(FoodVisionConfidence.LOW);
        assertThat(response.detections().get(2).preparationRequired()).isFalse();
        verify(photoCatalog).searchForPhoto("계란", 5);
        verify(photoCatalog, never()).search(anyString(), org.mockito.ArgumentMatchers.anyInt());
    }

    private static FoodMaster master(long id, long sourceRow, String name, FoodUnit unit) {
        FoodMaster master = new FoodMaster(DATASET, sourceRow, name, FoodMasterService.normalizeKeyword(name),
                new BigDecimal("100"), unit, new BigDecimal("60"), new BigDecimal("150"),
                new BigDecimal("1"), new BigDecimal("12"), new BigDecimal("10"), null, null, null);
        ReflectionTestUtils.setField(master, "id", id);
        return master;
    }
}
