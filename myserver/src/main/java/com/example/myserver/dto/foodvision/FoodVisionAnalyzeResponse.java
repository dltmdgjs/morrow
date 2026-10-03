package com.example.myserver.dto.foodvision;

import java.util.List;

public record FoodVisionAnalyzeResponse(List<FoodVisionDetectionResponse> detections) {}
