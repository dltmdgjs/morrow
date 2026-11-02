package com.daniel.health.morrow.remote;

/** Durable optional-purpose decisions, scoped by the adapter to one API origin and account. */
interface DiningConsentStore {
    /** Null means genuinely absent. Unreadable or invalid existing data is authoritative NONE. */
    Decisions read(long memberId);

    /**
     * A failed write must replace the old ciphertext with authoritative NONE or invalidate its key
     * before throwing. It must not become a missing entry that could reimport a stale session grant.
     */
    void write(long memberId, Decisions decisions);

    final class Decisions {
        static final Decisions NONE = new Decisions(0, 0);
        final int menuComparisonVersion;
        final int mealGuidanceVersion;

        Decisions(int menuComparisonVersion, int mealGuidanceVersion) {
            this.menuComparisonVersion = normalize(menuComparisonVersion,
                    HealthGateway.MENU_COMPARISON_CONSENT_VERSION);
            this.mealGuidanceVersion = normalize(mealGuidanceVersion,
                    HealthGateway.MEAL_GUIDANCE_CONSENT_VERSION);
        }

        private static int normalize(int version, int currentVersion) {
            return version == -1 || version == currentVersion ? version : 0;
        }
    }
}
