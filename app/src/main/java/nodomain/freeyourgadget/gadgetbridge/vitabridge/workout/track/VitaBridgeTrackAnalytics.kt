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
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin
import kotlin.math.sqrt

data class TrackSample(
    val lat: Double,
    val lon: Double,
    val elevationMeters: Double? = null,
    val timestampMs: Long? = null,
    val heartRateBpm: Int? = null,
    val cadenceSpm: Int? = null,
    val speedMps: Float? = null,
)

data class KmSplit(
    val index: Int,
    val distanceMeters: Double,
    val durationSeconds: Int,
    val paceSecPerKm: Int,
    val avgHeartRateBpm: Int?,
    val elevationDeltaMeters: Double?,
    val isPartial: Boolean,
)

data class TrackSummary(
    val rawPointCount: Int,
    val validPoints: List<TrackSample>,
    val simplifiedPoints: List<TrackSample>,
    val totalDistanceMeters: Double,
    val movingDurationSeconds: Int,
    val avgPaceSecPerKm: Int?,
    val bestKmPaceSecPerKm: Int?,
    val elevationGainMeters: Double,
    val elevationLossMeters: Double,
    val avgCadenceSpm: Int?,
    val splits: List<KmSplit>,
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double,
    val kmMarkerIndices: List<Pair<Int, TrackSample>> = emptyList(),
)

/**
 * Pure-Kotlin GPS track analytics engine.
 * Zero Android framework imports so all calculations are fast and deterministically unit-testable.
 */
object VitaBridgeTrackAnalytics {

    private const val EARTH_RADIUS_METERS = 6_371_000.0
    private const val MAX_SPEED_CYCLING_MPS = 40.0
    private const val MAX_SPEED_DEFAULT_MPS = 18.0
    private const val PAUSE_GAP_MS = 30_000L
    private const val PAUSE_MAX_DISPLACEMENT_METERS = 15.0
    private const val ELEVATION_DEADBAND_METERS = 3.0
    private const val SPLIT_DISTANCE_METERS = 1_000.0
    private const val MIN_PARTIAL_SPLIT_METERS = 100.0
    private const val MAX_SIMPLIFIED_POINTS = 240
    private const val METERS_PER_DEGREE_LAT = 111_320.0

