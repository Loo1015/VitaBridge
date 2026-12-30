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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DailyTotals
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService
import nodomain.freeyourgadget.gadgetbridge.model.RecordedDataTypes
import nodomain.freeyourgadget.gadgetbridge.service.DeviceCommunicationService
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBluetoothYieldManager
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScalePowerManager
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * VitaBridge-styled persistent connection-status notification:
 * - Filters transient scales out so a 10-second weigh-in wake never touches the notification.
 * - Single device: name, connection state, battery, today's steps and sync action.
 * - Multi device: plain-text per-device BigTextStyle fallback.
 *
 * Building must never throw: every optional data read is wrapped defensively so early-boot
 * or unit-test contexts degrade to a bare notification instead of crashing.
 */
object VitaBridgeNotificationBuilder {

    internal const val STEP_CACHE_TTL_MS = 60_000L
    private const val CONTENT_INTENT_REQUEST_CODE = 0x5642

    private val refreshScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var cachedDay: LocalDate? = null

    @Volatile
    private var cachedSteps: Int = 0

    @Volatile
    private var refreshedAtMs: Long = 0L

    private val refreshInFlight = AtomicBoolean(false)

    // Internal test hooks (default to production implementations)
    internal var clockMs: () -> Long = { System.currentTimeMillis() }
    internal var todayProvider: (ZoneId) -> LocalDate = { zone -> LocalDate.now(zone) }
    internal var snapshotStepsPeek: (LocalDate, Context) -> Int? = { day, ctx ->
        VitaBridgeTodaySnapshotLoader.peekCached(day, ctx)?.snapshot?.steps?.total
    }
    internal var backgroundRefreshLauncher: (Context, LocalDate, Int) -> Unit = { appCtx, today, previousSteps ->
        launchBackgroundStepsRefresh(appCtx, today, previousSteps)
    }

    @JvmStatic
    fun build(devices: List<GBDevice>, context: Context): Notification {
        // Transient scales (temporarily awake for a weigh-in) must never appear in or
        // change the persistent notification.
        val displayDevices = devices.filter {
            !VitaBridgeScalePowerManager.isScaleDevice(it) &&
                !nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeDeviceArchiveManager.isArchived(context, it.address)
        }

        val builder = NotificationCompat.Builder(
            context,
            GB.NOTIFICATION_CHANNEL_ID_CONNECTION_STATUS
        )
        builder.setColor(ContextCompat.getColor(context, R.color.vb_teal))
        builder.setShowWhen(false)
        builder.setOngoing(true)
        builder.setOnlyAlertOnce(true)
        builder.setSilent(true)
        builder.setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        builder.setContentIntent(contentIntent(context))
        if (runCatching { GBApplication.minimizeNotification() }.getOrDefault(false)) {
            builder.setPriority(Notification.PRIORITY_MIN)
        }

        when {
            displayDevices.isEmpty() -> buildIdle(builder, context)
            displayDevices.size == 1 -> buildSingle(builder, context, displayDevices[0])
            else -> buildMulti(builder, context, displayDevices)
        }

        return builder.build()
    }

