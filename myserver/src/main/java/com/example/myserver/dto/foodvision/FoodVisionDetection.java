package com.example.myserver.dto.foodvision;

import com.fasterxml.jackson.annotation.JsonPropertyDescription;

public record FoodVisionDetection(
        @JsonPropertyDescription("사진에서 확인한 음식의 간결한 한국어 일반명. 반드시 한글을 포함하며 영어 원문·번역 설명을 병기하지 않는다. 예: 햄버거, 감자튀김, 김밥, 우유. 영양정보·중량·브랜드를 추측하지 않는다.")
        String detectedName,
        FoodVisionConfidence confidence) {}
