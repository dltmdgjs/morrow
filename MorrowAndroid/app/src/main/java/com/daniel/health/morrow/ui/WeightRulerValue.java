package com.daniel.health.morrow.ui;

import java.math.BigDecimal;
import java.math.RoundingMode;

/** Decimal arithmetic shared by the ruler without any Android dependencies. */
final class WeightRulerValue {
    static final BigDecimal MIN_ADJUSTABLE = new BigDecimal("0.1");
    static final BigDecimal MAX_ADJUSTABLE = new BigDecimal("9999.9");
    private static final BigDecimal MAX_VALID = new BigDecimal("9999.99");

    private WeightRulerValue() {}

    static BigDecimal requireValid(BigDecimal value) {
        if (value == null || value.signum() <= 0 || value.compareTo(MAX_VALID) > 0
                || value.scale() > 2) {
            throw new IllegalArgumentException("Weight must be positive, at most 9999.99, and have at most two decimal places.");
        }
        return value;
    }

    static BigDecimal adjust(BigDecimal value, int steps) {
        requireValid(value);
        if (steps == 0) return value;
        BigDecimal rounded = value.setScale(1, RoundingMode.HALF_UP);
        return clamp(rounded.add(BigDecimal.valueOf(steps, 1)));
    }

    static BigDecimal snap(double kilograms) {
        if (!Double.isFinite(kilograms)) {
            throw new IllegalArgumentException("Weight must be finite.");
        }
        return clamp(BigDecimal.valueOf(kilograms).setScale(1, RoundingMode.HALF_UP));
    }

    static String display(BigDecimal value) {
        requireValid(value);
        return value.setScale(Math.max(1, value.stripTrailingZeros().scale())).toPlainString();
    }

    private static BigDecimal clamp(BigDecimal value) {
        if (value.compareTo(MIN_ADJUSTABLE) < 0) return MIN_ADJUSTABLE;
        if (value.compareTo(MAX_ADJUSTABLE) > 0) return MAX_ADJUSTABLE;
        return value;
    }
}
