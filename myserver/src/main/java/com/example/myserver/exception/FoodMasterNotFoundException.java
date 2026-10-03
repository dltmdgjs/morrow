package com.example.myserver.exception;

import org.springframework.http.HttpStatus;

public class FoodMasterNotFoundException extends ApiException {
    public FoodMasterNotFoundException() {
        super(HttpStatus.NOT_FOUND, "선택한 음식이 존재하지 않거나 영양 정보가 완전하지 않습니다.");
    }
}
