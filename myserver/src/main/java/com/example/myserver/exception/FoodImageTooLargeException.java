package com.example.myserver.exception;

import org.springframework.http.HttpStatus;

public class FoodImageTooLargeException extends ApiException {
    public FoodImageTooLargeException() {
        super(HttpStatus.PAYLOAD_TOO_LARGE, "음식 사진은 10MB 이하여야 합니다.");
    }
}
