package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Pure JVM tests for the calendar Health Connect workout-count merge. Verifies that workout dots
 * are neither double-counted against local summaries nor duplicated between HC pages, and that
 * day bucketing follows the supplied zone regardless of input order.
 */
class VitaBridgeCalendarHcMergeTest {
    private val zone: ZoneId = ZoneId.of("UTC")
    private val day1: LocalDate = LocalDate.of(2026, 12, 1)
    private val day2: LocalDate = LocalDate.of(2026, 12, 2)

    private fun ms(day: LocalDate, hour: Int, minute: Int = 0): Long =
        day.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun duplicateOfLocalWorkoutWithinWindowIsIgnored() {
        val localStart = ms(day1, 8)
        val result = VitaBridgeCalendarHcMerge.merge(
            localCounts = mapOf(day1 to 1),
            localStarts = listOf(localStart),
            healthConnectStarts = listOf(localStart + 10 * 60_000L),
            zone = zone,
        )
        assertEquals(1, result[day1])
    }

    @Test
    fun duplicateOutsideWindowIsCounted() {
        val localStart = ms(day1, 8)
        val result = VitaBridgeCalendarHcMerge.merge(
            localCounts = mapOf(day1 to 1),
            localStarts = listOf(localStart),
            healthConnectStarts = listOf(localStart + 16 * 60_000L),
            zone = zone,
        )
        assertEquals(2, result[day1])
    }

    @Test
    fun duplicateBetweenHealthConnectSessionsIsCountedOnce() {
        val first = ms(day1, 9)
        val result = VitaBridgeCalendarHcMerge.merge(
            localCounts = emptyMap(),
            localStarts = emptyList(),
            healthConnectStarts = listOf(first, first + 5 * 60_000L),
            zone = zone,
        )
        assertEquals(1, result[day1])
    }

    @Test
    fun distinctSessionsSameDayAreAllCounted() {
        val result = VitaBridgeCalendarHcMerge.merge(
            localCounts = emptyMap(),
            localStarts = emptyList(),
            healthConnectStarts = listOf(ms(day1, 7), ms(day1, 12), ms(day1, 18)),
            zone = zone,
        )
        assertEquals(3, result[day1])
    }

    @Test
    fun sessionsOnDifferentDaysUseTheirOwnBuckets() {
        val result = VitaBridgeCalendarHcMerge.merge(
            localCounts = mapOf(day2 to 1),
            localStarts = emptyList(),
            healthConnectStarts = listOf(ms(day1, 6), ms(day2, 20)),
            zone = zone,
        )
        assertEquals(1, result[day1])
        assertEquals(2, result[day2])
    }

    @Test
    fun unsortedInputProducesIdenticalCounts() {
        val starts = listOf(ms(day2, 6), ms(day1, 20), ms(day1, 7), ms(day2, 18))
        val expected = VitaBridgeCalendarHcMerge.merge(emptyMap(), emptyList(), starts, zone)
        val actual = VitaBridgeCalendarHcMerge.merge(emptyMap(), emptyList(), starts.reversed(), zone)
        assertEquals(expected, actual)
        assertEquals(2, actual[day1])
        assertEquals(2, actual[day2])
    }

    @Test
    fun weekdayBoundaryUsesInstantToLocalDate() {
        val instant = Instant.parse("2026-12-03T23:30:00Z")
        val result = VitaBridgeCalendarHcMerge.merge(
            localCounts = emptyMap(),
            localStarts = emptyList(),
            healthConnectStarts = listOf(instant.toEpochMilli()),
            zone = ZoneId.of("Asia/Shanghai"),
        )
        assertEquals(LocalDate.of(2026, 12, 4), result.keys.single())
    }

    @Test
    fun weekRowCountMatchesActualCalendarWeeks() {
        assertEquals(4, VitaBridgeCalendarSheet.weekRowCount(java.time.YearMonth.of(2021, 2)))
        assertEquals(5, VitaBridgeCalendarSheet.weekRowCount(java.time.YearMonth.of(2026, 12)))
        assertEquals(6, VitaBridgeCalendarSheet.weekRowCount(java.time.YearMonth.of(2026, 8)))
    }
}
