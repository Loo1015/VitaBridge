/*  Copyright (C) 2019-2024 Andreas Shimokawa, Daniel Dakhno, Ganblejs,
    José Rebelo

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
package nodomain.freeyourgadget.gadgetbridge.service.receivers;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.SystemClock;

import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.core.content.ContextCompat;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Calendar;

import nodomain.freeyourgadget.gadgetbridge.BuildConfig;
import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceManager;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.service.DeviceCommunicationService;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBluetoothYieldManager;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScalePowerManager;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode;

public class AutoConnectIntervalReceiver extends BroadcastReceiver {

    public static final int NORMAL_MAX_DELAY_MS = 64_000;
    public static final long PROLONGED_DISCONNECT_THRESHOLD_MS = 10L * 60L * 1000L;
    public static final long PROLONGED_MAX_DELAY_MS = 600_000L;

    @VisibleForTesting
    public interface ElapsedClock {
        long elapsedRealtime();
    }

    private final DeviceCommunicationService service;
    private final Context appContext;
    private final BroadcastReceiver systemResetReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            AutoConnectIntervalReceiver.this.onReceive(context, intent);
        }
    };
    // Delay is in milliseconds
    private static int mDelay = Integer.MAX_VALUE;

    /// don't increase {@link #mDelay} while alarm is already scheduled
    private static volatile boolean mScheduled = false;
    private static volatile boolean mBackingOff = false;
    private static volatile long mDisconnectStartElapsedMs = 0L;
    private static volatile ElapsedClock elapsedClock = SystemClock::elapsedRealtime;

    private static final Logger LOG = LoggerFactory.getLogger(AutoConnectIntervalReceiver.class);

    public AutoConnectIntervalReceiver(DeviceCommunicationService service) {
        this.service = service;
        Context resolved = service.getApplicationContext();
        this.appContext = resolved != null ? resolved : service;

        IntentFilter filterLocal = new IntentFilter();
        filterLocal.addAction(DeviceManager.ACTION_DEVICES_CHANGED);
        LocalBroadcastManager.getInstance(appContext).registerReceiver(this, filterLocal);

        IntentFilter resetFilter = new IntentFilter();
        resetFilter.addAction(BluetoothAdapter.ACTION_STATE_CHANGED);
        resetFilter.addAction(Intent.ACTION_USER_PRESENT);
        resetFilter.addAction(BluetoothDevice.ACTION_ACL_CONNECTED);
        ContextCompat.registerReceiver(appContext, systemResetReceiver, resetFilter, ContextCompat.RECEIVER_EXPORTED);
    }

    public static int computeMaxDelayMs(long disconnectDurationMs) {
        if (disconnectDurationMs <= PROLONGED_DISCONNECT_THRESHOLD_MS) {
            return NORMAL_MAX_DELAY_MS;
        }
        if (disconnectDurationMs <= PROLONGED_DISCONNECT_THRESHOLD_MS * 2L) {
            return 128_000;
        }
        if (disconnectDurationMs <= PROLONGED_DISCONNECT_THRESHOLD_MS * 3L) {
            return 256_000;
        }
        if (disconnectDurationMs <= PROLONGED_DISCONNECT_THRESHOLD_MS * 4L) {
            return 512_000;
        }
        return (int) PROLONGED_MAX_DELAY_MS;
    }

    @VisibleForTesting
    public static void setElapsedClockForTest(@Nullable ElapsedClock clock) {
        elapsedClock = clock != null ? clock : SystemClock::elapsedRealtime;
    }

    @VisibleForTesting
    public static void resetStateForTest() {
        mDelay = Integer.MAX_VALUE;
        mScheduled = false;
        mBackingOff = false;
        mDisconnectStartElapsedMs = 0L;
    }


    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) {
            return;
        }
        String action = intent.getAction();
        if (action == null) {
            return;
        }

        if (BluetoothAdapter.ACTION_STATE_CHANGED.equals(action)) {
            int state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR);
            if (state == BluetoothAdapter.STATE_ON) {
                resetBackoffAndRescheduleIfNeeded("bluetooth_on");
            }
            return;
        }
        if (Intent.ACTION_USER_PRESENT.equals(action)) {
            resetBackoffAndRescheduleIfNeeded("user_present");
            return;
        }
        if (BluetoothDevice.ACTION_ACL_CONNECTED.equals(action)) {
            resetBackoffAndRescheduleIfNeeded("acl_connected");
            return;
        }

        GBDevice[] devices = service.getGBDevices();
        if (devices == null) {
            return;
        }
        if (action.equals(DeviceManager.ACTION_DEVICES_CHANGED)) {
            boolean scheduleAutoConnect = false;
            boolean allDevicesInitialized = true;
            for (GBDevice device : devices) {
                if (VitaBridgeUiMode.isEnabled() && VitaBridgeBluetoothYieldManager.isYielded(device)) {
                    continue;
                }
                if (VitaBridgeScalePowerManager.isManagedByHardwareScan(device)) {
                    // Dormant BLE scales covered by Android 8+ hardware-filtered BLE scan are woken
                    // directly by the BT controller on advertisement; skipping software polling
                    // avoids 64s RTC_WAKEUP storms and keeps backoff fast for wearables.
                    continue;
                }
                if (!device.isInitialized()) {
                    allDevicesInitialized = false;
                    if (device.getState() == GBDevice.State.WAITING_FOR_RECONNECT) {
                        scheduleAutoConnect = true;
                        // If we are not backing off, find the device with the lowest reconnect delay
                        // to set the value to.
                        if (!mBackingOff) {
                            mDelay = Math.min(mDelay, device.getDeviceCoordinator().getReconnectionDelay());
                        }
                    }
                }
            }

            if (allDevicesInitialized) {
                LOG.info("will reset connection delay, all devices are initialized!");
                mDelay = Integer.MAX_VALUE;
                mBackingOff = false;
                mDisconnectStartElapsedMs = 0L;
                if (mScheduled) {
                    cancelScheduledReconnect();
                }
                return;
            }
            if (scheduleAutoConnect && !mScheduled) {
                scheduleReconnect();
            } else if (!scheduleAutoConnect && mScheduled) {
                cancelScheduledReconnect();
            }
        } else if (action.equals("GB_RECONNECT")) {
            mScheduled = false;
            final BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null || !adapter.isEnabled()) {
                LOG.info("Bluetooth adapter is disabled - not re-connecting");
                return;
            }
            for (GBDevice device : devices) {
                if (VitaBridgeUiMode.isEnabled() && VitaBridgeBluetoothYieldManager.isYielded(device)) {
                    continue;
                }
                if (VitaBridgeScalePowerManager.isManagedByHardwareScan(device)) {
                    continue;
                }
                if (device.getState() == GBDevice.State.WAITING_FOR_RECONNECT) {
                    LOG.info("time based re-connect to {} ({})", device.getAddress(), device.getName());
                    GBApplication.deviceService(device).connect();
                }
            }
        }
    }

    private void resetBackoffAndRescheduleIfNeeded(String reason) {
        if (mBackingOff || mScheduled) {
            LOG.debug("resetting auto-connect backoff due to {}", reason);
        }
        mDelay = Integer.MAX_VALUE;
        mBackingOff = false;
        mDisconnectStartElapsedMs = 0L;
        if (mScheduled) {
            cancelScheduledReconnect();
        }
        GBDevice[] devices = service.getGBDevices();
        if (devices == null) {
            return;
        }
        boolean scheduleAutoConnect = false;
        for (GBDevice device : devices) {
            if (VitaBridgeUiMode.isEnabled() && VitaBridgeBluetoothYieldManager.isYielded(device)) {
                continue;
            }
            if (VitaBridgeScalePowerManager.isManagedByHardwareScan(device)) {
                continue;
            }
            if (!device.isInitialized() && device.getState() == GBDevice.State.WAITING_FOR_RECONNECT) {
                scheduleAutoConnect = true;
                mDelay = Math.min(mDelay, device.getDeviceCoordinator().getReconnectionDelay());
            }
        }
        if (scheduleAutoConnect) {
            scheduleReconnect();
        }
    }

    private void scheduleReconnect() {
        final long now = elapsedClock.elapsedRealtime();
        if (!mBackingOff || mDisconnectStartElapsedMs <= 0L) {
            mDisconnectStartElapsedMs = now;
        }
        scheduleReconnect(mDelay);

        // Exponential backoff: capped at 64s normally, widening up to 10 minutes after >10m offline.
        mBackingOff = true;
        final long disconnectDurationMs = Math.max(0L, now - mDisconnectStartElapsedMs);
        final int maxDelayMs = computeMaxDelayMs(disconnectDurationMs);
        mDelay = (int) Math.min((long) mDelay * 2L, maxDelayMs);
    }

    private PendingIntent buildReconnectPendingIntent() {
        Intent intent = new Intent("GB_RECONNECT");
        intent.setPackage(BuildConfig.APPLICATION_ID);
        return PendingIntent.getBroadcast(GBApplication.getContext(), 0, intent, PendingIntent.FLAG_IMMUTABLE);
    }

    private void scheduleReconnect(int delay) {
        LOG.info("scheduling reconnect in {}ms", delay);
        AlarmManager am = (AlarmManager) (GBApplication.getContext().getSystemService(Context.ALARM_SERVICE));
        if (am == null) {
            LOG.warn("AlarmManager unavailable, cannot schedule reconnect");
            return;
        }
        am.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                Calendar.getInstance().
                getTimeInMillis() + delay,
                buildReconnectPendingIntent()
        );
        mScheduled = true;
    }

    private void cancelScheduledReconnect() {
        AlarmManager am = (AlarmManager) (GBApplication.getContext().getSystemService(Context.ALARM_SERVICE));
        if (am != null) {
            am.cancel(buildReconnectPendingIntent());
        }
        mScheduled = false;
    }

    public void destroy() {
        cancelScheduledReconnect();
        LocalBroadcastManager.getInstance(appContext).unregisterReceiver(this);
        try {
            appContext.unregisterReceiver(systemResetReceiver);
        } catch (IllegalArgumentException ignored) {
        }
    }

}
