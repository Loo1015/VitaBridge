/*  Copyright (C) 2026 VitaBridge contributors

    This file is part of VitaBridge / Gadgetbridge.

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
package nodomain.freeyourgadget.gadgetbridge.service.devices.huawei;

import android.content.SharedPreferences;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventUpdatePreferences;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiConstants;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.DeviceConfig;
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.FitnessData;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.GetDeviceSwitchStatusRequest;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.GetDndLiftWristTypeRequest;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.GetHeartRateSwitchStatusRequest;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.GetScreenAutoLightRequest;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.GetSleepSwitchStatusRequest;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.GetSpo2SwitchStatusRequest;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.GetStressSwitchStatusRequest;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.Request;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SendDndAddRequest;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SendDndDeleteRequest;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SendGetDefaultSwitch;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SendOTASetAutoUpdate;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SendSetECGOpenRequest;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SendSleepBreathRequest;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SetActivateOnLiftRequest;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SetActivityReminderRequest;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SetDateFormatRequest;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SetLanguageSettingRequest;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SetNavigateOnRotateRequest;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SetNotificationRequest;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SetTimeZoneIdRequest;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SetTruSleepRequest;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SetWearLocationRequest;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SetWearMessagePushRequest;

/**
 * Encapsulates Huawei/Honor device-setting preservation on connect and live switch readback
 * via {@link GBDeviceEventUpdatePreferences}.
 */
public final class HuaweiSettingsSyncHelper {
    public static final String PREF_OVERWRITE_SETTINGS_ON_CONNECTION = "overwrite_settings_on_connection";

    private static final int[] HR_HIGH_ALERT_VALUES = {100, 110, 120, 130, 140, 150};
    private static final int[] HR_LOW_ALERT_VALUES = {40, 45, 50};
    private static final int[] SPO2_LOW_ALERT_VALUES = {75, 80, 85, 90};

    private HuaweiSettingsSyncHelper() {
    }

    public static boolean shouldOverwriteSettingsOnConnection(@Nullable GBDevice device) {
        if (device == null || device.getAddress() == null) {
            return false;
        }
        return GBApplication.getDeviceSpecificSharedPrefs(device.getAddress())
                .getBoolean(PREF_OVERWRITE_SETTINGS_ON_CONNECTION, false);
    }

    public static void addInitDndRequests(@NonNull HuaweiSupportProvider support, @NonNull List<Request> queue) {
        queue.add(new GetDndLiftWristTypeRequest(support));
        if (shouldOverwriteSettingsOnConnection(support.getDevice())) {
            queue.add(new SendDndDeleteRequest(support));
            queue.add(new SendDndAddRequest(support));
        }
    }

    public static void addInitReadbackRequests(@NonNull HuaweiSupportProvider support, @NonNull List<Request> queue) {
        // Coarse fallback first; exact switch status queries overwrite with live hardware state.
        queue.add(new SendGetDefaultSwitch(support));
        queue.add(new GetScreenAutoLightRequest(support));
        queue.add(new GetDeviceSwitchStatusRequest(support));
        queue.add(new GetHeartRateSwitchStatusRequest(support));
        queue.add(new GetSpo2SwitchStatusRequest(support));
        queue.add(new GetSleepSwitchStatusRequest(support));
        queue.add(new GetStressSwitchStatusRequest(support));
    }

    public static void addInitDevicePreferenceWriteRequests(@NonNull HuaweiSupportProvider support, @NonNull List<Request> queue) {
        // Always keep phone-driven non-destructive sync items.
        queue.add(new SetNotificationRequest(support));
        queue.add(new SetTimeZoneIdRequest(support));
        queue.add(new SetLanguageSettingRequest(support));

        if (shouldOverwriteSettingsOnConnection(support.getDevice())) {
            queue.add(new SetActivateOnLiftRequest(support));
            queue.add(new SetWearLocationRequest(support));
            queue.add(new SetNavigateOnRotateRequest(support));
            queue.add(new SetWearMessagePushRequest(support));
            queue.add(new SetDateFormatRequest(support));
            queue.add(new SetActivityReminderRequest(support, true));
            queue.add(new SetTruSleepRequest(support, true));
            queue.add(new SendSleepBreathRequest(support));
            queue.add(new SendOTASetAutoUpdate(support));
            queue.add(new SendSetECGOpenRequest(support));
        }
    }

