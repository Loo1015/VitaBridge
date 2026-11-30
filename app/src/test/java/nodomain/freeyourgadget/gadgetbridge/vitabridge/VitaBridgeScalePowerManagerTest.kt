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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime

class VitaBridgeScalePowerManagerTest {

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
