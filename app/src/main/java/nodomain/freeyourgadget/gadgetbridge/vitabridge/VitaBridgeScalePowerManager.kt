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

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanSettings
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import org.slf4j.LoggerFactory
import java.time.LocalTime
import java.time.ZonedDateTime
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

enum class ScalePowerMode(val prefValue: String) {
    MANUAL_WAKE("manual_wake"),
    SCHEDULED_WINDOWS("scheduled_windows"),
    ALWAYS_LISTEN("always_listen");

    companion object {
        fun fromPref(raw: String?): ScalePowerMode {
            return entries.firstOrNull { it.prefValue == raw } ?: ALWAYS_LISTEN
        }
    }
}

data class ScalePowerPolicy(
    val mode: ScalePowerMode = ScalePowerMode.ALWAYS_LISTEN,
    val sleepAfterWeigh: Boolean = true,
    val sleepDelaySeconds: Int = 15,
    val morningEnabled: Boolean = true,
    val morningStartMinute: Int = 6 * 60 + 30, // 06:30
    val morningEndMinute: Int = 9 * 60 + 30,   // 09:30
    val eveningEnabled: Boolean = true,
    val eveningStartMinute: Int = 20 * 60,     // 20:00
    val eveningEndMinute: Int = 22 * 60 + 30   // 22:30
)

/**
 * Enforces real power-saving and reconnect scheduling for dormant BLE scales:
 * - MANUAL_WAKE: stays dormant (autoReconnect=false) until user taps "唤醒", then auto-disconnects.
 * - SCHEDULED_WINDOWS: allows background reconnect only within configured morning/evening windows.
 * - ALWAYS_LISTEN: keeps standard auto-reconnect enabled all day.
 * - Optional auto-sleep disconnects the scale N seconds after a stable reading is recorded.
 */
object VitaBridgeScalePowerManager {
    private val LOG = LoggerFactory.getLogger(VitaBridgeScalePowerManager::class.java)

    private const val KEY_MODE = "vitabridge_scale_power_mode"
    private const val KEY_SLEEP_AFTER_WEIGH = "vitabridge_scale_sleep_after_weigh"
    private const val KEY_SLEEP_DELAY_SEC = "vitabridge_scale_sleep_delay_sec"
    private const val KEY_MORNING_ENABLED = "vitabridge_scale_morning_enabled"
    private const val KEY_MORNING_START_MIN = "vitabridge_scale_morning_start_min"
    private const val KEY_MORNING_END_MIN = "vitabridge_scale_morning_end_min"
    private const val KEY_EVENING_ENABLED = "vitabridge_scale_evening_enabled"
    private const val KEY_EVENING_START_MIN = "vitabridge_scale_evening_start_min"
    private const val KEY_EVENING_END_MIN = "vitabridge_scale_evening_end_min"

