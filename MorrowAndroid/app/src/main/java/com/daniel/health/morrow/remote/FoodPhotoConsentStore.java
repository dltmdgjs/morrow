package com.daniel.health.morrow.remote;

import java.util.HashMap;
import java.util.Map;
import okhttp3.HttpUrl;

/** Independent device-local photo transmission decisions, never inherited from dining or login state. */
interface FoodPhotoConsentStore {
    /** Zero means absent or unreadable; -1 means withdrawn; positive values identify the agreed version. */
    int read(String apiBaseUrl, long memberId);

    /** Failed persistence must invalidate this purpose's previous grant before reporting failure. */
    void write(String apiBaseUrl, long memberId, int version);

    static String accountScope(String apiBaseUrl, long memberId) {
        if (memberId <= 0) throw new IllegalArgumentException("Authenticated account required");
        HttpUrl url = HttpUrl.get(apiBaseUrl);
        if (!url.username().isEmpty() || !url.password().isEmpty() || url.query() != null || url.fragment() != null)
            throw new IllegalArgumentException("Consent storage requires an API base URL");
        // Preserve scheme, nondefault port, and full base path; normalize host case and default ports.
        return url.toString() + "|" + memberId;
    }

    static void requireVersion(int version) {
        if (version < -1) throw new IllegalArgumentException("Invalid photo consent version");
    }

    /** Test/injection fallback only: a new gateway never reads credentials or device preferences. */
    final class Memory implements FoodPhotoConsentStore {
        private final Map<String, Integer> decisions = new HashMap<>();
        @Override public synchronized int read(String apiBaseUrl, long memberId) {
            return decisions.getOrDefault(accountScope(apiBaseUrl, memberId), 0);
        }
        @Override public synchronized void write(String apiBaseUrl, long memberId, int version) {
            requireVersion(version);
            decisions.put(accountScope(apiBaseUrl, memberId), version);
        }
    }
}
