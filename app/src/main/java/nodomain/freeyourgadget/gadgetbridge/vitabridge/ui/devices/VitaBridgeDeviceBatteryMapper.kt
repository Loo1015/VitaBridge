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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices

import android.content.Context
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.BatteryConfig
import nodomain.freeyourgadget.gadgetbridge.model.BatteryState

data class DeviceBatterySegment(
    val index: Int,
    val labelRes: Int,
    val percent: Int,
    val isCharging: Boolean,
)

data class DeviceBatterySummary(
    val primaryPercent: Int?,
    val isCharging: Boolean,
    val segments: List<DeviceBatterySegment>,
    val declaredCount: Int,
) {
    val isMultiBattery: Boolean get() = segments.size > 1
}

/**
 * Brand-neutral mapper turning upstream `DeviceCoordinator.getBatteryCount` / `getBatteryConfig`
 * and `GBDevice` battery arrays into normalized single- or multi-battery summaries.
 */
object VitaBridgeDeviceBatteryMapper {

    fun summarize(
        device: GBDevice,
        batteryCountProvider: (GBDevice) -> Int = { dev ->
            runCatching { dev.deviceCoordinator.getBatteryCount(dev) }.getOrDefault(1)
        },
        batteryConfigProvider: (GBDevice) -> Array<BatteryConfig> = { dev ->
            runCatching { dev.deviceCoordinator.getBatteryConfig(dev) }.getOrDefault(emptyArray())
        },
    ): DeviceBatterySummary {
        val count = batteryCountProvider(device).coerceIn(0, 3)
        val configs = batteryConfigProvider(device)
        val configByIndex = configs.associateBy { it.batteryIndex }

        val segments = ArrayList<DeviceBatterySegment>(count)
        for (i in 0 until count) {
            val level = device.getBatteryLevel(i)
            if (level !in 0..100) continue
            val state = device.getBatteryState(i)
            val charging = state == BatteryState.BATTERY_CHARGING || state == BatteryState.BATTERY_CHARGING_FULL
            val labelRes = configByIndex[i]?.batteryLabel
                ?.takeIf { it != GBDevice.BATTERY_LABEL_DEFAULT.toInt() && it != 0 }
                ?: device.getBatteryLabel(i)
                    .takeIf { it != GBDevice.BATTERY_LABEL_DEFAULT.toInt() && it != 0 }
                ?: R.string.battery
            segments.add(DeviceBatterySegment(index = i, labelRes = labelRes, percent = level, isCharging = charging))
        }

        // For 3-battery audio devices, prefer L / R / Case order when recognized.
        val ordered = if (segments.size > 1) {
            segments.sortedBy { seg ->
                when (seg.labelRes) {
                    R.string.left_earbud -> 0
                    R.string.right_earbud -> 1
                    R.string.battery_case -> 2
                    else -> 3 + seg.index
                }
            }
        } else {
            segments
        }

        val primary = when {
            ordered.size == 1 -> ordered[0].percent
            ordered.isNotEmpty() -> {
                // For earbuds + case, prefer the lowest active earbud if present, else average/first.
                val earbuds = ordered.filter { it.labelRes == R.string.left_earbud || it.labelRes == R.string.right_earbud }
                if (earbuds.isNotEmpty()) earbuds.minOf { it.percent } else ordered[0].percent
            }
            else -> device.getBatteryLevel(0).takeIf { it in 0..100 }
        }
        val anyCharging = ordered.any { it.isCharging }
        return DeviceBatterySummary(
            primaryPercent = primary,
            isCharging = anyCharging,
            segments = ordered,
            declaredCount = count,
        )
    }

    fun shortSegmentLabel(context: Context, labelRes: Int): String = when (labelRes) {
        R.string.left_earbud -> context.getString(R.string.vb_devices_battery_left_short)
        R.string.right_earbud -> context.getString(R.string.vb_devices_battery_right_short)
        R.string.battery_case -> context.getString(R.string.vb_devices_battery_case_short)
        else -> runCatching { context.getString(labelRes) }.getOrDefault(context.getString(R.string.battery))
    }
}
