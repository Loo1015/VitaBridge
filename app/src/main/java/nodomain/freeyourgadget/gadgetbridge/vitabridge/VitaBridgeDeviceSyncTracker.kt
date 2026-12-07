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

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.IntentCompat
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice

/** Tracks completion even when the Devices tab has no view. */
internal class VitaBridgeDeviceSyncTracker(context: Context) : BroadcastReceiver() {
    private val broadcasts = LocalBroadcastManager.getInstance(context)
    private val prefs = VitaBridgePrefs(context)
    private val busyAddresses = mutableSetOf<String>()

    fun register() = broadcasts.registerReceiver(this, IntentFilter().apply {
        addAction(GBApplication.ACTION_NEW_DATA)
        addAction(GBDevice.ACTION_DEVICE_CHANGED)
    })

    fun unregister() = broadcasts.unregisterReceiver(this)

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == GBApplication.ACTION_NEW_DATA) {
            // Invalidate detail cache even when VitaBridgeMetricDetailActivity is not open
            // (or when a driver broadcasts ACTION_NEW_DATA without a device extra).
            VitaBridgeMetricDetailRepository.invalidateCache()
        }
        val device = IntentCompat.getParcelableExtra(intent, GBDevice.EXTRA_DEVICE, GBDevice::class.java) ?: return
        val address = device.address?.takeIf { it.isNotBlank() } ?: return
        if (VitaBridgeScalePowerManager.isScaleDevice(device)) return

        when (intent.action) {
            GBApplication.ACTION_NEW_DATA -> {
                // Some drivers emit both signals for one sync.
                busyAddresses.remove(address)
                prefs.recordDeviceSync(address, System.currentTimeMillis())
            }
            GBDevice.ACTION_DEVICE_CHANGED -> {
                if (device.isBusy) {
                    busyAddresses.add(address)
                } else if (busyAddresses.remove(address) && device.isInitialized) {
                    prefs.recordDeviceSync(address, System.currentTimeMillis())
                    VitaBridgeMetricDetailRepository.invalidateCache()
                }
            }
        }
    }
}
