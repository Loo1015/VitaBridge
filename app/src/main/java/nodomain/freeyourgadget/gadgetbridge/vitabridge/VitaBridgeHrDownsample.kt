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

/**
 * Day-view heart-rate readability helpers: deadband denoise + LTTB downsampling.
 *
 * A full day has thousands of samples but only a few hundred pixels of width, so a
 * 10-minute spike collapses into a one-pixel needle. LTTB keeps the visually significant
 * points (spikes, troughs) while dropping the flat stretches; the deadband pass first
 * flattens the small jitter around the resting baseline so the remaining waveform reads
 * as "quiet, with two real events" instead of "noise all day".
 */
object VitaBridgeHrDownsample {

    /** Number of points a 24h day view keeps after downsampling. */
    const val DAY_TARGET_POINTS = 100

    /** Samples within this many bpm of the local baseline are snapped onto it. */
    const val DEFAULT_DEADBAND_BPM = 3.0

    @JvmStatic
    @JvmOverloads
    fun denoise(points: List<ChartPoint>, deadbandBpm: Double = DEFAULT_DEADBAND_BPM): List<ChartPoint> {
        if (points.size < 3 || deadbandBpm <= 0.0) return points
        val median = medianBaseline(points, MEDIAN_WINDOW)
        val smoothBase = movingAverage(median, BASE_WINDOW)
        return points.mapIndexed { i, p ->
            ChartPoint(p.x, if (Math.abs(p.y - smoothBase[i]) <= deadbandBpm) smoothBase[i] else p.y)
        }
    }

    @JvmStatic
    @JvmOverloads
    fun lttb(points: List<ChartPoint>, threshold: Int = DAY_TARGET_POINTS): List<ChartPoint> {
        val n = points.size
        if (threshold >= n || threshold < 3) return points

        val sampled = ArrayList<ChartPoint>(threshold)
        sampled.add(points[0])
        val every = (n - 2).toDouble() / (threshold - 2)
        var a = 0

        for (i in 0 until threshold - 2) {
            // Average point of the next bucket, used as the triangle's third vertex.
            val avgStart = Math.floor((i + 1) * every).toInt() + 1
            val avgEnd = minOf(Math.floor((i + 2) * every).toInt() + 1, n)
            var avgX = 0.0
            var avgY = 0.0
            if (avgEnd > avgStart) {
                for (k in avgStart until avgEnd) {
                    avgX += points[k].x
                    avgY += points[k].y
                }
                val c = (avgEnd - avgStart).toDouble()
                avgX /= c
                avgY /= c
            } else {
                avgX = points[n - 1].x
                avgY = points[n - 1].y
            }

            val rangeStart = Math.floor(i * every).toInt() + 1
            val rangeEnd = minOf(Math.floor((i + 1) * every).toInt() + 1, n)
            val pa = points[a]
            var best = rangeStart
            var bestArea = -1.0
            for (j in rangeStart until rangeEnd) {
                val pj = points[j]
                val area = Math.abs((pa.x - avgX) * (pj.y - pa.y) - (pa.x - pj.x) * (avgY - pa.y))
                if (area > bestArea) {
                    bestArea = area
                    best = j
                }
            }
            sampled.add(points[best])
            a = best
        }
        sampled.add(points[n - 1])
        return sampled
    }

    /** Denoise then LTTB: the pipeline the day view uses. */
    @JvmStatic
    @JvmOverloads
    fun dayView(points: List<ChartPoint>, target: Int = DAY_TARGET_POINTS): List<ChartPoint> =
        lttb(denoise(points), target)

    private const val MEDIAN_WINDOW = 15
    private const val BASE_WINDOW = 8

    private fun medianBaseline(points: List<ChartPoint>, window: Int): DoubleArray {
        val out = DoubleArray(points.size)
        val buf = DoubleArray(2 * window + 1)
        for (i in points.indices) {
            val from = maxOf(0, i - window)
            val to = minOf(points.size - 1, i + window)
            var c = 0
            for (k in from..to) buf[c++] = points[k].y
            buf.sort(0, c)
            out[i] = buf[c / 2]
        }
        return out
    }

    private fun movingAverage(values: DoubleArray, window: Int): DoubleArray {
        val out = DoubleArray(values.size)
        for (i in values.indices) {
            val from = maxOf(0, i - window)
            val to = minOf(values.size - 1, i + window)
            var sum = 0.0
            for (k in from..to) sum += values[k]
            out[i] = sum / (to - from + 1)
        }
        return out
    }
}
