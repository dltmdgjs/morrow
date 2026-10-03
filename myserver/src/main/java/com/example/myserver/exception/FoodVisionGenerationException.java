package com.example.myserver.exception;

import org.springframework.http.HttpStatus;

public class FoodVisionGenerationException extends ApiException {
    public FoodVisionGenerationException() {
        super(HttpStatus.BAD_GATEWAY, "AI 음식 사진 분석 응답을 처리하지 못했습니다. 다시 시도해주세요.");
    }

    public FoodVisionGenerationException(Throwable cause) {
        this();
        initCause(cause);
    }
}
