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

    static final class RootResult {
        final boolean ok;
        final String output;

        RootResult(boolean ok, String output) {
            this.ok = ok;
            this.output = output == null ? "" : output.trim();
        }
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

    static RootResult activateWithRoot(Context c) {
        if (isDeviceOwner(c)) {
            configure(c, true);
            return new RootResult(true, "already device owner");
        }
        RootResult probe = runRootDetailed("id");
        if (!probe.ok) {
            return new RootResult(false,
                    "[ROOT NOT AVAILABLE]\n" + brief(probe.output)
                            + "\n\n" + c.getString(R.string.diag_root_missing));
        }
        String pkg = c.getPackageName();
        String target = pkg + "/" + DeviceAdminReceiver.class.getName();
        RootResult r = runRootDetailed("dpm set-device-owner " + target);
        if (!r.ok) {
            RootResult r2 = runRootDetailed("dpm set-device-owner --user 0 " + target);
            if (r2.ok || !r.output.contains("already")) {
                r = r2;
            }
        }
        runRootDetailed("pm grant " + pkg + " android.permission.SYSTEM_ALERT_WINDOW");
        if (isDeviceOwner(c)) {
            configure(c, true);
            return new RootResult(true, brief(r.output));
        }
        if (r.output.contains("already some accounts")) {
            RootResult acc = runRootDetailed("dumpsys account | head -12");
            return new RootResult(false,
                    c.getString(R.string.diag_account_conflict)
                            + "\n\n[dpm]\n" + brief(r.output, 6)
                            + "\n[accounts]\n" + brief(acc.output, 10));
        }
        RootResult state = runRootDetailed("cmd device_policy list-owners");
        return new RootResult(false,
                "[dpm set-device-owner]\n" + brief(r.output)
                        + "\n[list-owners]\n" + brief(state.output)
                        + "\n[root id]\n" + brief(probe.output));
    }

    static RootResult deactivateWithRoot(Context c) {
        if (!isDeviceOwner(c)) {
            return new RootResult(true, "already deactivated");
        }
        // Device Owner can clear itself without root on non-rooted devices.
        StringBuilder log = new StringBuilder();
        boolean cleared = false;
        DevicePolicyManager m = dpm(c);
        try {
            if (m != null) {
                m.clearDeviceOwnerApp(c.getPackageName());
                cleared = !isDeviceOwner(c);
                log.append("[clearDeviceOwnerApp] ok, isDeviceOwner=")
                        .append(cleared).append('\n');
            }
        } catch (Exception e) {
            log.append("[clearDeviceOwnerApp] ").append(e).append('\n');
        }
        try {
            if (m != null) {
                m.setStatusBarDisabled(admin(c), false);
            }
        } catch (Exception ignored) {
        }
        if (!cleared || isDeviceOwner(c)) {
            RootResult r = runRootDetailed("dpm clear-device-owner");
            if (!r.ok) {
                r = runRootDetailed("dpm clear-device-owner --user 0");
            }
            log.append("[dpm clear-device-owner]\n").append(brief(r.output)).append('\n');
            runRootDetailed("pm revoke " + c.getPackageName()
                    + " android.permission.SYSTEM_ALERT_WINDOW");
            cleared = !isDeviceOwner(c);
        }
        log.append("[isDeviceOwner] ").append(isDeviceOwner(c));
        return new RootResult(cleared, log.toString().trim());
    }

    static RootResult diagnose(Context c) {
        RootResult id = runRootDetailed("id");
        RootResult owner = runRootDetailed("cmd device_policy list-owners");
        RootResult acc = runRootDetailed("dumpsys account | head -10");
        return new RootResult(id.ok,
                "[su id] (exit ok=" + id.ok + ")\n" + brief(id.output)
                        + "\n[list-owners]\n" + brief(owner.output)
                        + "\n[accounts]\n" + brief(acc.output)
                        + "\n[app isDeviceOwner] " + isDeviceOwner(c));
    }

    private static String brief(String text) {
        return brief(text, 18);
    }

    private static String brief(String text, int maxLines) {
        StringBuilder sb = new StringBuilder();
        int lines = 0;
        for (String raw : text.split("\n")) {
            String line = raw.trim();
            if (line.isEmpty() || line.startsWith("at ") || line.startsWith("... ")) {
                continue;
            }
            if (line.length() > 200) {
                line = line.substring(0, 200) + "...";
            }
            sb.append(line).append('\n');
            if (++lines >= maxLines) {
                sb.append("...(truncated)");
                break;
            }
        }
        return sb.toString().trim();
    }

    private static RootResult runRootDetailed(String command) {
        String[][] variants = new String[][]{
                {"su", "-c", command},
                {"su", "0", command},
                {"/system/xbin/su", "-c", command},
                {"/system/bin/su", "-c", command}
        };
        RootResult last = null;
        boolean anyPermissionDenied = false;
        for (String[] variant : variants) {
            RootResult r = exec(variant);
            if (r.ok) {
                return r;
            }
            if (r.output.toLowerCase().contains("permission denied")) {
                anyPermissionDenied = true;
            }
            if (last == null || r.output.length() > last.output.length()) {
                last = r;
            }
        }
        if (anyPermissionDenied && last != null) {
            return new RootResult(false, last.output
                    + "\n(Tried su -c / su 0 / /system/xbin/su / /system/bin/su,"
                    + " all denied. Root access for this app is required.)");
        }
        return last == null ? new RootResult(false, "no su binary found") : last;
    }

    private static RootResult exec(String[] cmd) {
        try {
            Process p = new ProcessBuilder(cmd)
                    .redirectErrorStream(true).start();
            BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()));
            StringBuilder out = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) {
                out.append(line).append('\n');
            }
            br.close();
            int code = p.waitFor();
            return new RootResult(code == 0, "$ " + join(cmd) + "\n" + out.toString());
        } catch (Exception e) {
            return new RootResult(false, "$ " + join(cmd) + "\n" + e.toString());
        }
    }

    private static String join(String[] parts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                sb.append(' ');
            }
            sb.append(parts[i]);
        }
        return sb.toString();
    }
}
