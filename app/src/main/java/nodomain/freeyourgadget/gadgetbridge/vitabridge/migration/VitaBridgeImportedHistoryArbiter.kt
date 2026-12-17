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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.migration

import nodomain.freeyourgadget.gadgetbridge.vitabridge.WorkoutCategory
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Pure arbitration logic resolving hardware records vs. multi-batch imported history records.
 *
 * Rules:
 * - **Hardware priority**: Whenever local hardware already has valid data for a day/metric,
 *   hardware wins over imported history.
 * - **Multi-batch latest-wins**: Among overlapping imported batches, the batch with the highest
 *   `importedAtMs` wins (tie-broken deterministically by `batchId DESC`).
 * - **Same-day multi-sleep preservation**: On days served by imported history, ALL sleep sessions
 *   (main sleep + all naps) belonging to the winning batch are preserved intact without collapsing
 *   multiple sessions into one.
 * - **Weight timeline merge (±2 min window)**: Cross-batch imported weights within `±120_000L` ms
 *   keep the latest batch; any imported weight within `±120_000L` ms of a local hardware weigh-in
 *   is dropped; surviving records merge in chronological order.
 * - **Single-day vital curve points**: If hardware has any valid sample on that date, imported
 *   curve points are suppressed; otherwise all points from the winning batch for that date are used.
 */
object VitaBridgeImportedHistoryArbiter {
    const val WEIGHT_DEDUP_WINDOW_MS: Long = 120_000L
    const val WORKOUT_OVERLAP_THRESHOLD: Double = 0.60

    sealed class ArbitratedWeight<out H> {
        abstract val timestampMs: Long

        data class Hardware<H>(
            override val timestampMs: Long,
            val value: H
        ) : ArbitratedWeight<H>()

        data class Imported(
            val record: ImportedWeightRecord
        ) : ArbitratedWeight<Nothing>() {
            override val timestampMs: Long get() = record.timestampMs
        }
    }

    /**
     * Selects the winning imported daily activity record (`importedAtMs DESC`) for each `localDate`,
     * excluding dates where local hardware already provides valid activity data.
     */
    fun selectDailyActivityFallback(
        hardwareValidDates: Set<String>,
        importedRecords: List<ImportedDailyActivityRecord>
    ): Map<String, ImportedDailyActivityRecord> {
        val winners = LinkedHashMap<String, ImportedDailyActivityRecord>()
        for (rec in importedRecords) {
            if (rec.localDate in hardwareValidDates) continue
            val current = winners[rec.localDate]
            if (current == null || isNewerBatch(rec.importedAtMs, rec.batchId, current.importedAtMs, current.batchId)) {
                winners[rec.localDate] = rec
            }
        }
        return winners
    }

    /**
     * Selects the winning imported daily vital record (`importedAtMs DESC`) for each `(localDate, metric)`,
     * excluding `(localDate, metric)` pairs where local hardware already has valid data.
     */
    fun selectVitalDailyFallback(
        hardwareValidDateMetrics: Set<Pair<String, ImportedVitalMetric>>,
        importedRecords: List<ImportedVitalDailyRecord>
    ): Map<Pair<String, ImportedVitalMetric>, ImportedVitalDailyRecord> {
        val winners = LinkedHashMap<Pair<String, ImportedVitalMetric>, ImportedVitalDailyRecord>()
        for (rec in importedRecords) {
            val key = rec.localDate to rec.metric
            if (key in hardwareValidDateMetrics) continue
            val current = winners[key]
            if (current == null || isNewerBatch(rec.importedAtMs, rec.batchId, current.importedAtMs, current.batchId)) {
                winners[key] = rec
            }
        }
        return winners
    }

    /**
     * Convenience overload for single-metric daily vital fallback keyed by `localDate`.
     */
    fun selectVitalDailyFallbackForMetric(
        hardwareValidDates: Set<String>,
        importedRecords: List<ImportedVitalDailyRecord>
    ): Map<String, ImportedVitalDailyRecord> {
        val winners = LinkedHashMap<String, ImportedVitalDailyRecord>()
        for (rec in importedRecords) {
            if (rec.localDate in hardwareValidDates) continue
            val current = winners[rec.localDate]
            if (current == null || isNewerBatch(rec.importedAtMs, rec.batchId, current.importedAtMs, current.batchId)) {
                winners[rec.localDate] = rec
            }
        }
        return winners
    }

