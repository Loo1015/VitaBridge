package nodomain.freeyourgadget.gadgetbridge.vitabridge

import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWeightTrendMath.BodyFatPoint
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWeightTrendMath.Point
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWeightTrendMath.Reading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VitaBridgeWeightTrendMathTest {
    @Test
    fun zeroToTwoPointsAreUnchanged() {
        val raw = listOf(Point(17L, 71f), Point(35L, 69.8f))
        for (count in 0..2) {
            assertEquals(raw.take(count), VitaBridgeWeightTrendMath.smooth(raw.take(count)))
        }
    }

    @Test
    fun smoothingReducesVarianceAndPinsBothEndpoints() {
        val raw = List(30) { index -> Point(index * 10L, if (index % 2 == 0) 71.4f else 69.6f) }
        val trend = VitaBridgeWeightTrendMath.smooth(raw)
        assertEquals(raw.map { it.timestampMs }, trend.map { it.timestampMs })
        assertEquals(raw.first(), trend.first())
        assertEquals(raw.last(), trend.last())
        assertTrue(trend.all { it.value.isFinite() })
        assertTrue(variance(trend) < variance(raw))
    }

    @Test
    fun distanceWeightsMatchThePrototypeWindow() {
        val raw = listOf(Point(1L, 70f), Point(40L, 74f), Point(41L, 71f))
        val nearWeight = kotlin.math.exp(-1.0 / 1.5)
        val expected = (74.0 + (70.0 + 71.0) * nearWeight) / (1.0 + 2.0 * nearWeight)
        assertEquals(expected, VitaBridgeWeightTrendMath.smooth(raw)[1].value.toDouble(), 0.00001)
    }

    @Test
    fun onlyMeasuredFatReadingsParticipateInSmoothing() {
        val actual = listOf(Point(1L, 24f), Point(30L, 28f), Point(45L, 23f))
        val carried = Point(15L, 52f)
        val series = VitaBridgeWeightTrendMath.bodyFat(listOf(
            BodyFatPoint(actual[0], isMeasured = true),
            BodyFatPoint(carried, isMeasured = false),
            BodyFatPoint(actual[1], isMeasured = true),
            BodyFatPoint(actual[2], isMeasured = true),
        ))
        assertEquals(actual, series.measured)
        assertEquals(listOf(carried), series.carried)
        assertEquals(VitaBridgeWeightTrendMath.smooth(actual, minSpan = 2, divisor = 3), series.trend)
        assertEquals(actual.first(), series.trend.first())
        assertEquals(actual.last(), series.trend.last())
        assertTrue(VitaBridgeWeightTrendMath.bodyFat(listOf(BodyFatPoint(carried, false))).trend.isEmpty())
    }

    @Test
    fun scrubSnapsByElapsedTimeAndClampsOutsidePlot() {
        val readings = listOf(Reading(Point(100L, 70f)), Reading(Point(110L, 75f)), Reading(Point(200L, 71f)))
        assertEquals(readings[1], VitaBridgeWeightTrendMath.scrubReading(readings, 0.2f))
        assertEquals(readings[0], VitaBridgeWeightTrendMath.scrubReading(readings, -0.2f))
        assertEquals(readings[2], VitaBridgeWeightTrendMath.scrubReading(readings, 1.2f))
    }

    @Test
    fun scrubReturnsOnlyTheSelectedWeighInsOwnReadings() {
        val measured = Reading(Point(100L, 70f), BodyFatPoint(Point(100L, 24f), true))
        val missing = Reading(Point(110L, 75f))
        val carried = Reading(Point(120L, 71f), BodyFatPoint(Point(120L, 24f), false))
        val readings = listOf(measured, missing, carried)
        assertEquals(measured, VitaBridgeWeightTrendMath.scrubReading(readings, 0f))
        assertEquals(missing, VitaBridgeWeightTrendMath.scrubReading(readings, 0.5f))
        assertEquals(carried, VitaBridgeWeightTrendMath.scrubReading(readings, 1f))
    }

    @Test
    fun scrubHandlesEmptyAndSingleReading() {
        val only = Reading(Point(100L, 70f))
        assertNull(VitaBridgeWeightTrendMath.scrubReading(emptyList(), 0.5f))
        assertNull(VitaBridgeWeightTrendMath.scrubReading(listOf(only), Float.NaN))
        assertEquals(only, VitaBridgeWeightTrendMath.scrubReading(listOf(only), 0f))
        assertEquals(0.5f, VitaBridgeWeightTrendMath.timeFraction(100L, 100L, 100L), 0f)
    }

    private fun variance(points: List<Point>): Double {
        val mean = points.map { it.value }.average()
        return points.map { (it.value - mean) * (it.value - mean) }.average()
    }
}
