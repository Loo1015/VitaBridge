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
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService
import nodomain.freeyourgadget.gadgetbridge.model.RecordedDataTypes
import nodomain.freeyourgadget.gadgetbridge.service.DeviceCommunicationService
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScalePowerManager
import java.util.Calendar
import java.util.Locale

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

    @JvmStatic
    fun build(devices: List<GBDevice>, context: Context): Notification {
        // Transient scales (temporarily awake for a weigh-in) must never appear in or
        // change the persistent notification.
        val displayDevices = devices.filter { !VitaBridgeScalePowerManager.isScaleDevice(it) }

        val builder = NotificationCompat.Builder(
            context,
            GB.NOTIFICATION_CHANNEL_ID_CONNECTION_STATUS
        )
        builder.setColor(ContextCompat.getColor(context, R.color.vb_teal))
        builder.setShowWhen(false)
        builder.setOngoing(true)
        builder.setOnlyAlertOnce(true)
        builder.setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        builder.setContentIntent(contentIntent(context))
        if (GBApplication.minimizeNotification()) {
            builder.setPriority(Notification.PRIORITY_MIN)
        }

        when {
            displayDevices.isEmpty() -> buildIdle(builder)
            displayDevices.size == 1 -> buildSingle(builder, context, displayDevices[0])
            else -> buildMulti(builder, context, displayDevices)
        }

        return builder.build()
    }

    private fun contentIntent(context: Context): PendingIntent {
        val intent = Intent(context, nodomain.freeyourgadget.gadgetbridge.activities.ControlCenterv2::class.java)
        intent.setPackage(context.packageName)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE)
    }

    private fun buildIdle(builder: NotificationCompat.Builder) {
        builder.setSmallIcon(R.drawable.ic_vb_notification_disconnected)
            .setContentTitle("VitaBridge 待机中")
            .setContentText("暂无已连接的穿戴设备")
    }

    private fun stateLabel(device: GBDevice): String = when {
        device.isBusy -> "正在同步…"
        device.isInitialized -> "已连接"
        device.isConnecting ||
            device.isInitializing ||
            device.state == GBDevice.State.CONNECTED -> "连接中…"
        else -> "未连接"
    }

    private fun buildSingle(builder: NotificationCompat.Builder, context: Context, device: GBDevice) {
        val connected = device.isInitialized
        builder.setSmallIcon(
            if (connected) R.drawable.ic_vb_notification_connected
            else R.drawable.ic_vb_notification_disconnected
        )
        builder.setContentTitle("${device.aliasOrName} · ${stateLabel(device)}")

        if (connected) {
            val parts = mutableListOf<String>()
            val battery = device.getBatteryLevel(0)
            if (battery in 0..100) parts.add("电量 $battery%")
            val steps = todayStepsSafe(device)
            if (steps > 0) parts.add(String.format(Locale.US, "今日 %,d 步", steps))
            builder.setContentText(
                if (parts.isEmpty()) "点击查看设备状态" else parts.joinToString(" · ")
            )

            if (device.deviceCoordinator.supportsDataFetching(device)) {
                builder.addAction(
                    R.drawable.ic_refresh,
                    "立即同步",
                    fetchPendingIntent(context, null)
                )
            }
        } else {
            builder.setContentText("点击重新连接或查看状态")
            if (
                device.state == GBDevice.State.NOT_CONNECTED ||
                device.state == GBDevice.State.WAITING_FOR_RECONNECT
            ) {
                builder.addAction(
                    R.drawable.ic_notification,
                    "重新连接",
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
        val connectedCount = displayDevices.count { it.isInitialized }
        builder.setSmallIcon(
            if (connectedCount > 0) R.drawable.ic_vb_notification_connected
            else R.drawable.ic_vb_notification_disconnected
        )
        val title = when {
            connectedCount == displayDevices.size -> "已连接 $connectedCount 台穿戴设备"
            connectedCount > 0 -> "已连接 $connectedCount/${displayDevices.size} 台设备"
            else -> "${displayDevices.size} 台设备未连接"
        }
        builder.setContentTitle(title)

        // Collapsed: concise single-line summary of the first two devices
        val summary = displayDevices.take(2).joinToString(" · ") { dev ->
            val battery = dev.getBatteryLevel(0)
            if (battery in 0..100) "${dev.aliasOrName} $battery%" else dev.aliasOrName
        } + if (displayDevices.size > 2) " 等 ${displayDevices.size} 台" else ""
        builder.setContentText(summary)

        // Expanded: one plain-text line per device (no fragile Html.fromHtml)
        val bigText = displayDevices.joinToString("\n") { dev ->
            val battery = dev.getBatteryLevel(0)
            val batterySuffix = if (battery in 0..100) " · 电量 $battery%" else ""
            "${dev.aliasOrName} · ${stateLabel(dev)}$batterySuffix"
        }
        builder.setStyle(
            NotificationCompat.BigTextStyle().bigText(bigText).setBigContentTitle(title)
        )

        if (displayDevices.any { it.isInitialized && it.deviceCoordinator.supportsDataFetching(it) }) {
            builder.addAction(R.drawable.ic_refresh, "全部同步", fetchPendingIntent(context, null))
        } else if (displayDevices.any {
                it.state == GBDevice.State.NOT_CONNECTED ||
                    it.state == GBDevice.State.WAITING_FOR_RECONNECT
            }
        ) {
            builder.addAction(
                R.drawable.ic_notification,
                "重新连接",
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
            PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun connectPendingIntent(context: Context, device: GBDevice?): PendingIntent {
        val intent = Intent(context, DeviceCommunicationService::class.java).apply {
            setPackage(context.packageName)
            action = DeviceService.ACTION_CONNECT
            device?.let { putExtra(GBDevice.EXTRA_DEVICE, it) }
        }
        return PendingIntent.getService(
            context,
            2,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * Today's total steps across the step-counter devices, matching the Steps widget logic.
     * Fully defensive: returns 0 on any error so notification building can never throw.
     */
    private fun todayStepsSafe(device: GBDevice): Int {
        return runCatching {
            if (!device.deviceCoordinator.supportsStepCounter(device)) return@runCatching 0
            GBApplication.acquireDbReadOnly().use { db ->
                val devices = GBApplication.app().deviceManager.devices
                    .filter { it.deviceCoordinator.supportsStepCounter(it) }
                if (devices.isEmpty()) return@runCatching 0
                var total = 0L
                val zone = java.time.ZoneId.systemDefault()
                val dayEnd = java.time.LocalDate.now(zone)
                    .atTime(java.time.LocalTime.MAX).atZone(zone).toInstant().toEpochMilli()
                val dayCal = Calendar.getInstance().apply { timeInMillis = dayEnd }
                devices.forEach { dev ->
                    val totals = nodomain.freeyourgadget.gadgetbridge.model.DailyTotals
                        .getDailyTotalsForDevice(dev, dayCal, db)
                    total += totals.steps
                }
                total.toInt()
            }
        }.getOrDefault(0)
    }
}
