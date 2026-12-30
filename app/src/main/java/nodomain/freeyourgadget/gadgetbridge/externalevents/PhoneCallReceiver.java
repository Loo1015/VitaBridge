/*  Copyright (C) 2015-2024 Andreas Böhler, Andreas Shimokawa, Carsten
    Pfeiffer, Daniele Gobbetti, Johannes Tysiak, José Rebelo, mvn23, Normano64,
    Taavi Eomäe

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
package nodomain.freeyourgadget.gadgetbridge.externalevents;

import android.Manifest;
import android.app.NotificationManager;
import android.app.NotificationManager.Policy;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.telecom.TelecomManager;
import android.telephony.TelephonyManager;

import androidx.core.content.ContextCompat;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.model.CallSpec;
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs;


public class PhoneCallReceiver extends BroadcastReceiver {
    private static final Logger LOG = LoggerFactory.getLogger(PhoneCallReceiver.class);
    public static final String PREF_MUTE_PHONE_RINGER_ON_CALL_IGNORE = "notification_mute_phone_ringer";
    public static final boolean DEFAULT_MUTE_PHONE_RINGER_ON_CALL_IGNORE = false;

    private static int mLastState = TelephonyManager.CALL_STATE_IDLE;
    private static String mSavedNumber;
    private boolean mRestoreMutedCall = false;
    private int mLastRingerMode;

    private final Handler delayHandler = new Handler(Looper.getMainLooper());

    @Override
    public void onReceive(Context context, Intent intent) {
        LOG.debug("Got phone call intent: {}", intent.getAction());

        TelephonyManager tm = (TelephonyManager) context.getSystemService(Service.TELEPHONY_SERVICE);
        if ("android.intent.action.NEW_OUTGOING_CALL".equals(intent.getAction())) {
            mSavedNumber = intent.getExtras().getString("android.intent.extra.PHONE_NUMBER");
        } else if ("nodomain.freeyourgadget.gadgetbridge.MUTE_CALL".equals(intent.getAction())) {
            // Handle the mute request only if the phone is currently ringing
            if (mLastState != TelephonyManager.CALL_STATE_RINGING) {
                LOG.warn("Last state was not ringing ({}), ignoring mute", mLastState);
                return;
            }
            muteIncomingCall(context);
        } else {
            if (intent.hasExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)) {
                String number = intent.getExtras().getString(TelephonyManager.EXTRA_INCOMING_NUMBER);
                int state = tm.getCallState();
                onCallStateChanged(context, state, number);
            }
        }
    }

    public void onCallStateChanged(Context context, int state, String number) {
        if (mLastState == state) {
            LOG.debug("Call state changed to same state {}, ignoring", state);
            return;
        }

        LOG.info("Call state changed to {}", state);

        int callCommand = CallSpec.CALL_UNDEFINED;
        switch (state) {
            case TelephonyManager.CALL_STATE_RINGING:
                mSavedNumber = number;
                callCommand = CallSpec.CALL_INCOMING;
                break;
            case TelephonyManager.CALL_STATE_OFFHOOK:
                if (mLastState == TelephonyManager.CALL_STATE_RINGING) {
                    callCommand = CallSpec.CALL_START;
                    restoreRingerModeIfNeeded(context);
                } else {
                    callCommand = CallSpec.CALL_OUTGOING;
                    mSavedNumber = number;
                }
                break;
            case TelephonyManager.CALL_STATE_IDLE:
                if (mLastState == TelephonyManager.CALL_STATE_RINGING) {
                    //missed call would be correct here
                    callCommand = CallSpec.CALL_END;
                } else {
                    callCommand = CallSpec.CALL_END;
                }
                restoreRingerModeIfNeeded(context);
                break;
        }
        if (callCommand != CallSpec.CALL_UNDEFINED) {
            final GBPrefs prefs = GBApplication.getPrefs();
            if ("never".equals(prefs.getString("notification_mode_calls", "always"))) {
                return;
            }
            int dndSuppressed = 0;
            switch (GBApplication.getGrantedInterruptionFilter()) {
                case NotificationManager.INTERRUPTION_FILTER_ALL:
                    break;
                case NotificationManager.INTERRUPTION_FILTER_ALARMS:
                case NotificationManager.INTERRUPTION_FILTER_NONE:
                    dndSuppressed = 1;
                    break;
                case NotificationManager.INTERRUPTION_FILTER_PRIORITY:
                    if (GBApplication.isPriorityNumber(Policy.PRIORITY_CATEGORY_CALLS, mSavedNumber)) {
                        break;
                    }
                    // FIXME: Handle Repeat callers if it is enabled in Do Not Disturb
                    dndSuppressed = 1;
            }
            if (prefs.isNotificationFilterEnabled() && dndSuppressed == 1) {
                return;
            }
            CallSpec callSpec = new CallSpec();
            callSpec.setNumber(mSavedNumber);
            callSpec.setCommand(callCommand);
            callSpec.setDndSuppressed(dndSuppressed);

            int callDelay = prefs.getInt("notification_delay_calls", 0);
            if (callCommand == CallSpec.CALL_INCOMING) {
                // Delay incoming call notifications by a configurable number of seconds
                if (callDelay <= 0) {
                    GBApplication.deviceService().onSetCallState(callSpec);
                } else {
                    scheduleOnSetCallState(callSpec, callDelay);
                }
            } else {
                if (callCommand == CallSpec.CALL_START || callCommand == CallSpec.CALL_END) {
                    // Call started or ended, unschedule any outstanding notifications
                    unscheduleAllOnSetCallState();
                }

                // propagate the event to the device
                GBApplication.deviceService().onSetCallState(callSpec);
            }
        }
        mLastState = state;
    }

    private void scheduleOnSetCallState(final CallSpec callSpec, final int delaySeconds) {
        final Runnable runnable = new Runnable() {
            @Override public void run() {
                GBApplication.deviceService().onSetCallState(callSpec);
            }
        };

        delayHandler.postDelayed(runnable, delaySeconds * 1000);
    }

    private void muteIncomingCall(Context context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            TelecomManager telecomManager = (TelecomManager) context.getSystemService(Context.TELECOM_SERVICE);
            boolean hasPermission = ContextCompat.checkSelfPermission(context, Manifest.permission.MODIFY_PHONE_STATE) == PackageManager.PERMISSION_GRANTED;
            boolean isDefaultDialer = telecomManager != null && context.getPackageName().equals(telecomManager.getDefaultDialerPackage());
            if (telecomManager != null && (hasPermission || isDefaultDialer)) {
                try {
                    telecomManager.silenceRinger();
                    return;
                } catch (RuntimeException e) {
                    LOG.warn("Failed to silence ringer via TelecomManager: {}", e.getMessage());
                    return;
                }
            }
        }
        final GBPrefs prefs = GBApplication.getPrefs();
        if (prefs == null || !prefs.getBoolean(PREF_MUTE_PHONE_RINGER_ON_CALL_IGNORE, DEFAULT_MUTE_PHONE_RINGER_ON_CALL_IGNORE)) {
            LOG.info("Skipping phone ringer mute: opt-in preference disabled (wearable alert silenced locally)");
            return;
        }
        AudioManager audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (audioManager == null) {
            return;
        }
        int currentRingerMode = audioManager.getRingerMode();
        if (currentRingerMode == AudioManager.RINGER_MODE_SILENT) {
            return;
        }
        try {
            audioManager.setRingerMode(AudioManager.RINGER_MODE_SILENT);
            mLastRingerMode = currentRingerMode;
            mRestoreMutedCall = true;
        } catch (SecurityException e) {
            LOG.warn("SecurityException when trying to set ringer mode: {}", e.getMessage());
        }
    }

    private void restoreRingerModeIfNeeded(Context context) {
        if (!mRestoreMutedCall) {
            return;
        }
        mRestoreMutedCall = false;
        AudioManager audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (audioManager == null) {
            return;
        }
        try {
            audioManager.setRingerMode(mLastRingerMode);
        } catch (SecurityException e) {
            LOG.warn("SecurityException when trying to restore ringer mode: {}", e.getMessage());
        }
    }

    private void unscheduleAllOnSetCallState() {
        delayHandler.removeCallbacksAndMessages(null);
    }
}
