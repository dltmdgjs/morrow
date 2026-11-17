package com.example.myserver.dto.chat;

import com.fasterxml.jackson.annotation.JsonIgnore;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Set;

/** Versioned, server-grounded visual snapshot stored with an assistant message. */
public record ChatPresentationResponse(int version, List<Block> blocks) {
    private static final Set<String> TYPES = Set.of("NUTRIENT_PROGRESS", "ENERGY_TREND", "MEAL_OPTIONS", "RECORD_ANALYSIS_OPTIONS", "WORKOUT_OPTIONS", "RECORD_INSIGHT");

    public ChatPresentationResponse {
        blocks = blocks == null ? List.of() : List.copyOf(blocks);
    }

    public record Block(String type, String title, String startDate, String endDate,
            Nutrition consumed, Nutrition targets, List<EnergyPoint> points, List<MealOption> meals,
            List<AnalysisOption> analysisOptions, List<WorkoutOption> workouts, RecordInsight insight,
            List<EvidenceCard> evidenceCards) {
        public Block(String type, String title, String startDate, String endDate,
                Nutrition consumed, Nutrition targets, List<EnergyPoint> points, List<MealOption> meals,
                List<AnalysisOption> analysisOptions, List<WorkoutOption> workouts, RecordInsight insight) {
            this(type, title, startDate, endDate, consumed, targets, points, meals, analysisOptions, workouts, insight, List.of());
        }
        public Block(String type, String title, String startDate, String endDate,
                Nutrition consumed, Nutrition targets, List<EnergyPoint> points, List<MealOption> meals,
                List<AnalysisOption> analysisOptions, List<WorkoutOption> workouts) {
            this(type, title, startDate, endDate, consumed, targets, points, meals, analysisOptions, workouts, null);
        }
        public Block(String type, String title, String startDate, String endDate,
                Nutrition consumed, Nutrition targets, List<EnergyPoint> points, List<MealOption> meals,
                List<AnalysisOption> analysisOptions) {
            this(type, title, startDate, endDate, consumed, targets, points, meals, analysisOptions, List.of());
        }
        public Block(String type, String title, String startDate, String endDate,
                Nutrition consumed, Nutrition targets, List<EnergyPoint> points, List<MealOption> meals) {
            this(type, title, startDate, endDate, consumed, targets, points, meals, List.of(), List.of());
        }
        public Block {
            points = points == null ? List.of() : List.copyOf(points);
            meals = meals == null ? List.of() : List.copyOf(meals);
            analysisOptions = analysisOptions == null ? List.of() : List.copyOf(analysisOptions);
            workouts = workouts == null ? List.of() : List.copyOf(workouts);
            evidenceCards = evidenceCards == null ? List.of() : List.copyOf(evidenceCards);
        }
    }

    public record AnalysisOption(String period, String label, String startDate, String endDate, String prompt) {}

    /** Selected evidence is supplied by the server, never model-authored arithmetic. */
    public record RecordInsight(String headline, String meaning, List<String> evidence, String nextStep,
            int totalDays, int foodRecordedDays, int exerciseRecordedDays, List<String> detailNotes) {
        public RecordInsight {
            evidence = evidence == null ? List.of() : List.copyOf(evidence);
            detailNotes = detailNotes == null ? List.of() : List.copyOf(detailNotes);
        }
    }

    /** Optional layout-only facts. The original evidence and legacy insight shape remain intact. */
    public record EvidenceCard(String category, String title, String value, List<String> details) {
        public EvidenceCard {
            details = details == null ? List.of() : List.copyOf(details);
        }
    }

    /** null is unknown or not recorded, never a fabricated zero. Units are kcal and g. */
    public record Nutrition(Double calories, Double carbohydrate, Double protein, Double fat) {}

    public record EnergyPoint(String date, Double consumedCalories, Double burnedCalories,
            Double carbohydrate, Double protein, Double fat,
            boolean foodRecorded, boolean exerciseRecorded) {}

    public record MealOption(Long foodMasterId, String name, Double amount, String unit,
            Nutrition nutrition, String reason, String sourceLabel) {}

