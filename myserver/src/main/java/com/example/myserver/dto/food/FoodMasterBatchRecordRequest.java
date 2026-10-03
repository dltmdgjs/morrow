package com.example.myserver.dto.food;

import com.example.myserver.domain.food.MealType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.List;

public record FoodMasterBatchRecordRequest(
        @NotNull LocalDate date,
        @NotNull MealType mealType,
        @NotNull @Size(min = 1, max = 10) List<@NotNull @Valid FoodMasterBatchItemRequest> items) {}
