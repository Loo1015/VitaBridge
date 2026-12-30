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
import android.app.Application
import android.app.Notification
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBluetoothYieldManager.YieldDuration
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBluetoothYieldManager.YieldState
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.FaqSearchItem
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeAuthKeyGuideHelper
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeAuthKeyGuideHelper.AuthKeyGuidance
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeAuthKeyGuideHelper.KeyFormatKind
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeNotificationBuilder
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.filterFaqs
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class, qualifiers = "mdpi")
class VitaBridgeBluetoothYieldManagerTest {

    private val app: Application
        get() = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        VitaBridgeBluetoothYieldManager.resetForTest(app)
        VitaBridgeNotificationBuilder.resetForTest()
    }

    @After
    fun tearDown() {
        VitaBridgeBluetoothYieldManager.resetForTest(app)
        VitaBridgeNotificationBuilder.resetForTest()
    }

    private fun localizedContext(locale: Locale): Context {
        val config = Configuration(app.resources.configuration).apply {
            setLocale(locale)
        }
        return app.createConfigurationContext(config)
    }

    private fun fakeDevice(
        address: String,
        name: String = "Test Wearable",
        kind: DeviceCoordinator.DeviceKind = DeviceCoordinator.DeviceKind.FITNESS_BAND,
        connected: Boolean = false,
    ): GBDevice {
        val device = mock(GBDevice::class.java)
        val coordinator = mock(DeviceCoordinator::class.java)
        `when`(device.address).thenReturn(address)
        `when`(device.aliasOrName).thenReturn(name)
        `when`(device.isInitialized).thenReturn(connected)
        `when`(device.isConnected).thenReturn(connected)
        `when`(device.isConnecting).thenReturn(false)
        `when`(device.isInitializing).thenReturn(false)
        `when`(device.isBusy).thenReturn(false)
        `when`(device.state).thenReturn(
            if (connected) GBDevice.State.INITIALIZED else GBDevice.State.NOT_CONNECTED
        )
        `when`(device.getBatteryLevel(0)).thenReturn(80)
        `when`(device.deviceCoordinator).thenReturn(coordinator)
        `when`(coordinator.getDeviceKind(device)).thenReturn(kind)
        `when`(coordinator.isConnectable).thenReturn(true)
        `when`(coordinator.supportsStepCounter(device)).thenReturn(false)
        `when`(coordinator.supportsDataFetching(device)).thenReturn(true)
        return device
    }

    @Test
    fun pureTimeRulesHandleDurationsRollbackAndCountdownFormatting() {
        val base = 1_750_000_000_000L

        val state30m = YieldState("AA:BB:CC:DD:EE:01", base, base + YieldDuration.MINUTES_30.durationMs)
        assertTrue(VitaBridgeBluetoothYieldManager.isStateActive(state30m, base))
        assertTrue(VitaBridgeBluetoothYieldManager.isStateActive(state30m, base + 29L * 60_000L))
        assertFalse(VitaBridgeBluetoothYieldManager.isStateActive(state30m, base + 30L * 60_000L))
        // Clock rollback within 60s stays active; rollback > 60s fails open.
        assertTrue(VitaBridgeBluetoothYieldManager.isStateActive(state30m, base - 60_000L))
        assertFalse(VitaBridgeBluetoothYieldManager.isStateActive(state30m, base - 60_001L))

        val state2h = YieldState("AA:BB:CC:DD:EE:02", base, base + YieldDuration.HOURS_2.durationMs)
        assertTrue(VitaBridgeBluetoothYieldManager.isStateActive(state2h, base + 119L * 60_000L))
        assertFalse(VitaBridgeBluetoothYieldManager.isStateActive(state2h, base + 120L * 60_000L))

        val indefinite = YieldState("AA:BB:CC:DD:EE:03", base, Long.MAX_VALUE)
        assertTrue(indefinite.isIndefinite)
        assertTrue(VitaBridgeBluetoothYieldManager.isStateActive(indefinite, base + 365L * 86_400_000L))
        assertTrue(VitaBridgeBluetoothYieldManager.isStateActive(indefinite, 0L))
        assertEquals(Long.MAX_VALUE, VitaBridgeBluetoothYieldManager.remainingMsForState(indefinite, base))

        // Countdown formatting: < 3600s -> mm:ss, >= 3600s -> H:mm:ss (ceil seconds)
        assertEquals("00:00", VitaBridgeBluetoothYieldManager.formatCountdown(0L))
        assertEquals("00:01", VitaBridgeBluetoothYieldManager.formatCountdown(1L))
        assertEquals("29:59", VitaBridgeBluetoothYieldManager.formatCountdown(29L * 60_000L + 59_000L))
        assertEquals("59:59", VitaBridgeBluetoothYieldManager.formatCountdown(3599_000L))
        assertEquals("1:00:00", VitaBridgeBluetoothYieldManager.formatCountdown(3599_001L))
        assertEquals("2:00:00", VitaBridgeBluetoothYieldManager.formatCountdown(2L * 3600_000L))
    }

    @Test
    fun persistenceRestoresAcrossCacheClearWithNormalizedMacAndSafeStringSetCopy() {
        val now = 1_750_000_000_000L
        val d1 = fakeDevice("  aa:bb:cc:00:00:01 ")
        val d2 = fakeDevice("aa:bb:cc:00:00:02")

        VitaBridgeBluetoothYieldManager.yieldDevice(app, d1, YieldDuration.MINUTES_30, now)
        VitaBridgeBluetoothYieldManager.yieldDevice(app, d2, YieldDuration.INDEFINITE, now)

        assertTrue(VitaBridgeBluetoothYieldManager.isYielded(app, "AA:BB:CC:00:00:01", now + 10_000L))
        assertTrue(VitaBridgeBluetoothYieldManager.isYielded(app, "aa:bb:cc:00:00:02", now + 10_000L))

        // Simulate process restart by dropping in-memory cache without clearing SharedPreferences.
        VitaBridgeBluetoothYieldManager.clearMemoryCacheForTest()

        val active = VitaBridgeBluetoothYieldManager.getActiveYieldedAddresses(app, now + 10_000L)
        assertEquals(setOf("AA:BB:CC:00:00:01", "AA:BB:CC:00:00:02"), active)
        val restored1 = VitaBridgeBluetoothYieldManager.getActiveState(app, "aa:bb:cc:00:00:01", now + 10_000L)
        assertNotNull(restored1)
        assertEquals(now + YieldDuration.MINUTES_30.durationMs, restored1!!.untilMs)
        val restored2 = VitaBridgeBluetoothYieldManager.getActiveState(app, "AA:BB:CC:00:00:02", now + 10_000L)
        assertNotNull(restored2)
        assertTrue(restored2!!.isIndefinite)
    }

    @Test
    fun isYieldedIsStrictlyReadOnlyAndProcessExpiredBroadcastsOnlyYieldStateChanged() {
        val now = 1_750_000_000_000L
        val shortDev = fakeDevice("11:22:33:44:55:66")
        val longDev = fakeDevice("11:22:33:44:55:77")

        VitaBridgeBluetoothYieldManager.yieldDevice(app, shortDev, YieldDuration.MINUTES_30, now)
        VitaBridgeBluetoothYieldManager.yieldDevice(app, longDev, YieldDuration.HOURS_2, now)
        Shadows.shadowOf(Looper.getMainLooper()).idle()

        val receivedActions = mutableListOf<String>()
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                intent.action?.let(receivedActions::add)
            }
        }
        val lbm = LocalBroadcastManager.getInstance(app)
        lbm.registerReceiver(
            receiver,
            IntentFilter().apply {
                addAction(VitaBridgeBluetoothYieldManager.ACTION_YIELD_STATE_CHANGED)
                addAction(GBDevice.ACTION_DEVICE_CHANGED)
            },
        )
        try {
            val after31Min = now + 31L * 60_000L
            // Pure read-only query returns false after expiry, WITHOUT mutating persisted prefs.
            assertFalse(VitaBridgeBluetoothYieldManager.isYielded(app, "11:22:33:44:55:66", after31Min))
            val prefs = app.getSharedPreferences("vitabridge_bt_yield", Context.MODE_PRIVATE)
            assertTrue(
                "isYielded() must not silently delete expired entries from SharedPreferences",
                prefs.getStringSet("yielded_addresses", emptySet())!!.contains("11:22:33:44:55:66"),
            )
            assertTrue(receivedActions.isEmpty())

            // Now processExpiredYields consumes the expired record and keeps the 2h one.
            VitaBridgeBluetoothYieldManager.processExpiredYields(app, after31Min, allowReconnect = false)
            Shadows.shadowOf(Looper.getMainLooper()).idle()

            assertFalse(prefs.getStringSet("yielded_addresses", emptySet())!!.contains("11:22:33:44:55:66"))
            assertTrue(prefs.getStringSet("yielded_addresses", emptySet())!!.contains("11:22:33:44:55:77"))
            assertEquals(listOf(VitaBridgeBluetoothYieldManager.ACTION_YIELD_STATE_CHANGED), receivedActions)
            assertFalse(receivedActions.contains(GBDevice.ACTION_DEVICE_CHANGED))

            // Verify AlarmManager still holds an alarm for the remaining 2h yield.
            val shadowAlarm = Shadows.shadowOf(app.getSystemService(Context.ALARM_SERVICE) as AlarmManager)
            assertNotNull("Remaining active timed yield must reschedule an AlarmManager wakeup", shadowAlarm.nextScheduledAlarm)
        } finally {
            lbm.unregisterReceiver(receiver)
        }
    }

    @Test
    fun noContextOverloadsReturnFalseSafelyWhenGbApplicationIsNotInitialized() {
        val device = fakeDevice("AA:11:22:33:44:55")
        VitaBridgeBluetoothYieldManager.yieldDevice(app, device, YieldDuration.MINUTES_30)
        // With Application::class (not GBApplication), GBApplication.appOrNull() is null.
        assertFalse(VitaBridgeBluetoothYieldManager.isYielded(device))
        assertFalse(VitaBridgeBluetoothYieldManager.isYielded("AA:11:22:33:44:55"))
        assertFalse(VitaBridgeBluetoothYieldManager.isYielded(null as GBDevice?))
        assertFalse(VitaBridgeBluetoothYieldManager.isYielded(null as String?))
    }

    @Test
    fun scaleUpdateDevicePolicySavesPolicyWithoutConnectingWhenYielded() {
        val scale = fakeDevice(
            address = "CC:DD:EE:00:00:01",
            name = "Smart Scale",
            kind = DeviceCoordinator.DeviceKind.SCALE,
            connected = false,
        )
        VitaBridgeBluetoothYieldManager.yieldDevice(app, scale, YieldDuration.MINUTES_30)

        val updatedPolicy = ScalePowerPolicy(
            mode = ScalePowerMode.MANUAL_WAKE,
            sleepAfterWeigh = true,
            sleepDelaySeconds = 30,
        )
        // Must save policy without calling GBApplication.deviceService(scale) (which would throw here).
        VitaBridgeScalePowerManager.updateDevicePolicy(app, scale, updatedPolicy)

        assertEquals(updatedPolicy, VitaBridgeScalePowerManager.loadPolicy(app, scale.address))
    }

    @Test
    fun notificationBuilderSingleYieldedDeviceRendersYieldCopyBeforeConnectedCheckWithClearYieldExtra() {
        // Even if device.isInitialized is momentarily still true right after yieldDevice() broadcasts,
        // buildSingle() must check isYielded() first so it never flashes "Connected".
        val band = fakeDevice(
            address = "AA:BB:CC:11:22:33",
            name = "Honor Band 10",
            kind = DeviceCoordinator.DeviceKind.FITNESS_BAND,
            connected = true,
        )
        VitaBridgeBluetoothYieldManager.yieldDevice(app, band, YieldDuration.MINUTES_30)

        val zhNotif = VitaBridgeNotificationBuilder.build(listOf(band), localizedContext(Locale.SIMPLIFIED_CHINESE))
        assertEquals(
            "Honor Band 10 · 已让出蓝牙",
            zhNotif.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
        )
        assertEquals(
            "已让出蓝牙给官方 App",
            zhNotif.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
        )
        val zhAction = zhNotif.actions?.firstOrNull()
        assertNotNull(zhAction)
        assertEquals("恢复接管", zhAction!!.title?.toString())
        val savedIntent = Shadows.shadowOf(zhAction.actionIntent).savedIntent
        assertEquals(DeviceService.ACTION_CONNECT, savedIntent.action)
        assertTrue(savedIntent.getBooleanExtra(DeviceService.EXTRA_CLEAR_YIELD, false))

        val enNotif = VitaBridgeNotificationBuilder.build(listOf(band), localizedContext(Locale.US))
        assertEquals(
            "Honor Band 10 · Bluetooth yielded",
            enNotif.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString(),
        )
        assertEquals(
            "Bluetooth yielded to vendor app",
            enNotif.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString(),
        )
        assertEquals("Resume", enNotif.actions?.firstOrNull()?.title?.toString())
    }

    @Test
    fun authKeyGuideIsolatesNfcWarningToWearablesAndExcludesScales() {
        val zhCtx = localizedContext(Locale.SIMPLIFIED_CHINESE)
        val enCtx = localizedContext(Locale.US)

        assertEquals(
            R.string.vb_auth_key_guide_warning_wearable,
            VitaBridgeAuthKeyGuideHelper.warningResFor(KeyFormatKind.HEX_32_WEARABLE),
        )
        assertEquals(
            R.string.vb_auth_key_guide_warning,
            VitaBridgeAuthKeyGuideHelper.warningResFor(KeyFormatKind.HEX_32_SCALE),
        )
        assertNull(VitaBridgeAuthKeyGuideHelper.warningResFor(KeyFormatKind.HEX_64_SCOOTER))

        val root = LinearLayout(zhCtx)
        val warningView = TextView(zhCtx).apply { id = R.id.vb_auth_key_guide_warning }
        root.addView(warningView)

        VitaBridgeAuthKeyGuideHelper.bindGuideViews(
            root,
            AuthKeyGuidance(KeyFormatKind.HEX_32_WEARABLE, VitaBridgeAuthKeyGuideHelper.PAIRING_KEY_DOC_URL_ZH, true),
        ) {}
        assertEquals(View.VISIBLE, warningView.visibility)
        val wearableWarnZh = warningView.text.toString()
        assertTrue(wearableWarnZh.contains("NFC"))
        assertTrue(wearableWarnZh.contains("临时让出蓝牙"))

        VitaBridgeAuthKeyGuideHelper.bindGuideViews(
            root,
            AuthKeyGuidance(KeyFormatKind.HEX_32_SCALE, VitaBridgeAuthKeyGuideHelper.PAIRING_KEY_DOC_URL_ZH, true),
        ) {}
        assertEquals(View.VISIBLE, warningView.visibility)
        val scaleWarnZh = warningView.text.toString()
        assertFalse("Scale warning must not mention NFC", scaleWarnZh.contains("NFC"))

        val wearableWarnEn = enCtx.getString(R.string.vb_auth_key_guide_warning_wearable)
        val scaleWarnEn = enCtx.getString(R.string.vb_auth_key_guide_warning)
        assertTrue(wearableWarnEn.contains("NFC"))
        assertTrue(wearableWarnEn.contains("yield Bluetooth", ignoreCase = true))
        assertFalse(scaleWarnEn.contains("NFC"))
    }

    @Test
    fun faqNumberSevenMatchesNfcAndCoexistenceQueriesInBothChineseAndEnglish() {
        data class RealFaq(override val question: String, override val answer: String) : FaqSearchItem

        val zhCtx = localizedContext(Locale.SIMPLIFIED_CHINESE)
        val zhFaq = RealFaq(
            question = zhCtx.getString(R.string.vb_faq_nfc_coexistence_q),
            answer = zhCtx.getString(R.string.vb_faq_nfc_coexistence_a),
        )
        assertTrue(zhFaq.question.startsWith("7."))
        for (keyword in listOf("NFC", "门禁卡", "公交卡", "交通卡", "官方 App", "临时让出蓝牙")) {
            assertEquals(
                "ZH FAQ #7 must match keyword: $keyword",
                listOf(zhFaq),
                filterFaqs(listOf(zhFaq), keyword),
            )
        }

        val enCtx = localizedContext(Locale.US)
        val enFaq = RealFaq(
            question = enCtx.getString(R.string.vb_faq_nfc_coexistence_q),
            answer = enCtx.getString(R.string.vb_faq_nfc_coexistence_a),
        )
        assertTrue(enFaq.question.startsWith("7."))
        for (keyword in listOf("NFC", "transit", "access card", "coexistence", "vendor app", "yield Bluetooth")) {
            assertEquals(
                "EN FAQ #7 must match keyword: $keyword",
                listOf(enFaq),
                filterFaqs(listOf(enFaq), keyword),
            )
        }
    }
}
