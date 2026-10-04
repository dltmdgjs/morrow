package com.daniel.health.morrow.data;

import android.content.Context;
import android.content.SharedPreferences;

/** Remembers only this device's explicit disclosure agreement, never a location or Places data. */
public final class NearbyLocationConsent {
    public static final String PREFERENCES = "morrow_nearby_location_consent";
    private static final int CURRENT_VERSION = 1;
    private final SharedPreferences preferences;

    public NearbyLocationConsent(Context context) {
        preferences = context.getApplicationContext().getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }

    public boolean isGranted() {
        try { return preferences.getInt("version", 0) == CURRENT_VERSION; }
        catch (RuntimeException invalid) { return false; }
    }

    public boolean grant() {
        try { return preferences.edit().putInt("version", CURRENT_VERSION).commit(); }
        catch (RuntimeException unavailable) { return false; }
    }

    public boolean revoke() {
        try { return preferences.edit().remove("version").commit(); }
        catch (RuntimeException unavailable) { return false; }
    }
}
