package com.daniel.health.morrow.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeMap;

/** Optional, versioned assistant snapshot. Never extracts nutrition from answer prose. */
public final class ChatPresentation {
    public static final int VERSION = 1;
    private static final Set<String> INSIGHT_FIELDS = Collections.unmodifiableSet(new HashSet<>(java.util.Arrays.asList(
            "headline", "meaning", "evidence", "nextStep", "totalDays", "foodRecordedDays", "exerciseRecordedDays", "detailNotes")));
    public enum Type { NUTRIENT_PROGRESS, ENERGY_TREND, MEAL_OPTIONS, RECORD_ANALYSIS_OPTIONS, WORKOUT_OPTIONS, RECORD_INSIGHT }
    public enum AnalysisPeriod { TODAY, WEEK, MONTH }
    public final List<Block> blocks;
    private ChatPresentation(List<Block> blocks) { this.blocks = Collections.unmodifiableList(blocks); }
    public boolean available() { return !blocks.isEmpty(); }
    public boolean hasRecordInsight() { return blocks.stream().anyMatch(block -> block.type == Type.RECORD_INSIGHT); }

    /** Server-validated, concise analysis. Numbers and caveats remain in optional details. */
    public static final class RecordInsight {
        public final String headline, meaning, nextStep;
        public final List<String> evidence, detailNotes;
        public final int totalDays, foodRecordedDays, exerciseRecordedDays;
        private RecordInsight(String headline, String meaning, List<String> evidence, String nextStep,
                              int totalDays, int foodRecordedDays, int exerciseRecordedDays, List<String> detailNotes) {
            this.headline = headline; this.meaning = meaning; this.evidence = Collections.unmodifiableList(evidence);
            this.nextStep = nextStep; this.totalDays = totalDays; this.foodRecordedDays = foodRecordedDays;
            this.exerciseRecordedDays = exerciseRecordedDays; this.detailNotes = Collections.unmodifiableList(detailNotes);
        }
    }

    /** Optional server-formatted facts. Never infer numeric values from the answer text. */
    public static final class EvidenceCard {
        public final String category, title, value;
        public final List<String> details;
        private EvidenceCard(String category, String title, String value, List<String> details) {
            this.category = category; this.title = title; this.value = value;
            this.details = Collections.unmodifiableList(details);
        }
    }

    public static final class Nutrition {
        public final BigDecimal calories, carbohydrate, protein, fat;
        private Nutrition(JsonObject value) {
            calories = number(value, "calories", false, 10_000_000);
            carbohydrate = number(value, "carbohydrate", false, 10_000_000);
            protein = number(value, "protein", false, 10_000_000);
            fat = number(value, "fat", false, 10_000_000);
        }
        public BigDecimal at(int index) {
            return index == 0 ? calories : index == 1 ? carbohydrate : index == 2 ? protein : fat;
        }
        public boolean hasKnownValue() {
            return calories != null || carbohydrate != null || protein != null || fat != null;
        }
    }

    public static final class Point {
        public final LocalDate date;
        public final BigDecimal consumedCalories, burnedCalories, carbohydrate, protein, fat;
        public final boolean foodRecorded, exerciseRecorded;
        private Point(LocalDate date, JsonObject value) {
            this.date = date;
            foodRecorded = bool(value, "foodRecorded");
            exerciseRecorded = bool(value, "exerciseRecorded");
            // A numerical zero supplied with an absent record flag is still an unrecorded day.
            consumedCalories = foodRecorded ? number(value, "consumedCalories", false, 10_000_000) : null;
            burnedCalories = exerciseRecorded ? number(value, "burnedCalories", false, 10_000_000) : null;
            carbohydrate = foodRecorded ? number(value, "carbohydrate", false, 10_000_000) : null;
            protein = foodRecorded ? number(value, "protein", false, 10_000_000) : null;
            fat = foodRecorded ? number(value, "fat", false, 10_000_000) : null;
        }
        public BigDecimal at(int index) {
            return index == 0 ? consumedCalories : index == 1 ? carbohydrate : index == 2 ? protein : fat;
        }
    }

