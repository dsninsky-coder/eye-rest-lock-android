package com.dsninsky.eyerestlock;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.widget.Button;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

public class MainActivity extends Activity {
    private static final int REQ_NOTIFICATION = 2001;

    private final Handler handler = new Handler();
    private final Runnable refresher = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, 500L);
        }
    };

    private TextView statusOwner;
    private TextView statusPin;
    private TextView statusLabel;
    private TextView statusTime;
    private TextView summaryText;
    private Button btnActivate;
    private Button btnDeactivate;
    private Button btnToggleService;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        statusOwner = findViewById(R.id.statusOwner);
        statusPin = findViewById(R.id.statusPin);
        statusLabel = findViewById(R.id.statusLabel);
        statusTime = findViewById(R.id.statusTime);
        summaryText = findViewById(R.id.summaryText);
        btnActivate = findViewById(R.id.btnActivate);
        btnDeactivate = findViewById(R.id.btnDeactivate);
        btnToggleService = findViewById(R.id.btnToggleService);

        btnActivate.setOnClickListener(new android.view.View.OnClickListener() {
            @Override
            public void onClick(android.view.View v) {
                btnActivate.setEnabled(false);
                Toast.makeText(MainActivity.this, R.string.working_hint, Toast.LENGTH_LONG).show();
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        final KioskManager.RootResult r =
                                KioskManager.activateWithRoot(MainActivity.this);
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (r.ok) {
                                    Toast.makeText(MainActivity.this,
                                            R.string.activate_ok, Toast.LENGTH_LONG).show();
                                } else {
                                    showDetail(R.string.activate_fail_title, r.output);
                                }
                                refresh();
                            }
                        });
                    }
                }).start();
            }
        });

        btnDeactivate.setOnClickListener(new android.view.View.OnClickListener() {
            @Override
            public void onClick(android.view.View v) {
                btnDeactivate.setEnabled(false);
                Toast.makeText(MainActivity.this, R.string.working_hint, Toast.LENGTH_LONG).show();
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        final KioskManager.RootResult r =
                                KioskManager.deactivateWithRoot(MainActivity.this);
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                if (r.ok) {
                                    try {
                                        stopLockTask();
                                    } catch (Exception ignored) {
                                    }
                                    Toast.makeText(MainActivity.this,
                                            R.string.deactivate_ok, Toast.LENGTH_LONG).show();
                                } else {
                                    showDetail(R.string.deactivate_fail_title, r.output);
                                }
                                refresh();
                            }
                        });
                    }
                }).start();
            }
        });

        findViewById(R.id.btnDiag).setOnClickListener(new android.view.View.OnClickListener() {
            @Override
            public void onClick(android.view.View v) {
                Toast.makeText(MainActivity.this, R.string.working_hint, Toast.LENGTH_LONG).show();
                new Thread(new Runnable() {
                    @Override
                    public void run() {
                        final KioskManager.RootResult r =
                                KioskManager.diagnose(MainActivity.this);
                        runOnUiThread(new Runnable() {
                            @Override
                            public void run() {
                                showDetail(R.string.diag_title, r.output);
                            }
                        });
                    }
                }).start();
            }
        });

        findViewById(R.id.btnTestRest).setOnClickListener(new android.view.View.OnClickListener() {
            @Override
            public void onClick(android.view.View v) {
                if (!AppState.hasPin(MainActivity.this)) {
                    Toast.makeText(MainActivity.this, R.string.main_pin_missing,
                            Toast.LENGTH_LONG).show();
                    startActivity(new Intent(MainActivity.this, SettingsActivity.class));
                    return;
                }
                ReminderService.enterRestNow(MainActivity.this);
            }
        });

        findViewById(R.id.btnSettings).setOnClickListener(new android.view.View.OnClickListener() {
            @Override
            public void onClick(android.view.View v) {
                startActivity(new Intent(MainActivity.this, SettingsActivity.class));
            }
        });

        btnToggleService.setOnClickListener(new android.view.View.OnClickListener() {
            @Override
            public void onClick(android.view.View v) {
                if (ReminderService.isRunning()) {
                    ReminderService.stop(MainActivity.this);
                } else {
                    ReminderService.start(MainActivity.this);
                }
                refresh();
            }
        });

        ReminderService.start(this);
        requestNotificationPermission();
    }

    private void requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS},
                    REQ_NOTIFICATION);
        }
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == REQ_NOTIFICATION
                && (results.length == 0 || results[0] != PackageManager.PERMISSION_GRANTED)) {
            Toast.makeText(this, R.string.notification_permission_hint, Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        AppState.syncUsableNow(this);
        refresh();
        handler.post(refresher);
        if (AppState.isResting(this)) {
            Intent i = new Intent(this, RestLockActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
            try {
                startActivity(i);
            } catch (Exception ignored) {
            }
        }
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(refresher);
        super.onPause();
    }

    private void showDetail(int titleRes, String body) {
        new AlertDialog.Builder(this)
                .setTitle(titleRes)
                .setMessage(body)
                .setPositiveButton(R.string.dialog_close, null)
                .show();
    }

    private void refresh() {
        boolean owner = KioskManager.isDeviceOwner(this);
        statusOwner.setText(owner ? R.string.main_owner_on : R.string.main_owner_off);
        statusPin.setText(AppState.hasPin(this)
                ? R.string.main_pin_ready : R.string.main_pin_missing);
        btnActivate.setEnabled(!owner);
        btnActivate.setText(owner ? R.string.btn_activate_done : R.string.btn_activate);
        btnDeactivate.setEnabled(owner);
        btnToggleService.setText(ReminderService.isRunning()
                ? R.string.btn_service_on : R.string.btn_service_off);

        long ms;
        if (AppState.isResting(this)) {
            statusLabel.setText(R.string.main_status_resting);
            ms = AppState.remainingRestMs(this);
        } else {
            statusLabel.setText(R.string.main_status_waiting);
            ms = Math.max(0L, AppState.workMinutes(this) * 60000L - AppState.workElapsedMs(this));
        }
        long sec = (ms + 999L) / 1000L;
        statusTime.setText(String.format(Locale.US, "%02d:%02d", sec / 60, sec % 60));
        summaryText.setText(getString(R.string.main_summary_format,
                AppState.workMinutes(this), AppState.restSeconds(this)));
    }
}
