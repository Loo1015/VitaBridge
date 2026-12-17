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

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummary
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummaryDao
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySummaryEntries
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectClientProvider
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.VendorWorkoutSportResolver
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.VitaBridgeImportedHistoryArbiter
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.VitaBridgeImportedHistoryDb
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.ingest.VitaBridgeImportedWorkoutStore
import org.slf4j.LoggerFactory
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.Date
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class WorkoutCategory {
    STRENGTH,
    RUNNING,
    CYCLING,
    WALKING,
    SWIMMING,
    OTHER
}

data class WorkoutHrPoint(
    val timeMs: Long,
    val bpm: Int,
    val sourceLabel: String,
    val isBandOrigin: Boolean
)

data class WorkoutSegmentSummary(
    val label: String,
    val repetitions: Int,
    val startTimeMs: Long,
    val endTimeMs: Long
) : java.io.Serializable

data class WorkoutRawItem(
    val id: String,
    val title: String,
    val category: WorkoutCategory,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val sourcePackage: String?,
    val sourceLabel: String,
    val isLocalDb: Boolean,
    val localSummaryId: Long? = null,
    val localDeviceAddress: String? = null,
    val avgHeartRate: Int? = null,
    val maxHeartRate: Int? = null,
    val hrSeries: List<Float> = emptyList(),
    val activeCaloriesKcal: Int? = null,
    val distanceMeters: Double? = null,
    val avgSpeedMps: Double? = null,
    val elevationGainMeters: Double? = null,
    val notes: String? = null,
    val segments: List<WorkoutSegmentSummary> = emptyList(),
    val hcRecordId: String? = null,
    val importedTrackPath: String? = null,
    val avgCadenceSpm: Int? = null,
    val hrSampleCount: Int = hrSeries.size
)

data class UnifiedWorkout(
    val id: String,
    val title: String,
    val category: WorkoutCategory,
    val startTimeMs: Long,
    val endTimeMs: Long,
    val durationMinutes: Int,
    val sourcePackage: String?,
    val sourceLabel: String,
    val isLocalDb: Boolean,
    val localSummaryId: Long?,
    val localDeviceAddress: String?,
    val mergedSourceCount: Int,
    val avgHeartRate: Int?,
    val maxHeartRate: Int?,
    val hrSeries: List<Float>,
    val hrSourceLabel: String?,
    val hrLinkedByTimeWindow: Boolean,
    val activeCaloriesKcal: Int?,
    val distanceMeters: Double?,
    val avgSpeedMps: Double?,
    val elevationGainMeters: Double?,
    val notes: String? = null,
    val segments: List<WorkoutSegmentSummary> = emptyList(),
    val notesSourcePackage: String? = sourcePackage,
    val hcRecordId: String? = null,
    val importedTrackPath: String? = null,
    val avgCadenceSpm: Int? = null,
    val hrSampleCount: Int = hrSeries.size
) : java.io.Serializable

data class WeeklyDayBar(
    val date: LocalDate,
    val dayOfWeek: DayOfWeek,
    val durationMinutes: Int,
    val dominantCategory: WorkoutCategory?
)

data class WeeklyWorkoutStats(
    val weekStart: LocalDate,
    val weekEnd: LocalDate,
    val sessionCount: Int,
    val totalMinutes: Int,
    val totalCaloriesKcal: Int,
    val totalDistanceKm: Double,
    val dailyBars: List<WeeklyDayBar>,
    val avgHeartRateBpm: Int? = null,
    val prevWeekWorkouts: Int = 0,
    val prevWeekMinutes: Int = 0,
    val prevWeekCalories: Int = 0
) {
    /** Null when no previous-week baseline exists, so first-week users never see a misleading delta. */
    val deltaWorkouts: Int? get() = if (prevWeekWorkouts == 0) null else sessionCount - prevWeekWorkouts
    val deltaMinutes: Int? get() = if (prevWeekWorkouts == 0) null else totalMinutes - prevWeekMinutes
    val deltaCalories: Int? get() = if (prevWeekWorkouts == 0) null else totalCaloriesKcal - prevWeekCalories
}

data class AssembledWorkoutsResult(
    val workouts: List<UnifiedWorkout>,
    val weeklyStats: WeeklyWorkoutStats,
    val canReadExerciseSessions: Boolean = false
)

/**
 * Unifies local Gadgetbridge workouts and Health Connect ExerciseSessionRecords.
 * Strictly renders Health Connect standard fields and dynamic dataOrigin source badges:
 * - Deduplicates self-written HC copies against local DB and locally imported entries
 * - Merges overlapping workouts (>= 60% overlap with compatible category), keeping GPS tracks and denser HR
 * - Correlates band HeartRateRecords by time window for external sessions without HR
 * - Aggregates weekly totals and 7-day Mon-Sun workout visual bars
 */
object VitaBridgeWorkoutAssembler {
    private val LOG = LoggerFactory.getLogger(VitaBridgeWorkoutAssembler::class.java)
    const val VENDOR_MIGRATION_SOURCE_PREFIX = "vitabridge.migration."
    internal const val MERGE_OVERLAP_THRESHOLD = 0.60
    private const val SELF_DEDUP_OVERLAP_THRESHOLD = 0.50
    private const val MAX_SERIES_POINTS = 48
    // Suppress incidental movement up to the 0.02 km reported for indoor strength workouts.
    private const val MIN_STRENGTH_DISTANCE_METERS = 25.0

