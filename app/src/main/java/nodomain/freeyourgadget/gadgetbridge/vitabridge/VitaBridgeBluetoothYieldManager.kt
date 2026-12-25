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

import android.app.AlarmManager
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService
import nodomain.freeyourgadget.gadgetbridge.service.DeviceCommunicationService
import nodomain.freeyourgadget.gadgetbridge.util.permissions.GBPermission
import org.slf4j.LoggerFactory
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Brand-neutral temporary Bluetooth yield ("coexistence") manager.
 *
 * Allows any paired wearable or scale to temporarily release its Bluetooth link so the user can
 * open the official vendor app (e.g. NFC transit/access card recharge, firmware updates, or
 * vendor-only settings) without unbinding or losing keys, and automatically (or manually) resume
 * VitaBridge control afterward.
 */
object VitaBridgeBluetoothYieldManager {
    private val LOG = LoggerFactory.getLogger(VitaBridgeBluetoothYieldManager::class.java)

    const val ACTION_YIELD_STATE_CHANGED =
        "nodomain.freeyourgadget.gadgetbridge.vitabridge.ACTION_YIELD_STATE_CHANGED"
    const val ACTION_YIELD_EXPIRY_ALARM =
        "nodomain.freeyourgadget.gadgetbridge.vitabridge.ACTION_YIELD_EXPIRY_ALARM"
    const val EXTRA_DEVICE_ADDRESS = "extra_device_address"

    private const val PREFS_NAME = "vitabridge_bt_yield"
    private const val KEY_ADDRESSES = "yielded_addresses"
    private const val KEY_STARTED_PREFIX = "started:"
    private const val KEY_UNTIL_PREFIX = "until:"
    private const val CLOCK_ROLLBACK_TOLERANCE_MS = 60_000L
    private const val ALARM_REQUEST_CODE = 0x5643

    enum class YieldDuration(val durationMs: Long) {
        MINUTES_30(30L * 60_000L),
        HOURS_2(2L * 60L * 60_000L),
        INDEFINITE(-1L),
    }

    data class YieldState(
        val normalizedAddress: String,
        val startedAtMs: Long,
        val untilMs: Long,
    ) {
        val isIndefinite: Boolean
            get() = untilMs == Long.MAX_VALUE
    }

    private val lock = Any()
    private val cache = ConcurrentHashMap<String, YieldState>()

    @Volatile
    private var loadedPrefs: SharedPreferences? = null

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val expiryRunnables = ConcurrentHashMap<String, Runnable>()

    // ---- Pure helpers (plain JVM friendly) -----------------------------------------------------

    internal fun normalizeAddress(address: String?): String =
        address?.trim()?.uppercase(Locale.US).orEmpty()

    internal fun isStateActive(state: YieldState?, nowMs: Long): Boolean {
        if (state == null) return false
        if (state.isIndefinite) return true
        // Clock rolled back by more than 60s -> fail open so the device is never stuck offline.
        if (nowMs < state.startedAtMs - CLOCK_ROLLBACK_TOLERANCE_MS) return false
        return nowMs < state.untilMs
    }

    internal fun remainingMsForState(state: YieldState?, nowMs: Long): Long {
        if (!isStateActive(state, nowMs)) return 0L
        val active = state ?: return 0L
        if (active.isIndefinite) return Long.MAX_VALUE
        return (active.untilMs - nowMs).coerceAtLeast(0L)
    }

