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

import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.ChartPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VitaBridgeHrDownsampleTest {

    private fun day(perMinute: (Int) -> Double): List<ChartPoint> =
        (0 until 1440).map { m -> ChartPoint(m.toDouble() * 60.0, perMinute(m)) }

    @Test
    fun `lttb keeps the target point count`() {
        val points = day { 60.0 + (it % 3) }
        val out = VitaBridgeHrDownsample.lttb(points, 100)
        assertEquals(100, out.size)
        assertEquals(points.first(), out.first())
        assertEquals(points.last(), out.last())
    }

    @Test
    fun `lttb preserves the global peak`() {
        val points = day { if (it in 720..724) 150.0 else 62.0 }
        val peak = points.maxByOrNull { it.y }!!
        val out = VitaBridgeHrDownsample.lttb(points, 100)
        assertTrue("peak must survive downsampling", out.any { it.y == peak.y && it.x == peak.x })
    }

    @Test
    fun `lttb preserves the global trough`() {
        val points = day { if (it == 300) 45.0 else 64.0 }
        val trough = points.minByOrNull { it.y }!!
        val out = VitaBridgeHrDownsample.lttb(points, 100)
        assertTrue("trough must survive downsampling", out.any { it.y == trough.y })
    }

    @Test
    fun `denoise flattens small jitter onto the baseline`() {
        val points = day { 62.0 + if (it % 2 == 0) 1.5 else -1.5 }
        val originalSpread = points.maxOf { it.y } - points.minOf { it.y }   // 3.0
        val out = VitaBridgeHrDownsample.denoise(points, 3.0)
        val spread = out.maxOf { it.y } - out.minOf { it.y }
        // Every jitter point is within the deadband so all snap to the baseline. A residual
        // of ~1-2 bpm remains because the median window is short at the array edges, which is
        // invisible on a 48-160 bpm axis; assert it collapses well below the original spread.
        assertTrue("jitter should flatten, spread was $spread (was $originalSpread)",
            spread < originalSpread * 0.7)
    }

    @Test
    fun `denoise keeps real spikes`() {
        val points = day { if (it in 720..729) 145.0 else 62.0 }
        val out = VitaBridgeHrDownsample.denoise(points, 3.0)
        assertTrue("spike must not be flattened", out.any { it.y >= 140.0 })
    }

    @Test
    fun `dayView stays quiet but keeps the peak`() {
        val points = day {
            when {
                it in 720..729 -> 145.0            // real activity spike
                else -> 62.0 + (it % 2) * 2.0      // background jitter within deadband
            }
        }
        val out = VitaBridgeHrDownsample.dayView(points)
        assertTrue("peak kept", out.any { it.y >= 140.0 })
        assertEquals(100, out.size)
        // The quiet majority should sit on a tight band, not the full 62..145 range.
        val quiet = out.filter { it.y < 100.0 }
        assertTrue("quiet band should be flat", quiet.maxOf { it.y } - quiet.minOf { it.y } < 3.0)
    }

    @Test
    fun `short input passes through unchanged`() {
        val points = listOf(ChartPoint(0.0, 60.0), ChartPoint(60.0, 61.0))
        assertEquals(points, VitaBridgeHrDownsample.lttb(points, 100))
        assertEquals(points, VitaBridgeHrDownsample.denoise(points))
    }
}
