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

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.card.MaterialCardView
import com.google.android.material.progressindicator.LinearProgressIndicator
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.BatteryInfoActivity
import nodomain.freeyourgadget.gadgetbridge.activities.BatteryInfoChartFragment
import nodomain.freeyourgadget.gadgetbridge.activities.charts.mpchart.GbChartView
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.BatteryState
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.DeviceSurfaceCategory
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.VitaBridgeDeviceSurfaceTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.annotation.Config

@Config(qualifiers = "en-rUS-w360dp-h720dp-mdpi")
class VitaBridgeBatteryInfoUiTest : TestBase() {

    private fun launchBatteryActivity(
        device: GBDevice,
        batteryIndex: Int = 0,
    ) = run {
        releaseDbHandler()
        val intent = Intent(app, BatteryInfoActivity::class.java).apply {
            putExtra(GBDevice.EXTRA_DEVICE, device)
            putExtra(GBDevice.BATTERY_INDEX, batteryIndex)
        }
        Robolectric.buildActivity(BatteryInfoActivity::class.java, intent).setup()
    }

    private fun findSeekBars(root: View): List<SeekBar> {
        val out = mutableListOf<SeekBar>()
        fun walk(v: View) {
            if (v is SeekBar) out += v
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
        }
        walk(root)
        return out
    }

    private fun collectLampText(lamp: VitaBridgeStatusLampView): String {
        for (i in 0 until lamp.childCount) {
            val child = lamp.getChildAt(i)
            if (child is TextView) return child.text.toString()
        }
        return ""
    }

    @Test
    fun singleBatteryRendersHeroCardWithVbNumAndNoLegacySeekBar() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val device = GBDevice("AA:BB:CC:DD:EE:01", "Honor Band 10", null, null, DeviceType.HONORBAND10).apply {
            setState(GBDevice.State.INITIALIZED)
            setBatteryLevel(84, 0)
            setBatteryVoltage(4.12f, 0)
            setBatteryState(BatteryState.BATTERY_NORMAL, 0)
        }

