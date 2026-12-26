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

import android.app.Application
import android.app.Notification
import android.content.Context
import android.content.res.Configuration
import androidx.core.app.NotificationCompat
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class, qualifiers = "mdpi")
class VitaBridgeNotificationBuilderTest {

    private val fixedDay: LocalDate = LocalDate.of(2026, 12, 5)
    private var fakeNowMs: Long = 1_000_000L

    @Before
    fun setUp() {
        VitaBridgeNotificationBuilder.resetForTest()
        fakeNowMs = 1_000_000L
        VitaBridgeNotificationBuilder.clockMs = { fakeNowMs }
        VitaBridgeNotificationBuilder.todayProvider = { fixedDay }
    }

    @After
    fun tearDown() {
        VitaBridgeNotificationBuilder.resetForTest()
    }

    private fun localizedContext(locale: Locale): Context {
        val base = RuntimeEnvironment.getApplication()
        val config = Configuration(base.resources.configuration).apply {
            setLocale(locale)
        }
        return base.createConfigurationContext(config)
    }

    private fun fakeDevice(
        name: String,
        kind: DeviceCoordinator.DeviceKind = DeviceCoordinator.DeviceKind.FITNESS_BAND,
        connected: Boolean = true,
        battery: Int = 86,
        supportsSteps: Boolean = true,
        supportsDataFetching: Boolean = true,
    ): GBDevice {
        val device = mock(GBDevice::class.java)
        val coordinator = mock(DeviceCoordinator::class.java)
        `when`(device.aliasOrName).thenReturn(name)
        `when`(device.isInitialized).thenReturn(connected)
        `when`(device.isBusy).thenReturn(false)
        `when`(device.isConnecting).thenReturn(false)
        `when`(device.isInitializing).thenReturn(false)
        `when`(device.state).thenReturn(
            if (connected) GBDevice.State.INITIALIZED else GBDevice.State.NOT_CONNECTED
        )
        `when`(device.getBatteryLevel(0)).thenReturn(battery)
        `when`(device.deviceCoordinator).thenReturn(coordinator)
        `when`(coordinator.getDeviceKind(device)).thenReturn(kind)
        `when`(coordinator.supportsStepCounter(device)).thenReturn(supportsSteps)
        `when`(coordinator.supportsDataFetching(device)).thenReturn(supportsDataFetching)
        return device
    }

    @Test
    fun singleConnectedDeviceRendersCachedStepsAndBatteryInEnAndZhWithoutMainThreadDbIo() {
        val band = fakeDevice("Honor Band 10", battery = 86, supportsSteps = true)
        var backgroundRefreshCalls = 0
        VitaBridgeNotificationBuilder.snapshotStepsPeek = { _, _ -> 8432 }
        VitaBridgeNotificationBuilder.backgroundRefreshLauncher = { _, _, _ ->
            backgroundRefreshCalls++
        }

        val enNotif = VitaBridgeNotificationBuilder.build(listOf(band), localizedContext(Locale.US))
        assertEquals(
            "Honor Band 10 · Connected",
            enNotif.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        )
        assertEquals(
            "Battery 86% · 8,432 steps today",
            enNotif.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        )
        assertEquals("Sync now", enNotif.actions?.firstOrNull()?.title?.toString())
        assertEquals(0, backgroundRefreshCalls)

        val zhNotif = VitaBridgeNotificationBuilder.build(
            listOf(band),
            localizedContext(Locale.SIMPLIFIED_CHINESE)
        )
        assertEquals(
            "Honor Band 10 · 已连接",
            zhNotif.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        )
        assertEquals(
            "电量 86% · 今日 8,432 步",
            zhNotif.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        )
        assertEquals("立即同步", zhNotif.actions?.firstOrNull()?.title?.toString())
        assertEquals(0, backgroundRefreshCalls)

        // Even if TodaySnapshotLoader cache is later evicted, internal fallback cache serves
        // the synced value within TTL without dispatching any background DB refresh.
        VitaBridgeNotificationBuilder.snapshotStepsPeek = { _, _ -> null }
        fakeNowMs += 10_000L
        val fallbackNotif = VitaBridgeNotificationBuilder.build(listOf(band), localizedContext(Locale.US))
        assertEquals(
            "Battery 86% · 8,432 steps today",
            fallbackNotif.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        )
        assertEquals(0, backgroundRefreshCalls)
    }

    @Test
    fun transientScaleDeviceIsFilteredOutOfPersistentNotification() {
        val scale = fakeDevice(
            name = "Smart Scale",
            kind = DeviceCoordinator.DeviceKind.SCALE,
            connected = true,
            battery = 92,
            supportsSteps = false,
            supportsDataFetching = false,
        )
        val band = fakeDevice(
            name = "Honor Band 10",
            kind = DeviceCoordinator.DeviceKind.FITNESS_BAND,
            connected = true,
            battery = 78,
            supportsSteps = true,
            supportsDataFetching = true,
        )

        var backgroundRefreshCalls = 0
        VitaBridgeNotificationBuilder.snapshotStepsPeek = { _, _ -> 3210 }
        VitaBridgeNotificationBuilder.backgroundRefreshLauncher = { _, _, _ ->
            backgroundRefreshCalls++
        }

        // Only a scale awake -> idle standby notification, never mentions the scale.
        val scaleOnlyEn = VitaBridgeNotificationBuilder.build(listOf(scale), localizedContext(Locale.US))
        assertEquals(
            "VitaBridge standby",
            scaleOnlyEn.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        )
        assertEquals(
            "No wearables connected",
            scaleOnlyEn.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        )

        val scaleOnlyZh = VitaBridgeNotificationBuilder.build(
            listOf(scale),
            localizedContext(Locale.SIMPLIFIED_CHINESE)
        )
        assertEquals(
            "VitaBridge 待机中",
            scaleOnlyZh.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()
        )
        assertEquals(
            "暂无已连接的穿戴设备",
            scaleOnlyZh.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        )

        // Band + transient scale -> single-device layout for the band only, never multi-device.
        val combinedNotif = VitaBridgeNotificationBuilder.build(
            listOf(band, scale),
            localizedContext(Locale.US)
        )
        val title = combinedNotif.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = combinedNotif.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        assertEquals("Honor Band 10 · Connected", title)
        assertEquals("Battery 78% · 3,210 steps today", text)
        assertFalse("Scale name must not leak into title", title.contains("Smart Scale"))
        assertFalse("Scale name must not leak into text", text.contains("Smart Scale"))
        assertEquals(0, backgroundRefreshCalls)
    }

