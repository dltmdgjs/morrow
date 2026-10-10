package com.daniel.health.morrow.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Server-confirmed checklist. Planning is not an exercise record; only completion creates one. */
public final class WorkoutPlans {
    public final LocalDate date;
    public final List<Plan> plans;
    public final int totalCount, completedCount;

    private WorkoutPlans(LocalDate date, List<Plan> plans) {
        this.date = date; this.plans = Collections.unmodifiableList(plans);
        int total = 0, completed = 0;
        for (Plan plan : plans) { total += plan.totalCount; completed += plan.completedCount; }
        totalCount = total; completedCount = completed;
    }

    public Plan plan(long id) { for (Plan plan : plans) if (plan.id == id) return plan; return null; }
    public Plan source(long messageId) { for (Plan plan : plans) if (plan.sourceMessageId == messageId) return plan; return null; }

    public static final class Plan {
        public final long id, sourceMessageId;
        public final LocalDate date;
        public final String title;
        public final List<Item> items;
        public final int totalCount, completedCount, totalMinutes;
        private Plan(long id, long source, LocalDate date, String title, List<Item> items, int completed, int minutes) {
            this.id = id; sourceMessageId = source; this.date = date; this.title = title;
            this.items = Collections.unmodifiableList(items); totalCount = items.size();
            completedCount = completed; totalMinutes = minutes;
        }
        public Item item(long id) { for (Item item : items) if (item.id == id) return item; return null; }
    }

    public static final class Item {
        public final long id, exerciseMasterId;
        public final String name, reason, completedAt;
        public final int durationMinutes;
        public final boolean completed;
        public final Long exerciseRecordId;
        public final Integer caloriesBurned;
        private Item(long id, long masterId, String name, int duration, String reason, boolean completed,
                     Long recordId, Integer calories, String completedAt) {
            this.id = id; exerciseMasterId = masterId; this.name = name; durationMinutes = duration;
            this.reason = reason; this.completed = completed; exerciseRecordId = recordId;
            caloriesBurned = calories; this.completedAt = completedAt;
        }
    }

    /** Reject partial/malformed mutation results instead of silently marking an item completed. */
    public static WorkoutPlans parse(JsonObject value) {
        if (value == null) throw invalid();
        LocalDate date = day(value, "date"); JsonArray rows = rows(value, "plans");
        if (rows.size() > 100) throw invalid();
        List<Plan> plans = new ArrayList<>(); Set<Long> ids = new HashSet<>(), sources = new HashSet<>(), itemIds = new HashSet<>();
        for (JsonElement row : rows) {
            JsonObject plan = object(row); long id = positive(plan, "id"), source = positive(plan, "sourceMessageId");
            if (!ids.add(id) || !sources.add(source) || !date.equals(day(plan, "date"))) throw invalid();
            String title = text(plan, "title", 160, true); JsonArray entries = rows(plan, "items");
            if (entries.size() < 1 || entries.size() > 5) throw invalid();
            List<Item> items = new ArrayList<>(); Set<Long> masters = new HashSet<>(); int count = 0, minutes = 0;
            for (JsonElement entry : entries) {
                JsonObject item = object(entry); long itemId = positive(item, "id"), master = positive(item, "exerciseMasterId");
                int duration = bounded(item, "durationMinutes", 1, 180);
                if (!itemIds.add(itemId) || !masters.add(master)) throw invalid();
                boolean completed = flag(item, "completed"); Long record = optionalInteger(item, "exerciseRecordId", 1, Long.MAX_VALUE);
                Long calories = optionalInteger(item, "caloriesBurned", 0, 1_000_000);
                String at = text(item, "completedAt", 80, false);
                if (!completed && (record != null || calories != null || !at.isEmpty())) throw invalid();
                if (completed) {
                    if (record == null || calories == null || at.isEmpty()) throw invalid();
                    try { Instant.parse(at); } catch (RuntimeException invalidTime) { throw invalid(); }
                    count++;
                }
                minutes += duration;
                items.add(new Item(itemId, master, text(item, "name", 160, true), duration,
                        text(item, "reason", 400, false), completed, record,
                        calories == null ? null : calories.intValue(), at));
            }
            if (minutes > 240 || bounded(plan, "totalCount", 1, 5) != items.size()
                    || bounded(plan, "completedCount", 0, 5) != count
                    || bounded(plan, "totalMinutes", 1, 240) != minutes) throw invalid();
            plans.add(new Plan(id, source, date, title, items, count, minutes));
        }
        return new WorkoutPlans(date, plans);
    }
    private static JsonObject object(JsonElement value) { if (value == null || !value.isJsonObject()) throw invalid(); return value.getAsJsonObject(); }
    private static JsonArray rows(JsonObject value, String key) { JsonElement raw = value.get(key); if (raw == null || !raw.isJsonArray()) throw invalid(); return raw.getAsJsonArray(); }
    private static boolean flag(JsonObject value, String key) { JsonElement raw = value.get(key); if (raw == null || !raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isBoolean()) throw invalid(); return raw.getAsBoolean(); }
    private static long positive(JsonObject value, String key) { Long result = optionalInteger(value, key, 1, Long.MAX_VALUE); if (result == null) throw invalid(); return result; }
    private static int bounded(JsonObject value, String key, int min, int max) { Long result = optionalInteger(value, key, min, max); if (result == null) throw invalid(); return result.intValue(); }
    private static Long optionalInteger(JsonObject value, String key, long min, long max) {
        JsonElement raw = value.get(key); if (raw == null || raw.isJsonNull()) return null;
        if (!raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isNumber() || raw.getAsString().length() > 24) throw invalid();
        try { long result = new BigDecimal(raw.getAsString()).longValueExact(); if (result < min || result > max) throw invalid(); return result; }
        catch (ArithmeticException | NumberFormatException failure) { throw invalid(); }
    }
    private static String text(JsonObject value, String key, int maximum, boolean required) {
        JsonElement raw = value.get(key); if (raw == null || raw.isJsonNull()) { if (required) throw invalid(); return ""; }
        if (!raw.isJsonPrimitive() || !raw.getAsJsonPrimitive().isString()) throw invalid();
        String result = raw.getAsString().trim(); if (result.length() > maximum || required && result.isEmpty()
                || result.codePoints().anyMatch(Character::isISOControl)) throw invalid(); return result;
    }
    private static LocalDate day(JsonObject value, String key) {
        String raw = text(value, key, 10, true); if (!raw.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}")) throw invalid();
        try { return LocalDate.parse(raw); } catch (RuntimeException failure) { throw invalid(); }
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid workout plan response"); }
}