    const val DEFAULT_TEMP_WAKE_MS = 3 * 60 * 1000L
    const val ACTION_SCALE_WINDOW_BOUNDARY =
        "nodomain.freeyourgadget.gadgetbridge.vitabridge.ACTION_SCALE_WINDOW_BOUNDARY"

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }
    private val tempWakeUntilMs = ConcurrentHashMap<String, Long>()
    private val wakeTimeoutRunnables = ConcurrentHashMap<String, Runnable>()
    private val pendingSleepRunnables = ConcurrentHashMap<String, Runnable>()
    private val lastHardwareWakeMs = ConcurrentHashMap<String, Long>()
    private val hardwareWatchedAddresses = ConcurrentHashMap.newKeySet<String>()
    private val hardwareScanLock = Any()
    private val boundaryReceiverLock = Any()
    @Volatile
    private var boundaryReceiver: BroadcastReceiver? = null
    @Volatile
    private var boundaryReceiverContext: Context? = null
    @Volatile
    private var lastUserPresentCheckMs: Long = 0L

    private const val HARDWARE_WAKE_DEBOUNCE_MS = 15_000L
    private const val USER_PRESENT_THROTTLE_MS = 3 * 60_000L
    private const val HW_SCAN_REQUEST_CODE = 0x5642
    private const val WINDOW_BOUNDARY_REQUEST_CODE = 0x5643

    @JvmStatic
    fun isScaleDevice(device: GBDevice?): Boolean {
        if (device == null) return false
        return runCatching {
            device.deviceCoordinator.getDeviceKind(device) == DeviceCoordinator.DeviceKind.SCALE
        }.getOrDefault(false)
    }

    fun loadPolicy(context: Context): ScalePowerPolicy = loadPolicy(context, null)

    fun loadPolicy(context: Context, address: String?): ScalePowerPolicy =
        loadPolicy(PreferenceManager.getDefaultSharedPreferences(context.applicationContext), address)

    fun loadPolicy(prefs: SharedPreferences): ScalePowerPolicy = loadPolicy(prefs, null)

    fun loadPolicy(prefs: SharedPreferences, address: String?): ScalePowerPolicy {
        val suffix = addressSuffix(address)
        // Batch 3: a scale inherits each legacy global value until a device-specific value exists.
        fun key(global: String): String = (global + suffix).takeIf(prefs::contains) ?: global

        val defaults = ScalePowerPolicy()
        return ScalePowerPolicy(
            mode = ScalePowerMode.fromPref(prefs.getString(key(KEY_MODE), defaults.mode.prefValue)),
            sleepAfterWeigh = prefs.getBoolean(key(KEY_SLEEP_AFTER_WEIGH), defaults.sleepAfterWeigh),
            sleepDelaySeconds = prefs.getInt(key(KEY_SLEEP_DELAY_SEC), defaults.sleepDelaySeconds).coerceIn(5, 120),
            morningEnabled = prefs.getBoolean(key(KEY_MORNING_ENABLED), defaults.morningEnabled),
            morningStartMinute = prefs.getInt(key(KEY_MORNING_START_MIN), defaults.morningStartMinute).coerceIn(0, 1439),
            morningEndMinute = prefs.getInt(key(KEY_MORNING_END_MIN), defaults.morningEndMinute).coerceIn(0, 1439),
            eveningEnabled = prefs.getBoolean(key(KEY_EVENING_ENABLED), defaults.eveningEnabled),
            eveningStartMinute = prefs.getInt(key(KEY_EVENING_START_MIN), defaults.eveningStartMinute).coerceIn(0, 1439),
            eveningEndMinute = prefs.getInt(key(KEY_EVENING_END_MIN), defaults.eveningEndMinute).coerceIn(0, 1439),
        )
    }

    fun savePolicy(context: Context, policy: ScalePowerPolicy) = savePolicy(context, null, policy)

    fun savePolicy(context: Context, address: String?, policy: ScalePowerPolicy) {
        savePolicy(PreferenceManager.getDefaultSharedPreferences(context.applicationContext), address, policy)
        syncHardwareScanWatch(context.applicationContext)
    }

    fun savePolicy(prefs: SharedPreferences, policy: ScalePowerPolicy) = savePolicy(prefs, null, policy)

    fun savePolicy(prefs: SharedPreferences, address: String?, policy: ScalePowerPolicy) {
        val suffix = addressSuffix(address)
        prefs.edit {
            putString(KEY_MODE + suffix, policy.mode.prefValue)
            putBoolean(KEY_SLEEP_AFTER_WEIGH + suffix, policy.sleepAfterWeigh)
            putInt(KEY_SLEEP_DELAY_SEC + suffix, policy.sleepDelaySeconds.coerceIn(5, 120))
            putBoolean(KEY_MORNING_ENABLED + suffix, policy.morningEnabled)
            putInt(KEY_MORNING_START_MIN + suffix, policy.morningStartMinute.coerceIn(0, 1439))
            putInt(KEY_MORNING_END_MIN + suffix, policy.morningEndMinute.coerceIn(0, 1439))
            putBoolean(KEY_EVENING_ENABLED + suffix, policy.eveningEnabled)
            putInt(KEY_EVENING_START_MIN + suffix, policy.eveningStartMinute.coerceIn(0, 1439))
            putInt(KEY_EVENING_END_MIN + suffix, policy.eveningEndMinute.coerceIn(0, 1439))
        }
    }

    private fun normalizeAddress(address: String?): String =
        address?.trim()?.uppercase(Locale.US).orEmpty()

    private fun addressSuffix(address: String?): String =
        normalizeAddress(address).takeIf { it.isNotEmpty() }?.let { "_$it" }.orEmpty()

    /** Applies a user edit to this scale's connection and the shared BLE scan filters. */
    fun updateDevicePolicy(context: Context, device: GBDevice, policy: ScalePowerPolicy) {
        val appCtx = context.applicationContext ?: context
        val address = normalizeAddress(device.address)
        val previous = loadPolicy(appCtx, address)
        if (previous == policy) return
        val now = System.currentTimeMillis()
        val localTime = LocalTime.now()
        val wakeUntil = tempWakeUntilMs[address] ?: 0L
        val wasListening = shouldAllowReconnectAt(previous, now, localTime, wakeUntil)
        if (previous.mode != policy.mode) clearTemporaryWake(address)
        val cancelledSleep = (previous.mode != policy.mode || !policy.sleepAfterWeigh) && cancelPendingSleep(address)
        savePolicy(appCtx, address, policy)

        if (VitaBridgeBluetoothYieldManager.isYielded(appCtx, address)) {
            return
        }

        val listening = shouldAllowReconnectAt(policy, now, localTime, tempWakeUntilMs[address] ?: 0L)
        val service = GBApplication.deviceService(device)
        if (listening && (!wasListening || previous.mode != policy.mode) &&
            !device.isConnected && !device.isConnecting && !device.isInitializing
        ) {
            service.connect()
        } else if (!listening && (wasListening || previous.mode != policy.mode || cancelledSleep) &&
            device.state != GBDevice.State.NOT_CONNECTED
        ) {
            service.disconnect()
        }
    }

    @JvmStatic
    fun shouldAllowAutoReconnect(device: GBDevice?): Boolean {
        if (device == null) return false
        val ctx = GBApplication.appOrNull() ?: return false
        if (VitaBridgeBluetoothYieldManager.isYielded(ctx, device.address)) return false
        val addr = normalizeAddress(device.address)
        val policy = loadPolicy(ctx, addr)
        val wakeUntil = tempWakeUntilMs[addr] ?: 0L
        return shouldAllowReconnectAt(
            policy = policy,
            nowMillis = System.currentTimeMillis(),
            localTime = LocalTime.now(),
            wakeUntilMillis = wakeUntil
        )
    }

    fun isTemporarilyAwake(address: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        return temporaryWakeRemainingMs(address, nowMillis) > 0L
    }

    /**
     * Remaining time of the temporary-wake window for [address], or 0 when none is open.
     * Read-only (does not clear an expired entry) so countdown UIs can poll it every second.
     */
    fun temporaryWakeRemainingMs(address: String, nowMillis: Long = System.currentTimeMillis()): Long {
        val norm = normalizeAddress(address)
        if (norm.isEmpty()) return 0L
        val until = tempWakeUntilMs[norm] ?: return 0L
        return (until - nowMillis).coerceAtLeast(0L)
    }

    fun triggerTemporaryWake(
        context: Context,
        device: GBDevice,
        durationMs: Long = DEFAULT_TEMP_WAKE_MS
    ) {
        val appCtx = context.applicationContext ?: context
        val addr = normalizeAddress(device.address)
        val until = System.currentTimeMillis() + durationMs
        if (addr.isNotBlank()) {
            VitaBridgeBluetoothYieldManager.clearYield(appCtx, addr)
            clearTemporaryWake(addr)
            tempWakeUntilMs[addr] = until
            cancelPendingSleep(addr)
        }
        syncHardwareScanWatch(appCtx)
        GBApplication.deviceService(device).connect()

        // Auto-sleep back to dormant once the wake window expires (unless mode is ALWAYS_LISTEN)
        if (addr.isNotBlank()) {
            val timeoutRunnable = Runnable {
                if (tempWakeUntilMs.remove(addr, until)) {
                    wakeTimeoutRunnables.remove(addr)
                    val policy = loadPolicy(appCtx, addr)
                    syncHardwareScanWatch(appCtx)
                    // Batch 3: when a weighing finishes near wake expiry, give body composition
                    // the full configured post-weigh delay before disconnecting.
                    if (!pendingSleepRunnables.containsKey(addr) &&
                        !shouldAllowReconnectAt(policy, System.currentTimeMillis(), LocalTime.now(), 0L)
                    ) {
                        LOG.info("Temporary wake window expired for scale {}, returning to sleep", device.aliasOrName)
                        runCatching { GBApplication.deviceService(device).disconnect() }
                    }
                }
            }
            wakeTimeoutRunnables[addr] = timeoutRunnable
            mainHandler.postDelayed(timeoutRunnable, durationMs + 500L)
        }
    }

    @JvmStatic
    fun onScaleReadingRecorded(context: Context, device: GBDevice?) {
        if (device == null) return
        val appCtx = context.applicationContext ?: context
        val addr = normalizeAddress(device.address)
        val policy = loadPolicy(appCtx, addr)
        if (!policy.sleepAfterWeigh) return

        if (addr.isBlank()) return
        cancelPendingSleep(addr)

        // ALWAYS_LISTEN must NOT call disconnect() here: DeviceCommunicationService
        // ACTION_DISCONNECT disposes the DeviceSupport and sets NOT_CONNECTED, which kills
        // auto-reconnect until the next manual connect(). With autoReconnect=true a natural
        // BLE drop (the scale turning off its radio after weigh-in) instead parks the device
        // in WAITING_FOR_RECONNECT / WAITING_FOR_SCAN low-power listening, so the next
        // weigh-in reconnects automatically. So in ALWAYS_LISTEN we let the scale sleep
        // naturally; only the wake-driven modes disconnect after the delay below.
        if (policy.mode == ScalePowerMode.ALWAYS_LISTEN) return

        val delayMs = policy.sleepDelaySeconds * 1000L
        val sleepRunnable = Runnable {
            pendingSleepRunnables.remove(addr)
            clearTemporaryWake(addr)
            syncHardwareScanWatch(appCtx)
            LOG.info(
                "Auto-sleeping scale {} {}s after weigh-in",
                device.aliasOrName,
                policy.sleepDelaySeconds
            )
            runCatching { GBApplication.deviceService(device).disconnect() }
        }
        pendingSleepRunnables[addr] = sleepRunnable
        mainHandler.postDelayed(sleepRunnable, delayMs)
    }

    @JvmStatic
    fun cancelPendingWakeAndSleep(address: String?) {
        val norm = normalizeAddress(address)
        if (norm.isEmpty()) return
        clearTemporaryWake(norm)
        cancelPendingSleep(norm)
    }

    private fun cancelPendingSleep(address: String): Boolean {
        val norm = normalizeAddress(address)
        if (norm.isEmpty()) return false
        val task = pendingSleepRunnables.remove(norm) ?: return false
        mainHandler.removeCallbacks(task)
        return true
    }

    private fun clearTemporaryWake(address: String) {
        val norm = normalizeAddress(address)
        if (norm.isEmpty()) return
        tempWakeUntilMs.remove(norm)
        wakeTimeoutRunnables.remove(norm)?.let { mainHandler.removeCallbacks(it) }
    }

    /**
     * Returns true when this dormant BLE scale is actively monitored by the Android 8+
     * hardware-filtered PendingIntent BLE scan (and not inside an explicit manual-wake window),
     * so periodic software AlarmManager polling can safely skip it.
     */
    @JvmStatic
    fun isManagedByHardwareScan(device: GBDevice?): Boolean {
        if (device == null || !isScaleDevice(device)) return false
        if (VitaBridgeBluetoothYieldManager.isYielded(device)) return false
        val normAddr = normalizeAddress(device.address)
        if (normAddr.isEmpty()) return false
        if (isTemporarilyAwake(normAddr)) return false
        return hardwareWatchedAddresses.contains(normAddr)
    }

    @JvmStatic
    fun clearHardwareScanWatchState() {
        synchronized(hardwareScanLock) {
            hardwareWatchedAddresses.clear()
        }
    }

    internal fun setHardwareWatchedAddressesForTest(addresses: Collection<String>) {
        synchronized(hardwareScanLock) {
            hardwareWatchedAddresses.clear()
            for (addr in addresses) {
                val normalized = addr.trim().uppercase(Locale.US)
                if (normalized.isNotEmpty()) {
                    hardwareWatchedAddresses.add(normalized)
                }
            }
        }
    }

    internal fun resetBoundaryAlarmStateForTest(context: Context? = null) {
        synchronized(boundaryReceiverLock) {
            val prevCtx = boundaryReceiverContext
            val prevReceiver = boundaryReceiver
            boundaryReceiver = null
            boundaryReceiverContext = null
            if (prevCtx != null && prevReceiver != null) {
                runCatching { prevCtx.unregisterReceiver(prevReceiver) }
            }
        }
        val appCtx = context?.applicationContext ?: context
        if (appCtx != null) {
            val am = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager
            if (am != null) {
                runCatching { am.cancel(buildWindowBoundaryPendingIntent(appCtx)) }
            }
        }
    }

    /**
     * Computes the earliest upcoming start/end boundary across all [ScalePowerMode.SCHEDULED_WINDOWS]
     * policies strictly after [now]. Returns `null` when no policy defines a non-degenerate window.
     */
    fun computeNextWindowBoundaryMillis(
        policies: Collection<ScalePowerPolicy>,
        now: ZonedDateTime = ZonedDateTime.now(),
    ): Long? {
        val boundaryMinutes = LinkedHashSet<Int>()
        for (policy in policies) {
            if (policy.mode != ScalePowerMode.SCHEDULED_WINDOWS) continue
            if (policy.morningEnabled && policy.morningStartMinute != policy.morningEndMinute) {
                boundaryMinutes.add(policy.morningStartMinute.coerceIn(0, 1439))
                boundaryMinutes.add(policy.morningEndMinute.coerceIn(0, 1439))
            }
            if (policy.eveningEnabled && policy.eveningStartMinute != policy.eveningEndMinute) {
                boundaryMinutes.add(policy.eveningStartMinute.coerceIn(0, 1439))
                boundaryMinutes.add(policy.eveningEndMinute.coerceIn(0, 1439))
            }
        }
        if (boundaryMinutes.isEmpty()) return null
        val today = now.toLocalDate()
        val tomorrow = today.plusDays(1)
        return boundaryMinutes.minOfOrNull { minute ->
            val time = LocalTime.of(minute / 60, minute % 60)
            val todayCandidate = today.atTime(time).atZone(now.zone)
            val nextCandidate = if (todayCandidate.isAfter(now)) {
                todayCandidate
            } else {
                tomorrow.atTime(time).atZone(now.zone)
            }
            nextCandidate.toInstant().toEpochMilli()
        }
    }

    /**
     * Arms (or cancels) a wakeup [AlarmManager] alarm for the next [ScalePowerMode.SCHEDULED_WINDOWS]
     * start/end boundary so morning and evening weigh-in windows activate without unlocking the phone.
     */
    @JvmStatic
    @JvmOverloads
    fun syncWindowBoundaryAlarm(
        context: Context,
        now: ZonedDateTime = ZonedDateTime.now(),
    ) {
        val appCtx = context.applicationContext ?: context
        val alarmManager = appCtx.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        val pendingIntent = buildWindowBoundaryPendingIntent(appCtx)
        if (!nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode.isEnabled()) {
            runCatching { alarmManager.cancel(pendingIntent) }
            return
        }
        val policies = runCatching { GBApplication.appOrNull()?.deviceManager?.devices }
            .getOrNull()
            .orEmpty()
            .filter { dev -> isScaleDevice(dev) && !VitaBridgeBluetoothYieldManager.isYielded(appCtx, dev.address) }
            .map { dev -> loadPolicy(appCtx, dev.address) }
        val nextBoundaryMs = computeNextWindowBoundaryMillis(policies, now)
        if (nextBoundaryMs == null) {
            runCatching { alarmManager.cancel(pendingIntent) }
            return
        }
        ensureWindowBoundaryReceiverRegistered(appCtx)
        val triggerAtMs = nextBoundaryMs.coerceAtLeast(now.toInstant().toEpochMilli() + 1_000L)
        runCatching {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pendingIntent)
            } else {
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMs, pendingIntent)
            }
        }.onFailure { e ->
            LOG.warn("Failed scheduling scale window boundary alarm: {}", e.message)
        }
    }

    @JvmStatic
    fun onWindowBoundaryAlarm(context: Context) {
        val appCtx = context.applicationContext ?: context
        if (!nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode.isEnabled()) return
        syncHardwareScanWatch(appCtx)
        val devices = runCatching { GBApplication.appOrNull()?.deviceManager?.devices }
            .getOrNull()
            .orEmpty()
        for (dev in devices) {
            if (!isScaleDevice(dev)) continue
            val normAddr = normalizeAddress(dev.address)
            if (normAddr.isEmpty()) continue
            if (VitaBridgeBluetoothYieldManager.isYielded(appCtx, normAddr)) continue
            val policy = loadPolicy(appCtx, normAddr)
            if (policy.mode != ScalePowerMode.SCHEDULED_WINDOWS) continue
            if (shouldAllowAutoReconnect(dev)) {
                if (!isManagedByHardwareScan(dev) && dev.state == GBDevice.State.NOT_CONNECTED) {
                    LOG.info("Scale window boundary opened; connecting {}", dev.aliasOrName)
                    runCatching { GBApplication.deviceService(dev).connect() }
                }
            } else if (!pendingSleepRunnables.containsKey(normAddr) && dev.state != GBDevice.State.NOT_CONNECTED) {
                LOG.info("Scale window boundary closed; disconnecting {}", dev.aliasOrName)
                runCatching { GBApplication.deviceService(dev).disconnect() }
            }
        }
    }

    private fun ensureWindowBoundaryReceiverRegistered(appCtx: Context) {
        synchronized(boundaryReceiverLock) {
            if (boundaryReceiver != null && boundaryReceiverContext === appCtx) return
            boundaryReceiver?.let { prev ->
                runCatching { boundaryReceiverContext?.unregisterReceiver(prev) }
            }
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(ctx: Context, intent: Intent?) {
                    if (intent?.action != ACTION_SCALE_WINDOW_BOUNDARY) return
                    onWindowBoundaryAlarm(ctx)
                }
            }
            runCatching {
                ContextCompat.registerReceiver(
                    appCtx,
                    receiver,
                    IntentFilter(ACTION_SCALE_WINDOW_BOUNDARY),
                    ContextCompat.RECEIVER_NOT_EXPORTED,
                )
                boundaryReceiver = receiver
                boundaryReceiverContext = appCtx
            }.onFailure { e ->
                LOG.warn("Failed registering scale window boundary receiver: {}", e.message)
            }
        }
    }

    private fun buildWindowBoundaryPendingIntent(context: Context): PendingIntent {
        val intent = Intent(ACTION_SCALE_WINDOW_BOUNDARY).setPackage(context.packageName)
        return PendingIntent.getBroadcast(
            context,
            WINDOW_BOUNDARY_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /**
     * Registers (or stops) an Android 8+ hardware-filtered PendingIntent BLE scan for paired scales
     * so the Bluetooth controller wakes VitaBridge even across overnight Doze when the user steps on
     * the scale without opening the app.
     */
    @JvmStatic
    fun syncHardwareScanWatch(context: Context) {
        val appCtx = context.applicationContext ?: context
        if (!nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode.isEnabled()) {
            clearHardwareScanWatchState()
            syncWindowBoundaryAlarm(appCtx)
            return
        }
        syncWindowBoundaryAlarm(appCtx)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            clearHardwareScanWatchState()
            return
        }
        if (!hasScanPermission(appCtx)) {
            clearHardwareScanWatchState()
            return
        }

        val btManager = appCtx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = btManager?.adapter
        if (adapter == null || adapter.state != BluetoothAdapter.STATE_ON) {
            clearHardwareScanWatchState()
            return
        }
        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) {
            clearHardwareScanWatchState()
            return
        }

        val nowMs = System.currentTimeMillis()
        val nowTime = LocalTime.now()

        val targetScales = runCatching { GBApplication.app().deviceManager.devices }
            .getOrDefault(emptyList())
            .filter { dev ->
                val address = dev.address
                if (!isScaleDevice(dev) || address.isNullOrBlank()) return@filter false
                if (VitaBridgeBluetoothYieldManager.isYielded(appCtx, address)) return@filter false
                val normAddr = normalizeAddress(address)
                val policy = loadPolicy(appCtx, normAddr)
                shouldAllowReconnectAt(policy, nowMs, nowTime, tempWakeUntilMs[normAddr] ?: 0L)
            }

        val targetAddresses = targetScales.mapTo(LinkedHashSet()) { normalizeAddress(it.address) }
        val pendingIntent = buildHardwareScanPendingIntent(appCtx)
        synchronized(hardwareScanLock) {
            if (targetAddresses == hardwareWatchedAddresses) {
                LOG.debug("Skipping hardware-filtered scale BLE scan update (target set unchanged: {})", targetAddresses.size)
                return
            }
            runCatching {
                if (targetScales.isEmpty()) {
                    scanner.stopScan(pendingIntent)
                    hardwareWatchedAddresses.clear()
                    LOG.debug("Stopped hardware-filtered scale BLE scan (no active listening scales)")
                } else {
                    val filters = targetAddresses.map { addr ->
                        ScanFilter.Builder().setDeviceAddress(addr).build()
                    }
                    val settings = ScanSettings.Builder()
                        .setScanMode(ScanSettings.SCAN_MODE_LOW_POWER)
                        .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
                        .build()
                    scanner.stopScan(pendingIntent)
                    val status = scanner.startScan(filters, settings, pendingIntent)
                    if (status == 0) {
                        hardwareWatchedAddresses.clear()
                        hardwareWatchedAddresses.addAll(targetAddresses)
                        LOG.info("Registered hardware-filtered PendingIntent BLE scan for {} scale(s)", filters.size)
                    } else {
                        hardwareWatchedAddresses.clear()
                        LOG.warn("Hardware-filtered PendingIntent BLE scan failed with status={}", status)
                    }
                }
            }.onFailure { e ->
                hardwareWatchedAddresses.clear()
                LOG.warn("Failed updating hardware-filtered scale BLE scan: {}", e.message)
            }
        }
    }

    /**
     * Called by [VitaBridgeScaleWakeReceiver] when the BLE controller detects a paired scale's
     * advertisement packet. Debounced per address to avoid spamming connect() on rapid ad packets.
     */
    @JvmStatic
    fun onHardwareScanWake(context: Context, address: String) {
        val normAddr = normalizeAddress(address)
        if (normAddr.isEmpty()) return
        val nowMs = System.currentTimeMillis()
        val prev = lastHardwareWakeMs[normAddr] ?: 0L
        if (nowMs - prev < HARDWARE_WAKE_DEBOUNCE_MS) return

        val device = runCatching { GBApplication.app().deviceManager.getDeviceByAddress(normAddr) }.getOrNull()
            ?: return
        if (!isScaleDevice(device) || !shouldAllowAutoReconnect(device)) return
        if (device.isConnected || device.isConnecting || device.isInitializing) return

        lastHardwareWakeMs[normAddr] = nowMs
        LOG.info("Hardware BLE filter detected scale {}, waking connection", device.aliasOrName)
        runCatching { GBApplication.deviceService(device).connect() }
            .onFailure { e -> LOG.warn("Scale hardware-wake connect failed: {}", e.message) }
    }

    /**
     * Silent self-check triggered when the user unlocks the phone (ACTION_USER_PRESENT) or turns on
     * the screen: refreshes the hardware BLE scan watch and recovers any ALWAYS_LISTEN / in-window
     * scale that dropped back to NOT_CONNECTED overnight.
     */
    @JvmStatic
    fun onUserPresentCheck(context: Context) {
        if (!nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode.isEnabled()) return
        val nowMs = System.currentTimeMillis()
        if (nowMs - lastUserPresentCheckMs < USER_PRESENT_THROTTLE_MS) return
        lastUserPresentCheckMs = nowMs

        val appCtx = context.applicationContext
        syncHardwareScanWatch(appCtx)

        val devices = runCatching { GBApplication.app().deviceManager.devices }.getOrDefault(emptyList())
        for (dev in devices) {
            if (!isScaleDevice(dev)) continue
            if (!shouldAllowAutoReconnect(dev)) continue
            if (isManagedByHardwareScan(dev)) continue
            if (dev.state == GBDevice.State.NOT_CONNECTED) {
                LOG.info("User-present self-check recovering dormant scale {}", dev.aliasOrName)
                runCatching { GBApplication.deviceService(dev).connect() }
            }
        }
    }

    private fun buildHardwareScanPendingIntent(context: Context): PendingIntent {
        val intent = Intent(context, VitaBridgeScaleWakeReceiver::class.java).apply {
            action = VitaBridgeScaleWakeReceiver.ACTION_SCALE_BLE_FOUND
        }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        return PendingIntent.getBroadcast(context, HW_SCAN_REQUEST_CODE, intent, flags)
    }

    private fun hasScanPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.BLUETOOTH_SCAN) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        }
    }

    /**
     * Pure deterministic evaluator for unit testing and runtime gating.
     */
    fun shouldAllowReconnectAt(
        policy: ScalePowerPolicy,
        nowMillis: Long,
        localTime: LocalTime,
        wakeUntilMillis: Long
    ): Boolean {
        if (wakeUntilMillis > nowMillis) return true
        return when (policy.mode) {
            ScalePowerMode.MANUAL_WAKE -> false
            ScalePowerMode.ALWAYS_LISTEN -> true
            ScalePowerMode.SCHEDULED_WINDOWS -> {
                val nowMin = localTime.hour * 60 + localTime.minute
                val inMorning = policy.morningEnabled &&
                    isMinuteInWindow(nowMin, policy.morningStartMinute, policy.morningEndMinute)
                val inEvening = policy.eveningEnabled &&
                    isMinuteInWindow(nowMin, policy.eveningStartMinute, policy.eveningEndMinute)
                inMorning || inEvening
            }
        }
    }

    fun needsManualWakeAction(
        policy: ScalePowerPolicy,
        nowMillis: Long,
        localTime: LocalTime,
        wakeUntilMillis: Long
    ): Boolean = wakeUntilMillis > nowMillis || !shouldAllowReconnectAt(policy, nowMillis, localTime, 0L)

    fun isMinuteInWindow(minuteOfDay: Int, startMinute: Int, endMinute: Int): Boolean {
        if (startMinute == endMinute) return true
        return if (startMinute < endMinute) {
            minuteOfDay in startMinute until endMinute
        } else {
            // Overnight window crossing midnight (e.g. 22:00 - 06:00)
            minuteOfDay >= startMinute || minuteOfDay < endMinute
        }
    }

    fun formatMinute(minuteOfDay: Int): String {
        val clamped = minuteOfDay.coerceIn(0, 1439)
        return String.format(Locale.US, "%02d:%02d", clamped / 60, clamped % 60)
    }

    @JvmOverloads
    fun formatShortStatus(policy: ScalePowerPolicy, isTempAwake: Boolean, context: Context? = null): String {
        val ctx = context
        if (isTempAwake) {
            return ctx?.getString(R.string.vb_r2_dev_scale_status_temp_awake) ?: "临时唤醒中 · 请上秤"
        }
        return when (policy.mode) {
            ScalePowerMode.MANUAL_WAKE ->
                ctx?.getString(R.string.vb_r2_dev_scale_status_manual) ?: "休眠省电 · 手动唤醒"
            ScalePowerMode.ALWAYS_LISTEN ->
                ctx?.getString(R.string.vb_r2_dev_scale_status_always) ?: "上秤自动唤醒"
            ScalePowerMode.SCHEDULED_WINDOWS -> {
                val parts = buildList {
                    if (policy.morningEnabled) {
                        add("${formatMinute(policy.morningStartMinute)}–${formatMinute(policy.morningEndMinute)}")
                    }
                    if (policy.eveningEnabled) {
                        add("${formatMinute(policy.eveningStartMinute)}–${formatMinute(policy.eveningEndMinute)}")
                    }
                }
                if (parts.isEmpty()) {
                    ctx?.getString(R.string.vb_r2_dev_scale_status_scheduled_none) ?: "定时监听（未开时段）"
                } else {
                    val joined = parts.joinToString(" / ")
                    ctx?.getString(R.string.vb_r2_dev_scale_status_scheduled_windows, joined)
                        ?: "定时监听 · $joined"
                }
            }
        }
    }
}
