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
import org.json.JSONArray
import java.time.Instant
import java.time.ZoneId

enum class ExportVendor(val id: String, val experimental: Boolean) {
    ZEPP_LIFE("zepp_life", experimental = false),
    MI_FITNESS("mi_fitness", experimental = false),
    HUAWEI_HEALTH("huawei_health", experimental = true),
    HEALTH_CONNECT("health_connect", experimental = false);

    companion object {
        fun fromId(id: String?): ExportVendor? = entries.firstOrNull { it.id == id }
    }
}

enum class ImportedVitalMetric(val id: String) {
    HEART_RATE("heart_rate"),
    RESTING_HR("resting_hr"),
    SPO2("spo2"),
    STRESS("stress");

    companion object {
        fun fromId(id: String?): ImportedVitalMetric? = entries.firstOrNull { it.id == id }
    }
}

data class ImportedWeightRecord(
    val rowId: Long = 0L,
    val batchId: String = "",
    val importedAtMs: Long = 0L,
    val timestampMs: Long,
    val weightKg: Float,
    val bodyFatPct: Float? = null,
    val muscleMassKg: Float? = null,
    val waterPct: Float? = null,
    val boneMassKg: Float? = null,
    val visceralFat: Float? = null,
    val bmrKcal: Int? = null,
    val bmi: Float? = null,
    val sourceVendor: ExportVendor
)

data class ImportedDailyActivityRecord(
    val batchId: String = "",
    val importedAtMs: Long = 0L,
    val localDate: String,
    val steps: Int,
    val distanceMeters: Int? = null,
    val activeKcal: Int? = null,
    val activeMinutes: Int? = null,
    val sourceVendor: ExportVendor
)

data class ImportedSleepStage(
    val stage: String,
    val startMs: Long,
    val endMs: Long
) {
    companion object {
        const val STAGE_DEEP = "deep"
        const val STAGE_LIGHT = "light"
        const val STAGE_REM = "rem"
        const val STAGE_AWAKE = "awake"
    }
}

/**
 * R8-safe compact JSON codec for sleep stage intervals: `[[startMs,endMs,code],...]`
 * where `1=deep, 2=light, 3=rem, 4=awake`, capped at 300 stages per session.
 */
object SleepStagesCodec {
    private const val CODE_DEEP = 1
    private const val CODE_LIGHT = 2
    private const val CODE_REM = 3
    private const val CODE_AWAKE = 4

    fun encode(stages: List<ImportedSleepStage>): String? {
        if (stages.isEmpty()) return null
        val sb = StringBuilder(stages.size.coerceAtMost(VendorSanityBounds.MAX_SLEEP_STAGES_PER_SESSION) * 32 + 2)
        sb.append('[')
        var written = 0
        for (stage in stages) {
            if (written >= VendorSanityBounds.MAX_SLEEP_STAGES_PER_SESSION) break
            val code = stageToCode(stage.stage) ?: continue
            if (stage.endMs <= stage.startMs) continue
            if (written > 0) sb.append(',')
            sb.append('[').append(stage.startMs).append(',').append(stage.endMs).append(',').append(code).append(']')
            written++
        }
        if (written == 0) return null
        sb.append(']')
        return sb.toString()
    }

