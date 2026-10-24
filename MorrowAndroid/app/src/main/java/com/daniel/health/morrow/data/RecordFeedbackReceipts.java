package com.daniel.health.morrow.data;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashSet;

/** Bounded, account/server-scoped presentation receipts. Only irreversible hashes are persisted. */
public final class RecordFeedbackReceipts {
    public interface Storage { String read(); boolean write(String value); }
    public enum Decision { SKIP, CONFIRM, CELEBRATE }
    private static final int LIMIT = 512;
    private final Storage storage;
    public RecordFeedbackReceipts(Storage storage) { this.storage = storage; }

    public Decision claim(String scope, RecordSaveEvent event, RecordFeedbackPolicy.Presentation copy) {
        synchronized (RecordFeedbackReceipts.class) {
            if (scope == null || event == null || copy == null) return Decision.SKIP;
            try {
                LinkedHashSet<String> receipts = new LinkedHashSet<>();
                String saved = storage.read();
                if (saved != null) {
                    if (saved.length() > 40_000) return Decision.SKIP;
                    JsonElement value = JsonParser.parseString(saved);
                    if (!value.isJsonArray() || value.getAsJsonArray().size() > LIMIT) return Decision.SKIP;
                    for (JsonElement item : value.getAsJsonArray()) {
                        if (!item.isJsonPrimitive() || !item.getAsJsonPrimitive().isString()
                                || !item.getAsString().matches("[a-f0-9]{64}")) return Decision.SKIP;
                        receipts.add(item.getAsString());
                    }
                }
                String eventKey = hash(scope + "|event|" + event.eventId);
                if (receipts.contains(eventKey)) return Decision.SKIP;
                boolean celebrate = copy.celebrate;
                String dailyKey = hash(scope + "|daily|record-day:" + event.recordDate);
                boolean hadDaily = receipts.contains(dailyKey);
                if (hadDaily) celebrate = false;
                receipts.add(eventKey);
                // Refresh a known day's receipt even on additional saves, so a busy day cannot
                // evict its first-save guard while older per-event receipts are bounded away.
                if (hadDaily || celebrate) { receipts.remove(dailyKey); receipts.add(dailyKey); }
                while (receipts.size() > LIMIT) receipts.remove(receipts.iterator().next());
                JsonArray output = new JsonArray();
                for (String receipt : receipts) output.add(receipt);
                if (!storage.write(output.toString())) return Decision.SKIP;
                return celebrate ? Decision.CELEBRATE : Decision.CONFIRM;
            } catch (RuntimeException unavailable) { return Decision.SKIP; }
        }
    }

    private static String hash(String value) {
        try {
            byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder result = new StringBuilder(64);
            for (byte part : bytes) result.append(String.format(java.util.Locale.ROOT, "%02x", part & 255));
            return result.toString();
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
}
