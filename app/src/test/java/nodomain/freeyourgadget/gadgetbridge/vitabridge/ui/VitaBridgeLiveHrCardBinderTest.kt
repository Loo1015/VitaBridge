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

import android.view.View
import android.widget.TextView
import nodomain.freeyourgadget.gadgetbridge.devices.RealtimeHeartRateMode
import nodomain.freeyourgadget.gadgetbridge.test.GBTestApplication
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayCardId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

class VitaBridgeLiveHrCardBinderTest : TestBase() {
    private fun connectedTestDevice(address: String = "00:00:00:00:00:01") =
        createDummyGDevice(address).apply { setState(nodomain.freeyourgadget.gadgetbridge.impl.GBDevice.State.CONNECTED) }

    @Test
    fun selectDevicePicksConnectedOrInitializedDeviceOnly() {
        assertNull(VitaBridgeLiveHrCardBinder.selectDevice(listOf(createDummyGDevice("00:00:00:00:00:02"))))
        val connected = connectedTestDevice()
        assertEquals(connected, VitaBridgeLiveHrCardBinder.selectDevice(listOf(connected)))
        val initialized = createDummyGDevice("00:00:00:00:00:03").apply {
            setState(nodomain.freeyourgadget.gadgetbridge.impl.GBDevice.State.INITIALIZED)
        }
        assertEquals(initialized, VitaBridgeLiveHrCardBinder.selectDevice(listOf(initialized)))
    }

