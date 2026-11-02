package com.daniel.health.morrow.remote;

import com.google.gson.JsonObject;
import java.time.Instant;
import java.util.UUID;

/** Package-private secret material. UI code receives only a copy of member, never this object. */
final class SessionSnapshot {
    final String sessionKey;
    final long memberId;
    final String accessToken;
    final String refreshToken;
    final long accessExpiresAt;
    final long refreshExpiresAt;
    final JsonObject member;
    // Local, purpose-specific decision: 0 unasked, -1 declined/withdrawn, current version agreed.
    // Authentication responses never grant this permission.
    final int menuComparisonConsentVersion;
    // Independent automatic-guidance purpose: 0 unasked, -1 declined/withdrawn, current version agreed.
    final int mealGuidanceConsentVersion;

    SessionSnapshot(String key, long memberId, String access, String refresh,
                    long accessExpiresAt, long refreshExpiresAt, JsonObject member) {
        this(key, memberId, access, refresh, accessExpiresAt, refreshExpiresAt, member, 0, 0);
    }

    private SessionSnapshot(String key, long memberId, String access, String refresh,
                    long accessExpiresAt, long refreshExpiresAt, JsonObject member, int consentVersion, int guidanceVersion) {
        this.sessionKey = key;
        this.memberId = memberId;
        this.accessToken = access;
        this.refreshToken = refresh;
        this.accessExpiresAt = accessExpiresAt;
        this.refreshExpiresAt = refreshExpiresAt;
        this.member = member.deepCopy();
        this.menuComparisonConsentVersion = consentVersion;
        this.mealGuidanceConsentVersion = guidanceVersion;
    }

    static SessionSnapshot validate(JsonObject response, SessionSnapshot previous) {
        if (response == null || !response.has("member") || !response.get("member").isJsonObject()) {
            throw new IllegalArgumentException("Invalid authentication response");
        }
        JsonObject member = response.getAsJsonObject("member");
        long id = member.get("id").getAsBigDecimal().longValueExact();
        if (id <= 0 || previous != null && id != previous.memberId) {
            throw new IllegalArgumentException("Authentication member mismatch");
        }
        if (!member.has("profileCompleted") || !member.get("profileCompleted").isJsonPrimitive()
                || !member.getAsJsonPrimitive("profileCompleted").isBoolean()) {
            throw new IllegalArgumentException("Profile state missing");
        }
        String access = token(response, "accessToken");
        String refresh = token(response, "refreshToken");
        long accessExpiry = Instant.parse(response.get("accessTokenExpiresAt").getAsString()).toEpochMilli();
        long refreshExpiry = Instant.parse(response.get("refreshTokenExpiresAt").getAsString()).toEpochMilli();
        if (accessExpiry <= System.currentTimeMillis() || refreshExpiry <= accessExpiry) {
            throw new IllegalArgumentException("Invalid authentication expiration");
        }
        return new SessionSnapshot(previous == null ? UUID.randomUUID().toString() : previous.sessionKey,
                id, access, refresh, accessExpiry, refreshExpiry, member,
                previous == null ? 0 : previous.menuComparisonConsentVersion,
                previous == null ? 0 : previous.mealGuidanceConsentVersion);
    }

    boolean sameSession(SessionSnapshot other) {
        return other != null && memberId == other.memberId && sessionKey.equals(other.sessionKey);
    }

    boolean sameTokens(SessionSnapshot other) {
        return sameSession(other) && refreshToken.equals(other.refreshToken);
    }

    SessionSnapshot withMember(JsonObject value) {
        if (value == null || value.get("id").getAsLong() != memberId) {
            throw new IllegalArgumentException("Member response mismatch");
        }
        return new SessionSnapshot(sessionKey, memberId, accessToken, refreshToken,
                accessExpiresAt, refreshExpiresAt, value, menuComparisonConsentVersion, mealGuidanceConsentVersion);
    }

    SessionSnapshot withMenuComparisonConsent(int version) {
        if (version != -1 && version != 0 && version != HealthGateway.MENU_COMPARISON_CONSENT_VERSION)
            throw new IllegalArgumentException("Unsupported menu comparison consent version");
        return new SessionSnapshot(sessionKey, memberId, accessToken, refreshToken,
                accessExpiresAt, refreshExpiresAt, member, version, mealGuidanceConsentVersion);
    }

    SessionSnapshot withMealGuidanceConsent(int version) {
        if (version != -1 && version != 0 && version != HealthGateway.MEAL_GUIDANCE_CONSENT_VERSION)
            throw new IllegalArgumentException("Unsupported meal guidance consent version");
        return new SessionSnapshot(sessionKey, memberId, accessToken, refreshToken,
                accessExpiresAt, refreshExpiresAt, member, menuComparisonConsentVersion, version);
    }

    private static String token(JsonObject response, String field) {
        String value = response.get(field).getAsString();
        if (value.isEmpty() || value.length() > 16384) throw new IllegalArgumentException("Invalid token");
        for (int i = 0; i < value.length(); i++) {
            if (value.charAt(i) <= 32 || value.charAt(i) >= 127) throw new IllegalArgumentException("Invalid token");
        }
        return value;
    }
}
