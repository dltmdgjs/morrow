package com.example.myserver.dto.workout;

import jakarta.validation.constraints.NotNull;
import java.time.LocalDate;

/** A date fence prevents an old screen from writing to a different day after midnight. */
public record WorkoutPlanCompleteRequest(@NotNull LocalDate date) {}
