package com.example.myserver.dto.foodvision;

import java.util.List;

public record FoodVisionAnalysis(List<FoodVisionDetection> foods) {}
