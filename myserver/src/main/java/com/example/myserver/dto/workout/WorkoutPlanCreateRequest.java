package com.example.myserver.dto.workout;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.time.LocalDate;

/** Only the immutable server-owned recommendation is accepted, never client-authored items. */
public record WorkoutPlanCreateRequest(@NotNull @Positive Long sourceMessageId, @NotNull LocalDate date) {}
