package com.example.myserver.service;

import com.example.myserver.domain.exercise.ExerciseCategory;
import java.text.Normalizer;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * A generation-only grouping for a small complementary session, not a medical prescription.
 * Different speeds, equipment or synonyms for one activity are alternatives, not separate
 * checklist tasks. A second, broad role guard prevents different cardio activities (e.g.
 * walking + cycling) from filling the same session. Unknown names are not guessed from
 * substrings; their role remains OTHER unless the catalog supplies a recognized category.
 * Never apply this policy when decoding stored messages or reading/completing saved plans.
 */
public final class WorkoutRecommendationPolicy {
    public enum WorkoutRole { CARDIO, STRENGTH, MOBILITY, OTHER }

    private static final Set<String> CARDIO_FAMILIES = Set.of("walking", "cycling", "running", "hiking", "swimming", "stairs");
    private static final Set<String> STRENGTH_NAMES = Set.of("플랭크", "plank", "팔굽혀펴기", "pushup", "pushups",
            "스쿼트", "스쿼트운동", "squat", "squats", "맨몸운동", "bodyweighttraining", "필라테스", "pilates");
    private static final Set<String> UNCLASSIFIED_NAMES = Set.of("명상", "meditation", "재활운동", "rehabilitationexercise");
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
        String normalized = normalizedName(name);
        for (var family : ALIASES.entrySet())
            if (family.getValue().contains(normalized)) return family.getKey();
        return "name:" + normalized;
    }

    /** Server-owned role metadata. In particular the legacy FLEXIBILITY plank entry is
     * strength, not a stretching complement. No source row is modified by this override. */
    public static WorkoutRole workoutRole(String name, ExerciseCategory category) {
        String normalized = normalizedName(name);
        if (UNCLASSIFIED_NAMES.contains(normalized)) return WorkoutRole.OTHER;
        if (STRENGTH_NAMES.contains(normalized)) return WorkoutRole.STRENGTH;
        String family = movementFamily(name);
        if (CARDIO_FAMILIES.contains(family)) return WorkoutRole.CARDIO;
        if (family.equals("general_strength")) return WorkoutRole.STRENGTH;
        if (family.equals("stretching")) return WorkoutRole.MOBILITY;
        if (category == null) return WorkoutRole.OTHER;
        return switch (category) {
            case CARDIO, DANCE -> WorkoutRole.CARDIO;
            case STRENGTH -> WorkoutRole.STRENGTH;
            case FLEXIBILITY -> WorkoutRole.MOBILITY;
            case SPORTS, DAILY_ACTIVITY, OTHER -> WorkoutRole.OTHER;
        };
    }

    private static String normalizedName(String name) {
        return Normalizer.normalize(name == null ? "" : name, Normalizer.Form.NFKC)
                .toLowerCase(Locale.ROOT).replaceAll("[\\s\\p{Z}]+", "");
    }
}
