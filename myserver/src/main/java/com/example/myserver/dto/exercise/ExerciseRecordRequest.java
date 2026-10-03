package com.example.myserver.dto.exercise;
import jakarta.validation.constraints.*;
import java.time.LocalDate;
public record ExerciseRecordRequest(@NotNull LocalDate date,@NotBlank @Size(max=150) String exerciseName,@NotNull @Positive Integer duration,@NotNull @PositiveOrZero Integer caloriesBurned) {}
