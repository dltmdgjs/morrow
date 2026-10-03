package com.daniel.health.morrow.data;

import com.google.gson.*;
import java.util.Locale;

/** Defensive display conversion only; input and transport validation live elsewhere. */
public final class Jsons {
    private Jsons() {}
    public static JsonObject object(JsonObject value, String key) {
        return value != null && value.has(key) && value.get(key).isJsonObject() ? value.getAsJsonObject(key) : null;
    }
    public static JsonArray array(JsonObject value, String key) {
        return value != null && value.has(key) && value.get(key).isJsonArray() ? value.getAsJsonArray(key) : new JsonArray();
    }
    public static String str(JsonObject value, String key) { return str(value, key, ""); }
    public static String str(JsonObject value, String key, String fallback) {
        return value != null && value.has(key) && value.get(key).isJsonPrimitive() ? value.get(key).getAsString() : fallback;
    }
    public static double num(JsonObject value, String key) {
        try { return value != null && value.has(key) && !value.get(key).isJsonNull() ? value.get(key).getAsDouble() : 0; }
        catch (RuntimeException e) { return 0; }
    }
    public static long id(JsonObject value) { return (long) num(value, "id"); }
    public static boolean bool(JsonObject value, String key) { return "true".equals(str(value, key)); }
    public static String decimal(double value) { return String.format(Locale.KOREA, "%.1f", value); }
    public static String integer(double value) { return String.format(Locale.KOREA, "%,.0f", value); }
}
