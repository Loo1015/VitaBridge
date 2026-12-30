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
import androidx.core.content.edit
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceManager
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.BondingUtil
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs
import org.slf4j.LoggerFactory
import java.util.Locale

/**
 * Brand-neutral device archive manager that decouples "Remove pairing" from destructive
 * SQLite deletion.
 *
 * Archiving a device disconnects it, removes its system Bluetooth bond, disables automatic
 * reconnects, and moves it out of the active Devices list — while keeping its `DEVICE` row
 * and all historical SQLite tables intact so Today, Detail charts, Workouts, and Cloud stay
 * complete. Re-pairing the same MAC automatically unarchives it with history preserved.
 */
object VitaBridgeDeviceArchiveManager {
    private val LOG = LoggerFactory.getLogger(VitaBridgeDeviceArchiveManager::class.java)
    private const val PREFS_NAME = "vitabridge_archived_devices"
    private const val KEY_ARCHIVED_ADDRESSES = "archived_addresses"

    private val lock = Any()

    @Volatile
    private var cachedAddresses: Set<String>? = null

    @JvmStatic
    fun normalizeAddress(address: String?): String =
        address?.trim()?.uppercase(Locale.US).orEmpty()

    @JvmStatic
    fun isArchived(device: GBDevice?): Boolean {
        if (device == null) return false
        val ctx = GBApplication.appOrNull() ?: return false
        return isArchived(ctx, device.address)
    }

    @JvmStatic
    fun isArchived(context: Context?, address: String?): Boolean {
        val norm = normalizeAddress(address)
        if (norm.isEmpty() || context == null) return false
        return norm in getArchivedAddresses(context)
    }

    @JvmStatic
    fun getArchivedAddresses(context: Context): Set<String> {
        cachedAddresses?.let { return it }
        return synchronized(lock) {
            cachedAddresses?.let { return@synchronized it }
            val appCtx = context.applicationContext ?: context
            val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val loaded = prefs.getStringSet(KEY_ARCHIVED_ADDRESSES, emptySet())
                .orEmpty()
                .map(::normalizeAddress)
                .filter { it.isNotEmpty() }
                .toSet()
            cachedAddresses = loaded
            loaded
        }
    }

    @JvmStatic
    fun archive(context: Context?, address: String?) {
        val norm = normalizeAddress(address)
        if (norm.isEmpty() || context == null) return
        synchronized(lock) {
            val updated = getArchivedAddresses(context) + norm
            persistLocked(context, updated)
        }
        LOG.info("Archived device {} (local history preserved)", norm)
    }

    @JvmStatic
    fun unarchive(context: Context?, address: String?) {
        val norm = normalizeAddress(address)
        if (norm.isEmpty() || context == null) return
        val changed = synchronized(lock) {
            val current = getArchivedAddresses(context)
            if (norm !in current) {
                false
            } else {
                persistLocked(context, current - norm)
                true
            }
        }
        if (changed) {
            LOG.info("Unarchived device {}", norm)
        }
    }

    /**
     * Safely unpairs [device] without deleting its database rows or historical samples.
     */
    @JvmStatic
    fun archiveAndUnpair(context: Context, device: GBDevice) {
        val appCtx = context.applicationContext ?: context
        val address = device.address
        runCatching {
            if (device.isConnected || device.isConnecting) {
                GBApplication.deviceService(device).disconnect()
            }
        }.onFailure { LOG.warn("Failed disconnecting device {} before archive", address, it) }

        runCatching {
            VitaBridgeBluetoothYieldManager.clearYield(appCtx, address)
        }

        runCatching {
            val prefs = GBApplication.getPrefs()
            val lastAddresses = prefs.getStringSet(GBPrefs.LAST_DEVICE_ADDRESSES, emptySet())
            if (lastAddresses != null && address in lastAddresses) {
                val updated = HashSet(lastAddresses).apply { remove(address) }
                prefs.preferences?.edit()?.putStringSet(GBPrefs.LAST_DEVICE_ADDRESSES, updated)?.apply()
            }
        }

        archive(appCtx, address)

        runCatching {
            BondingUtil.Unpair(appCtx, address)
        }.onFailure { LOG.warn("Failed removing Bluetooth bond for {}", address, it) }

        runCatching {
            LocalBroadcastManager.getInstance(appCtx)
                .sendBroadcast(Intent(DeviceManager.ACTION_REFRESH_DEVICELIST))
        }
    }

    internal fun reloadCacheForTest() {
        synchronized(lock) {
            cachedAddresses = null
        }
    }

    internal fun clearForTest(context: Context) {
        synchronized(lock) {
            val appCtx = context.applicationContext ?: context
            appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit { clear() }
            cachedAddresses = emptySet()
        }
    }

    private fun persistLocked(context: Context, updated: Set<String>) {
        val appCtx = context.applicationContext ?: context
        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit {
            putStringSet(KEY_ARCHIVED_ADDRESSES, HashSet(updated))
        }
        cachedAddresses = updated
    }
}
