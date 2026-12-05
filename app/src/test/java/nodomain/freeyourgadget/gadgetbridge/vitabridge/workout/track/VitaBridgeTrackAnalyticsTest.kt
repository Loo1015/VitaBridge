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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track

import nodomain.freeyourgadget.gadgetbridge.vitabridge.WorkoutCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class VitaBridgeTrackAnalyticsTest {

    private val baseLat = 31.2304
    private val baseLon = 121.4737
    private val metersPerDegLat = 111_194.9

    private fun northTrackSample(
        metersNorth: Double,
        timestampMs: Long?,
        eleMeters: Double? = null,
        hr: Int? = null,
        cadence: Int? = null,
    ): TrackSample = TrackSample(
        lat = baseLat + metersNorth / metersPerDegLat,
        lon = baseLon,
        elevationMeters = eleMeters,
        timestampMs = timestampMs,
        heartRateBpm = hr,
        cadenceSpm = cadence,
    )

    @Test
    fun `standard 2_4km run produces 2 full splits plus partial trailing split and km markers`() {
        val samples = mutableListOf<TrackSample>()
        val t0 = 1_700_000_000_000L
        // Split 1 (0..1000m) at 300 s/km (30s per 100m), HR ~150
        // Split 2 (1000..2000m) at 270 s/km (27s per 100m), HR ~162
        // Split 3 (2000..2400m) at 320 s/km (32s per 100m), HR ~155
        var t = t0
        samples.add(northTrackSample(0.0, t, eleMeters = 10.0, hr = 150, cadence = 172))
        for (step in 1..10) {
            t += 30_000L
            samples.add(northTrackSample(step * 100.0, t, eleMeters = 10.0 + step * 0.5, hr = 150, cadence = 174))
        }
        for (step in 1..10) {
            t += 27_000L
            samples.add(northTrackSample(1000.0 + step * 100.0, t, eleMeters = 15.0 + step * 0.5, hr = 162, cadence = 178))
        }
        for (step in 1..4) {
            t += 32_000L
            samples.add(northTrackSample(2000.0 + step * 100.0, t, eleMeters = 20.0, hr = 155, cadence = 170))
        }

        val summary = VitaBridgeTrackAnalytics.analyze(samples, WorkoutCategory.RUNNING)
        assertNotNull(summary)
        summary!!

        assertEquals(25, summary.rawPointCount)
        assertEquals(25, summary.validPoints.size)
        assertEquals(2400.0, summary.totalDistanceMeters, 15.0)
        assertEquals(300 + 270 + 128, summary.movingDurationSeconds)
        assertEquals(291, summary.avgPaceSecPerKm)
        assertEquals(270, summary.bestKmPaceSecPerKm)
        assertEquals(175, summary.avgCadenceSpm)

        assertEquals(3, summary.splits.size)
        val split1 = summary.splits[0]
        val split2 = summary.splits[1]
        val split3 = summary.splits[2]

        assertEquals(1, split1.index)
        assertFalse(split1.isPartial)
        assertEquals(300, split1.paceSecPerKm)
        assertEquals(150, split1.avgHeartRateBpm)
        assertEquals(5.0, split1.elevationDeltaMeters ?: 0.0, 0.5)

        assertEquals(2, split2.index)
        assertFalse(split2.isPartial)
        assertEquals(270, split2.paceSecPerKm)
        assertEquals(162, split2.avgHeartRateBpm)
        assertEquals(5.0, split2.elevationDeltaMeters ?: 0.0, 0.5)

        assertEquals(3, split3.index)
        assertTrue(split3.isPartial)
        assertEquals(400.0, split3.distanceMeters, 10.0)
        assertEquals(320, split3.paceSecPerKm)
        assertEquals(155, split3.avgHeartRateBpm)

        assertEquals(2, summary.kmMarkerIndices.size)
        assertEquals(1, summary.kmMarkerIndices[0].first)
        assertEquals(2, summary.kmMarkerIndices[1].first)
    }

    @Test
    fun `single GPS teleport glitch is filtered without polluting distance or bounding box`() {
        val t0 = 1_700_000_000_000L
        val samples = listOf(
            northTrackSample(0.0, t0),
            northTrackSample(100.0, t0 + 25_000L),
            // Teleport 2km north in 1 second (2000 m/s >> 18 m/s)
            northTrackSample(2100.0, t0 + 26_000L),
            // Back on the trail 200m from start, 50s after t0
            northTrackSample(200.0, t0 + 50_000L),
            northTrackSample(300.0, t0 + 75_000L),
        )

        val summary = VitaBridgeTrackAnalytics.analyze(samples, WorkoutCategory.RUNNING)
        assertNotNull(summary)
        summary!!

        assertEquals(4, summary.validPoints.size)
        assertEquals(300.0, summary.totalDistanceMeters, 5.0)
        val expectedMaxLat = baseLat + 300.0 / metersPerDegLat
        assertEquals(expectedMaxLat, summary.maxLat, 1e-4)
    }

    @Test
    fun `cycling allows speeds up to 40 mps while rejecting extreme teleports`() {
        val t0 = 1_700_000_000_000L
        val samples = listOf(
            northTrackSample(0.0, t0),
            // 30 m/s (108 km/h downhill sprint) -> valid for cycling
            northTrackSample(300.0, t0 + 10_000L),
            // 100 m/s teleport -> rejected
            northTrackSample(1300.0, t0 + 20_000L),
            northTrackSample(600.0, t0 + 20_000L),
        )

        val summary = VitaBridgeTrackAnalytics.analyze(samples, WorkoutCategory.CYCLING)
        assertNotNull(summary)
        summary!!
        assertEquals(3, summary.validPoints.size)
        assertEquals(600.0, summary.totalDistanceMeters, 10.0)
    }

    @Test
    fun `stationary 2 minute pause is excluded from moving duration and split pace`() {
        val t0 = 1_700_000_000_000L
        val samples = mutableListOf<TrackSample>()
        var t = t0
        samples.add(northTrackSample(0.0, t))
        for (step in 1..5) {
            t += 30_000L
            samples.add(northTrackSample(step * 100.0, t))
        }
        // Stationary 2-minute pause (120s, 2m drift < 15m)
        t += 120_000L
        samples.add(northTrackSample(502.0, t))
        for (step in 6..10) {
            t += 30_000L
            samples.add(northTrackSample(step * 100.0, t))
        }

        val summary = VitaBridgeTrackAnalytics.analyze(samples, WorkoutCategory.RUNNING)
        assertNotNull(summary)
        summary!!

        assertEquals(300, summary.movingDurationSeconds)
        assertEquals(1, summary.splits.size)
        assertEquals(300, summary.splits[0].paceSecPerKm)
    }

    @Test
    fun `elevation deadband ignores small jitter while recording real climb`() {
        val t0 = 1_700_000_000_000L
        val jitterElevations = listOf(100.0, 101.4, 98.8, 101.2, 99.5, 100.1)
        val jitterSamples = jitterElevations.mapIndexed { idx, ele ->
            northTrackSample(idx * 50.0, t0 + idx * 15_000L, eleMeters = ele)
        }
        val jitterSummary = VitaBridgeTrackAnalytics.analyze(jitterSamples)!!
        assertEquals(0.0, jitterSummary.elevationGainMeters, 0.01)
        assertEquals(0.0, jitterSummary.elevationLossMeters, 0.01)

        val climbElevations = listOf(100.0, 101.5, 103.5, 108.0, 115.0, 110.0)
        val climbSamples = climbElevations.mapIndexed { idx, ele ->
            northTrackSample(idx * 50.0, t0 + idx * 15_000L, eleMeters = ele)
        }
        val climbSummary = VitaBridgeTrackAnalytics.analyze(climbSamples)!!
        assertEquals(15.0, climbSummary.elevationGainMeters, 0.01)
        assertEquals(5.0, climbSummary.elevationLossMeters, 0.01)
    }

    @Test
    fun `douglas peucker compresses 1000 curved points to at most 240 preserving endpoints`() {
        val t0 = 1_700_000_000_000L
        val samples = (0 until 1000).map { i ->
            val angle = i * 0.02
            TrackSample(
                lat = baseLat + (i * 5.0 + 30.0 * sin(angle)) / metersPerDegLat,
                lon = baseLon + (30.0 * cos(angle)) / metersPerDegLat,
                timestampMs = t0 + i * 2_000L,
            )
        }

        val summary = VitaBridgeTrackAnalytics.analyze(samples)!!
        assertEquals(1000, summary.validPoints.size)
        assertTrue(summary.simplifiedPoints.size <= 240)
        assertTrue(summary.simplifiedPoints.size > 2)
        assertEquals(summary.validPoints.first(), summary.simplifiedPoints.first())
        assertEquals(summary.validPoints.last(), summary.simplifiedPoints.last())
    }

    @Test
    fun `empty invalid single-point and timestampless tracks degrade gracefully`() {
        assertNull(VitaBridgeTrackAnalytics.analyze(emptyList()))
        assertNull(
            VitaBridgeTrackAnalytics.analyze(
                listOf(
                    TrackSample(0.0, 0.0),
                    TrackSample(Double.NaN, 121.0),
                    TrackSample(95.0, 121.0),
                    TrackSample(31.0, 185.0),
                )
            )
        )

        val single = VitaBridgeTrackAnalytics.analyze(listOf(northTrackSample(0.0, null)))
        assertNotNull(single)
        assertEquals(0.0, single!!.totalDistanceMeters, 0.0)
        assertTrue(single.splits.isEmpty())
        assertNull(single.avgPaceSecPerKm)

        // Timestampless 1.2km track computes distance and splits without throwing
        val noTime = (0..12).map { step -> northTrackSample(step * 100.0, null) }
        val noTimeSummary = VitaBridgeTrackAnalytics.analyze(noTime)
        assertNotNull(noTimeSummary)
        assertEquals(1200.0, noTimeSummary!!.totalDistanceMeters, 10.0)
        assertEquals(0, noTimeSummary.movingDurationSeconds)
        assertNull(noTimeSummary.avgPaceSecPerKm)
        assertEquals(2, noTimeSummary.splits.size)
        assertEquals(0, noTimeSummary.splits[0].paceSecPerKm)

        assertEquals("5'24\"", VitaBridgeTrackAnalytics.formatPace(324))
        assertEquals("5'05\"", VitaBridgeTrackAnalytics.formatPace(305))
        assertEquals("--", VitaBridgeTrackAnalytics.formatPace(0))
        assertEquals("--", VitaBridgeTrackAnalytics.formatPace(-10))
    }
}
