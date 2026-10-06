package com.example.myserver.dto.food;

import com.example.myserver.domain.food.MealType;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.time.LocalDate;

public record FoodMasterRecordRequest(
        @NotNull LocalDate date,
        @NotNull MealType mealType,
        @NotNull Long foodMasterId,
        @NotNull @DecimalMin(value = "0.0", inclusive = false) @Digits(integer = 6, fraction = 2)
                BigDecimal amount,
        Boolean useCurrentMaster) {
    public FoodMasterRecordRequest(LocalDate date, MealType mealType, Long foodMasterId, BigDecimal amount) {
        this(date, mealType, foodMasterId, amount, null);
    }
}
