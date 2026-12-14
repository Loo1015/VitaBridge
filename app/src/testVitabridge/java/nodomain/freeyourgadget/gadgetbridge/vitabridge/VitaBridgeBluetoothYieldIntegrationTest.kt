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

import android.app.Notification
import android.content.Context
import android.content.res.Configuration
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBluetoothYieldManager.YieldDuration
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeNotificationBuilder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.Shadows
import java.util.Locale

/**
 * Integration tests running under [TestBase] (with [GBApplication] initialized) verifying
 * [GBPrefs.getAutoReconnect], [VitaBridgeScalePowerManager.shouldAllowAutoReconnect], and
 * [VitaBridgeNotificationBuilder] idle-path fallback for yielded wearables.
 */
class VitaBridgeBluetoothYieldIntegrationTest : TestBase() {

    @Before
    fun resetYieldState() {
        VitaBridgeBluetoothYieldManager.resetForTest(app)
        VitaBridgeNotificationBuilder.resetForTest()
    }

    @After
    fun cleanUpYieldState() {
        VitaBridgeBluetoothYieldManager.resetForTest(app)
        VitaBridgeNotificationBuilder.resetForTest()
    }

    private fun localizedContext(locale: Locale): Context {
        val config = Configuration(app.resources.configuration).apply {
            setLocale(locale)
        }
        return app.createConfigurationContext(config)
    }

    private fun mockScale(address: String): GBDevice {
        val device = mock(GBDevice::class.java)
        val coordinator = mock(DeviceCoordinator::class.java)
        `when`(device.address).thenReturn(address)
        `when`(device.aliasOrName).thenReturn("Mi Scale")
        `when`(device.deviceCoordinator).thenReturn(coordinator)
        `when`(coordinator.getDeviceKind(device)).thenReturn(DeviceCoordinator.DeviceKind.SCALE)
        `when`(coordinator.isConnectable).thenReturn(true)
        return device
    }

    @Test
    fun gbPrefsAutoReconnectReturnsFalseWhileYieldedAndRestoresAfterClear() {
        val wearable = createDummyGDevice("20:00:00:00:00:11")
        GBApplication.getDeviceSpecificSharedPrefs(wearable.address).edit()
            .putBoolean(GBPrefs.DEVICE_AUTO_RECONNECT, true)
            .apply()

        assertTrue(GBApplication.getPrefs().getAutoReconnect(wearable))

        VitaBridgeBluetoothYieldManager.yieldDevice(app, wearable, YieldDuration.MINUTES_30)
        assertFalse(GBApplication.getPrefs().getAutoReconnect(wearable))

        VitaBridgeBluetoothYieldManager.clearYield(app, wearable.address)
        assertTrue(GBApplication.getPrefs().getAutoReconnect(wearable))
    }

    @Test
    fun scaleShouldAllowAutoReconnectRespectsYieldEvenInAlwaysListenMode() {
        val scale = mockScale("20:00:00:00:00:22")
        VitaBridgeScalePowerManager.savePolicy(app, scale.address, ScalePowerPolicy(mode = ScalePowerMode.ALWAYS_LISTEN))

        assertTrue(VitaBridgeScalePowerManager.shouldAllowAutoReconnect(scale))

        VitaBridgeBluetoothYieldManager.yieldDevice(app, scale, YieldDuration.HOURS_2)
        assertFalse(VitaBridgeScalePowerManager.shouldAllowAutoReconnect(scale))

        VitaBridgeBluetoothYieldManager.clearYield(app, scale.address)
        assertTrue(VitaBridgeScalePowerManager.shouldAllowAutoReconnect(scale))
    }

    @Test
    fun notificationBuilderIdleFallbackShowsSingleAndMultiYieldedWearables() {
        val band1 = createDummyGDevice("20:00:00:00:00:31")
        val band2 = createDummyGDevice("20:00:00:00:00:32")

        // Inject paired wearables into DeviceManager via reflection (same list returned by getDevices()).
        val dm = GBApplication.app().deviceManager
        val listField = dm.javaClass.getDeclaredField("deviceList").apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST")
        val backingList = listField.get(dm) as MutableList<GBDevice>
        val snapshot = ArrayList(backingList)
        backingList.clear()
        backingList.addAll(listOf(band1, band2))

        try {
            // 1) Single yielded wearable when selectedDevices is empty -> routes through buildSingle
            VitaBridgeBluetoothYieldManager.yieldDevice(app, band1, YieldDuration.MINUTES_30)
            val singleNotif = VitaBridgeNotificationBuilder.build(
                emptyList(),
                localizedContext(Locale.SIMPLIFIED_CHINESE),
            )
            assertEquals(
                "${band1.aliasOrName} · 已让出蓝牙",
                singleNotif.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            )
            assertEquals(
                "已让出蓝牙给官方 App",
                singleNotif.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            )
            val singleAction = singleNotif.actions?.firstOrNull()
            assertNotNull(singleAction)
            assertEquals("恢复接管", singleAction!!.title?.toString())
            val singleIntent = Shadows.shadowOf(singleAction.actionIntent).savedIntent
            assertTrue(singleIntent.getBooleanExtra(DeviceService.EXTRA_CLEAR_YIELD, false))
            assertNotNull(singleIntent.getParcelableExtra<GBDevice>(GBDevice.EXTRA_DEVICE))

            // 2) Two yielded wearables when selectedDevices is empty -> multi-yield notification with clear-all
            VitaBridgeBluetoothYieldManager.yieldDevice(app, band2, YieldDuration.INDEFINITE)
            val multiNotif = VitaBridgeNotificationBuilder.build(
                emptyList(),
                localizedContext(Locale.SIMPLIFIED_CHINESE),
            )
            assertEquals(
                "2 台设备已让出蓝牙",
                multiNotif.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
            )
            assertEquals(
                "已让出蓝牙给官方 App",
                multiNotif.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
            )
            val multiAction = multiNotif.actions?.firstOrNull()
            assertNotNull(multiAction)
            assertEquals("恢复接管", multiAction!!.title?.toString())
            val multiIntent = Shadows.shadowOf(multiAction.actionIntent).savedIntent
            assertTrue(multiIntent.getBooleanExtra(DeviceService.EXTRA_CLEAR_YIELD, false))
            assertNull(multiIntent.getParcelableExtra<GBDevice>(GBDevice.EXTRA_DEVICE))
        } finally {
            backingList.clear()
            backingList.addAll(snapshot)
        }
    }
}
