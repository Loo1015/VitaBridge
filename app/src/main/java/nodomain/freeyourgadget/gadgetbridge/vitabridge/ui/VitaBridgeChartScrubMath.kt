package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricMiniChart
import kotlin.math.abs

/** Pure-JVM geometry helpers for chart scrub/tooltip interactions (no Android dependencies). */
object VitaBridgeChartScrubMath {

    /** A resolved touch target: [index] in the source series, [fractionX] the snapped x position. */
    data class ScrubHit(
        val index: Int,
        val fractionX: Float,
        val value: Float?,
        val lane: Int? = null,
        val startFraction: Float? = null,
        val endFraction: Float? = null,
    )

    /** Finds the finite point nearest [touchFractionX]; index refers to the filtered point list. */
    fun hitSmoothLine(points: List<Pair<Float, Float>>, touchFractionX: Float): ScrubHit? {
        val finite = points.filter { (x, y) -> x.isFinite() && y.isFinite() }
        if (finite.isEmpty()) return null
        val clampedX = touchFractionX.coerceIn(0f, 1f)
        val index = nearestIndex(finite.indices) { abs(finite[it].first - clampedX) }
        val (x, y) = finite[index]
        return ScrubHit(index = index, fractionX = x, value = y)
    }

    /** Maps [touchFractionX] uniformly onto [values] slots and returns the slot center. */
    fun hitRoundedBars(values: List<Float>, touchFractionX: Float): ScrubHit? {
        if (values.isEmpty()) return null
        val clampedX = touchFractionX.coerceIn(0f, 1f)
        val index = (clampedX * values.size).toInt().coerceIn(0, values.lastIndex)
        val center = (index + 0.5f) / values.size
        return ScrubHit(index = index, fractionX = center, value = values[index])
    }

    /** Finds the segment containing [touchFractionX], or the closest one when the touch is in a gap. */
    fun hitSleepHypnogram(
        segments: List<MetricMiniChart.SleepBlock>,
        touchFractionX: Float,
    ): ScrubHit? {
        if (segments.isEmpty()) return null
        val clampedX = touchFractionX.coerceIn(0f, 1f)
        val containing = segments.indices.filter { i ->
            val segment = segments[i]
            clampedX in segment.startFraction..segment.endFraction
        }
        val index = if (containing.isNotEmpty()) {
            nearestIndex(containing) { i ->
                val segment = segments[i]
                abs((segment.startFraction + segment.endFraction) / 2f - clampedX)
            }
        } else {
            nearestIndex(segments.indices) { i ->
                val segment = segments[i]
                when {
                    clampedX < segment.startFraction -> segment.startFraction - clampedX
                    clampedX > segment.endFraction -> clampedX - segment.endFraction
                    else -> 0f
                }
            }
        }
        val segment = segments[index]
        return ScrubHit(
            index = index,
            fractionX = ((segment.startFraction + segment.endFraction) / 2f).coerceIn(0f, 1f),
            value = null,
            lane = segment.lane,
            startFraction = segment.startFraction,
            endFraction = segment.endFraction,
        )
    }

    /** Centers a tooltip on [anchorX] and keeps it inside the plot, even when the plot is narrow. */
    fun clampTooltipLeft(anchorX: Float, tooltipWidth: Float, plotLeft: Float, plotRight: Float): Float =
        (anchorX - tooltipWidth / 2f).coerceIn(plotLeft, maxOf(plotLeft, plotRight - tooltipWidth))

    /** Smallest-scoring candidate, preferring the lower index on ties. */
    private fun nearestIndex(candidates: Iterable<Int>, score: (Int) -> Float): Int =
        candidates.minWithOrNull(compareBy<Int> { score(it) }.thenBy { it })!!
}
