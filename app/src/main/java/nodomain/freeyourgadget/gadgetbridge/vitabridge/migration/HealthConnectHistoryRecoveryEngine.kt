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

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BodyWaterMassRecord
import androidx.health.connect.client.records.BoneMassRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.CancellationException
import nodomain.freeyourgadget.gadgetbridge.util.SleepRangeUtils
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeImportedHistorySync
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSleepDayAttribution
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWorkoutAssembler
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.reflect.KClass

enum class HealthConnectRecoveryScope(val id: String) {
    OWN_APP_ONLY("own_app"),
    ALL_SOURCES("all_sources"),
}

data class HcRecoveryRawData(
    val steps: List<StepsRecord> = emptyList(),
    val distances: List<DistanceRecord> = emptyList(),
    val activeCalories: List<ActiveCaloriesBurnedRecord> = emptyList(),
    val sleepSessions: List<SleepSessionRecord> = emptyList(),
    val heartRates: List<HeartRateRecord> = emptyList(),
    val restingHeartRates: List<RestingHeartRateRecord> = emptyList(),
    val spo2: List<OxygenSaturationRecord> = emptyList(),
    val weights: List<WeightRecord> = emptyList(),
    val bodyFats: List<BodyFatRecord> = emptyList(),
    val bodyWaterMasses: List<BodyWaterMassRecord> = emptyList(),
    val leanBodyMasses: List<LeanBodyMassRecord> = emptyList(),
    val boneMasses: List<BoneMassRecord> = emptyList(),
    val bmrs: List<BasalMetabolicRateRecord> = emptyList(),
    val exerciseSessions: List<ExerciseSessionRecord> = emptyList(),
    val scannedOriginPackages: Set<String> = emptySet(),
    val skippedPermissionTypes: Set<String> = emptySet(),
    val readWarnings: List<String> = emptyList(),
)

data class HealthConnectRecoveryPreview(
    val scope: HealthConnectRecoveryScope,
    val dateMin: String?,
    val dateMax: String?,
    val dailyActivityCount: Int,
    val sleepCount: Int,
    val vitalDailyCount: Int,
    val vitalPointCount: Int,
    val weightCount: Int,
    val workoutCount: Int,
    val existingBatchId: String?,
    val skippedPermissionTypes: Set<String>,
    val warnings: List<String>,
) {
    val totalRecordCount: Int
        get() = dailyActivityCount + sleepCount + vitalDailyCount + vitalPointCount + weightCount + workoutCount
}

/**
 * Reads historical health records back from Android Health Connect and normalizes them into
 * [VitaBridgeImportedHistoryDb] batches under [ExportVendor.HEALTH_CONNECT].
 *
 * On Android 14+, querying records owned by this app's package ([HealthConnectRecoveryScope.OWN_APP_ONLY])
 * has no 30-day history restriction, so users can recover their full history after accidental device
 * deletion or reinstall without touching upstream device tables.
 */
object HealthConnectHistoryRecoveryEngine {
    private val LOG = LoggerFactory.getLogger(HealthConnectHistoryRecoveryEngine::class.java)
    private const val EARLIEST_EPOCH_SEC = 1_420_070_400L // 2015-01-01T00:00:00Z
    private const val BODY_COMP_JOIN_WINDOW_MS = 120_000L
    private const val MIN_SLEEP_MS = 10L * 60_000L
    private const val MAX_SLEEP_MS = 24L * 3_600_000L
    private const val MAIN_SLEEP_MIN_MINUTES = 180
    private const val OVERNIGHT_MAIN_MIN_MINUTES = 120
    private const val MIN_WORKOUT_SEC = 60L
    private const val FINE_BUCKET_MAX_MS = 120_000L

    private val DAY_START: LocalTime = LocalTime.of(7, 0)
    private val DAY_END: LocalTime = LocalTime.of(21, 0)

