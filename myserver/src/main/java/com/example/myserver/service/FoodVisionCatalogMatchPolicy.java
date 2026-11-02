package com.example.myserver.service;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Reviewed whole-name equivalences for photo candidates, not a fuzzy matcher.
 * Cooking state and compound-food qualifiers are never stripped or inferred.
 * These keys only retrieve existing catalog rows; they do not create nutrition.
 */
public final class FoodVisionCatalogMatchPolicy {
    private static final Set<String> GENERIC_EGG_NAMES = Set.of("계란", "달걀");
    private static final List<String> RAW_EGG_NAMES = normalizedNames(
            "날계란", "날달걀", "계란_날것", "달걀_날것", "계란날것", "달걀날것");
    private static final List<String> BOILED_EGG_NAMES = normalizedNames(
            "삶은 계란", "삶은 달걀", "계란_삶은것", "달걀_삶은것", "계란삶은것", "달걀삶은것");
    private static final List<String> FRIED_EGG_NAMES = normalizedNames(
            "계란 프라이", "달걀 프라이", "계란 후라이", "달걀 후라이",
            "달걀부침(달걀후라이)", "계란부침(계란후라이)");
    private static final Map<String, List<String>> EXACT_PREPARATION_ALIASES = preparationAliases();
    private static final List<String> EXPLICIT_EGG_PREPARATIONS = explicitEggPreparations();

    private FoodVisionCatalogMatchPolicy() {}

    public static MatchRequest resolve(String detectedName) {
        String normalizedName = FoodMasterService.normalizeKeyword(detectedName)
                .replaceAll("\\p{Z}+", "");
        if (normalizedName.isBlank()) {
            throw new IllegalArgumentException("검색어를 입력해 주세요.");
        }
        if (GENERIC_EGG_NAMES.contains(normalizedName)) {
            // A generic egg does not identify whether it is raw, boiled or fried.
            // Only explicit preparations are offered for user confirmation.
            return new MatchRequest(normalizedName, EXPLICIT_EGG_PREPARATIONS, true);
        }
        List<String> reviewedAliases = EXACT_PREPARATION_ALIASES.get(normalizedName);
        return new MatchRequest(normalizedName,
                reviewedAliases == null ? List.of(normalizedName) : reviewedAliases, false);
    }

    private static Map<String, List<String>> preparationAliases() {
        Map<String, List<String>> aliases = new LinkedHashMap<>();
        for (List<String> preparation : List.of(RAW_EGG_NAMES, BOILED_EGG_NAMES, FRIED_EGG_NAMES)) {
            for (String name : preparation) {
                if (aliases.putIfAbsent(name, preparation) != null) {
                    throw new IllegalStateException("Photo-food preparation aliases must not overlap.");
                }
            }
        }
        return Map.copyOf(aliases);
    }

    private static List<String> explicitEggPreparations() {
        Set<String> names = new LinkedHashSet<>();
        names.addAll(RAW_EGG_NAMES);
        names.addAll(BOILED_EGG_NAMES);
        names.addAll(FRIED_EGG_NAMES);
        return List.copyOf(names);
    }

    private static List<String> normalizedNames(String... names) {
        return List.of(names).stream()
                .map(FoodMasterService::normalizeKeyword)
                .distinct()
                .toList();
    }

    public record MatchRequest(String normalizedName, List<String> eligibleSearchNames,
            boolean preparationRequired) {
        public MatchRequest {
            eligibleSearchNames = List.copyOf(eligibleSearchNames);
        }
    }
}
