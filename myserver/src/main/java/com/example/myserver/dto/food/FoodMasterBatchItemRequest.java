package com.example.myserver.dto.food;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;

public record FoodMasterBatchItemRequest(
        @NotNull Long foodMasterId,
        @NotNull @DecimalMin(value = "0.0", inclusive = false) @Digits(integer = 6, fraction = 2)
                BigDecimal amount) {}
