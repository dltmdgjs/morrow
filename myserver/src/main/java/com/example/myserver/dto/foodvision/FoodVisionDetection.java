package com.example.myserver.dto.foodvision;

public record FoodVisionDetection(
        String detectedName,
        FoodVisionConfidence confidence) {}