    public static final class Meal {
        public final long foodMasterId;
        public final LocalDate date;
        public final String name, unit, reason, sourceLabel;
        public final BigDecimal amount;
        public final Nutrition nutrition;
        private Meal(long foodMasterId, LocalDate date, String name, BigDecimal amount, String unit,
                     Nutrition nutrition, String reason, String sourceLabel) {
            this.foodMasterId = foodMasterId; this.date = date; this.name = name; this.amount = amount;
            this.unit = unit; this.nutrition = nutrition; this.reason = reason; this.sourceLabel = sourceLabel;
        }
    }

    /** Explicit server-supplied action. Dates and prompt are retained as the message snapshot. */
    public static final class AnalysisOption {
        public final AnalysisPeriod period;
        public final String label, prompt;
        public final LocalDate startDate, endDate;
        private AnalysisOption(AnalysisPeriod period, String label, LocalDate start, LocalDate end, String prompt) {
            this.period = period; this.label = label; startDate = start; endDate = end; this.prompt = prompt;
        }
    }

    /** Source-backed planned exercise, not a video duration or an already completed record. */
    public static final class Workout {
        public final long exerciseMasterId;
        public final String name, reason;
        public final int durationMinutes;
        private Workout(long id, String name, int duration, String reason) {
            exerciseMasterId = id; this.name = name; durationMinutes = duration; this.reason = reason;
        }
    }

    public static final class Block {
        public final Type type;
        public final String title;
        public final LocalDate startDate, endDate;
        public final Nutrition consumed, targets;
        public final List<Point> points;
        public final List<Meal> meals;
        public final List<AnalysisOption> analysisOptions;
        public final List<Workout> workouts;
        public final RecordInsight insight;
        public final List<EvidenceCard> evidenceCards;
        private Block(Type type, String title, LocalDate start, LocalDate end, Nutrition consumed,
                      Nutrition targets, List<Point> points, List<Meal> meals, List<AnalysisOption> options, List<Workout> workouts,
                      RecordInsight insight, List<EvidenceCard> evidenceCards) {
            this.type = type; this.title = title; startDate = start; endDate = end;
            this.consumed = consumed; this.targets = targets;
            this.points = Collections.unmodifiableList(points); this.meals = Collections.unmodifiableList(meals);
            analysisOptions = Collections.unmodifiableList(options);
            this.workouts = Collections.unmodifiableList(workouts);
            this.insight = insight;
            this.evidenceCards = Collections.unmodifiableList(evidenceCards);
        }
    }

    /** Malformed or future payloads cannot prevent the original text from being shown. */
    public static ChatPresentation parse(JsonObject value) {
        List<Block> blocks = new ArrayList<>();
        if (value == null || integer(value, "version") != VERSION) return new ChatPresentation(blocks);
        JsonArray array = array(value, "blocks");
        if (array == null || array.size() > 3) return new ChatPresentation(blocks);
        for (JsonElement element : array) {
            if (!element.isJsonObject()) continue;
            try {
                Block block = block(element.getAsJsonObject());
                if (block != null) {
                    if (block.type == Type.RECORD_INSIGHT && blocks.stream().anyMatch(old -> old.type == Type.RECORD_INSIGHT))
                        return new ChatPresentation(new ArrayList<>());
                    blocks.add(block);
                }
            } catch (IllegalArgumentException ignored) { /* Keep existing answer text. */ }
        }
        return new ChatPresentation(blocks);
    }

