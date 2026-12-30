/*  Copyright (C) 2015-2024 Andreas Shimokawa, Andrzej Surowiec, Carsten
    Pfeiffer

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

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Build;
import android.telecom.TelecomManager;
import android.telephony.TelephonyManager;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.annotation.VisibleForTesting;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import com.android.internal.telephony.ITelephony;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Method;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.deviceevents.GBDeviceEventCallControl;
import nodomain.freeyourgadget.gadgetbridge.externalevents.NotificationListener;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeVoipCallHelper;

public class GBCallControlReceiver extends BroadcastReceiver {
    public static final String ACTION_CALLCONTROL = "nodomain.freeyourgadget.gadgetbridge.callcontrol";
    private static final Logger LOG = LoggerFactory.getLogger(GBCallControlReceiver.class);

    @Override
    public void onReceive(Context context, Intent intent) {
        final int ordinal = intent.getIntExtra("event", 0);
        final GBDeviceEventCallControl.Event[] values = GBDeviceEventCallControl.Event.values();
        if (ordinal < 0 || ordinal >= values.length) {
            LOG.warn("Ignoring invalid call control event ordinal: {}", ordinal);
            return;
        }
        GBDeviceEventCallControl.Event callCmd = values[ordinal];

        LOG.debug("Got call control event: {}", callCmd);

        if (GBApplication.isRunningPieOrLater()) {
            final boolean handled = handleCallCmdTelecomManager(context, callCmd);
            if (!handled && isVoipFallbackEligible(callCmd) && VitaBridgeVoipCallHelper.hasActiveCall()) {
                dispatchVoipCallControl(context, callCmd);
            }
        } else {
            switch (callCmd) {
                case END:
                case REJECT:
                case START:
                case ACCEPT:
                    boolean handled = false;
                    try {
                        TelephonyManager telephonyManager = (TelephonyManager) context.getSystemService(Context.TELEPHONY_SERVICE);
                        Class clazz = Class.forName(telephonyManager.getClass().getName());
                        Method method = clazz.getDeclaredMethod("getITelephony");
                        method.setAccessible(true);
                        ITelephony telephonyService = (ITelephony) method.invoke(telephonyManager);
                        if (callCmd == GBDeviceEventCallControl.Event.END || callCmd == GBDeviceEventCallControl.Event.REJECT) {
                            handled = telephonyService.endCall();
                        } else {
                            if (VitaBridgeVoipCallHelper.hasActiveCall()) {
                                dispatchVoipCallControl(context, callCmd);
                                handled = true;
                            } else {
                                telephonyService.answerRingingCall();
                                handled = true;
                            }
                        }
                    } catch (Exception e) {
                        LOG.warn("could not start or hangup call");
                    }
                    if (!handled && isVoipFallbackEligible(callCmd) && VitaBridgeVoipCallHelper.hasActiveCall()) {
                        dispatchVoipCallControl(context, callCmd);
                    }
                    break;
                default:
            }
        }
    }

    @RequiresApi(api = Build.VERSION_CODES.P)
    public void handleCallCmdTelecomManager(GBDeviceEventCallControl.Event callCmd) {
        final Context context = GBApplication.getContext();
        final boolean handled = handleCallCmdTelecomManager(context, callCmd);
        if (!handled && isVoipFallbackEligible(callCmd) && VitaBridgeVoipCallHelper.hasActiveCall()) {
            dispatchVoipCallControl(context, callCmd);
        }
    }

    @RequiresApi(api = Build.VERSION_CODES.P)
    @VisibleForTesting
    boolean handleCallCmdTelecomManager(Context context, GBDeviceEventCallControl.Event callCmd) {
        try {
            TelecomManager tm = (TelecomManager) context.getSystemService(Context.TELECOM_SERVICE);
            if (tm == null) {
                return false;
            }

            if (callCmd == GBDeviceEventCallControl.Event.END || callCmd == GBDeviceEventCallControl.Event.REJECT) {
                return tm.endCall();
            } else if (callCmd == GBDeviceEventCallControl.Event.START || callCmd == GBDeviceEventCallControl.Event.ACCEPT) {
                final Boolean inCall = isInTelecomCall(tm);
                if (Boolean.TRUE.equals(inCall)) {
                    tm.acceptRingingCall();
                    return true;
                }
                if (VitaBridgeVoipCallHelper.hasActiveCall()) {
                    dispatchVoipCallControl(context, callCmd);
                    return true;
                }
                tm.acceptRingingCall();
                return true;
            }
        } catch (SecurityException e) {
            LOG.warn("no permission to start or hangup call");
        } catch (Exception e) {
            LOG.warn("could not start or hangup call");
        }
        return false;
    }

    @RequiresApi(api = Build.VERSION_CODES.P)
    @Nullable
    private Boolean isInTelecomCall(TelecomManager tm) {
        try {
            return tm.isInCall();
        } catch (SecurityException e) {
            LOG.debug("Cannot query TelecomManager.isInCall: {}", e.getMessage());
            return null;
        }
    }

    private static boolean isVoipFallbackEligible(GBDeviceEventCallControl.Event callCmd) {
        return callCmd == GBDeviceEventCallControl.Event.END
                || callCmd == GBDeviceEventCallControl.Event.REJECT;
    }

    private static void dispatchVoipCallControl(Context context, GBDeviceEventCallControl.Event callCmd) {
        LOG.info("Dispatching VoIP call control event: {}", callCmd);
        final Intent voipIntent = new Intent(NotificationListener.ACTION_CALL_CONTROL);
        voipIntent.putExtra("event", callCmd.ordinal());
        LocalBroadcastManager.getInstance(context).sendBroadcast(voipIntent);
    }
}
