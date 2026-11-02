package com.daniel.health.morrow.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.UUID;

/** A confirmed mutation receipt, not a record/profile snapshot or an authorization grant. */
public final class RecordSaveEvent {
    public static final String RESULT_EXTRA = "morrow.recordSaveEvent";
    public final String eventId, recordType, operation;
    public final LocalDate recordDate;
    public final JsonObject recordFeedback;

    private RecordSaveEvent(String eventId, String recordType, String operation,
                            LocalDate recordDate, JsonObject feedback) {
        if (!UUID.fromString(eventId).toString().equals(eventId)
                || !Arrays.asList("FOOD", "EXERCISE", "WEIGHT").contains(recordType)
                || !Arrays.asList("CREATED", "UPDATED").contains(operation) || recordDate == null)
            throw new IllegalArgumentException("Invalid save receipt");
        this.eventId = eventId; this.recordType = recordType; this.operation = operation;
        this.recordDate = recordDate;
        this.recordFeedback = copyFeedback(feedback);
    }

    /** Call only after the existing save-response validation succeeds, and retain the result. */
    public static RecordSaveEvent confirmed(String type, String operation, LocalDate date, JsonObject feedback) {
        return new RecordSaveEvent(UUID.randomUUID().toString(), type, operation, date, feedback);
    }

    public String toJson() {
        JsonObject value = new JsonObject(); value.addProperty("version", 1);
        value.addProperty("eventId", eventId); value.addProperty("recordType", recordType);
        value.addProperty("operation", operation); value.addProperty("recordDate", recordDate.toString());
        if (recordFeedback != null) value.add("recordFeedback", recordFeedback.deepCopy());
        return value.toString();
    }

    public static RecordSaveEvent fromJson(String encoded) {
        if (encoded == null || encoded.length() > 4096) return null;
        try {
            JsonObject value = JsonParser.parseString(encoded).getAsJsonObject();
            if (!value.has("version") || !value.get("version").getAsJsonPrimitive().isNumber()
                    || value.get("version").getAsBigDecimal().intValueExact() != 1) return null;
            JsonObject feedback = value.has("recordFeedback") && value.get("recordFeedback").isJsonObject()
                    ? value.getAsJsonObject("recordFeedback") : null;
            return new RecordSaveEvent(string(value, "eventId"), string(value, "recordType"),
                    string(value, "operation"), LocalDate.parse(string(value, "recordDate")), feedback);
        } catch (RuntimeException invalid) { return null; }
    }

    private static String string(JsonObject value, String key) {
        JsonElement field = value.get(key);
        if (field == null || !field.isJsonPrimitive() || !field.getAsJsonPrimitive().isString())
            throw new IllegalArgumentException("Invalid save receipt");
        return field.getAsString();
    }

    private static JsonObject copyFeedback(JsonObject feedback) {
        if (feedback == null || feedback.toString().length() > 2048) return null;
        JsonObject copy = new JsonObject();
        // Never put food names, amounts, profile data, tokens or arbitrary server fields in Intent extras.
        for (String field : new String[]{"eventKey", "kind", "recordDate", "today", "currentStreak", "firstEver"})
            if (feedback.has(field) && feedback.get(field).isJsonPrimitive()) copy.add(field, feedback.get(field).deepCopy());
        return copy;
    }
}
