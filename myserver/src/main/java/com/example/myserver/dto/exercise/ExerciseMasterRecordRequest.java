package com.example.myserver.dto.exercise;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;

public record ExerciseMasterRecordRequest(
        @NotNull LocalDate date,
        @NotNull Long exerciseMasterId,
        @NotNull @Min(1) @Max(1440) Integer durationMinutes) {}