    private static Block block(JsonObject value) {
        String typeText = text(value, "type", 40);
        if (typeText.isEmpty()) return null;
        Type type = Type.valueOf(typeText);
        LocalDate start = date(value, "startDate"), end = date(value, "endDate");
        if (start == null || end == null || end.isBefore(start) || ChronoUnit.DAYS.between(start, end) > 30) return null;
        Nutrition consumed = new Nutrition(object(value, "consumed"));
        Nutrition targets = new Nutrition(object(value, "targets"));
        String title = text(value, "title", 100);
        List<Point> points = new ArrayList<>(); List<Meal> meals = new ArrayList<>();
        List<AnalysisOption> options = new ArrayList<>();
        List<Workout> workouts = new ArrayList<>();
        RecordInsight insight = null;
        if (type == Type.RECORD_INSIGHT) {
            if (nonNull(value, "consumed") || nonNull(value, "targets")
                    || !emptyOptionalArray(value, "points") || !emptyOptionalArray(value, "meals")
                    || !emptyOptionalArray(value, "workouts") || !emptyOptionalArray(value, "analysisOptions")) return null;
            insight = insight(object(value, "insight"), (int) ChronoUnit.DAYS.between(start, end) + 1);
            if (insight == null) return null;
        } else if (type == Type.NUTRIENT_PROGRESS) {
            if (!start.equals(end) || !consumed.hasKnownValue()) return null;
        } else if (type == Type.ENERGY_TREND) {
            JsonArray rows = array(value, "points");
            if (rows == null || rows.size() == 0 || rows.size() > 31) return null;
            TreeMap<LocalDate, Point> byDate = new TreeMap<>();
            for (JsonElement row : rows) {
                if (!row.isJsonObject()) return null;
                JsonObject point = row.getAsJsonObject(); LocalDate day = date(point, "date");
                if (day == null || day.isBefore(start) || day.isAfter(end) || byDate.containsKey(day)) return null;
                byDate.put(day, new Point(day, point));
            }
            // Fill only the date axis, never missing measurements.
            for (LocalDate day = start; !day.isAfter(end); day = day.plusDays(1))
                points.add(byDate.containsKey(day) ? byDate.get(day) : new Point(day, null));
        } else if (type == Type.MEAL_OPTIONS) {
            if (!start.equals(end)) return null;
            JsonArray rows = array(value, "meals");
            if (rows == null || rows.size() == 0 || rows.size() > 3) return null;
            List<Long> seen = new ArrayList<>();
            for (JsonElement row : rows) {
                if (!row.isJsonObject()) continue;
                JsonObject meal = row.getAsJsonObject();
                long id = integer(meal, "foodMasterId");
                String name = text(meal, "name", 160), unit = text(meal, "unit", 4);
                BigDecimal amount = number(meal, "amount", true, 2_000);
                if (id <= 0 || name.isEmpty() || amount == null || amount.stripTrailingZeros().scale() > 2
                        || !("g".equals(unit) || "ml".equals(unit)) || seen.contains(id)) continue;
                seen.add(id);
                meals.add(new Meal(id, start, name, amount, unit, new Nutrition(object(meal, "nutrition")),
                        text(meal, "reason", 400), text(meal, "sourceLabel", 180)));
            }
            if (meals.isEmpty()) return null;
        } else if (type == Type.WORKOUT_OPTIONS) {
            if (!start.equals(end)) return null;
            JsonArray rows = array(value, "workouts");
            if (rows == null || rows.size() < 1 || rows.size() > 5) return null;
            List<Long> seen = new ArrayList<>(); int minutes = 0;
            for (JsonElement row : rows) {
                if (!row.isJsonObject()) return null;
                JsonObject workout = row.getAsJsonObject(); long id = integer(workout, "exerciseMasterId");
                long duration = integer(workout, "durationMinutes"); String name = plain(workout, "name", 160);
                String reason = text(workout, "reason", 400);
                if (id <= 0 || duration < 1 || duration > 180 || name.isEmpty() || seen.contains(id)
                        || reason.codePoints().anyMatch(Character::isISOControl)) return null;
                seen.add(id); minutes += (int) duration;
                workouts.add(new Workout(id, name, (int) duration, reason));
            }
            if (minutes > 240) return null;
        } else {
            JsonArray rows = array(value, "analysisOptions");
            if (rows == null || rows.size() != 3) return null;
            List<AnalysisPeriod> seen = new ArrayList<>();
            LocalDate earliest = end;
            for (JsonElement row : rows) {
                if (!row.isJsonObject()) return null;
                JsonObject option = row.getAsJsonObject();
                AnalysisPeriod period = AnalysisPeriod.valueOf(plain(option, "period", 10));
                LocalDate first = date(option, "startDate"), last = date(option, "endDate");
                String label = plain(option, "label", 100), prompt = plain(option, "prompt", 2000);
                if (seen.contains(period) || first == null || last == null || last.isBefore(first)
                        || ChronoUnit.DAYS.between(first, last) > 30 || label.isEmpty() || prompt.isEmpty()
                        || first.isBefore(start) || !last.equals(end)
                        || !prompt.equals(first + "부터 " + last + "까지 식사와 운동 기록을 분석해줘.")
                        || period == AnalysisPeriod.TODAY && !first.equals(last)
                        || period == AnalysisPeriod.WEEK && (first.getDayOfWeek() != DayOfWeek.MONDAY
                            || ChronoUnit.DAYS.between(first, last) > 6)
                        || period == AnalysisPeriod.MONTH && (first.getDayOfMonth() != 1
                            || first.getMonth() != last.getMonth() || first.getYear() != last.getYear())) return null;
                if (first.isBefore(earliest)) earliest = first;
                seen.add(period); options.add(new AnalysisOption(period, label, first, last, prompt));
            }
            if (!earliest.equals(start)) return null;
        }
        return new Block(type, title, start, end, consumed, targets, points, meals, options, workouts, insight,
                insight == null ? new ArrayList<>() : evidenceCards(value));
    }