    fun assemble(
        localItems: List<WorkoutRawItem>,
        hcItems: List<WorkoutRawItem>,
        hrPoints: List<WorkoutHrPoint>,
        ownPackages: Set<String> = emptySet(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        weekReferenceDate: LocalDate = LocalDate.now(zoneId),
        loadLocalHeartRates: (List<LongRange>) -> List<WorkoutHrPoint> = { emptyList() },
        importedItems: List<WorkoutRawItem> = emptyList(),
        vendorMigratedItems: List<WorkoutRawItem> = emptyList(),
    ): AssembledWorkoutsResult {
        val merged = mutableListOf<MutableUnified>()

        // 1. Seed with local DB workouts (canonical for band-recorded workouts)
        for (item in localItems.sortedByDescending { it.startTimeMs }) {
            merged.add(MutableUnified.from(withoutIncidentalStrengthDistance(item)))
        }

        // 2a. Merge locally imported GPX/FIT workouts (>= 60% overlap with compatible category)
        for (item in importedItems.sortedByDescending { it.startTimeMs }) {
            val imported = withoutIncidentalStrengthDistance(item)
            val match = merged.firstOrNull { existing ->
                val overlap = overlapRatio(existing.startTimeMs, existing.endTimeMs, imported.startTimeMs, imported.endTimeMs)
                overlap >= MERGE_OVERLAP_THRESHOLD && categoriesCompatible(existing.category, imported.category)
            }
            if (match != null) {
                mergeWorkoutInto(match, imported, isSelfOrigin = false)
            } else {
                merged.add(MutableUnified.from(imported))
            }
        }

        // 2b. Process Health Connect sessions with self-dedup + >=60% cross-source merge
        for (item in hcItems.sortedByDescending { it.startTimeMs }) {
            val hc = withoutIncidentalStrengthDistance(item)
            val isSelfOrigin = hc.sourcePackage != null && (
                hc.sourcePackage in ownPackages ||
                    hc.sourcePackage.startsWith("nodomain.freeyourgadget.")
                )

            val match = merged.firstOrNull { existing ->
                val overlap = overlapRatio(existing.startTimeMs, existing.endTimeMs, hc.startTimeMs, hc.endTimeMs)
                if (isSelfOrigin && (existing.isLocalDb || existing.importedTrackPath != null)) {
                    overlap >= SELF_DEDUP_OVERLAP_THRESHOLD
                } else {
                    overlap >= MERGE_OVERLAP_THRESHOLD && categoriesCompatible(existing.category, hc.category)
                }
            }

            if (match != null) {
                mergeWorkoutInto(match, hc, isSelfOrigin = isSelfOrigin)
            } else {
                merged.add(MutableUnified.from(hc))
            }
        }

        // 2c. Vendor-migrated historical workouts (fallback when not already covered by local DB, GPX/FIT, or HC)
        for (item in vendorMigratedItems.sortedByDescending { it.startTimeMs }) {
            val migrated = withoutIncidentalStrengthDistance(item)
            val alreadyCovered = merged.any { existing ->
                val overlap = overlapRatio(existing.startTimeMs, existing.endTimeMs, migrated.startTimeMs, migrated.endTimeMs)
                overlap >= MERGE_OVERLAP_THRESHOLD && categoriesCompatible(existing.category, migrated.category)
            }
            if (!alreadyCovered) {
                merged.add(MutableUnified.from(migrated))
            }
        }

        // 3. Cross-device HR time-window correlation for sessions missing HR series
        val sortedHr = hrPoints.filter { it.bpm in 30..240 }.sortedBy { it.timeMs }
        val missingHr = merged.filter { workout ->
            (workout.avgHeartRate == null || workout.hrSeries.isEmpty()) &&
                !linkHeartRate(workout, sortedHr)
        }
        if (missingHr.isNotEmpty()) {
            // Device samples may never have been exported to Health Connect.
            val windows = mergeHeartRateWindows(missingHr.map { it.startTimeMs..it.endTimeMs }, Long.MAX_VALUE)
            val localHr = loadLocalHeartRates(windows).sortedBy { it.timeMs }
            missingHr.forEach { linkHeartRate(it, localHr, singleSource = true) }
        }

        val finalList = merged
            .map { it.toUnified() }
            .sortedByDescending { it.startTimeMs }

        val stats = computeWeeklyStats(finalList, zoneId, weekReferenceDate)
        return AssembledWorkoutsResult(workouts = finalList, weeklyStats = stats)
    }

    private fun mergeWorkoutInto(match: MutableUnified, incoming: WorkoutRawItem, isSelfOrigin: Boolean) {
        // Only count as merged multi-source when from a distinct non-self origin
        if (!isSelfOrigin && incoming.sourcePackage != match.sourcePackage) {
            match.mergedSourceCount += 1
        }

        val incomingHasImportedTrack = !incoming.importedTrackPath.isNullOrBlank()
        val matchHasImportedTrack = !match.importedTrackPath.isNullOrBlank()

        // Track/Distance/Pace backbone: prefer an explicit imported GPS track over step-estimated metrics
        if (incomingHasImportedTrack && !matchHasImportedTrack) {
            match.importedTrackPath = incoming.importedTrackPath
            incoming.distanceMeters?.let { match.distanceMeters = it }
            incoming.avgSpeedMps?.let { match.avgSpeedMps = it }
            incoming.elevationGainMeters?.let { match.elevationGainMeters = it }
            if (match.avgCadenceSpm == null && incoming.avgCadenceSpm != null) {
                match.avgCadenceSpm = incoming.avgCadenceSpm
            }
        } else {
            if (match.distanceMeters == null && incoming.distanceMeters != null) {
                match.distanceMeters = incoming.distanceMeters
            }
            if (match.avgSpeedMps == null && incoming.avgSpeedMps != null) {
                match.avgSpeedMps = incoming.avgSpeedMps
            }
            if (match.elevationGainMeters == null && incoming.elevationGainMeters != null) {
                match.elevationGainMeters = incoming.elevationGainMeters
            }
            if (match.importedTrackPath == null && incoming.importedTrackPath != null) {
                match.importedTrackPath = incoming.importedTrackPath
            }
            if (match.avgCadenceSpm == null && incoming.avgCadenceSpm != null) {
                match.avgCadenceSpm = incoming.avgCadenceSpm
            }
        }

        if ((match.activeCaloriesKcal == null || match.activeCaloriesKcal == 0) && incoming.activeCaloriesKcal != null) {
            match.activeCaloriesKcal = incoming.activeCaloriesKcal
        }
        if (match.notes.isNullOrBlank() && !incoming.notes.isNullOrBlank()) {
            match.notes = incoming.notes
            match.notesSourcePackage = incoming.sourcePackage
        }
        if (match.segments.isEmpty() && incoming.segments.isNotEmpty()) {
            match.segments = incoming.segments
        }
        if (match.hcRecordId == null && incoming.hcRecordId != null) {
            match.hcRecordId = incoming.hcRecordId
        }

        // HR stream selection: preserve whichever stream has higher sampling density (samples/min)
        if (shouldPreferIncomingHr(match, incoming)) {
            val prevAvg = match.avgHeartRate
            val prevMax = match.maxHeartRate
            match.avgHeartRate = incoming.avgHeartRate ?: prevAvg
            match.maxHeartRate = incoming.maxHeartRate ?: prevMax
            if (incoming.hrSeries.isNotEmpty()) {
                match.hrSeries = incoming.hrSeries
            }
            match.hrSampleCount = maxOf(incoming.hrSampleCount, incoming.hrSeries.size)
            if (incoming.sourceLabel.isNotBlank() && incoming.sourceLabel != match.sourceLabel) {
                match.hrSourceLabel = incoming.sourceLabel
            }
        } else if (match.hrSourceLabel == null &&
            (match.avgHeartRate != null || match.hrSeries.isNotEmpty()) &&
            incomingHasImportedTrack &&
            incoming.sourceLabel.isNotBlank() &&
            incoming.sourceLabel != match.sourceLabel
        ) {
            match.hrSourceLabel = match.sourceLabel
        }
    }

    internal fun shouldPreferIncomingHr(current: MutableUnified, incoming: WorkoutRawItem): Boolean {
        val incCount = maxOf(incoming.hrSampleCount, incoming.hrSeries.size)
        val curCount = maxOf(current.hrSampleCount, current.hrSeries.size)
        val incHasScalar = incoming.avgHeartRate != null
        val curHasScalar = current.avgHeartRate != null

        if (incCount == 0 && !incHasScalar) return false
        if (curCount == 0 && !curHasScalar) return true
        if (incCount > 0 && curCount == 0) return true
        if (curCount > 0 && incCount == 0) return false

        val curDurMin = ((current.endTimeMs - current.startTimeMs) / 60_000.0).coerceAtLeast(1.0)
        val incDurMin = ((incoming.endTimeMs - incoming.startTimeMs) / 60_000.0).coerceAtLeast(1.0)
        val curDensity = curCount.toDouble() / curDurMin
        val incDensity = incCount.toDouble() / incDurMin

        if (abs(incDensity - curDensity) > 1e-6) {
            return incDensity > curDensity
        }
        if (incCount != curCount) return incCount > curCount
        if (incoming.hrSeries.size != current.hrSeries.size) {
            return incoming.hrSeries.size > current.hrSeries.size
        }
        return !curHasScalar && incHasScalar
    }

    private fun withoutIncidentalStrengthDistance(item: WorkoutRawItem): WorkoutRawItem =
        if (item.category == WorkoutCategory.STRENGTH &&
            item.distanceMeters != null && item.distanceMeters < MIN_STRENGTH_DISTANCE_METERS
        ) {
            item.copy(distanceMeters = null, avgSpeedMps = null)
        } else item

    private fun linkHeartRate(
        workout: MutableUnified,
        sortedSamples: List<WorkoutHrPoint>,
        singleSource: Boolean = false
    ): Boolean {
        val samples = sortedSamples.filter { it.timeMs in workout.startTimeMs..workout.endTimeMs }
        if (samples.isEmpty()) return false

        val bandSamples = samples.filter { it.isBandOrigin }
        val chosen = if (singleSource) {
            samples.groupBy { it.sourceLabel }.values.maxBy { it.size }
        } else if (bandSamples.size >= 3) bandSamples else samples
        val bpms = chosen.map { it.bpm }
        workout.avgHeartRate = workout.avgHeartRate ?: bpms.average().roundToInt()
        workout.maxHeartRate = workout.maxHeartRate ?: bpms.maxOrNull()
        if (workout.hrSeries.isEmpty()) {
            workout.hrSeries = downsample(bpms.map { it.toFloat() }, MAX_SERIES_POINTS)
        }
        val source = chosen.first().sourceLabel
        if (!workout.isLocalDb && source != workout.sourceLabel) {
            workout.hrSourceLabel = source
            workout.hrLinkedByTimeWindow = true
        }
        return true
    }

    fun fillMissingCalories(
        result: AssembledWorkoutsResult,
        profile: CalorieUserProfile,
        zoneId: ZoneId = ZoneId.systemDefault(),
        weekReferenceDate: LocalDate = LocalDate.now(zoneId)
    ): AssembledWorkoutsResult {
        val enriched = result.workouts.map { w ->
            if (w.activeCaloriesKcal != null && w.activeCaloriesKcal > 0) {
                w
            } else {
                w.copy(
                    activeCaloriesKcal = VitaBridgeCalorieEstimator.estimateWorkoutNetKcal(
                        category = w.category,
                        durationMinutes = w.durationMinutes,
                        avgHrBpm = w.avgHeartRate,
                        profile = profile
                    )
                )
            }
        }
        return result.copy(
            workouts = enriched,
            weeklyStats = computeWeeklyStats(enriched, zoneId, weekReferenceDate)
        )
    }

    fun computeWeeklyStats(
        workouts: List<UnifiedWorkout>,
        zoneId: ZoneId,
        referenceDate: LocalDate
    ): WeeklyWorkoutStats {
        val weekStart = referenceDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val weekEnd = weekStart.plusDays(6)

        val inWeek = workouts.filter { w ->
            val d = Instant.ofEpochMilli(w.startTimeMs).atZone(zoneId).toLocalDate()
            !d.isBefore(weekStart) && !d.isAfter(weekEnd)
        }
        val prevWeekStart = weekStart.minusDays(7)
        val inPrevWeek = workouts.filter { w ->
            val d = Instant.ofEpochMilli(w.startTimeMs).atZone(zoneId).toLocalDate()
            !d.isBefore(prevWeekStart) && d.isBefore(weekStart)
        }

        val dailyBars = (0..6).map { offset ->
            val date = weekStart.plusDays(offset.toLong())
            val dayItems = inWeek.filter {
                Instant.ofEpochMilli(it.startTimeMs).atZone(zoneId).toLocalDate() == date
            }
            val mins = dayItems.sumOf { it.durationMinutes }
            val dominant = dayItems
                .groupBy { it.category }
                .maxByOrNull { (_, list) -> list.sumOf { it.durationMinutes } }
                ?.key
            WeeklyDayBar(
                date = date,
                dayOfWeek = date.dayOfWeek,
                durationMinutes = mins,
                dominantCategory = dominant
            )
        }

        val hrs = inWeek.mapNotNull { it.avgHeartRate?.takeIf { hr -> hr > 0 } }
        val avgHr = if (hrs.isEmpty()) null else hrs.average().roundToInt()

        return WeeklyWorkoutStats(
            weekStart = weekStart,
            weekEnd = weekEnd,
            sessionCount = inWeek.size,
            totalMinutes = inWeek.sumOf { it.durationMinutes },
            totalCaloriesKcal = inWeek.sumOf { it.activeCaloriesKcal ?: 0 },
            totalDistanceKm = inWeek.sumOf { (it.distanceMeters ?: 0.0) / 1000.0 },
            dailyBars = dailyBars,
            avgHeartRateBpm = avgHr,
            prevWeekWorkouts = inPrevWeek.size,
            prevWeekMinutes = inPrevWeek.sumOf { it.durationMinutes },
            prevWeekCalories = inPrevWeek.sumOf { it.activeCaloriesKcal ?: 0 }
        )
    }

    fun overlapRatio(startA: Long, endA: Long, startB: Long, endB: Long): Double {
        val durA = (endA - startA).coerceAtLeast(1L)
        val durB = (endB - startB).coerceAtLeast(1L)
        val interStart = max(startA, startB)
        val interEnd = min(endA, endB)
        val overlap = (interEnd - interStart).coerceAtLeast(0L)
        val minDur = min(durA, durB).coerceAtLeast(1L)
        return overlap.toDouble() / minDur.toDouble()
    }

    fun categoriesCompatible(a: WorkoutCategory, b: WorkoutCategory): Boolean {
        if (a == b) return true
        return a == WorkoutCategory.OTHER || b == WorkoutCategory.OTHER
    }

    private fun downsample(values: List<Float>, maxPoints: Int): List<Float> {
        if (values.size <= maxPoints) return values
        val step = (values.size - 1).toDouble() / (maxPoints - 1).toDouble()
        return (0 until maxPoints).map { i ->
            val idx = (i * step).roundToInt().coerceIn(0, values.lastIndex)
            values[idx]
        }
    }

    /**
     * Resolves the query window [since, end) for workout loading:
     * - When [targetDay] is specified, queries strictly that calendar day up to [now].
     * - When [weekReferenceDate] is specified, queries from [lookbackDays] before that
     *   week's Monday through the end of Sunday (clamped at [now]).
     * - With neither date, keeps the rolling lookback used by the last-activity widget.
     */
    fun resolveQueryWindow(
        now: Instant,
        zoneId: ZoneId,
        weekReferenceDate: LocalDate?,
        lookbackDays: Int = 30,
        targetDay: LocalDate? = null
    ): Pair<Instant, Instant> {
        if (targetDay != null) {
            val since = targetDay.atStartOfDay(zoneId).toInstant()
            val end = minOf(targetDay.plusDays(1).atStartOfDay(zoneId).toInstant(), now)
            return since to end
        }
        val clampedLookback = lookbackDays.coerceIn(7, 90).toLong()
        if (weekReferenceDate == null) {
            return now.minusSeconds(clampedLookback * 86400L) to now
        }
        val weekStart = weekReferenceDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val weekEndExclusive = weekStart.plusDays(7).atStartOfDay(zoneId).toInstant()
        val end = minOf(weekEndExclusive, now)
        val since = weekStart.minusDays(clampedLookback).atStartOfDay(zoneId).toInstant()
        return since to end
    }

    /**
     * Returns all workouts intersecting `[date 00:00, date+1 00:00)` in [zoneId], including
     * midnight-crossing sessions that started the previous evening so per-hour energy allocation
     * and NEAT overlap deduction never drop post-midnight minutes.
     */
    internal fun workoutsOverlappingDay(
        workouts: List<UnifiedWorkout>,
        date: LocalDate,
        zoneId: ZoneId,
    ): List<UnifiedWorkout> {
        val dayStartMs = date.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val dayEndMs = date.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        return workouts.filter { it.endTimeMs > dayStartMs && it.startTimeMs < dayEndMs }
    }

    internal fun sessionMatchesWindow(
        sessionStart: Instant,
        sessionEnd: Instant,
        windowStart: Instant,
        windowEnd: Instant,
        includeOverlappingStart: Boolean,
    ): Boolean = if (includeOverlappingStart) {
        sessionEnd > windowStart && sessionStart < windowEnd
    } else {
        sessionStart >= windowStart && sessionStart < windowEnd
    }

    suspend fun loadUnifiedWorkouts(
        context: Context,
        lookbackDays: Int = 30,
        zoneId: ZoneId = ZoneId.systemDefault(),
        weekReferenceDate: LocalDate? = null,
        targetDay: LocalDate? = null,
        dateRange: ClosedRange<LocalDate>? = null,
        includeOverlappingStart: Boolean = false,
    ): AssembledWorkoutsResult = withContext(Dispatchers.IO) {
        val now = Instant.now()
        val statsReferenceDate = weekReferenceDate ?: now.atZone(zoneId).toLocalDate()
        val (since, end) = dateRange?.let {
            it.start.atStartOfDay(zoneId).toInstant() to
                minOf(now, it.endInclusive.plusDays(1).atStartOfDay(zoneId).toInstant())
        } ?: resolveQueryWindow(
            now = now,
            zoneId = zoneId,
            weekReferenceDate = weekReferenceDate,
            lookbackDays = lookbackDays,
            targetDay = targetDay
        )
        val localItems = if (since < end) {
            loadLocalWorkouts(context, since, end, includeOverlappingStart)
        } else emptyList()
        ensureActive()
        val importedItems = if (since < end) {
            loadImportedWorkouts(context, since, end).let { items ->
                if (includeOverlappingStart) items
                else {
                    val sinceMs = since.toEpochMilli()
                    val endMs = end.toEpochMilli()
                    items.filter { it.startTimeMs >= sinceMs && it.startTimeMs < endMs }
                }
            }
        } else emptyList()
        ensureActive()
        val vendorMigratedItems = if (since < end) {
            loadVendorMigratedWorkouts(context, since, end, includeOverlappingStart)
        } else emptyList()
        ensureActive()
        val healthConnect = if (since < end) {
            loadHealthConnectWorkouts(context, since, end, localItems, now, zoneId, includeOverlappingStart)
        } else {
            HealthConnectWorkouts()
        }
        ensureActive()
        val ownPkgs = setOf(
            context.packageName,
            "nodomain.freeyourgadget.gadgetbridge",
            "nodomain.freeyourgadget.vitabridge"
        )
        val assembled = assemble(
            localItems = localItems,
            hcItems = healthConnect.items,
            hrPoints = healthConnect.heartRates,
            ownPackages = ownPkgs,
            zoneId = zoneId,
            weekReferenceDate = statsReferenceDate,
            loadLocalHeartRates = ::readLocalHeartRates,
            importedItems = importedItems,
            vendorMigratedItems = vendorMigratedItems
        )
        val profile = VitaBridgeCalorieEstimator.loadUserProfile(context)
        fillMissingCalories(assembled, profile, zoneId, statsReferenceDate)
            .copy(canReadExerciseSessions = healthConnect.canReadExerciseSessions)
    }

    private fun readLocalHeartRates(windows: List<LongRange>): List<WorkoutHrPoint> {
        return try {
            val devices = GBApplication.app().deviceManager.devices
            GBApplication.acquireDbReadOnly().use { db ->
                devices.flatMap { device ->
                    val coordinator = device.deviceCoordinator
                    if (!coordinator.supportsHeartRateMeasurement(device)) return@flatMap emptyList()
                    try {
                        val provider = coordinator.getSampleProvider(device, db.daoSession)
                            ?: return@flatMap emptyList()
                        windows.flatMap { window ->
                            val from = Instant.ofEpochMilli(window.first).epochSecond.toInt()
                            val to = Instant.ofEpochMilli(window.last).epochSecond.toInt()
                            val samples = if (provider.hasHighResData()) {
                                provider.getAllActivitySamplesHighRes(from, to)
                            } else {
                                provider.getAllActivitySamples(from, to)
                            }
                            samples.mapNotNull { sample ->
                                val timeMs = sample.timestamp * 1_000L
                                if (timeMs in window && sample.heartRate in 30..240) {
                                    WorkoutHrPoint(timeMs, sample.heartRate, device.aliasOrName, isBandOrigin = true)
                                } else null
                            }
                        }
                    } catch (e: Exception) {
                        LOG.warn("Failed loading local workout heart rate for a device", e)
                        emptyList()
                    }
                }
            }
        } catch (e: Exception) {
            LOG.warn("Failed loading local workout heart rate", e)
            emptyList()
        }
    }

    private fun loadImportedWorkouts(context: Context, start: Instant, end: Instant): List<WorkoutRawItem> {
        return try {
            val fromMs = start.toEpochMilli()
            val toMs = end.toEpochMilli()
            VitaBridgeImportedWorkoutStore.listInRange(context, fromMs, toMs).map { rec ->
                WorkoutRawItem(
                    id = rec.id,
                    title = rec.title,
                    category = rec.category,
                    startTimeMs = rec.startTimeMs,
                    endTimeMs = rec.endTimeMs,
                    sourcePackage = "vitabridge.import.${rec.format}",
                    sourceLabel = rec.sourceLabel,
                    isLocalDb = false,
                    avgHeartRate = rec.avgHeartRate,
                    maxHeartRate = rec.maxHeartRate,
                    hrSeries = rec.hrSeries,
                    activeCaloriesKcal = rec.activeCaloriesKcal,
                    distanceMeters = rec.distanceMeters,
                    avgSpeedMps = rec.avgSpeedMps,
                    elevationGainMeters = rec.elevationGainMeters,
                    importedTrackPath = VitaBridgeImportedWorkoutStore.getTrackFile(context, rec).absolutePath,
                    avgCadenceSpm = rec.avgCadenceSpm,
                    hrSampleCount = rec.hrSampleCount
                )
            }
        } catch (e: Exception) {
            LOG.warn("Failed loading imported workouts", e)
            emptyList()
        }
    }

    private fun loadVendorMigratedWorkouts(
        context: Context,
        start: Instant,
        end: Instant,
        includeOverlappingStart: Boolean,
    ): List<WorkoutRawItem> {
        return try {
            val historyDb = VitaBridgeImportedHistoryDb.getInstance(context)
            if (!historyDb.hasAnyData()) return emptyList()
            val raw = historyDb.queryWorkouts(
                fromMs = start.toEpochMilli(),
                toMs = end.toEpochMilli(),
                includeOverlappingStart = includeOverlappingStart
            )
            if (raw.isEmpty()) return emptyList()
            VitaBridgeImportedHistoryArbiter.arbitrateImportedWorkouts(raw).map { rec ->
                WorkoutRawItem(
                    id = "vendor_${rec.sourceVendor.id}_${rec.startMs}_${rec.endMs}",
                    title = VendorWorkoutSportResolver.displayTitle(context, rec.sportTypeKey, rec.category),
                    category = rec.category,
                    startTimeMs = rec.startMs,
                    endTimeMs = rec.endMs,
                    sourcePackage = "$VENDOR_MIGRATION_SOURCE_PREFIX${rec.sourceVendor.id}",
                    sourceLabel = VitaBridgeImportedHistorySync.importedShortSourceLabel(context, rec.sourceVendor),
                    isLocalDb = false,
                    avgHeartRate = rec.avgHeartRate,
                    maxHeartRate = rec.maxHeartRate,
                    activeCaloriesKcal = rec.activeKcal,
                    distanceMeters = rec.distanceMeters,
                    avgSpeedMps = rec.avgSpeedMps,
                    elevationGainMeters = rec.elevationGainMeters,
                    importedTrackPath = null,
                    avgCadenceSpm = rec.avgCadenceSpm,
                    hrSampleCount = 0
                )
            }
        } catch (e: Exception) {
            LOG.warn("Failed loading vendor-migrated workouts", e)
            emptyList()
        }
    }

    private fun loadLocalWorkouts(
        context: Context,
        start: Instant,
        end: Instant,
        includeOverlappingStart: Boolean = false,
    ): List<WorkoutRawItem> {
        return try {
            val pairedDevices = GBApplication.app().deviceManager.devices
            val byIdentifier = pairedDevices.associateBy { it.address.lowercase() }
            GBApplication.acquireDbReadOnly().use { db ->
                val lowerBound = if (includeOverlappingStart) {
                    BaseActivitySummaryDao.Properties.EndTime.gt(Date.from(start))
                } else {
                    BaseActivitySummaryDao.Properties.StartTime.ge(Date.from(start))
                }
                val list = db.daoSession.baseActivitySummaryDao.queryBuilder()
                    .where(
                        lowerBound,
                        BaseActivitySummaryDao.Properties.StartTime.lt(Date.from(end))
                    )
                    .orderDesc(BaseActivitySummaryDao.Properties.StartTime)
                    .list()

                list.mapNotNull { summary ->
                    mapLocalSummary(context, summary, byIdentifier, db.daoSession)
                }
            }
        } catch (e: Exception) {
            LOG.warn("Failed loading local workouts", e)
            emptyList()
        }
    }

    private fun mapLocalSummary(
        context: Context,
        summary: BaseActivitySummary,
        devicesByAddr: Map<String, nodomain.freeyourgadget.gadgetbridge.impl.GBDevice>,
        daoSession: nodomain.freeyourgadget.gadgetbridge.entities.DaoSession? = null
    ): WorkoutRawItem? {
        val startMs = summary.startTime?.time ?: return null
        val endMs = summary.endTime?.time ?: return null
        if (endMs <= startMs) return null

        val gbDevice = summary.device?.identifier?.lowercase()?.let { devicesByAddr[it] }
        val sourceLabel = gbDevice?.aliasOrName?.takeIf { it.isNotBlank() }
            ?: summary.device?.name?.takeIf { it.isNotBlank() }
            ?: "VitaBridge"

        val kind = ActivityKind.fromCode(summary.activityKind)
        val category = mapActivityKind(kind)
        val title = summary.name?.takeIf { it.isNotBlank() } ?: categoryDisplayTitle(category, context)

        var avgHr: Int? = null
        var maxHr: Int? = null
        var calories: Int? = null
        var distanceM: Double? = null
        var avgSpeed: Double? = null
        var elevation: Double? = null
        var avgCadence: Int? = null

        runCatching {
            val raw = summary.summaryData
            if (!raw.isNullOrBlank()) {
                val json = org.json.JSONObject(raw)
                avgHr = extractNumber(json, "averageHR", "avgHr", "heartRateAvg")?.roundToInt()?.takeIf { it in 30..240 }
                maxHr = extractNumber(json, "maxHR", "maxHr", "heartRateMax")?.roundToInt()?.takeIf { it in 30..240 }
                calories = extractNumber(json, "caloriesBurnt", "calories", "activeCalories")?.roundToInt()?.takeIf { it > 0 }
                distanceM = extractNumber(json, "distanceMeters", "distance")?.takeIf { it > 0.0 }
                avgSpeed = extractNumber(json, "averageSpeed", "avgSpeed")?.takeIf { it > 0.0 }
                elevation = extractNumber(json, "ascentMeters", "elevationGain", "totalAscent")?.takeIf { it > 0.0 }
                avgCadence = extractNumber(
                    json,
                    ActivitySummaryEntries.CADENCE_AVG,
                    "stepsPerMinute",
                    "avgCadence"
                )?.roundToInt()?.takeIf { it > 0 }
            }
        }

        if (avgSpeed == null && distanceM != null && distanceM!! > 0.0) {
            val sec = ((endMs - startMs) / 1000.0).coerceAtLeast(1.0)
            avgSpeed = distanceM!! / sec
        }

        var localHrSeries = emptyList<Float>()
        var localHrCount = 0
        if (daoSession != null && gbDevice != null && gbDevice.deviceCoordinator.supportsHeartRateMeasurement(gbDevice)) {
            runCatching {
                val provider = gbDevice.deviceCoordinator.getSampleProvider(gbDevice, daoSession)
                if (provider != null) {
                    val fromSec = (startMs / 1_000L).toInt()
                    val toSec = (endMs / 1_000L).toInt()
                    val samples = if (provider.hasHighResData()) {
                        provider.getAllActivitySamplesHighRes(fromSec, toSec)
                    } else {
                        provider.getAllActivitySamples(fromSec, toSec)
                    }
                    val validBpms = samples.mapNotNull { s ->
                        val tMs = s.timestamp * 1_000L
                        if (tMs in startMs..endMs && s.heartRate in 30..240) s.heartRate else null
                    }
                    if (validBpms.isNotEmpty()) {
                        localHrCount = validBpms.size
                        localHrSeries = downsample(validBpms.map { it.toFloat() }, MAX_SERIES_POINTS)
                        if (avgHr == null) avgHr = validBpms.average().roundToInt()
                        if (maxHr == null) maxHr = validBpms.maxOrNull()
                    }
                }
            }
        }

        return WorkoutRawItem(
            id = "local_${summary.id}",
            title = title,
            category = category,
            startTimeMs = startMs,
            endTimeMs = endMs,
            sourcePackage = context.packageName,
            sourceLabel = sourceLabel,
            isLocalDb = true,
            localSummaryId = summary.id,
            localDeviceAddress = gbDevice?.address ?: summary.device?.identifier,
            avgHeartRate = avgHr,
            maxHeartRate = maxHr,
            hrSeries = localHrSeries,
            activeCaloriesKcal = calories,
            distanceMeters = distanceM,
            avgSpeedMps = avgSpeed,
            elevationGainMeters = elevation,
            avgCadenceSpm = avgCadence,
            hrSampleCount = localHrCount
        )
    }

    private fun extractNumber(json: org.json.JSONObject, vararg keys: String): Double? {
        for (k in keys) {
            if (!json.has(k) || json.isNull(k)) continue
            val value = json.opt(k)
            when (value) {
                is Number -> return value.toDouble()
                is org.json.JSONObject -> {
                    val inner = value.optDouble("value", Double.NaN)
                    if (!inner.isNaN()) return inner
                }
            }
        }
        return null
    }

    private data class HealthConnectWorkouts(
        val items: List<WorkoutRawItem> = emptyList(),
        val heartRates: List<WorkoutHrPoint> = emptyList(),
        val canReadExerciseSessions: Boolean = false
    )

    private suspend fun loadHealthConnectWorkouts(
        context: Context,
        start: Instant,
        end: Instant,
        localItems: List<WorkoutRawItem>,
        now: Instant,
        zoneId: ZoneId,
        includeOverlappingStart: Boolean = false,
    ): HealthConnectWorkouts {
        val (client, granted) = try {
            val client = HealthConnectClientProvider.healthConnectInit(context) ?: return HealthConnectWorkouts()
            client to client.permissionController.getGrantedPermissions()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LOG.warn("Failed checking HC workout permissions", e)
            return HealthConnectWorkouts()
        }
        val canReadExerciseSessions = HealthPermission.getReadPermission(ExerciseSessionRecord::class) in granted
        val (items, heartRates) = try {
            val sessions = if (canReadExerciseSessions) {
                readAll(client, ExerciseSessionRecord::class, TimeRangeFilter.between(start, end))
                    .filter {
                        sessionMatchesWindow(it.startTime, it.endTime, start, end, includeOverlappingStart)
                    }
            } else emptyList()
            if (sessions.isEmpty() && localItems.isEmpty()) {
                return HealthConnectWorkouts(canReadExerciseSessions = canReadExerciseSessions)
            }

            // Expand metric bounds in BOTH directions so midnight-crossing sessions keep full
            // calories, distance, speed, and elevation whether viewed from the start or end day.
            val metricStart = minOf(start, sessions.minOfOrNull { it.startTime } ?: start)
            val metricEnd = minOf(now, maxOf(end, sessions.maxOfOrNull { it.endTime } ?: end))
            val filter = TimeRangeFilter.between(metricStart, metricEnd)
            val canHr = HealthPermission.getReadPermission(HeartRateRecord::class) in granted
            val canActCal = sessions.isNotEmpty() && HealthPermission.getReadPermission(ActiveCaloriesBurnedRecord::class) in granted
            val canTotCal = sessions.isNotEmpty() && HealthPermission.getReadPermission(TotalCaloriesBurnedRecord::class) in granted
            val canDist = sessions.isNotEmpty() && HealthPermission.getReadPermission(DistanceRecord::class) in granted
            val canSpeed = sessions.isNotEmpty() && HealthPermission.getReadPermission(SpeedRecord::class) in granted
            val canElev = sessions.isNotEmpty() && HealthPermission.getReadPermission(ElevationGainedRecord::class) in granted

            val activeCals = if (canActCal) readAll(client, ActiveCaloriesBurnedRecord::class, filter) else emptyList()
            val totalCals = if (canTotCal) readAll(client, TotalCaloriesBurnedRecord::class, filter) else emptyList()
            val distances = if (canDist) readAll(client, DistanceRecord::class, filter) else emptyList()
            val speeds = if (canSpeed) readAll(client, SpeedRecord::class, filter) else emptyList()
            val elevations = if (canElev) readAll(client, ElevationGainedRecord::class, filter) else emptyList()
            val hrRecords = if (canHr) {
                val workoutWindows = localItems.map { it.startTimeMs..it.endTimeMs } +
                    sessions.map { it.startTime.toEpochMilli()..it.endTime.toEpochMilli() }
                heartRateRecordWindows(workoutWindows, now, zoneId).flatMap { window ->
                    readAll(
                        client,
                        HeartRateRecord::class,
                        TimeRangeFilter.between(Instant.ofEpochMilli(window.first), Instant.ofEpochMilli(window.last + 1))
                    )
                }.distinctBy { it.metadata.id }
            } else emptyList()

            buildHcWorkoutResults(
                context = context,
                sessions = sessions,
                activeCals = activeCals,
                totalCals = totalCals,
                distances = distances,
                speeds = speeds,
                elevations = elevations,
                hrRecords = hrRecords
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: SecurityException) {
            LOG.warn("Missing HC read permission while loading workouts", e)
            emptyList<WorkoutRawItem>() to emptyList()
        } catch (e: Exception) {
            LOG.warn("Failed loading HC workouts", e)
            emptyList<WorkoutRawItem>() to emptyList()
        }
        return HealthConnectWorkouts(items, heartRates, canReadExerciseSessions)
    }

    internal fun heartRateRecordWindows(windows: List<LongRange>, now: Instant, zoneId: ZoneId): List<LongRange> {
        // Health Connect reads by record start. Daily wearable batches can start before the workout.
        return mergeHeartRateWindows(windows.filter { it.first <= now.toEpochMilli() }.map { window ->
            val dayStart = Instant.ofEpochMilli(window.first).atZone(zoneId).toLocalDate()
                .atStartOfDay(zoneId).toInstant().toEpochMilli()
            dayStart..window.last
        }, now.toEpochMilli())
    }

    internal fun mergeHeartRateWindows(windows: List<LongRange>, nowMs: Long): List<LongRange> {
        val merged = mutableListOf<LongRange>()
        for (window in windows.sortedBy { it.first }) {
            val end = minOf(nowMs, window.last)
            if (window.first > end) continue
            val previous = merged.lastOrNull()
            if (previous != null && window.first <= previous.last) {
                merged[merged.lastIndex] = previous.first..maxOf(previous.last, end)
            } else {
                merged.add(window.first..end)
            }
        }
        return merged
    }

    private fun buildHcWorkoutResults(
        context: Context,
        sessions: List<ExerciseSessionRecord>,
        activeCals: List<ActiveCaloriesBurnedRecord>,
        totalCals: List<TotalCaloriesBurnedRecord>,
        distances: List<DistanceRecord>,
        speeds: List<SpeedRecord>,
        elevations: List<ElevationGainedRecord>,
        hrRecords: List<HeartRateRecord>
    ): Pair<List<WorkoutRawItem>, List<WorkoutHrPoint>> {
        val bandDisplayName = resolvePrimaryBandName()
        val ownPkgs = setOf(
            context.packageName,
            "nodomain.freeyourgadget.gadgetbridge",
            "nodomain.freeyourgadget.vitabridge"
        )

        val hrPoints = mutableListOf<WorkoutHrPoint>()
        for (rec in hrRecords) {
            val pkg = rec.metadata.dataOrigin.packageName
            val isBand = pkg in ownPkgs || pkg.startsWith("nodomain.freeyourgadget.")
            val label = if (isBand && bandDisplayName != null) bandDisplayName else resolveAppLabel(context, pkg)
            for (sample in rec.samples) {
                hrPoints.add(
                    WorkoutHrPoint(
                        timeMs = sample.time.toEpochMilli(),
                        bpm = sample.beatsPerMinute.toInt(),
                        sourceLabel = label,
                        isBandOrigin = isBand
                    )
                )
            }
        }

        val items = sessions.map { s ->
            val sMs = s.startTime.toEpochMilli()
            val eMs = s.endTime.toEpochMilli()
            val pkg = s.metadata.dataOrigin.packageName
            val isBand = pkg in ownPkgs || pkg.startsWith("nodomain.freeyourgadget.")
            val srcLabel = if (isBand && bandDisplayName != null) bandDisplayName else resolveAppLabel(context, pkg)
            val category = mapHcExerciseType(s.exerciseType)
            val title = s.title?.takeIf { it.isNotBlank() } ?: categoryDisplayTitle(category, context)

            val actKcal = activeCals
                .filter { it.startTime.toEpochMilli() < eMs && it.endTime.toEpochMilli() > sMs }
                .sumOf { it.energy.inKilocalories }
                .roundToInt()
                .takeIf { it > 0 }
                ?: totalCals
                    .filter { it.startTime.toEpochMilli() < eMs && it.endTime.toEpochMilli() > sMs }
                    .sumOf { it.energy.inKilocalories }
                    .roundToInt()
                    .takeIf { it > 0 }

            val distM = distances
                .filter {
                    it.startTime.toEpochMilli() < eMs && it.endTime.toEpochMilli() > sMs &&
                        (category != WorkoutCategory.STRENGTH || it.metadata.dataOrigin.packageName == pkg)
                }
                .sumOf { it.distance.inMeters }
                .takeIf { it > 0.0 }

            val speedSamples = speeds
                .filter {
                    it.startTime.toEpochMilli() < eMs && it.endTime.toEpochMilli() > sMs &&
                        (category != WorkoutCategory.STRENGTH || it.metadata.dataOrigin.packageName == pkg)
                }
                .flatMap { it.samples }
                .map { it.speed.inMetersPerSecond }
                .filter { it > 0.0 }
            val avgSpd = if (speedSamples.isNotEmpty()) {
                speedSamples.average()
            } else if (distM != null && eMs > sMs) {
                distM / ((eMs - sMs) / 1000.0)
            } else {
                null
            }

            val elevM = elevations
                .filter { it.startTime.toEpochMilli() < eMs && it.endTime.toEpochMilli() > sMs }
                .sumOf { it.elevation.inMeters }
                .takeIf { it > 0.0 }

            val sameOriginHr = hrPoints
                .filter { it.timeMs in sMs..eMs && it.sourceLabel == srcLabel }
                .map { it.bpm }
                .filter { it in 30..240 }

            val segSummaries = runCatching {
                s.segments.map { seg ->
                    WorkoutSegmentSummary(
                        label = context.getString(R.string.vb_r2_dtl_workout_segment, seg.segmentType),
                        repetitions = seg.repetitions,
                        startTimeMs = seg.startTime.toEpochMilli(),
                        endTimeMs = seg.endTime.toEpochMilli()
                    )
                }
            }.getOrDefault(emptyList())

            WorkoutRawItem(
                id = "hc_${s.metadata.id}",
                title = title,
                category = category,
                startTimeMs = sMs,
                endTimeMs = eMs,
                sourcePackage = pkg,
                sourceLabel = srcLabel,
                isLocalDb = false,
                avgHeartRate = sameOriginHr.takeIf { it.isNotEmpty() }?.average()?.roundToInt(),
                maxHeartRate = sameOriginHr.maxOrNull(),
                hrSeries = downsample(sameOriginHr.map { it.toFloat() }, MAX_SERIES_POINTS),
                activeCaloriesKcal = actKcal,
                distanceMeters = distM,
                avgSpeedMps = avgSpd,
                elevationGainMeters = elevM,
                notes = s.notes?.takeIf { it.isNotBlank() },
                segments = segSummaries,
                hcRecordId = s.metadata.id.takeIf { it.isNotBlank() },
                hrSampleCount = sameOriginHr.size
            )
        }

        return items to hrPoints
    }

    private suspend fun <T : androidx.health.connect.client.records.Record> readAll(
        client: HealthConnectClient,
        recordClass: kotlin.reflect.KClass<T>,
        filter: TimeRangeFilter
    ): List<T> {
        val out = mutableListOf<T>()
        var token: String? = null
        do {
            val resp = client.readRecords(
                ReadRecordsRequest(
                    recordType = recordClass,
                    timeRangeFilter = filter,
                    pageToken = token
                )
            )
            out.addAll(resp.records)
            token = resp.pageToken
        } while (token != null)
        return out
    }

    private fun resolvePrimaryBandName(): String? {
        return runCatching {
            val devices = GBApplication.app().deviceManager.devices
            devices.firstOrNull {
                runCatching { it.deviceCoordinator.getDeviceKind(it) }.getOrNull() !=
                    nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator.DeviceKind.SCALE
            }?.aliasOrName?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    fun resolveAppLabel(context: Context, packageName: String): String {
        return try {
            val pm = context.packageManager
            val ai = pm.getApplicationInfo(packageName, 0)
            pm.getApplicationLabel(ai).toString().takeIf { it.isNotBlank() } ?: fallbackPackageName(packageName)
        } catch (_: Exception) {
            fallbackPackageName(packageName)
        }
    }

    private fun fallbackPackageName(pkg: String): String {
        val last = pkg.substringAfterLast('.').ifBlank { pkg }
        return last.replaceFirstChar { it.uppercase() }
    }

    private fun mapActivityKind(kind: ActivityKind): WorkoutCategory {
        val name = kind.name
        return when {
            name.contains("STRENGTH") || name.contains("WEIGHT") || name.contains("GYM") || name.contains("CORE") || name.contains("CALISTHENICS") ->
                WorkoutCategory.STRENGTH
            name.contains("RUN") || name.contains("TREADMILL") || name.contains("TRAIL") ->
                WorkoutCategory.RUNNING
            name.contains("CYCL") || name.contains("BIKE") || name.contains("SPIN") ->
                WorkoutCategory.CYCLING
            name.contains("WALK") || name.contains("HIKE") ->
                WorkoutCategory.WALKING
            name.contains("SWIM") ->
                WorkoutCategory.SWIMMING
            else -> WorkoutCategory.OTHER
        }
    }

    fun mapHcExerciseType(type: Int): WorkoutCategory = when (type) {
        ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING,
        ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING,
        ExerciseSessionRecord.EXERCISE_TYPE_CALISTHENICS,
        ExerciseSessionRecord.EXERCISE_TYPE_BOOT_CAMP,
        ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING -> WorkoutCategory.STRENGTH

        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
        ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL -> WorkoutCategory.RUNNING

        ExerciseSessionRecord.EXERCISE_TYPE_BIKING,
        ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY -> WorkoutCategory.CYCLING

        ExerciseSessionRecord.EXERCISE_TYPE_WALKING,
        ExerciseSessionRecord.EXERCISE_TYPE_HIKING -> WorkoutCategory.WALKING

        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER,
        ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL -> WorkoutCategory.SWIMMING

        else -> WorkoutCategory.OTHER
    }

    fun categoryDisplayTitle(category: WorkoutCategory, context: Context? = null): String = when (category) {
        WorkoutCategory.STRENGTH -> context?.getString(R.string.vb_r2_dtl_cat_strength) ?: "力量训练"
        WorkoutCategory.RUNNING -> context?.getString(R.string.vb_r2_dtl_cat_running) ?: "户外跑步"
        WorkoutCategory.CYCLING -> context?.getString(R.string.vb_r2_dtl_cat_cycling) ?: "户外骑行"
        WorkoutCategory.WALKING -> context?.getString(R.string.vb_r2_dtl_cat_walking) ?: "健走"
        WorkoutCategory.SWIMMING -> context?.getString(R.string.vb_r2_dtl_cat_swimming) ?: "游泳"
        WorkoutCategory.OTHER -> context?.getString(R.string.vb_r2_dtl_cat_other) ?: "综合运动"
    }

    internal class MutableUnified(
        val id: String,
        val title: String,
        val category: WorkoutCategory,
        val startTimeMs: Long,
        val endTimeMs: Long,
        val sourcePackage: String?,
        val sourceLabel: String,
        val isLocalDb: Boolean,
        val localSummaryId: Long?,
        val localDeviceAddress: String?,
        var mergedSourceCount: Int,
        var avgHeartRate: Int?,
        var maxHeartRate: Int?,
        var hrSeries: List<Float>,
        var hrSourceLabel: String?,
        var hrLinkedByTimeWindow: Boolean,
        var activeCaloriesKcal: Int?,
        var distanceMeters: Double?,
        var avgSpeedMps: Double?,
        var elevationGainMeters: Double?,
        var notes: String?,
        var segments: List<WorkoutSegmentSummary>,
        var notesSourcePackage: String?,
        var hcRecordId: String?,
        var importedTrackPath: String?,
        var avgCadenceSpm: Int?,
        var hrSampleCount: Int
    ) {
        fun toUnified(): UnifiedWorkout = UnifiedWorkout(
            id = id,
            title = title,
            category = category,
            startTimeMs = startTimeMs,
            endTimeMs = endTimeMs,
            durationMinutes = ((endTimeMs - startTimeMs) / 60_000L).toInt().coerceAtLeast(1),
            sourcePackage = sourcePackage,
            sourceLabel = sourceLabel,
            isLocalDb = isLocalDb,
            localSummaryId = localSummaryId,
            localDeviceAddress = localDeviceAddress,
            mergedSourceCount = mergedSourceCount,
            avgHeartRate = avgHeartRate,
            maxHeartRate = maxHeartRate,
            hrSeries = hrSeries,
            hrSourceLabel = hrSourceLabel,
            hrLinkedByTimeWindow = hrLinkedByTimeWindow,
            activeCaloriesKcal = activeCaloriesKcal,
            distanceMeters = distanceMeters,
            avgSpeedMps = avgSpeedMps,
            elevationGainMeters = elevationGainMeters,
            notes = notes,
            segments = segments,
            notesSourcePackage = notesSourcePackage,
            hcRecordId = hcRecordId,
            importedTrackPath = importedTrackPath,
            avgCadenceSpm = avgCadenceSpm
        )

        companion object {
            fun from(item: WorkoutRawItem) = MutableUnified(
                id = item.id,
                title = item.title,
                category = item.category,
                startTimeMs = item.startTimeMs,
                endTimeMs = item.endTimeMs,
                sourcePackage = item.sourcePackage,
                sourceLabel = item.sourceLabel,
                isLocalDb = item.isLocalDb,
                localSummaryId = item.localSummaryId,
                localDeviceAddress = item.localDeviceAddress,
                mergedSourceCount = 1,
                avgHeartRate = item.avgHeartRate,
                maxHeartRate = item.maxHeartRate,
                hrSeries = item.hrSeries,
                hrSourceLabel = null,
                hrLinkedByTimeWindow = false,
                activeCaloriesKcal = item.activeCaloriesKcal,
                distanceMeters = item.distanceMeters,
                avgSpeedMps = item.avgSpeedMps,
                elevationGainMeters = item.elevationGainMeters,
                notes = item.notes,
                segments = item.segments,
                notesSourcePackage = item.sourcePackage,
                hcRecordId = item.hcRecordId,
                importedTrackPath = item.importedTrackPath,
                avgCadenceSpm = item.avgCadenceSpm,
                hrSampleCount = item.hrSampleCount
            )
        }
    }
}
