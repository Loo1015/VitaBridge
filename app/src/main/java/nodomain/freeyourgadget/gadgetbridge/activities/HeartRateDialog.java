/*  Copyright (C) 2021-2024 Petr Vaněk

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
package nodomain.freeyourgadget.gadgetbridge.activities;

import android.app.Dialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RelativeLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.Serializable;
import java.util.Objects;

import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService;
import nodomain.freeyourgadget.gadgetbridge.model.HeartRateSample;
import nodomain.freeyourgadget.gadgetbridge.model.Spo2Sample;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeStatusLampView;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode;

public class HeartRateDialog extends Dialog {
    private final GBDevice device;

    protected static final Logger LOG = LoggerFactory.getLogger(HeartRateDialog.class);
    LinearLayout heart_rate_dialog_results_layout;
    RelativeLayout heart_rate_dialog_loading_layout;

    TextView heart_rate_widget_hr_value;
    TextView heart_rate_widget_spo2_value;
    TextView heart_rate_widget_pressure_value;

    LinearLayout heart_rate_hr;
    LinearLayout heart_rate_spo2;
    LinearLayout heart_rate_pressure;

    TextView heart_rate_dialog_label;
    @Nullable
    private VitaBridgeStatusLampView statusLamp;
    private boolean cleanedUp = false;

    final BroadcastReceiver mReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            switch (Objects.requireNonNull(intent.getAction())) {
                case DeviceService.ACTION_REALTIME_SAMPLES:
                    final GBDevice incomingDevice = intent.getParcelableExtra(GBDevice.EXTRA_DEVICE);
                    if (device.equals(incomingDevice)) {
                        setMeasurementResults(intent.getSerializableExtra(DeviceService.EXTRA_REALTIME_SAMPLE));
                    }
                    break;
                default:
                    LOG.info("ignoring intent action {}", intent.getAction());
                    break;
            }
        }
    };

    /** Which measurement the dialog is waiting for, so it shows the matching result. */
    public enum Measurement {
        HEART_RATE,
        SPO2,
    }

    private final Measurement measurement;

    public HeartRateDialog(final GBDevice device, @NonNull Context context) {
        this(device, context, Measurement.HEART_RATE);
    }

    public HeartRateDialog(final GBDevice device, @NonNull Context context, @NonNull Measurement measurement) {
        super(context);
        this.device = device;
        this.measurement = measurement;
    }

    private void setMeasurementResults(Serializable result) {
        heart_rate_dialog_results_layout.setVisibility(View.VISIBLE);
        heart_rate_dialog_loading_layout.setVisibility(View.GONE);
        heart_rate_dialog_label.setText(getContext().getString(R.string.heart_rate_result));

        if (VitaBridgeUiMode.isEnabled() && statusLamp != null) {
            statusLamp.setLamp(
                    VitaBridgeStatusLampView.Kind.OK,
                    getContext().getString(R.string.vb_core_ui_hr_result_status),
                    false
            );
        }

        int heartRate = 0;
        if (result instanceof ActivitySample) {
            ActivitySample sample = (ActivitySample) result;
            heartRate = sample.getHeartRate();
        }
        if (result instanceof HeartRateSample) {
            HeartRateSample sample = (HeartRateSample) result;
            heartRate = sample.getHeartRate();
        }
        if (HeartRateUtils.getInstance().isValidHeartRateValue(heartRate)) {
            heart_rate_hr.setVisibility(View.VISIBLE);
            heart_rate_widget_hr_value.setText(String.valueOf(heartRate));
        }

        if (result instanceof Spo2Sample) {
            final int spo2 = ((Spo2Sample) result).getSpo2();
            if (spo2 > 0) {
                heart_rate_spo2.setVisibility(View.VISIBLE);
                heart_rate_widget_spo2_value.setText(String.valueOf(spo2));
            }
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        if (VitaBridgeUiMode.isEnabled()) {
            requestWindowFeature(Window.FEATURE_NO_TITLE);
        }
        super.onCreate(savedInstanceState);

        IntentFilter filter = new IntentFilter();
        filter.addAction(DeviceService.ACTION_REALTIME_SAMPLES);
        LocalBroadcastManager.getInstance(getContext()).registerReceiver(mReceiver, filter);

        setContentView(R.layout.heart_rate_dialog);
        heart_rate_dialog_results_layout = findViewById(R.id.heart_rate_dialog_results_layout);
        heart_rate_dialog_loading_layout = findViewById(R.id.heart_rate_dialog_loading_layout);

        heart_rate_hr = findViewById(R.id.heart_rate_measurements1);
        heart_rate_spo2 = findViewById(R.id.heart_rate_measurements2);
        heart_rate_pressure = findViewById(R.id.heart_rate_measurements3);

        TextView heart_rate_widget_hr_title = heart_rate_hr.findViewById(R.id.generic_widget_title);
        TextView heart_rate_widget_spo2_title = heart_rate_spo2.findViewById(R.id.generic_widget_title);
        TextView heart_rate_widget_pressure_title = heart_rate_pressure.findViewById(R.id.generic_widget_title);

        heart_rate_widget_hr_value = heart_rate_hr.findViewById(R.id.generic_widget_value);
        heart_rate_widget_spo2_value = heart_rate_spo2.findViewById(R.id.generic_widget_value);
        heart_rate_widget_pressure_value = heart_rate_pressure.findViewById(R.id.generic_widget_value);

        ImageView heart_rate_widget_hr_icon = heart_rate_hr.findViewById(R.id.generic_widget_icon);
        ImageView heart_rate_widget_spo2_icon = heart_rate_spo2.findViewById(R.id.generic_widget_icon);
        ImageView heart_rate_widget_pressure_icon = heart_rate_pressure.findViewById(R.id.generic_widget_icon);

        heart_rate_widget_hr_icon.setImageResource(R.drawable.ic_heart);
        heart_rate_widget_spo2_icon.setImageResource(R.drawable.ic_spo2);
        heart_rate_widget_pressure_icon.setImageResource(R.drawable.ic_heartrate);

        heart_rate_hr.setVisibility(measurement == Measurement.HEART_RATE ? View.VISIBLE : View.GONE);
        heart_rate_spo2.setVisibility(View.GONE);
        heart_rate_pressure.setVisibility(View.GONE);

        heart_rate_widget_hr_title.setText(R.string.heart_rate);
        heart_rate_widget_spo2_title.setText(R.string.menuitem_spo2);
        heart_rate_widget_pressure_title.setText(R.string.blood_pressure);

        heart_rate_dialog_label = findViewById(R.id.heart_rate_dialog_title);
        heart_rate_dialog_results_layout.setVisibility(View.GONE);
        heart_rate_dialog_loading_layout.setVisibility(View.VISIBLE);

        if (VitaBridgeUiMode.isEnabled()) {
            final ImageView headerIcon = findViewById(R.id.vb_hr_dialog_icon);
            if (headerIcon != null) {
                if (measurement == Measurement.SPO2) {
                    headerIcon.setImageResource(R.drawable.ic_spo2);
                    headerIcon.setColorFilter(ContextCompat.getColor(getContext(), R.color.vb_sky));
                } else {
                    headerIcon.setImageResource(R.drawable.ic_vb_heart);
                    headerIcon.setColorFilter(ContextCompat.getColor(getContext(), R.color.vb_coral));
                }
            }
            final TextView subtitle = findViewById(R.id.vb_hr_dialog_subtitle);
            if (subtitle != null) {
                final String deviceName = device != null ? device.getAliasOrName() : null;
                if (deviceName == null || deviceName.trim().isEmpty()) {
                    subtitle.setVisibility(View.GONE);
                } else {
                    subtitle.setText(deviceName);
                    subtitle.setVisibility(View.VISIBLE);
                }
            }
            statusLamp = findViewById(R.id.vb_hr_dialog_status_lamp);
            if (statusLamp != null) {
                statusLamp.setLamp(
                        VitaBridgeStatusLampView.Kind.ACTIVE,
                        getContext().getString(R.string.vb_core_ui_hr_measuring_status),
                        false
                );
            }
            final View closeButton = findViewById(R.id.vb_hr_dialog_close_btn);
            if (closeButton != null) {
                closeButton.setOnClickListener(v -> cancel());
            }
        }

        if (measurement == Measurement.HEART_RATE && device.getDeviceCoordinator().supportsLiveOnlyHeartRateDisplay(device)) {
            GBApplication.deviceService(device).onEnableRealtimeHeartRateMeasurement(true);
        }

        setOnCancelListener(dialogInterface -> cleanup());
        setOnDismissListener(dialogInterface -> cleanup());
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (VitaBridgeUiMode.isEnabled()) {
            final Window window = getWindow();
            if (window != null) {
                window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
                window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
                window.setDimAmount(0.36f);
                window.setWindowAnimations(R.style.Animation_VitaBridge_Dialog);
                final int screenWidthDp = getContext().getResources().getConfiguration().screenWidthDp;
                final int cardWidthDp = Math.max(1, Math.min(400, screenWidthDp - 48));
                window.setLayout(VitaBridgeUiMode.dp(getContext(), cardWidthDp + 16), ViewGroup.LayoutParams.WRAP_CONTENT);
            }
        }
    }

    private void cleanup() {
        if (cleanedUp) {
            return;
        }
        cleanedUp = true;
        if (device.getDeviceCoordinator().supportsLiveOnlyHeartRateDisplay(device)) {
            GBApplication.deviceService(device).onEnableRealtimeHeartRateMeasurement(false);
        }
        try {
            LocalBroadcastManager.getInstance(getContext()).unregisterReceiver(mReceiver);
        } catch (IllegalArgumentException ignored) {
        }
    }
}
