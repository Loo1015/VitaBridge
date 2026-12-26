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
package nodomain.freeyourgadget.gadgetbridge.deviceevents

import android.app.NotificationManager
import android.content.Context
import androidx.core.content.edit
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsPreferenceConst
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiPacket
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.packets.DeviceConfig
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.BatteryState
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.AsynchronousResponse
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiSupportProvider
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.honor.HonorAppIconSyncManager
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.requests.GetBatteryLevelRequest
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowNotificationManager

class GBDeviceEventBatteryAlertLatchTest : TestBase() {

    companion object {
        private const val TEST_MAC = "AA:BB:CC:DD:EE:01"
        private const val LOW_THRESHOLD = 20
        private const val FULL_THRESHOLD = 90
        private const val LATCH_PREFS_NAME = "vitabridge_battery_alert_latch"
    }

    private lateinit var device: GBDevice
    private lateinit var notificationManager: NotificationManager
    private lateinit var shadowNm: ShadowNotificationManager
    private var notifId: Int = 0

    @Before
    fun setUpLatchFixture() {
        GBDeviceEventBatteryInfo.allowNotificationsInLocalTestForTest = true
        GBDeviceEventBatteryInfo.resetAlertLatchForTest(app)

        notificationManager = app.getSystemService(NotificationManager::class.java)
        shadowNm = shadowOf(notificationManager)
        notificationManager.cancelAll()

        device = createDummyGDevice(TEST_MAC)
        device.setState(GBDevice.State.INITIALIZED)
        DBHelper.getDevice(device, daoSession)
        // Release the test thread's write lock so StoreDataTask on THREAD_POOL_EXECUTOR never contends.
        releaseDbHandler()

        configureBatteryPrefs(TEST_MAC)
        notifId = GBDeviceEventBatteryInfo.getNotificationId(device)
    }

    @After
    fun tearDownLatchFixture() {
        GBDeviceEventBatteryInfo.allowNotificationsInLocalTestForTest = false
        GBDeviceEventBatteryInfo.resetAlertLatchForTest(app)
        notificationManager.cancelAll()
    }

    private fun configureBatteryPrefs(mac: String) {
        GBApplication.getDeviceSpecificSharedPrefs(mac).edit(commit = true) {
            clear()
            putBoolean(DeviceSettingsPreferenceConst.PREF_BATTERY_NOTIFY_LOW_ENABLED + 0, true)
            putInt(DeviceSettingsPreferenceConst.PREF_BATTERY_NOTIFY_LOW_THRESHOLD + 0, LOW_THRESHOLD)
            putBoolean(DeviceSettingsPreferenceConst.PREF_BATTERY_NOTIFY_FULL_ENABLED + 0, true)
            putInt(DeviceSettingsPreferenceConst.PREF_BATTERY_NOTIFY_FULL_THRESHOLD + 0, FULL_THRESHOLD)
        }
    }

    private fun evalBattery(
        target: GBDevice = device,
        level: Int,
        state: BatteryState = BatteryState.BATTERY_NORMAL,
        batteryIndex: Int = 0,
    ) {
        val event = GBDeviceEventBatteryInfo().apply {
            this.batteryIndex = batteryIndex
            this.level = level
            this.state = state
        }
        event.evaluate(app, target)
    }

    @Test
    fun lowBatteryCrossingThresholdAlertsOnceAndSubsequentDropsDoNotReAlertOrCancel() {
        val expectedId = 0x41000000 or (TEST_MAC.hashCode() and 0x0FFFFFFF)
        assertEquals(expectedId, notifId)

        evalBattery(level = 21)
        assertNull(shadowNm.getNotification(notifId))

        evalBattery(level = 20)
        val firstNotif = shadowNm.getNotification(notifId)
        assertNotNull("Expected low battery notification on threshold crossing", firstNotif)

        evalBattery(level = 19)
        assertSame("19% drop must neither re-alert nor cancel", firstNotif, shadowNm.getNotification(notifId))

        evalBattery(level = 18)
        assertSame("18% drop must neither re-alert nor cancel", firstNotif, shadowNm.getNotification(notifId))

        evalBattery(level = 17)
        assertSame("17% drop must neither re-alert nor cancel", firstNotif, shadowNm.getNotification(notifId))
    }

