package com.example.myserver.dto.member;

import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

/** Transient calculation input. None of these values are saved by the preview endpoint. */
public record GoalPreviewRequest(
        @NotNull Gender gender,
        @NotNull Integer age,
        @NotNull BigDecimal height,
        @NotNull BigDecimal currentWeight,
        @NotNull BigDecimal goalWeight,
        @NotNull ActivityLevel activityLevel,
        @NotNull Boolean professionalGuidanceRequired) {}