    /**
     * Selects imported sleep sessions per `localDate`, preserving main sleep + ALL naps from the
     * winning batch (`importedAtMs DESC`).
     *
     * By default (`allowNonOverlappingImportedNaps = false`), any date present in [hardwareSleepDates]
     * defers completely to local hardware. When [allowNonOverlappingImportedNaps] is enabled and
     * [hardwareSleepIntervalsByDate] is supplied, non-overlapping imported naps from the winning
     * batch may also be retained alongside hardware main sleep.
     */
    fun selectSleepFallbackByDate(
        hardwareSleepDates: Set<String>,
        importedRecords: List<ImportedSleepRecord>,
        allowNonOverlappingImportedNaps: Boolean = false,
        hardwareSleepIntervalsByDate: Map<String, List<LongRange>> = emptyMap()
    ): Map<String, List<ImportedSleepRecord>> {
        if (importedRecords.isEmpty()) return emptyMap()

        val byDate = LinkedHashMap<String, MutableList<ImportedSleepRecord>>()
        for (rec in importedRecords) {
            byDate.getOrPut(rec.localDate) { mutableListOf() }.add(rec)
        }

        val result = LinkedHashMap<String, List<ImportedSleepRecord>>()
        for ((date, dayRecords) in byDate) {
            val winningBatch = pickWinningSleepBatch(dayRecords) ?: continue
            val winningSessions = dayRecords
                .filter { it.batchId == winningBatch }
                .sortedBy { it.startMs }

            if (date !in hardwareSleepDates) {
                result[date] = winningSessions
            } else if (allowNonOverlappingImportedNaps) {
                val hwRanges = hardwareSleepIntervalsByDate[date].orEmpty()
                val nonOverlappingNaps = winningSessions.filter { session ->
                    session.isNap && hwRanges.none { hw ->
                        minOf(hw.last, session.endMs) > maxOf(hw.first, session.startMs)
                    }
                }
                if (nonOverlappingNaps.isNotEmpty()) {
                    result[date] = nonOverlappingNaps
                }
            }
        }
        return result
    }

    /**
     * Deduplicates imported weights across batches within `±120_000L` ms (keeping `importedAtMs DESC`),
     * then removes any imported weight within `±120_000L` ms of any local hardware weigh-in timestamp.
     * Returned records are sorted chronologically (`timestampMs ASC`).
     */
    fun arbitrateImportedWeights(
        hardwareTimestampsMs: Collection<Long>,
        importedRecords: List<ImportedWeightRecord>,
        windowMs: Long = WEIGHT_DEDUP_WINDOW_MS
    ): List<ImportedWeightRecord> {
        if (importedRecords.isEmpty()) return emptyList()

        // Step 1: Cross-batch deduplication preferring newest importedAtMs batch.
        val sortedByPriority = importedRecords.sortedWith(
            compareByDescending<ImportedWeightRecord> { it.importedAtMs }
                .thenByDescending { it.batchId }
                .thenBy { it.timestampMs }
        )
        val afterCrossBatch = ArrayList<ImportedWeightRecord>(sortedByPriority.size)
        for (cand in sortedByPriority) {
            val shadowedByNewerBatch = afterCrossBatch.any { kept ->
                kept.batchId != cand.batchId && abs(kept.timestampMs - cand.timestampMs) <= windowMs
            }
            if (!shadowedByNewerBatch) {
                afterCrossBatch.add(cand)
            }
        }

        // Step 2: Hardware priority deduplication within ±windowMs.
        val surviving = if (hardwareTimestampsMs.isEmpty()) {
            afterCrossBatch
        } else {
            afterCrossBatch.filter { rec ->
                hardwareTimestampsMs.none { hwTs -> abs(hwTs - rec.timestampMs) <= windowMs }
            }
        }

        return surviving.sortedBy { it.timestampMs }
    }

    /**
     * Merges local hardware weigh-ins with arbitrated imported weigh-ins into a single
     * chronologically sorted timeline (`timestampMs ASC`).
     */
    fun <H> mergeWeights(
        hardwareWeights: List<H>,
        hardwareTimestampOf: (H) -> Long,
        importedRecords: List<ImportedWeightRecord>,
        windowMs: Long = WEIGHT_DEDUP_WINDOW_MS
    ): List<ArbitratedWeight<H>> {
        val hwTimestamps = hardwareWeights.map(hardwareTimestampOf)
        val survivingImported = arbitrateImportedWeights(hwTimestamps, importedRecords, windowMs)
        val merged = ArrayList<ArbitratedWeight<H>>(hardwareWeights.size + survivingImported.size)
        for (hw in hardwareWeights) {
            merged.add(ArbitratedWeight.Hardware(hardwareTimestampOf(hw), hw))
        }
        for (imp in survivingImported) {
            merged.add(ArbitratedWeight.Imported(imp))
        }
        merged.sortWith(
            compareBy<ArbitratedWeight<H>> { it.timestampMs }
                .thenBy { if (it is ArbitratedWeight.Hardware) 0 else 1 }
        )
        return merged
    }

