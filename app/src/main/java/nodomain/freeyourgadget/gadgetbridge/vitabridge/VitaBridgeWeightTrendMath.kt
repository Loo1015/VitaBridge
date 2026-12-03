package nodomain.freeyourgadget.gadgetbridge.vitabridge

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

internal object VitaBridgeWeightTrendMath {
    data class Point(val timestampMs: Long, val value: Float)
    data class BodyFatPoint(val point: Point, val isMeasured: Boolean)
    data class BodyFatSeries(
        val measured: List<Point>,
        val carried: List<Point>,
        val trend: List<Point>,
    )

    fun smooth(points: List<Point>, minSpan: Int = 3, divisor: Int = 5): List<Point> {
        if (points.size <= 2) return points

        // W5 uses sample distance for smoothing and timestamps for rendering.
        val span = maxOf(minSpan, (points.size.toDouble() / divisor).roundToInt())
        val decay = maxOf(1.0, span / 2.0)
        return points.mapIndexed { index, point ->
            if (index == 0 || index == points.lastIndex) return@mapIndexed point
            var weighted = 0.0
            var totalWeight = 0.0
            for (neighbor in maxOf(0, index - span)..minOf(points.lastIndex, index + span)) {
                val weight = exp(-abs(neighbor - index) / decay)
                weighted += weight * points[neighbor].value
                totalWeight += weight
            }
            point.copy(value = (weighted / totalWeight).toFloat())
        }
    }

    fun bodyFat(points: List<BodyFatPoint>): BodyFatSeries {
        val (measured, carried) = points.partition { it.isMeasured }
        val actual = measured.map { it.point }
        return BodyFatSeries(actual, carried.map { it.point }, smooth(actual, minSpan = 2, divisor = 3))
    }
}
