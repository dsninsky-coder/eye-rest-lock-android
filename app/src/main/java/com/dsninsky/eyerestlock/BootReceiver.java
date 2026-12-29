package com.dsninsky.eyerestlock;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) {
            return;
        }
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action)
                && !Intent.ACTION_LOCKED_BOOT_COMPLETED.equals(action)) {
            return;
        }
        AppState.markBoot(context);
        ReminderService.start(context);
        if (AppState.isResting(context)) {
            Intent lock = new Intent(context, RestLockActivity.class);
            lock.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            try {
                context.startActivity(lock);
            } catch (Exception ignored) {
                // Foreground service notification remains as fallback entry point.
            }
        }
    }
}
