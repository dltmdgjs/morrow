package com.daniel.health.morrow.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.text.Normalizer;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** Exact public exercise/catalog matching only; never guesses a similar movement or hidden time. */
public final class CommunityExercisePlanSelection {
    private CommunityExercisePlanSelection() { }

    public static long linkedMasterId(JsonObject record) {
        return exercise(record) ? positiveInteger(record.get("exerciseMasterId")) : 0;
    }

    public static long exactMasterId(String name, JsonArray candidates) {
        String original = validName(name);
        if (original.isEmpty() || candidates == null) return 0;
        String expected = normalize(original);
        if (expected.isEmpty()) return 0;
        Set<Long> matches = new HashSet<>();
        for (JsonElement item : candidates) {
            if (item == null || !item.isJsonObject()) continue;
            JsonObject candidate = item.getAsJsonObject();
            if (!"DURATION".equals(string(candidate.get("inputType")))) continue;
            long id = positiveInteger(candidate.get("id"));
            String candidateName = string(candidate.get("name"));
            if (id > 0 && expected.equals(normalize(candidateName))) matches.add(id);
        }
        return matches.size() == 1 ? matches.iterator().next() : 0;
    }

    public static String initialMinutes(JsonObject record) {
        if (!exercise(record)) return "";
        long minutes = positiveInteger(record.get("durationMinutes"));
        return minutes >= 1 && minutes <= 180 ? Long.toString(minutes) : "";
    }

    public static String lookupName(JsonObject record) {
        return exercise(record) ? validName(string(record.get("name"))) : "";
    }

    private static String validName(String name) {
        if (name == null) return "";
        String trimmed = name.trim();
        if (trimmed.isEmpty() || trimmed.codePointCount(0, trimmed.length()) > 100
                || trimmed.codePoints().allMatch(Character::isWhitespace)) return "";
        return trimmed;
    }
    private static boolean exercise(JsonObject record) {
        return record != null && "EXERCISE".equals(string(record.get("kind")));
    }
    private static String normalize(String name) {
        return Normalizer.normalize(name.trim(), Normalizer.Form.NFC)
                .replaceAll("\\s+", "").toLowerCase(Locale.ROOT);
    }
    private static String string(JsonElement value) {
        return value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()
                ? value.getAsString() : "";
    }
    private static long positiveInteger(JsonElement value) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isNumber()) return 0;
        try { long id = value.getAsBigDecimal().longValueExact(); return id > 0 ? id : 0; }
        catch (RuntimeException malformed) { return 0; }
    }
}
