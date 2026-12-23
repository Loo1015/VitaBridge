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

import nodomain.freeyourgadget.gadgetbridge.model.SleepSession
import nodomain.freeyourgadget.gadgetbridge.util.SleepRangeUtils
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * Single source of truth for assigning sleep sessions and scattered evening naps to a local
 * calendar day without pulling short same-day evening naps into the next day's overnight sleep.
 */
object VitaBridgeSleepDayAttribution {
    const val MAX_UNFLAGGED_EVENING_NAP_DURATION_SEC: Long = 3L * 3600L
    const val EVENING_NAP_CUTOFF_HOUR: Int = 18
    const val EVENING_NAP_LATEST_END_HOUR: Int = 21

    private val EVENING_CUTOFF: LocalTime = LocalTime.of(EVENING_NAP_CUTOFF_HOUR, 0)
    private val EVENING_LATEST_END: LocalTime = LocalTime.of(EVENING_NAP_LATEST_END_HOUR, 0)

    fun isEveningNapForLocalDay(
        startMs: Long,
        endMs: Long,
        totalSleepSec: Long,
        isNap: Boolean,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean {
        if (endMs <= startMs) return false
        val startZdt = Instant.ofEpochMilli(startMs).atZone(zone)
        val endZdt = Instant.ofEpochMilli(endMs).atZone(zone)
        if (startZdt.toLocalDate() != endZdt.toLocalDate()) return false
        val endTime = endZdt.toLocalTime()
        if (endTime < EVENING_CUTOFF) return false
        return isNap || (totalSleepSec in 1 until MAX_UNFLAGGED_EVENING_NAP_DURATION_SEC && endTime < EVENING_LATEST_END)
    }

    fun isEveningNapForLocalDay(
        session: SleepSession,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean = isEveningNapForLocalDay(
        startMs = session.startTime,
        endMs = session.endTime,
        totalSleepSec = session.totalSleepDuration,
        isNap = session.isNap,
        zone = zone,
    )

    fun attributedDate(
        startMs: Long,
        endMs: Long,
        totalSleepSec: Long,
        isNap: Boolean,
        mode: SleepRangeUtils.SleepRangeMode = SleepRangeUtils.getMode(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): LocalDate {
        val endZdt = Instant.ofEpochMilli(endMs).atZone(zone)
        val endDate = endZdt.toLocalDate()
        val endTime = endZdt.toLocalTime()
        return when (mode) {
            SleepRangeUtils.SleepRangeMode.ROLLING_24H -> endDate
            SleepRangeUtils.SleepRangeMode.NOON -> {
                if (endTime >= LocalTime.NOON) endDate.plusDays(1) else endDate
            }
            SleepRangeUtils.SleepRangeMode.EVENING -> {
                when {
                    endTime < EVENING_CUTOFF -> endDate
                    isEveningNapForLocalDay(startMs, endMs, totalSleepSec, isNap, zone) -> endDate
                    else -> endDate.plusDays(1)
                }
            }
        }
    }

    fun attributedDate(
        session: SleepSession,
        mode: SleepRangeUtils.SleepRangeMode = SleepRangeUtils.getMode(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): LocalDate = attributedDate(
        startMs = session.startTime,
        endMs = session.endTime,
        totalSleepSec = session.totalSleepDuration,
        isNap = session.isNap,
        mode = mode,
        zone = zone,
    )

    /**
     * Returns the query window `[fromSec, toSec]` for fetching sessions belonging to [day].
     * In [SleepRangeUtils.SleepRangeMode.EVENING], the upper bound is widened to local 24:00
     * so evening naps ending between 18:00 and 24:00 are included before [attributedDate] filtering.
     */
    fun queryWindowForDay(
        day: LocalDate,
        mode: SleepRangeUtils.SleepRangeMode = SleepRangeUtils.getMode(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): IntArray {
        if (mode == SleepRangeUtils.SleepRangeMode.EVENING) {
            val fromSec = day.minusDays(1).atTime(EVENING_CUTOFF).atZone(zone).toEpochSecond().toInt()
            val toSec = day.plusDays(1).atStartOfDay(zone).toEpochSecond().toInt()
            return intArrayOf(fromSec, toSec)
        }
        val dayEndSec = day.plusDays(1).atStartOfDay(zone).toEpochSecond() - 1L
        return SleepRangeUtils.getSleepRange(dayEndSec.toInt(), mode)
    }
}
