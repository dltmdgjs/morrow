package com.daniel.health.morrow.ui;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.pm.ActivityInfo;
import android.util.Log;
import androidx.annotation.MainThread;
import androidx.annotation.Nullable;

/** A view-owned, temporary landscape request; never changes device auto-rotation settings. */
public final class ExerciseVideoOrientation {
    private static final String TAG = "ExerciseVideoOrientation";
    private final int previousRequestedOrientation;
    private Activity activity;

    private ExerciseVideoOrientation(Activity activity) {
        this.activity = activity;
        previousRequestedOrientation = activity.getRequestedOrientation();
    }

    /** Returns null when there is no live Activity or the platform rejects this request. */
    @MainThread
    @Nullable
    public static ExerciseVideoOrientation enter(Context context) {
        Activity activity = activity(context);
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return null;
        ExerciseVideoOrientation lease = new ExerciseVideoOrientation(activity);
        try {
            activity.setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            return lease;
        } catch (IllegalStateException | SecurityException unavailable) {
            Log.w(TAG, "This Activity does not support a temporary fullscreen orientation request.");
            lease.restore();
            return null;
        }
    }

    /**
     * Restores the original policy exactly once and drops the Activity reference. In particular,
     * UNSPECIFIED/USER/SENSOR must not become a permanent portrait lock: the user's physical device
     * orientation and Android's rotation policy remain authoritative after fullscreen ends.
     */
    @MainThread
    public void restore() {
        Activity owned = activity;
        activity = null;
        if (owned == null || owned.isDestroyed()) return;
        try {
            owned.setRequestedOrientation(previousRequestedOrientation);
        } catch (IllegalStateException | SecurityException unavailable) {
            Log.w(TAG, "The Activity could not restore its previous orientation policy.");
        }
    }

    @Nullable
    private static Activity activity(Context context) {
        Context current = context;
        for (int depth = 0; current != null && depth < 16; depth++) {
            if (current instanceof Activity) return (Activity) current;
            if (!(current instanceof ContextWrapper)) break;
            Context base = ((ContextWrapper) current).getBaseContext();
            if (base == current) break;
            current = base;
        }
        return null;
    }
}
