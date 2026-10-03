package com.example.myserver.service;

import com.example.myserver.domain.member.ActivityLevel;
import com.example.myserver.domain.member.Gender;
import com.example.myserver.dto.member.GoalPreviewRequest;
import com.example.myserver.dto.member.GoalPreviewResponse;
import com.example.myserver.dto.member.GoalPreviewResponse.Mode;
import com.example.myserver.dto.member.GoalPreviewResponse.PeriodStatus;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;

/** Deterministic planning estimates, not a clinical prescription or a validated weight forecast. */
@Service
public class GoalPlanningService {
    private static final BigDecimal MAINTAIN_THRESHOLD = new BigDecimal("0.25");
    private static final int MAX_WEEKS = 104;
    private static final double KCAL_PER_KG = 7700.0;
    private static final List<String> COMMON_NOTES = List.of(
            "Mifflin–St Jeor 식과 활동계수로 계산한 계획용 추정값이며 개인별 필요량이나 안전을 보장하지 않아요.",
            "탄수화물·단백질·지방은 열량의 50%·20%·30%를 배분한 계획용 목표예요.",
            "기록과 몸 상태를 살펴 2~4주 뒤 목표를 다시 확인해 주세요.");

    public GoalPreviewResponse calculate(GoalPreviewRequest r) {
        if (r == null || r.gender() == null || r.age() == null || r.height() == null
                || r.currentWeight() == null || r.goalWeight() == null || r.activityLevel() == null
                || r.professionalGuidanceRequired() == null) {
            return ineligible("MISSING_INPUT", "자동 목표 계산에 필요한 정보를 확인해 주세요.");
        }
        if (r.professionalGuidanceRequired()) {
            return ineligible("PROFESSIONAL_GUIDANCE_REQUIRED", "전문가와 식사 목표를 정해야 하는 경우에는 자동 목표를 제공하지 않아요.");
        }
        if (r.age() < 18 || r.age() > 78) {
            return ineligible("AGE_OUT_OF_SCOPE", "자동 목표는 이 제품에서 만 18~78세에 한해 제공해요.");
        }
        if (r.gender() == Gender.OTHER) {
            return ineligible("GENDER_NOT_SUPPORTED", "현재 계산식으로 자동 목표를 정하기 어려워요. 직접 정한 목표를 사용해 주세요.");
        }
        if (!between(r.height(), 100, 250) || !between(r.currentWeight(), 30, 300)
                || !between(r.goalWeight(), 30, 300)) {
            return ineligible("MEASUREMENT_OUT_OF_SCOPE", "입력값이 이 제품의 자동 계산 범위를 벗어나요. 단위와 값을 확인해 주세요.");
        }
        BigDecimal heightSquaredMeters = r.height().multiply(r.height()).movePointLeft(4);
        if (r.currentWeight().compareTo(heightSquaredMeters.multiply(new BigDecimal("18.5"))) < 0
                || r.goalWeight().compareTo(heightSquaredMeters.multiply(new BigDecimal("18.5"))) < 0) {
            return ineligible("BMI_OUT_OF_SCOPE", "현재 또는 목표 체중이 이 제품의 자동 계산 대상 범위를 벗어나요. 전문가와 목표를 확인해 주세요.");
        }
        BigDecimal difference = r.goalWeight().subtract(r.currentWeight());
        Mode mode = difference.abs().compareTo(MAINTAIN_THRESHOLD) < 0 ? Mode.MAINTAIN
                : difference.signum() < 0 ? Mode.LOSE : Mode.GAIN;
        if (mode == Mode.GAIN
                && r.goalWeight().compareTo(heightSquaredMeters.multiply(new BigDecimal("30"))) >= 0) {
            return ineligible("GAIN_TARGET_OUT_OF_SCOPE", "목표 체중이 이 제품의 자동 증량 계획 범위를 벗어나요. 전문가와 목표를 확인해 주세요.");
        }

        BigDecimal maintenance = maintenance(r, r.currentWeight());
        BigDecimal floor = BigDecimal.valueOf(r.gender() == Gender.FEMALE ? 1200 : 1500);
        if (maintenance.compareTo(floor) < 0) {
            return ineligible("ENERGY_RANGE_UNSUPPORTED", "추정 열량이 이 제품의 자동 제안 범위를 벗어나요. 전문가와 목표를 확인해 주세요.");
        }
        BigDecimal intake = maintenance;
        boolean floorApplied = false;
        if (mode == Mode.LOSE) {
            intake = maintenance.subtract(maintenance.multiply(new BigDecimal("0.15")).min(new BigDecimal("300")));
            floorApplied = intake.compareTo(floor) < 0;
            intake = intake.max(floor);
        } else if (mode == Mode.GAIN) {
            intake = maintenance.add(maintenance.multiply(new BigDecimal("0.10")).min(new BigDecimal("250")));
        }
        // All downstream estimates use this exact final stored calorie value.
        int calories = intake.divide(BigDecimal.TEN, 0, RoundingMode.HALF_UP).intValueExact() * 10;
        if (calories > 5000 || BigDecimal.valueOf(calories).compareTo(floor) < 0
                || (mode == Mode.LOSE && BigDecimal.valueOf(calories).compareTo(maintenance) >= 0)
                || (mode == Mode.GAIN && BigDecimal.valueOf(calories).compareTo(maintenance) <= 0)) {
            return ineligible("ENERGY_RANGE_UNSUPPORTED", "추정 열량이 이 제품의 자동 제안 범위를 벗어나요. 전문가와 목표를 확인해 주세요.");
        }
        List<String> notes = new ArrayList<>(COMMON_NOTES);
        if (floorApplied) notes.add("감량 열량에는 제품의 자동 제안 하한(여성 1,200 / 남성 1,500 kcal)을 적용했어요. 개인별 안전 기준은 아니에요.");
        Integer minWeeks = null;
        Integer maxWeeks = null;
        PeriodStatus periodStatus = PeriodStatus.MAINTAIN;
        String reasonCode = "OK";
        String message = "입력한 정보로 일일 계획 목표를 계산했어요.";
        if (mode != Mode.MAINTAIN) {
            notes.add("기간은 1 kg당 7,700 kcal 가정에서 현재 소모량 고정과 매주 체중에 따른 소모량 재계산을 비교한 계획용 범위예요. 실제 기간은 범위를 벗어날 수 있어요.");
            notes.add("대사적응·체성분·수분 변화는 반영하지 않으며 도달 시점이나 신뢰구간을 뜻하지 않아요.");
            double direction = mode == Mode.LOSE ? -1 : 1;
            double dailyChangeEnergy = direction * (calories - maintenance.doubleValue());
            double fastScenarioWeeks = dailyChangeEnergy <= 0 ? Double.POSITIVE_INFINITY
                    : difference.abs().doubleValue() * KCAL_PER_KG / (dailyChangeEnergy * 7);
            double adjustedScenarioWeeks = simulateWeeks(r, calories, direction);
            if (!Double.isFinite(fastScenarioWeeks) || !Double.isFinite(adjustedScenarioWeeks)
                    || fastScenarioWeeks > MAX_WEEKS || adjustedScenarioWeeks > MAX_WEEKS) {
                periodStatus = PeriodStatus.REVIEW_REQUIRED;
                reasonCode = "PERIOD_REVIEW_REQUIRED";
                message = "현재 계획으로는 목표까지의 기간을 계산하기 어려워요. 기록을 쌓은 뒤 목표를 다시 확인해 주세요.";
            } else {
                minWeeks = Math.max(1, (int) Math.ceil(fastScenarioWeeks));
                maxWeeks = Math.max(minWeeks, (int) Math.ceil(adjustedScenarioWeeks));
                periodStatus = PeriodStatus.ESTIMATED;
            }
        }
        return new GoalPreviewResponse(true, reasonCode, message, mode, calories,
                grams(calories, "0.50", 4), grams(calories, "0.20", 4), grams(calories, "0.30", 9),
                maintenance.setScale(0, RoundingMode.HALF_UP).intValueExact(), minWeeks, maxWeeks,
                periodStatus, List.copyOf(notes));
    }

