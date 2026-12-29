package com.dsninsky.eyerestlock;

import android.app.KeyguardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.PowerManager;
import android.os.SystemClock;
import android.util.Base64;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

final class AppState {
    static final int PHASE_IDLE = 0;
    static final int PHASE_REST = 1;

    private static final String PREF = "eye_lock_state";
    private static final String K_WORK_MIN = "work_min";
    private static final String K_REST_SEC = "rest_sec";
    private static final String K_REST_TOTAL = "rest_total_sec";
    private static final String K_PIN_SALT = "pin_salt";
    private static final String K_PIN_HASH = "pin_hash";
    private static final String K_PIN_FAILS = "pin_fails";
    private static final String K_PIN_LOCK_UNTIL = "pin_lock_until";
    private static final String K_PHASE = "phase";
    // Legacy monotonic start of the work period, kept only for one-time migration.
    private static final String K_WORK_START = "work_start_elapsed";
    // Accumulated active-use milliseconds (screen on AND keyguard unlocked).
    private static final String K_WORK_ACCUM = "work_accum_ms";
    // Start of the current active-use segment, 0 when the device is not in use.
    private static final String K_WORK_SEGMENT_START = "work_segment_start_elapsed";
    private static final String K_REST_END_ELAPSED = "rest_end_elapsed";
    private static final String K_REST_END_WALL = "rest_end_wall";
    private static final String K_REMAIN_SNAPSHOT = "remain_snapshot";
    private static final String K_LAST_ELAPSED = "last_elapsed";
    private static final String K_LAST_WALL = "last_wall";
    private static final String K_NEED_RECONCILE = "need_reconcile";

    private AppState() {
    }