    @Test
    fun cacheHitWithinTtlDoesNotReDispatchBackgroundRefreshOnReentry() {
        val band = fakeDevice("Honor Band 10", battery = 80, supportsSteps = true)
        val enCtx = localizedContext(Locale.US)
        var refreshDispatches = 0
        var lastRefreshCtx: Context? = null
        var lastPreviousSteps = -1

        VitaBridgeNotificationBuilder.snapshotStepsPeek = { _, _ -> null }
        VitaBridgeNotificationBuilder.backgroundRefreshLauncher = { appCtx, _, prevSteps ->
            refreshDispatches++
            lastRefreshCtx = appCtx
            lastPreviousSteps = prevSteps
        }

        // 1) Cold cache miss: returns synchronously with 0 steps and schedules one background refresh.
        val coldNotif = VitaBridgeNotificationBuilder.build(listOf(band), enCtx)
        assertEquals(
            "Battery 80%",
            coldNotif.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        )
        assertEquals(1, refreshDispatches)
        assertEquals(0, lastPreviousSteps)
        assertNotNull(lastRefreshCtx)
        assertTrue(
            "Background refresh context must preserve locale",
            lastRefreshCtx!!.resources.configuration.locales[0].language == Locale.US.language
        )

        // 2) Concurrent re-entry while first refresh is still in-flight must not schedule a duplicate.
        VitaBridgeNotificationBuilder.build(listOf(band), enCtx)
        assertEquals(1, refreshDispatches)

        // 3) Simulate background IO completion updating cache and re-entering build() via updateNotification.
        VitaBridgeNotificationBuilder.completeRefreshForTest(fixedDay, 5120, fakeNowMs)

        fakeNowMs += 500L
        val refreshedNotif = VitaBridgeNotificationBuilder.build(listOf(band), enCtx)
        assertEquals(
            "Battery 80% · 5,120 steps today",
            refreshedNotif.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        )
        assertEquals(1, refreshDispatches)

        // Still inside 60s TTL (59,999 ms elapsed) -> still zero additional refreshes.
        fakeNowMs = 1_000_000L + VitaBridgeNotificationBuilder.STEP_CACHE_TTL_MS - 1L
        val stillFreshNotif = VitaBridgeNotificationBuilder.build(listOf(band), enCtx)
        assertEquals(
            "Battery 80% · 5,120 steps today",
            stillFreshNotif.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        )
        assertEquals(1, refreshDispatches)

        // 4) Once 60s TTL expires, build() returns last known steps immediately and schedules one refresh.
        fakeNowMs = 1_000_000L + VitaBridgeNotificationBuilder.STEP_CACHE_TTL_MS
        val staleNotif = VitaBridgeNotificationBuilder.build(listOf(band), enCtx)
        assertEquals(
            "Battery 80% · 5,120 steps today",
            staleNotif.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        )
        assertEquals(2, refreshDispatches)
        assertEquals(5120, lastPreviousSteps)
    }

    @Test
    fun deviceWithoutStepCounterSkipsCacheAndBackgroundRefresh() {
        val device = fakeDevice("HR Strap", battery = 72, supportsSteps = false)
        var peekCalls = 0
        var refreshCalls = 0
        VitaBridgeNotificationBuilder.snapshotStepsPeek = { _, _ ->
            peekCalls++
            9999
        }
        VitaBridgeNotificationBuilder.backgroundRefreshLauncher = { _, _, _ ->
            refreshCalls++
        }

        val notif = VitaBridgeNotificationBuilder.build(listOf(device), localizedContext(Locale.US))
        assertEquals(
            "Battery 72%",
            notif.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()
        )
        assertEquals(0, peekCalls)
        assertEquals(0, refreshCalls)
    }

    @Test
    @Config(sdk = [26])
    fun ongoingNotificationIsSilentAndOnlyAlertOnce() {
        val band = fakeDevice("Honor Band 10", battery = 85, supportsSteps = true)
        VitaBridgeNotificationBuilder.snapshotStepsPeek = { _, _ -> 1200 }
        VitaBridgeNotificationBuilder.backgroundRefreshLauncher = { _, _, _ -> }

        val notif = VitaBridgeNotificationBuilder.build(listOf(band), localizedContext(Locale.US))

        assertTrue((notif.flags and Notification.FLAG_ONGOING_EVENT) != 0)
        assertTrue((notif.flags and Notification.FLAG_ONLY_ALERT_ONCE) != 0)
        assertEquals("silent", notif.group)
        assertEquals(
            NotificationCompat.GROUP_ALERT_SUMMARY,
            NotificationCompat.getGroupAlertBehavior(notif)
        )
        assertEquals(null, notif.sound)
        assertEquals(null, notif.vibrate)
        assertEquals(0, notif.defaults and (Notification.DEFAULT_SOUND or Notification.DEFAULT_VIBRATE))
    }
}
