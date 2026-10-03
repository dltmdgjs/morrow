package com.example.myserver.domain.food;

import com.fasterxml.jackson.annotation.JsonValue;

public enum FoodUnit {
    G("g"),
    ML("ml");

    private final String value;

    FoodUnit(String value) {
        this.value = value;
    }

    @JsonValue
    public String value() {
        return value;
    }

    public static FoodUnit parse(String value) {
        if (value == null) {
            throw new IllegalArgumentException("음식 단위가 필요합니다.");
        }
        return switch (value.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "g" -> G;
            case "ml" -> ML;
            default -> throw new IllegalArgumentException("지원하지 않는 음식 단위입니다: " + value);
        };
    }
}
