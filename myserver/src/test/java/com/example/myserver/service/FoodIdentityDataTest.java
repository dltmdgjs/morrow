package com.example.myserver.service;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.myserver.domain.food.FoodMaster;
import com.example.myserver.service.FoodMasterCsvImporter.FoodMasterRow;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Assumptions;
import org.springframework.core.io.ClassPathResource;

/** Independent CSV-backed assertions: no database, model, network, or application context. */
class FoodIdentityDataTest {
    private static final String VERSION = "reviewed-food-identities-2026-11-07-v1";
    private static final String CSV = "data/food-master-v1.csv";
    private final JsonNode document = read("data/food-identities-v1.json");
    private final JsonNode review = read("data/food-identities-review-v1.json");
    private List<FoodMasterRow> rows;
    private final Map<String, JsonNode> foods = foods();

    @Test
    void boundsReviewedSeedAndValidatesWholeNameOwnershipAndAcyclicReferences() {
        assertThat(document.path("schemaVersion").asInt()).isEqualTo(1);
        assertThat(document.path("policyVersion").asText()).isEqualTo(VERSION);
        assertThat(document.path("sourceDataset").asText()).isEqualTo("food-db-v1");
        assertThat(document.path("reviewedOn").asText()).isEqualTo("2026-11-07");
        assertThat(foods).hasSize(60);
        Map<String, String> owners = new HashMap<>();
        for (JsonNode food : foods.values()) {
            String id = food.path("id").asText();
            assertThat(id).matches("[a-z][a-z0-9-]{0,79}");
            assertThat(food.path("label").asText()).isNotBlank();
            List<String> ownedNames = new ArrayList<>(List.of(food.path("label").asText()));
            ownedNames.addAll(strings(food.path("aliases")));
            ownedNames.addAll(strings(food.path("catalogNames")));
            for (String name : ownedNames) {
                String normalized = FoodMasterService.normalizeKeyword(name);
                String existing = owners.putIfAbsent(normalized, id);
                assertThat(existing == null || existing.equals(id)).as("whole-name ownership: %s", name).isTrue();
            }
            assertThat(strings(food.path("children"))).doesNotHaveDuplicates().allMatch(foods::containsKey);
            assertThat(groupCount(id, new HashSet<>(), 1)).as("all seed groups fit the photo cap for %s", id)
                    .isLessThanOrEqualTo(FoodVisionMatchService.MAX_CANDIDATES);
            if (!food.path("children").isEmpty()) assertThat(food.path("representative").isNull()).isTrue();
        }
        assertThat(foods.values().stream().filter(f -> !f.path("children").isEmpty())).hasSize(15);
    }

    @Test
    void recomputesEveryReviewedRepresentativeUsingActualJavaImporterAndFullStoredFingerprint() {
        requireCsv();
        Map<Long, FoodMasterRow> byRow = new HashMap<>();
        rows.forEach(row -> byRow.put(row.sourceRowNumber(), row));
        Map<Long, Long> reviewedDuplicateTargets = new HashMap<>();
        for (JsonNode alias : read("data/food-catalog-review-v1.json").path("duplicateAliases")) {
            reviewedDuplicateTargets.put(alias.path("sourceRowNumber").asLong(), alias.path("representativeSourceRowNumber").asLong());
        }
        int referenceCount = 0;
        for (JsonNode food : foods.values()) {
            JsonNode representative = food.path("representative");
            if (representative.isNull()) continue;
            referenceCount++;
            assertThat(food.path("children")).isEmpty();
            long sourceRow = representative.path("sourceRowNumber").asLong();
            FoodMasterRow selected = byRow.get(sourceRow);
            assertThat(selected).as("current source row for %s", food.path("id").asText()).isNotNull();
            List<FoodMasterRow> candidates = candidates(food);
            assertThat(candidates).isNotEmpty().contains(selected).allMatch(FoodMasterRow::nutritionComplete);
            assertThat(candidates.stream().map(FoodIdentityDataTest::nutritionProfile).distinct()).hasSize(1);
            assertThat(representative.path("fingerprint").asText()).matches("[a-f0-9]{64}")
                    .isEqualTo(FoodCatalogPolicy.fingerprint(master(selected)));
            assertThat(representative.path("reason").asText()).contains("DB 기본 참고값이며 실제 조리·분량과 다를 수 있음");
            // More than one row is acceptable only when all alternatives are
            // already explicitly reviewed as identical direct duplicates of this row.
            for (FoodMasterRow candidate : candidates) {
                if (candidate.sourceRowNumber() != sourceRow) {
                    assertThat(reviewedDuplicateTargets.get(candidate.sourceRowNumber())).isEqualTo(sourceRow);
                    assertThat(FoodCatalogPolicy.fingerprint(master(candidate)))
                            .isEqualTo(FoodCatalogPolicy.fingerprint(master(selected)));
                }
            }
        }
        assertThat(referenceCount).isEqualTo(8);
    }

