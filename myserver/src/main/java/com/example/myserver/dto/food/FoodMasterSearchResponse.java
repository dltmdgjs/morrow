package com.example.myserver.dto.food;

import com.example.myserver.domain.food.FoodUnit;
import java.math.BigDecimal;

public record FoodMasterSearchResponse(
        Long id,
        String name,
        BigDecimal baseAmount,
        FoodUnit baseUnit,
        BigDecimal servingWeight,
        BigDecimal calories,
        BigDecimal carbohydrate,
        BigDecimal protein,
        BigDecimal fat,
        boolean nutritionComplete) {}
