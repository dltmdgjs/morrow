package com.example.myserver.dto.food;

import java.math.BigDecimal;

public record FoodNutritionPreview(
        BigDecimal calories,
        BigDecimal carbohydrate,
        BigDecimal protein,
        BigDecimal fat) {}
