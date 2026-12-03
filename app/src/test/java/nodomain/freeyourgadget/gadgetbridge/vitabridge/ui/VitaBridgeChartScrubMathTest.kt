package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricMiniChart.SleepBlock
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeChartScrubMath.ScrubHit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VitaBridgeChartScrubMathTest {
    private val eps = 0.00001f

    private fun assertHit(expected: ScrubHit, actual: ScrubHit?) {
        assertEquals("index", expected.index, actual?.index)
        assertEquals("fractionX", expected.fractionX, actual?.fractionX ?: Float.NaN, eps)
        assertEquals("value", expected.value, actual?.value)
        assertEquals("lane", expected.lane, actual?.lane)
        assertEquals("startFraction", expected.startFraction, actual?.startFraction)
        assertEquals("endFraction", expected.endFraction, actual?.endFraction)
    }

    @Test
    fun smoothLineEmptyReturnsNull() {
        assertNull(VitaBridgeChartScrubMath.hitSmoothLine(emptyList(), 0.5f))
    }

    @Test
    fun smoothLineAllNonFiniteReturnsNull() {
        val points = listOf(
            Float.NaN to 1f,
            Float.POSITIVE_INFINITY to 2f,
            0.5f to Float.NEGATIVE_INFINITY,
        )
        assertNull(VitaBridgeChartScrubMath.hitSmoothLine(points, 0.5f))
    }

    @Test
    fun smoothLineSinglePointAlwaysHitsIt() {
        val point = listOf(0.6f to 42f)
        for (touch in listOf(-2f, 0f, 0.25f, 0.6f, 1f, 3f)) {
            assertHit(ScrubHit(0, 0.6f, 42f), VitaBridgeChartScrubMath.hitSmoothLine(point, touch))
        }
    }

    @Test
    fun smoothLineNearestPointAndTieBreakLowerIndex() {
        val points = listOf(0f to 10f, 0.4f to 20f, 0.6f to 30f, 1f to 40f)
        assertHit(ScrubHit(1, 0.4f, 20f), VitaBridgeChartScrubMath.hitSmoothLine(points, 0.35f))
        assertHit(ScrubHit(2, 0.6f, 30f), VitaBridgeChartScrubMath.hitSmoothLine(points, 0.75f))
        // 0.5f is equidistant from 0.4f and 0.6f: lower index wins.
        assertHit(ScrubHit(1, 0.4f, 20f), VitaBridgeChartScrubMath.hitSmoothLine(points, 0.5f))
    }

    @Test
    fun smoothLineBoundariesAndOutOfBoundsClamp() {
        val points = listOf(0f to 5f, 1f to 9f)
        assertHit(ScrubHit(0, 0f, 5f), VitaBridgeChartScrubMath.hitSmoothLine(points, 0f))
        assertHit(ScrubHit(1, 1f, 9f), VitaBridgeChartScrubMath.hitSmoothLine(points, 1f))
        assertHit(ScrubHit(0, 0f, 5f), VitaBridgeChartScrubMath.hitSmoothLine(points, -3f))
        assertHit(ScrubHit(0, 0f, 5f), VitaBridgeChartScrubMath.hitSmoothLine(points, Float.NEGATIVE_INFINITY))
        assertHit(ScrubHit(1, 1f, 9f), VitaBridgeChartScrubMath.hitSmoothLine(points, 4f))
        assertHit(ScrubHit(1, 1f, 9f), VitaBridgeChartScrubMath.hitSmoothLine(points, Float.POSITIVE_INFINITY))
    }

    @Test
    fun smoothLineFiltersNonFiniteAndUsesFilteredIndex() {
        val points = listOf(0f to 1f, Float.NaN to 2f, 0.5f to 3f, 0.7f to Float.NaN, 1f to 4f)
        // Rendered series is [0f, 0.5f, 1f]; index 1 refers to the filtered point 0.5f.
        assertHit(ScrubHit(1, 0.5f, 3f), VitaBridgeChartScrubMath.hitSmoothLine(points, 0.5f))
        assertHit(ScrubHit(2, 1f, 4f), VitaBridgeChartScrubMath.hitSmoothLine(points, 1f))
    }

    @Test
    fun roundedBarsEmptyReturnsNull() {
        assertNull(VitaBridgeChartScrubMath.hitRoundedBars(emptyList(), 0.5f))
    }

    @Test
    fun roundedBarsSingleValueAlwaysHitsCenter() {
        for (touch in listOf(-1f, 0f, 0.3f, 1f, 2f)) {
            assertHit(ScrubHit(0, 0.5f, 7f), VitaBridgeChartScrubMath.hitRoundedBars(listOf(7f), touch))
        }
    }

    @Test
    fun roundedBarsUniformSlotsAndCenters() {
        val values = listOf(10f, 20f, 30f, 40f)
        assertHit(ScrubHit(0, 0.125f, 10f), VitaBridgeChartScrubMath.hitRoundedBars(values, 0f))
        assertHit(ScrubHit(0, 0.125f, 10f), VitaBridgeChartScrubMath.hitRoundedBars(values, 0.1f))
        assertHit(ScrubHit(1, 0.375f, 20f), VitaBridgeChartScrubMath.hitRoundedBars(values, 0.3f))
        assertHit(ScrubHit(2, 0.625f, 30f), VitaBridgeChartScrubMath.hitRoundedBars(values, 0.6f))
        assertHit(ScrubHit(3, 0.875f, 40f), VitaBridgeChartScrubMath.hitRoundedBars(values, 0.9f))
        assertHit(ScrubHit(3, 0.875f, 40f), VitaBridgeChartScrubMath.hitRoundedBars(values, 1f))
    }

    @Test
    fun roundedBarsOutOfBoundsClampToEnds() {
        val values = listOf(1f, 2f, 3f)
        assertHit(ScrubHit(0, 1f / 6f, 1f), VitaBridgeChartScrubMath.hitRoundedBars(values, -2f))
        assertHit(ScrubHit(2, 5f / 6f, 3f), VitaBridgeChartScrubMath.hitRoundedBars(values, 9f))
        assertHit(ScrubHit(2, 5f / 6f, 3f), VitaBridgeChartScrubMath.hitRoundedBars(values, Float.POSITIVE_INFINITY))
    }

    @Test
    fun hypnogramEmptyReturnsNull() {
        assertNull(VitaBridgeChartScrubMath.hitSleepHypnogram(emptyList(), 0.5f))
    }

    @Test
    fun hypnogramSingleSegmentAlwaysHitsIt() {
        val segments = listOf(SleepBlock(0.2f, 0.8f, 3))
        for (touch in listOf(-1f, 0f, 0.5f, 1f, 2f)) {
            assertHit(ScrubHit(0, 0.5f, null, 3, 0.2f, 0.8f), VitaBridgeChartScrubMath.hitSleepHypnogram(segments, touch))
        }
    }

    @Test
    fun hypnogramContainingSegmentPicksClosestCenterOnOverlap() {
        val segments = listOf(
            SleepBlock(0f, 0.6f, 0),
            SleepBlock(0.1f, 0.9f, 1),
            SleepBlock(0.7f, 1f, 2),
        )
        assertHit(
            ScrubHit(0, 0.3f, null, 0, 0f, 0.6f),
            VitaBridgeChartScrubMath.hitSleepHypnogram(segments, 0.05f),
        )
        assertHit(
            ScrubHit(1, 0.5f, null, 1, 0.1f, 0.9f),
            VitaBridgeChartScrubMath.hitSleepHypnogram(segments, 0.5f),
        )
        assertHit(
            ScrubHit(2, 0.85f, null, 2, 0.7f, 1f),
            VitaBridgeChartScrubMath.hitSleepHypnogram(segments, 0.9f),
        )
    }

    @Test
    fun hypnogramEqualOverlapCentersPreferLowerIndex() {
        val segments = listOf(SleepBlock(0f, 0.4f, 0), SleepBlock(0.4f, 0.8f, 1))
        assertHit(
            ScrubHit(0, 0.2f, null, 0, 0f, 0.4f),
            VitaBridgeChartScrubMath.hitSleepHypnogram(segments, 0.4f),
        )
    }

    @Test
    fun hypnogramGapPicksNearestSegmentByEdgeDistance() {
        val segments = listOf(SleepBlock(0f, 0.2f, 0), SleepBlock(0.8f, 1f, 1))
        assertHit(
            ScrubHit(0, 0.1f, null, 0, 0f, 0.2f),
            VitaBridgeChartScrubMath.hitSleepHypnogram(segments, 0.4f),
        )
        assertHit(
            ScrubHit(1, 0.9f, null, 1, 0.8f, 1f),
            VitaBridgeChartScrubMath.hitSleepHypnogram(segments, 0.6f),
        )
        assertHit(
            ScrubHit(0, 0.1f, null, 0, 0f, 0.2f),
            VitaBridgeChartScrubMath.hitSleepHypnogram(segments, 0.5f),
        )
    }

    @Test
    fun hypnogramOutOfBoundsClampsAndCenterCoercedInsidePlot() {
        val segments = listOf(SleepBlock(-0.2f, 0.4f, 0), SleepBlock(0.6f, 1.4f, 1))
        assertHit(
            ScrubHit(0, 0.1f, null, 0, -0.2f, 0.4f),
            VitaBridgeChartScrubMath.hitSleepHypnogram(segments, -4f),
        )
        assertHit(
            ScrubHit(1, 1f, null, 1, 0.6f, 1.4f),
            VitaBridgeChartScrubMath.hitSleepHypnogram(segments, 4f),
        )
    }

    @Test
    fun tooltipCentersOnAnchor() {
        assertEquals(40f, VitaBridgeChartScrubMath.clampTooltipLeft(50f, 20f, 0f, 100f), eps)
        assertEquals(80f, VitaBridgeChartScrubMath.clampTooltipLeft(100f, 20f, 0f, 100f), eps)
    }

    @Test
    fun tooltipClampsToBothPlotEdges() {
        assertEquals(0f, VitaBridgeChartScrubMath.clampTooltipLeft(5f, 20f, 0f, 100f), eps)
        assertEquals(10f, VitaBridgeChartScrubMath.clampTooltipLeft(5f, 20f, 10f, 100f), eps)
        assertEquals(80f, VitaBridgeChartScrubMath.clampTooltipLeft(95f, 20f, 0f, 100f), eps)
    }

    @Test
    fun tooltipInNarrowPlotCollapsesToLeftEdge() {
        assertEquals(10f, VitaBridgeChartScrubMath.clampTooltipLeft(30f, 40f, 10f, 30f), eps)
        assertEquals(10f, VitaBridgeChartScrubMath.clampTooltipLeft(-5f, 40f, 10f, 30f), eps)
        assertEquals(10f, VitaBridgeChartScrubMath.clampTooltipLeft(80f, 40f, 10f, 30f), eps)
    }
}
