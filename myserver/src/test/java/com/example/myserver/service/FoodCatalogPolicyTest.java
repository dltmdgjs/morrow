package com.example.myserver.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.myserver.domain.food.FoodMaster;
import com.example.myserver.domain.food.FoodUnit;
import com.example.myserver.service.FoodCatalogPolicy.DuplicateAlias;
import com.example.myserver.service.FoodCatalogPolicy.UnitCorrection;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class FoodCatalogPolicyTest {
    @Test
    void correctsOnlyExplicitRowAndUnchangedValuesWithoutMutatingOriginal() {
        FoodMaster original = food(10, "food-db-v1", "100", "240");
        FoodCatalogPolicy policy = policy(original);
        assertThat(policy.unitFor(original)).isEqualTo(FoodUnit.G);
        assertThat(original.getBaseUnit()).isEqualTo(FoodUnit.ML);
        assertThat(original.getCalories()).isEqualByComparingTo("240");
        assertThat(policy.unitFor(food(11, "food-db-v1", "100", "240"))).isEqualTo(FoodUnit.ML);
        assertThat(policy.unitFor(food(10, "different-dataset", "100", "240"))).isEqualTo(FoodUnit.ML);
        assertThat(policy.unitFor(food(10, "food-db-v1", "100", "241"))).isEqualTo(FoodUnit.ML);
        assertThat(policy.unitFor(food(10, "food-db-v1", "120", "240"))).isEqualTo(FoodUnit.ML);
    }

    @Test
    void fingerprintIsScaleIndependentButNullIsNotZeroAndIdsDoNotMatter() {
        FoodMaster first = food(10, "food-db-v1", "100", "240");
        FoodMaster second = food(99, "another-dataset", "100.00", "240.00");
        ReflectionTestUtils.setField(first, "id", 42L);
        ReflectionTestUtils.setField(second, "id", 900L);
        assertThat(FoodCatalogPolicy.fingerprint(first)).isEqualTo(FoodCatalogPolicy.fingerprint(second));
        ReflectionTestUtils.setField(second, "sugar", BigDecimal.ZERO);
        assertThat(FoodCatalogPolicy.fingerprint(first)).isNotEqualTo(FoodCatalogPolicy.fingerprint(second));
    }

    @Test
    void allStoredFieldsParticipateInFingerprint() {
        FoodMaster original = food(10, "food-db-v1", "100", "240");
        FoodCatalogPolicy policy = policy(original);
        for (String field : List.of("name", "searchName", "servingWeight", "carbohydrate", "protein", "fat", "sugar", "fiber", "sodium")) {
            FoodMaster changed = food(10, "food-db-v1", "100", "240");
            ReflectionTestUtils.setField(changed, field, field.equals("name") || field.equals("searchName") ? "다른합성명" : new BigDecimal("99"));
            assertThat(policy.unitFor(changed)).as(field).isEqualTo(FoodUnit.ML);
        }
    }

    @Test
    void hidesOnlyUnchangedDuplicateWithAvailableCompleteRepresentative() {
        FoodMaster first = food(10, "food-db-v1", "100", "240");
        FoodMaster second = food(11, "food-db-v1", "100", "240");
        var policy = new FoodCatalogPolicy(List.of(), List.of(new DuplicateAlias(11, 10, FoodCatalogPolicy.fingerprint(first))));
        assertThat(policy.reviewedSourceRows()).containsExactlyInAnyOrder(10L, 11L);
        assertThat(policy.hiddenSourceRows(List.of(first, second))).containsExactly(11L);
        assertThat(policy.hiddenSourceRows(List.of(second))).isEmpty();
        assertThat(policy.hiddenSourceRows(List.of(first))).isEmpty();
        first.reviseNutrition(new BigDecimal("241"), first.getCarbohydrate(), first.getProtein(), first.getFat(), null, null, null);
        assertThat(policy.hiddenSourceRows(List.of(first, second))).isEmpty();
    }

    @Test
    void changedDuplicateIncompleteRepresentativeOtherDatasetAndKeyConflictRemainVisible() {
        FoodMaster first = food(10, "food-db-v1", "100", "240");
        FoodMaster second = food(11, "food-db-v1", "100", "240");
        var policy = new FoodCatalogPolicy(List.of(), List.of(new DuplicateAlias(11, 10, FoodCatalogPolicy.fingerprint(first))));
        assertThat(policy.hiddenSourceRows(List.of(first, food(11, "food-db-v1", "100", "999")))).isEmpty();
        assertThat(policy.hiddenSourceRows(List.of(first, food(11, "another", "100", "240")))).isEmpty();
        assertThat(policy.hiddenSourceRows(List.of(first, second, food(10, "food-db-v1", "100", "240")))).isEmpty();
        ReflectionTestUtils.setField(first, "carbohydrate", null);
        assertThat(policy.hiddenSourceRows(List.of(first, second))).isEmpty();
    }

    @Test
    void correctedDuplicatesKeepSameUnitAndDoNotRemapIds() {
        FoodMaster first = food(10, "food-db-v1", "100", "240");
        FoodMaster second = food(11, "food-db-v1", "100", "240");
        String hash = FoodCatalogPolicy.fingerprint(first);
        var policy = new FoodCatalogPolicy(List.of(new UnitCorrection(10, hash, FoodUnit.G), new UnitCorrection(11, hash, FoodUnit.G)),
                List.of(new DuplicateAlias(11, 10, hash)));
        assertThat(policy.unitFor(first)).isEqualTo(FoodUnit.G);
        assertThat(policy.unitFor(second)).isEqualTo(FoodUnit.G);
        assertThat(policy.hiddenSourceRows(List.of(first, second))).containsExactly(11L);
        assertThat(second.getSourceRowNumber()).isEqualTo(11L);
        assertThat(second.getBaseUnit()).isEqualTo(FoodUnit.ML);
    }

    @Test
    void disabledPolicyIsReversibleWithoutAnyResourceOrSourceChanges() {
        var policy = FoodCatalogPolicy.disabled();
        assertThat(policy.enabled()).isFalse();
        assertThat(policy.version()).isNull();
        assertThat(policy.reviewedSourceRows()).isEmpty();
        assertThat(policy.hiddenSourceRows(List.of(food(10, "food-db-v1", "100", "240")))).isEmpty();
        assertThat(policy.unitFor(food(10, "food-db-v1", "100", "240"))).isEqualTo(FoodUnit.ML);
        assertThatThrownBy(() -> policy.unitFor(null)).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsInvalidRowsHashesUnitsDuplicateKeysAndAliasChains() {
        String hash = "a".repeat(64);
        for (UnitCorrection correction : List.of(new UnitCorrection(0, hash, FoodUnit.G),
                new UnitCorrection(1, "bad", FoodUnit.G), new UnitCorrection(1, hash, FoodUnit.ML))) {
            assertThatThrownBy(() -> new FoodCatalogPolicy(List.of(correction), List.of())).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new FoodCatalogPolicy(List.of(new UnitCorrection(1, hash, FoodUnit.G), new UnitCorrection(1, hash, FoodUnit.G)), List.of()))
                .isInstanceOf(IllegalArgumentException.class);
        for (DuplicateAlias alias : List.of(new DuplicateAlias(1, 1, hash), new DuplicateAlias(0, 1, hash),
                new DuplicateAlias(2, 1, "bad"))) {
            assertThatThrownBy(() -> new FoodCatalogPolicy(List.of(), List.of(alias))).isInstanceOf(IllegalArgumentException.class);
        }
        assertThatThrownBy(() -> new FoodCatalogPolicy(List.of(), List.of(new DuplicateAlias(2, 1, hash), new DuplicateAlias(3, 2, hash))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new FoodCatalogPolicy(List.of(new UnitCorrection(1, hash, FoodUnit.G)), List.of(new DuplicateAlias(2, 1, hash))))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void bundledManifestLoadsAndContainsNoRawNutritionData() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        var policy = new FoodCatalogPolicy(mapper, true);
        assertThat(policy.enabled()).isTrue();
        assertThat(policy.version()).isEqualTo("food-catalog-2026-10-07-v1");
        try (var input = getClass().getResourceAsStream("/data/food-catalog-review-v1.json")) {
            var data = mapper.readTree(input);
            assertThat(data.get("unitCorrections").size()).isEqualTo(2144);
            assertThat(data.get("duplicateAliases").size()).isEqualTo(631);
            assertThat(policy.reviewedSourceRows()).hasSize(1125);
            assertThat(data.get("unitCorrections").get(0).has("name")).isFalse();
            assertThat(data.get("unitCorrections").get(0).has("calories")).isFalse();
            assertThat(data.get("reviewBasis").asText()).isEqualTo("APPLICATION_REVIEWED_NOT_OFFICIAL");
            // Named solid-food families must not accidentally admit soups or ambiguous nurungji.
            for (var correction : data.get("unitCorrections")) {
                assertThat(correction.get("sourceRowNumber").asLong()).isNotIn(16583L, 16638L, 17599L, 16374L);
            }
        }
        assertThat(new FoodCatalogPolicy(mapper, false).enabled()).isFalse();
    }

    private static FoodCatalogPolicy policy(FoodMaster food) {
        return new FoodCatalogPolicy(List.of(new UnitCorrection(food.getSourceRowNumber(), FoodCatalogPolicy.fingerprint(food), FoodUnit.G)), List.of());
    }
    private static FoodMaster food(long row, String dataset, String base, String calories) {
        return new FoodMaster(dataset, row, "합성음식", "합성음식", new BigDecimal(base), FoodUnit.ML,
                new BigDecimal("200"), new BigDecimal(calories), new BigDecimal("25"), new BigDecimal("10"),
                new BigDecimal("5"), null, null, null);
    }
}
