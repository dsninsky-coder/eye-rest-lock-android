package com.dsninsky.eyerestlock;

import android.app.Activity;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

public class SettingsActivity extends Activity {
    private boolean firstPin;
    private LinearLayout firstPinBox;
    private TextView labelCurrentPin;
    private EditText etCurrentPin;
    private EditText etFirstPin;
    private EditText etFirstPinConfirm;
    private EditText etWorkMin;
    private EditText etRestSec;
    private EditText etNewPin;
    private EditText etNewPinConfirm;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_settings);

        firstPin = !AppState.hasPin(this);
        firstPinBox = findViewById(R.id.firstPinBox);
        labelCurrentPin = findViewById(R.id.labelCurrentPin);
        etCurrentPin = findViewById(R.id.etCurrentPin);
        etFirstPin = findViewById(R.id.etFirstPin);
        etFirstPinConfirm = findViewById(R.id.etFirstPinConfirm);
        etWorkMin = findViewById(R.id.etWorkMin);
        etRestSec = findViewById(R.id.etRestSec);
        etNewPin = findViewById(R.id.etNewPin);
        etNewPinConfirm = findViewById(R.id.etNewPinConfirm);

        firstPinBox.setVisibility(firstPin ? View.VISIBLE : View.GONE);
        labelCurrentPin.setVisibility(firstPin ? View.GONE : View.VISIBLE);
        etCurrentPin.setVisibility(firstPin ? View.GONE : View.VISIBLE);
        etWorkMin.setText(String.valueOf(AppState.workMinutes(this)));
        etRestSec.setText(String.valueOf(AppState.restSeconds(this)));

        findViewById(R.id.btnSave).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                save();
            }
        });
        findViewById(R.id.btnCancel).setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                finish();
            }
        });
    }

    private void save() {
        int work;
        int rest;
        try {
            work = Integer.parseInt(etWorkMin.getText().toString().trim());
            rest = Integer.parseInt(etRestSec.getText().toString().trim());
        } catch (NumberFormatException e) {
            Toast.makeText(this, R.string.pin_invalid, Toast.LENGTH_SHORT).show();
            return;
        }
        if (work < 1 || work > 240 || rest < 10 || rest > 600) {
            Toast.makeText(this, R.string.pin_invalid, Toast.LENGTH_SHORT).show();
            return;
        }

        if (firstPin) {
            String pin = etFirstPin.getText().toString().trim();
            String confirm = etFirstPinConfirm.getText().toString().trim();
            if (!validPinFormat(pin) || !pin.equals(confirm)) {
                Toast.makeText(this,
                        pin.equals(confirm) ? R.string.pin_invalid : R.string.pin_mismatch,
                        Toast.LENGTH_SHORT).show();
                return;
            }
            AppState.setPin(this, pin);
        } else {
            String current = etCurrentPin.getText().toString().trim();
            if (!AppState.verifyPin(this, current)) {
                Toast.makeText(this, R.string.pin_required, Toast.LENGTH_SHORT).show();
                return;
            }
            String next = etNewPin.getText().toString().trim();
            if (next.length() > 0) {
                String confirm = etNewPinConfirm.getText().toString().trim();
                if (!validPinFormat(next) || !next.equals(confirm)) {
                    Toast.makeText(this,
                            next.equals(confirm) ? R.string.pin_invalid : R.string.pin_mismatch,
                            Toast.LENGTH_SHORT).show();
                    return;
                }
                AppState.setPin(this, next);
            }
        }

        AppState.saveSettings(this, work, rest);
        if (!AppState.isResting(this)) {
            AppState.resetToIdle(this);
        }
        ReminderService.refreshSchedule(this);
        Toast.makeText(this, R.string.saved_ok, Toast.LENGTH_SHORT).show();
        finish();
    }

    private boolean validPinFormat(String pin) {
        if (pin.length() < 4 || pin.length() > 8) {
            return false;
        }
        for (int i = 0; i < pin.length(); i++) {
            char ch = pin.charAt(i);
            if (ch < '0' || ch > '9') {
                return false;
            }
        }
        return true;
    }
}