    public static String mapThresholdToListPrefValue(boolean enabled, @Nullable Integer rawValue, int[] allowedNonZeroValues) {
        if (!enabled || rawValue == null || rawValue <= 0 || allowedNonZeroValues.length == 0) {
            return "0";
        }
        int best = allowedNonZeroValues[0];
        int bestDistance = Math.abs(rawValue - best);
        for (int i = 1; i < allowedNonZeroValues.length; i++) {
            int candidate = allowedNonZeroValues[i];
            int distance = Math.abs(rawValue - candidate);
            if (distance < bestDistance) {
                best = candidate;
                bestDistance = distance;
            }
        }
        return String.valueOf(best);
    }

    public static void applyDefaultSwitchResponse(
            @NonNull HuaweiSupportProvider support,
            @NonNull DeviceConfig.GetDefaultSwitch.Response response
    ) {
        if (response.errorCode != null || response.switchMask == null) {
            return;
        }
        SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(support.getDevice().getAddress());
        GBDeviceEventUpdatePreferences event = new GBDeviceEventUpdatePreferences();

        if (!prefs.contains(HuaweiConstants.PREF_HUAWEI_TRUSLEEP)) {
            event.withPreference(HuaweiConstants.PREF_HUAWEI_TRUSLEEP, response.sciSleepEnabled);
        }
        if (!prefs.contains(DeviceSettingsPreferenceConst.PREF_HEARTRATE_AUTOMATIC_ENABLE)) {
            event.withPreference(
                    DeviceSettingsPreferenceConst.PREF_HEARTRATE_AUTOMATIC_ENABLE,
                    response.autoHeartRateEnabled || response.continuousHeartRateEnabled
            );
        }
        if (!prefs.contains(HuaweiConstants.PREF_HUAWEI_HEART_RATE_REALTIME_MODE)) {
            event.withPreference(HuaweiConstants.PREF_HUAWEI_HEART_RATE_REALTIME_MODE, response.continuousHeartRateEnabled);
        }

        emitIfNonEmpty(support, event);
    }

    public static void applyScreenAutoLightResponse(
            @NonNull HuaweiSupportProvider support,
            @NonNull DeviceConfig.ScreenAutoLightSwitch.Response response
    ) {
        if (response.errorCode != null || response.enabled == null) {
            return;
        }
        GBDeviceEventUpdatePreferences event = new GBDeviceEventUpdatePreferences()
                .withPreference(DeviceSettingsPreferenceConst.PREF_LIFTWRIST_NOSHED, response.enabled);
        emitIfNonEmpty(support, event);
    }

    public static void applyDeviceSwitchStatusResponse(
            @NonNull HuaweiSupportProvider support,
            @NonNull DeviceConfig.DeviceSwitchStatus.Response response
    ) {
        if (response.errorCode != null) {
            return;
        }
        GBDeviceEventUpdatePreferences event = new GBDeviceEventUpdatePreferences();

        Boolean btDisconnect = response.getSwitchState(DeviceConfig.DeviceSwitchStatus.SWITCH_BT_DISCONNECTION_REMINDER);
        if (btDisconnect != null) {
            event.withPreference(DeviceSettingsPreferenceConst.PREF_DISCONNECTNOTIF_NOSHED, btDisconnect);
        }

        Boolean dnd = response.getSwitchState(DeviceConfig.DeviceSwitchStatus.SWITCH_DO_NOT_DISTURB);
        if (dnd != null) {
            if (!dnd) {
                event.withPreference(DeviceSettingsPreferenceConst.PREF_DO_NOT_DISTURB, DeviceSettingsPreferenceConst.PREF_DO_NOT_DISTURB_OFF);
            } else {
                SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(support.getDevice().getAddress());
                String current = prefs.getString(DeviceSettingsPreferenceConst.PREF_DO_NOT_DISTURB, DeviceSettingsPreferenceConst.PREF_DO_NOT_DISTURB_OFF);
                if (current == null || current.trim().isEmpty() || DeviceSettingsPreferenceConst.PREF_DO_NOT_DISTURB_OFF.equals(current)) {
                    event.withPreference(DeviceSettingsPreferenceConst.PREF_DO_NOT_DISTURB, "automatic");
                }
            }
        }

        emitIfNonEmpty(support, event);
    }

