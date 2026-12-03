package nodomain.freeyourgadget.gadgetbridge.vitabridge

import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWeightTrendMath.BodyFatPoint
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWeightTrendMath.Point
import org.junit.Assert.assertEquals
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

    private fun variance(points: List<Point>): Double {
        val mean = points.map { it.value }.average()
        return points.map { (it.value - mean) * (it.value - mean) }.average()
    }
}
