package com.dsninsky.eyerestlock;

import android.app.Activity;
import android.app.admin.DevicePolicyManager;
import android.content.ComponentName;
import android.content.Context;

import java.io.BufferedReader;
import java.io.InputStreamReader;

final class KioskManager {
    private KioskManager() {
    }

    static DevicePolicyManager dpm(Context c) {
        return (DevicePolicyManager) c.getSystemService(Context.DEVICE_POLICY_SERVICE);
    }

    static ComponentName admin(Context c) {
        return new ComponentName(c, DeviceAdminReceiver.class);
    }

    static boolean isDeviceOwner(Context c) {
        DevicePolicyManager m = dpm(c);
        return m != null && m.isDeviceOwnerApp(c.getPackageName());
    }

    static void configure(Context c, boolean enabled) {
        DevicePolicyManager m = dpm(c);
        if (m == null || !m.isDeviceOwnerApp(c.getPackageName())) {
            return;
        }
        ComponentName admin = admin(c);
        try {
            m.setLockTaskPackages(admin, enabled ? new String[]{c.getPackageName()} : new String[0]);
        } catch (Exception ignored) {
        }
        try {
            m.setStatusBarDisabled(admin, enabled);
        } catch (Exception ignored) {
        }
    }

    static void enterKiosk(Activity a) {
        configure(a.getApplicationContext(), true);
        if (isDeviceOwner(a)) {
            try {
                a.startLockTask();
            } catch (Exception ignored) {
            }
        }
    }

    static void exitKiosk(Activity a) {
        try {
            a.stopLockTask();
        } catch (Exception ignored) {
        }
        DevicePolicyManager m = dpm(a);
        if (m != null && m.isDeviceOwnerApp(a.getPackageName())) {
            try {
                m.setStatusBarDisabled(admin(a), false);
            } catch (Exception ignored) {
            }
        }
    }

    static boolean activateWithRoot(Context c) {
        if (isDeviceOwner(c)) {
            configure(c, true);
            return true;
        }
        String pkg = c.getPackageName();
        String target = pkg + "/" + DeviceAdminReceiver.class.getName();
        boolean ok = runRoot("dpm set-device-owner " + target);
        if (!ok) {
            ok = runRoot("dpm set-device-owner --user 0 " + target);
        }
        runRoot("pm grant " + pkg + " android.permission.SYSTEM_ALERT_WINDOW");
        if (ok || isDeviceOwner(c)) {
            configure(c, true);
            return true;
        }
        return false;
    }

    static boolean deactivateWithRoot(Context c) {
        if (!isDeviceOwner(c)) {
            return true;
        }
        boolean ok = runRoot("dpm clear-device-owner");
        if (!ok) {
            ok = runRoot("dpm clear-device-owner --user 0");
        }
        runRoot("pm revoke " + c.getPackageName()
                + " android.permission.SYSTEM_ALERT_WINDOW");
        return ok && !isDeviceOwner(c);
    }

    private static boolean runRoot(String command) {
        try {
            Process p = new ProcessBuilder("su", "-c", command)
                    .redirectErrorStream(true).start();
            BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()));
            StringBuilder out = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                out.append(line).append('\n');
            }
            br.close();
            return p.waitFor() == 0;
        } catch (Exception e) {
            return false;
        }
    }
}
