package nodomain.freeyourgadget.gadgetbridge.vitabridge

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VitaBridgeWeightPeriodMathTest {
    @Test
    fun windowsIncludeTodayAndUseCalendarDaysAcrossDaylightSaving() {
        val zone = ZoneId.of("America/New_York")
        val end = LocalDate.of(2024, 3, 11)
        val endExclusive = end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val lengths = listOf(7L, 30L, 365L)
        for ((range, length) in MetricDetailRange.entries.zip(lengths)) {
            val window = VitaBridgeWeightPeriodMath.window(end, zone, range)
            assertEquals(end.minusDays(length - 1), Instant.ofEpochMilli(window.first).atZone(zone).toLocalDate())
            assertEquals(endExclusive - 1, window.last)
            assertTrue(window.first in window)
            assertFalse(window.first - 1 in window)
            assertFalse(endExclusive in window)
        }
        val week = VitaBridgeWeightPeriodMath.window(end, zone, MetricDetailRange.WEEK)
        assertEquals(167L * 3_600_000, week.last - week.first + 1)
    }

    @Test
    fun summaryUsesFirstAndLastWeighInAndExcludesCarriedFat() {
        val readings = listOf(reading(1, 76f, 25f, false), reading(2, 78f, 20f, true), reading(3, 74f, 22f, true))
        val summary = requireNotNull(VitaBridgeWeightPeriodMath.summarize(readings))
        assertEquals(-2f, summary.deltaKg)
        assertEquals(76.0, summary.averageKg, 0.0)
        assertEquals(74f, summary.minKg, 0f)
        assertEquals(78f, summary.maxKg, 0f)
        assertEquals(21.0, summary.averageFat)
        assertEquals(20f, summary.minFat)
        assertEquals(22f, summary.maxFat)
    }

    @Test
    fun singleCarriedReadingHasNoDeltaOrMeasuredFatStatistics() {
        val summary = requireNotNull(VitaBridgeWeightPeriodMath.summarize(listOf(reading(1, 74f, 20f, false))))
        assertNull(summary.deltaKg)
        assertNull(summary.averageFat)
        assertNull(summary.minFat)
        assertNull(summary.maxFat)
        assertNull(VitaBridgeWeightPeriodMath.summarize(emptyList()))
    }

    @Test
    fun scrubUsesTheSameWindowAsTheChart() {
        val first = reading(20, 74f, 20f, true)
        val last = reading(30, 75f, 20f, false)
        val readings = listOf(first, last)
        assertEquals(first, VitaBridgeWeightTrendMath.scrubReading(readings, 0.4f, 0L..60L))
        assertEquals(last, VitaBridgeWeightTrendMath.scrubReading(readings, 0.5f, 0L..60L))
    }

    private fun reading(timestamp: Long, kg: Float, fat: Float, measured: Boolean) =
        VitaBridgeWeightTrendMath.Reading(
            VitaBridgeWeightTrendMath.Point(timestamp, kg),
            VitaBridgeWeightTrendMath.BodyFatPoint(VitaBridgeWeightTrendMath.Point(timestamp, fat), measured),
        )
}