    /** A damaged optional enhancement must not hide an otherwise valid saved analysis. */
    private static List<EvidenceCard> evidenceCards(JsonObject block) {
        JsonArray rows = array(block, "evidenceCards");
        List<EvidenceCard> cards = new ArrayList<>();
        if (rows == null || rows.size() > 4) return cards;
        Set<String> seen = new HashSet<>();
        Set<String> fields = new HashSet<>(java.util.Arrays.asList("category", "title", "value", "details"));
        for (JsonElement row : rows) {
            if (!row.isJsonObject()) return new ArrayList<>();
            JsonObject card = row.getAsJsonObject();
            if (!fields.equals(card.keySet())) return new ArrayList<>();
            String category = plain(card, "category", 12), title = plain(card, "title", 24), value = plain(card, "value", 180);
            List<String> details = boundedTexts(card, "details", 0, 3, 100);
            if (!("WEIGHT".equals(category) || "FOOD".equals(category) || "EXERCISE".equals(category) || "RECORD".equals(category))
                    || title.isEmpty() || value.isEmpty() || details == null
                    || !seen.add(category + "\u0000" + title + "\u0000" + value + "\u0000" + details)) return new ArrayList<>();
            cards.add(new EvidenceCard(category, title, value, details));
        }
        return cards;
    }

