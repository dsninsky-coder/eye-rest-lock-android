package com.dsninsky.eyerestlock;

import android.app.Activity;
import android.os.Bundle;
import android.os.Handler;
import android.view.KeyEvent;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.Locale;

public class RestLockActivity extends Activity {
    private final Handler handler = new Handler();
    private final Runnable refresher = new Runnable() {
        @Override
        public void run() {
            refresh();
            handler.postDelayed(this, 250L);
        }
    };

    private TextView remainingText;
    private TextView pinError;
    private ProgressBar progress;
    private EditText pinInput;
    private Button unlockBtn;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN
                | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_SECURE);
        applyImmersive();
        setContentView(R.layout.activity_rest_lock);

        remainingText = findViewById(R.id.restRemaining);
        pinError = findViewById(R.id.restPinError);
        progress = findViewById(R.id.restProgress);
        pinInput = findViewById(R.id.restPinInput);
        unlockBtn = findViewById(R.id.btnUnlock);

        findViewById(R.id.restOwnerHint).setVisibility(
                KioskManager.isDeviceOwner(this) ? View.GONE : View.VISIBLE);

        unlockBtn.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                attemptUnlock();
            }
        });
        pinInput.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_DONE) {
                    attemptUnlock();
                    return true;
                }
                return false;
            }
        });

        KioskManager.enterKiosk(this);
    }

    private void applyImmersive() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyImmersive();
        KioskManager.enterKiosk(this);
        handler.removeCallbacks(refresher);
        handler.post(refresher);
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(refresher);
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        // Intentionally blocked: kiosk lock must not be dismissed by Back.
    }

    private void refresh() {
        long ms = AppState.remainingRestMs(this);
        if (ms <= 0L) {
            finishRest();
            return;
        }
        long sec = (ms + 999L) / 1000L;
        remainingText.setText(String.format(Locale.US, "%02d:%02d", sec / 60, sec % 60));
        int total = AppState.restTotalSeconds(this);
        progress.setMax(total);
        progress.setProgress((int) Math.min(total, sec));

        int cooldown = AppState.pinLockRemainingSeconds(this);
        if (cooldown > 0) {
            unlockBtn.setEnabled(false);
            pinError.setText(getString(R.string.rest_pin_cooldown, cooldown));
        } else {
            unlockBtn.setEnabled(true);
        }
    }

    private void attemptUnlock() {
        int cooldown = AppState.pinLockRemainingSeconds(this);
        if (cooldown > 0) {
            return;
        }
        String pin = pinInput.getText().toString().trim();
        if (AppState.verifyPin(this, pin)) {
            AppState.clearPinFailure(this);
            finishRest();
            return;
        }
        AppState.notePinFailure(this);
        pinInput.setText("");
        pinError.setText(R.string.rest_pin_wrong);
        refresh();
    }

    private void finishRest() {
        AppState.resetToIdle(this);
        KioskManager.exitKiosk(this);
        ReminderService.refreshSchedule(this);
        finish();
    }
}
