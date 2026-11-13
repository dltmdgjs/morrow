package com.daniel.health.morrow.reminders;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import com.daniel.health.morrow.remote.HealthGateway;

/** OS alarms and reboot recovery only. Never performs a network request or a health-record mutation. */
public final class ReminderReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        HealthGateway.get(context); // Loads the existing encrypted local session, without validating over the network.
        LocalReminderManager manager = LocalReminderManager.get(context);
        if (intent != null && LocalReminderManager.ACTION.equals(intent.getAction())) manager.receive(intent);
        else if (intent != null && (Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(intent.getAction())
                || Intent.ACTION_TIME_CHANGED.equals(intent.getAction()) || Intent.ACTION_TIMEZONE_CHANGED.equals(intent.getAction())))
            manager.synchronize();
    }
}
