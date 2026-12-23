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

import nodomain.freeyourgadget.gadgetbridge.util.SleepRangeUtils.SleepRangeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class VitaBridgeSleepDayAttributionTest {
    private val zone = ZoneId.of("Asia/Shanghai")
    private val day = LocalDate.of(2026, 12, 18)
    private val nextDay = day.plusDays(1)

    private fun ms(date: LocalDate, hour: Int, minute: Int): Long =
        date.atTime(LocalTime.of(hour, minute)).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun eveningNapCrossing1800StaysOnSameDayWhetherFlaggedOrNot() {
        val start = ms(day, 17, 45)
        val end = ms(day, 18, 15)
        val sec = (end - start) / 1000L

        assertEquals(day, VitaBridgeSleepDayAttribution.attributedDate(start, end, sec, true, SleepRangeMode.EVENING, zone))
        assertEquals(day, VitaBridgeSleepDayAttribution.attributedDate(start, end, sec, false, SleepRangeMode.EVENING, zone))
        assertTrue(VitaBridgeSleepDayAttribution.isEveningNapForLocalDay(start, end, sec, false, zone))
    }

    @Test
    fun eveningNapAfter1800StaysOnSameDay() {
        val start = ms(day, 18, 10)
        val end = ms(day, 18, 50)
        val sec = (end - start) / 1000L

        assertEquals(day, VitaBridgeSleepDayAttribution.attributedDate(start, end, sec, false, SleepRangeMode.EVENING, zone))
        assertEquals(day, VitaBridgeSleepDayAttribution.attributedDate(start, end, sec, true, SleepRangeMode.EVENING, zone))
    }

    @Test
    fun explicitNapAt2115StaysOnSameDay() {
        val start = ms(day, 21, 15)
        val end = ms(day, 21, 45)
        val sec = (end - start) / 1000L

        assertEquals(day, VitaBridgeSleepDayAttribution.attributedDate(start, end, sec, true, SleepRangeMode.EVENING, zone))
        assertTrue(VitaBridgeSleepDayAttribution.isEveningNapForLocalDay(start, end, sec, true, zone))
    }

    @Test
    fun unflaggedLateEveningSleepRollsToNextDay() {
        val start = ms(day, 22, 30)
        val end = ms(day, 23, 45)
        val sec = (end - start) / 1000L

        assertFalse(VitaBridgeSleepDayAttribution.isEveningNapForLocalDay(start, end, sec, false, zone))
        assertEquals(nextDay, VitaBridgeSleepDayAttribution.attributedDate(start, end, sec, false, SleepRangeMode.EVENING, zone))
    }

    @Test
    fun overnightAndEarlyMainSleepRollToNextDay() {
        val earlyStart = ms(day, 19, 0)
        val earlyEnd = ms(nextDay, 3, 0)
        val normalStart = ms(day, 23, 30)
        val normalEnd = ms(nextDay, 7, 15)

        assertEquals(nextDay, VitaBridgeSleepDayAttribution.attributedDate(earlyStart, earlyEnd, 8L * 3600L, false, SleepRangeMode.EVENING, zone))
        assertEquals(nextDay, VitaBridgeSleepDayAttribution.attributedDate(normalStart, normalEnd, 7L * 3600L + 45 * 60, false, SleepRangeMode.EVENING, zone))
    }

    @Test
    fun afternoonNapAndNonEveningModesMatchExistingBehavior() {
        val start = ms(day, 13, 0)
        val end = ms(day, 13, 40)
        val sec = (end - start) / 1000L

        assertEquals(day, VitaBridgeSleepDayAttribution.attributedDate(start, end, sec, false, SleepRangeMode.EVENING, zone))
        assertEquals(nextDay, VitaBridgeSleepDayAttribution.attributedDate(start, end, sec, false, SleepRangeMode.NOON, zone))
        assertEquals(day, VitaBridgeSleepDayAttribution.attributedDate(start, end, sec, false, SleepRangeMode.ROLLING_24H, zone))
    }

    @Test
    fun queryWindowWidensEveningUpperBoundToMidnight() {
        val evening = VitaBridgeSleepDayAttribution.queryWindowForDay(day, SleepRangeMode.EVENING, zone)
        assertEquals((ms(nextDay, 0, 0) / 1000L).toInt(), evening[1])

        val localZone = ZoneId.systemDefault()
        val noon = VitaBridgeSleepDayAttribution.queryWindowForDay(day, SleepRangeMode.NOON, localZone)
        val expectedNoon = day.atTime(12, 0).atZone(localZone).toEpochSecond().toInt()
        assertEquals(expectedNoon, noon[1])
    }
}
