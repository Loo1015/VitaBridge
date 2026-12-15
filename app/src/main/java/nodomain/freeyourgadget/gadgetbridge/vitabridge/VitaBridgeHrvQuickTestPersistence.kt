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

import android.content.Context
import android.content.Intent
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.devices.ColmiHrvValueSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.ComputedHrvSummarySampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.GarminHrvValueSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.GenericHrvValueSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiHrvValueSampleProvider
import nodomain.freeyourgadget.gadgetbridge.entities.ColmiHrvValueSample
import nodomain.freeyourgadget.gadgetbridge.entities.GarminHrvValueSample
import nodomain.freeyourgadget.gadgetbridge.entities.GenericHrvValueSample
import nodomain.freeyourgadget.gadgetbridge.entities.HuaweiHrvValueSample
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHrvQuickTestEngine.HrvQuickTestResult
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeCalendarSheet
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodaySnapshotLoader
import org.slf4j.LoggerFactory
import kotlin.math.roundToInt

/**
 * Persists a completed 60-second HRV Quick Test RMSSD value into the device's native HRV sample
 * table, clears computed HRV and VitaBridge UI caches, and broadcasts [GBApplication.ACTION_NEW_DATA]
 * with [GBDevice.EXTRA_DEVICE] so Health Connect (`HrvSyncer`) and VitaBridge outlets sync immediately.
 */
object VitaBridgeHrvQuickTestPersistence {
    private val LOG = LoggerFactory.getLogger(VitaBridgeHrvQuickTestPersistence::class.java)

    /**
     * Persists [result] for [device]. Must be called off the main thread (e.g. `Dispatchers.IO + NonCancellable`).
     */
    @JvmStatic
    fun persistResult(context: Context, device: GBDevice, result: HrvQuickTestResult): Boolean {
        val appCtx = context.applicationContext
        val rmssdInt = result.rmssdMs.roundToInt().coerceIn(1, 200)
        val saved = runCatching {
            GBApplication.acquireDB().use { db ->
                val provider = device.deviceCoordinator.getHrvValueSampleProvider(device, db.daoSession)
                when (provider) {
                    is HuaweiHrvValueSampleProvider -> {
                        val sample = HuaweiHrvValueSample().apply {
                            timestamp = result.measuredAtMs
                            // Keep lastTimestamp at 0 so HuaweiDictionarySyncHRV.getLastFetchTimestamp()
                            // never advances past real overnight device dictionary records.
                            lastTimestamp = 0L
                            value = rmssdInt
                        }
                        provider.persistSamples(listOf(sample), appCtx)
                    }
                    is GenericHrvValueSampleProvider -> {
                        val sample = GenericHrvValueSample().apply {
                            timestamp = result.measuredAtMs
                            value = rmssdInt
                        }
                        provider.persistSamples(listOf(sample), appCtx)
                    }
                    is GarminHrvValueSampleProvider -> {
                        val sample = GarminHrvValueSample().apply {
                            timestamp = result.measuredAtMs
                            value = rmssdInt
                        }
                        provider.persistSamples(listOf(sample), appCtx)
                    }
                    is ColmiHrvValueSampleProvider -> {
                        val sample = ColmiHrvValueSample().apply {
                            timestamp = result.measuredAtMs
                            value = rmssdInt
                        }
                        provider.persistSamples(listOf(sample), appCtx)
                    }
                    else -> false
                }
            }
        }.onFailure { error ->
            LOG.warn("Unable to persist 60s HRV quick test result for {}", device.address, error)
        }.getOrDefault(false)

        if (saved) {
            ComputedHrvSummarySampleProvider.clearCache(device.address)
            VitaBridgeTodaySnapshotLoader.invalidateCache()
            VitaBridgeMetricDetailRepository.invalidateCache()
            VitaBridgeCalendarSheet.invalidateCache()
            val intent = Intent(GBApplication.ACTION_NEW_DATA)
                .putExtra(GBDevice.EXTRA_DEVICE, device)
            LocalBroadcastManager.getInstance(appCtx).sendBroadcast(intent)
        }
        return saved
    }
}