    fun haversineMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        if (lat1 == lat2 && lon1 == lon2) return 0.0
        val phi1 = Math.toRadians(lat1)
        val phi2 = Math.toRadians(lat2)
        val dPhi = Math.toRadians(lat2 - lat1)
        val dLambda = Math.toRadians(lon2 - lon1)
        val sinHalfPhi = sin(dPhi * 0.5)
        val sinHalfLambda = sin(dLambda * 0.5)
        val a = (sinHalfPhi * sinHalfPhi + cos(phi1) * cos(phi2) * sinHalfLambda * sinHalfLambda)
            .coerceIn(0.0, 1.0)
        val c = 2.0 * asin(sqrt(a))
        return EARTH_RADIUS_METERS * c
    }

    fun formatPace(secPerKm: Int): String {
        if (secPerKm <= 0) return "--"
        val mins = secPerKm / 60
        val secs = secPerKm % 60
        return "$mins'${secs.toString().padStart(2, '0')}\""
    }

    fun analyze(
        samples: List<TrackSample>,
        category: WorkoutCategory = WorkoutCategory.RUNNING,
    ): TrackSummary? {
        if (samples.isEmpty()) return null

        val coordValid = samples.mapNotNull { sanitizeSample(it) }
        if (coordValid.isEmpty()) return null

        val maxSpeedMps = when (category) {
            WorkoutCategory.CYCLING -> MAX_SPEED_CYCLING_MPS
            else -> MAX_SPEED_DEFAULT_MPS
        }
        val validPoints = filterTeleportGlitches(coordValid, maxSpeedMps)
        if (validPoints.isEmpty()) return null

        var minLat = Double.POSITIVE_INFINITY
        var maxLat = Double.NEGATIVE_INFINITY
        var minLon = Double.POSITIVE_INFINITY
        var maxLon = Double.NEGATIVE_INFINITY
        for (p in validPoints) {
            if (p.lat < minLat) minLat = p.lat
            if (p.lat > maxLat) maxLat = p.lat
            if (p.lon < minLon) minLon = p.lon
            if (p.lon > maxLon) maxLon = p.lon
        }

        val cadences = validPoints.mapNotNull { it.cadenceSpm?.takeIf { c -> c > 0 } }
        val avgCadenceSpm = if (cadences.isEmpty()) null else cadences.average().roundToInt()

        if (validPoints.size == 1) {
            return TrackSummary(
                rawPointCount = samples.size,
                validPoints = validPoints,
                simplifiedPoints = validPoints,
                totalDistanceMeters = 0.0,
                movingDurationSeconds = 0,
                avgPaceSecPerKm = null,
                bestKmPaceSecPerKm = null,
                elevationGainMeters = 0.0,
                elevationLossMeters = 0.0,
                avgCadenceSpm = avgCadenceSpm,
                splits = emptyList(),
                minLat = minLat,
                maxLat = maxLat,
                minLon = minLon,
                maxLon = maxLon,
                kmMarkerIndices = emptyList(),
            )
        }

        val (elevationGain, elevationLoss) = computeElevationGainLoss(validPoints)
        val splitMetrics = computeDistanceDurationAndSplits(validPoints)

        val movingDurationSeconds = (splitMetrics.movingDurationMs / 1000.0).roundToInt()
        val avgPaceSecPerKm = if (
            splitMetrics.totalDistanceMeters >= 10.0 &&
            splitMetrics.movingDurationMs > 0.0
        ) {
            ((splitMetrics.movingDurationMs / 1000.0) / (splitMetrics.totalDistanceMeters / 1000.0))
                .roundToInt()
                .takeIf { it > 0 }
        } else {
            null
        }
        val bestKmPaceSecPerKm = splitMetrics.splits
            .filter { !it.isPartial && it.paceSecPerKm > 0 }
            .minOfOrNull { it.paceSecPerKm }

        val simplifiedPoints = simplifyTrack(validPoints, MAX_SIMPLIFIED_POINTS)

        return TrackSummary(
            rawPointCount = samples.size,
            validPoints = validPoints,
            simplifiedPoints = simplifiedPoints,
            totalDistanceMeters = splitMetrics.totalDistanceMeters,
            movingDurationSeconds = movingDurationSeconds,
            avgPaceSecPerKm = avgPaceSecPerKm,
            bestKmPaceSecPerKm = bestKmPaceSecPerKm,
            elevationGainMeters = elevationGain,
            elevationLossMeters = elevationLoss,
            avgCadenceSpm = avgCadenceSpm,
            splits = splitMetrics.splits,
            minLat = minLat,
            maxLat = maxLat,
            minLon = minLon,
            maxLon = maxLon,
            kmMarkerIndices = splitMetrics.kmMarkers,
        )
    }

    private fun sanitizeSample(sample: TrackSample): TrackSample? {
        if (!sample.lat.isFinite() || !sample.lon.isFinite()) return null
        if (sample.lat !in -90.0..90.0 || sample.lon !in -180.0..180.0) return null
        if (sample.lat == 0.0 && sample.lon == 0.0) return null
        return sample.copy(
            elevationMeters = sample.elevationMeters?.takeIf { it.isFinite() },
            heartRateBpm = sample.heartRateBpm?.takeIf { it in 30..240 },
            cadenceSpm = sample.cadenceSpm?.takeIf { it > 0 },
            speedMps = sample.speedMps?.takeIf { it.isFinite() && it >= 0f },
        )
    }

    private fun filterTeleportGlitches(
        points: List<TrackSample>,
        maxSpeedMps: Double,
    ): List<TrackSample> {
        if (points.size <= 1) return points

        // Guard against a cold-start glitch on the very first sample.
        var startIndex = 0
        if (points.size >= 3 &&
            isTeleport(points[0], points[1], maxSpeedMps) &&
            !isTeleport(points[1], points[2], maxSpeedMps) &&
            isTeleport(points[0], points[2], maxSpeedMps)
        ) {
            startIndex = 1
        }

        val cleaned = ArrayList<TrackSample>(points.size)
        cleaned.add(points[startIndex])
        for (i in (startIndex + 1) until points.size) {
            val prev = cleaned.last()
            val candidate = points[i]
            if (!isTeleport(prev, candidate, maxSpeedMps)) {
                cleaned.add(candidate)
            }
        }
        return cleaned
    }

    private fun isTeleport(a: TrackSample, b: TrackSample, maxSpeedMps: Double): Boolean {
        val t1 = a.timestampMs ?: return false
        val t2 = b.timestampMs ?: return false
        val dtMs = t2 - t1
        val dist = haversineMeters(a.lat, a.lon, b.lat, b.lon)
        if (dtMs <= 0L) {
            return dist > maxSpeedMps
        }
        val speed = dist / (dtMs / 1000.0)
        return speed > maxSpeedMps
    }

    private fun computeElevationGainLoss(points: List<TrackSample>): Pair<Double, Double> {
        var gain = 0.0
        var loss = 0.0
        var anchor: Double? = null
        for (p in points) {
            val ele = p.elevationMeters ?: continue
            if (anchor == null) {
                anchor = ele
                continue
            }
            val delta = ele - anchor
            if (delta >= ELEVATION_DEADBAND_METERS) {
                gain += delta
                anchor = ele
            } else if (delta <= -ELEVATION_DEADBAND_METERS) {
                loss += -delta
                anchor = ele
            }
        }
        return gain to loss
    }

    private data class SplitComputationResult(
        val totalDistanceMeters: Double,
        val movingDurationMs: Double,
        val splits: List<KmSplit>,
        val kmMarkers: List<Pair<Int, TrackSample>>,
    )

    private fun computeDistanceDurationAndSplits(points: List<TrackSample>): SplitComputationResult {
        val splits = mutableListOf<KmSplit>()
        val kmMarkers = mutableListOf<Pair<Int, TrackSample>>()

        var totalDistance = 0.0
        var movingDurationMs = 0.0

        var splitIndex = 1
        var nextKmTarget = SPLIT_DISTANCE_METERS
        var splitStartDist = 0.0
        var splitDurMs = 0.0
        var splitHasTime = false
        val splitHrs = mutableListOf<Int>()
        var splitStartEle: Double? = points.first().elevationMeters
        var splitLastEle: Double? = points.first().elevationMeters

        points.first().heartRateBpm?.let { splitHrs.add(it) }

        for (i in 1 until points.size) {
            val prev = points[i - 1]
            val curr = points[i]
            val segDist = haversineMeters(prev.lat, prev.lon, curr.lat, curr.lon)
            val segActiveDurMs = computeSegmentActiveDurationMs(prev, curr, segDist)

            val segStartDist = totalDistance
            val segEndDist = segStartDist + segDist
            var cursorDist = segStartDist
            var cursorFraction = 0.0
            var currHrConsumed = false

            while (segDist > 0.0 && segEndDist >= nextKmTarget) {
                val crossFraction = ((nextKmTarget - segStartDist) / segDist).coerceIn(0.0, 1.0)
                val fractionDelta = (crossFraction - cursorFraction).coerceAtLeast(0.0)
                if (segActiveDurMs != null) {
                    splitDurMs += segActiveDurMs * fractionDelta
                    movingDurationMs += segActiveDurMs * fractionDelta
                    splitHasTime = true
                }
                if (!currHrConsumed && (segEndDist - nextKmTarget) <= segDist * 0.5) {
                    curr.heartRateBpm?.let { splitHrs.add(it) }
                    currHrConsumed = true
                }

                val marker = interpolateSample(prev, curr, crossFraction)
                kmMarkers.add(splitIndex to marker)

                val endEle = marker.elevationMeters ?: splitLastEle
                val eleDelta = if (splitStartEle != null && endEle != null) endEle - splitStartEle else null
                val splitDist = nextKmTarget - splitStartDist
                val durSec = if (splitHasTime) (splitDurMs / 1000.0).roundToInt() else 0
                val pace = if (splitHasTime && splitDurMs > 0.0) {
                    computePaceSecPerKm(splitDist, splitDurMs)
                } else {
                    0
                }
                splits.add(
                    KmSplit(
                        index = splitIndex,
                        distanceMeters = splitDist,
                        durationSeconds = durSec,
                        paceSecPerKm = pace,
                        avgHeartRateBpm = if (splitHrs.isEmpty()) null else splitHrs.average().roundToInt(),
                        elevationDeltaMeters = eleDelta,
                        isPartial = false,
                    )
                )

                splitIndex += 1
                splitStartDist = nextKmTarget
                nextKmTarget = splitIndex * SPLIT_DISTANCE_METERS
                splitDurMs = 0.0
                splitHasTime = false
                splitHrs.clear()
                splitStartEle = marker.elevationMeters ?: curr.elevationMeters ?: endEle
                splitLastEle = splitStartEle
                cursorDist = splitStartDist
                cursorFraction = crossFraction
            }

            val remainingFraction = (1.0 - cursorFraction).coerceAtLeast(0.0)
            if (segActiveDurMs != null) {
                splitDurMs += segActiveDurMs * remainingFraction
                movingDurationMs += segActiveDurMs * remainingFraction
                splitHasTime = true
            }
            if (curr.elevationMeters != null) {
                if (splitStartEle == null) splitStartEle = curr.elevationMeters
                splitLastEle = curr.elevationMeters
            }
            if (!currHrConsumed) {
                curr.heartRateBpm?.let { splitHrs.add(it) }
            }

            totalDistance = segEndDist
        }

        val trailingDist = totalDistance - splitStartDist
        if (trailingDist >= MIN_PARTIAL_SPLIT_METERS) {
            val eleDelta = if (splitStartEle != null && splitLastEle != null) splitLastEle - splitStartEle else null
            val durSec = if (splitHasTime) (splitDurMs / 1000.0).roundToInt() else 0
            val pace = if (splitHasTime && splitDurMs > 0.0) {
                computePaceSecPerKm(trailingDist, splitDurMs)
            } else {
                0
            }
            splits.add(
                KmSplit(
                    index = splitIndex,
                    distanceMeters = trailingDist,
                    durationSeconds = durSec,
                    paceSecPerKm = pace,
                    avgHeartRateBpm = if (splitHrs.isEmpty()) null else splitHrs.average().roundToInt(),
                    elevationDeltaMeters = eleDelta,
                    isPartial = true,
                )
            )
        }

        return SplitComputationResult(
            totalDistanceMeters = totalDistance,
            movingDurationMs = movingDurationMs,
            splits = splits,
            kmMarkers = kmMarkers,
        )
    }

    private fun computeSegmentActiveDurationMs(
        prev: TrackSample,
        curr: TrackSample,
        segDistMeters: Double,
    ): Double? {
        val t1 = prev.timestampMs ?: return null
        val t2 = curr.timestampMs ?: return null
        if (t2 < t1) return null
        val rawGap = t2 - t1
        if (rawGap > PAUSE_GAP_MS && segDistMeters < PAUSE_MAX_DISPLACEMENT_METERS) {
            return 0.0
        }
        return rawGap.toDouble()
    }

    private fun computePaceSecPerKm(distanceMeters: Double, durationMs: Double): Int {
        if (distanceMeters <= 0.0 || durationMs <= 0.0) return 0
        return ((durationMs / 1000.0) / (distanceMeters / 1000.0)).roundToInt()
    }

    private fun interpolateSample(prev: TrackSample, curr: TrackSample, f: Double): TrackSample {
        val lat = prev.lat + (curr.lat - prev.lat) * f
        val lon = prev.lon + (curr.lon - prev.lon) * f
        val ele = if (prev.elevationMeters != null && curr.elevationMeters != null) {
            prev.elevationMeters + (curr.elevationMeters - prev.elevationMeters) * f
        } else {
            curr.elevationMeters ?: prev.elevationMeters
        }
        val ts = if (prev.timestampMs != null && curr.timestampMs != null) {
            prev.timestampMs + ((curr.timestampMs - prev.timestampMs) * f).roundToLong()
        } else {
            null
        }
        return TrackSample(
            lat = lat,
            lon = lon,
            elevationMeters = ele,
            timestampMs = ts,
            heartRateBpm = curr.heartRateBpm ?: prev.heartRateBpm,
            cadenceSpm = curr.cadenceSpm ?: prev.cadenceSpm,
            speedMps = curr.speedMps ?: prev.speedMps,
        )
    }

    /**
     * Trims the first and last [trimMeters] along cumulative haversine distance to conceal
     * start/end locations (e.g. home/office). Returns an empty list if the track is shorter
     * than `2 * trimMeters`.
     */
    fun trimRouteEndpoints(
        points: List<TrackSample>,
        trimMeters: Double = 200.0,
    ): List<TrackSample> {
        if (trimMeters <= 0.0) return points
        if (points.size < 2) return emptyList()

        val cum = DoubleArray(points.size)
        for (i in 1 until points.size) {
            cum[i] = cum[i - 1] + haversineMeters(
                points[i - 1].lat,
                points[i - 1].lon,
                points[i].lat,
                points[i].lon,
            )
        }
        val total = cum.last()
        val startTarget = trimMeters
        val endTarget = total - trimMeters
        if (endTarget <= startTarget) return emptyList()

        val trimmed = ArrayList<TrackSample>(points.size)
        var addedStart = false
        for (i in 1 until points.size) {
            val dPrev = cum[i - 1]
            val dCurr = cum[i]
            val seg = dCurr - dPrev
            if (!addedStart && dCurr >= startTarget) {
                if (dPrev == startTarget) {
                    trimmed.add(points[i - 1])
                } else if (dCurr == startTarget || seg <= 1e-9) {
                    trimmed.add(points[i])
                } else {
                    val f = ((startTarget - dPrev) / seg).coerceIn(0.0, 1.0)
                    trimmed.add(interpolateSample(points[i - 1], points[i], f))
                }
                addedStart = true
            }
            if (!addedStart) continue
            if (dCurr < endTarget) {
                val last = trimmed.lastOrNull()
                if (last == null || last.lat != points[i].lat || last.lon != points[i].lon || last.timestampMs != points[i].timestampMs) {
                    trimmed.add(points[i])
                }
            } else {
                if (dCurr == endTarget || seg <= 1e-9) {
                    val last = trimmed.lastOrNull()
                    if (last == null || last.lat != points[i].lat || last.lon != points[i].lon || last.timestampMs != points[i].timestampMs) {
                        trimmed.add(points[i])
                    }
                } else if (dPrev < endTarget) {
                    val f = ((endTarget - dPrev) / seg).coerceIn(0.0, 1.0)
                    trimmed.add(interpolateSample(points[i - 1], points[i], f))
                }
                break
            }
        }
        return if (trimmed.size >= 2) trimmed else emptyList()
    }

    fun simplifyTrack(points: List<TrackSample>, maxPoints: Int): List<TrackSample> {
        if (points.size <= maxPoints) return points
        if (maxPoints <= 2) return listOf(points.first(), points.last())

        val midLat = points.map { it.lat }.average()
        val lonScale = cos(Math.toRadians(midLat)).coerceAtLeast(0.05)
        val xs = DoubleArray(points.size) { i -> points[i].lon * METERS_PER_DEGREE_LAT * lonScale }
        val ys = DoubleArray(points.size) { i -> points[i].lat * METERS_PER_DEGREE_LAT }

        var minX = Double.POSITIVE_INFINITY
        var maxX = Double.NEGATIVE_INFINITY
        var minY = Double.POSITIVE_INFINITY
        var maxY = Double.NEGATIVE_INFINITY
        for (i in points.indices) {
            if (xs[i] < minX) minX = xs[i]
            if (xs[i] > maxX) maxX = xs[i]
            if (ys[i] < minY) minY = ys[i]
            if (ys[i] > maxY) maxY = ys[i]
        }
        val diagMeters = max(1.0, hypot(maxX - minX, maxY - minY))

        // Binary search the smallest tolerance that fits within maxPoints.
        var low = 0.0
        var high = diagMeters
        var bestKeep = douglasPeuckerMask(xs, ys, 0.5)
        if (countTrue(bestKeep) > maxPoints) {
            repeat(28) {
                val mid = (low + high) * 0.5
                val mask = douglasPeuckerMask(xs, ys, mid)
                if (countTrue(mask) <= maxPoints) {
                    bestKeep = mask
                    high = mid
                } else {
                    low = mid
                }
            }
            if (countTrue(bestKeep) > maxPoints) {
                bestKeep = douglasPeuckerMask(xs, ys, high + 1.0)
            }
        }

        val simplified = ArrayList<TrackSample>(minOf(maxPoints, points.size))
        for (i in points.indices) {
            if (bestKeep[i]) simplified.add(points[i])
        }
        if (simplified.size > maxPoints) {
            // Fallback uniform thinning preserving first and last in case of degenerate ties.
            val step = (simplified.size - 1).toDouble() / (maxPoints - 1).toDouble()
            return (0 until maxPoints).map { idx ->
                val src = if (idx == maxPoints - 1) simplified.lastIndex else (idx * step).roundToInt()
                simplified[src.coerceIn(0, simplified.lastIndex)]
            }
        }
        return simplified
    }

    private fun douglasPeuckerMask(xs: DoubleArray, ys: DoubleArray, epsilon: Double): BooleanArray {
        val n = xs.size
        val keep = BooleanArray(n)
        keep[0] = true
        keep[n - 1] = true

        val stackStart = IntArray(n)
        val stackEnd = IntArray(n)
        var sp = 0
        stackStart[sp] = 0
        stackEnd[sp] = n - 1
        sp++

        while (sp > 0) {
            sp--
            val start = stackStart[sp]
            val end = stackEnd[sp]
            if (end - start <= 1) continue

            val ax = xs[start]
            val ay = ys[start]
            val bx = xs[end]
            val by = ys[end]
            val dx = bx - ax
            val dy = by - ay
            val segLenSq = dx * dx + dy * dy

            var maxDist = -1.0
            var maxIdx = -1
            for (i in (start + 1) until end) {
                val dist = if (segLenSq <= 1e-12) {
                    hypot(xs[i] - ax, ys[i] - ay)
                } else {
                    abs(dy * xs[i] - dx * ys[i] + bx * ay - by * ax) / sqrt(segLenSq)
                }
                if (dist > maxDist) {
                    maxDist = dist
                    maxIdx = i
                }
            }

            if (maxIdx != -1 && maxDist > epsilon) {
                keep[maxIdx] = true
                stackStart[sp] = start
                stackEnd[sp] = maxIdx
                sp++
                stackStart[sp] = maxIdx
                stackEnd[sp] = end
                sp++
            }
        }
        return keep
    }

    private fun countTrue(mask: BooleanArray): Int {
        var count = 0
        for (b in mask) if (b) count++
        return count
    }
}
