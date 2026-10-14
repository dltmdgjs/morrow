package com.example.myserver.dto.foodvision;

import com.example.myserver.dto.food.FoodMasterSearchResponse;
import java.util.List;

public record FoodVisionDetectionResponse(
        String detectedName,
        FoodVisionConfidence confidence,
        List<FoodMasterSearchResponse> candidates,
        boolean preparationRequired) {}
