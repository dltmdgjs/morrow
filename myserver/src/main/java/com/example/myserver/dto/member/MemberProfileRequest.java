package com.example.myserver.dto.member;

import com.example.myserver.domain.member.*;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;

public record MemberProfileRequest(
        @NotBlank @Size(max = 100) String name,
        @NotNull Gender gender,
        @NotNull @Min(1) @Max(150) Integer age,
        @NotNull @DecimalMin("1.0") BigDecimal height,
        // Required for initial setup by MemberService. Omission on an existing profile
        // edits profile fields only; an explicit value retains the daily-weight upsert.
        @DecimalMin(value = "0.0", inclusive = false) BigDecimal currentWeight,
        @NotNull @DecimalMin("1.0") BigDecimal goalWeight,
        @NotNull @Positive Integer dailyCalorieGoal,
        @NotNull ActivityLevel activityLevel,
        Boolean automaticGoals,
        Boolean professionalGuidanceRequired) {
    /** Preserve source compatibility for the original profile contract. */
    public MemberProfileRequest(String name, Gender gender, Integer age, BigDecimal height,
            BigDecimal currentWeight, BigDecimal goalWeight, Integer dailyCalorieGoal, ActivityLevel activityLevel) {
        this(name, gender, age, height, currentWeight, goalWeight, dailyCalorieGoal, activityLevel, null, null);
    }
}