    @Test
    fun cardIsHiddenUntilBoundAndVisibleAfterBinding() {
        val binder = VitaBridgeLiveHrCardBinder(app)
        assertEquals(View.GONE, binder.view.visibility)

        binder.bind(connectedTestDevice(), RealtimeHeartRateMode.CONTINUOUS_STREAM)
        assertEquals(View.VISIBLE, binder.view.visibility)
        binder.dispose()
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun continuousStreamShowsConcreteStateAndStats() {
        val binder = VitaBridgeLiveHrCardBinder(app)
        binder.bind(connectedTestDevice(), RealtimeHeartRateMode.CONTINUOUS_STREAM)

        assertTrue(findText(binder.view, "等待采样…"))
        assertEquals("停止", findActionText(binder.view))
        assertEquals("--", findBpm(binder.view))

        binder.onHeartRateSample(72, 1_000L)
        binder.onHeartRateSample(88, 2_000L)
        assertTrue(findText(binder.view, "实时监测中"))
        assertEquals("停止", findActionText(binder.view))
        assertEquals("88", findBpm(binder.view))
        assertTrue(findText(binder.view, "最小 72 · 最大 88 · 平均 80"))

        binder.onActionClick()
        assertTrue(findText(binder.view, "待命"))
        assertEquals("开始测量", findActionText(binder.view))

        binder.onActionClick()
        assertEquals("停止", findActionText(binder.view))
        binder.onPause()
        assertTrue(findText(binder.view, "待命"))
        assertEquals("开始测量", findActionText(binder.view))
        binder.dispose()
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun oneShotShowsDoneStateWithoutContinuousStats() {
        val binder = VitaBridgeLiveHrCardBinder(app)
        binder.bind(connectedTestDevice(), RealtimeHeartRateMode.ONE_SHOT)

        binder.onHeartRateSample(77, 1_000L)

        assertTrue(findText(binder.view, "测量完成"))
        assertEquals("77", findBpm(binder.view))
        assertEquals("开始测量", findActionText(binder.view))
        binder.dispose()
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun deviceManagedShowsPassiveCapsule() {
        val binder = VitaBridgeLiveHrCardBinder(app)
        binder.bind(connectedTestDevice(), RealtimeHeartRateMode.DEVICE_MANAGED)

        assertEquals("由设备端控制", findActionText(binder.view))
        binder.onHeartRateSample(70, 1_000L)
        assertEquals("由设备端控制", findActionText(binder.view))
        binder.dispose()
    }

    @Test
    fun disconnectedDeviceHidesTheCard() {
        val binder = VitaBridgeLiveHrCardBinder(app)
        binder.bind(connectedTestDevice(), RealtimeHeartRateMode.CONTINUOUS_STREAM)
        binder.hide()

        assertEquals(View.GONE, binder.view.visibility)
        assertNull(binder.device)
    }

    @Test
    fun metricDetailHidesStripWhenCardIsNotHr() {
        registerDeviceWithManager(connectedTestDevice())
        val intent = VitaBridgeMetricDetailActivity.createIntent(app, TodayCardId.STEPS, java.time.LocalDate.now())
        val controller = org.robolectric.Robolectric.buildActivity(VitaBridgeMetricDetailActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            val title = activity.getString(nodomain.freeyourgadget.gadgetbridge.R.string.vb_r2_dtl_live_hr_title)
            assertFalse(findText(activity.window.decorView, title))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun metricDetailShowsStripForHrWithSupportedDevice() {
        registerDeviceWithManager(connectedTestDevice())
        val intent = VitaBridgeMetricDetailActivity.createIntent(app, TodayCardId.HR, java.time.LocalDate.now())
        val controller = org.robolectric.Robolectric.buildActivity(VitaBridgeMetricDetailActivity::class.java, intent).setup()
        try {
            assertTrue(findText(controller.get().window.decorView, "实时心率"))
            assertTrue(findText(controller.get().window.decorView, "等待采样…"))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun unsupportedDevicesNeverExposeLiveHrCardOrSelection() {
        val honorBand10 = nodomain.freeyourgadget.gadgetbridge.impl.GBDevice(
            "70:A7:03:CA:33:D5",
            "HONOR Band 10-3D5",
            "Honor Band 10",
            null,
            nodomain.freeyourgadget.gadgetbridge.model.DeviceType.HONORBAND10,
        ).apply {
            setState(nodomain.freeyourgadget.gadgetbridge.impl.GBDevice.State.INITIALIZED)
        }
        nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiDeviceStateManager.get(honorBand10)
            .addCommandsForService(
                nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.HrRriTest.id.toInt(),
                byteArrayOf(nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.HrRriTest.OpenOrClose.id),
            )
        // Mi Watch Lite has historical HR but explicitly sets supportsRealtimeData = false.
        val miWatchLite = nodomain.freeyourgadget.gadgetbridge.impl.GBDevice(
            "11:22:33:44:55:66",
            "Mi Watch Lite",
            "Mi Watch Lite",
            null,
            nodomain.freeyourgadget.gadgetbridge.model.DeviceType.MIWATCHLITE,
        ).apply {
            setState(nodomain.freeyourgadget.gadgetbridge.impl.GBDevice.State.INITIALIZED)
        }

        assertNull(VitaBridgeLiveHrCardBinder.selectDevice(listOf(honorBand10, miWatchLite)))
        registerDeviceWithManager(honorBand10)
        registerDeviceWithManager(miWatchLite)

        val intent = VitaBridgeMetricDetailActivity.createIntent(app, TodayCardId.HR, java.time.LocalDate.now())
        val controller = org.robolectric.Robolectric.buildActivity(VitaBridgeMetricDetailActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            assertNull(activity.liveHrBinder)
            assertEquals(0, activity.liveHrContainer.childCount)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    @Config(qualifiers = "en")
    fun englishLocaleRendersEnglishLiveHrStrings() {
        val binder = VitaBridgeLiveHrCardBinder(app)
        binder.bind(connectedTestDevice(), RealtimeHeartRateMode.CONTINUOUS_STREAM)

        assertTrue(findText(binder.view, "Live heart rate"))
        assertTrue(findText(binder.view, "Waiting for sample…"))
        assertEquals("Stop", findActionText(binder.view))

        binder.onHeartRateSample(72, 1_000L)
        binder.onHeartRateSample(88, 2_000L)
        assertTrue(findText(binder.view, "Streaming"))
        assertTrue(findText(binder.view, "Min 72 · Max 88 · Avg 80"))

        binder.onActionClick()
        assertTrue(findText(binder.view, "Standby"))
        assertEquals("Start", findActionText(binder.view))
        binder.dispose()
    }

    private fun findText(root: View, text: String): Boolean {
        if (root is TextView && root.text?.toString() == text) return true
        if (root is android.view.ViewGroup) {
            for (i in 0 until root.childCount) {
                if (findText(root.getChildAt(i), text)) return true
            }
        }
        return false
    }

    private fun findActionText(root: View): String? {
        val pill = root.findViewById<TextView?>(nodomain.freeyourgadget.gadgetbridge.R.id.vb_button_pill)
        return pill?.text?.toString()
    }

    private fun findBpm(root: View): String? {
        if (root is TextView && root.tag == VitaBridgeLiveHrCardBinder.BPM_VIEW_TAG) return root.text?.toString()
        if (root is android.view.ViewGroup) {
            for (i in 0 until root.childCount) {
                val found = findBpm(root.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }
}
