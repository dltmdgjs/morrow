package com.example.myserver.service;

import java.text.Normalizer;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * A generation-only grouping of catalog aliases, not a medical or training classification.
 * Different speeds, equipment or synonyms for one activity are alternatives, not separate
 * checklist tasks. Unknown activities keep their full normalized name; do not group all
 * CARDIO or STRENGTH activities together or infer a new exercise from a substring.
 * Never apply this policy when decoding stored messages or reading/completing saved plans.
 */
public final class WorkoutRecommendationPolicy {
    private static final Map<String, Set<String>> ALIASES = Map.ofEntries(
            Map.entry("walking", Set.of("걷기", "천천히걷기", "빠른걷기", "편안한걷기", "가벼운걷기",
                    "트레드밀걷기", "걷기운동", "출퇴근걷기", "walking", "walk", "briskwalking",
                    "slowwalking", "treadmillwalking", "commutewalking")),
            Map.entry("cycling", Set.of("자전거", "실내자전거", "산악자전거", "스피닝", "자전거타기",
                    "cycling", "biking", "indoorcycling", "stationarycycling", "mountainbiking", "spinning")),
            Map.entry("running", Set.of("러닝", "가벼운러닝", "트레드밀러닝", "인터벌러닝", "달리기",
                    "조깅", "마라톤", "running", "jogging", "treadmillrunning", "intervalrunning", "marathon")),
            Map.entry("hiking", Set.of("트레킹", "등산", "하이킹", "hiking", "trekking")),
            Map.entry("general_strength", Set.of("웨이트트레이닝", "근력운동일반", "고강도근력운동",
                    "웨이트머신운동", "strengthtraining", "weighttraining", "resistancetraining")),
            Map.entry("stretching", Set.of("스트레칭", "가벼운스트레칭", "stretching", "lightstretching")),
            Map.entry("swimming", Set.of("수영", "빠른수영", "swimming", "fastswimming")),
            Map.entry("climbing", Set.of("암벽등반", "클라이밍", "rockclimbing", "climbing")),
            Map.entry("stairs", Set.of("계단오르기", "계단오르내리기", "stairclimbing", "stairs")));

    private WorkoutRecommendationPolicy() {}

    public static String movementFamily(String name) {
        String normalized = Normalizer.normalize(name == null ? "" : name, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT).replaceAll("[\\s\\p{Z}]+", "");
        for (var family : ALIASES.entrySet())
            if (family.getValue().contains(normalized)) return family.getKey();
        return "name:" + normalized;
    }
}
