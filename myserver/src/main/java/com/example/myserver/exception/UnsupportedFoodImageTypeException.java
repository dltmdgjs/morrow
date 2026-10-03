package com.example.myserver.exception;

import org.springframework.http.HttpStatus;

public class UnsupportedFoodImageTypeException extends ApiException {
    public UnsupportedFoodImageTypeException() {
        super(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "JPEG, PNG, WebP 형식의 음식 사진만 업로드할 수 있습니다.");
    }
}
