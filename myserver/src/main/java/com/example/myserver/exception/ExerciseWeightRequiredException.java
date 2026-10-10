package com.example.myserver.exception;

import org.springframework.http.HttpStatus;

public class ExerciseWeightRequiredException extends ApiException {
    public static final String CODE = "EXERCISE_WEIGHT_REQUIRED";

    public ExerciseWeightRequiredException() {
        super(HttpStatus.UNPROCESSABLE_ENTITY,
                "소모 칼로리 계산에 사용할 체중 기록이 없습니다. 체중을 기록해 주세요.");
    }
}
