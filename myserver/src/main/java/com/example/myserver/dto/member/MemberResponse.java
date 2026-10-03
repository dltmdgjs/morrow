package com.example.myserver.dto.member;
import com.example.myserver.domain.member.*;
import java.math.BigDecimal;
public record MemberResponse(Long id,String email,String name,Gender gender,Integer age,BigDecimal height,BigDecimal goalWeight,Integer dailyCalorieGoal,ActivityLevel activityLevel,BigDecimal currentWeight,boolean profileCompleted) {}
