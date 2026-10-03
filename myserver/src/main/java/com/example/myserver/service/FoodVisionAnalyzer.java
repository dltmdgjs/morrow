package com.example.myserver.service;

import com.example.myserver.dto.foodvision.FoodVisionAnalysis;

public interface FoodVisionAnalyzer {
    FoodVisionAnalysis analyze(ValidatedFoodImage image);
}
