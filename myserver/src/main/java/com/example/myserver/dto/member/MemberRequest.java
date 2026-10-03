package com.example.myserver.dto.member;
import com.example.myserver.domain.member.*;
import jakarta.validation.constraints.*;
import java.math.BigDecimal;
public record MemberRequest(
 @NotBlank @Email String email, @NotBlank @Size(min=8,max=100) String password, @NotBlank @Size(max=100) String name,
 @NotNull Gender gender, @NotNull @Min(1) @Max(150) Integer age,
 @NotNull @DecimalMin("1.0") BigDecimal height, @NotNull @DecimalMin("1.0") BigDecimal goalWeight,
 @NotNull @Positive Integer dailyCalorieGoal, @NotNull ActivityLevel activityLevel) {}
