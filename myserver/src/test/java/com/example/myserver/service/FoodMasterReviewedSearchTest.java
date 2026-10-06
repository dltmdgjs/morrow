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
import com.example.myserver.repository.FoodMasterRepository;
import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

class FoodMasterReviewedSearchTest {
    private static final String DATASET = "food-db-v1";
    private static final long REPRESENTATIVE_ROW = 9_100_000L;
    private static final long HIDDEN_ROW = 9_100_001L;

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
    void resolvesReviewedRowsOnceAndExcludesHiddenRowsInRepositoryBeforeLimit() {
        FoodMaster representative = master(9_000_000L, REPRESENTATIVE_ROW);
        FoodMaster duplicate = master(9_000_001L, HIDDEN_ROW);
        Set<Long> reviewed = Set.of(REPRESENTATIVE_ROW, HIDDEN_ROW);
        List<FoodMaster> current = List.of(representative, duplicate);
        Set<Long> hidden = Set.of(HIDDEN_ROW);
        when(policy.enabled()).thenReturn(true);
        when(policy.reviewedSourceRows()).thenReturn(reviewed);
        when(masters.findAllBySourceDatasetAndSourceRowNumberIn(DATASET, reviewed)).thenReturn(current);
        when(policy.hiddenSourceRows(current)).thenReturn(hidden);
        when(masters.searchCompleteReviewed("중복음식", "중복음식", DATASET, hidden, PageRequest.of(0, 2)))
                .thenReturn(List.of(representative));

        assertThat(catalog.search(" 중복 음식 ", 2)).singleElement()
                .satisfies(food -> assertThat(food.id()).isEqualTo(representative.getId()));

        var sequence = inOrder(masters);
        sequence.verify(masters).findAllBySourceDatasetAndSourceRowNumberIn(DATASET, reviewed);
        sequence.verify(masters).searchCompleteReviewed("중복음식", "중복음식", DATASET, hidden, PageRequest.of(0, 2));
        verify(masters, never()).searchComplete(anyString(), anyString(), any());
    }

    @Test
    void failedPolicyGuardsFallBackToOriginalSearchAndAvoidEmptyInPredicate() {
        Set<Long> reviewed = Set.of(REPRESENTATIVE_ROW, HIDDEN_ROW);
        List<FoodMaster> changedRows = List.of(master(9_000_000L, REPRESENTATIVE_ROW));
        when(policy.enabled()).thenReturn(true);
        when(policy.reviewedSourceRows()).thenReturn(reviewed);
        when(masters.findAllBySourceDatasetAndSourceRowNumberIn(DATASET, reviewed)).thenReturn(changedRows);
        when(policy.hiddenSourceRows(changedRows)).thenReturn(Set.of());
        when(masters.searchComplete("중복음식", "중복음식", PageRequest.of(0, 20))).thenReturn(changedRows);

        assertThat(catalog.search("중복음식")).hasSize(1);

        verify(masters).searchComplete("중복음식", "중복음식", PageRequest.of(0, 20));
        verify(masters, never()).searchCompleteReviewed(anyString(), anyString(), anyString(), anyCollection(), any());
    }

    @Test
    void disabledPolicyDoesNotReadReviewedRowsOrHideAnyResult() {
        FoodMaster master = master(9_000_000L, REPRESENTATIVE_ROW);
        when(policy.enabled()).thenReturn(false);
        when(masters.searchComplete("중복음식", "중복음식", PageRequest.of(0, 20)))
                .thenReturn(List.of(master));

        assertThat(catalog.search("중복음식")).hasSize(1);

        verify(policy, never()).reviewedSourceRows();
        verify(policy, never()).hiddenSourceRows(anyCollection());
        verify(masters, never()).findAllBySourceDatasetAndSourceRowNumberIn(anyString(), anyCollection());
    }

    @Test
    void enabledPolicyWithNoReviewedRowsAlsoUsesOriginalSearch() {
        when(policy.enabled()).thenReturn(true);
        when(policy.reviewedSourceRows()).thenReturn(Set.of());
        when(masters.searchComplete("없는음식", "없는음식", PageRequest.of(0, 20))).thenReturn(List.of());

        assertThat(catalog.search("없는음식")).isEmpty();

        verify(policy, never()).hiddenSourceRows(anyCollection());
        verify(masters, never()).findAllBySourceDatasetAndSourceRowNumberIn(anyString(), anyCollection());
    }

