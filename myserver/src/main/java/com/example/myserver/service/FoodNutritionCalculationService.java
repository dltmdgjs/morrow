package com.example.myserver.service;

import com.example.myserver.domain.food.FoodMaster;
import com.example.myserver.dto.food.FoodNutritionPreview;
import java.math.BigDecimal;
import java.math.RoundingMode;
import org.springframework.stereotype.Service;

@Service
public class FoodNutritionCalculationService {
    private static final int SCALE = 2;

    public FoodNutritionPreview calculate(FoodMaster master, BigDecimal amount) {
        if (master == null || !master.isNutritionComplete()) {
            throw new IllegalArgumentException("완전한 영양 정보가 있는 음식을 선택해야 합니다.");
        }
        if (amount == null || amount.signum() <= 0) {
            throw new IllegalArgumentException("섭취량은 0보다 커야 합니다.");
        }
        if (master.getBaseAmount() == null || master.getBaseAmount().signum() <= 0) {
            throw new IllegalArgumentException("음식의 영양성분 기준량이 올바르지 않습니다.");
        }
        return new FoodNutritionPreview(
                scale(master.getCalories(), amount, master.getBaseAmount()),
                scale(master.getCarbohydrate(), amount, master.getBaseAmount()),
                scale(master.getProtein(), amount, master.getBaseAmount()),
                scale(master.getFat(), amount, master.getBaseAmount()));
    }

    public int persistedCalories(BigDecimal exactCalories) {
        return exactCalories.setScale(0, RoundingMode.HALF_UP).intValueExact();
    }

    private static BigDecimal scale(BigDecimal nutrient, BigDecimal amount, BigDecimal baseAmount) {
        return nutrient.multiply(amount).divide(baseAmount, SCALE, RoundingMode.HALF_UP);
    }
}