    @Test
    void frozenAuditCountsMatchTheBundledCsvIncludingUnresolvedVariation() throws Exception {
        requireCsv();
        byte[] source;
        try (var input = new ClassPathResource(CSV).getInputStream()) { source = input.readAllBytes(); }
        assertThat(review.path("sourceSha256").asText())
                .isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(source)));
        assertThat(review.path("policyVersion").asText()).isEqualTo(VERSION);
        assertThat(review.path("reviewBasis").asText()).isEqualTo("APPLICATION_REVIEWED_NOT_OFFICIAL");
        assertThat(rows).hasSize(FoodMasterCsvImporter.EXPECTED_ROWS);
        int covered = 0;
        int variations = 0;
        int unavailable = 0;
        Set<String> reviewedIds = new HashSet<>();
        for (JsonNode entry : review.path("nodeReview")) {
            String id = entry.path("id").asText();
            assertThat(reviewedIds.add(id)).isTrue();
            JsonNode food = foods.get(id);
            assertThat(food).isNotNull();
            List<FoodMasterRow> candidates = candidates(food);
            long profileCount = candidates.stream().map(FoodIdentityDataTest::nutritionProfile).distinct().count();
            long fingerprintCount = candidates.stream().map(FoodIdentityDataTest::master).map(FoodCatalogPolicy::fingerprint).distinct().count();
            assertThat(entry.path("catalogNameCount").asInt()).isEqualTo(food.path("catalogNames").size());
            assertThat(entry.path("sourceRowCount").asInt()).isEqualTo(candidates.size());
            assertThat(entry.path("distinctNutritionProfileCount").asLong()).isEqualTo(profileCount);
            assertThat(entry.path("distinctStoredFingerprintCount").asLong()).isEqualTo(fingerprintCount);
            String decision = !food.path("children").isEmpty() ? "FOOD_TYPE_CHOICE_REQUIRED"
                    : candidates.isEmpty() ? "NO_EXACT_CATALOG_ROW"
                    : !food.path("representative").isNull() ? "REVIEWED_REFERENCE_ONLY"
                    : "NUTRITION_PROFILE_CHOICE_REQUIRED";
            assertThat(entry.path("decision").asText()).isEqualTo(decision);
            if (profileCount > 1) {
                variations++;
                assertThat(food.path("representative").isNull()).isTrue();
                assertThat(review.path("unresolvedVariationCounts")).anyMatch(entry::equals);
            }
            if (decision.equals("NO_EXACT_CATALOG_ROW")) unavailable++;
            covered += candidates.size();
        }
        assertThat(reviewedIds).containsExactlyInAnyOrderElementsOf(foods.keySet());
        assertThat(covered).isEqualTo(220).isEqualTo(review.path("summary").path("coveredSourceRowCount").asInt());
        assertThat(variations).isEqualTo(41).isEqualTo(review.path("unresolvedVariationCounts").size());
        assertThat(unavailable).isEqualTo(2);
    }

    @Test
    void reviewedCatalogNamesExistButPlainUnavailableFoodsAreNotBorrowedFromCompounds() {
        requireCsv();
        Set<String> sourceNames = new HashSet<>(rows.stream().map(FoodMasterRow::name).toList());
        for (JsonNode food : foods.values()) assertThat(strings(food.path("catalogNames"))).allMatch(sourceNames::contains);
        assertThat(sourceNames).doesNotContain("두부", "달걀", "계란", "사과", "바나나", "양파", "마늘", "우유");
    }

    @Test
    void preservesSpeciesPreparationAndFoodTypeInsteadOfBorrowingCompoundNames() {
        assertThat(owner("물냉면")).isEqualTo(owner("냉면_물냉면")).isEqualTo("noodle-naengmyeon-water");
        assertThat(owner("냉면")).isEqualTo("noodle-naengmyeon").isNotEqualTo(owner("물냉면"));
        assertThat(strings(foods.get("meat-bulgogi").path("children")))
                .containsExactlyInAnyOrder("meat-beef-bulgogi", "meat-pork-bulgogi", "meat-duck-bulgogi");
        assertThat(owner("불고기버거")).isNull();
        assertThat(owner("계란")).isEqualTo("egg").isNotEqualTo(owner("삶은 계란"));
        assertThat(owner("계란 덮밥")).isNull();
        assertThat(owner("두부")).isEqualTo("tofu").isNotEqualTo(owner("두부김치"));
        assertThat(strings(foods.get("tofu").path("children"))).doesNotContain("tofu-kimchi");
        assertThat(foods.get("tofu-plain").path("catalogNames")).isEmpty();
        assertThat(foods.get("egg-raw").path("catalogNames")).isEmpty();
        assertThat(owner("김치")).isEqualTo("kimchi").isNotEqualTo(owner("배추김치"));
        assertThat(owner("고추장 삼겹살구이")).isNotEqualTo(owner("삼겹살구이"));
        assertThat(owner("아이스 아메리카노")).isNotEqualTo(owner("따뜻한 아메리카노"));
    }

    private int groupCount(String id, Set<String> path, int depth) {
        assertThat(depth).isLessThanOrEqualTo(4);
        assertThat(path.add(id)).as("acyclic reference at %s", id).isTrue();
        JsonNode food = foods.get(id);
        List<String> children = strings(food.path("children"));
        int groups = children.isEmpty() || !food.path("catalogNames").isEmpty() ? 1 : 0;
        for (String child : children) groups += groupCount(child, path, depth + 1);
        path.remove(id);
        return groups;
    }

    private String owner(String query) {
        String normalized = FoodMasterService.normalizeKeyword(query);
        for (JsonNode food : foods.values()) {
            List<String> names = new ArrayList<>(List.of(food.path("label").asText()));
            names.addAll(strings(food.path("aliases")));
            names.addAll(strings(food.path("catalogNames")));
            if (names.stream().anyMatch(name -> FoodMasterService.normalizeKeyword(name).equals(normalized))) return food.path("id").asText();
        }
        return null;
    }

    private List<FoodMasterRow> candidates(JsonNode food) {
        List<String> names = strings(food.path("catalogNames"));
        return rows.stream().filter(row -> names.contains(row.name())).toList();
    }

    private void requireCsv() {
        ClassPathResource source = new ClassPathResource(CSV);
        Assumptions.assumeTrue(source.exists(), "Optional local food-master CSV is not distributed in clean checkouts");
        rows = new FoodMasterCsvImporter(null).parse(source);
    }

    private Map<String, JsonNode> foods() {
        Map<String, JsonNode> result = new LinkedHashMap<>();
        for (JsonNode food : document.path("foods")) {
            assertThat(result.putIfAbsent(food.path("id").asText(), food)).as("unique canonical ID").isNull();
        }
        return result;
    }

    private static List<String> strings(JsonNode array) {
        assertThat(array.isArray()).isTrue();
        List<String> result = new ArrayList<>();
        array.forEach(value -> result.add(value.asText()));
        return result;
    }

    private static List<String> nutritionProfile(FoodMasterRow row) {
        return Arrays.asList(decimal(row.baseAmount()), row.baseUnit().value(), decimal(row.servingWeight()),
                decimal(row.calories()), decimal(row.carbohydrate()), decimal(row.protein()), decimal(row.fat()),
                decimal(row.sugar()), decimal(row.fiber()), decimal(row.sodium()));
    }

    private static String decimal(BigDecimal value) {
        return value == null ? null : value.stripTrailingZeros().toPlainString();
    }

    private static FoodMaster master(FoodMasterRow row) {
        return new FoodMaster(FoodCatalogPolicy.SOURCE_DATASET, row.sourceRowNumber(), row.name(), row.searchName(),
                row.baseAmount(), row.baseUnit(), row.servingWeight(), row.calories(), row.carbohydrate(), row.protein(),
                row.fat(), row.sugar(), row.fiber(), row.sodium());
    }

    private static JsonNode read(String path) {
        try (var input = new ClassPathResource(path).getInputStream()) { return new ObjectMapper().readTree(input); }
        catch (IOException error) { throw new IllegalStateException("Cannot read reviewed identity data: " + path, error); }
    }
}
