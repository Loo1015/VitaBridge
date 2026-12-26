/*  Copyright (C) 2015-2024 Andreas Shimokawa, Daniele Gobbetti, José Rebelo,
    Petr Vaněk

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
package nodomain.freeyourgadget.gadgetbridge.deviceevents;


import android.app.Notification;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.AsyncTask;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.core.app.NotificationCompat;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.text.DateFormat;
import java.util.GregorianCalendar;
import java.util.Locale;

import nodomain.freeyourgadget.gadgetbridge.BuildConfig;
import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.GBEnvironment;
import nodomain.freeyourgadget.gadgetbridge.R;
import nodomain.freeyourgadget.gadgetbridge.activities.BatteryInfoActivity;
import nodomain.freeyourgadget.gadgetbridge.database.DBAccess;
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler;
import nodomain.freeyourgadget.gadgetbridge.devices.BatteryLevelProvider;
import nodomain.freeyourgadget.gadgetbridge.devices.BatteryVoltageSampleProvider;
import nodomain.freeyourgadget.gadgetbridge.entities.BatteryLevel;
import nodomain.freeyourgadget.gadgetbridge.entities.BatteryVoltageSample;
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.BatteryConfig;
import nodomain.freeyourgadget.gadgetbridge.model.BatteryState;
import nodomain.freeyourgadget.gadgetbridge.util.GB;
import nodomain.freeyourgadget.gadgetbridge.util.preferences.DevicePrefs;

public class GBDeviceEventBatteryInfo extends GBDeviceEvent {
    private static final Logger LOG = LoggerFactory.getLogger(GBDeviceEventBatteryInfo.class);

    private static final String PREFS_BATTERY_ALERT_LATCH = "vitabridge_battery_alert_latch";
    private static final int FALLBACK_NOTIFICATION_ID = 0x41000001;
    private static final int HYSTERESIS_MARGIN = 2;

    @VisibleForTesting
    static boolean allowNotificationsInLocalTestForTest = false;

    public GregorianCalendar lastChargeTime = null;
    public BatteryState state = BatteryState.UNKNOWN;
    public int batteryIndex = 0;
    public int level = 50;
    public int numCharges = -1;
    public float voltage = -1f;

    public boolean extendedInfoAvailable() {
        return numCharges != -1 && lastChargeTime != null;
    }

    @NonNull
    @Override
    public String toString() {
        return super.toString() +
                "index: " + batteryIndex +
                ", state: " + state +
                ", level: " + level;
    }

    protected void setDeviceValues(final GBDevice device) {
        device.setBatteryLevel(this.level, this.batteryIndex);
        device.setBatteryState(this.state, this.batteryIndex);
        device.setBatteryVoltage(this.voltage, this.batteryIndex);
    }

    @Override
    public void evaluate(@NonNull final Context context, @NonNull final GBDevice device) {
        if ((level < 0 || level > 100) && level != GBDevice.BATTERY_UNKNOWN) {
            LOG.error("Battery level must be within range 0-100: {}", level);
            return;
        }

        setDeviceValues(device);

        final int effectiveLevel = device.getBatteryLevel(batteryIndex);
        final BatteryState effectiveState = device.getBatteryState(batteryIndex);

        final DevicePrefs devicePrefs = GBApplication.getDevicePrefs(device);
        final BatteryConfig batteryConfig = device.getDeviceCoordinator().getBatteryConfig(device)[batteryIndex];
        final int lowThreshold = devicePrefs.getBatteryNotifyLowThreshold(batteryConfig);
        final int fullThreshold = devicePrefs.getBatteryNotifyFullThreshold(batteryConfig);
        final int notificationSignal = shouldHaveNotification(devicePrefs, device, batteryIndex);

        if (this.level != GBDevice.BATTERY_UNKNOWN) {
            //noinspection unchecked
            new StoreDataTask(context, device, this).executeOnExecutor(AsyncTask.THREAD_POOL_EXECUTOR);
        }

        if ((effectiveLevel != GBDevice.BATTERY_UNKNOWN && effectiveLevel > lowThreshold + HYSTERESIS_MARGIN)
                || effectiveState == BatteryState.BATTERY_CHARGING
                || effectiveState == BatteryState.BATTERY_CHARGING_FULL
                || (effectiveLevel == GBDevice.BATTERY_UNKNOWN && effectiveState == BatteryState.BATTERY_NORMAL)) {
            setLowAlerted(context, device, batteryIndex, false);
        }

        if ((effectiveState != BatteryState.BATTERY_CHARGING && effectiveState != BatteryState.BATTERY_CHARGING_FULL)
                || (effectiveLevel != GBDevice.BATTERY_UNKNOWN && effectiveLevel < fullThreshold - HYSTERESIS_MARGIN)) {
            setFullAlerted(context, device, batteryIndex, false);
        }

        if (notificationSignal < 0) {
            if (!isLowAlerted(context, device, batteryIndex)) {
                if (effectiveLevel == GBDevice.BATTERY_UNKNOWN) {
                    updateBatteryLowNotification(
                            context.getString(R.string.notif_battery_low, device.getAliasOrName()),
                            this.extendedInfoAvailable() ?
                                    context.getString(R.string.notif_battery_low_extended, device.getAliasOrName(),
                                            context.getString(R.string.notif_battery_low_bigtext_last_charge_time, DateFormat.getDateTimeInstance().format(this.lastChargeTime.getTime())) +
                                                    context.getString(R.string.notif_battery_low_bigtext_number_of_charges, String.valueOf(this.numCharges)))
                                    : "",
                            context, device, batteryIndex);
                } else {
                    updateBatteryLowNotification(
                            context.getString(R.string.notif_battery_low_percent, device.getAliasOrName(), String.valueOf(effectiveLevel)),
                            this.extendedInfoAvailable() ?
                                    context.getString(R.string.notif_battery_low_percent, device.getAliasOrName(), String.valueOf(effectiveLevel)) + "\n" +
                                            context.getString(R.string.notif_battery_low_bigtext_last_charge_time, DateFormat.getDateTimeInstance().format(this.lastChargeTime.getTime())) +
                                            context.getString(R.string.notif_battery_low_bigtext_number_of_charges, String.valueOf(this.numCharges))
                                    : "",
                            context, device, batteryIndex);
                }
                setLowAlerted(context, device, batteryIndex, true);
            }
        } else if (notificationSignal > 0) {
            if (!isFullAlerted(context, device, batteryIndex)) {
                updateBatteryFullNotification(context, device, batteryIndex);
                setFullAlerted(context, device, batteryIndex, true);
            }
        } else {
            removeIfNoBatteryNotifying(context, device);
        }

        device.sendDeviceUpdateIntent(context);
    }

    private static void removeIfNoBatteryNotifying(final Context context,
                                                   final GBDevice device) {
        boolean activeNotification = false;

        final DevicePrefs devicePrefs = GBApplication.getDevicePrefs(device);
        final int batteryCount = device.getDeviceCoordinator().getBatteryCount(device);

        for (int batteryIndex = 0; batteryIndex < batteryCount; batteryIndex++) {
            if (shouldHaveNotification(devicePrefs, device, batteryIndex) != 0) {
                activeNotification = true;
                break;
            }
        }

        if (!activeNotification) {
            GB.removeNotification(getNotificationId(device), context);
        }
    }

    /**
     * 判断当前这次电量上报是否值得真正弹出低电量提醒。
     * 同一低电量区间内每掉 1% 不应重复提醒，只在以下情况提醒：
     * - 首次连接（上一次电量未知）时就已经低电量；
     * - 本次从阈值以上跨入阈值以下。
     * 电量回升到阈值以上时通知会被移除，因此下次跨阈值会再次提醒。
     */
    static boolean shouldNotifyLow(final int previousLevel, final int level, final int lowThreshold) {
        if (previousLevel == GBDevice.BATTERY_UNKNOWN) {
            return true;
        }
        if (level == GBDevice.BATTERY_UNKNOWN) {
            return false;
        }
        return previousLevel > lowThreshold && level <= lowThreshold;
    }

    /**
     * Returns 1 if the battery index should have a full battery notification, -1 if it should have a low battery
     * notification, 0 if there should be no notification.
     */
    private static int shouldHaveNotification(final DevicePrefs devicePrefs,
                                              final GBDevice device,
                                              final int batteryIndex) {
        final BatteryConfig batteryConfig = device.getDeviceCoordinator().getBatteryConfig(device)[batteryIndex];
        final int level = device.getBatteryLevel(batteryIndex);
        final BatteryState state = device.getBatteryState(batteryIndex);
        if (level == GBDevice.BATTERY_UNKNOWN) {
            if (devicePrefs.getBatteryNotifyLowEnabled(batteryConfig) && BatteryState.BATTERY_LOW.equals(state)) {
                return -1;
            } else if (devicePrefs.getBatteryNotifyFullEnabled(batteryConfig) && BatteryState.BATTERY_CHARGING_FULL.equals(state)) {
                return 1;
            }
        } else {
            final boolean batteryNotifyLowEnabled = devicePrefs.getBatteryNotifyLowEnabled(batteryConfig);
            final boolean isBatteryLow = level <= devicePrefs.getBatteryNotifyLowThreshold(batteryConfig) &&
                    (BatteryState.BATTERY_LOW.equals(state) || BatteryState.BATTERY_NORMAL.equals(state) || BatteryState.UNKNOWN.equals(state));

            final boolean batteryNotifyFullEnabled = devicePrefs.getBatteryNotifyFullEnabled(batteryConfig);
            final boolean isBatteryFull = level >= devicePrefs.getBatteryNotifyFullThreshold(batteryConfig) &&
                    (BatteryState.BATTERY_CHARGING.equals(state) || BatteryState.BATTERY_CHARGING_FULL.equals(state));
            if (batteryNotifyLowEnabled && isBatteryLow) {
                return -1;
            } else if (batteryNotifyFullEnabled && isBatteryFull) {
                return 1;
            }
        }

        return 0;
    }

    private static void updateBatteryLowNotification(final CharSequence text,
                                                     final CharSequence bigText,
                                                     final Context context,
                                                     final GBDevice device,
                                                     final int batteryIndex) {
        if (GBEnvironment.env().isLocalTest() && !allowNotificationsInLocalTestForTest) {
            return;
        }

        final int notificationId = getNotificationId(device);

        final Intent notificationIntent = new Intent(context, BatteryInfoActivity.class);
        notificationIntent.setPackage(BuildConfig.APPLICATION_ID);
        notificationIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        notificationIntent.putExtra(GBDevice.EXTRA_DEVICE, device);
        notificationIntent.putExtra(GBDevice.BATTERY_INDEX, batteryIndex);
        final PendingIntent pendingIntent = PendingIntent.getActivity(
                context,
                notificationId,
                notificationIntent,
                PendingIntent.FLAG_IMMUTABLE
        );

        final NotificationCompat.Builder nb = new NotificationCompat.Builder(context, GB.NOTIFICATION_CHANNEL_ID_LOW_BATTERY)
                .setContentTitle(context.getString(R.string.notif_battery_low_title))
                .setContentText(text)
                .setContentIntent(pendingIntent)
                .setSmallIcon(R.drawable.ic_notification_low_battery)
                .setPriority(Notification.PRIORITY_HIGH)
                // Same notification id is reused on every 1% drop. Without this the
                // notification re-alerts (sound/vibration) on each update.
                .setOnlyAlertOnce(true)
                .setOngoing(false);

        if (bigText != null) {
            nb.setStyle(new NotificationCompat.BigTextStyle().bigText(bigText));
        }

        GB.notify(notificationId, nb.build(), context);
    }

    private static void updateBatteryFullNotification(final Context context,
                                                      final GBDevice device,
                                                      final int batteryIndex) {
        if (GBEnvironment.env().isLocalTest() && !allowNotificationsInLocalTestForTest) {
            return;
        }

        final int notificationId = getNotificationId(device);

        final Intent notificationIntent = new Intent(context, BatteryInfoActivity.class);
        notificationIntent.setPackage(BuildConfig.APPLICATION_ID);
        notificationIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        notificationIntent.putExtra(GBDevice.EXTRA_DEVICE, device);
        notificationIntent.putExtra(GBDevice.BATTERY_INDEX, batteryIndex);

        final PendingIntent pendingIntent = PendingIntent.getActivity(
                context,
                notificationId,
                notificationIntent,
                PendingIntent.FLAG_IMMUTABLE
        );

        final NotificationCompat.Builder nb = new NotificationCompat.Builder(context, GB.NOTIFICATION_CHANNEL_ID_FULL_BATTERY)
                .setContentTitle(context.getString(R.string.notif_battery_full_title))
                .setContentText(context.getString(R.string.notif_battery_full, device.getAliasOrName()))
                .setContentIntent(pendingIntent)
                .setSmallIcon(R.drawable.ic_notification_full_battery)
                .setPriority(Notification.PRIORITY_HIGH)
                .setOnlyAlertOnce(true)
                .setOngoing(false);

        GB.notify(notificationId, nb.build(), context);
    }

    private static SharedPreferences getAlertLatchPrefs(@NonNull final Context context) {
        final Context appContext = context.getApplicationContext();
        return (appContext != null ? appContext : context)
                .getSharedPreferences(PREFS_BATTERY_ALERT_LATCH, Context.MODE_PRIVATE);
    }

    private static String normalizeAddress(@Nullable final String address) {
        if (address == null) {
            return "UNKNOWN";
        }
        final String trimmed = address.trim();
        return trimmed.isEmpty() ? "UNKNOWN" : trimmed.toUpperCase(Locale.ROOT);
    }

    private static String lowAlertKey(@NonNull final GBDevice device, final int batteryIndex) {
        return "low:" + normalizeAddress(device.getAddress()) + ":" + batteryIndex;
    }

    private static String fullAlertKey(@NonNull final GBDevice device, final int batteryIndex) {
        return "full:" + normalizeAddress(device.getAddress()) + ":" + batteryIndex;
    }

    private static boolean isLowAlerted(@NonNull final Context context,
                                        @NonNull final GBDevice device,
                                        final int batteryIndex) {
        return getAlertLatchPrefs(context).getBoolean(lowAlertKey(device, batteryIndex), false);
    }

    private static void setLowAlerted(@NonNull final Context context,
                                      @NonNull final GBDevice device,
                                      final int batteryIndex,
                                      final boolean alerted) {
        final SharedPreferences prefs = getAlertLatchPrefs(context);
        final String key = lowAlertKey(device, batteryIndex);
        if (alerted) {
            prefs.edit().putBoolean(key, true).apply();
        } else if (prefs.contains(key)) {
            prefs.edit().remove(key).apply();
        }
    }

    private static boolean isFullAlerted(@NonNull final Context context,
                                         @NonNull final GBDevice device,
                                         final int batteryIndex) {
        return getAlertLatchPrefs(context).getBoolean(fullAlertKey(device, batteryIndex), false);
    }

    private static void setFullAlerted(@NonNull final Context context,
                                       @NonNull final GBDevice device,
                                       final int batteryIndex,
                                       final boolean alerted) {
        final SharedPreferences prefs = getAlertLatchPrefs(context);
        final String key = fullAlertKey(device, batteryIndex);
        if (alerted) {
            prefs.edit().putBoolean(key, true).apply();
        } else if (prefs.contains(key)) {
            prefs.edit().remove(key).apply();
        }
    }

    @VisibleForTesting
    static void resetAlertLatchForTest(@NonNull final Context context) {
        getAlertLatchPrefs(context).edit().clear().commit();
    }

    @VisibleForTesting
    static int getNotificationId(@NonNull final GBDevice device) {
        final String address = device.getAddress();
        if (address != null) {
            final String normalized = address.trim().toUpperCase(Locale.ROOT);
            if (!normalized.isEmpty()) {
                return 0x41000000 | (normalized.hashCode() & 0x0FFFFFFF);
            }
        }
        return FALLBACK_NOTIFICATION_ID;
    }

    private static class StoreDataTask extends DBAccess {
        private final GBDeviceEventBatteryInfo deviceEvent;
        private final GBDevice gbDevice;

        public StoreDataTask(final Context context, final GBDevice device, final GBDeviceEventBatteryInfo deviceEvent) {
            super("Storing battery data", context, true);
            this.deviceEvent = deviceEvent;
            this.gbDevice = device;
        }

        @Override
        protected void doInBackground(final DBHandler handler) {
            final DaoSession daoSession = handler.getDaoSession();
            final long tsMillis = System.currentTimeMillis();

            final BatteryLevelProvider batteryLevelProvider = new BatteryLevelProvider(gbDevice, daoSession);
            final BatteryLevel batteryLevel = new BatteryLevel();
            batteryLevel.setTimestamp((int) (tsMillis / 1000L));
            batteryLevel.setBatteryIndex(deviceEvent.batteryIndex);
            batteryLevel.setLevel(deviceEvent.level);
            batteryLevelProvider.persistSamples(batteryLevel, getContext());

            if (deviceEvent.voltage >= 0) {
                final BatteryVoltageSampleProvider batteryVoltageSampleProvider = new BatteryVoltageSampleProvider(gbDevice, daoSession);
                final BatteryVoltageSample voltageSample = new BatteryVoltageSample();
                voltageSample.setTimestamp(tsMillis);
                voltageSample.setBatteryIndex(deviceEvent.batteryIndex);
                voltageSample.setVoltage(deviceEvent.voltage);
                batteryVoltageSampleProvider.persistSamples(voltageSample, getContext());
            }
        }
    }
}
