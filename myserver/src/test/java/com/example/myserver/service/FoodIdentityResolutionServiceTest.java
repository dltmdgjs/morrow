package com.example.myserver.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.myserver.domain.food.FoodMaster;
import com.example.myserver.domain.food.FoodUnit;
import com.example.myserver.repository.FoodMasterRepository;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.PageRequest;
import org.springframework.test.util.ReflectionTestUtils;

class FoodIdentityResolutionServiceTest {
    private final FoodMasterRepository masters = mock(FoodMasterRepository.class);

    @Test
    void reviewedReferenceIsVerifiedBySourceFingerprintCurrentWholeNameAndEffectiveUnitWithoutMutation() {
        FoodMaster row = master(77, 9300, "소고기불고기", "150");
        String before = FoodCatalogPolicy.fingerprint(row);
        var food = leaf("beef-bulgogi", "소불고기", List.of("쇠고기불고기"), "소고기불고기", row);
        var service = service(List.of(food));
        stubRows("소고기불고기", List.of(row));
        when(masters.findAllBySourceDatasetAndSourceRowNumberIn("food-db-v1", Set.of(9300L)))
                .thenReturn(List.of(row));

        var resolved = service.resolveForPhoto("쇠고기 불고기", 5);

        assertThat(resolved.selectionStatus()).isEqualTo("REFERENCE_READY");
        assertThat(resolved.selectionRequired()).isFalse();
        assertThat(resolved.canonicalFoodId()).isEqualTo("beef-bulgogi");
        assertThat(resolved.suggestedFoodMasterId()).isEqualTo(77L);
        assertThat(resolved.referenceBasis()).isEqualTo("기본 참고 영양");
        assertThat(resolved.choices()).singleElement().satisfies(choice -> {
            assertThat(choice.candidateIds()).containsExactly(77L);
            assertThat(choice.suggestedFoodMasterId()).isEqualTo(77L);
        });
        assertThat(FoodCatalogPolicy.fingerprint(row)).isEqualTo(before);
        assertThat(row.getBaseUnit()).isEqualTo(FoodUnit.G);
        verify(masters, never()).save(any());
    }

    @Test
    void missingChangedAmbiguousOrWrongClassificationReferenceNeverFallsBackToFirstProfile() {
        FoodMaster original = master(77, 9300, "소고기불고기", "150");
        var food = leaf("beef-bulgogi", "소불고기", List.of(), "소고기불고기", original);
        var service = service(List.of(food));
        FoodMaster otherProfile = master(1, 1, "소고기불고기", "1");
        stubRows("소고기불고기", List.of(otherProfile));
        for (List<FoodMaster> current : List.<List<FoodMaster>>of(List.of(),
                List.of(master(77, 9300, "소고기불고기", "151")),
                List.of(original, original),
                List.of(master(77, 9300, "불고기덮밥", "150")))) {
            when(masters.findAllBySourceDatasetAndSourceRowNumberIn("food-db-v1", Set.of(9300L))).thenReturn(current);
            var resolved = service.resolveForPhoto("소불고기", 5);
            assertThat(resolved.selectionStatus()).isEqualTo("PROFILE_REQUIRED");
            assertThat(resolved.selectionRequired()).isTrue();
            assertThat(resolved.suggestedFoodMasterId()).isNull();
            assertThat(resolved.candidates()).extracting(candidate -> candidate.id()).containsExactly(1L);
        }
    }

    @Test
    void referenceUsesReviewedEffectiveUnitWithoutRewritingOriginalSourceUnit() {
        FoodMaster row = master(77, 9300, "달걀찜", "150");
        ReflectionTestUtils.setField(row, "baseUnit", FoodUnit.ML);
        String fingerprint = FoodCatalogPolicy.fingerprint(row);
        var food = leaf("egg-steamed", "달걀찜", List.of("계란찜"), "달걀찜", row);
        var unitPolicy = new FoodCatalogPolicy(List.of(
                new FoodCatalogPolicy.UnitCorrection(9300L, fingerprint, FoodUnit.G)), List.of());
        var service = new FoodMasterService(masters, unitPolicy, new FoodIdentityCatalog("reviewed-food-identities-2026-11-07-v1", List.of(food)));
        stubRows("달걀찜", List.of(row));
        when(masters.findAllBySourceDatasetAndSourceRowNumberIn("food-db-v1", Set.of(9300L))).thenReturn(List.of(row));

        var result = service.resolveForPhoto("계란찜", 5);

        assertThat(result.selectionStatus()).isEqualTo("REFERENCE_READY");
        assertThat(result.candidates()).singleElement().satisfies(candidate -> {
            assertThat(candidate.baseUnit()).isEqualTo(FoodUnit.G);
            assertThat(candidate.sourceBaseUnit()).isEqualTo(FoodUnit.ML);
            assertThat(candidate.unitCorrected()).isTrue();
        });
        assertThat(row.getBaseUnit()).isEqualTo(FoodUnit.ML);
        assertThat(FoodCatalogPolicy.fingerprint(row)).isEqualTo(fingerprint);
    }

