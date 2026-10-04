package com.example.myserver.dto.places;

import java.util.List;

/** Only validated selections and server-owned text. Never model-authored nutrition, names or URLs. */
public record MenuComparisonResponse(String status, String provider, int inputMenuCount,
        int comparedMenuCount, List<Ranking> rankings) {
    public record Ranking(String comparisonRef, List<String> reasons, List<String> limitations, String comparisonBasis) {}
    public static MenuComparisonResponse empty(String status, int inputCount) {
        return new MenuComparisonResponse(status, "OPENAI", inputCount, 0, List.of());
    }
}
