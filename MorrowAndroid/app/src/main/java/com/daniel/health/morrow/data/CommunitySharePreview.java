package com.daniel.health.morrow.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import static com.daniel.health.morrow.data.Jsons.*;

/** Public-preview allowlist. Private record IDs, dates, body weight and profile data never enter it. */
public final class CommunitySharePreview {
    private CommunitySharePreview() { }

    public static List<JsonObject> buildAll(String type, List<JsonObject> sources, boolean nutrition, boolean duration) {
        if (sources == null) return Collections.emptyList();
        List<JsonObject> previews = new ArrayList<>();
        int limit = "FOOD".equals(type) ? 1 : 10;
        for (JsonObject source : sources) {
            JsonObject preview = build(type, source, nutrition, duration);
            if (preview != null) previews.add(preview);
            if (previews.size() == limit) break;
        }
        return Collections.unmodifiableList(previews);
    }

    public static JsonObject build(String type, JsonObject source, boolean nutrition, boolean duration) {
        if (source == null || !("FOOD".equals(type) || "EXERCISE".equals(type))) return null;
        JsonObject value = new JsonObject();
        boolean food = "FOOD".equals(type);
        value.addProperty("kind", food ? "MEAL" : "EXERCISE");
        value.addProperty("name", str(source, food ? "foodName" : "exerciseName", str(source, "name")));
        if (food && nutrition) {
            for (String key : new String[]{"amount", "calories", "carbohydrate", "protein", "fat"})
                copyNumber(source, value, key, key);
            String unit = str(source, "amountUnit");
            if ("g".equalsIgnoreCase(unit) || "ml".equalsIgnoreCase(unit)) value.addProperty("unit", unit.toLowerCase(java.util.Locale.ROOT));
            value.addProperty("nutritionSource", num(source, "foodMasterId") > 0 ? "DATABASE" : "USER_INPUT");
        } else if (!food && duration) copyNumber(source, value, "duration", "durationMinutes");
        return value;
    }

    public static String category(String value) {
        switch (value == null ? "" : value) { case "MEAL": return "식사"; case "EXERCISE": return "운동"; case "QUESTION": return "질문"; default: return "전체"; }
    }

    public static String value(JsonObject object, String key, String suffix) {
        if (object == null || !object.has(key) || object.get(key).isJsonNull()) return "미공개";
        try { return object.get(key).getAsBigDecimal().stripTrailingZeros().toPlainString() + suffix; }
        catch (RuntimeException ignored) { return "미공개"; }
    }

    private static void copyNumber(JsonObject from, JsonObject to, String source, String target) {
        JsonElement value = from.get(source);
        if (value == null || value.isJsonNull()) return;
        try { BigDecimal number = value.getAsBigDecimal(); if (number.signum() >= 0) to.addProperty(target, number); }
        catch (RuntimeException ignored) { }
    }
}
