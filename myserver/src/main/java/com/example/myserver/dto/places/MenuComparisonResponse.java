package com.example.myserver.dto.places;

import java.util.List;
import com.fasterxml.jackson.annotation.JsonInclude;

/** Only validated selections and server-owned text. Never model-authored nutrition, names or URLs. */
public record MenuComparisonResponse(String status, String provider, int inputMenuCount,
        int comparedMenuCount, List<Ranking> rankings) {
    public record Ranking(String comparisonRef, List<String> reasons, List<String> limitations, String comparisonBasis,
            @JsonInclude(JsonInclude.Include.NON_NULL) Explanation explanation) {
        public Ranking(String comparisonRef, List<String> reasons, List<String> limitations, String comparisonBasis) {
            this(comparisonRef, reasons, limitations, comparisonBasis, null);
        }
    }
    /** Rendered solely from validated owned records and official menu facts; never model-authored text. */
    public record Explanation(String type, String summary, List<String> tradeoffs,
            @JsonInclude(JsonInclude.Include.NON_NULL) List<String> details) {
        public Explanation(String type, String summary, List<String> tradeoffs) {
            this(type, summary, tradeoffs, null);
        }
    }
    public static MenuComparisonResponse empty(String status, int inputCount) {
        return new MenuComparisonResponse(status, "OPENAI", inputCount, 0, List.of());
    }
}
