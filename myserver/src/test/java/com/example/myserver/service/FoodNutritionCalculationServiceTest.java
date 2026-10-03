package com.example.myserver.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.example.myserver.domain.food.FoodMaster;
import com.example.myserver.domain.food.FoodUnit;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class FoodNutritionCalculationServiceTest {
    private final FoodNutritionCalculationService service = new FoodNutritionCalculationService();

    @Test
    void calculatesOneHundredToOneHundredFiftyWithoutRoundingTheRatioFirst() {
        var result = service.calculate(master("165", "0", "31", "3.6"), new BigDecimal("150"));

        assertThat(result.calories()).isEqualByComparingTo("247.50");
        assertThat(result.carbohydrate()).isEqualByComparingTo("0.00");
        assertThat(result.protein()).isEqualByComparingTo("46.50");
        assertThat(result.fat()).isEqualByComparingTo("5.40");
        assertThat(service.persistedCalories(result.calories())).isEqualTo(248);
    }

    @Test
    void rejectsNonPositiveAmount() {
        assertThatThrownBy(() -> service.calculate(master("165", "0", "31", "3.6"), BigDecimal.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void rejectsIncompleteNutritionInsteadOfTreatingMissingAsZero() {
        assertThatThrownBy(() -> service.calculate(master("165", null, "31", "3.6"), BigDecimal.ONE))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static FoodMaster master(String calories, String carbohydrate, String protein, String fat) {
        return new FoodMaster(
                "test", 1, "닭가슴살", "닭가슴살", new BigDecimal("100"), FoodUnit.G,
                new BigDecimal("100"), decimal(calories), decimal(carbohydrate), decimal(protein),
                decimal(fat), null, null, null);
    }

    private static BigDecimal decimal(String value) {
        return value == null ? null : new BigDecimal(value);
    }
}
