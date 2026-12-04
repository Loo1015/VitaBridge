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
import androidx.work.WorkManager
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.preferences.HealthConnectPreferencesActivity
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Concurrency guard preventing overlapping Health Connect syncs, device BLE reads,
 * and VitaBridge hub pull/export tasks from colliding.
 */
object VitaBridgeHealthConnectSyncGuard {
    private val vitaBridgeSyncActive = AtomicBoolean(false)

    @JvmStatic
    fun setVitaBridgeSyncActive(active: Boolean) {
        vitaBridgeSyncActive.set(active)
    }

    @JvmStatic
    fun isVitaBridgeSyncActive(): Boolean = vitaBridgeSyncActive.get()

    /**
     * Checks whether any device BLE fetch, Health Connect worker, or VitaBridge hub sync
     * is currently running. Returns a user-facing localized error reason if busy, or null if idle.
     */
    @JvmStatic
    fun checkBusyReason(context: Context): String? {
        // 1. Check if any paired wearable/scale is currently busy fetching recorded data
        val busyDevice = runCatching {
            GBApplication.app().deviceManager.devices.firstOrNull { it.isBusy }
        }.getOrNull()
        if (busyDevice != null) {
            val task = busyDevice.busyTask?.takeIf { it.isNotBlank() }
            return if (task != null) {
                context.getString(R.string.vb_r2_hc_guard_device_busy_with_task, busyDevice.aliasOrName, task)
            } else {
                context.getString(R.string.vb_r2_hc_guard_device_busy, busyDevice.aliasOrName)
            }
        }

        // Queued Health Connect work also conflicts with a new manual pull or write.
        val hcRunning = runCatching {
            val infos = WorkManager.getInstance(context.applicationContext)
                .getWorkInfosByTag(HealthConnectPreferencesActivity.HealthConnectPreferencesFragment.HEALTH_CONNECT_SYNC_WORKER_TAG)
                .get(1500L, TimeUnit.MILLISECONDS)
            infos.any { !it.state.isFinished }
        }.getOrDefault(false)
        if (hcRunning) {
            return context.getString(R.string.vb_r2_hc_guard_hc_running)
        }

        // 3. Check if VitaBridge delta sync / export is running
        if (vitaBridgeSyncActive.get()) {
            return context.getString(R.string.vb_r2_hc_guard_sync_active)
        }

        return null
    }
}
