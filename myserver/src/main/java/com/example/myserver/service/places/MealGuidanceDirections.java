package com.example.myserver.service.places;

import java.util.List;
import java.util.Map;
import java.util.Set;

/** Closed, locally reviewed search groups. Neither actual menus nor inferred nutrient values. */
public final class MealGuidanceDirections {
    private MealGuidanceDirections() {}
    public record Direction(String id, String title, List<String> searchTypes, List<String> orderingTips,
                            Set<String> relevantEvidence) {}
    private static final Set<String> MEAL_EVIDENCE = Set.of("SAVED_GOAL", "TODAY_FOOD", "RECENT_FOOD",
            "WEIGHT_LOSS_GOAL", "WEIGHT_GAIN_GOAL", "WEIGHT_MAINTAIN_GOAL", "PREVIOUS_DAY");
    private static final Set<String> RECORD_EVIDENCE = Set.of("TODAY_FOOD", "RECENT_FOOD", "TODAY_EXERCISE", "RECENT_EXERCISE", "PREVIOUS_DAY");
    public static final Map<String, Direction> ALL = Map.of(
            "BALANCED_MEAL", new Direction("BALANCED_MEAL", "한 끼 구성을 함께 고르기",
                    List.of("korean_restaurant", "japanese_restaurant", "mediterranean_restaurant"),
                    List.of("식사 구성을 고를 수 있다면 곡류·단백질 식품·채소를 함께 선택해 보세요.",
                            "곁들임과 조리 방식을 선택할 수 있는지 확인해 보세요."),
                    Set.of("SAVED_GOAL", "TODAY_FOOD", "RECENT_FOOD", "TODAY_EXERCISE", "RECENT_EXERCISE",
                            "WEIGHT_LOSS_GOAL", "WEIGHT_GAIN_GOAL", "WEIGHT_MAINTAIN_GOAL", "PREVIOUS_DAY")),
            "PROTEIN_OPTIONS", new Direction("PROTEIN_OPTIONS", "단백질 식품 선택지 살펴보기",
                    List.of("seafood_restaurant", "steak_house", "barbecue_restaurant"),
                    List.of("단백질 식품을 선택할 수 있다면 조리 방식과 곁들임을 함께 확인해 보세요.",
                            "소스를 따로 받을 수 있다면 양을 조절해 보세요."), RECORD_EVIDENCE),
            "FLEXIBLE_PORTION", new Direction("FLEXIBLE_PORTION", "분량을 조절하기 편한 선택",
                    List.of("salad_shop", "sandwich_shop", "vegetarian_restaurant", "vegan_restaurant"),
                    List.of("분량이나 소스를 선택할 수 있다면 배고픔과 식사 일정을 고려해 정해 보세요.",
                            "기본 구성을 확인한 뒤 필요한 곁들임을 선택해 보세요."), MEAL_EVIDENCE),
            "EXERCISE_RECOVERY", new Direction("EXERCISE_RECOVERY", "운동한 날의 식사 챙기기",
                    List.of("korean_restaurant", "japanese_restaurant", "mediterranean_restaurant", "seafood_restaurant"),
                    List.of("운동 후 식사를 고를 수 있다면 곡류와 단백질 식품을 함께 살펴보세요.",
                            "수분을 함께 챙길 수 있다면 식사와 같이 마셔 보세요."),
                    Set.of("TODAY_EXERCISE")));
    public static Set<String> allowedTypes() {
        return ALL.values().stream().flatMap(direction -> direction.searchTypes().stream()).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }
}
