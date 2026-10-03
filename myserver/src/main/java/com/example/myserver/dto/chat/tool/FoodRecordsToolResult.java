package com.example.myserver.dto.chat.tool;

import com.example.myserver.domain.food.MealType;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public record FoodRecordsToolResult(
        LocalDate startDate,
        LocalDate endDate,
        long recordCount,
        int returnedCount,
        boolean truncated,
        List<FoodFact> records) {

    public FoodRecordsToolResult {
        records = List.copyOf(records);
    }

    public record FoodFact(
            LocalDate date,
            MealType mealType,
            String foodName,
            Integer calories,
            BigDecimal carbohydrate,
            BigDecimal protein,
            BigDecimal fat) {}
}
