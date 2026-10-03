package com.example.myserver.dto.exercise;

import com.example.myserver.domain.exercise.ExerciseCategory;
import com.example.myserver.domain.exercise.ExerciseInputType;
import java.math.BigDecimal;

public record ExerciseMasterSearchResponse(
        Long id,
        String name,
        ExerciseCategory category,
        BigDecimal met,
        ExerciseInputType inputType) {}
