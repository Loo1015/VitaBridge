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
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

object VitaBridgeChartSmoothing {

    @JvmStatic
    fun smoothConformal(
        points: List<ChartPoint>,
        maxGapSeconds: Double,
        subdivisionsPerSegment: Int = 4
    ): List<ChartPoint> {
        if (points.size < 3 || subdivisionsPerSegment <= 1) return points

        val result = ArrayList<ChartPoint>(points.size * subdivisionsPerSegment)
        var segStart = 0
        for (i in 1 until points.size) {
            if (points[i].x - points[i - 1].x > maxGapSeconds) {
                appendSmoothedRun(points.subList(segStart, i), subdivisionsPerSegment, result)
                segStart = i
            }
        }
        appendSmoothedRun(points.subList(segStart, points.size), subdivisionsPerSegment, result)
        return result
    }

    private fun appendSmoothedRun(
        run: List<ChartPoint>,
        subdivisions: Int,
        out: MutableList<ChartPoint>
    ) {
        val n = run.size
        if (n < 3) {
            out.addAll(run)
            return
        }

        val dx = DoubleArray(n - 1)
        val slope = DoubleArray(n - 1)
        for (i in 0 until n - 1) {
            val step = run[i + 1].x - run[i].x
            dx[i] = if (step > 0.0) step else 1.0
            slope[i] = (run[i + 1].y - run[i].y) / dx[i]
        }

        val m = DoubleArray(n)
        m[0] = slope[0]
        m[n - 1] = slope[n - 2]
        for (i in 1 until n - 1) {
            if (slope[i - 1] * slope[i] <= 0.0) {
                m[i] = 0.0
            } else {
                val w1 = 2.0 * dx[i] + dx[i - 1]
                val w2 = dx[i] + 2.0 * dx[i - 1]
                m[i] = (w1 + w2) / (w1 / slope[i - 1] + w2 / slope[i])
            }
        }

        for (i in 0 until n - 1) {
            if (slope[i] == 0.0) {
                m[i] = 0.0
                m[i + 1] = 0.0
            } else {
                val a = m[i] / slope[i]
                val b = m[i + 1] / slope[i]
                val h = hypot(a, b)
                if (h > 3.0) {
                    val tau = 3.0 / h
                    m[i] = tau * a * slope[i]
                    m[i + 1] = tau * b * slope[i]
                }
            }
        }

        for (i in 0 until n - 1) {
            val p0 = run[i]
            val p1 = run[i + 1]
            val h = p1.x - p0.x
            if (h <= 0.0) {
                out.add(p0)
                continue
            }
            val lo = min(p0.y, p1.y)
            val hi = max(p0.y, p1.y)
            out.add(p0)
            for (s in 1 until subdivisions) {
                val t = s.toDouble() / subdivisions.toDouble()
                val t2 = t * t
                val t3 = t2 * t
                val h00 = 2.0 * t3 - 3.0 * t2 + 1.0
                val h10 = t3 - 2.0 * t2 + t
                val h01 = -2.0 * t3 + 3.0 * t2
                val h11 = t3 - t2
                val y = (h00 * p0.y + h10 * h * m[i] + h01 * p1.y + h11 * h * m[i + 1]).coerceIn(lo, hi)
                out.add(ChartPoint(p0.x + t * h, y))
            }
        }
        out.add(run.last())
    }
}