        val controller = launchBatteryActivity(device)
        try {
            val activity = controller.get()
            val heroCard = activity.findViewById<MaterialCardView>(R.id.vb_battery_hero_card)
            assertNotNull(heroCard)
            assertEquals(VitaBridgeUiMode.dp(activity, 20).toFloat(), heroCard.radius, 0.5f)

            val levelText = activity.findViewById<TextView>(R.id.battery_status_battery_level)
            assertEquals("84%", levelText.text.toString())
            assertEquals("tnum", levelText.fontFeatureSettings)

            val voltageText = activity.findViewById<TextView>(R.id.battery_status_battery_voltage)
            assertEquals("4.12 V", voltageText.text.toString())
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.battery_status_details).visibility)

            val lamp = activity.findViewById<VitaBridgeStatusLampView>(R.id.vb_battery_status_lamp)
            assertEquals(View.VISIBLE, lamp.visibility)
            assertEquals(activity.getString(R.string.vb_battery_status_connected), collectLampText(lamp))

            val bar = activity.findViewById<LinearProgressIndicator>(R.id.vb_battery_level_bar)
            assertEquals(84, bar.progress)
            assertEquals(
                listOf(ContextCompat.getColor(activity, R.color.vb_leaf)),
                bar.indicatorColor.toList(),
            )

            assertEquals(View.GONE, activity.findViewById<View>(R.id.vb_battery_switcher_scroll).visibility)
            assertEquals(View.GONE, activity.findViewById<View>(R.id.vb_battery_switcher_divider).visibility)
            assertEquals(View.GONE, activity.findViewById<View>(R.id.battery_status_extra_name).visibility)

            assertNull(activity.findViewById<SeekBar>(R.id.battery_status_time_span_seekbar))
            val visibleSeekBars = findSeekBars(activity.window.decorView).filter { it.visibility == View.VISIBLE }
            assertTrue("Expected no visible legacy SeekBar, found ${visibleSeekBars.size}", visibleSeekBars.isEmpty())

            assertTrue(activity.findViewById<CoordinatorLayout>(R.id.vb_battery_root).clipChildren)
            assertTrue(activity.findViewById<NestedScrollView>(R.id.activity_battery_info_layout).clipChildren)

            val orbView = activity.findViewById<View>(R.id.vb_battery_device_icon_orb)
            assertNotNull(orbView)
            val orbBg = orbView.background as GradientDrawable
            assertEquals(GradientDrawable.OVAL, orbBg.shape)
            val expectedOrbColor = VitaBridgeDeviceSurfaceTheme.resolve(activity, DeviceSurfaceCategory.WEARABLE).orbBg
            assertEquals(expectedOrbColor, orbBg.color?.defaultColor)

            val chart = activity.findViewById<GbChartView>(R.id.battery_chart)
            assertEquals(VitaBridgeUiMode.dp(activity, 168), chart.layoutParams.height)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun lowBatteryThresholdsAndChargingStatesUpdateProgressBarAndLamp() {
        assumeTrue(VitaBridgeUiMode.isEnabled())

        val amberDevice = GBDevice("AA:BB:CC:DD:EE:02", "Band", null, null, DeviceType.HONORBAND10).apply {
            setState(GBDevice.State.INITIALIZED)
            setBatteryLevel(20, 0)
            setBatteryState(BatteryState.BATTERY_CHARGING, 0)
        }
        val amberCtrl = launchBatteryActivity(amberDevice)
        try {
            val activity = amberCtrl.get()
            val bar = activity.findViewById<LinearProgressIndicator>(R.id.vb_battery_level_bar)
            assertEquals(20, bar.progress)
            assertEquals(
                listOf(ContextCompat.getColor(activity, R.color.vb_amber)),
                bar.indicatorColor.toList(),
            )
            val lamp = activity.findViewById<VitaBridgeStatusLampView>(R.id.vb_battery_status_lamp)
            assertEquals(activity.getString(R.string.vb_battery_status_charging), collectLampText(lamp))
        } finally {
            amberCtrl.pause().stop().destroy()
        }

        val coralDevice = GBDevice("AA:BB:CC:DD:EE:03", "Watch", null, null, DeviceType.HONORBAND10).apply {
            setState(GBDevice.State.NOT_CONNECTED)
            setBatteryLevel(10, 0)
            setBatteryState(BatteryState.BATTERY_LOW, 0)
        }
        val coralCtrl = launchBatteryActivity(coralDevice)
        try {
            val activity = coralCtrl.get()
            val bar = activity.findViewById<LinearProgressIndicator>(R.id.vb_battery_level_bar)
            assertEquals(10, bar.progress)
            assertEquals(
                listOf(ContextCompat.getColor(activity, R.color.vb_coral)),
                bar.indicatorColor.toList(),
            )
            val lamp = activity.findViewById<VitaBridgeStatusLampView>(R.id.vb_battery_status_lamp)
            assertEquals(activity.getString(R.string.vb_battery_status_disconnected), collectLampText(lamp))
        } finally {
            coralCtrl.pause().stop().destroy()
        }
    }

    @Test
    fun rangePillsSwitchSpansAndUpdateDateRangeWithoutNpe() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val device = GBDevice("AA:BB:CC:DD:EE:04", "Honor Band 10", null, null, DeviceType.HONORBAND10).apply {
            setState(GBDevice.State.INITIALIZED)
            setBatteryLevel(76, 0)
        }

        val controller = launchBatteryActivity(device)
        try {
            val activity = controller.get()
            val pillIds = listOf(
                R.id.vb_battery_range_pill_0,
                R.id.vb_battery_range_pill_1,
                R.id.vb_battery_range_pill_2,
                R.id.vb_battery_range_pill_3,
                R.id.vb_battery_range_pill_4,
                R.id.vb_battery_range_pill_5,
            )
            val pills = pillIds.map { activity.findViewById<TextView>(it) }
            val dateFrom = activity.findViewById<TextView>(R.id.battery_status_date_from_text)
            val spanLabel = activity.findViewById<TextView>(R.id.battery_status_time_span_text)

            val selectedBg = ContextCompat.getColor(activity, R.color.vb_sheet)
            val selectedInk = ContextCompat.getColor(activity, R.color.vb_ink)
            val unselectedBg = Color.TRANSPARENT
            val unselectedInk = ContextCompat.getColor(activity, R.color.vb_ink2)

            // Default selection is index 2 (14D / two weeks).
            assertTrue(pills[2].isSelected)
            assertEquals(selectedInk, pills[2].currentTextColor)
            assertEquals(selectedBg, (pills[2].background as GradientDrawable).color?.defaultColor)
            assertFalse(pills[0].isSelected)
            assertEquals(unselectedInk, pills[0].currentTextColor)
            assertEquals(unselectedBg, (pills[0].background as GradientDrawable).color?.defaultColor)

            val dateTo = activity.findViewById<TextView>(R.id.battery_status_date_to_text)
            val initialTo = dateTo.text.toString()
            activity.findViewById<View>(R.id.vb_battery_date_prev).performClick()
            assertNotEquals("Previous period button must shift end date backward", initialTo, dateTo.text.toString())

            pills[0].performClick()
            val from1d = dateFrom.text.toString()
            assertTrue(pills[0].isSelected)
            assertEquals(activity.getString(R.string.calendar_day), spanLabel.text.toString())

            for (idx in 1..4) {
                pills[idx].performClick()
                assertTrue("Pill $idx should be selected", pills[idx].isSelected)
                assertFalse("Previous pill ${idx - 1} should be deselected", pills[idx - 1].isSelected)
            }

            pills[5].performClick()
            val from1y = dateFrom.text.toString()
            assertTrue(pills[5].isSelected)
            assertEquals(activity.getString(R.string.calendar_year), spanLabel.text.toString())
            assertNotEquals("1D and 1Y start dates must differ", from1d, from1y)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun multiBatterySwitcherTogglesIndicesAndRefreshesHeroAndChart() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val device = GBDevice("AA:BB:CC:DD:EE:05", "Galaxy Buds2", null, null, DeviceType.GALAXY_BUDS2).apply {
            setState(GBDevice.State.INITIALIZED)
            setBatteryLevel(75, 0) // Case
            setBatteryLevel(92, 1) // Left
            setBatteryLevel(15, 2) // Right
        }

        val controller = launchBatteryActivity(device, batteryIndex = 1)
        try {
            val activity = controller.get()
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.vb_battery_switcher_divider).visibility)
            assertEquals(View.VISIBLE, activity.findViewById<View>(R.id.vb_battery_switcher_scroll).visibility)

            val container = activity.findViewById<LinearLayout>(R.id.vb_battery_switcher_container)
            assertEquals(3, container.childCount)
            val leftCell = container.getChildAt(0) as ViewGroup
            val rightCell = container.getChildAt(1) as ViewGroup
            val caseCell = container.getChildAt(2) as ViewGroup
            assertEquals(1, leftCell.tag)
            assertEquals(2, rightCell.tag)
            assertEquals(0, caseCell.tag)
            assertTrue(leftCell.isSelected)
            assertTrue(
                "Expected mini LinearProgressIndicator inside battery cell",
                (0 until leftCell.childCount).any { leftCell.getChildAt(it) is LinearProgressIndicator },
            )

            val levelText = activity.findViewById<TextView>(R.id.battery_status_battery_level)
            val extraName = activity.findViewById<TextView>(R.id.battery_status_extra_name)
            val bar = activity.findViewById<LinearProgressIndicator>(R.id.vb_battery_level_bar)

            assertEquals("92%", levelText.text.toString())
            assertEquals(activity.getString(R.string.left_earbud), extraName.text.toString())
            assertEquals(
                listOf(ContextCompat.getColor(activity, R.color.vb_leaf)),
                bar.indicatorColor.toList(),
            )

            rightCell.performClick()
            assertEquals("15%", levelText.text.toString())
            assertEquals(activity.getString(R.string.right_earbud), extraName.text.toString())
            assertEquals(
                listOf(ContextCompat.getColor(activity, R.color.vb_amber)),
                bar.indicatorColor.toList(),
            )
            assertTrue(container.getChildAt(1).isSelected)

            container.getChildAt(2).performClick()
            assertEquals("75%", levelText.text.toString())
            assertEquals(activity.getString(R.string.battery_case), extraName.text.toString())
            assertEquals(
                listOf(ContextCompat.getColor(activity, R.color.vb_leaf)),
                bar.indicatorColor.toList(),
            )
            assertTrue(container.getChildAt(2).isSelected)

            val fragment = activity.supportFragmentManager.findFragmentById(R.id.batteryChartFragmentHolder)
            assertTrue("Expected BatteryInfoChartFragment to be mounted", fragment is BatteryInfoChartFragment)
            val chart = activity.findViewById<GbChartView>(R.id.battery_chart)
            assertNotNull(chart)
            assertEquals(ContextCompat.getColor(activity, R.color.vb_ink3), chart.xAxis.textColor)
            assertEquals(ContextCompat.getColor(activity, R.color.vb_hair), chart.axisLeft.gridColor)
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