    @Test
    fun lowBatteryUnknownLevelStateAlertsOnceAndDoesNotReAlert() {
        evalBattery(level = GBDevice.BATTERY_UNKNOWN.toInt(), state = BatteryState.BATTERY_LOW)
        val firstNotif = shadowNm.getNotification(notifId)
        assertNotNull("Expected low battery notification for UNKNOWN level + BATTERY_LOW", firstNotif)

        evalBattery(level = GBDevice.BATTERY_UNKNOWN.toInt(), state = BatteryState.BATTERY_LOW)
        assertSame(
            "Repeated BATTERY_UNKNOWN + BATTERY_LOW must not re-alert",
            firstNotif,
            shadowNm.getNotification(notifId)
        )
    }

    @Test
    fun bleDisconnectAndReconnectBelowThresholdDoesNotReAlert() {
        evalBattery(level = 21)
        assertNull(shadowNm.getNotification(notifId))

        evalBattery(level = 20)
        val firstNotif = shadowNm.getNotification(notifId)
        assertNotNull(firstNotif)

        device.setState(GBDevice.State.NOT_CONNECTED)
        assertEquals(GBDevice.BATTERY_UNKNOWN.toInt(), device.getBatteryLevel(0))

        device.setState(GBDevice.State.INITIALIZED)
        evalBattery(level = 17)
        assertSame(
            "Reconnect below threshold must not re-alert",
            firstNotif,
            shadowNm.getNotification(notifId)
        )
    }

    @Test
    fun simulatedProcessRestartRetainsPersistedLatchAndDoesNotReAlert() {
        evalBattery(level = 21)
        evalBattery(level = 20)
        assertNotNull(shadowNm.getNotification(notifId))

        val latchPrefs = app.getSharedPreferences(LATCH_PREFS_NAME, Context.MODE_PRIVATE)
        assertTrue(
            "Persisted latch key must be normalized uppercase",
            latchPrefs.getBoolean("low:$TEST_MAC:0", false)
        )

        // Simulate process restart: active notifications cleared and fresh GBDevice instance created.
        notificationManager.cancelAll()
        val restartedMac = "aa:bb:cc:dd:ee:01"
        configureBatteryPrefs(restartedMac)
        val restartedDevice = createDummyGDevice(restartedMac)
        restartedDevice.setState(GBDevice.State.INITIALIZED)
        val restartedNotifId = GBDeviceEventBatteryInfo.getNotificationId(restartedDevice)
        assertEquals(notifId, restartedNotifId)
        assertEquals(
            notifId,
            GBDeviceEventBatteryInfo.getNotificationId(createDummyGDevice("  aa:bb:cc:dd:ee:01  "))
        )
        assertEquals(
            0x41000001,
            GBDeviceEventBatteryInfo.getNotificationId(createDummyGDevice("   "))
        )

        evalBattery(target = restartedDevice, level = 16)
        assertNull(
            "Restarted process below threshold must not re-alert when latch is persisted",
            shadowNm.getNotification(restartedNotifId)
        )
    }

    @Test
    fun lowBatteryHysteresisSuppressesBounceAndRearmsOnThresholdPlus3OrCharging() {
        evalBattery(level = 21)
        evalBattery(level = 20)
        val firstNotif = shadowNm.getNotification(notifId)
        assertNotNull(firstNotif)

        // Bounce to threshold + 1 (21%): notification clears, latch stays armed.
        evalBattery(level = 21)
        assertNull(shadowNm.getNotification(notifId))
        evalBattery(level = 20)
        assertNull("21% bounce must not rearm low battery latch", shadowNm.getNotification(notifId))

        // Bounce to threshold + 2 (22%): still inside hysteresis band, latch stays armed.
        evalBattery(level = 22)
        assertNull(shadowNm.getNotification(notifId))
        evalBattery(level = 20)
        assertNull("22% bounce must not rearm low battery latch", shadowNm.getNotification(notifId))

        // Rise to threshold + 3 (23%): clears latch; dropping back to 20% re-alerts once.
        evalBattery(level = 23)
        assertNull(shadowNm.getNotification(notifId))
        evalBattery(level = 20)
        val secondNotif = shadowNm.getNotification(notifId)
        assertNotNull("Dropping to 20% after reaching 23% must alert again", secondNotif)
        assertNotSame(firstNotif, secondNotif)

        // Plug in charger at 19%: clears latch and removes notification; unplugging at 20% re-alerts once.
        evalBattery(level = 19, state = BatteryState.BATTERY_CHARGING)
        assertNull(shadowNm.getNotification(notifId))
        evalBattery(level = 20, state = BatteryState.BATTERY_NORMAL)
        val thirdNotif = shadowNm.getNotification(notifId)
        assertNotNull("Dropping to 20% after charging must alert again", thirdNotif)
        assertNotSame(secondNotif, thirdNotif)
    }