    private static double simulateWeeks(GoalPreviewRequest r, int calories, double direction) {
        double simulatedWeight = r.currentWeight().doubleValue();
        double target = r.goalWeight().doubleValue();
        for (int week = 0; week < MAX_WEEKS; week++) {
            double remaining = direction * (target - simulatedWeight);
            if (remaining <= 0) return week;
            double dailyChangeEnergy = direction * (calories - maintenance(r, BigDecimal.valueOf(simulatedWeight)).doubleValue());
            if (dailyChangeEnergy <= 0 || !Double.isFinite(dailyChangeEnergy)) return Double.POSITIVE_INFINITY;
            double weeklyChange = dailyChangeEnergy * 7 / KCAL_PER_KG;
            if (weeklyChange >= remaining) return week + remaining / weeklyChange;
            double next = simulatedWeight + direction * weeklyChange;
            if (next == simulatedWeight) return Double.POSITIVE_INFINITY;
            simulatedWeight = next; // Never round intermediate weight: avoid artificial plateaus.
        }
        return Double.POSITIVE_INFINITY;
    }

    private static BigDecimal maintenance(GoalPreviewRequest r, BigDecimal weight) {
        BigDecimal resting = weight.multiply(BigDecimal.TEN)
                .add(r.height().multiply(new BigDecimal("6.25")))
                .subtract(BigDecimal.valueOf(r.age()).multiply(new BigDecimal("5")))
                .add(BigDecimal.valueOf(r.gender() == Gender.MALE ? 5 : -161));
        return resting.multiply(activityFactor(r.activityLevel()));
    }

    private static BigDecimal activityFactor(ActivityLevel level) {
        return switch (level) {
            case SEDENTARY -> new BigDecimal("1.2");
            case LIGHT -> new BigDecimal("1.375");
            case MODERATE -> new BigDecimal("1.55");
            case ACTIVE -> new BigDecimal("1.725");
            case VERY_ACTIVE -> new BigDecimal("1.9");
        };
    }

    private static BigDecimal grams(int calories, String fraction, int kcalPerGram) {
        return BigDecimal.valueOf(calories).multiply(new BigDecimal(fraction))
                .divide(BigDecimal.valueOf(kcalPerGram), 1, RoundingMode.HALF_UP);
    }

    private static boolean between(BigDecimal value, int min, int max) {
        return value.compareTo(BigDecimal.valueOf(min)) >= 0 && value.compareTo(BigDecimal.valueOf(max)) <= 0;
    }

    private static GoalPreviewResponse ineligible(String reasonCode, String message) {
        return new GoalPreviewResponse(false, reasonCode, message, null, null, null, null, null,
                null, null, null, PeriodStatus.NOT_ELIGIBLE, List.of(
                "자동 계산의 대상 범위는 제품 기준이며 진단이나 개인별 안전 판단이 아니에요.",
                "직접 정한 목표나 전문가와 확인한 목표를 사용할 수 있어요."));
    }
}