    @Test
    void verifiedSourceReferenceIsNotEnoughWhenCurrentEquivalentKindHasAConflictingNutritionProfile() {
        FoodMaster reference = master(77, 9300, "소고기불고기", "150");
        var food = leaf("beef-bulgogi", "소불고기", List.of(), "소고기불고기", reference);
        var service = service(List.of(food));
        when(masters.findAllBySourceDatasetAndSourceRowNumberIn("food-db-v1", Set.of(9300L))).thenReturn(List.of(reference));
        stubRows("소고기불고기", List.of(reference, master(78, 9301, "소고기불고기", "151")));

        var result = service.resolveForPhoto("소불고기", 5);

        assertThat(result.selectionStatus()).isEqualTo("PROFILE_REQUIRED");
        assertThat(result.suggestedFoodMasterId()).isNull();
        assertThat(result.selectionRequired()).isTrue();
        assertThat(result.choices()).allSatisfy(choice -> assertThat(choice.suggestedFoodMasterId()).isNull());
        assertThat(FoodCatalogPolicy.fingerprint(reference)).isEqualTo(food.representative().fingerprint());
    }

    @Test
    void verifiedSourceReferenceDoesNotImplyProfileAgreementBeyondTwentyRowVerificationWindow() {
        FoodMaster reference = master(77, 9300, "소고기불고기", "150");
        var food = leaf("beef-bulgogi", "소불고기", List.of(), "소고기불고기", reference);
        var service = service(List.of(food));
        when(masters.findAllBySourceDatasetAndSourceRowNumberIn("food-db-v1", Set.of(9300L))).thenReturn(List.of(reference));
        List<FoodMaster> rows = new ArrayList<>();
        rows.add(reference);
        for (int i = 1; i <= 20; i++) rows.add(master(100 + i, 1000 + i, "소고기불고기", "150.00"));
        stubRows("소고기불고기", rows);

        var result = service.resolveForPhoto("소불고기", 5);

        assertThat(result.selectionStatus()).isEqualTo("PROFILE_REQUIRED");
        assertThat(result.suggestedFoodMasterId()).isNull();
        assertThat(result.candidates()).hasSize(5);

        stubRows("소고기불고기", rows.subList(0, 20));
        assertThat(service.resolveForPhoto("소불고기", 5).selectionStatus()).isEqualTo("REFERENCE_READY");
    }

    @Test
    void parentRemainsTypeRequiredWithOneAvailableChildAndOffersDiverseGroupsBeforeFiveResultCap() {
        var parent = FoodIdentityCatalogTest.food("bulgogi", "불고기", List.of(), List.of(),
                List.of("beef-bulgogi", "pork-bulgogi", "chicken-bulgogi"));
        var beef = leaf("beef-bulgogi", "소불고기", List.of(), "소고기불고기", null);
        var pork = leaf("pork-bulgogi", "돼지불고기", List.of(), "돼지고기불고기", null);
        var chicken = leaf("chicken-bulgogi", "닭불고기", List.of(), "닭고기불고기", null);
        var service = service(List.of(parent, beef, pork, chicken));
        List<FoodMaster> duplicates = new ArrayList<>();
        for (int i = 1; i <= 21; i++) duplicates.add(master(i, i, "소고기불고기", String.valueOf(100 + i)));
        stubRows("소고기불고기", duplicates);
        stubRows("돼지고기불고기", List.of(master(30, 30, "돼지고기불고기", "200")));
        stubRows("닭고기불고기", List.of(master(40, 40, "닭고기불고기", "200")));

        var result = service.resolveForPhoto("불고기", 5);
        assertThat(result.selectionStatus()).isEqualTo("TYPE_REQUIRED");
        assertThat(result.suggestedFoodMasterId()).isNull();
        assertThat(result.candidates()).extracting(candidate -> candidate.id()).containsExactly(1L, 30L, 40L, 2L, 3L);
        assertThat(result.choices()).extracting(choice -> choice.canonicalFoodId())
                .containsExactly("beef-bulgogi", "pork-bulgogi", "chicken-bulgogi");
        assertThat(service.search("불고기", 5)).isEqualTo(result.candidates());

        stubRows("돼지고기불고기", List.of());
        stubRows("닭고기불고기", List.of());
        assertThat(service.resolveForPhoto("불고기", 5).selectionStatus()).isEqualTo("TYPE_REQUIRED");
        verify(masters, never()).searchComplete(anyString(), anyString(), any());
    }

    @Test
    void unregisteredPhotoNameUsesExactPolicyNeverBroadLikeWhileUnknownTextRetainsLike() {
        var service = service(List.of(leaf("beef-bulgogi", "소불고기", List.of(), "소고기불고기", null)));
        when(masters.searchPhotoComplete("소고기", List.of("소고기"), PageRequest.of(0, 5))).thenReturn(List.of());
        when(masters.searchComplete("소고", "소고", PageRequest.of(0, 5))).thenReturn(List.of());

        assertThat(service.resolveForPhoto("소고기", 5).selectionStatus()).isEqualTo("NO_CATALOG_MATCH");
        assertThat(service.search("소고", 5)).isEmpty();
        verify(masters, never()).searchComplete(org.mockito.ArgumentMatchers.eq("소고기"), anyString(), any());
    }