    @Test
    fun fullBatteryAlertsOnceAcrossIncreasesAndRearmsAfterUnplugging() {
        evalBattery(level = 89, state = BatteryState.BATTERY_CHARGING)
        assertNull(shadowNm.getNotification(notifId))

        evalBattery(level = 90, state = BatteryState.BATTERY_CHARGING)
        val firstFull = shadowNm.getNotification(notifId)
        assertNotNull("Expected full battery notification at 90% charging", firstFull)

        evalBattery(level = 91, state = BatteryState.BATTERY_CHARGING)
        assertSame(
            "91% charging must not re-alert full battery notification",
            firstFull,
            shadowNm.getNotification(notifId)
        )

        evalBattery(level = 100, state = BatteryState.BATTERY_CHARGING_FULL)
        assertSame(
            "100% charging full must not re-alert full battery notification",
            firstFull,
            shadowNm.getNotification(notifId)
        )

        // Unplugging clears notification and rearms full latch.
        evalBattery(level = 100, state = BatteryState.BATTERY_NORMAL)
        assertNull(shadowNm.getNotification(notifId))

        evalBattery(level = 90, state = BatteryState.BATTERY_CHARGING)
        val secondFull = shadowNm.getNotification(notifId)
        assertNotNull("Re-entering full threshold while charging after unplugging must alert again", secondFull)
        assertNotSame(firstFull, secondFull)
    }

    @Test
    fun incrementalBatteryLevelUpdatesWhileChargingDoNotReFireFullAlert() {
        evalBattery(level = 89, state = BatteryState.BATTERY_CHARGING)
        assertNull(shadowNm.getNotification(notifId))

        GBDeviceEventBatteryIncrementalInfo(0, 90).evaluate(app, device)
        val firstFull = shadowNm.getNotification(notifId)
        assertNotNull("Expected full battery notification at 90% charging", firstFull)

        GBDeviceEventBatteryIncrementalInfo(0, 91).evaluate(app, device)
        assertSame(
            "Incremental 91% with default UNKNOWN state must not clear full latch",
            firstFull,
            shadowNm.getNotification(notifId)
        )

        GBDeviceEventBatteryIncrementalInfo(0, 92).evaluate(app, device)
        assertSame(
            "Incremental 92% with default UNKNOWN state must not re-fire full alert",
            firstFull,
            shadowNm.getNotification(notifId)
        )

        GBDeviceEventBatteryIncrementalInfo(0, 100).evaluate(app, device)
        assertSame(
            "Incremental 100% with default UNKNOWN state must not re-fire full alert",
            firstFull,
            shadowNm.getNotification(notifId)
        )

        GBDeviceEventBatteryIncrementalInfo(0, BatteryState.BATTERY_NORMAL).evaluate(app, device)
        assertNull(shadowNm.getNotification(notifId))

        GBDeviceEventBatteryIncrementalInfo(0, BatteryState.BATTERY_CHARGING).evaluate(app, device)
        val secondFull = shadowNm.getNotification(notifId)
        assertNotNull("Re-entering charging at 100% after unplugging must alert again", secondFull)
        assertNotSame(firstFull, secondFull)
    }

    @Test
    fun statusOnlyUnknownLevelDeviceRearmsLowAlertAfterBatteryNormal() {
        evalBattery(level = GBDevice.BATTERY_UNKNOWN.toInt(), state = BatteryState.BATTERY_LOW)
        val firstLow = shadowNm.getNotification(notifId)
        assertNotNull("Expected low battery notification for status-only BATTERY_LOW", firstLow)

        evalBattery(level = GBDevice.BATTERY_UNKNOWN.toInt(), state = BatteryState.BATTERY_LOW)
        assertSame(
            "Repeated status-only BATTERY_LOW must stay latched",
            firstLow,
            shadowNm.getNotification(notifId)
        )

        evalBattery(level = GBDevice.BATTERY_UNKNOWN.toInt(), state = BatteryState.BATTERY_NORMAL)
        assertNull("BATTERY_NORMAL must clear status-only notification and rearm latch", shadowNm.getNotification(notifId))

        evalBattery(level = GBDevice.BATTERY_UNKNOWN.toInt(), state = BatteryState.BATTERY_LOW)
        val secondLow = shadowNm.getNotification(notifId)
        assertNotNull("Subsequent status-only BATTERY_LOW after BATTERY_NORMAL must alert again", secondLow)
        assertNotSame(firstLow, secondLow)
    }