    /**
     * Selects imported vital curve points for a single day.
     * If hardware has any valid sample on that day, returns an empty list so only the hardware curve is shown.
     */
    fun selectVitalPointsForDay(
        hardwareHasAnyPoint: Boolean,
        importedPointsForDay: List<ImportedVitalPointRecord>
    ): List<ImportedVitalPointRecord> {
        if (hardwareHasAnyPoint || importedPointsForDay.isEmpty()) return emptyList()
        var winBatchId = importedPointsForDay[0].batchId
        var winImportedAt = importedPointsForDay[0].importedAtMs
        for (i in 1 until importedPointsForDay.size) {
            val pt = importedPointsForDay[i]
            if (isNewerBatch(pt.importedAtMs, pt.batchId, winImportedAt, winBatchId)) {
                winBatchId = pt.batchId
                winImportedAt = pt.importedAtMs
            }
        }
        return importedPointsForDay
            .filter { it.batchId == winBatchId }
            .sortedBy { it.timestampMs }
    }

    /**
     * Multi-day variant of [selectVitalPointsForDay] grouped by `localDate`.
     */
    fun selectVitalPointsByDay(
        hardwareDatesWithPoints: Set<String>,
        importedPoints: List<ImportedVitalPointRecord>
    ): Map<String, List<ImportedVitalPointRecord>> {
        if (importedPoints.isEmpty()) return emptyMap()
        val byDate = LinkedHashMap<String, MutableList<ImportedVitalPointRecord>>()
        for (pt in importedPoints) {
            if (pt.localDate in hardwareDatesWithPoints) continue
            byDate.getOrPut(pt.localDate) { mutableListOf() }.add(pt)
        }
        val out = LinkedHashMap<String, List<ImportedVitalPointRecord>>(byDate.size)
        for ((date, list) in byDate) {
            val selected = selectVitalPointsForDay(hardwareHasAnyPoint = false, importedPointsForDay = list)
            if (selected.isNotEmpty()) {
                out[date] = selected
            }
        }
        return out
    }

    /**
     * Deduplicates imported workouts across overlapping batches (`importedAtMs DESC`, tie-broken by
     * `batchId DESC`). A candidate from an older batch is dropped when it overlaps an already-kept
     * workout from a newer batch by at least 60% of the shorter session with a compatible category.
     * Returned records are sorted reverse-chronologically (`startMs DESC`).
     */
    fun arbitrateImportedWorkouts(
        importedRecords: List<ImportedWorkoutRecord>,
        overlapThreshold: Double = WORKOUT_OVERLAP_THRESHOLD
    ): List<ImportedWorkoutRecord> {
        if (importedRecords.isEmpty()) return emptyList()
        val sortedByPriority = importedRecords.sortedWith(
            compareByDescending<ImportedWorkoutRecord> { it.importedAtMs }
                .thenByDescending { it.batchId }
                .thenByDescending { it.startMs }
        )
        val kept = ArrayList<ImportedWorkoutRecord>(sortedByPriority.size)
        for (cand in sortedByPriority) {
            val shadowed = kept.any { existing ->
                existing.batchId != cand.batchId &&
                    workoutOverlapRatio(existing.startMs, existing.endMs, cand.startMs, cand.endMs) >= overlapThreshold &&
                    workoutCategoriesCompatible(existing.category, cand.category)
            }
            if (!shadowed) {
                kept.add(cand)
            }
        }
        return kept.sortedByDescending { it.startMs }
    }

    internal fun workoutOverlapRatio(startA: Long, endA: Long, startB: Long, endB: Long): Double {
        val durA = (endA - startA).coerceAtLeast(1L)
        val durB = (endB - startB).coerceAtLeast(1L)
        val interStart = max(startA, startB)
        val interEnd = min(endA, endB)
        val overlap = (interEnd - interStart).coerceAtLeast(0L)
        val minDur = min(durA, durB).coerceAtLeast(1L)
        return overlap.toDouble() / minDur.toDouble()
    }

    internal fun workoutCategoriesCompatible(a: WorkoutCategory, b: WorkoutCategory): Boolean {
        if (a == b) return true
        return a == WorkoutCategory.OTHER || b == WorkoutCategory.OTHER
    }

    private fun pickWinningSleepBatch(dayRecords: List<ImportedSleepRecord>): String? {
        if (dayRecords.isEmpty()) return null
        var winBatchId = dayRecords[0].batchId
        var winImportedAt = dayRecords[0].importedAtMs
        for (i in 1 until dayRecords.size) {
            val rec = dayRecords[i]
            if (isNewerBatch(rec.importedAtMs, rec.batchId, winImportedAt, winBatchId)) {
                winBatchId = rec.batchId
                winImportedAt = rec.importedAtMs
            }
        }
        return winBatchId
    }

    private fun isNewerBatch(
        candImportedAtMs: Long,
        candBatchId: String,
        curImportedAtMs: Long,
        curBatchId: String
    ): Boolean {
        if (candImportedAtMs != curImportedAtMs) {
            return candImportedAtMs > curImportedAtMs
        }
        return candBatchId > curBatchId
    }
}
