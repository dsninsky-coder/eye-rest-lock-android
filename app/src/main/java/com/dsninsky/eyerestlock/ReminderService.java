package com.dsninsky.eyerestlock;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Binder;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.widget.Toast;

import java.util.Locale;

public class ReminderService extends Service {
    private static final String CHANNEL_ID = "eye_rest_lock_channel";
    private static final int NOTIFY_ID = 2001;
    private static boolean running = false;
    private static ReminderService instance = null;

    private ScreenReceiver screenReceiver = null;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private int ticks = 0;
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            tick();
            handler.postDelayed(this, 500L);
        }
    };
    private final IBinder binder = new LocalBinder();

    public class LocalBinder extends Binder {
        public ReminderService getService() {
            return ReminderService.this;
        }
    }

    public static void start(Context c) {
        Intent i = new Intent(c, ReminderService.class);
        Context dc = c.createDeviceProtectedStorageContext();
        if (Build.VERSION.SDK_INT >= 26) {
            dc.startForegroundService(i);
        } else {
            dc.startService(i);
        }
    }

    public static void stop(Context c) {
        c.stopService(new Intent(c, ReminderService.class));
    }

    public static boolean isRunning() {
        return running;
    }

    static void onScreenStateChanged() {
        ReminderService s = instance;
        if (s != null) {
            s.handleScreenEvent();
        }
    }

    public static void refreshSchedule(Context c) {
        start(c);
    }

    public static void enterRestNow(Context c) {
        AppState.startRest(c, AppState.restSeconds(c));
        Intent i = new Intent(c, RestLockActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try {
            c.startActivity(i);
        } catch (Exception ignored) {
        }
        refreshSchedule(c);
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
        instance = this;
        ensureChannel();
        startForeground(NOTIFY_ID, buildNotification());
        registerScreenReceiver();
        AppState.syncUsableNow(this);
        if (AppState.isResting(this)) {
            openActivity(RestLockActivity.class);
        }
        scheduleAlarm();
        handler.post(ticker);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        AppState.syncUsableNow(this);
        if (AppState.isResting(this)) {
            openActivity(RestLockActivity.class);
        }
        scheduleAlarm();
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return binder;
    }

    @Override
    public void onDestroy() {
        handler.removeCallbacks(ticker);
        unregisterScreenReceiver();
        running = false;
        instance = null;
        super.onDestroy();
    }

    private void registerScreenReceiver() {
        if (screenReceiver != null) {
            return;
        }
        screenReceiver = new ScreenReceiver();
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_SCREEN_OFF);
        filter.addAction(Intent.ACTION_SCREEN_ON);
        filter.addAction(Intent.ACTION_USER_PRESENT);
        try {
            registerReceiver(screenReceiver, filter);
        } catch (Exception e) {
            screenReceiver = null;
        }
    }

    private void unregisterScreenReceiver() {
        if (screenReceiver == null) {
            return;
        }
        try {
            unregisterReceiver(screenReceiver);
        } catch (Exception ignored) {
        }
        screenReceiver = null;
    }

    private void handleScreenEvent() {
        AppState.syncUsableNow(this);
        // Rest countdown keeps running while the screen is locked; bring the lock back on unlock.
        if (AppState.isResting(this)) {
            openActivity(RestLockActivity.class);
        }
        scheduleAlarm();
        updateNotification();
    }

    private void tick() {
        ticks++;
        AppState.syncUsableNow(this);
        if (AppState.isResting(this)) {
            long remain = AppState.remainingRestMs(this);
            if (remain <= 0L) {
                finishRest();
            } else if (ticks % 40 == 0) {
                openActivity(RestLockActivity.class);
            }
        } else {
            long workMs = AppState.workMinutes(this) * 60000L;
            if (AppState.workElapsedMs(this) >= workMs) {
                enterRest();
            }
        }
        if (ticks % 4 == 0) {
            updateNotification();
        }
    }

    public void enterRest() {
        AppState.startRest(this, AppState.restSeconds(this));
        scheduleAlarm(AppState.restSeconds(this) * 1000L);
        openActivity(RestLockActivity.class);
        updateNotification();
    }

    public void finishRest() {
        AppState.resetToIdle(this);
        scheduleAlarm(AppState.workMinutes(this) * 60000L);
        updateNotification();
    }

    public void scheduleAlarm() {
        long delay = AppState.isResting(this)
                ? AppState.remainingRestMs(this)
                : Math.max(1000L, AppState.workMinutes(this) * 60000L - AppState.workElapsedMs(this));
        scheduleAlarm(delay);
    }

    private void scheduleAlarm(long delayMs) {
        AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
        if (am == null) {
            return;
        }
        Intent i = new Intent(this, AlarmReceiver.class);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pi = PendingIntent.getBroadcast(this, 0, i, flags);
        long trigger = System.currentTimeMillis() + Math.max(1000L, delayMs);
        try {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger, pi);
        } catch (SecurityException e) {
            am.set(AlarmManager.RTC_WAKEUP, trigger, pi);
        }
    }

    private void openActivity(Class<?> cls) {
        Intent i = new Intent(this, cls);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_CLEAR_TOP
                | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        try {
            startActivity(i);
        } catch (Exception ignored) {
            // Background activity launch may be restricted; retry via notification or BootReceiver.
        }
    }

    private void ensureChannel() {
        if (Build.VERSION.SDK_INT < 26) {
            return;
        }
        NotificationChannel ch = new NotificationChannel(
                CHANNEL_ID, getString(R.string.app_name), NotificationManager.IMPORTANCE_LOW);
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.createNotificationChannel(ch);
        }
    }

    private Notification buildNotification() {
        Intent open = new Intent(this,
                AppState.isResting(this) ? RestLockActivity.class : MainActivity.class);
        int flags = PendingIntent.FLAG_UPDATE_CURRENT;
        if (Build.VERSION.SDK_INT >= 23) {
            flags |= PendingIntent.FLAG_IMMUTABLE;
        }
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, flags);

        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= 26) {
            builder = new Notification.Builder(this, CHANNEL_ID);
        } else {
            builder = new Notification.Builder(this);
        }
        return builder
                .setSmallIcon(R.drawable.ic_eye)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(statusText())
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    private String statusText() {
        long ms;
        int label;
        if (AppState.isResting(this)) {
            ms = AppState.remainingRestMs(this);
            label = R.string.notify_resting;
        } else {
            ms = Math.max(0L, AppState.workMinutes(this) * 60000L - AppState.workElapsedMs(this));
            label = R.string.notify_waiting;
        }
        long sec = (ms + 999L) / 1000L;
        return getString(label) + " " + String.format(Locale.US, "%02d:%02d", sec / 60, sec % 60);
    }

    private void updateNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            try {
                nm.notify(NOTIFY_ID, buildNotification());
            } catch (Exception ignored) {
            }
        }
    }
}