    @Test
    fun huaweiHandlersDoNotOverwriteDeviceBatteryLevelBeforeEvaluateGBDeviceEvent() {
        val plainParams = object : HuaweiPacket.ParamsProvider() {
            override fun areTransactionsCrypted(): Boolean = false
            override fun getSecretKey(): ByteArray = ByteArray(16)
        }

        val huaweiDevice = createDummyGDevice("70:A7:03:CA:33:D5")
        huaweiDevice.setState(GBDevice.State.INITIALIZED)
        huaweiDevice.setBatteryLevel(25, 0)
        huaweiDevice.setBatteryLevel(50, 1)

        val support = mock(HuaweiSupportProvider::class.java)
        val iconSyncManager = mock(HonorAppIconSyncManager::class.java)
        `when`(support.getDevice()).thenReturn(huaweiDevice)
        `when`(support.getContext()).thenReturn(app)
        `when`(support.isAuthInProgress()).thenReturn(false)
        `when`(support.getParamsProvider()).thenReturn(plainParams)
        `when`(support.getHonorAppIconSyncManager()).thenReturn(iconSyncManager)
        `when`(iconSyncManager.handleAsyncPacket(any(HuaweiPacket::class.java))).thenReturn(false)
        `when`(support.startBatteryRunnerDelayed()).thenReturn(true)

        val observedDeviceLevels = mutableListOf<Pair<Int, Int>>()
        val observedEventLevels = mutableListOf<Pair<Int, Int>>()
        doAnswer { invocation ->
            val evt = invocation.getArgument<GBDeviceEventBatteryInfo>(0)
            observedDeviceLevels.add(evt.batteryIndex to huaweiDevice.getBatteryLevel(evt.batteryIndex))
            observedEventLevels.add(evt.batteryIndex to evt.level)
            null
        }.`when`(support).evaluateGBDeviceEvent(any(GBDeviceEventBatteryInfo::class.java))

        // 1) GetBatteryLevelRequest - single battery
        val singleReqResp = object : DeviceConfig.BatteryLevel.Response(plainParams) {
            override fun parseTlv() {
                this.level = 20
                this.multi_level = null
                this.status = null
            }
        }
        singleReqResp.serviceId = DeviceConfig.id
        singleReqResp.commandId = DeviceConfig.BatteryLevel.id
        val req = GetBatteryLevelRequest(support)
        assertTrue(req.handleResponse(singleReqResp))
        req.handleResponse()

        // 2) GetBatteryLevelRequest - multi battery
        val multiReqResp = object : DeviceConfig.BatteryLevel.Response(plainParams) {
            override fun parseTlv() {
                this.level = 18
                this.multi_level = byteArrayOf(18, 95)
                this.status = byteArrayOf(0, 1)
            }
        }
        multiReqResp.serviceId = DeviceConfig.id
        multiReqResp.commandId = DeviceConfig.BatteryLevel.id
        val multiReq = GetBatteryLevelRequest(support)
        assertTrue(multiReq.handleResponse(multiReqResp))
        multiReq.handleResponse()

        // 3) AsynchronousResponse - single battery
        val asyncHandler = AsynchronousResponse(support)
        val singleAsyncResp = object : DeviceConfig.BatteryLevel.Response(plainParams) {
            override fun parseTlv() {
                this.level = 19
                this.multi_level = null
                this.status = null
            }
        }
        singleAsyncResp.serviceId = DeviceConfig.id
        singleAsyncResp.commandId = DeviceConfig.BatteryLevel.id_change
        asyncHandler.handleResponse(singleAsyncResp)

        // 4) AsynchronousResponse - multi battery
        val multiAsyncResp = object : DeviceConfig.BatteryLevel.Response(plainParams) {
            override fun parseTlv() {
                this.level = 17
                this.multi_level = byteArrayOf(17, 92)
                this.status = byteArrayOf(0, 1)
            }
        }
        multiAsyncResp.serviceId = DeviceConfig.id
        multiAsyncResp.commandId = DeviceConfig.BatteryLevel.id_change
        asyncHandler.handleResponse(multiAsyncResp)

        assertEquals(
            listOf(
                0 to 25,
                0 to 25,
                1 to 50,
                0 to 25,
                0 to 25,
                1 to 50,
            ),
            observedDeviceLevels
        )
        assertEquals(
            listOf(
                0 to 20,
                0 to 18,
                1 to 95,
                0 to 19,
                0 to 17,
                1 to 92,
            ),
            observedEventLevels
        )
    }
}
