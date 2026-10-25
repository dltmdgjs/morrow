package com.daniel.health.morrow.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;

/** Public snapshots only; explicit records always wins over the legacy first-record field. */
public final class CommunityRecords {
    private CommunityRecords() { }

    public static List<JsonObject> list(JsonObject post) {
        if (post == null) return List.of();
        List<JsonObject> records = new ArrayList<>();
        if (post.has("records")) {
            JsonElement value = post.get("records");
            if (value != null && value.isJsonArray()) {
                for (JsonElement item : value.getAsJsonArray()) {
                    if (records.size() == 10) break;
                    add(records, item);
                }
            }
        } else add(records, post.get("record"));
        return List.copyOf(records);
    }

    private static void add(List<JsonObject> records, JsonElement item) {
        if (item == null || !item.isJsonObject()) return;
        JsonObject record = item.getAsJsonObject();
        JsonElement kind = record.get("kind"), name = record.get("name");
        if (kind == null || !kind.isJsonPrimitive() || !kind.getAsJsonPrimitive().isString()
                || name == null || !name.isJsonPrimitive() || !name.getAsJsonPrimitive().isString()
                || name.getAsString().trim().isEmpty()) return;
        if (!"MEAL".equals(kind.getAsString()) && !"EXERCISE".equals(kind.getAsString())) return;
        records.add(record.deepCopy());
    }
}
