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

import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.google.gson.annotations.SerializedName
import nodomain.freeyourgadget.gadgetbridge.util.gson.GsonSerialized
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

object VitaBridgeJson {
    val gson: Gson = GsonBuilder()
        .disableHtmlEscaping()
        .create()

    fun toJson(envelope: VitaBridgeEnvelope): String = gson.toJson(envelope)

    fun formatTimestamp(
        instant: Instant,
        zoneId: ZoneId = ZoneId.systemDefault(),
        explicitOffset: ZoneOffset? = null
    ): String {
        val offset = explicitOffset ?: zoneId.rules.getOffset(instant)
        return OffsetDateTime.ofInstant(instant, offset)
            .format(DateTimeFormatter.ISO_OFFSET_DATE_TIME)
    }
}

@GsonSerialized
data class VitaBridgeEnvelope(
    @SerializedName("schema_version") val schemaVersion: Int = 1,
    @SerializedName("delivery_id") val deliveryId: String,
    @SerializedName("sent_at") val sentAt: String,
    @SerializedName("timezone") val timezone: String,
    @SerializedName("kind") val kind: String,
    @SerializedName("app") val app: AppInfo? = null,
    @SerializedName("sync") val sync: SyncPayload? = null,
    @SerializedName("event") val event: EventPayload? = null,
    @SerializedName("devices") val devices: List<DeviceStatusSnapshot>? = null
)

@GsonSerialized
data class AppInfo(
    @SerializedName("flavor") val flavor: String,
    @SerializedName("version_name") val versionName: String,
    @SerializedName("version_code") val versionCode: Int
)

@GsonSerialized
data class SyncPayload(
    @SerializedName("mode") val mode: String,
    @SerializedName("window_start") val windowStart: String? = null,
    @SerializedName("window_end") val windowEnd: String,
    @SerializedName("hc_token_before") val hcTokenBefore: String? = null,
    @SerializedName("hc_token_after") val hcTokenAfter: String? = null,
    @SerializedName("records") val records: SyncRecords = SyncRecords(),
    @SerializedName("deletions") val deletions: List<DeletionEntry> = emptyList()
) {
    fun totalRecordCount(): Int = records.totalCount() + deletions.size
}

@GsonSerialized
data class SyncRecords(
    @SerializedName("weight") val weight: List<WeightEntry> = emptyList(),
    @SerializedName("body_fat") val bodyFat: List<PercentageEntry> = emptyList(),
    @SerializedName("body_water_mass") val bodyWaterMass: List<MassEntry> = emptyList(),
    @SerializedName("lean_body_mass") val leanBodyMass: List<MassEntry> = emptyList(),
    @SerializedName("bone_mass") val boneMass: List<MassEntry> = emptyList(),
    @SerializedName("basal_metabolic_rate") val basalMetabolicRate: List<BmrEntry> = emptyList(),
    @SerializedName("sleep_sessions") val sleepSessions: List<SleepSessionEntry> = emptyList(),
    @SerializedName("heart_rate") val heartRate: List<HeartRateSeriesEntry> = emptyList(),
    @SerializedName("resting_heart_rate") val restingHeartRate: List<HeartRatePointEntry> = emptyList(),
    @SerializedName("hrv_rmssd") val hrvRmssd: List<HrvEntry> = emptyList(),
    @SerializedName("spo2") val spo2: List<PercentageEntry> = emptyList(),
    @SerializedName("steps") val steps: List<StepsEntry> = emptyList(),
    @SerializedName("exercise_sessions") val exerciseSessions: List<ExerciseSessionEntry> = emptyList(),
    @SerializedName("active_calories_burned") val activeCaloriesBurned: List<CaloriesEntry> = emptyList(),
    @SerializedName("total_calories_burned") val totalCaloriesBurned: List<CaloriesEntry> = emptyList(),
    @SerializedName("distance") val distance: List<DistanceEntry> = emptyList()
) {
    fun totalCount(): Int =
        weight.size +
            bodyFat.size +
            bodyWaterMass.size +
            leanBodyMass.size +
            boneMass.size +
            basalMetabolicRate.size +
            sleepSessions.size +
            heartRate.size +
            restingHeartRate.size +
            hrvRmssd.size +
            spo2.size +
            steps.size +
            exerciseSessions.size +
            activeCaloriesBurned.size +
            totalCaloriesBurned.size +
            distance.size
}

@GsonSerialized
data class WeightEntry(
    @SerializedName("hc_id") val hcId: String,
    @SerializedName("client_record_id") val clientRecordId: String? = null,
    @SerializedName("data_origin") val dataOrigin: String,
    @SerializedName("time") val time: String,
    @SerializedName("weight_kg") val weightKg: Double
)

@GsonSerialized
data class PercentageEntry(
    @SerializedName("hc_id") val hcId: String,
    @SerializedName("client_record_id") val clientRecordId: String? = null,
    @SerializedName("data_origin") val dataOrigin: String,
    @SerializedName("time") val time: String,
    @SerializedName("percentage") val percentage: Double
)

@GsonSerialized
data class MassEntry(
    @SerializedName("hc_id") val hcId: String,
    @SerializedName("client_record_id") val clientRecordId: String? = null,
    @SerializedName("data_origin") val dataOrigin: String,
    @SerializedName("time") val time: String,
    @SerializedName("mass_kg") val massKg: Double
)

