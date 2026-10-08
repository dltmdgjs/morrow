package com.example.myserver.exception;

import java.time.LocalDateTime;
import java.util.Map;

public record ExerciseWeightRequiredErrorResponse(
        int status,
        String message,
        Map<String, String> errors,
        LocalDateTime timestamp,
        String code) {}