    internal fun formatCountdown(remainingMs: Long): String {
        val totalSeconds = (remainingMs.coerceAtLeast(0L) + 999L) / 1000L
        return if (totalSeconds >= 3600L) {
            val hours = totalSeconds / 3600L
            val minutes = (totalSeconds % 3600L) / 60L
            val seconds = totalSeconds % 60L
            String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
        } else {
            val minutes = totalSeconds / 60L
            val seconds = totalSeconds % 60L
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    // ---- Read-only queries (never mutate storage, never call GBApplication.getContext()) -------

    @JvmStatic
    @JvmOverloads
    fun isYielded(
        context: Context?,
        address: String?,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (context == null) return false
        val norm = normalizeAddress(address)
        if (norm.isEmpty()) return false
        ensureLoaded(context)
        return isStateActive(cache[norm], nowMs)
    }

    @JvmStatic
    fun isYielded(device: GBDevice?): Boolean {
        if (device == null) return false
        return isYielded(GBApplication.appOrNull(), device.address)
    }

    @JvmStatic
    fun isYielded(address: String?): Boolean {
        return isYielded(GBApplication.appOrNull(), address)
    }

    @JvmStatic
    @JvmOverloads
    fun getActiveState(
        context: Context,
        address: String?,
        nowMs: Long = System.currentTimeMillis(),
    ): YieldState? {
        val norm = normalizeAddress(address)
        if (norm.isEmpty()) return null
        ensureLoaded(context)
        val state = cache[norm]
        return if (isStateActive(state, nowMs)) state else null
    }

    @JvmStatic
    @JvmOverloads
    fun remainingMs(
        context: Context,
        address: String?,
        nowMs: Long = System.currentTimeMillis(),
    ): Long {
        val norm = normalizeAddress(address)
        if (norm.isEmpty()) return 0L
        ensureLoaded(context)
        return remainingMsForState(cache[norm], nowMs)
    }

    @JvmStatic
    @JvmOverloads
    fun getActiveYieldedAddresses(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
    ): Set<String> {
        ensureLoaded(context)
        val result = LinkedHashSet<String>()
        for ((addr, state) in cache) {
            if (isStateActive(state, nowMs)) {
                result.add(addr)
            }
        }
        return result
    }

    // ---- State mutations & expiry processing ---------------------------------------------------

    @JvmStatic
    @JvmOverloads
    fun yieldDevice(
        context: Context,
        device: GBDevice,
        duration: YieldDuration,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        val normAddr = normalizeAddress(device.address)
        if (normAddr.isEmpty()) return
        val appCtx = appContext(context)
        ensureLoaded(appCtx)

        val untilMs = if (duration == YieldDuration.INDEFINITE) {
            Long.MAX_VALUE
        } else {
            nowMs + duration.durationMs
        }
        val state = YieldState(normAddr, nowMs, untilMs)

        synchronized(lock) {
            val sp = prefs(appCtx)
            val addresses = HashSet(sp.getStringSet(KEY_ADDRESSES, emptySet()) ?: emptySet())
            addresses.add(normAddr)
            cache[normAddr] = state
            sp.edit {
                putStringSet(KEY_ADDRESSES, HashSet(addresses))
                putLong(KEY_STARTED_PREFIX + normAddr, nowMs)
                putLong(KEY_UNTIL_PREFIX + normAddr, untilMs)
            }
        }

        if (VitaBridgeScalePowerManager.isScaleDevice(device)) {
            VitaBridgeScalePowerManager.cancelPendingWakeAndSleep(normAddr)
            VitaBridgeScalePowerManager.syncHardwareScanWatch(appCtx)
        }

        reschedulePendingTimers(appCtx, nowMs)

        runCatching {
            GBApplication.appOrNull()?.let { GBApplication.deviceService(device).disconnect() }
        }.onFailure { e ->
            LOG.warn("Failed to disconnect yielded device {}: {}", normAddr, e.message)
        }

        broadcastYieldStateChanged(appCtx, normAddr)
    }

    @JvmStatic
    fun resumeDevice(context: Context, device: GBDevice) {
        val appCtx = appContext(context)
        clearYield(appCtx, device.address)

        if (VitaBridgeScalePowerManager.isScaleDevice(device)) {
            VitaBridgeScalePowerManager.syncHardwareScanWatch(appCtx)
            if (VitaBridgeScalePowerManager.shouldAllowAutoReconnect(device) &&
                !VitaBridgeScalePowerManager.isManagedByHardwareScan(device)
            ) {
                runCatching {
                    GBApplication.appOrNull()?.let { GBApplication.deviceService(device).connect() }
                }.onFailure { e ->
                    LOG.warn("Failed to resume scale {}: {}", device.address, e.message)
                }
            }
        } else if (runCatching { device.deviceCoordinator.isConnectable }.getOrDefault(false)) {
            runCatching {
                GBApplication.appOrNull()?.let { GBApplication.deviceService(device).connect() }
            }.onFailure { e ->
                LOG.warn("Failed to resume wearable {}: {}", device.address, e.message)
            }
        }
    }

    @JvmStatic
    fun clearYield(context: Context?, address: String?) {
        if (context == null) return
        val norm = normalizeAddress(address)
        if (norm.isEmpty()) return
        val appCtx = appContext(context)
        ensureLoaded(appCtx)

        var removed = false
        synchronized(lock) {
            val hadCache = cache.remove(norm) != null
            val sp = prefs(appCtx)
            val addresses = HashSet(sp.getStringSet(KEY_ADDRESSES, emptySet()) ?: emptySet())
            val hadPref = addresses.remove(norm) ||
                sp.contains(KEY_STARTED_PREFIX + norm) ||
                sp.contains(KEY_UNTIL_PREFIX + norm)
            if (hadCache || hadPref) {
                removed = true
                sp.edit {
                    putStringSet(KEY_ADDRESSES, HashSet(addresses))
                    remove(KEY_STARTED_PREFIX + norm)
                    remove(KEY_UNTIL_PREFIX + norm)
                }
            }
        }

        if (!removed) return
        cancelHandlerFor(norm)
        reschedulePendingTimers(appCtx, System.currentTimeMillis())
        broadcastYieldStateChanged(appCtx, norm)
    }

    @JvmStatic
    fun clearAllYields(context: Context?) {
        if (context == null) return
        val appCtx = appContext(context)
        ensureLoaded(appCtx)

        val removedAddresses: List<String>
        synchronized(lock) {
            val sp = prefs(appCtx)
            val prefAddresses = HashSet(sp.getStringSet(KEY_ADDRESSES, emptySet()) ?: emptySet())
            val all = LinkedHashSet<String>()
            all.addAll(cache.keys)
            for (raw in prefAddresses) {
                val norm = normalizeAddress(raw)
                if (norm.isNotEmpty()) all.add(norm)
            }
            removedAddresses = all.toList()
            if (removedAddresses.isNotEmpty()) {
                cache.clear()
                sp.edit {
                    putStringSet(KEY_ADDRESSES, HashSet())
                    for (addr in removedAddresses) {
                        remove(KEY_STARTED_PREFIX + addr)
                        remove(KEY_UNTIL_PREFIX + addr)
                    }
                }
            }
        }

        if (removedAddresses.isEmpty()) return
        cancelAllHandlers()
        reschedulePendingTimers(appCtx, System.currentTimeMillis())
        broadcastYieldStateChanged(appCtx, null)
    }

    @JvmStatic
    @JvmOverloads
    fun processExpiredYields(
        context: Context,
        nowMs: Long = System.currentTimeMillis(),
        allowReconnect: Boolean = true,
    ) {
        val appCtx = appContext(context)
        ensureLoaded(appCtx)

        val expired = mutableListOf<String>()
        synchronized(lock) {
            val sp = prefs(appCtx)
            val addresses = HashSet(sp.getStringSet(KEY_ADDRESSES, emptySet()) ?: emptySet())
            val toRemove = cache.entries
                .filter { (_, state) -> !isStateActive(state, nowMs) }
                .map { it.key }
            if (toRemove.isNotEmpty()) {
                sp.edit {
                    for (addr in toRemove) {
                        cache.remove(addr)
                        addresses.remove(addr)
                        remove(KEY_STARTED_PREFIX + addr)
                        remove(KEY_UNTIL_PREFIX + addr)
                        expired.add(addr)
                    }
                    putStringSet(KEY_ADDRESSES, HashSet(addresses))
                }
            }
        }

        for (addr in expired) {
            cancelHandlerFor(addr)
            broadcastYieldStateChanged(appCtx, addr)
        }

        // Always rebuild pending Handler/AlarmManager timers (e.g. after process restart),
        // or cancel stale alarms when no timed yield remains active.
        reschedulePendingTimers(appCtx, nowMs)

        if (expired.isEmpty() || !allowReconnect) return

        val adapter = runCatching { BluetoothAdapter.getDefaultAdapter() }.getOrNull()
        if (adapter == null || !adapter.isEnabled) return
        if (!runCatching { GBPermission.BLUETOOTH.isGranted(appCtx) }.getOrDefault(false)) return

        val app = GBApplication.appOrNull() ?: return
        for (addr in expired) {
            val device = app.deviceManager.getDeviceByAddress(addr) ?: continue
            val connectable = runCatching { device.deviceCoordinator.isConnectable }.getOrDefault(false)
            if (!connectable || device.state != GBDevice.State.NOT_CONNECTED) continue
            if (VitaBridgeScalePowerManager.isScaleDevice(device)) {
                VitaBridgeScalePowerManager.syncHardwareScanWatch(appCtx)
                if (VitaBridgeScalePowerManager.shouldAllowAutoReconnect(device) &&
                    !VitaBridgeScalePowerManager.isManagedByHardwareScan(device)
                ) {
                    requestReconnect(appCtx, device)
                }
            } else {
                val autoReconnect = runCatching { GBApplication.getPrefs().getAutoReconnect(device) }
                    .getOrDefault(false)
                if (autoReconnect) {
                    requestReconnect(appCtx, device)
                }
            }
        }
    }

    internal fun buildReconnectIntent(context: Context, device: GBDevice): Intent =
        Intent(context, DeviceCommunicationService::class.java)
            .setAction(DeviceService.ACTION_CONNECT)
            .putExtra(DeviceService.EXTRA_CONNECT_FIRST_TIME, false)
            .putExtra(GBDevice.EXTRA_DEVICE, device)

    private fun requestReconnect(appCtx: Context, device: GBDevice) {
        runCatching {
            ContextCompat.startForegroundService(appCtx, buildReconnectIntent(appCtx, device))
        }.onFailure { e ->
            LOG.warn("Failed to reconnect expired device {}: {}", device.address, e.message)
        }
    }

    // ---- Internal timer & persistence helpers --------------------------------------------------

    private fun appContext(context: Context): Context = context.applicationContext ?: context

    private fun prefs(context: Context): SharedPreferences =
        appContext(context).getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private fun ensureLoaded(context: Context) {
        val sp = prefs(context)
        if (loadedPrefs === sp) return
        synchronized(lock) {
            if (loadedPrefs === sp) return
            val addresses = HashSet(sp.getStringSet(KEY_ADDRESSES, emptySet()) ?: emptySet())
            cache.clear()
            for (rawAddr in addresses) {
                val norm = normalizeAddress(rawAddr)
                if (norm.isEmpty()) continue
                val started = sp.getLong(KEY_STARTED_PREFIX + norm, 0L)
                val until = sp.getLong(KEY_UNTIL_PREFIX + norm, 0L)
                if (until > 0L) {
                    cache[norm] = YieldState(norm, started, until)
                }
            }
            loadedPrefs = sp
        }
    }

    private fun reschedulePendingTimers(appCtx: Context, nowMs: Long) {
        cancelAllHandlers()
        val activeTimed = cache.values.filter { !it.isIndefinite && isStateActive(it, nowMs) }
        for (state in activeTimed) {
            val delayMs = (state.untilMs - nowMs).coerceAtLeast(0L)
            val runnable = Runnable {
                expiryRunnables.remove(state.normalizedAddress)
                processExpiredYields(appCtx)
            }
            expiryRunnables[state.normalizedAddress] = runnable
            runCatching { mainHandler.postDelayed(runnable, delayMs) }
        }

        val alarmManager = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = buildExpiryPendingIntent(appCtx)
        val soonestRemaining = activeTimed.minOfOrNull { (it.untilMs - nowMs).coerceAtLeast(0L) }
        if (soonestRemaining != null) {
            val triggerAtElapsed = SystemClock.elapsedRealtime() + soonestRemaining
            runCatching {
                alarmManager.setAndAllowWhileIdle(
                    AlarmManager.ELAPSED_REALTIME_WAKEUP,
                    triggerAtElapsed,
                    pendingIntent,
                )
            }.onFailure { e ->
                LOG.warn("Failed to schedule yield expiry alarm: {}", e.message)
            }
        } else {
            runCatching { alarmManager.cancel(pendingIntent) }
        }
    }

    private fun buildExpiryPendingIntent(appCtx: Context): PendingIntent {
        val intent = Intent(appCtx, VitaBridgeYieldExpiryReceiver::class.java).apply {
            action = ACTION_YIELD_EXPIRY_ALARM
        }
        return PendingIntent.getBroadcast(
            appCtx,
            ALARM_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun cancelHandlerFor(normAddress: String) {
        expiryRunnables.remove(normAddress)?.let { runnable ->
            runCatching { mainHandler.removeCallbacks(runnable) }
        }
    }

    private fun cancelAllHandlers() {
        val existing = expiryRunnables.values.toList()
        expiryRunnables.clear()
        for (runnable in existing) {
            runCatching { mainHandler.removeCallbacks(runnable) }
        }
    }

    private fun broadcastYieldStateChanged(appCtx: Context, normAddress: String?) {
        val intent = Intent(ACTION_YIELD_STATE_CHANGED).apply {
            if (!normAddress.isNullOrEmpty()) {
                putExtra(EXTRA_DEVICE_ADDRESS, normAddress)
            }
        }
        runCatching { LocalBroadcastManager.getInstance(appCtx).sendBroadcast(intent) }
    }

    // ---- Test helpers --------------------------------------------------------------------------

    internal fun clearMemoryCacheForTest() {
        synchronized(lock) {
            cache.clear()
            loadedPrefs = null
        }
        cancelAllHandlers()
    }

    internal fun resetForTest(context: Context? = null) {
        synchronized(lock) {
            cache.clear()
            loadedPrefs = null
            if (context != null) {
                prefs(context).edit { clear() }
            }
        }
        cancelAllHandlers()
    }
}
