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
package nodomain.freeyourgadget.gadgetbridge.vitabridge

import android.bluetooth.BluetoothAdapter
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanResult
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.ParcelUuid
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.service.devices.miscale.XiaomiScaleS400Protocol
import nodomain.freeyourgadget.gadgetbridge.service.devices.miscale.XiaomiScaleS400Support
import nodomain.freeyourgadget.gadgetbridge.service.devices.miscale.XiaomiScaleS800Support
import nodomain.freeyourgadget.gadgetbridge.service.devices.okok.OkOkScaleSupport
import nodomain.freeyourgadget.gadgetbridge.service.devices.picooc.PicoocScaleSupport
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode
import org.slf4j.LoggerFactory

/**
 * Receives Android 8+ hardware-filtered BLE scan wakeups (PendingIntent) for paired scales,
 * as well as boot / Bluetooth-on events to re-register the hardware filter watch.
 */
class VitaBridgeScaleWakeReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (!VitaBridgeUiMode.isEnabled() || intent == null) return
        when (intent.action) {
            ACTION_SCALE_BLE_FOUND -> {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
                val errorCode = intent.getIntExtra(BluetoothLeScanner.EXTRA_ERROR_CODE, -1)
                if (errorCode != -1) {
                    LOG.warn("Hardware BLE scale scan reported errorCode={}", errorCode)
                    return
                }
                @Suppress("DEPRECATION")
                val results: ArrayList<ScanResult>? =
                    intent.getParcelableArrayListExtra(BluetoothLeScanner.EXTRA_LIST_SCAN_RESULT)
                val appCtx = context.applicationContext
                val miBeaconUuid = ParcelUuid(XiaomiScaleS400Protocol.SERVICE_UUID_MIBEACON)
                val deviceManager = runCatching { GBApplication.app().deviceManager }.getOrNull()
                val seenAddresses = LinkedHashSet<String>()
                for (scanResult in results.orEmpty()) {
                    val address = scanResult.device?.address ?: continue
                    seenAddresses.add(address)
                    val dev = deviceManager?.getDeviceByAddress(address)
                    if (dev != null && VitaBridgeScalePowerManager.shouldAllowAutoReconnect(dev)) {
                        when (dev.type) {
                            DeviceType.XIAOMI_SCALE_S400 -> {
                                scanResult.scanRecord?.getServiceData(miBeaconUuid)?.let {
                                    XiaomiScaleS400Support.handleBackgroundScanResult(appCtx, dev, it)
                                }
                            }
                            DeviceType.XIAOMI_SCALE_S800 -> {
                                scanResult.scanRecord?.getServiceData(miBeaconUuid)?.let {
                                    XiaomiScaleS800Support.handleBackgroundScanResult(appCtx, dev, it)
                                }
                            }
                            DeviceType.OKOK_SCALE -> {
                                OkOkScaleSupport.handleBackgroundScanResult(appCtx, dev, scanResult)
                            }
                            DeviceType.PICOOC_SCALE -> {
                                PicoocScaleSupport.handleBackgroundScanResult(appCtx, dev, scanResult)
                            }
                            else -> Unit
                        }
                    }
                }
                for (address in seenAddresses) {
                    VitaBridgeScalePowerManager.onHardwareScanWake(appCtx, address)
                }
            }
            BluetoothAdapter.ACTION_STATE_CHANGED -> {
                val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                if (state == BluetoothAdapter.STATE_ON) {
                    VitaBridgeScalePowerManager.syncHardwareScanWatch(context.applicationContext)
                } else if (state == BluetoothAdapter.STATE_OFF || state == BluetoothAdapter.STATE_TURNING_OFF) {
                    VitaBridgeScalePowerManager.clearHardwareScanWatchState()
                }
            }
            Intent.ACTION_BOOT_COMPLETED -> {
                VitaBridgeScalePowerManager.syncHardwareScanWatch(context.applicationContext)
            }
            VitaBridgeScalePowerManager.ACTION_SCALE_WINDOW_BOUNDARY -> {
                VitaBridgeScalePowerManager.onWindowBoundaryAlarm(context.applicationContext)
            }
        }
    }

    companion object {
        private val LOG = LoggerFactory.getLogger(VitaBridgeScaleWakeReceiver::class.java)
        const val ACTION_SCALE_BLE_FOUND =
            "nodomain.freeyourgadget.gadgetbridge.vitabridge.ACTION_SCALE_BLE_FOUND"
    }
}
