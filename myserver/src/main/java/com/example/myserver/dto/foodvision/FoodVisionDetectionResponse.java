package com.example.myserver.dto.foodvision;

import com.example.myserver.dto.food.FoodMasterSearchResponse;
import java.util.List;

public record FoodVisionDetectionResponse(
        String detectedName,
        FoodVisionConfidence confidence,
        List<FoodMasterSearchResponse> candidates,
        boolean preparationRequired,
        String selectionStatus,
        String canonicalFoodId,
        Long suggestedFoodMasterId,
        String referenceBasis,
        String catalogPolicyVersion,
        boolean selectionRequired,
        List<FoodVisionChoiceResponse> choices) {
    public FoodVisionDetectionResponse {
        candidates = List.copyOf(candidates);
        choices = List.copyOf(choices);
    }

    public FoodVisionDetectionResponse(String detectedName, FoodVisionConfidence confidence,
            List<FoodMasterSearchResponse> candidates, boolean preparationRequired) {
        this(detectedName, confidence, candidates, preparationRequired,
                "LEGACY", null, null, null, null, true, List.of());
    }
}