    fun decode(json: String?): List<ImportedSleepStage> {
        if (json.isNullOrBlank()) return emptyList()
        return try {
            val arr = JSONArray(json)
            val limit = arr.length().coerceAtMost(VendorSanityBounds.MAX_SLEEP_STAGES_PER_SESSION)
            val result = ArrayList<ImportedSleepStage>(limit)
            for (i in 0 until limit) {
                val tuple = arr.optJSONArray(i) ?: continue
                if (tuple.length() < 3) continue
                val startMs = tuple.optLong(0, -1L)
                val endMs = tuple.optLong(1, -1L)
                val code = tuple.optInt(2, -1)
                val stageName = codeToStage(code) ?: continue
                if (startMs > 0L && endMs > startMs) {
                    result.add(ImportedSleepStage(stage = stageName, startMs = startMs, endMs = endMs))
                }
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun stageToCode(stage: String): Int? = when (stage) {
        ImportedSleepStage.STAGE_DEEP -> CODE_DEEP
        ImportedSleepStage.STAGE_LIGHT -> CODE_LIGHT
        ImportedSleepStage.STAGE_REM -> CODE_REM
        ImportedSleepStage.STAGE_AWAKE -> CODE_AWAKE
        else -> null
    }

    private fun codeToStage(code: Int): String? = when (code) {
        CODE_DEEP -> ImportedSleepStage.STAGE_DEEP
        CODE_LIGHT -> ImportedSleepStage.STAGE_LIGHT
        CODE_REM -> ImportedSleepStage.STAGE_REM
        CODE_AWAKE -> ImportedSleepStage.STAGE_AWAKE
        else -> null
    }
}

data class ImportedSleepRecord(
    val batchId: String = "",
    val importedAtMs: Long = 0L,
    val localDate: String,
    val startMs: Long,
    val endMs: Long,
    val isNap: Boolean,
    val totalMinutes: Int,
    val deepMinutes: Int,
    val lightMinutes: Int,
    val remMinutes: Int,
    val awakeMinutes: Int,
    val awakeCount: Int? = null,
    val score: Int? = null,
    val stages: List<ImportedSleepStage> = emptyList(),
    val sourceVendor: ExportVendor
)

data class ImportedVitalDailyRecord(
    val batchId: String = "",
    val importedAtMs: Long = 0L,
    val localDate: String,
    val metric: ImportedVitalMetric,
    val avgValue: Float,
    val minValue: Int,
    val maxValue: Int,
    val latestValue: Int,
    val latestTimestampMs: Long,
    val sampleCount: Int,
    val sourceVendor: ExportVendor
)

data class ImportedVitalPointRecord(
    val batchId: String = "",
    val importedAtMs: Long = 0L,
    val localDate: String,
    val metric: ImportedVitalMetric,
    val timestampMs: Long,
    val value: Int,
    val sourceVendor: ExportVendor
)

data class ImportedWorkoutRecord(
    val batchId: String = "",
    val importedAtMs: Long = 0L,
    val localDate: String,
    val startMs: Long,
    val endMs: Long,
    val durationSec: Int,
    val category: WorkoutCategory,
    val sportTypeKey: String? = null,
    val distanceMeters: Double? = null,
    val activeKcal: Int? = null,
    val avgHeartRate: Int? = null,
    val maxHeartRate: Int? = null,
    val avgSpeedMps: Double? = null,
    val elevationGainMeters: Double? = null,
    val avgCadenceSpm: Int? = null,
    val sourceVendor: ExportVendor
)

data class ImportBatchSummary(
    val batchId: String,
    val vendor: ExportVendor,
    val fileName: String,
    val fileSha256: String,
    val importedAtMs: Long,
    val dateMin: String?,
    val dateMax: String?,
    val weightCount: Int,
    val dailyActivityCount: Int,
    val sleepCount: Int,
    val vitalDailyCount: Int,
    val vitalPointCount: Int,
    val workoutCount: Int = 0
) {
    val totalRecordCount: Int
        get() = weightCount + dailyActivityCount + sleepCount + vitalDailyCount + vitalPointCount + workoutCount
}

data class VendorParseReport(
    val vendor: ExportVendor,
    val detectedFiles: List<String>,
    val warnings: List<String> = emptyList(),
    val skippedMalformedRows: Int = 0,
    val skippedSubUserWeights: Int = 0
)

data class VendorExportPreview(
    val vendor: ExportVendor,
    val detectedFiles: List<String>,
    val dateMin: String?,
    val dateMax: String?,
    val weightCount: Int,
    val dailyActivityCount: Int,
    val sleepCount: Int,
    val vitalDailyCount: Int,
    val vitalPointCount: Int,
    val workoutCount: Int = 0,
    val warnings: List<String>,
    val alreadyImportedBatchId: String? = null,
    val existingBatchCanUpgrade: Boolean = false,
    val overlappingBatches: List<ImportBatchSummary> = emptyList(),
    val skippedSubUserWeights: Int = 0
) {
    val totalRecordCount: Int
        get() = weightCount + dailyActivityCount + sleepCount + vitalDailyCount + vitalPointCount + workoutCount
}

/**
 * Streaming callback interface receiving normalized records during archive parsing.
 */
interface ParsedRecordSink {
    fun onWeight(record: ImportedWeightRecord)
    fun onDailyActivity(record: ImportedDailyActivityRecord)
    fun onSleep(record: ImportedSleepRecord)
    fun onVitalDaily(record: ImportedVitalDailyRecord)
    fun onVitalPoint(record: ImportedVitalPointRecord)
    fun onWorkout(record: ImportedWorkoutRecord) = Unit
}

/**
 * Zero-retention sink used for dry-run previews: tracks only counts and min/max local dates.
 */
class CountingPreviewSink(
    private val zoneId: ZoneId = ZoneId.systemDefault()
) : ParsedRecordSink {
    var weightCount: Int = 0
        private set
    var dailyActivityCount: Int = 0
        private set
    var sleepCount: Int = 0
        private set
    var vitalDailyCount: Int = 0
        private set
    var vitalPointCount: Int = 0
        private set
    var workoutCount: Int = 0
        private set
    var dateMin: String? = null
        private set
    var dateMax: String? = null
        private set

    val totalCount: Int
        get() = weightCount + dailyActivityCount + sleepCount + vitalDailyCount + vitalPointCount + workoutCount

    override fun onWeight(record: ImportedWeightRecord) {
        weightCount++
        val day = Instant.ofEpochMilli(record.timestampMs).atZone(zoneId).toLocalDate().toString()
        recordDate(day)
    }

    override fun onDailyActivity(record: ImportedDailyActivityRecord) {
        dailyActivityCount++
        recordDate(record.localDate)
    }

    override fun onSleep(record: ImportedSleepRecord) {
        sleepCount++
        recordDate(record.localDate)
    }

    override fun onVitalDaily(record: ImportedVitalDailyRecord) {
        vitalDailyCount++
        recordDate(record.localDate)
    }

    override fun onVitalPoint(record: ImportedVitalPointRecord) {
        vitalPointCount++
        recordDate(record.localDate)
    }

    override fun onWorkout(record: ImportedWorkoutRecord) {
        workoutCount++
        recordDate(record.localDate)
    }

    private fun recordDate(localDate: String) {
        if (localDate.length != 10) return
        val curMin = dateMin
        if (curMin == null || localDate < curMin) dateMin = localDate
        val curMax = dateMax
        if (curMax == null || localDate > curMax) dateMax = localDate
    }
}

/**
 * In-memory collector sink primarily for tests and small inspections.
 */
class CollectingRecordSink : ParsedRecordSink {
    val weights = mutableListOf<ImportedWeightRecord>()
    val dailyActivities = mutableListOf<ImportedDailyActivityRecord>()
    val sleeps = mutableListOf<ImportedSleepRecord>()
    val vitalDailies = mutableListOf<ImportedVitalDailyRecord>()
    val vitalPoints = mutableListOf<ImportedVitalPointRecord>()
    val workouts = mutableListOf<ImportedWorkoutRecord>()

    override fun onWeight(record: ImportedWeightRecord) {
        weights.add(record)
    }

    override fun onDailyActivity(record: ImportedDailyActivityRecord) {
        dailyActivities.add(record)
    }

    override fun onSleep(record: ImportedSleepRecord) {
        sleeps.add(record)
    }

    override fun onVitalDaily(record: ImportedVitalDailyRecord) {
        vitalDailies.add(record)
    }

    override fun onVitalPoint(record: ImportedVitalPointRecord) {
        vitalPoints.add(record)
    }

    override fun onWorkout(record: ImportedWorkoutRecord) {
        workouts.add(record)
    }
}
