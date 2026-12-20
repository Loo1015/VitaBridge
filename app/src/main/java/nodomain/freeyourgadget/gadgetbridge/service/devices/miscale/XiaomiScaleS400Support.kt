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
import android.os.Handler
import android.os.Looper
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
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScaleBindkeyState
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeScaleBanner
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode
import org.slf4j.LoggerFactory
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Passive MiBeacon v5 BLE broadcast listener for the Xiaomi Body Composition Scale S400
 * (`MJTZC01YM`) and S400 Pro (`MJTZC03YM`).
 *
 * Unlike active GATT scales, the S400 broadcasts encrypted MiBeacon v5 service-data packets
 * (`0xFE95`, object `0x6E16`) during and right after a weigh-in. This support starts a
 * MAC-filtered low-power BLE scan while active and also accepts Android 8+ hardware-filtered
 * background [ScanResult] deliveries forwarded from [VitaBridgeScaleWakeReceiver].
 */
class XiaomiScaleS400Support : AbstractBluetoothDeviceSupport() {

    private var scanner: BluetoothLeScanner? = null
    private var scanActive = false
    private var notifiedBadKey = false

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            val serviceData = result.scanRecord?.getServiceData(MIBEACON_PARCEL_UUID) ?: return
            handleServiceData(context, gbDevice, serviceData, fromSupport = this@XiaomiScaleS400Support)
        }

        override fun onBatchScanResults(results: List<ScanResult>) {
            for (res in results) {
                val serviceData = res.scanRecord?.getServiceData(MIBEACON_PARCEL_UUID) ?: continue
                handleServiceData(context, gbDevice, serviceData, fromSupport = this@XiaomiScaleS400Support)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            LOG.warn("Xiaomi S400 BLE scan failed with errorCode={}", errorCode)
            scanActive = false
            gbDevice.state = GBDevice.State.NOT_CONNECTED
            gbDevice.sendDeviceUpdateIntent(context)
        }
    }

    override fun connect(): Boolean {
        val bindkey = readBindkey(gbDevice.address)
        if (XiaomiScaleS400Protocol.normalizeBindkey(bindkey) == null) {
            LOG.warn("Xiaomi S400 missing or invalid 32-char bindkey for {}", gbDevice.address)
            gbDevice.state = GBDevice.State.NOT_CONNECTED
            gbDevice.sendDeviceUpdateIntent(context)
            reportPairingError(context.getString(R.string.xiaomi_scale_s400_invalid_bindkey), true)
            return false
        }
        if (!hasScanPermission(context)) {
            LOG.warn("Xiaomi S400 missing BLE scan permission")
            gbDevice.state = GBDevice.State.NOT_CONNECTED
            gbDevice.sendDeviceUpdateIntent(context)
            return false
        }

        val bleScanner = bluetoothAdapter?.bluetoothLeScanner
        if (bleScanner == null) {
            LOG.warn("BluetoothLeScanner unavailable for Xiaomi S400 {}", gbDevice.address)
            gbDevice.state = GBDevice.State.NOT_CONNECTED
            gbDevice.sendDeviceUpdateIntent(context)
            return false
        }

        stopScanQuietly()
        notifiedBadKey = false
        val filter = ScanFilter.Builder()
            .setDeviceAddress(gbDevice.address)
            .build()
        val settings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
            .build()

        return try {
            bleScanner.startScan(listOf(filter), settings, scanCallback)
            scanner = bleScanner
            scanActive = true
            gbDevice.state = GBDevice.State.INITIALIZED
            gbDevice.sendDeviceUpdateIntent(context)
            LOG.info("Xiaomi S400 passive MiBeacon v5 listener started for {}", gbDevice.address)
            true
        } catch (se: SecurityException) {
            LOG.warn("SecurityException starting Xiaomi S400 BLE scan: {}", se.message)
            gbDevice.state = GBDevice.State.NOT_CONNECTED
            gbDevice.sendDeviceUpdateIntent(context)
            false
        } catch (e: Exception) {
            LOG.warn("Failed starting Xiaomi S400 BLE scan: {}", e.message)
            gbDevice.state = GBDevice.State.NOT_CONNECTED
            gbDevice.sendDeviceUpdateIntent(context)
            false
        }
    }

    override fun dispose() {
        stopScanQuietly()
        cancelPendingFlush(gbDevice.address)
        gbDevice.state = GBDevice.State.NOT_CONNECTED
        gbDevice.sendDeviceUpdateIntent(context)
    }

    override fun useAutoConnect(): Boolean = false

    private fun stopScanQuietly() {
        val activeScanner = scanner
        if (scanActive && activeScanner != null) {
            runCatching { activeScanner.stopScan(scanCallback) }
        }
        scanActive = false
        scanner = null
    }

    private fun onDecryptError() {
        if (notifiedBadKey) return
        notifiedBadKey = true
        reportPairingError(context.getString(R.string.xiaomi_scale_s400_decrypt_failed), true)
    }

    companion object {
        private val LOG = LoggerFactory.getLogger(XiaomiScaleS400Support::class.java)
        private val MIBEACON_PARCEL_UUID = ParcelUuid(XiaomiScaleS400Protocol.SERVICE_UUID_MIBEACON)
        private const val PACKET2_FALLBACK_FLUSH_MS = 4_000L

        private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
        private val aggregators = ConcurrentHashMap<String, XiaomiScaleS400Aggregator>()
        private val pendingFlushRunnables = ConcurrentHashMap<String, Runnable>()

        /**
         * Processes a `0xFE95` MiBeacon service-data payload delivered by Android 8+ hardware-filtered
         * background BLE scan wakeups ([VitaBridgeScaleWakeReceiver]), so weigh-ins are captured
         * even if the first packet arrived while the app was waking from Doze.
         */
        @JvmStatic
        fun handleBackgroundScanResult(context: Context, device: GBDevice, serviceData: ByteArray) {
            handleServiceData(context.applicationContext, device, serviceData, fromSupport = null)
        }

        private fun handleServiceData(
            context: Context,
            device: GBDevice,
            serviceData: ByteArray,
            fromSupport: XiaomiScaleS400Support?,
        ) {
            val address = device.address ?: return
            val bindkey = readBindkey(address)
            when (val parsed = XiaomiScaleS400Protocol.parseAdvertisement(serviceData, address, bindkey)) {
                is XiaomiScaleS400Protocol.ParseResult.Parsed -> {
                    if (VitaBridgeScaleBindkeyState.markParsed(context, address)) {
                        device.sendDeviceUpdateIntent(context)
                    }
                    val key = address.uppercase(Locale.US)
                    val aggregator = aggregators.getOrPut(key) { XiaomiScaleS400Aggregator() }
                    val nowMs = System.currentTimeMillis()
                    val completed = aggregator.onPacket(parsed.packet, nowMs)
                    if (completed != null) {
                        cancelPendingFlush(key)
                        persistWeighIn(context, device, completed)
                    } else if (aggregator.hasPendingLowPacket) {
                        schedulePendingFlush(context, device, key, aggregator)
                    }
                }
                XiaomiScaleS400Protocol.ParseResult.InvalidBindkey -> {
                    LOG.warn("Xiaomi S400 decryption failed for {} (check 32-char Mi Home bindkey)", address)
                    if (VitaBridgeScaleBindkeyState.markDecryptFailure(context, address)) {
                        device.sendDeviceUpdateIntent(context)
                    }
                    fromSupport?.onDecryptError()
                }
                XiaomiScaleS400Protocol.ParseResult.MissingBindkey -> {
                    LOG.warn("Xiaomi S400 bindkey not configured for {}", address)
                }
                XiaomiScaleS400Protocol.ParseResult.Ignored -> Unit
            }
        }

        private fun schedulePendingFlush(
            context: Context,
            device: GBDevice,
            key: String,
            aggregator: XiaomiScaleS400Aggregator,
        ) {
            cancelPendingFlush(key)
            val appCtx = context.applicationContext
            val runnable = Runnable {
                pendingFlushRunnables.remove(key)
                val flushed = aggregator.flushPending(System.currentTimeMillis())
                if (flushed != null) {
                    LOG.info("Xiaomi S400 flushed pending 50 kHz packet for {} after timeout", device.address)
                    persistWeighIn(appCtx, device, flushed)
                }
            }
            pendingFlushRunnables[key] = runnable
            mainHandler.postDelayed(runnable, PACKET2_FALLBACK_FLUSH_MS)
        }

        private fun cancelPendingFlush(address: String?) {
            val key = address?.uppercase(Locale.US) ?: return
            pendingFlushRunnables.remove(key)?.let { mainHandler.removeCallbacks(it) }
        }

        private fun persistWeighIn(
            context: Context,
            device: GBDevice,
            weighIn: XiaomiScaleS400Protocol.CompletedWeighIn,
        ) {
            if (weighIn.weightKg <= 0f) return
            val impedanceOhm = weighIn.effectiveImpedanceOhm
            LOG.info(
                "Xiaomi S400 recorded weight={} kg, impLow={}, impHigh={}, effectiveImp={} ohm, hr={}",
                weighIn.weightKg,
                weighIn.impedanceLowOhm,
                weighIn.impedanceHighOhm,
                impedanceOhm,
                weighIn.heartRateBpm,
            )
            try {
                GBApplication.acquireDB().use { handler ->
                    val provider = GenericWeightSampleProvider(device, handler.daoSession)
                    val sample = GenericWeightSample().apply {
                        timestamp = weighIn.timestampMillis
                        weightKg = weighIn.weightKg
                        this.impedanceOhm = impedanceOhm
                    }
                    provider.persistSamples(sample, context)
                }
                GB.signalActivityDataFinish(device)
                if (VitaBridgeUiMode.isEnabled()) {
                    if (impedanceOhm != null) {
                        VitaBridgeScaleBanner.showBodyCompositionRecorded(context)
                    } else {
                        VitaBridgeScaleBanner.showWeightRecorded(context, weighIn.weightKg)
                    }
                    VitaBridgeScalePowerManager.onScaleReadingRecorded(context, device)
                } else {
                    GB.toast(context.getString(R.string.weight_kg, weighIn.weightKg), Toast.LENGTH_SHORT, GB.INFO)
                }
            } catch (e: Exception) {
                LOG.error("Error saving Xiaomi S400 weight sample", e)
            }
        }

        private fun readBindkey(address: String?): String? {
            if (address.isNullOrBlank()) return null
            return runCatching {
                GBApplication.getDeviceSpecificSharedPrefs(address)
                    .getString(DeviceSettingsPreferenceConst.PREF_AUTH_KEY, null)
            }.getOrNull()
        }

        private fun hasScanPermission(context: Context): Boolean =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) ==
                    PackageManager.PERMISSION_GRANTED
            } else {
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                    PackageManager.PERMISSION_GRANTED
            }
    }
}