    private static RecordInsight insight(JsonObject value, int rangeDays) {
        if (value == null || !INSIGHT_FIELDS.equals(value.keySet())) return null;
        String headline = plain(value, "headline", 120), meaning = plain(value, "meaning", 180);
        String next = plain(value, "nextStep", 160);
        long days = integer(value, "totalDays"), food = integer(value, "foodRecordedDays"), exercise = integer(value, "exerciseRecordedDays");
        List<String> evidence = boundedTexts(value, "evidence", 1, 2, 180), details = boundedTexts(value, "detailNotes", 0, 4, 180);
        if (headline.isEmpty() || meaning.isEmpty() || next.isEmpty() || days != rangeDays || days < 1 || days > 31
                || food < 0 || food > days || exercise < 0 || exercise > days || evidence == null || details == null) return null;
        return new RecordInsight(headline, meaning, evidence, next, (int) days, (int) food, (int) exercise, details);
    }
    private static List<String> boundedTexts(JsonObject value, String key, int minimum, int maximum, int length) {
        JsonArray rows = array(value, key);
        if (rows == null || rows.size() < minimum || rows.size() > maximum) return null;
        List<String> texts = new ArrayList<>(); Set<String> seen = new HashSet<>();
        for (JsonElement row : rows) {
            if (!row.isJsonPrimitive() || !row.getAsJsonPrimitive().isString()) return null;
            String text = row.getAsString();
            if (text.trim().isEmpty() || text.length() > length || text.codePoints().anyMatch(Character::isISOControl)
                    || !seen.add(text.trim())) return null;
            texts.add(text);
        }
        return texts;
    }
    private static boolean nonNull(JsonObject value, String key) { return value.has(key) && !value.get(key).isJsonNull(); }
    private static boolean emptyOptionalArray(JsonObject value, String key) {
        return !nonNull(value, key) || value.get(key).isJsonArray() && value.getAsJsonArray(key).size() == 0;
    }

    private static JsonObject object(JsonObject value, String key) {
        JsonElement element = value == null ? null : value.get(key);
        return element != null && element.isJsonObject() ? element.getAsJsonObject() : null;
    }
    private static JsonArray array(JsonObject value, String key) {
        JsonElement element = value == null ? null : value.get(key);
        return element != null && element.isJsonArray() ? element.getAsJsonArray() : null;
    }
    private static String text(JsonObject value, String key, int maximum) {
        JsonElement element = value == null ? null : value.get(key);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) return "";
        String text = element.getAsString().trim(); return text.length() <= maximum ? text : "";
    }
    private static String plain(JsonObject value, String key, int maximum) {
        JsonElement element = value == null ? null : value.get(key);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isString()) return "";
        String raw = element.getAsString();
        if (raw.trim().isEmpty() || raw.length() > maximum || raw.codePoints().anyMatch(Character::isISOControl)) return "";
        // Do not trim or rewrite a server-supplied action when the user selects it.
        return raw;
    }
    private static boolean bool(JsonObject value, String key) {
        JsonElement element = value == null ? null : value.get(key);
        return element != null && element.isJsonPrimitive() && element.getAsJsonPrimitive().isBoolean() && element.getAsBoolean();
    }
    private static long integer(JsonObject value, String key) {
        JsonElement element = value == null ? null : value.get(key);
        if (element == null || !element.isJsonPrimitive() || !element.getAsJsonPrimitive().isNumber()) return -1;
        String raw = element.getAsString(); if (raw.length() > 24) return -1;
        try {
            BigDecimal integer = new BigDecimal(raw);
            return integer.scale() < -18 || integer.scale() > 6 ? -1 : integer.longValueExact();
        } catch (ArithmeticException | NumberFormatException ignored) { return -1; }
    }
    private static BigDecimal number(JsonObject value, String key, boolean positive, int maximum) {
        JsonElement element = value == null ? null : value.get(key);
        if (element == null || !element.isJsonPrimitive()) return null;
        JsonPrimitive primitive = element.getAsJsonPrimitive(); if (!primitive.isNumber()) return null;
        String raw = primitive.getAsString(); if (raw.length() > 48) return null;
        try {
            BigDecimal result = new BigDecimal(raw);
            if (result.scale() < -7 || result.scale() > 6 || result.precision() > 20
                    || result.signum() < (positive ? 1 : 0) || result.compareTo(BigDecimal.valueOf(maximum)) > 0) return null;
            return result;
        } catch (NumberFormatException ignored) { return null; }
    }
    private static LocalDate date(JsonObject value, String key) {
        String raw = text(value, key, 10); if (raw.length() != 10) return null;
        try {
            LocalDate day = LocalDate.parse(raw);
            return day.getYear() < 1900 || day.getYear() > 2200 ? null : day;
        } catch (IllegalArgumentException | java.time.format.DateTimeParseException ignored) { return null; }
    }
}
