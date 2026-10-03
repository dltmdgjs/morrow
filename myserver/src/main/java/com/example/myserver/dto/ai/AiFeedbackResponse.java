package com.example.myserver.dto.ai;

public record AiFeedbackResponse(
        String summary,
        String weightFeedback,
        String nutritionFeedback,
        String exerciseFeedback,
        String dataQualityMessage) {}
