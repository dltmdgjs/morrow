package com.example.myserver.dto.exercise;

import com.example.myserver.domain.exercise.ExerciseCategory;
import com.example.myserver.domain.exercise.ExerciseInputType;
import java.math.BigDecimal;

public record ExerciseEstimateResponse(
        Long exerciseMasterId,
        String exerciseName,
        ExerciseCategory category,
        ExerciseInputType inputType,
        BigDecimal met,
        Integer durationMinutes,
        BigDecimal bodyWeightUsed,
        Integer estimatedCalories) {}