    @Test
    void explicitLeafWithoutReviewedReferenceRequiresProfileEvenIfOnlyOneRowOrAllProfilesEquivalent() {
        var service = service(List.of(leaf("beef-bulgogi", "소불고기", List.of(), "소고기불고기", null)));
        stubRows("소고기불고기", List.of(master(1, 1, "소고기불고기", "150"), master(2, 2, "소고기불고기", "150")));
        assertThat(service.resolveForPhoto("소불고기", 5).selectionStatus()).isEqualTo("PROFILE_REQUIRED");
        verify(masters, never()).findAllBySourceDatasetAndSourceRowNumberIn(anyString(), anyCollection());
    }

    @Test
    void manualAliasSearchPrioritizesCanonicalRowsThenKeepsCompoundDiscoveryUpToRequestedLimit() {
        var service = service(List.of(leaf("kimbap", "김밥류", List.of("김밥"), "김밥", null)));
        FoodMaster firstProfile = master(1, 1, "김밥", "150");
        FoodMaster secondProfile = master(2, 2, "김밥", "200");
        stubRows("김밥", List.of(firstProfile, secondProfile));
        List<FoodMaster> discovery = new ArrayList<>();
        // The broad query may overlap canonical IDs; only IDs are deduplicated,
        // never distinct nutrition profiles sharing a food name.
        discovery.add(firstProfile);
        discovery.add(secondProfile);
        for (int i = 3; i <= 20; i++) discovery.add(master(i, i, "참치 김밥 " + i, "200"));
        when(masters.searchComplete("김밥", "김밥", PageRequest.of(0, 20))).thenReturn(discovery);
        when(masters.searchComplete("김밥", "김밥", PageRequest.of(0, 3))).thenReturn(discovery.subList(0, 3));

        var full = service.search("김 밥", 20);
        assertThat(full).hasSize(20);
        assertThat(full).extracting(candidate -> candidate.id()).doesNotHaveDuplicates().startsWith(1L, 2L);
        assertThat(full.get(0).calories()).isEqualByComparingTo("150");
        assertThat(full.get(1).calories()).isEqualByComparingTo("200");
        assertThat(full.get(2).name()).isEqualTo("참치 김밥 3");
        assertThat(service.search("김밥", 3)).extracting(candidate -> candidate.id()).containsExactly(1L, 2L, 3L);

        var photo = service.resolveForPhoto("김밥", 5);
        assertThat(photo.candidates()).extracting(candidate -> candidate.id()).containsExactly(1L, 2L);
        assertThat(photo.selectionStatus()).isEqualTo("PROFILE_REQUIRED");
    }

    @Test
    void manualSearchCanDiscoverAnExactUnavailableRawFoodWithoutBorrowingItForPhoto() {
        var unavailable = FoodIdentityCatalogTest.food("plain-tofu", "생두부", List.of(), List.of(), List.of());
        var service = service(List.of(unavailable));
        FoodMaster manuallyDiscoverable = master(90, 90, "생두부", "100");
        when(masters.searchComplete("생두부", "생두부", PageRequest.of(0, 20))).thenReturn(List.of(manuallyDiscoverable));

        assertThat(service.search("생두부")).extracting(candidate -> candidate.id()).containsExactly(90L);
        assertThat(service.resolveForPhoto("생두부", 5).candidates()).isEmpty();
        verify(masters, never()).searchPhotoComplete(anyString(), anyCollection(), any());
    }

    private FoodMasterService service(List<FoodIdentityCatalog.Food> foods) {
        return new FoodMasterService(masters, FoodCatalogPolicy.disabled(),
                new FoodIdentityCatalog("reviewed-food-identities-2026-11-07-v1", foods));
    }
    private void stubRows(String name, List<FoodMaster> rows) {
        when(masters.searchPhotoComplete(name, List.of(name), PageRequest.of(0, 21))).thenReturn(rows);
    }
    private static FoodIdentityCatalog.Food leaf(String id, String label, List<String> aliases, String name, FoodMaster reference) {
        return new FoodIdentityCatalog.Food(id, label, aliases, List.of(name), List.of(), reference == null ? null
                : new FoodIdentityCatalog.Representative(reference.getSourceRowNumber(), FoodCatalogPolicy.fingerprint(reference),
                        "검토된 원본 영양정보를 제안해요."));
    }
    static FoodMaster master(long id, long sourceRow, String name, String calories) {
        var row = new FoodMaster("food-db-v1", sourceRow, name, FoodMasterService.normalizeKeyword(name),
                new BigDecimal("100"), FoodUnit.G, new BigDecimal("100"), new BigDecimal(calories),
                new BigDecimal("10"), new BigDecimal("5"), new BigDecimal("4"), null, null, null);
        ReflectionTestUtils.setField(row, "id", id);
        return row;
    }
}