    @Test
    void hiddenIdsRemainDirectlyAccessibleAndResponsesUseEffectiveUnitWithoutMutatingMaster() {
        FoodMaster duplicate = master(9_000_001L, HIDDEN_ROW);
        when(masters.findByIdAndCarbohydrateIsNotNullAndFatIsNotNull(duplicate.getId()))
                .thenReturn(Optional.of(duplicate));
        when(policy.unitFor(duplicate)).thenReturn(FoodUnit.ML);
        when(policy.version()).thenReturn("synthetic-review-v1");

        var response = catalog.get(duplicate.getId());

        assertThat(response.id()).isEqualTo(duplicate.getId());
        assertThat(response.baseUnit()).isEqualTo(FoodUnit.ML);
        assertThat(response.sourceBaseUnit()).isEqualTo(FoodUnit.G);
        assertThat(response.unitCorrected()).isTrue();
        assertThat(response.unitPolicyVersion()).isEqualTo("synthetic-review-v1");
        assertThat(response.calories()).isEqualByComparingTo(duplicate.getCalories());
        assertThat(duplicate.getBaseUnit()).isEqualTo(FoodUnit.G);
        assertThat(catalog.requireComplete(duplicate.getId())).isSameAs(duplicate);
        verify(masters, never()).findAllBySourceDatasetAndSourceRowNumberIn(anyString(), anyCollection());
        verify(policy, never()).hiddenSourceRows(anyCollection());
    }

    @Test
    void batchLookupKeepsRequestedOriginalIdsWithoutCanonicalRemapping() {
        FoodMaster representative = master(9_000_000L, REPRESENTATIVE_ROW);
        FoodMaster duplicate = master(9_000_001L, HIDDEN_ROW);
        List<Long> requested = List.of(representative.getId(), duplicate.getId());
        when(masters.findAllByIdInAndCarbohydrateIsNotNullAndFatIsNotNull(requested))
                .thenReturn(List.of(representative, duplicate));

        assertThat(catalog.requireComplete(requested))
                .containsEntry(representative.getId(), representative)
                .containsEntry(duplicate.getId(), duplicate);
        verify(policy, never()).hiddenSourceRows(anyCollection());
    }

    @Test
    void preservesLiteralLikeWildcardEscapingAndRequestedLimit() {
        when(masters.searchComplete("100%_!주스", "100!%!_!!주스", PageRequest.of(0, 3)))
                .thenReturn(List.of());

        assertThat(catalog.search(" 100% _! 주스 ", 3)).isEmpty();

        verify(masters).searchComplete("100%_!주스", "100!%!_!!주스", PageRequest.of(0, 3));
    }

    @Test
    void invalidSearchInputIsRejectedBeforeAnyReviewedLookup() {
        assertThatThrownBy(() -> catalog.search("중복음식", 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> catalog.search("중복음식", 21)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> catalog.search("   ")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> catalog.search("가".repeat(101))).isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(masters);
        verify(policy, never()).enabled();
    }

    @Test
    void compatibilityConstructorUsesDisabledPolicyAndOriginalUnit() {
        FoodMaster master = master(9_000_000L, REPRESENTATIVE_ROW);
        when(masters.searchComplete("중복음식", "중복음식", PageRequest.of(0, 20)))
                .thenReturn(List.of(master));
        FoodMasterService compatible = new FoodMasterService(masters);

        assertThat(compatible.search("중복음식")).singleElement()
                .satisfies(food -> {
                    assertThat(food.baseUnit()).isEqualTo(FoodUnit.G);
                    assertThat(food.sourceBaseUnit()).isEqualTo(FoodUnit.G);
                    assertThat(food.unitCorrected()).isFalse();
                    assertThat(food.unitPolicyVersion()).isNull();
                });
        assertThat(compatible.effectiveUnit(master)).isEqualTo(FoodUnit.G);
        verify(masters, never()).findAllBySourceDatasetAndSourceRowNumberIn(anyString(), anyCollection());
    }

    private static FoodMaster master(long id, long sourceRowNumber) {
        FoodMaster master = new FoodMaster(
                DATASET, sourceRowNumber, "중복음식", "중복음식", new BigDecimal("100"), FoodUnit.G,
                null, new BigDecimal("100"), new BigDecimal("10"), new BigDecimal("5"),
                new BigDecimal("4"), null, null, null);
        ReflectionTestUtils.setField(master, "id", id);
        return master;
    }
}
