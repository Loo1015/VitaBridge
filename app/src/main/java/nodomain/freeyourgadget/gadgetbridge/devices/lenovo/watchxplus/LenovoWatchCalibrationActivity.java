/*  Copyright (C) 2019-2024 mamucho, mkusnierz

    This file is part of Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.devices.lenovo.watchxplus;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.NumberPicker;
import android.widget.TextView;

import java.util.Arrays;
import java.util.List;

import androidx.annotation.NonNull;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractGBActivity;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeAnalogDialView;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSubPageChrome;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode;

public class LenovoWatchCalibrationActivity extends AbstractGBActivity {

    private static final String STATE_DEVICE = "stateDevice";
    private static final String STATE_SELECTED_HAND = "selected_hand";
    private GBDevice device;

    private NumberPicker pickerHour, pickerMinute, pickerSecond;
    private int selectedHandIndex = 0;
    private VitaBridgeAnalogDialView dialView;
    private TextView readoutView;
    private TextView stepValView;
    private ViewGroup handSeg;
    private List<TextView> handButtons;

    private Handler handler;
    private Runnable holdCalibration;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_watchxplus_calibration);

        pickerHour = findViewById(R.id.np_hour);
        pickerMinute = findViewById(R.id.np_minute);
        pickerSecond = findViewById(R.id.np_second);

        pickerHour.setMinValue(1);
        pickerHour.setMaxValue(12);
        pickerHour.setValue(12);
        pickerMinute.setMinValue(0);
        pickerMinute.setMaxValue(59);
        pickerMinute.setValue(0);
        pickerSecond.setMinValue(0);
        pickerSecond.setMaxValue(59);
        pickerSecond.setValue(0);

        handler = new Handler();
        holdCalibration = new Runnable() {
            @Override
            public void run() {
                LocalBroadcastManager.getInstance(getApplicationContext()).sendBroadcast(new Intent(LenovoWatchConstants.ACTION_CALIBRATION_HOLD));
                handler.postDelayed(this, 10000);
            }
        };

        Intent intent = getIntent();
        device = intent.getParcelableExtra(GBDevice.EXTRA_DEVICE);
        if (device == null && savedInstanceState != null) {
            device = savedInstanceState.getParcelable(STATE_DEVICE);
        }
        if (device == null) {
            finish();
            return;
        }

        if (VitaBridgeUiMode.isEnabled()) {
            VitaBridgeSubPageChrome.wrap(
                    this,
                    getString(R.string.vb_v2_cal_title),
                    device.getAliasOrName()
            );
            setupVitaBridgeDialControls();
        }

        final Button btCalibrate = findViewById(R.id.watch9_bt_calibrate);
        btCalibrate.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                btCalibrate.setEnabled(false);
                handler.removeCallbacks(holdCalibration);
                Intent calibrationData = new Intent(LenovoWatchConstants.ACTION_CALIBRATION_SEND);
                calibrationData.putExtra(LenovoWatchConstants.VALUE_CALIBRATION_HOUR, pickerHour.getValue());
                calibrationData.putExtra(LenovoWatchConstants.VALUE_CALIBRATION_MINUTE, pickerMinute.getValue());
                calibrationData.putExtra(LenovoWatchConstants.VALUE_CALIBRATION_SECOND, pickerSecond.getValue());
                LocalBroadcastManager.getInstance(getApplicationContext()).sendBroadcast(calibrationData);
                finish();
            }
        });
    }

    private void setupVitaBridgeDialControls() {
        dialView = findViewById(R.id.vb_cal_dial_view);
        readoutView = findViewById(R.id.vb_cal_readout);
        stepValView = findViewById(R.id.vb_cal_step_val);
        handSeg = findViewById(R.id.vb_cal_hand_seg);
        TextView btnH = findViewById(R.id.vb_cal_hand_h);
        TextView btnM = findViewById(R.id.vb_cal_hand_m);
        TextView btnS = findViewById(R.id.vb_cal_hand_s);
        if (dialView == null || handSeg == null || btnH == null || btnM == null || btnS == null) {
            return;
        }
        handButtons = Arrays.asList(btnH, btnM, btnS);
        for (int i = 0; i < handButtons.size(); i++) {
            final int idx = i;
            handButtons.get(i).setOnClickListener(v -> {
                selectedHandIndex = idx;
                syncDialViews();
            });
        }
        bindStepButton(R.id.vb_cal_step_m10, -10);
        bindStepButton(R.id.vb_cal_step_m1, -1);
        bindStepButton(R.id.vb_cal_step_p1, 1);
        bindStepButton(R.id.vb_cal_step_p10, 10);
        syncDialViews();
    }

    private void bindStepButton(int id, int delta) {
        View btn = findViewById(id);
        if (btn == null) return;
        btn.setOnClickListener(v -> {
            NumberPicker target = activePicker();
            int min = target.getMinValue();
            int max = target.getMaxValue();
            int span = max - min + 1;
            int next = min + (((target.getValue() - min + delta) % span) + span) % span;
            target.setValue(next);
            syncDialViews();
        });
    }

    private NumberPicker activePicker() {
        if (selectedHandIndex == 1) return pickerMinute;
        if (selectedHandIndex == 2) return pickerSecond;
        return pickerHour;
    }

    private void syncDialViews() {
        int h = pickerHour.getValue();
        int m = pickerMinute.getValue();
        int s = pickerSecond.getValue();
        if (dialView != null) {
            dialView.setTime(h, m, s);
        }
        if (readoutView != null) {
            readoutView.setText(getString(R.string.vb_v2_cal_readout, h, m, s));
        }
        if (stepValView != null) {
            stepValView.setText(String.format(java.util.Locale.US, "%02d", activePicker().getValue()));
        }
        if (handSeg != null && handButtons != null) {
            VitaBridgeSubPageChrome.styleSegmentedTrack(handSeg, handButtons, selectedHandIndex);
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putParcelable(STATE_DEVICE, device);
        outState.putInt(STATE_SELECTED_HAND, selectedHandIndex);
    }

    @Override
    protected void onRestoreInstanceState(Bundle savedInstanceState) {
        super.onRestoreInstanceState(savedInstanceState);
        device = savedInstanceState.getParcelable(STATE_DEVICE);
        selectedHandIndex = savedInstanceState.getInt(STATE_SELECTED_HAND, 0);
        if (VitaBridgeUiMode.isEnabled()) {
            syncDialViews();
        }
    }

    @Override
    protected void onStart() {
        super.onStart();
        Intent calibration = new Intent(LenovoWatchConstants.ACTION_CALIBRATION);
        calibration.putExtra(LenovoWatchConstants.ACTION_ENABLE, true);
        LocalBroadcastManager.getInstance(getApplicationContext()).sendBroadcast(calibration);
        handler.postDelayed(holdCalibration, 1000);
    }

    @Override
    protected void onStop() {
        super.onStop();
        Intent calibration = new Intent(LenovoWatchConstants.ACTION_CALIBRATION);
        calibration.putExtra(LenovoWatchConstants.ACTION_ENABLE, false);
        LocalBroadcastManager.getInstance(getApplicationContext()).sendBroadcast(calibration);
        handler.removeCallbacks(holdCalibration);
    }
}
