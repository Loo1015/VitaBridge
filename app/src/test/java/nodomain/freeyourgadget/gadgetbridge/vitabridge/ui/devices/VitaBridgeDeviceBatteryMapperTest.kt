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

import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.BatteryConfig
import nodomain.freeyourgadget.gadgetbridge.model.BatteryState
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VitaBridgeDeviceBatteryMapperTest : TestBase() {

    private fun testDevice(): GBDevice =
        GBDevice("20:00:00:00:00:01", "Test", null, null, DeviceType.TEST)

    @Test
    fun singleBatteryReportsPrimaryAndChargingState() {
        val device = testDevice().apply {
            setBatteryLevel(82, 0)
            setBatteryState(BatteryState.BATTERY_CHARGING, 0)
        }
        val summary = VitaBridgeDeviceBatteryMapper.summarize(
            device,
            batteryCountProvider = { 1 },
            batteryConfigProvider = { emptyArray() },
        )
        assertFalse(summary.isMultiBattery)
        assertEquals(82, summary.primaryPercent)
        assertTrue(summary.isCharging)
        assertEquals(1, summary.segments.size)
    }

    @Test
    fun threeBatteryEarbudsOrdersLeftRightCaseAndUsesLowestEarbudAsPrimary() {
        val device = testDevice().apply {
            setBatteryLevel(82, 0) // Case
            setBatteryLevel(90, 1) // Left
            setBatteryLevel(100, 2) // Right
        }
        val configs = arrayOf(
            BatteryConfig(0, R.drawable.ic_buds_pro_case, R.string.battery_case),
            BatteryConfig(1, R.drawable.ic_nothing_ear_l, R.string.left_earbud),
            BatteryConfig(2, R.drawable.ic_nothing_ear_r, R.string.right_earbud),
        )
        val summary = VitaBridgeDeviceBatteryMapper.summarize(
            device,
            batteryCountProvider = { 3 },
            batteryConfigProvider = { configs },
        )
        assertTrue(summary.isMultiBattery)
        assertEquals(
            listOf(R.string.left_earbud, R.string.right_earbud, R.string.battery_case),
            summary.segments.map { it.labelRes },
        )
        assertEquals(listOf(90, 100, 82), summary.segments.map { it.percent })
        assertEquals(90, summary.primaryPercent)
    }

    @Test
    fun unknownBatteryLevelsAreExcludedGracefully() {
        val device = testDevice()
        val summary = VitaBridgeDeviceBatteryMapper.summarize(
            device,
            batteryCountProvider = { 1 },
            batteryConfigProvider = { emptyArray() },
        )
        assertFalse(summary.isMultiBattery)
        assertNull(summary.primaryPercent)
        assertTrue(summary.segments.isEmpty())
    }
}
