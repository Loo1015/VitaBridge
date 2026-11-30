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
import nodomain.freeyourgadget.gadgetbridge.util.BodyCompositionCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class VitaBridgeBatch3LogicTest {

    @Test
    fun bodyFatFallbackUsesPreviousValidRecordAndComputesSevenDayAverage() {
        val zone = ZoneId.of("Asia/Shanghai")
        val day30 = LocalDate.of(2026, 11, 30).atTime(8, 50).atZone(zone).toInstant().toEpochMilli()
        val day28 = LocalDate.of(2026, 11, 28).atTime(8, 15).atZone(zone).toInstant().toEpochMilli()
        val day26 = LocalDate.of(2026, 11, 26).atTime(8, 10).atZone(zone).toInstant().toEpochMilli()
        val day10 = LocalDate.of(2026, 11, 10).atTime(8, 0).atZone(zone).toInstant().toEpochMilli()

        val comp28 = BodyCompositionCalculator.compute(1, 30, 175, 68.7f, 480f)
        val comp26 = BodyCompositionCalculator.compute(1, 30, 175, 68.9f, 490f)
        val comp10 = BodyCompositionCalculator.compute(1, 30, 175, 70.0f, 520f)
        assertNotNull(comp28)
        assertNotNull(comp26)
        assertNotNull(comp10)

        val entries = listOf(
            VitaBridgeBodyFatFallback.Entry(day30, 68.4f, null),
            VitaBridgeBodyFatFallback.Entry(day28, 68.7f, comp28),
            VitaBridgeBodyFatFallback.Entry(day26, 68.9f, comp26),
            VitaBridgeBodyFatFallback.Entry(day10, 70.0f, comp10),
        )

        val summary = VitaBridgeBodyFatFallback.resolve(entries, zone)
        assertNotNull(summary)
        summary!!
        assertEquals(68.4f, summary.latestWeightKg, 0.01f)
        assertTrue(summary.isBodyFatFallback)
        assertEquals("沿用 11/28", summary.bodyFatSourceDateLabel)
        assertEquals(comp28!!.bodyFatPercent, summary.effectiveBodyFatPercent!!, 0.01f)
        assertEquals(2, summary.sevenDayValidCount)
        assertEquals(
            (comp28.bodyFatPercent + comp26!!.bodyFatPercent) / 2f,
            summary.sevenDayAvgBodyFatPercent!!,
            0.05f
        )
    }

    @Test
    fun monotonicCubicSmoothingNeverOvershootsPeakOrTrough() {
        val raw = listOf(
            ChartPoint(0.0, 58.0),
            ChartPoint(60.0, 60.0),
            ChartPoint(120.0, 146.0),
            ChartPoint(180.0, 72.0),
            ChartPoint(240.0, 52.0),
            ChartPoint(300.0, 65.0)
        )
        val smoothed = VitaBridgeChartSmoothing.smoothConformal(raw, maxGapSeconds = 300.0, subdivisionsPerSegment = 4)
        assertTrue(smoothed.size > raw.size)
        val maxY = smoothed.maxOf { it.y }
        val minY = smoothed.minOf { it.y }
        assertTrue("Expected no overshoot above 146.0, got $maxY", maxY <= 146.0001)
        assertTrue("Expected no undershoot below 52.0, got $minY", minY >= 51.9999)
    }

    @Test
    fun monotonicCubicSmoothingPreservesMissingWearGaps() {
        val raw = listOf(
            ChartPoint(0.0, 60.0),
            ChartPoint(60.0, 65.0),
            ChartPoint(120.0, 70.0),
            ChartPoint(2000.0, 80.0),
            ChartPoint(2060.0, 82.0),
            ChartPoint(2120.0, 79.0)
        )
        val smoothed = VitaBridgeChartSmoothing.smoothConformal(raw, maxGapSeconds = 300.0, subdivisionsPerSegment = 4)
        val pointsInGap = smoothed.filter { it.x > 120.0 && it.x < 2000.0 }
        assertFalse(pointsInGap.isNotEmpty())
    }
}
