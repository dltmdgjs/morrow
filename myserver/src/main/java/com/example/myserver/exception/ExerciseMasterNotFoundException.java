package com.example.myserver.exception;

import org.springframework.http.HttpStatus;

public class ExerciseMasterNotFoundException extends ApiException {
    public ExerciseMasterNotFoundException() {
        super(HttpStatus.NOT_FOUND, "운동 기준 데이터가 존재하지 않습니다.");
    }
}