    /** A proposed duration, never a completed activity or model-generated calorie amount. */
    public record WorkoutOption(Long exerciseMasterId, String name, Integer durationMinutes, String reason) {}

    /** Reject invalid/unsupported snapshots rather than breaking the existing text response. */
    @JsonIgnore
    public boolean isValid() {
        if (version != 1 || blocks.isEmpty() || blocks.size() > 3) return false;
        boolean hasInsight = false;
        for (Block block : blocks) {
            if (block == null || block.type() == null || !TYPES.contains(block.type()) || !text(block.title(), 100)) return false;
            LocalDate start = date(block.startDate()), end = date(block.endDate());
            if (start == null || end == null || end.isBefore(start) || ChronoUnit.DAYS.between(start, end) >= 31) return false;
            if (!nutrition(block.consumed()) || !nutrition(block.targets())) return false;
            if ("RECORD_INSIGHT".equals(block.type())) {
                if (hasInsight) return false;
                hasInsight = true;
                RecordInsight insight = block.insight();
                int days = (int) ChronoUnit.DAYS.between(start, end) + 1;
                if (insight == null || !text(insight.headline(), 120) || !text(insight.meaning(), 180)
                        || !text(insight.nextStep(), 160) || insight.totalDays() != days
                        || insight.foodRecordedDays() < 0 || insight.foodRecordedDays() > days
                        || insight.exerciseRecordedDays() < 0 || insight.exerciseRecordedDays() > days
                        || insight.evidence().isEmpty() || insight.evidence().size() > 2
                        || insight.evidence().stream().anyMatch(value -> !text(value, 180))
                        || new java.util.HashSet<>(insight.evidence()).size() != insight.evidence().size()
                        || insight.detailNotes().size() > 4
                        || new java.util.HashSet<>(insight.detailNotes()).size() != insight.detailNotes().size()
                        || insight.detailNotes().stream().anyMatch(value -> !text(value, 180))
                        || block.consumed() != null || block.targets() != null
                        || !block.points().isEmpty() || !block.meals().isEmpty()
                        || !block.workouts().isEmpty() || !block.analysisOptions().isEmpty()) return false;
            } else if (block.insight() != null || !block.evidenceCards().isEmpty()) return false;
            if (block.evidenceCards().size() > 4
                    || new java.util.HashSet<>(block.evidenceCards()).size() != block.evidenceCards().size()) return false;
            for (EvidenceCard card : block.evidenceCards()) {
                if (card == null || card.category() == null || !Set.of("WEIGHT", "FOOD", "EXERCISE", "RECORD").contains(card.category())
                        || !text(card.title(), 24) || !text(card.value(), 180) || card.details().size() > 3
                        || new java.util.HashSet<>(card.details()).size() != card.details().size()
                        || card.details().stream().anyMatch(value -> !text(value, 100))) return false;
            }
            if (block.points().size() > 31 || block.meals().size() > 3) return false;
            LocalDate previous = null;
            for (EnergyPoint point : block.points()) {
                if (point == null) return false;
                LocalDate day = date(point.date());
                if (day == null || day.isBefore(start) || day.isAfter(end)
                        || (previous != null && !day.isAfter(previous))) return false;
                if (!value(point.consumedCalories()) || !value(point.burnedCalories())
                        || !value(point.carbohydrate()) || !value(point.protein()) || !value(point.fat())) return false;
                if (!point.foodRecorded() && (point.consumedCalories() != null
                        || point.carbohydrate() != null || point.protein() != null || point.fat() != null)) return false;
                if (!point.exerciseRecorded() && point.burnedCalories() != null) return false;
                previous = day;
            }
            for (MealOption meal : block.meals()) {
                if (meal == null || meal.foodMasterId() == null || meal.foodMasterId() <= 0
                        || !text(meal.name(), 150) || meal.amount() == null || !value(meal.amount())
                        || meal.amount() <= 0 || meal.amount() > 2_000
                        || java.math.BigDecimal.valueOf(meal.amount()).stripTrailingZeros().scale() > 2
                        || !("g".equals(meal.unit()) || "ml".equals(meal.unit()))
                        || !nutrition(meal.nutrition()) || !text(meal.reason(), 200)
                        || !text(meal.sourceLabel(), 100)) return false;
            }
            if ("NUTRIENT_PROGRESS".equals(block.type()) && block.consumed() == null) return false;
            if ("ENERGY_TREND".equals(block.type()) && block.points().isEmpty()) return false;
            if ("MEAL_OPTIONS".equals(block.type()) && block.meals().isEmpty()) return false;
            if (!"ENERGY_TREND".equals(block.type()) && !block.points().isEmpty()) return false;
            if (!"MEAL_OPTIONS".equals(block.type()) && !block.meals().isEmpty()) return false;
            if (!"RECORD_ANALYSIS_OPTIONS".equals(block.type()) && !block.analysisOptions().isEmpty()) return false;
            if (!"WORKOUT_OPTIONS".equals(block.type()) && !block.workouts().isEmpty()) return false;
            if ("WORKOUT_OPTIONS".equals(block.type())) {
                if (!start.equals(end) || block.consumed() != null || block.targets() != null
                        || block.workouts().isEmpty() || block.workouts().size() > 5) return false;
                Set<Long> ids = new java.util.HashSet<>();
                int minutes = 0;
                for (WorkoutOption workout : block.workouts()) {
                    if (workout == null || workout.exerciseMasterId() == null || workout.exerciseMasterId() <= 0
                            || !ids.add(workout.exerciseMasterId()) || !text(workout.name(), 100)
                            || workout.durationMinutes() == null || workout.durationMinutes() < 1
                            || workout.durationMinutes() > 180 || !text(workout.reason(), 200)) return false;
                    minutes += workout.durationMinutes();
                }
                if (minutes > 240) return false;
            }
            if ("RECORD_ANALYSIS_OPTIONS".equals(block.type())) {
                if (block.analysisOptions().size() != 3 || block.consumed() != null || block.targets() != null) return false;
                Set<String> periods = new java.util.HashSet<>();
                for (AnalysisOption option : block.analysisOptions()) {
                    if (option == null || option.period() == null || !Set.of("TODAY", "WEEK", "MONTH").contains(option.period())
                            || !periods.add(option.period()) || !text(option.label(), 60) || !text(option.prompt(), 2_000)) return false;
                    LocalDate optionStart = date(option.startDate()), optionEnd = date(option.endDate());
                    if (optionStart == null || optionEnd == null || optionEnd.isBefore(optionStart)
                            || optionStart.isBefore(start) || !optionEnd.equals(end)
                            || ChronoUnit.DAYS.between(optionStart, optionEnd) >= 31
                            || !option.prompt().equals(optionStart + "부터 " + optionEnd + "까지 식사와 운동 기록을 분석해줘.")) return false;
                    if (option.period().equals("TODAY") && !optionStart.equals(optionEnd)) return false;
                    if (option.period().equals("WEEK") && (optionStart.getDayOfWeek() != java.time.DayOfWeek.MONDAY
                            || ChronoUnit.DAYS.between(optionStart, optionEnd) >= 7)) return false;
                    if (option.period().equals("MONTH") && !optionStart.equals(optionEnd.withDayOfMonth(1))) return false;
                }
                if (block.analysisOptions().stream().map(option -> date(option.startDate())).min(LocalDate::compareTo).orElseThrow().compareTo(start) != 0) return false;
            }
        }
        return true;
    }

    private static boolean nutrition(Nutrition nutrition) {
        return nutrition == null || value(nutrition.calories()) && value(nutrition.carbohydrate())
                && value(nutrition.protein()) && value(nutrition.fat());
    }

    private static boolean value(Double value) {
        return value == null || Double.isFinite(value) && value >= 0 && value <= 10_000_000;
    }

    private static boolean text(String text, int maximum) {
        return text != null && !text.isBlank() && text.length() <= maximum
                && text.codePoints().noneMatch(Character::isISOControl);
    }

    private static LocalDate date(String value) {
        if (value == null || value.length() != 10) return null;
        try { return LocalDate.parse(value); }
        catch (DateTimeParseException invalid) { return null; }
    }
}
