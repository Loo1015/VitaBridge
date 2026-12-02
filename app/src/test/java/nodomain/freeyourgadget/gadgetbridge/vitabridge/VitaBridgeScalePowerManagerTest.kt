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

import android.app.Application
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class)
class VitaBridgeScalePowerManagerTest {

    @Test
    fun policiesAreIsolatedByNormalizedMacAddress() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("scale-power", Context.MODE_PRIVATE)
        val first = "AA:BB:CC:00:00:01"
        val second = "AA:BB:CC:00:00:02"
        val firstPolicy = ScalePowerPolicy(ScalePowerMode.MANUAL_WAKE, sleepDelaySeconds = 60)
        val secondPolicy = ScalePowerPolicy(
            ScalePowerMode.SCHEDULED_WINDOWS,
            sleepAfterWeigh = false,
            morningEnabled = false,
            morningStartMinute = 450,
            morningEndMinute = 480,
            eveningEnabled = false,
            eveningStartMinute = 1140,
            eveningEndMinute = 1170,
        )

        VitaBridgeScalePowerManager.savePolicy(prefs, "  aa:bb:cc:00:00:01 ", firstPolicy)
        assertEquals(ScalePowerPolicy(), VitaBridgeScalePowerManager.loadPolicy(prefs, second))
        VitaBridgeScalePowerManager.savePolicy(prefs, second, secondPolicy)
        assertEquals(firstPolicy, VitaBridgeScalePowerManager.loadPolicy(prefs, first))
        assertEquals(secondPolicy, VitaBridgeScalePowerManager.loadPolicy(prefs, second))
        assertEquals(ScalePowerPolicy(), VitaBridgeScalePowerManager.loadPolicy(prefs))
    }

    @Test
    fun unconfiguredScalesInheritLegacyGlobalPolicy() {
        val prefs = RuntimeEnvironment.getApplication().getSharedPreferences("scale-power", Context.MODE_PRIVATE)
        val legacy = ScalePowerPolicy(ScalePowerMode.MANUAL_WAKE, sleepDelaySeconds = 30, eveningEnabled = false)
        val first = "AA:BB:CC:00:00:01"
        val second = "AA:BB:CC:00:00:02"
        VitaBridgeScalePowerManager.savePolicy(prefs, legacy)

        assertEquals(legacy, VitaBridgeScalePowerManager.loadPolicy(prefs, first))
        assertEquals(legacy, VitaBridgeScalePowerManager.loadPolicy(prefs, " "))
        VitaBridgeScalePowerManager.savePolicy(prefs, first, ScalePowerPolicy())
        assertEquals(ScalePowerPolicy(), VitaBridgeScalePowerManager.loadPolicy(prefs, first))
        assertEquals(legacy, VitaBridgeScalePowerManager.loadPolicy(prefs, second))
        assertEquals(legacy, VitaBridgeScalePowerManager.loadPolicy(prefs))
    }

    @Test
    fun manualWakeActionAppearsWhenDormantOrCountingDown() {
        val now = 1000L
        val inWindow = LocalTime.of(8, 0)
        val outsideWindow = LocalTime.of(12, 0)
        val always = ScalePowerPolicy(ScalePowerMode.ALWAYS_LISTEN)
        val manual = ScalePowerPolicy(ScalePowerMode.MANUAL_WAKE)
        val scheduled = ScalePowerPolicy(ScalePowerMode.SCHEDULED_WINDOWS)

        assertFalse(VitaBridgeScalePowerManager.needsManualWakeAction(always, now, inWindow, 0L))
        assertTrue(VitaBridgeScalePowerManager.needsManualWakeAction(always, now, inWindow, now + 1))
        assertFalse(VitaBridgeScalePowerManager.needsManualWakeAction(always, now, inWindow, now))
        assertTrue(VitaBridgeScalePowerManager.needsManualWakeAction(manual, now, inWindow, 0L))
        assertFalse(VitaBridgeScalePowerManager.needsManualWakeAction(scheduled, now, inWindow, 0L))
        assertTrue(VitaBridgeScalePowerManager.needsManualWakeAction(scheduled, now, outsideWindow, 0L))
        assertTrue(VitaBridgeScalePowerManager.needsManualWakeAction(scheduled, now, inWindow, now + 1))
    }

    @Test
    fun manualWake_blocksBackgroundExceptDuringTemporaryWakeWindow() {
        val policy = ScalePowerPolicy(mode = ScalePowerMode.MANUAL_WAKE)
        val now = 1_700_000_000_000L

        assertFalse(
            VitaBridgeScalePowerManager.shouldAllowReconnectAt(
                policy = policy,
                nowMillis = now,
                localTime = LocalTime.of(8, 0),
                wakeUntilMillis = 0L
            )
        )
        assertTrue(
            VitaBridgeScalePowerManager.shouldAllowReconnectAt(
                policy = policy,
                nowMillis = now,
                localTime = LocalTime.of(8, 0),
                wakeUntilMillis = now + 60_000L
            )
        )
        assertFalse(
            VitaBridgeScalePowerManager.shouldAllowReconnectAt(
                policy = policy,
                nowMillis = now,
                localTime = LocalTime.of(8, 0),
                wakeUntilMillis = now - 1L
            )
        )
    }

    @Test
    fun scheduledWindows_allowsOnlyConfiguredMorningAndEveningRanges() {
        val policy = ScalePowerPolicy(
            mode = ScalePowerMode.SCHEDULED_WINDOWS,
            morningEnabled = true,
            morningStartMinute = 6 * 60 + 30,
            morningEndMinute = 9 * 60 + 30,
            eveningEnabled = true,
            eveningStartMinute = 20 * 60,
            eveningEndMinute = 22 * 60 + 30
        )

        assertTrue(VitaBridgeScalePowerManager.shouldAllowReconnectAt(policy, 1000L, LocalTime.of(7, 15), 0L))
        assertFalse(VitaBridgeScalePowerManager.shouldAllowReconnectAt(policy, 1000L, LocalTime.of(14, 0), 0L))
        assertTrue(VitaBridgeScalePowerManager.shouldAllowReconnectAt(policy, 1000L, LocalTime.of(21, 0), 0L))
        assertFalse(VitaBridgeScalePowerManager.shouldAllowReconnectAt(policy, 1000L, LocalTime.of(23, 0), 0L))
    }

    @Test
    fun overnightWindow_handlesMidnightWrap() {
        assertTrue(VitaBridgeScalePowerManager.isMinuteInWindow(23 * 60 + 30, 22 * 60, 6 * 60))
        assertTrue(VitaBridgeScalePowerManager.isMinuteInWindow(2 * 60, 22 * 60, 6 * 60))
        assertFalse(VitaBridgeScalePowerManager.isMinuteInWindow(12 * 60, 22 * 60, 6 * 60))
    }

    @Test
    fun alwaysListen_allowsAllDay() {
        val policy = ScalePowerPolicy(mode = ScalePowerMode.ALWAYS_LISTEN)
        assertTrue(VitaBridgeScalePowerManager.shouldAllowReconnectAt(policy, 1000L, LocalTime.of(3, 0), 0L))
    }

    @Test
    fun statusSummary_formatsReadableLabels() {
        assertEquals(
            "临时唤醒中 · 请上秤",
            VitaBridgeScalePowerManager.formatShortStatus(ScalePowerPolicy(), isTempAwake = true)
        )
        assertEquals(
            "定时监听 · 06:30–09:30 / 20:00–22:30",
            VitaBridgeScalePowerManager.formatShortStatus(
                ScalePowerPolicy(mode = ScalePowerMode.SCHEDULED_WINDOWS),
                isTempAwake = false
            )
        )
    }

    @Test
    fun defaultMode_isAlwaysListen() {
        assertEquals(ScalePowerMode.ALWAYS_LISTEN, ScalePowerMode.fromPref(null))
        assertEquals(ScalePowerMode.ALWAYS_LISTEN, ScalePowerMode.fromPref("unknown_value"))
        assertEquals(ScalePowerMode.ALWAYS_LISTEN, ScalePowerPolicy().mode)
    }

    @Test
    fun shortStatusLabels_matchSpec() {
        assertEquals(
            "上秤自动唤醒",
            VitaBridgeScalePowerManager.formatShortStatus(
                ScalePowerPolicy(mode = ScalePowerMode.ALWAYS_LISTEN),
                isTempAwake = false
            )
        )
        assertEquals(
            "休眠省电 · 手动唤醒",
            VitaBridgeScalePowerManager.formatShortStatus(
                ScalePowerPolicy(mode = ScalePowerMode.MANUAL_WAKE),
                isTempAwake = false
            )
        )
    }
}
