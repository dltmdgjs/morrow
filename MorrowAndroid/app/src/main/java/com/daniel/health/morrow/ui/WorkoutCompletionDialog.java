package com.daniel.health.morrow.ui;

import android.app.Dialog;
import android.content.Context;
import com.daniel.health.morrow.R;

/** Checking a planned workout is a record mutation, so require an explicit confirmation. */
public final class WorkoutCompletionDialog {
    private WorkoutCompletionDialog() { }

    public static Dialog show(Context context, String exerciseName, int durationMinutes, Runnable confirm) {
        return CompletionDialog.show(context, "workout-completion", context.getString(R.string.workout_confirm_title),
                context.getString(R.string.workout_confirm_message, exerciseName, durationMinutes),
                context.getString(R.string.mission_confirm_cancel), context.getString(R.string.mission_confirm_action),
                context.getString(R.string.workout_confirm_close), confirm);
    }
}