    public static void applyHeartRateSwitchStatusResponse(
            @NonNull HuaweiSupportProvider support,
            @NonNull FitnessData.HeartRateSwitchStatus.Response response
    ) {
        if (response.errorCode != null) {
            return;
        }
        GBDeviceEventUpdatePreferences event = new GBDeviceEventUpdatePreferences();

        if (response.autoMeasureEnabled != null || response.continueMeasureEnabled != null) {
            boolean autoOn = Boolean.TRUE.equals(response.autoMeasureEnabled)
                    || Boolean.TRUE.equals(response.continueMeasureEnabled);
            event.withPreference(DeviceSettingsPreferenceConst.PREF_HEARTRATE_AUTOMATIC_ENABLE, autoOn);
        }
        if (response.continueMeasureEnabled != null) {
            event.withPreference(HuaweiConstants.PREF_HUAWEI_HEART_RATE_REALTIME_MODE, response.continueMeasureEnabled);
        }
        if (response.raiseRemindEnabled != null) {
            event.withPreference(
                    HuaweiConstants.PREF_HUAWEI_HEART_RATE_HIGH_ALERT,
                    mapThresholdToListPrefValue(response.raiseRemindEnabled, response.raiseRemindValue, HR_HIGH_ALERT_VALUES)
            );
        }
        if (response.downRemindEnabled != null) {
            event.withPreference(
                    HuaweiConstants.PREF_HUAWEI_HEART_RATE_LOW_ALERT,
                    mapThresholdToListPrefValue(response.downRemindEnabled, response.downRemindValue, HR_LOW_ALERT_VALUES)
            );
        }

        emitIfNonEmpty(support, event);
    }

    public static void applySpo2SwitchStatusResponse(
            @NonNull HuaweiSupportProvider support,
            @NonNull FitnessData.Spo2SwitchStatus.Response response
    ) {
        if (response.errorCode != null) {
            return;
        }
        GBDeviceEventUpdatePreferences event = new GBDeviceEventUpdatePreferences();

        if (response.periodicSpo2MeasureEnabled != null) {
            event.withPreference(DeviceSettingsPreferenceConst.PREF_SPO_AUTOMATIC_ENABLE, response.periodicSpo2MeasureEnabled);
        }
        if (response.spo2DownRemindEnabled != null) {
            event.withPreference(
                    HuaweiConstants.PREF_HUAWEI_SPO_LOW_ALERT,
                    mapThresholdToListPrefValue(response.spo2DownRemindEnabled, response.spo2DownRemindValue, SPO2_LOW_ALERT_VALUES)
            );
        }

        emitIfNonEmpty(support, event);
    }

    public static void applySleepSwitchStatusResponse(
            @NonNull HuaweiSupportProvider support,
            @NonNull FitnessData.SleepSwitchStatus.Response response
    ) {
        if (response.errorCode != null || response.sleepMonitoringEnabled == null) {
            return;
        }
        GBDeviceEventUpdatePreferences event = new GBDeviceEventUpdatePreferences()
                .withPreference(HuaweiConstants.PREF_HUAWEI_TRUSLEEP, response.sleepMonitoringEnabled);
        emitIfNonEmpty(support, event);
    }

    public static void applyStressSwitchStatusResponse(
            @NonNull HuaweiSupportProvider support,
            @NonNull FitnessData.StressSwitchStatus.Response response
    ) {
        if (response.errorCode != null || response.stressMonitoringEnabled == null) {
            return;
        }
        GBDeviceEventUpdatePreferences event = new GBDeviceEventUpdatePreferences()
                .withPreference(HuaweiConstants.PREF_HUAWEI_STRESS_SWITCH, response.stressMonitoringEnabled);
        emitIfNonEmpty(support, event);
    }

    private static void emitIfNonEmpty(
            @NonNull HuaweiSupportProvider support,
            @NonNull GBDeviceEventUpdatePreferences event
    ) {
        if (!event.preferences.isEmpty()) {
            support.evaluateGBDeviceEvent(event);
        }
    }
}
