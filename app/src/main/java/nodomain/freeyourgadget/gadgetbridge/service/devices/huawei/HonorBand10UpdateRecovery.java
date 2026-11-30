package nodomain.freeyourgadget.gadgetbridge.service.devices.huawei;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;

import nodomain.freeyourgadget.gadgetbridge.GBApplication;
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst;
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice;
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.GetBatteryLevelRequest;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.Request;
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.SetAutomaticSpoRequest;
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs;
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode;

final class HonorBand10UpdateRecovery {
    private static final Logger LOG = LoggerFactory.getLogger(HonorBand10UpdateRecovery.class);
    // Per-device install timestamps bound the recovery to one reconnect and one settings write.
    private static final String RECOVERY_ATTEMPTED = "honor_band_10_update_recovery_attempted";
    private static final String RECONNECT_ATTEMPTED = "honor_band_10_update_reconnect_attempted";
    private static final int REQUEST_TIMEOUT_MS = 5000;
    private static final int RECONNECT_DELAY_MS = 1500;

    private HonorBand10UpdateRecovery() {}

    static void afterInitialization(HuaweiSupportProvider provider, GBDevice device) {
        if (!VitaBridgeUiMode.isEnabled() || device.getType() != DeviceType.HONORBAND10) {
            return;
        }
        final Context context = provider.getContext();
        final PackageInfo install;
        try {
            install = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
        } catch (PackageManager.NameNotFoundException e) {
            LOG.warn("Cannot read installation timestamps for update recovery", e);
            return;
        }
        if (install.lastUpdateTime <= install.firstInstallTime) {
            return;
        }
        final long update = install.lastUpdateTime;
        final SharedPreferences prefs = GBApplication.getDeviceSpecificSharedPrefs(device.getAddress());
        if (prefs.getLong(RECOVERY_ATTEMPTED, 0) == update) {
            return;
        }

        final GetBatteryLevelRequest probe = new GetBatteryLevelRequest(provider);
        probe.setupTimeoutUntilNext(REQUEST_TIMEOUT_MS);
        probe.setFinalizeReq(new Request.RequestCallback() {
            @Override
            public void call(Request request) {
                LOG.info("Update recovery: battery query received a valid response");
                prefs.edit().putLong(RECOVERY_ATTEMPTED, update).apply();
                restoreAutomaticSpo(provider, device, prefs);
            }

            @Override
            public void timeout(Request request) {
                reconnectOnce(device, prefs, update);
            }

            @Override
            public void handleException(Request request, Request.ResponseParseException e) {
                prefs.edit().putLong(RECOVERY_ATTEMPTED, update).apply();
                LOG.warn("Update recovery: battery response could not be parsed", e);
            }
        });
        try {
            LOG.info("Update recovery: checking first initialized connection after install {}", update);
            probe.doPerform();
        } catch (IOException e) {
            prefs.edit().putLong(RECOVERY_ATTEMPTED, update).apply();
            LOG.warn("Update recovery: could not queue battery query", e);
        }
    }

    private static void reconnectOnce(GBDevice device, SharedPreferences prefs, long update) {
        if (!device.isInitialized()) {
            LOG.info("Update recovery: connection closed during probe");
            return;
        }
        if (prefs.getLong(RECONNECT_ATTEMPTED, 0) == update
                || !GBApplication.getPrefs().getBoolean(GBPrefs.AUTO_CONNECT_BLUETOOTH, true)) {
            prefs.edit().putLong(RECOVERY_ATTEMPTED, update).apply();
            LOG.warn("Update recovery: no battery response, automatic reconnect unavailable or already attempted");
            return;
        }
        prefs.edit().putLong(RECONNECT_ATTEMPTED, update).apply();
        LOG.warn("Update recovery: no battery response, rebuilding the connection once");
        GBApplication.deviceService(device).disconnect();
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            final GBDevice live = GBApplication.app().getDeviceManager().getDeviceByAddress(device.getAddress());
            if (live != null && live.getState() == GBDevice.State.NOT_CONNECTED) {
                GBApplication.deviceService(live).connect();
            }
        }, RECONNECT_DELAY_MS);
    }

    private static void restoreAutomaticSpo(HuaweiSupportProvider support, GBDevice device, SharedPreferences prefs) {
        if (!support.getDeviceState().supportsSPo2(device)
                || !prefs.contains(DeviceSettingsPreferenceConst.PREF_SPO_AUTOMATIC_ENABLE)) {
            LOG.info("Update recovery: no saved automatic oxygen setting to restore");
            return;
        }
        final SetAutomaticSpoRequest restore = new SetAutomaticSpoRequest(support, true);
        restore.setupTimeoutUntilNext(REQUEST_TIMEOUT_MS);
        restore.setFinalizeReq(new Request.RequestCallback() {
            @Override
            public void call(Request request) {
                final Integer status = restore.getAcknowledgement();
                if (Integer.valueOf(0x000186a0).equals(status)) {
                    LOG.info("Update recovery: automatic oxygen acknowledged (000186a0)");
                } else {
                    LOG.warn("Update recovery: automatic oxygen returned unexpected status {}", status);
                }
            }

            @Override
            public void timeout(Request request) {
                LOG.warn("Update recovery: automatic oxygen acknowledgement timed out");
            }

            @Override
            public void handleException(Request request, Request.ResponseParseException e) {
                LOG.warn("Update recovery: could not parse automatic oxygen acknowledgement", e);
            }
        });
        try {
            restore.doPerform();
        } catch (IOException e) {
            LOG.warn("Update recovery: could not queue automatic oxygen setting", e);
        }
    }
}
