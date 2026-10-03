package com.example.myserver.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import org.springframework.stereotype.Service;

@Service
public class ExerciseCalorieCalculationService {
    private static final BigDecimal MET_FACTOR = new BigDecimal("3.5");
    private static final BigDecimal MINUTES_DIVISOR = new BigDecimal("200");
    private static final int MAX_DURATION_MINUTES = 1440;

    public int calculate(BigDecimal met, BigDecimal bodyWeightKg, Integer durationMinutes) {
        if (met == null || met.signum() <= 0) {
            throw new IllegalArgumentException("운동의 MET 값이 올바르지 않습니다.");
        }
        if (bodyWeightKg == null || bodyWeightKg.signum() <= 0) {
            throw new IllegalArgumentException("계산에 사용할 체중이 올바르지 않습니다.");
        }
        if (durationMinutes == null || durationMinutes < 1 || durationMinutes > MAX_DURATION_MINUTES) {
            throw new IllegalArgumentException("운동시간은 1분 이상 1440분 이하여야 합니다.");
        }

        BigDecimal exactCalories = met
                .multiply(MET_FACTOR)
                .multiply(bodyWeightKg)
                .multiply(BigDecimal.valueOf(durationMinutes))
                .divide(MINUTES_DIVISOR);
        return exactCalories.setScale(0, RoundingMode.HALF_UP).intValueExact();
    }
}
