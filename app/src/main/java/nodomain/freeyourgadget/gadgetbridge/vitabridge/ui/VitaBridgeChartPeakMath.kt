package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

internal object VitaBridgeChartPeakMath {
    /** Return the global max first, then secondary local maxima ranked by value. */
    fun candidates(points: List<Pair<Float, Float>>): List<Pair<Float, Float>> {
        val highest = points.maxByOrNull { it.second } ?: return emptyList()
        val sorted = points.map { it.second }.sorted()
        val median = (sorted[(sorted.size - 1) / 2] + sorted[sorted.size / 2]) / 2f
        // Product heuristic: require a rise of 10 bpm or 15% above the median.
        val threshold = median + maxOf(10f, median * 0.15f)
        val additional = (1 until points.lastIndex).mapNotNull { index ->
            val point = points[index]
            val value = point.second
            point.takeIf {
                value >= threshold && value > points[index - 1].second && value >= points[index + 1].second
            }
        }.filter { it != highest }.sortedByDescending { it.second }
        return listOf(highest) + additional
    }

    fun canPlace(left: Float, right: Float, occupied: List<ClosedFloatingPointRange<Float>>, gap: Float) =
        occupied.none { left < it.endInclusive + gap && right + gap > it.start }
}