@GsonSerialized
data class BmrEntry(
    @SerializedName("hc_id") val hcId: String,
    @SerializedName("client_record_id") val clientRecordId: String? = null,
    @SerializedName("data_origin") val dataOrigin: String,
    @SerializedName("time") val time: String,
    @SerializedName("kcal_per_day") val kcalPerDay: Double
)

@GsonSerialized
data class SleepStageEntry(
    @SerializedName("start_time") val startTime: String,
    @SerializedName("end_time") val endTime: String,
    @SerializedName("stage") val stage: Int
)

@GsonSerialized
data class SleepSessionEntry(
    @SerializedName("hc_id") val hcId: String,
    @SerializedName("client_record_id") val clientRecordId: String? = null,
    @SerializedName("data_origin") val dataOrigin: String,
    @SerializedName("start_time") val startTime: String,
    @SerializedName("end_time") val endTime: String,
    @SerializedName("title") val title: String? = null,
    @SerializedName("notes") val notes: String? = null,
    @SerializedName("stages") val stages: List<SleepStageEntry> = emptyList()
)

@GsonSerialized
data class HeartRateSampleEntry(
    @SerializedName("time") val time: String,
    @SerializedName("bpm") val bpm: Long
)

@GsonSerialized
data class HeartRateSeriesEntry(
    @SerializedName("hc_id") val hcId: String,
    @SerializedName("client_record_id") val clientRecordId: String? = null,
    @SerializedName("data_origin") val dataOrigin: String,
    @SerializedName("start_time") val startTime: String,
    @SerializedName("end_time") val endTime: String,
    @SerializedName("samples") val samples: List<HeartRateSampleEntry> = emptyList()
)

@GsonSerialized
data class HeartRatePointEntry(
    @SerializedName("hc_id") val hcId: String,
    @SerializedName("client_record_id") val clientRecordId: String? = null,
    @SerializedName("data_origin") val dataOrigin: String,
    @SerializedName("time") val time: String,
    @SerializedName("bpm") val bpm: Long
)

@GsonSerialized
data class HrvEntry(
    @SerializedName("hc_id") val hcId: String,
    @SerializedName("client_record_id") val clientRecordId: String? = null,
    @SerializedName("data_origin") val dataOrigin: String,
    @SerializedName("time") val time: String,
    @SerializedName("rmssd_ms") val rmssdMs: Double
)

@GsonSerialized
data class StepsEntry(
    @SerializedName("hc_id") val hcId: String,
    @SerializedName("client_record_id") val clientRecordId: String? = null,
    @SerializedName("data_origin") val dataOrigin: String,
    @SerializedName("start_time") val startTime: String,
    @SerializedName("end_time") val endTime: String,
    @SerializedName("count") val count: Long
)

@GsonSerialized
data class ExerciseSegmentEntry(
    @SerializedName("start_time") val startTime: String,
    @SerializedName("end_time") val endTime: String,
    @SerializedName("segment_type") val segmentType: Int,
    @SerializedName("repetitions") val repetitions: Int
)

@GsonSerialized
data class ExerciseSessionEntry(
    @SerializedName("hc_id") val hcId: String,
    @SerializedName("client_record_id") val clientRecordId: String? = null,
    @SerializedName("data_origin") val dataOrigin: String,
    @SerializedName("start_time") val startTime: String,
    @SerializedName("end_time") val endTime: String,
    @SerializedName("exercise_type") val exerciseType: Int,
    @SerializedName("title") val title: String? = null,
    @SerializedName("notes") val notes: String? = null,
    @SerializedName("segments") val segments: List<ExerciseSegmentEntry> = emptyList()
)

@GsonSerialized
data class CaloriesEntry(
    @SerializedName("hc_id") val hcId: String,
    @SerializedName("client_record_id") val clientRecordId: String? = null,
    @SerializedName("data_origin") val dataOrigin: String,
    @SerializedName("start_time") val startTime: String,
    @SerializedName("end_time") val endTime: String,
    @SerializedName("kcal") val kcal: Double
)

@GsonSerialized
data class DistanceEntry(
    @SerializedName("hc_id") val hcId: String,
    @SerializedName("client_record_id") val clientRecordId: String? = null,
    @SerializedName("data_origin") val dataOrigin: String,
    @SerializedName("start_time") val startTime: String,
    @SerializedName("end_time") val endTime: String,
    @SerializedName("meters") val meters: Double
)

@GsonSerialized
data class DeletionEntry(
    @SerializedName("hc_id") val hcId: String
)

@GsonSerialized
data class EventPayload(
    @SerializedName("type") val type: String,
    @SerializedName("occurred_at") val occurredAt: String,
    @SerializedName("device") val device: EventDeviceInfo? = null,
    @SerializedName("payload") val payload: Map<String, Any?> = emptyMap()
)

@GsonSerialized
data class EventDeviceInfo(
    @SerializedName("name") val name: String,
    @SerializedName("type") val type: String
)

@GsonSerialized
data class DeviceStatusSnapshot(
    @SerializedName("name") val name: String,
    @SerializedName("type") val type: String,
    @SerializedName("address_hash") val addressHash: String,
    @SerializedName("battery_percent") val batteryPercent: Int? = null,
    @SerializedName("state") val state: String
)
