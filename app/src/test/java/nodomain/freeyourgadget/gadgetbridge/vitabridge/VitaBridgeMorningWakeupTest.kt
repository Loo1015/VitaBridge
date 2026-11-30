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

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit coverage for the pure deterministic 3-gate morning-wakeup anti-false-trigger helper.
 */
class VitaBridgeMorningWakeupTest {
    private val h6 = 6 * 60 * 60 * 1000L
    private val m15 = 15 * 60 * 1000L
    private val m5 = 5 * 60 * 1000L

    private fun trigger(
        last: String = "",
        today: String = "2026-11-30",
        nowMin: Int = 7 * 60,          // 07:00, inside default 06:00-11:30
        startMin: Int = 6 * 60,        // 06:00
        endMin: Int = 11 * 60 + 30,    // 11:30
        sleepMs: Long = h6,
        awakeMs: Long = 20 * 60 * 1000L,
        steps: Int = 0
    ) = VitaBridgeEventWorker.shouldTriggerMorningWakeup(
        lastTriggeredDate = last,
        todayDate = today,
        nowMinuteOfDay = nowMin,
        windowStartMinute = startMin,
        windowEndMinute = endMin,
        sleepDurationMillis = sleepMs,
        awakeSinceSleepEndMillis = awakeMs,
        postWakeSteps = steps
    )

    @Test
    fun insideWindow_sixHourSleep_twentyMinutesAwake_triggers() {
        assertTrue(trigger(awakeMs = m15 + m5, steps = 0))
    }

    @Test
    fun insideWindow_sixHourSleep_fiveMinutesAwake_sixtySteps_confirmsActiveWake() {
        assertTrue(trigger(awakeMs = m5, steps = 60))
    }

    @Test
    fun insideWindow_sixHourSleep_fiveMinutesAwake_tenSteps_notConfirmed() {
        assertFalse(trigger(awakeMs = m5, steps = 10))
    }

    @Test
    fun midnightBriefWake_at0330_outsideDefaultWindow_blocked() {
        // 03:30 = 210 min, before the 06:00 window start.
        assertFalse(trigger(nowMin = 3 * 60 + 30, awakeMs = m15, steps = 100))
    }

    @Test
    fun shortNinetyMinuteNap_insideWindow_blocked() {
        assertFalse(trigger(sleepMs = 90 * 60 * 1000L, awakeMs = m15, steps = 100))
    }

    @Test
    fun alreadyTriggeredToday_blocked() {
        assertFalse(trigger(last = "2026-11-30", awakeMs = m15, steps = 100))
    }

    @Test
    fun customWindow_0530_0900_boundariesAreAccurate() {
        val start = 5 * 60 + 30   // 05:30
        val end = 9 * 60          // 09:00
        // Left boundary inclusive.
        assertTrue(trigger(nowMin = start, startMin = start, endMin = end, awakeMs = m15))
        // One minute before start is blocked.
        assertFalse(trigger(nowMin = start - 1, startMin = start, endMin = end, awakeMs = m15))
        // Right boundary exclusive.
        assertFalse(trigger(nowMin = end, startMin = start, endMin = end, awakeMs = m15))
        // Last minute inside is allowed.
        assertTrue(trigger(nowMin = end - 1, startMin = start, endMin = end, awakeMs = m15))
    }

    @Test
    fun futureSleepEnd_moreThanZeroAwakeStillBlocked() {
        assertFalse(trigger(awakeMs = -1L, steps = 100))
    }
}