    private fun contentIntent(context: Context): PendingIntent {
        val intent = Intent(context, nodomain.freeyourgadget.gadgetbridge.activities.ControlCenterv2::class.java)
        intent.setPackage(context.packageName)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        return PendingIntent.getActivity(
            context,
            CONTENT_INTENT_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun buildIdle(builder: NotificationCompat.Builder, context: Context) {
        val yieldedWearables = runCatching {
            val activeYielded = VitaBridgeBluetoothYieldManager.getActiveYieldedAddresses(context)
            if (activeYielded.isEmpty()) {
                emptyList()
            } else {
                GBApplication.appOrNull()?.deviceManager?.devices.orEmpty().filter { dev ->
                    !VitaBridgeScalePowerManager.isScaleDevice(dev) &&
                        VitaBridgeBluetoothYieldManager.normalizeAddress(dev.address) in activeYielded
                }
            }
        }.getOrDefault(emptyList())

        when (yieldedWearables.size) {
            1 -> buildSingle(builder, context, yieldedWearables[0])
            0 -> {
                builder.setSmallIcon(R.drawable.ic_vb_notification_disconnected)
                    .setContentTitle(context.getString(R.string.vb_r2_hc_notif_idle_title))
                    .setContentText(context.getString(R.string.vb_r2_hc_notif_idle_text))
            }
            else -> {
                builder.setSmallIcon(R.drawable.ic_vb_notification_disconnected)
                    .setContentTitle(
                        context.getString(R.string.vb_devices_yielded_notif_multi_title, yieldedWearables.size)
                    )
                    .setContentText(context.getString(R.string.vb_devices_yielded_notif_body))
                    .addAction(
                        R.drawable.ic_notification,
                        context.getString(R.string.vb_devices_yield_resume_short),
                        connectPendingIntent(context, null)
                    )
            }
        }
    }

    private fun stateLabel(device: GBDevice, context: Context): String = when {
        VitaBridgeBluetoothYieldManager.isYielded(context, device.address) ->
            context.getString(R.string.vb_devices_yielded_short)
        device.isBusy -> context.getString(R.string.vb_r2_hc_notif_state_syncing)
        device.isInitialized -> context.getString(R.string.vb_r2_hc_notif_state_connected)
        device.isConnecting ||
            device.isInitializing ||
            device.state == GBDevice.State.CONNECTED -> context.getString(R.string.vb_r2_hc_notif_state_connecting)
        else -> context.getString(R.string.vb_r2_hc_notif_state_disconnected)
    }

    private fun buildSingle(builder: NotificationCompat.Builder, context: Context, device: GBDevice) {
        val yielded = VitaBridgeBluetoothYieldManager.isYielded(context, device.address)
        val connected = !yielded && device.isInitialized
        builder.setSmallIcon(
            if (connected) R.drawable.ic_vb_notification_connected
            else R.drawable.ic_vb_notification_disconnected
        )
        builder.setContentTitle("${device.aliasOrName} · ${stateLabel(device, context)}")

        if (yielded) {
            builder.setContentText(context.getString(R.string.vb_devices_yielded_notif_body))
            builder.addAction(
                R.drawable.ic_notification,
                context.getString(R.string.vb_devices_yield_resume_short),
                connectPendingIntent(context, device)
            )
        } else if (connected) {
            val parts = mutableListOf<String>()
            val battery = device.getBatteryLevel(0)
            if (battery in 0..100) parts.add(context.getString(R.string.vb_r2_hc_notif_battery, battery))
            val steps = todayStepsCachedOrScheduleRefresh(context, device)
            if (steps > 0) {
                parts.add(
                    context.getString(
                        R.string.vb_r2_hc_notif_steps_today,
                        String.format(Locale.US, "%,d", steps),
                    )
                )
            }
            builder.setContentText(
                if (parts.isEmpty()) context.getString(R.string.vb_r2_hc_notif_tap_status)
                else parts.joinToString(" · ")
            )

            if (device.deviceCoordinator.supportsDataFetching(device)) {
                builder.addAction(
                    R.drawable.ic_refresh,
                    context.getString(R.string.vb_r2_hc_notif_action_sync_now),
                    fetchPendingIntent(context, null)
                )
            }
        } else {
            builder.setContentText(context.getString(R.string.vb_r2_hc_notif_tap_reconnect))
            if (
                device.state == GBDevice.State.NOT_CONNECTED ||
                device.state == GBDevice.State.WAITING_FOR_RECONNECT
            ) {
                builder.addAction(
                    R.drawable.ic_notification,
                    context.getString(R.string.vb_r2_hc_notif_action_reconnect),
                    connectPendingIntent(context, device)
                )
            }
        }
    }

    private fun buildMulti(
        builder: NotificationCompat.Builder,
        context: Context,
        displayDevices: List<GBDevice>
    ) {
        val connectedCount = displayDevices.count {
            it.isInitialized && !VitaBridgeBluetoothYieldManager.isYielded(context, it.address)
        }
        builder.setSmallIcon(
            if (connectedCount > 0) R.drawable.ic_vb_notification_connected
            else R.drawable.ic_vb_notification_disconnected
        )
        val title = when {
            connectedCount == displayDevices.size ->
                context.getString(R.string.vb_r2_hc_notif_multi_all_connected, connectedCount)
            connectedCount > 0 ->
                context.getString(R.string.vb_r2_hc_notif_multi_partial_connected, connectedCount, displayDevices.size)
            else ->
                context.getString(R.string.vb_r2_hc_notif_multi_none_connected, displayDevices.size)
        }
        builder.setContentTitle(title)

        // Collapsed: concise single-line summary of the first two devices
        val summary = displayDevices.take(2).joinToString(" · ") { dev ->
            val battery = dev.getBatteryLevel(0)
            if (battery in 0..100) "${dev.aliasOrName} $battery%" else dev.aliasOrName
        } + if (displayDevices.size > 2) {
            context.getString(R.string.vb_r2_hc_notif_multi_more_suffix, displayDevices.size)
        } else ""
        builder.setContentText(summary)

        // Expanded: one plain-text line per device (no fragile Html.fromHtml)
        val bigText = displayDevices.joinToString("\n") { dev ->
            val battery = dev.getBatteryLevel(0)
            val batterySuffix = if (battery in 0..100) {
                " · ${context.getString(R.string.vb_r2_hc_notif_battery, battery)}"
            } else ""
            "${dev.aliasOrName} · ${stateLabel(dev, context)}$batterySuffix"
        }
        builder.setStyle(
            NotificationCompat.BigTextStyle().bigText(bigText).setBigContentTitle(title)
        )

        if (displayDevices.any {
                it.isInitialized &&
                    !VitaBridgeBluetoothYieldManager.isYielded(context, it.address) &&
                    it.deviceCoordinator.supportsDataFetching(it)
            }
        ) {
            builder.addAction(
                R.drawable.ic_refresh,
                context.getString(R.string.vb_r2_hc_notif_action_sync_all),
                fetchPendingIntent(context, null),
            )
        } else if (displayDevices.any {
                VitaBridgeBluetoothYieldManager.isYielded(context, it.address) ||
                    it.state == GBDevice.State.NOT_CONNECTED ||
                    it.state == GBDevice.State.WAITING_FOR_RECONNECT
            }
        ) {
            val allYielded = displayDevices.all { VitaBridgeBluetoothYieldManager.isYielded(context, it.address) }
            builder.addAction(
                R.drawable.ic_notification,
                context.getString(
                    if (allYielded) R.string.vb_devices_yield_resume_short
                    else R.string.vb_r2_hc_notif_action_reconnect
                ),
                connectPendingIntent(context, null)
            )
        }
    }

    private fun fetchPendingIntent(context: Context, device: GBDevice?): PendingIntent {
        val intent = Intent(context, DeviceCommunicationService::class.java).apply {
            setPackage(context.packageName)
            action = DeviceService.ACTION_FETCH_RECORDED_DATA
            putExtra(
                DeviceService.EXTRA_RECORDED_DATA_TYPES,
                RecordedDataTypes.TYPE_SYNC
            )
        }
        return PendingIntent.getService(
            context,
            1,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun connectPendingIntent(context: Context, device: GBDevice?): PendingIntent {
        val intent = Intent(context, DeviceCommunicationService::class.java).apply {
            setPackage(context.packageName)
            action = DeviceService.ACTION_CONNECT
            putExtra(DeviceService.EXTRA_CLEAR_YIELD, true)
            device?.let { putExtra(GBDevice.EXTRA_DEVICE, it) }
        }
        return PendingIntent.getService(
            context,
            if (device == null) 3 else 2,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * Reads today's steps strictly from in-memory caches so notification building never blocks
     * the main thread on SQLite I/O. On a cache miss (or after [STEP_CACHE_TTL_MS] expiry),
     * returns the last known value immediately and schedules at most one background IO refresh.
     */
    private fun todayStepsCachedOrScheduleRefresh(context: Context, device: GBDevice): Int {
        return runCatching {
            if (!device.deviceCoordinator.supportsStepCounter(device)) return@runCatching 0
            val zone = ZoneId.systemDefault()
            val today = todayProvider(zone)
            val nowMs = clockMs()

            val snapshotSteps = runCatching {
                snapshotStepsPeek(today, context)
            }.getOrNull()
            if (snapshotSteps != null) {
                cachedSteps = snapshotSteps
                cachedDay = today
                refreshedAtMs = nowMs
                return@runCatching snapshotSteps
            }

            val existingAtMs = refreshedAtMs
            val existingDay = cachedDay
            val existingSteps = cachedSteps
            if (existingDay == today && nowMs >= existingAtMs && nowMs - existingAtMs < STEP_CACHE_TTL_MS) {
                return@runCatching existingSteps
            }

            val previousSteps = if (existingDay == today) existingSteps else 0
            scheduleBackgroundStepsRefresh(context, today, previousSteps)
            previousSteps
        }.getOrDefault(0)
    }

    private fun scheduleBackgroundStepsRefresh(
        context: Context,
        today: LocalDate,
        previousSteps: Int,
    ) {
        if (!refreshInFlight.compareAndSet(false, true)) return
        val appCtx = VitaBridgeTodaySnapshotLoader.localizedAppContext(context)
        try {
            backgroundRefreshLauncher(appCtx, today, previousSteps)
        } catch (t: Throwable) {
            refreshInFlight.set(false)
            throw t
        }
    }

    private fun launchBackgroundStepsRefresh(
        appCtx: Context,
        today: LocalDate,
        previousSteps: Int,
    ) {
        refreshScope.launch {
            var freshTotal: Int? = null
            try {
                freshTotal = loadTodayStepsFromDb(today)
                if (freshTotal != null) {
                    cachedSteps = freshTotal
                    cachedDay = today
                    refreshedAtMs = clockMs()
                }
            } finally {
                refreshInFlight.set(false)
            }
            if (freshTotal != null && freshTotal != previousSteps) {
                withContext(Dispatchers.Main) {
                    runCatching {
                        GB.updateNotification(GBApplication.app().deviceManager.devices, appCtx)
                    }
                }
            }
        }
    }

    private fun loadTodayStepsFromDb(today: LocalDate): Int? {
        return runCatching {
            GBApplication.acquireDbReadOnly().use { db ->
                val devices = GBApplication.app().deviceManager.devices
                    .filter { it.deviceCoordinator.supportsStepCounter(it) }
                if (devices.isEmpty()) return@runCatching 0
                var total = 0L
                val zone = ZoneId.systemDefault()
                val dayEnd = today
                    .atTime(LocalTime.MAX).atZone(zone).toInstant().toEpochMilli()
                val dayCal = Calendar.getInstance().apply { timeInMillis = dayEnd }
                devices.forEach { dev ->
                    val totals = DailyTotals.getDailyTotalsForDevice(dev, dayCal, db)
                    total += totals.steps
                }
                total.toInt()
            }
        }.getOrNull()
    }

    internal fun seedStepCacheForTest(day: LocalDate, steps: Int, refreshedAt: Long = clockMs()) {
        cachedSteps = steps
        cachedDay = day
        refreshedAtMs = refreshedAt
    }

    internal fun completeRefreshForTest(day: LocalDate, steps: Int, refreshedAt: Long = clockMs()) {
        cachedSteps = steps
        cachedDay = day
        refreshedAtMs = refreshedAt
        refreshInFlight.set(false)
    }

    internal fun resetForTest() {
        cachedDay = null
        cachedSteps = 0
        refreshedAtMs = 0L
        refreshInFlight.set(false)
        clockMs = { System.currentTimeMillis() }
        todayProvider = { zone -> LocalDate.now(zone) }
        snapshotStepsPeek = { day, ctx ->
            VitaBridgeTodaySnapshotLoader.peekCached(day, ctx)?.snapshot?.steps?.total
        }
        backgroundRefreshLauncher = { appCtx, today, previousSteps ->
            launchBackgroundStepsRefresh(appCtx, today, previousSteps)
        }
    }
}