    val RECOVERY_RECORD_CLASSES: List<KClass<out Record>> = listOf(
        StepsRecord::class,
        DistanceRecord::class,
        ActiveCaloriesBurnedRecord::class,
        SleepSessionRecord::class,
        HeartRateRecord::class,
        RestingHeartRateRecord::class,
        OxygenSaturationRecord::class,
        WeightRecord::class,
        BodyFatRecord::class,
        BodyWaterMassRecord::class,
        LeanBodyMassRecord::class,
        BoneMassRecord::class,
        BasalMetabolicRateRecord::class,
        ExerciseSessionRecord::class,
    )

    fun scopeBatchFileName(scope: HealthConnectRecoveryScope): String = when (scope) {
        HealthConnectRecoveryScope.OWN_APP_ONLY -> "health-connect-own-app"
        HealthConnectRecoveryScope.ALL_SOURCES -> "health-connect-all-sources"
    }

    suspend fun readFromHealthConnect(
        context: Context,
        client: HealthConnectClient,
        scope: HealthConnectRecoveryScope,
        nowProvider: () -> Instant = { Instant.now() },
    ): HcRecoveryRawData {
        val granted = client.permissionController.getGrantedPermissions()
        val dataOriginFilter = if (scope == HealthConnectRecoveryScope.OWN_APP_ONLY) {
            setOf(DataOrigin(context.packageName))
        } else {
            emptySet()
        }
        val filter = TimeRangeFilter.between(
            Instant.ofEpochSecond(EARLIEST_EPOCH_SEC),
            nowProvider().plusSeconds(86_400L),
        )
        val origins = LinkedHashSet<String>()
        val skipped = LinkedHashSet<String>()
        val warnings = mutableListOf<String>()

        suspend fun <T : Record> readType(klass: KClass<T>): List<T> {
            val permission = HealthPermission.getReadPermission(klass)
            if (permission !in granted) {
                skipped.add(klass.simpleName ?: klass.java.simpleName)
                return emptyList()
            }
            val result = mutableListOf<T>()
            var pageToken: String? = null
            try {
                do {
                    val response = client.readRecords(
                        ReadRecordsRequest(
                            recordType = klass,
                            timeRangeFilter = filter,
                            dataOriginFilter = dataOriginFilter,
                            pageToken = pageToken,
                        )
                    )
                    for (rec in response.records) {
                        result.add(rec)
                        val pkg = rec.metadata.dataOrigin.packageName
                        if (pkg.isNotBlank()) origins.add(pkg)
                    }
                    pageToken = response.pageToken?.takeIf { it.isNotBlank() }
                } while (pageToken != null)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (t: Throwable) {
                val name = klass.simpleName ?: klass.java.simpleName
                LOG.warn("Failed reading {} during Health Connect recovery", name, t)
                warnings.add("$name: ${t.message ?: t.javaClass.simpleName}")
            }
            return result
        }

        return HcRecoveryRawData(
            steps = readType(StepsRecord::class),
            distances = readType(DistanceRecord::class),
            activeCalories = readType(ActiveCaloriesBurnedRecord::class),
            sleepSessions = readType(SleepSessionRecord::class),
            heartRates = readType(HeartRateRecord::class),
            restingHeartRates = readType(RestingHeartRateRecord::class),
            spo2 = readType(OxygenSaturationRecord::class),
            weights = readType(WeightRecord::class),
            bodyFats = readType(BodyFatRecord::class),
            bodyWaterMasses = readType(BodyWaterMassRecord::class),
            leanBodyMasses = readType(LeanBodyMassRecord::class),
            boneMasses = readType(BoneMassRecord::class),
            bmrs = readType(BasalMetabolicRateRecord::class),
            exerciseSessions = readType(ExerciseSessionRecord::class),
            scannedOriginPackages = origins,
            skippedPermissionTypes = skipped,
            readWarnings = warnings,
        )
    }

    fun emitNormalizedRecords(
        raw: HcRecoveryRawData,
        sink: ParsedRecordSink,
        zoneId: ZoneId = ZoneId.systemDefault(),
        sleepMode: SleepRangeUtils.SleepRangeMode = SleepRangeUtils.SleepRangeMode.NOON,
    ): VendorParseReport {
        emitDailyActivity(raw, sink, zoneId)
        emitSleep(raw.sleepSessions, sink, zoneId, sleepMode)
        emitHeartRates(raw.heartRates, sink, zoneId)
        emitRestingHeartRates(raw.restingHeartRates, sink, zoneId)
        emitSpo2(raw.spo2, sink, zoneId)
        emitWeights(raw, sink)
        emitWorkouts(raw, sink, zoneId)

        val detected = buildList {
            if (raw.steps.isNotEmpty()) add("StepsRecord")
            if (raw.distances.isNotEmpty()) add("DistanceRecord")
            if (raw.activeCalories.isNotEmpty()) add("ActiveCaloriesBurnedRecord")
            if (raw.sleepSessions.isNotEmpty()) add("SleepSessionRecord")
            if (raw.heartRates.isNotEmpty()) add("HeartRateRecord")
            if (raw.restingHeartRates.isNotEmpty()) add("RestingHeartRateRecord")
            if (raw.spo2.isNotEmpty()) add("OxygenSaturationRecord")
            if (raw.weights.isNotEmpty()) add("WeightRecord")
            if (raw.exerciseSessions.isNotEmpty()) add("ExerciseSessionRecord")
        }
        return VendorParseReport(
            vendor = ExportVendor.HEALTH_CONNECT,
            detectedFiles = detected,
            warnings = raw.readWarnings,
        )
    }

    fun buildPreview(
        raw: HcRecoveryRawData,
        existingBatches: List<ImportBatchSummary>,
        scope: HealthConnectRecoveryScope,
        zoneId: ZoneId = ZoneId.systemDefault(),
        sleepMode: SleepRangeUtils.SleepRangeMode = SleepRangeUtils.SleepRangeMode.NOON,
    ): HealthConnectRecoveryPreview {
        val counter = CountingPreviewSink(zoneId)
        emitNormalizedRecords(raw, counter, zoneId, sleepMode)
        val batchFileName = scopeBatchFileName(scope)
        val existing = existingBatches.firstOrNull {
            it.vendor == ExportVendor.HEALTH_CONNECT && it.fileName == batchFileName
        }
        return HealthConnectRecoveryPreview(
            scope = scope,
            dateMin = counter.dateMin,
            dateMax = counter.dateMax,
            dailyActivityCount = counter.dailyActivityCount,
            sleepCount = counter.sleepCount,
            vitalDailyCount = counter.vitalDailyCount,
            vitalPointCount = counter.vitalPointCount,
            weightCount = counter.weightCount,
            workoutCount = counter.workoutCount,
            existingBatchId = existing?.batchId,
            skippedPermissionTypes = raw.skippedPermissionTypes,
            warnings = raw.readWarnings,
        )
    }

    fun commitRecovery(
        context: Context?,
        db: VitaBridgeImportedHistoryDb,
        raw: HcRecoveryRawData,
        scope: HealthConnectRecoveryScope,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
        sleepMode: SleepRangeUtils.SleepRangeMode = SleepRangeUtils.SleepRangeMode.NOON,
    ): ImportBatchSummary {
        val batchFileName = scopeBatchFileName(scope)
        val existing = db.listBatches().firstOrNull {
            it.vendor == ExportVendor.HEALTH_CONNECT && it.fileName == batchFileName
        }
        val summary = db.commitImport(
            batchId = "hc-${scope.id}-${UUID.randomUUID()}",
            vendor = ExportVendor.HEALTH_CONNECT,
            fileName = batchFileName,
            fileSha256 = "hc-${scope.id}-$nowMs",
            importedAtMs = nowMs,
            zoneId = zoneId,
            replaceBatchId = existing?.batchId,
        ) { sink ->
            emitNormalizedRecords(raw, sink, zoneId, sleepMode)
        }
        if (context != null) {
            VitaBridgeImportedHistorySync.invalidateAllCaches(context)
        }
        return summary
    }

    // ---- Daily activity ----

    private class DailyActivityAccumulator {
        var steps: Long = 0L
        var distanceMeters: Double = 0.0
        var activeKcal: Double = 0.0
        val activeMinutes = HashSet<Long>()
    }

    /**
     * Prevents double-counting when Health Connect holds both fine-grained (e.g. 1-minute) buckets
     * and coarse multi-minute workout summary records of the same type. Fine buckets
     * (`duration <= 120s`) always win; coarse spans are kept only when at most 50% of their
     * duration is covered by already-kept fine intervals.
     */
    internal fun <T> deduplicateOverlappingIntervals(
        records: List<T>,
        startMsOf: (T) -> Long,
        endMsOf: (T) -> Long,
    ): List<T> {
        if (records.size <= 1) return records
        val (fine, coarse) = records.partition { (endMsOf(it) - startMsOf(it)) <= FINE_BUCKET_MAX_MS }
        if (fine.isEmpty()) return records

        val merged = ArrayList<LongArray>(fine.size)
        for (rec in fine.sortedBy(startMsOf)) {
            val s = startMsOf(rec)
            val e = endMsOf(rec)
            if (e <= s) continue
            val last = merged.lastOrNull()
            if (last != null && s <= last[1]) {
                if (e > last[1]) last[1] = e
            } else {
                merged.add(longArrayOf(s, e))
            }
        }

        val kept = ArrayList<T>(records.size)
        kept.addAll(fine)
        for (rec in coarse) {
            val s = startMsOf(rec)
            val e = endMsOf(rec)
            val dur = e - s
            if (dur <= 0L) continue
            var covered = 0L
            for (range in merged) {
                if (range[1] <= s) continue
                if (range[0] >= e) break
                val overlapStart = max(s, range[0])
                val overlapEnd = min(e, range[1])
                if (overlapEnd > overlapStart) covered += (overlapEnd - overlapStart)
            }
            if (covered * 2L <= dur) {
                kept.add(rec)
            }
        }
        return kept
    }

    private fun emitDailyActivity(
        raw: HcRecoveryRawData,
        sink: ParsedRecordSink,
        zoneId: ZoneId,
    ) {
        val byDate = LinkedHashMap<String, DailyActivityAccumulator>()
        fun acc(instant: Instant): DailyActivityAccumulator {
            val day = instant.atZone(zoneId).toLocalDate().toString()
            return byDate.getOrPut(day) { DailyActivityAccumulator() }
        }

        val steps = deduplicateOverlappingIntervals(
            raw.steps,
            { it.startTime.toEpochMilli() },
            { it.endTime.toEpochMilli() },
        )
        for (rec in steps) {
            val count = rec.count
            if (count <= 0L) continue
            val bucket = acc(rec.startTime)
            bucket.steps += count
            bucket.activeMinutes.add(rec.startTime.epochSecond / 60L)
        }
        val distances = deduplicateOverlappingIntervals(
            raw.distances,
            { it.startTime.toEpochMilli() },
            { it.endTime.toEpochMilli() },
        )
        for (rec in distances) {
            val m = rec.distance.inMeters
            if (!m.isFinite() || m <= 0.0) continue
            acc(rec.startTime).distanceMeters += m
        }
        val activeCalories = deduplicateOverlappingIntervals(
            raw.activeCalories,
            { it.startTime.toEpochMilli() },
            { it.endTime.toEpochMilli() },
        )
        for (rec in activeCalories) {
            val kcal = rec.energy.inKilocalories
            if (!kcal.isFinite() || kcal <= 0.0) continue
            val bucket = acc(rec.startTime)
            bucket.activeKcal += kcal
            bucket.activeMinutes.add(rec.startTime.epochSecond / 60L)
        }

        for ((date, bucket) in byDate.toSortedMap()) {
            val steps = bucket.steps.coerceIn(0L, VendorSanityBounds.MAX_DAILY_STEPS.toLong()).toInt()
            val distM = bucket.distanceMeters.roundToInt().takeIf { it > 0 }
                ?.coerceAtMost(VendorSanityBounds.MAX_DAILY_DISTANCE_M)
            val kcal = bucket.activeKcal.roundToInt().takeIf { it > 0 }
                ?.coerceAtMost(VendorSanityBounds.MAX_DAILY_ACTIVE_KCAL)
            val activeMin = bucket.activeMinutes.size.takeIf { it > 0 }?.coerceAtMost(1440)
            if (steps <= 0 && distM == null && kcal == null) continue
            sink.onDailyActivity(
                ImportedDailyActivityRecord(
                    localDate = date,
                    steps = steps,
                    distanceMeters = distM,
                    activeKcal = kcal,
                    activeMinutes = activeMin,
                    sourceVendor = ExportVendor.HEALTH_CONNECT,
                )
            )
        }
    }

    // ---- Sleep ----

    private fun emitSleep(
        sessions: List<SleepSessionRecord>,
        sink: ParsedRecordSink,
        zoneId: ZoneId,
        sleepMode: SleepRangeUtils.SleepRangeMode,
    ) {
        if (sessions.isEmpty()) return

        data class ParsedSleep(
            val localDate: String,
            val startMs: Long,
            val endMs: Long,
            val totalMin: Int,
            val deepMin: Int,
            val lightMin: Int,
            val remMin: Int,
            val awakeMin: Int,
            val awakeCount: Int,
            val stages: List<ImportedSleepStage>,
        )

        val byDate = LinkedHashMap<String, MutableList<ParsedSleep>>()
        for (session in sessions) {
            val startMs = session.startTime.toEpochMilli()
            val endMs = session.endTime.toEpochMilli()
            val spanMs = endMs - startMs
            if (spanMs < MIN_SLEEP_MS || spanMs > MAX_SLEEP_MS) continue

            var deepMs = 0L
            var lightMs = 0L
            var remMs = 0L
            var awakeMs = 0L
            var awakeCount = 0
            val stages = ArrayList<ImportedSleepStage>(session.stages.size)

            for (st in session.stages) {
                val sMs = st.startTime.toEpochMilli()
                val eMs = st.endTime.toEpochMilli()
                if (eMs <= sMs) continue
                val dur = eMs - sMs
                val stageKey = when (st.stage) {
                    SleepSessionRecord.STAGE_TYPE_DEEP -> {
                        deepMs += dur
                        ImportedSleepStage.STAGE_DEEP
                    }
                    SleepSessionRecord.STAGE_TYPE_LIGHT,
                    SleepSessionRecord.STAGE_TYPE_SLEEPING -> {
                        lightMs += dur
                        ImportedSleepStage.STAGE_LIGHT
                    }
                    SleepSessionRecord.STAGE_TYPE_REM -> {
                        remMs += dur
                        ImportedSleepStage.STAGE_REM
                    }
                    SleepSessionRecord.STAGE_TYPE_AWAKE,
                    SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED,
                    SleepSessionRecord.STAGE_TYPE_OUT_OF_BED -> {
                        awakeMs += dur
                        awakeCount++
                        ImportedSleepStage.STAGE_AWAKE
                    }
                    else -> continue
                }
                stages.add(ImportedSleepStage(stage = stageKey, startMs = sMs, endMs = eMs))
            }

            val deepMin = (deepMs / 60_000L).toInt()
            val lightMin = (lightMs / 60_000L).toInt()
            val remMin = (remMs / 60_000L).toInt()
            val awakeMin = (awakeMs / 60_000L).toInt()
            val stagedTotal = deepMin + lightMin + remMin
            val spanMin = (spanMs / 60_000L).toInt()
            val totalMin = if (stagedTotal > 0) stagedTotal else spanMin
            if (totalMin <= 0) continue

            val date = VitaBridgeSleepDayAttribution.attributedDate(
                startMs = startMs,
                endMs = endMs,
                totalSleepSec = totalMin * 60L,
                isNap = false,
                mode = sleepMode,
                zone = zoneId,
            ).toString()

            byDate.getOrPut(date) { mutableListOf() }.add(
                ParsedSleep(
                    localDate = date,
                    startMs = startMs,
                    endMs = endMs,
                    totalMin = totalMin,
                    deepMin = deepMin,
                    lightMin = lightMin,
                    remMin = remMin,
                    awakeMin = awakeMin,
                    awakeCount = awakeCount,
                    stages = stages,
                )
            )
        }

        for ((date, dayList) in byDate.toSortedMap()) {
            // Deduplicate >50%-overlapping sessions preferring richer stages then longer duration.
            val sorted = dayList.sortedWith(
                compareByDescending<ParsedSleep> { it.stages.isNotEmpty() }
                    .thenByDescending { it.endMs - it.startMs }
            )
            val kept = mutableListOf<ParsedSleep>()
            for (candidate in sorted) {
                val candSpan = candidate.endMs - candidate.startMs
                val dup = kept.any { existing ->
                    val existingSpan = existing.endMs - existing.startMs
                    val overlap = min(candidate.endMs, existing.endMs) - max(candidate.startMs, existing.startMs)
                    overlap > min(candSpan, existingSpan) / 2L
                }
                if (!dup) kept.add(candidate)
            }
            if (kept.isEmpty()) continue

            fun isDaytimeOnly(s: ParsedSleep): Boolean {
                val startT = Instant.ofEpochMilli(s.startMs).atZone(zoneId).toLocalTime()
                val endT = Instant.ofEpochMilli(s.endMs).atZone(zoneId).toLocalTime()
                val startDate = Instant.ofEpochMilli(s.startMs).atZone(zoneId).toLocalDate()
                val endDate = Instant.ofEpochMilli(s.endMs).atZone(zoneId).toLocalDate()
                return startDate == endDate && !startT.isBefore(DAY_START) && !endT.isAfter(DAY_END)
            }

            val mainCandidate = kept
                .filter { it.totalMin >= MAIN_SLEEP_MIN_MINUTES || (!isDaytimeOnly(it) && it.totalMin >= OVERNIGHT_MAIN_MIN_MINUTES) }
                .maxByOrNull { it.totalMin }

            for (s in kept.sortedBy { it.startMs }) {
                val isNap = mainCandidate == null || s !== mainCandidate
                sink.onSleep(
                    ImportedSleepRecord(
                        localDate = date,
                        startMs = s.startMs,
                        endMs = s.endMs,
                        isNap = isNap,
                        totalMinutes = s.totalMin,
                        deepMinutes = s.deepMin,
                        lightMinutes = s.lightMin,
                        remMinutes = s.remMin,
                        awakeMinutes = s.awakeMin,
                        awakeCount = if (s.stages.isNotEmpty()) s.awakeCount else null,
                        score = null,
                        stages = s.stages,
                        sourceVendor = ExportVendor.HEALTH_CONNECT,
                    )
                )
            }
        }
    }

    // ---- Heart Rate / Resting HR / SpO2 ----

    private fun emitHeartRates(
        records: List<HeartRateRecord>,
        sink: ParsedRecordSink,
        zoneId: ZoneId,
    ) {
        if (records.isEmpty()) return
        val pointsByDay = LinkedHashMap<String, LinkedHashMap<Long, Pair<Long, Int>>>()
        for (rec in records) {
            for (sample in rec.samples) {
                val bpm = sample.beatsPerMinute.toInt()
                if (bpm !in 25..240) continue
                val tsMs = sample.time.toEpochMilli()
                val day = sample.time.atZone(zoneId).toLocalDate().toString()
                val minuteBucket = sample.time.epochSecond / 60L
                val dayMap = pointsByDay.getOrPut(day) { LinkedHashMap() }
                val prev = dayMap[minuteBucket]
                if (prev == null || tsMs >= prev.first) {
                    dayMap[minuteBucket] = tsMs to bpm
                }
            }
        }
        emitVitalSeries(pointsByDay, ImportedVitalMetric.HEART_RATE, sink)
    }

    private fun emitRestingHeartRates(
        records: List<RestingHeartRateRecord>,
        sink: ParsedRecordSink,
        zoneId: ZoneId,
    ) {
        if (records.isEmpty()) return
        val byDay = LinkedHashMap<String, MutableList<Pair<Long, Int>>>()
        for (rec in records) {
            val bpm = rec.beatsPerMinute.toInt()
            if (bpm !in 25..200) continue
            val day = rec.time.atZone(zoneId).toLocalDate().toString()
            byDay.getOrPut(day) { mutableListOf() }.add(rec.time.toEpochMilli() to bpm)
        }
        for ((day, entries) in byDay.toSortedMap()) {
            val latest = entries.maxByOrNull { it.first } ?: continue
            val values = entries.map { it.second }
            sink.onVitalDaily(
                ImportedVitalDailyRecord(
                    localDate = day,
                    metric = ImportedVitalMetric.RESTING_HR,
                    avgValue = values.average().toFloat(),
                    minValue = values.min(),
                    maxValue = values.max(),
                    latestValue = latest.second,
                    latestTimestampMs = latest.first,
                    sampleCount = values.size,
                    sourceVendor = ExportVendor.HEALTH_CONNECT,
                )
            )
        }
    }

    private fun emitSpo2(
        records: List<OxygenSaturationRecord>,
        sink: ParsedRecordSink,
        zoneId: ZoneId,
    ) {
        if (records.isEmpty()) return
        val pointsByDay = LinkedHashMap<String, LinkedHashMap<Long, Pair<Long, Int>>>()
        for (rec in records) {
            val pct = rec.percentage.value
            if (!pct.isFinite() || pct !in 50.0..100.0) continue
            val value = pct.roundToInt()
            val tsMs = rec.time.toEpochMilli()
            val day = rec.time.atZone(zoneId).toLocalDate().toString()
            val minuteBucket = rec.time.epochSecond / 60L
            val dayMap = pointsByDay.getOrPut(day) { LinkedHashMap() }
            val prev = dayMap[minuteBucket]
            if (prev == null || tsMs >= prev.first) {
                dayMap[minuteBucket] = tsMs to value
            }
        }
        emitVitalSeries(pointsByDay, ImportedVitalMetric.SPO2, sink)
    }

    private fun emitVitalSeries(
        pointsByDay: Map<String, Map<Long, Pair<Long, Int>>>,
        metric: ImportedVitalMetric,
        sink: ParsedRecordSink,
    ) {
        for ((day, minuteMap) in pointsByDay.toSortedMap()) {
            val sorted = minuteMap.values.sortedBy { it.first }
            if (sorted.isEmpty()) continue
            var sum = 0.0
            var minVal = Int.MAX_VALUE
            var maxVal = Int.MIN_VALUE
            for ((tsMs, value) in sorted) {
                sum += value
                if (value < minVal) minVal = value
                if (value > maxVal) maxVal = value
                sink.onVitalPoint(
                    ImportedVitalPointRecord(
                        localDate = day,
                        metric = metric,
                        timestampMs = tsMs,
                        value = value,
                        sourceVendor = ExportVendor.HEALTH_CONNECT,
                    )
                )
            }
            val latest = sorted.last()
            sink.onVitalDaily(
                ImportedVitalDailyRecord(
                    localDate = day,
                    metric = metric,
                    avgValue = (sum / sorted.size).toFloat(),
                    minValue = minVal,
                    maxValue = maxVal,
                    latestValue = latest.second,
                    latestTimestampMs = latest.first,
                    sampleCount = sorted.size,
                    sourceVendor = ExportVendor.HEALTH_CONNECT,
                )
            )
        }
    }

    // ---- Weight & body composition ----

    private fun emitWeights(
        raw: HcRecoveryRawData,
        sink: ParsedRecordSink,
    ) {
        if (raw.weights.isEmpty()) return
        val sortedWeights = raw.weights
            .filter { it.weight.inKilograms.isFinite() && it.weight.inKilograms in 15.0..300.0 }
            .sortedBy { it.time.toEpochMilli() }

        val dedupWeights = mutableListOf<WeightRecord>()
        for (w in sortedWeights) {
            val tsMs = w.time.toEpochMilli()
            val last = dedupWeights.lastOrNull()
            if (last != null && abs(tsMs - last.time.toEpochMilli()) <= BODY_COMP_JOIN_WINDOW_MS) {
                dedupWeights[dedupWeights.lastIndex] = w
            } else {
                dedupWeights.add(w)
            }
        }

        for (w in dedupWeights) {
            val tsMs = w.time.toEpochMilli()
            val weightKg = w.weight.inKilograms.toFloat()
            val bodyFat = nearestWithin(raw.bodyFats, tsMs) { it.time.toEpochMilli() }
                ?.percentage?.value?.toFloat()?.takeIf { it in 2f..75f }
            val waterPct = nearestWithin(raw.bodyWaterMasses, tsMs) { it.time.toEpochMilli() }
                ?.let { (it.mass.inKilograms / w.weight.inKilograms * 100.0).toFloat() }
                ?.takeIf { it in 20f..85f }
            val muscleMassKg = nearestWithin(raw.leanBodyMasses, tsMs) { it.time.toEpochMilli() }
                ?.mass?.inKilograms?.toFloat()?.takeIf { it in 5f..200f }
            val boneMassKg = nearestWithin(raw.boneMasses, tsMs) { it.time.toEpochMilli() }
                ?.mass?.inKilograms?.toFloat()?.takeIf { it in 0.5f..15f }
            val bmrKcal = nearestWithin(raw.bmrs, tsMs) { it.time.toEpochMilli() }
                ?.basalMetabolicRate?.inKilocaloriesPerDay?.roundToInt()?.takeIf { it in 500..6000 }

            sink.onWeight(
                ImportedWeightRecord(
                    timestampMs = tsMs,
                    weightKg = weightKg,
                    bodyFatPct = bodyFat,
                    muscleMassKg = muscleMassKg,
                    waterPct = waterPct,
                    boneMassKg = boneMassKg,
                    bmrKcal = bmrKcal,
                    sourceVendor = ExportVendor.HEALTH_CONNECT,
                )
            )
        }
    }

    private inline fun <T> nearestWithin(
        items: List<T>,
        targetMs: Long,
        windowMs: Long = BODY_COMP_JOIN_WINDOW_MS,
        timeOf: (T) -> Long,
    ): T? {
        var best: T? = null
        var bestDiff = windowMs + 1L
        for (item in items) {
            val diff = abs(timeOf(item) - targetMs)
            if (diff <= windowMs && diff < bestDiff) {
                best = item
                bestDiff = diff
            }
        }
        return best
    }

    // ---- Workouts ----

    private fun emitWorkouts(
        raw: HcRecoveryRawData,
        sink: ParsedRecordSink,
        zoneId: ZoneId,
    ) {
        if (raw.exerciseSessions.isEmpty()) return
        for (session in raw.exerciseSessions.sortedBy { it.startTime.toEpochMilli() }) {
            val startMs = session.startTime.toEpochMilli()
            val endMs = session.endTime.toEpochMilli()
            val durationSec = (endMs - startMs) / 1000L
            if (durationSec < MIN_WORKOUT_SEC) continue

            val distM = raw.distances
                .filter { it.startTime.toEpochMilli() < endMs && it.endTime.toEpochMilli() > startMs }
                .sumOf { it.distance.inMeters.coerceAtLeast(0.0) }
                .takeIf { it > 0.0 }
            val activeKcal = raw.activeCalories
                .filter { it.startTime.toEpochMilli() < endMs && it.endTime.toEpochMilli() > startMs }
                .sumOf { it.energy.inKilocalories.coerceAtLeast(0.0) }
                .roundToInt()
                .takeIf { it > 0 }
            val hrSamples = raw.heartRates
                .filter { it.startTime.toEpochMilli() < endMs && it.endTime.toEpochMilli() > startMs }
                .flatMap { it.samples }
                .filter { it.time.toEpochMilli() in startMs..endMs && it.beatsPerMinute in 25L..240L }
                .map { it.beatsPerMinute.toInt() }
            val avgHr = hrSamples.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
            val maxHr = hrSamples.maxOrNull()
            val avgSpeedMps = distM?.let { it / durationSec.toDouble() }?.takeIf { it in 0.1..25.0 }
            val day = session.startTime.atZone(zoneId).toLocalDate().toString()

            sink.onWorkout(
                ImportedWorkoutRecord(
                    localDate = day,
                    startMs = startMs,
                    endMs = endMs,
                    durationSec = durationSec.toInt(),
                    category = VitaBridgeWorkoutAssembler.mapHcExerciseType(session.exerciseType),
                    sportTypeKey = session.exerciseType.toString(),
                    distanceMeters = distM,
                    activeKcal = activeKcal,
                    avgHeartRate = avgHr,
                    maxHeartRate = maxHr,
                    avgSpeedMps = avgSpeedMps,
                    sourceVendor = ExportVendor.HEALTH_CONNECT,
                )
            )
        }
    }
}
