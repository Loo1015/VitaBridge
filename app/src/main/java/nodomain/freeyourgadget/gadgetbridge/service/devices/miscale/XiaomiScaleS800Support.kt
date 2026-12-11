/*  Copyright (C) 2026 VitaBridge contributors

    This file is part of VitaBridge / Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.service.devices.miscale

import android.Manifest
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.ParcelUuid
import android.widget.Toast
import androidx.core.content.ContextCompat
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst
import nodomain.freeyourgadget.gadgetbridge.devices.GenericWeightSampleProvider
import nodomain.freeyourgadget.gadgetbridge.entities.GenericWeightSample
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.service.AbstractBluetoothDeviceSupport
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScalePowerManager
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeScaleBanner
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode
import org.slf4j.LoggerFactory
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * Passive MiBeacon v5 BLE broadcast listener for the Xiaomi Body Composition Scale S800
 * (`xiaomi.scales.ms116`) and Xiaomi Smart Scale S200 (`MJTZC02YM`).
 */
class XiaomiScaleS800Support : AbstractBluetoothDeviceSupport() {

    private var scanner: BluetoothLeScanner? = null
    private var scanActive = false
    private var notifiedBadKey = false

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val serviceData = result.scanRecord?.getServiceData(MIBEACON_PARCEL_UUID) ?: return
            handleServiceData(context, gbDevice, serviceData, fromSupport = this@XiaomiScaleS800Support)
        }

        override fun onBatchScanResults(results: List<ScanResult>) {
            for (res in results) {
                val serviceData = res.scanRecord?.getServiceData(MIBEACON_PARCEL_UUID) ?: continue
                handleServiceData(context, gbDevice, serviceData, fromSupport = this@XiaomiScaleS800Support)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            LOG.warn("Xiaomi S800/S200 BLE scan failed with errorCode={}", errorCode)
            scanActive = false
            gbDevice.state = GBDevice.State.NOT_CONNECTED
            gbDevice.sendDeviceUpdateIntent(context)
        }
    }

    override fun connect(): Boolean {
        val bindkey = readBindkey(gbDevice.address)
        if (XiaomiScaleS400Protocol.normalizeBindkey(bindkey) == null) {
            LOG.warn("Xiaomi S800/S200 missing or invalid 32-char bindkey for {}", gbDevice.address)
            gbDevice.state = GBDevice.State.NOT_CONNECTED
            gbDevice.sendDeviceUpdateIntent(context)
            reportPairingError(context.getString(R.string.xiaomi_scale_s800_invalid_bindkey), true)
            return false
        }
        if (!hasScanPermission(context)) {
            LOG.warn("Xiaomi S800/S200 missing BLE scan permission")
            gbDevice.state = GBDevice.State.NOT_CONNECTED
            gbDevice.sendDeviceUpdateIntent(context)
            return false
        }
        val bleScanner = bluetoothAdapter?.bluetoothLeScanner
        if (bleScanner == null) {
            gbDevice.state = GBDevice.State.NOT_CONNECTED
            gbDevice.sendDeviceUpdateIntent(context)
            return false
        }

        stopScanQuietly()
        notifiedBadKey = false
        val filter = ScanFilter.Builder().setDeviceAddress(gbDevice.address).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).build()

        return try {
            bleScanner.startScan(listOf(filter), settings, scanCallback)
            scanner = bleScanner
            scanActive = true
            gbDevice.state = GBDevice.State.INITIALIZED
            gbDevice.sendDeviceUpdateIntent(context)
            true
        } catch (se: SecurityException) {
            LOG.warn("Xiaomi S800/S200 startScan denied", se)
            gbDevice.state = GBDevice.State.NOT_CONNECTED
            gbDevice.sendDeviceUpdateIntent(context)
            false
        } catch (ex: Exception) {
            LOG.warn("Xiaomi S800/S200 startScan failed", ex)
            gbDevice.state = GBDevice.State.NOT_CONNECTED
            gbDevice.sendDeviceUpdateIntent(context)
            false
        }
    }

    override fun dispose() {
        stopScanQuietly()
        gbDevice.state = GBDevice.State.NOT_CONNECTED
        gbDevice.sendDeviceUpdateIntent(context)
    }

    override fun useAutoConnect(): Boolean = false

    private fun stopScanQuietly() {
        if (scanActive) {
            runCatching { scanner?.stopScan(scanCallback) }
        }
        scanActive = false
        scanner = null
    }

    private fun onDecryptError() {
        if (!notifiedBadKey) {
            notifiedBadKey = true
            GB.toast(
                context,
                context.getString(R.string.xiaomi_scale_s800_decrypt_failed),
                Toast.LENGTH_LONG,
                GB.WARN,
            )
        }
    }

    private data class DedupState(
        val lastWeightKg: Float,
        val lastReceivedMs: Long,
        val lastDeviceTsSec: Long?,
    )

    companion object {
        private val LOG = LoggerFactory.getLogger(XiaomiScaleS800Support::class.java)
        private val MIBEACON_PARCEL_UUID = ParcelUuid(XiaomiScaleS400Protocol.SERVICE_UUID_MIBEACON)
        private const val DEDUP_WINDOW_MS = 12_000L

        private val cachedFrameMacs = ConcurrentHashMap<String, ByteArray>()
        private val dedupStates = ConcurrentHashMap<String, DedupState>()

        @JvmStatic
        fun handleBackgroundScanResult(context: Context, device: GBDevice, serviceData: ByteArray) {
            handleServiceData(context.applicationContext, device, serviceData, fromSupport = null)
        }

        private fun handleServiceData(
            context: Context,
            device: GBDevice,
            serviceData: ByteArray,
            fromSupport: XiaomiScaleS800Support?,
        ) {
            val address = device.address ?: return
            val key = address.uppercase(Locale.US)
            XiaomiScaleS800Protocol.macFrameOrderFromFrame(serviceData)?.let { cachedFrameMacs[key] = it }

            val bindkey = readBindkey(address)
            when (val res = XiaomiScaleS800Protocol.parseAdvertisement(serviceData, address, bindkey, cachedFrameMacs[key])) {
                is XiaomiScaleS800Protocol.ParseResult.Parsed -> {
                    val reading = res.reading
                    val nowMs = System.currentTimeMillis()
                    val prev = dedupStates[key]
                    val isDup = prev != null && (
                        (reading.deviceTimestampSeconds != null && prev.lastDeviceTsSec == reading.deviceTimestampSeconds) ||
                            (nowMs - prev.lastReceivedMs < DEDUP_WINDOW_MS && abs(prev.lastWeightKg - reading.weightKg) <= 0.05f)
                        )
                    if (isDup) return
                    dedupStates[key] = DedupState(reading.weightKg, nowMs, reading.deviceTimestampSeconds)
                    persistWeighIn(context, device, reading.weightKg, nowMs)
                }
                XiaomiScaleS800Protocol.ParseResult.InvalidBindkey -> {
                    LOG.warn("Xiaomi S800/S200 decryption failed for {}", address)
                    fromSupport?.onDecryptError()
                }
                XiaomiScaleS800Protocol.ParseResult.MissingBindkey,
                XiaomiScaleS800Protocol.ParseResult.Ignored -> Unit
            }
        }

        private fun persistWeighIn(context: Context, device: GBDevice, weightKg: Float, timestampMillis: Long) {
            try {
                GBApplication.acquireDB().use { db ->
                    val provider = GenericWeightSampleProvider(device, db.daoSession)
                    val sample = GenericWeightSample().apply {
                        timestamp = timestampMillis
                        this.weightKg = weightKg
                    }
                    provider.persistSamples(sample, context)
                }
                GB.signalActivityDataFinish(device)
                LOG.info("Saved Xiaomi S800/S200 weigh-in: {} kg", weightKg)
                if (VitaBridgeUiMode.isEnabled()) {
                    VitaBridgeScaleBanner.showWeightRecorded(context, weightKg)
                    VitaBridgeScalePowerManager.onScaleReadingRecorded(context, device)
                } else {
                    GB.toast(context, String.format(Locale.US, "%.2f kg", weightKg), Toast.LENGTH_SHORT, GB.INFO)
                }
            } catch (ex: Exception) {
                LOG.error("Failed to save Xiaomi S800/S200 measurement", ex)
            }
        }

        private fun readBindkey(address: String?): String? {
            if (address.isNullOrBlank()) return null
            return runCatching {
                GBApplication.getDeviceSpecificSharedPrefs(address)
                    .getString(DeviceSettingsPreferenceConst.PREF_AUTH_KEY, null)
            }.getOrNull()
        }

        internal fun hasScanPermission(context: Context): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) ==
                    PackageManager.PERMISSION_GRANTED
            } else {
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                    PackageManager.PERMISSION_GRANTED
            }
    }
}
