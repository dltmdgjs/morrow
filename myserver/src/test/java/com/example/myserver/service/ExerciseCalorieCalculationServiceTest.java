package com.example.myserver.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class ExerciseCalorieCalculationServiceTest {
    private final ExerciseCalorieCalculationService calculator =
            new ExerciseCalorieCalculationService();

    @Test
    void calculatesStandardMetFormulaWithoutIntermediateRounding() {
        assertThat(calculator.calculate(new BigDecimal("8.5"), new BigDecimal("70"), 30))
                .isEqualTo(312);
        assertThat(calculator.calculate(new BigDecimal("8.5"), new BigDecimal("77.5"), 30))
                .isEqualTo(346);
    }

    @Test
    void caloriesIncreaseWithDurationAndBodyWeight() {
        int base = calculator.calculate(new BigDecimal("6.5"), new BigDecimal("60"), 30);

        assertThat(calculator.calculate(new BigDecimal("6.5"), new BigDecimal("60"), 60))
                .isGreaterThan(base);
        assertThat(calculator.calculate(new BigDecimal("6.5"), new BigDecimal("80"), 30))
                .isGreaterThan(base);
    }

    @Test
    void roundsFinalCaloriesHalfUpToExistingIntegerContract() {
        assertThat(calculator.calculate(new BigDecimal("2.0"), new BigDecimal("100"), 1))
                .isEqualTo(4);
    }

    @Test
    void rejectsInvalidMetWeightAndDuration() {
        assertThatThrownBy(() -> calculator.calculate(BigDecimal.ZERO, new BigDecimal("70"), 30))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> calculator.calculate(new BigDecimal("3.5"), BigDecimal.ZERO, 30))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> calculator.calculate(new BigDecimal("3.5"), new BigDecimal("70"), 0))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> calculator.calculate(new BigDecimal("3.5"), new BigDecimal("70"), -1))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> calculator.calculate(new BigDecimal("3.5"), new BigDecimal("70"), 1441))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
