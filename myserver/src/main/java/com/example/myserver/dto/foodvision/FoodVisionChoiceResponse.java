package com.example.myserver.dto.foodvision;

import java.util.List;

/** Candidate IDs are scoped to the bounded candidates returned in this response. */
public record FoodVisionChoiceResponse(String canonicalFoodId, String label, List<Long> candidateIds,
        Long suggestedFoodMasterId) {
    public FoodVisionChoiceResponse { candidateIds = List.copyOf(candidateIds); }
}
