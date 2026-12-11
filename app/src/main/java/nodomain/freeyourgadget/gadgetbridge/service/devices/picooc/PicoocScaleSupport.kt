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
package nodomain.freeyourgadget.gadgetbridge.service.devices.picooc

import android.Manifest
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.SparseArray
import android.widget.Toast
import androidx.core.content.ContextCompat
import nodomain.freeyourgadget.gadgetbridge.GBApplication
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
 * Passive BLE manufacturer-data listener for the PICOOC Mini Lite (`PICOOC-L`) scale.
 */
class PicoocScaleSupport : AbstractBluetoothDeviceSupport() {

    private var scanner: BluetoothLeScanner? = null
    private var scanActive = false

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(callbackType: Int, result: ScanResult) {
            handleManufacturerSparseArray(context, gbDevice, result.scanRecord?.manufacturerSpecificData)
        }

        override fun onBatchScanResults(results: List<ScanResult>) {
            for (res in results) {
                handleManufacturerSparseArray(context, gbDevice, res.scanRecord?.manufacturerSpecificData)
            }
        }

        override fun onScanFailed(errorCode: Int) {
            LOG.warn("PICOOC scale BLE scan failed with errorCode={}", errorCode)
            scanActive = false
            gbDevice.state = GBDevice.State.NOT_CONNECTED
            gbDevice.sendDeviceUpdateIntent(context)
        }
    }

    override fun connect(): Boolean {
        if (!hasScanPermission(context)) {
            LOG.warn("PICOOC scale missing BLE scan permission")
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
        val filter = ScanFilter.Builder().setDeviceAddress(gbDevice.address).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_POWER).build()
        return try {
            bleScanner.startScan(listOf(filter), settings, scanCallback)
            scanner = bleScanner
            scanActive = true
            gbDevice.state = GBDevice.State.INITIALIZED
            gbDevice.sendDeviceUpdateIntent(context)
            true
        } catch (ex: Exception) {
            LOG.warn("PICOOC scale startScan failed", ex)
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

    private data class DedupState(
        val weightKg: Float,
        val impedanceOhm: Int?,
        val timestampMs: Long,
    )

    companion object {
        private val LOG = LoggerFactory.getLogger(PicoocScaleSupport::class.java)
        private const val DEDUP_WINDOW_MS = 10_000L
        private val dedupStates = ConcurrentHashMap<String, DedupState>()

        @JvmStatic
        fun handleBackgroundScanResult(context: Context, device: GBDevice, scanResult: ScanResult) {
            handleManufacturerSparseArray(
                context.applicationContext,
                device,
                scanResult.scanRecord?.manufacturerSpecificData,
            )
        }

        private fun handleManufacturerSparseArray(
            context: Context,
            device: GBDevice,
            sparse: SparseArray<ByteArray>?,
        ) {
            if (sparse == null || sparse.size() == 0) return
            var parsed: PicoocScaleProtocol.Frame? = null
            for (i in 0 until sparse.size()) {
                val frame = PicoocScaleProtocol.parse(sparse.keyAt(i), sparse.valueAt(i))
                if (frame != null && frame.complete) {
                    parsed = frame
                    break
                }
            }
            if (parsed == null) return

            val address = device.address?.uppercase(Locale.US) ?: return
            val nowMs = System.currentTimeMillis()
            val impInt = parsed.impedanceOhm?.let { Math.round(it) }?.takeIf { it > 0 }
            val prev = dedupStates[address]
            if (prev != null &&
                nowMs - prev.timestampMs < DEDUP_WINDOW_MS &&
                abs(prev.weightKg - parsed.weightKg) <= 0.05f &&
                (impInt == null || prev.impedanceOhm == impInt)
            ) {
                return
            }
            dedupStates[address] = DedupState(parsed.weightKg, impInt, nowMs)
            persistWeighIn(context, device, parsed.weightKg, impInt, nowMs)
        }

        private fun persistWeighIn(
            context: Context,
            device: GBDevice,
            weightKg: Float,
            impedanceOhm: Int?,
            timestampMillis: Long,
        ) {
            try {
                GBApplication.acquireDB().use { db ->
                    val provider = GenericWeightSampleProvider(device, db.daoSession)
                    val sample = GenericWeightSample().apply {
                        timestamp = timestampMillis
                        this.weightKg = weightKg
                        if (impedanceOhm != null) {
                            this.impedanceOhm = impedanceOhm
                        }
                    }
                    provider.persistSamples(sample, context)
                }
                GB.signalActivityDataFinish(device)
                LOG.info("Saved PICOOC scale weigh-in: {} kg, impedance={} ohm", weightKg, impedanceOhm)
                if (VitaBridgeUiMode.isEnabled()) {
                    if (impedanceOhm != null) {
                        VitaBridgeScaleBanner.showBodyCompositionRecorded(context)
                    } else {
                        VitaBridgeScaleBanner.showWeightRecorded(context, weightKg)
                    }
                    VitaBridgeScalePowerManager.onScaleReadingRecorded(context, device)
                } else {
                    GB.toast(context, String.format(Locale.US, "%.2f kg", weightKg), Toast.LENGTH_SHORT, GB.INFO)
                }
            } catch (ex: Exception) {
                LOG.error("Failed to save PICOOC scale measurement", ex)
            }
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