    static SharedPreferences prefs(Context c) {
        Context dc = c.createDeviceProtectedStorageContext();
        return dc.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    static int workMinutes(Context c) {
        return prefs(c).getInt(K_WORK_MIN, 40);
    }

    static int restSeconds(Context c) {
        return prefs(c).getInt(K_REST_SEC, 60);
    }

    static void saveSettings(Context c, int workMin, int restSec) {
        prefs(c).edit()
                .putInt(K_WORK_MIN, workMin)
                .putInt(K_REST_SEC, restSec)
                .apply();
    }

    static boolean hasPin(Context c) {
        return prefs(c).getString(K_PIN_HASH, null) != null;
    }

    static void setPin(Context c, String pin) {
        byte[] salt = new byte[16];
        new SecureRandom().nextBytes(salt);
        byte[] hash = pbkdf2(pin, salt);
        prefs(c).edit()
                .putString(K_PIN_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
                .putString(K_PIN_HASH, Base64.encodeToString(hash, Base64.NO_WRAP))
                .remove(K_PIN_FAILS)
                .remove(K_PIN_LOCK_UNTIL)
                .apply();
    }

    static boolean verifyPin(Context c, String pin) {
        SharedPreferences p = prefs(c);
        String saltB64 = p.getString(K_PIN_SALT, null);
        String hashB64 = p.getString(K_PIN_HASH, null);
        if (saltB64 == null || hashB64 == null) {
            return false;
        }
        byte[] expect = Base64.decode(hashB64, Base64.NO_WRAP);
        byte[] actual = pbkdf2(pin, Base64.decode(saltB64, Base64.NO_WRAP));
        return MessageDigest.isEqual(expect, actual);
    }

    private static byte[] pbkdf2(String pin, byte[] salt) {
        PBEKeySpec spec = new PBEKeySpec(pin.toCharArray(), salt, 20000, 256);
        try {
            try {
                return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                        .generateSecret(spec).getEncoded();
            } catch (NoSuchAlgorithmException e) {
                return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1")
                        .generateSecret(spec).getEncoded();
            }
        } catch (Exception e) {
            throw new IllegalStateException("PBKDF2 unavailable", e);
        } finally {
            spec.clearPassword();
        }
    }

    static int pinLockRemainingSeconds(Context c) {
        long until = prefs(c).getLong(K_PIN_LOCK_UNTIL, 0L);
        return (int) Math.max(0L, (until - SystemClock.elapsedRealtime()) / 1000L);
    }

    static void notePinFailure(Context c) {
        SharedPreferences p = prefs(c);
        int n = p.getInt(K_PIN_FAILS, 0) + 1;
        long until = n >= 5 ? SystemClock.elapsedRealtime() + 30000L : 0L;
        p.edit().putInt(K_PIN_FAILS, n >= 5 ? 0 : n)
                .putLong(K_PIN_LOCK_UNTIL, until).apply();
    }

    static void clearPinFailure(Context c) {
        prefs(c).edit().putInt(K_PIN_FAILS, 0)
                .putLong(K_PIN_LOCK_UNTIL, 0L).apply();
    }

    static void markBoot(Context c) {
        prefs(c).edit()
                .putBoolean(K_NEED_RECONCILE, true)
                .putLong(K_WORK_SEGMENT_START, 0L)
                .apply();
    }

    /** True only when the screen is on and the user has dismissed the keyguard. */
    static boolean isUsableNow(Context c) {
        PowerManager pm = (PowerManager) c.getSystemService(Context.POWER_SERVICE);
        if (pm == null || !pm.isInteractive()) {
            return false;
        }
        KeyguardManager km = (KeyguardManager) c.getSystemService(Context.KEYGUARD_SERVICE);
        return km == null || !km.isKeyguardLocked();
    }

    /**
     * Reconcile active-use accounting with the current screen/keyguard state.
     * During PHASE_REST this intentionally does NOT pause: locked screen still counts as rest.
     */
    static boolean syncUsableNow(Context c) {
        return syncUsable(c, isUsableNow(c));
    }

    static boolean syncUsable(Context c, boolean usable) {
        synchronized (AppState.class) {
            SharedPreferences p = prefs(c);
            migrateLegacyWorkStart(p);
            if (p.getInt(K_PHASE, PHASE_IDLE) == PHASE_REST) {
                return false;
            }
            long nowE = SystemClock.elapsedRealtime();
            long nowW = System.currentTimeMillis();
            long seg = p.getLong(K_WORK_SEGMENT_START, 0L);
            // elapsedRealtime going backwards means the device rebooted; drop the stale segment.
            boolean rebooted = seg > nowE;
            boolean active = !rebooted && seg > 0L;
            SharedPreferences.Editor ed = null;
            if (usable && !active) {
                ed = p.edit().putLong(K_WORK_SEGMENT_START, nowE);
            } else if (!usable && active) {
                long delta = Math.max(0L, nowE - seg);
                ed = p.edit()
                        .putLong(K_WORK_ACCUM, p.getLong(K_WORK_ACCUM, 0L) + delta)
                        .putLong(K_WORK_SEGMENT_START, 0L);
            } else if (rebooted) {
                ed = p.edit().putLong(K_WORK_SEGMENT_START, 0L);
            }
            if (ed != null) {
                ed.putLong(K_LAST_ELAPSED, nowE)
                        .putLong(K_LAST_WALL, nowW)
                        .apply();
            }
            return usable;
        }
    }

    static void resetToIdle(Context c) {
        long nowE = SystemClock.elapsedRealtime();
        long nowW = System.currentTimeMillis();
        boolean active = isUsableNow(c);
        prefs(c).edit()
                .putInt(K_PHASE, PHASE_IDLE)
                .putLong(K_WORK_ACCUM, 0L)
                .putLong(K_WORK_SEGMENT_START, active ? nowE : 0L)
                .putLong(K_LAST_ELAPSED, nowE)
                .putLong(K_LAST_WALL, nowW)
                .putBoolean(K_NEED_RECONCILE, false)
                .remove(K_WORK_START)
                .remove(K_REST_END_ELAPSED)
                .remove(K_REST_END_WALL)
                .remove(K_REMAIN_SNAPSHOT)
                .remove(K_REST_TOTAL)
                .remove(K_PIN_FAILS)
                .remove(K_PIN_LOCK_UNTIL)
                .apply();
    }

    static long workElapsedMs(Context c) {
        synchronized (AppState.class) {
            SharedPreferences p = prefs(c);
            migrateLegacyWorkStart(p);
            long accum = p.getLong(K_WORK_ACCUM, 0L);
            long seg = p.getLong(K_WORK_SEGMENT_START, 0L);
            long now = SystemClock.elapsedRealtime();
            if (seg <= 0L || seg > now) {
                return accum;
            }
            return accum + (now - seg);
        }
    }

    private static void migrateLegacyWorkStart(SharedPreferences p) {
        long legacy = p.getLong(K_WORK_START, 0L);
        if (legacy <= 0L) {
            return;
        }
        long now = SystemClock.elapsedRealtime();
        long accum = p.getLong(K_WORK_ACCUM, 0L);
        if (legacy <= now) {
            accum += (now - legacy);
        }
        p.edit().putLong(K_WORK_ACCUM, accum).remove(K_WORK_START).apply();
    }

    static void startRest(Context c, int seconds) {
        long nowE = SystemClock.elapsedRealtime();
        long nowW = System.currentTimeMillis();
        long ms = Math.max(1000L, seconds * 1000L);
        prefs(c).edit()
                .putInt(K_PHASE, PHASE_REST)
                .putInt(K_REST_TOTAL, seconds)
                .putLong(K_REST_END_ELAPSED, nowE + ms)
                .putLong(K_REST_END_WALL, nowW + ms)
                .putLong(K_REMAIN_SNAPSHOT, ms)
                .putLong(K_LAST_ELAPSED, nowE)
                .putLong(K_LAST_WALL, nowW)
                .putLong(K_WORK_ACCUM, 0L)
                .putLong(K_WORK_SEGMENT_START, 0L)
                .remove(K_WORK_START)
                .putBoolean(K_NEED_RECONCILE, false)
                .apply();
    }

    static int restTotalSeconds(Context c) {
        return Math.max(1, prefs(c).getInt(K_REST_TOTAL, restSeconds(c)));
    }

    static boolean isResting(Context c) {
        return remainingRestMs(c) > 0L;
    }

    static long remainingRestMs(Context c) {
        SharedPreferences p = prefs(c);
        if (p.getInt(K_PHASE, PHASE_IDLE) != PHASE_REST) {
            return 0L;
        }
        long nowE = SystemClock.elapsedRealtime();
        long nowW = System.currentTimeMillis();
        boolean rebooted = p.getBoolean(K_NEED_RECONCILE, false)
                || p.getLong(K_LAST_ELAPSED, 0L) > nowE;
        if (rebooted) {
            long wallRemain = p.getLong(K_REST_END_WALL, 0L) - nowW;
            long snapRemain = p.getLong(K_REMAIN_SNAPSHOT, 0L);
            long remain = Math.max(0L, Math.max(wallRemain, snapRemain));
            p.edit()
                    .putLong(K_REST_END_ELAPSED, nowE + remain)
                    .putLong(K_REST_END_WALL, nowW + remain)
                    .putLong(K_REMAIN_SNAPSHOT, remain)
                    .putLong(K_LAST_ELAPSED, nowE)
                    .putLong(K_LAST_WALL, nowW)
                    .putBoolean(K_NEED_RECONCILE, false)
                    .apply();
            return remain;
        }
        long remain = p.getLong(K_REST_END_ELAPSED, 0L) - nowE;
        if (nowW - p.getLong(K_LAST_WALL, 0L) >= 2000L) {
            p.edit()
                    .putLong(K_REMAIN_SNAPSHOT, Math.max(0L, remain))
                    .putLong(K_LAST_ELAPSED, nowE)
                    .putLong(K_LAST_WALL, nowW)
                    .apply();
        }
        return Math.max(0L, remain);
    }
}
