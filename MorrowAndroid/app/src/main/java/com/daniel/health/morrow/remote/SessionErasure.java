package com.daniel.health.morrow.remote;

import java.util.function.BooleanSupplier;

/** Persistent logout succeeds when the ciphertext is removed OR its only key is invalidated. */
final class SessionErasure {
    interface KeyInvalidator { void invalidate() throws Exception; }

    private SessionErasure() { }

    static boolean erase(BooleanSupplier removeCiphertext, KeyInvalidator invalidateKey) {
        try {
            if (removeCiphertext.getAsBoolean()) return true;
        } catch (RuntimeException storageFailure) {
            // A failing SharedPreferences write must not preserve a restorable login silently.
        }
        try {
            invalidateKey.invalidate();
            return true;
        } catch (Exception keyFailure) {
            // Caller keeps the in-memory session detached and reports an actionable failure.
            return false;
        }
    }
}
