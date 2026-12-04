package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VitaBridgeChartPeakMathTest {
    @Test
    fun ranksProminentPeaksAndIncludesGlobalMaximumAtEdge() {
        val values = listOf(168f, 65f, 104f, 70f, 72f, 69f, 132f, 70f, 74f)
        val points = values.mapIndexed { index, value -> index / 8f to value }
        assertEquals(listOf(168f, 132f, 104f), VitaBridgeChartPeakMath.candidates(points).map { it.second })
    }

    @Test
    fun keepsOneGlobalMaximumForAFlatLine() {
        val points = listOf(0f to 70f, 0.5f to 70f, 1f to 70f)
        assertEquals(listOf(points.first()), VitaBridgeChartPeakMath.candidates(points))
    }

    @Test
    fun labelSpacingAccountsForBothMeasuredWidths() {
        val occupied = listOf(12f..37f)
        assertFalse(VitaBridgeChartPeakMath.canPlace(40f, 55f, occupied, 8f))
        assertTrue(VitaBridgeChartPeakMath.canPlace(45f, 60f, occupied, 8f))
    }
}
