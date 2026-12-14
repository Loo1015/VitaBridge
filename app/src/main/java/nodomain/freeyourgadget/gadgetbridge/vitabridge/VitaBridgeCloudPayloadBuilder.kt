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

import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.SleepSessionRecord
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ImportedWeightRecord
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.TodaySnapshot
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.notes.VitaBridgeStrengthNotesParser
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track.KmSplit
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track.TrackSample
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track.TrackSummary
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track.VitaBridgeTrackAnalytics
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track.VitaBridgeWorkoutTrackLoader
import org.json.JSONArray
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Pure, R8-safe (`org.json`) whitelist serializer for `SINK_CLOUD` (`POST /v1/ingest`).
 *
 * Enforces:
 * - Structured record types (`daily_summary`, `sleep_session`, `body_composition`,
 *   `exercise_session`, `vital_point`) plus optional rolling hot-window on-demand series
 *   (`intraday_series`, `workout_series`).
 * - Explicit local calendar date (`local_date: YYYY-MM-DD`) and offset ISO-8601 timestamps.
 * - Strict identity & communications blacklist removal everywhere (Bluetooth MAC, real name,
 *   phone, email, avatar, notifications, alarms, watchfaces) plus defensive stripping of legacy
 *   unstructured raw sensor/GPS keys; `route_points` is strictly opt-in (`includeWorkoutRoutes`,
 *   default `false`) and scoped to `exercise_session`.
 * - Decouples structured `strength_exercises` (uploaded by default, incl. drop-set `parts`) from
 *   personal free-text `notes` (gated behind `includeWorkoutNotes`, default `false`).
 */
object VitaBridgeCloudPayloadBuilder {

    const val TYPE_DAILY_SUMMARY = "daily_summary"
    const val TYPE_SLEEP_SESSION = "sleep_session"
    const val TYPE_BODY_COMPOSITION = "body_composition"
    const val TYPE_EXERCISE_SESSION = "exercise_session"
    const val TYPE_VITAL_POINT = "vital_point"
    const val TYPE_INTRADAY_SERIES = "intraday_series"
    const val TYPE_WORKOUT_SERIES = "workout_series"

    const val MODE_LIVE = "live"
    const val MODE_BACKFILL = "backfill"

    const val MAX_SLEEP_STAGES = 300
    const val MAX_ROUTE_POINTS = 300
    const val DEFAULT_ROUTE_TRIM_METERS = 200.0
    const val MAX_KM_SPLITS = 250
    const val MAX_INTRADAY_MINUTES = 1500
    const val MAX_WORKOUT_SERIES_POINTS = 3600

    private const val NAP_MAX_MINUTES = 180
    private const val BODY_COMP_PAIR_WINDOW_MS = 120_000L
    private const val BODY_DEDUP_WINDOW_MS = 180_000L
    private const val BODY_DEDUP_WEIGHT_DELTA_KG = 0.21
    private const val SLEEP_DEDUP_BOUNDARY_MS = 1_800_000L
    private const val SLEEP_DEDUP_OVERLAP_RATIO = 0.50
    private const val EXERCISE_DEDUP_BOUNDARY_MS = 300_000L
    private const val EXERCISE_DEDUP_OVERLAP_RATIO = 0.50
    private const val EXERCISE_DEDUP_STRICT_OVERLAP_RATIO = 0.70
    private const val VITAL_DEDUP_EPSILON = 0.05
    private const val HR_TRACK_ENRICH_WINDOW_MS = 90_000L
    private const val MG_DL_PER_MMOL_L = 18.0182

    private val BLACKLISTED_KEYS = setOf(
        "mac_address",
        "bluetooth_address",
        "bt_address",
        "real_name",
        "full_name",
        "phone",
        "phone_number",
        "email",
        "avatar",
        "avatar_base64",
        "notification_body",
        "notification_text",
        "alarms",
        "watchface_files",
    )

    // Legacy unstructured GPS/raw-sensor dump keys remain stripped everywhere because Batch 2
    // uses explicit bounded fields (`exercise_session.route_points`, `intraday_series.values`,
    // `workout_series.t_sec`/channels).
    private val DISALLOWED_UNSTRUCTURED_SENSOR_KEYS = setOf(
        "route",
        "gps_points",
        "gps_route",
        "coordinates",
        "latitude",
        "longitude",
        "lat",
        "lng",
        "lon",
        "raw_samples",
        "samples",
        "hr_series",
        "heart_rate_samples",
        "speed_samples",
        "deltas",
    )

    data class UserContext(
        val heightCm: Int = 0,
        val ageYears: Int = 28,
        val calibrationWaistCm: Float? = null,
        val includeWorkoutNotes: Boolean = false,
        val includeWorkoutRoutes: Boolean = false,
        val hideRouteEndpoints: Boolean = true,
    )

    data class WorkoutSeriesPoint(
        val timeMs: Long,
        val hrBpm: Int? = null,
        val paceSecPerKm: Int? = null,
        val altitudeM: Double? = null,
        val cadenceSpm: Int? = null,
    )

    data class CloudRecord(
        val recordType: String,
        val recordKey: String,
        val localDate: String,
        val recordedAt: String,
        val payload: JSONObject,
    ) {
        fun toJsonObject(): JSONObject = JSONObject()
            .put("record_type", recordType)
            .put("record_key", recordKey)
            .put("local_date", localDate)
            .put("recorded_at", recordedAt)
            .put("payload", sanitizeJsonObject(payload, recordType = recordType))
    }

    data class CloudDeletion(
        val recordKey: String,
        val recordType: String? = null,
    ) {
        fun toJsonObject(): JSONObject = JSONObject().apply {
            put("record_key", recordKey)
            if (!recordType.isNullOrBlank()) put("record_type", recordType)
        }
    }

    data class CloudEvent(
        val clientEventId: String,
        val eventType: String,
        val localDate: String,
        val occurredAt: String,
        val device: JSONObject? = null,
        val payload: JSONObject = JSONObject(),
    ) {
        fun toJsonObject(): JSONObject = JSONObject().apply {
            put("client_event_id", clientEventId)
            put("event_type", eventType)
            put("local_date", localDate)
            put("occurred_at", occurredAt)
            if (device != null) put("device", sanitizeJsonObject(device))
            put("payload", sanitizeJsonObject(payload))
        }
    }

    fun localDateFromIso(iso: String, zoneId: ZoneId): String =
        runCatching { OffsetDateTime.parse(iso).atZoneSameInstant(zoneId).toLocalDate().toString() }
            .getOrElse {
                runCatching { Instant.parse(iso).atZone(zoneId).toLocalDate().toString() }
                    .getOrElse { iso.take(10) }
            }

    fun epochMsFromIso(iso: String): Long =
        runCatching { OffsetDateTime.parse(iso).toInstant().toEpochMilli() }
            .getOrElse { runCatching { Instant.parse(iso).toEpochMilli() }.getOrDefault(0L) }

    fun deterministicEventId(eventType: String, deviceHash: String?, occurredAtMs: Long): String {
        val dev = deviceHash?.trim()?.takeIf { it.isNotEmpty() } ?: "app"
        return "$eventType:$dev:$occurredAtMs"
    }

    fun computeBmi(weightKg: Double, heightCm: Int): Double? {
        if (weightKg <= 0.0 || heightCm !in 50..260) return null
        val hm = heightCm / 100.0
        return round1(weightKg / (hm * hm))
    }

    /**
     * Computes Z1..Z5 time allocation (minutes) matching [VitaBridgeWorkoutDetailActivity.renderHrZones]
     * (`<60% / 60-70% / 70-80% / 80-90% / >=90%` of estimated max HR) and drops raw HR points.
     */
    fun computeHrZonesMinutes(
        hrSamplesBpm: List<Float>,
        totalDurationMinutes: Int,
        ageYears: Int,
    ): JSONObject? {
        val valid = hrSamplesBpm.filter { it.isFinite() && it in 30f..240f }
        if (valid.isEmpty() || totalDurationMinutes <= 0) return null
        val maxHr = VitaBridgeCalorieEstimator.estimateMaxHr(ageYears).toFloat().coerceAtLeast(120f)
        val counts = IntArray(5)
        for (bpm in valid) {
            val pct = bpm / maxHr
            val idx = when {
                pct < 0.60f -> 0
                pct < 0.70f -> 1
                pct < 0.80f -> 2
                pct < 0.90f -> 3
                else -> 4
            }
            counts[idx]++
        }
        val n = valid.size.toDouble()
        return JSONObject()
            .put("z1_warmup", round1(totalDurationMinutes * (counts[0] / n)))
            .put("z2_fat_burn", round1(totalDurationMinutes * (counts[1] / n)))
            .put("z3_aerobic", round1(totalDurationMinutes * (counts[2] / n)))
            .put("z4_threshold", round1(totalDurationMinutes * (counts[3] / n)))
            .put("z5_max", round1(totalDurationMinutes * (counts[4] / n)))
    }

    /**
     * Builds whitelisted cloud records from Health Connect [SyncRecords] (live delta or window read).
     * Emits coordinate-free `km_splits` and structured `strength_exercises` by default; gates
     * personal free-text `notes` behind [UserContext.includeWorkoutNotes] and simplified GPS
     * `route_points` behind [UserContext.includeWorkoutRoutes]. When [includeHighResSeries] is
     * `true` (rolling 30-day live hot cache), also emits per-workout `workout_series` curves.
     */
    fun fromSyncRecords(
        records: SyncRecords,
        zoneId: ZoneId,
        user: UserContext,
        aggregateDailySummaries: Boolean = true,
        includeHighResSeries: Boolean = false,
    ): List<CloudRecord> {
        val out = mutableListOf<CloudRecord>()

        // Flatten heart-rate and speed points in memory to derive daily/sleep/workout stats & optional series.
        val hrPoints = ArrayList<Pair<Long, Long>>()
        for (series in records.heartRate) {
            for (s in series.samples) {
                if (s.bpm in 30..240) {
                    hrPoints.add(epochMsFromIso(s.time) to s.bpm)
                }
            }
        }
        val speedPoints = if (includeHighResSeries) {
            val sp = ArrayList<Pair<Long, Double>>()
            for (series in records.speed) {
                for (s in series.samples) {
                    if (s.metersPerSecond.isFinite() && s.metersPerSecond > 0.0) {
                        sp.add(epochMsFromIso(s.time) to s.metersPerSecond)
                    }
                }
            }
            sp
        } else {
            emptyList()
        }

        if (aggregateDailySummaries) {
            out.addAll(buildDailySummariesFromHc(records, hrPoints, zoneId))
        }

        // Sleep sessions (structured durations + nap classification + derived sleep HR stats).
        val sleepByDate = records.sleepSessions.groupBy { localDateFromIso(it.endTime, zoneId) }
        for ((localDate, daySessions) in sleepByDate) {
            val durations = daySessions.associateWith { computeSleepStats(it) }
            val longestKey = daySessions.maxByOrNull { durations.getValue(it).totalSleepMinutes }?.hcId
            for (session in daySessions) {
                val st = durations.getValue(session)
                val startMs = epochMsFromIso(session.startTime)
                val endMs = epochMsFromIso(session.endTime)
                val isNap = st.totalSleepMinutes in 1 until NAP_MAX_MINUTES &&
                    (daySessions.size > 1 && session.hcId != longestKey)
                val sleepHrs = if (startMs > 0 && endMs > startMs) {
                    hrPoints.filter { (t, _) -> t in startMs..endMs }.map { it.second }
                } else emptyList()

                val payload = JSONObject()
                    .put("start_time", session.startTime)
                    .put("end_time", session.endTime)
                    .put("is_nap", isNap)
                    .put("total_sleep_minutes", st.totalSleepMinutes)
                    .put("deep_minutes", st.deepMinutes)
                    .put("light_minutes", st.lightMinutes)
                    .put("rem_minutes", st.remMinutes)
                    .put("awake_minutes", st.awakeMinutes)
                    .put("awake_count", st.awakeCount)
                    .put("data_origin", session.dataOrigin)
                if (sleepHrs.isNotEmpty()) {
                    payload.put("sleep_hr_avg", round1(sleepHrs.average()))
                    payload.put("sleep_hr_min", sleepHrs.min())
                    payload.put("sleep_hr_max", sleepHrs.max())
                }
                buildSleepStagesFromHc(session.stages, zoneId)?.let {
                    payload.put("stages", it)
                }
                out.add(
                    CloudRecord(
                        recordType = TYPE_SLEEP_SESSION,
                        recordKey = "hc:${session.hcId}",
                        localDate = localDate,
                        recordedAt = session.endTime,
                        payload = payload,
                    ),
                )
            }
        }

        // Body composition: anchor on WeightEntry and pair nearest same-window fat/lean/water/bone/bmr.
        val bodyFats = records.bodyFat.map { epochMsFromIso(it.time) to it }
        val leanMasses = records.leanBodyMass.map { epochMsFromIso(it.time) to it }
        val waterMasses = records.bodyWaterMass.map { epochMsFromIso(it.time) to it }
        val boneMasses = records.boneMass.map { epochMsFromIso(it.time) to it }
        val bmrs = records.basalMetabolicRate.map { epochMsFromIso(it.time) to it }
        for (w in records.weight) {
            val tsMs = epochMsFromIso(w.time)
            val bf = nearestWithin(bodyFats, tsMs)?.percentage
            val lean = nearestWithin(leanMasses, tsMs)?.massKg
            val water = nearestWithin(waterMasses, tsMs)?.massKg
            val bone = nearestWithin(boneMasses, tsMs)?.massKg
            val bmr = nearestWithin(bmrs, tsMs)?.kcalPerDay
            val payload = JSONObject()
                .put("time", w.time)
                .put("weight_kg", round2(w.weightKg))
                .put("data_origin", w.dataOrigin)
            computeBmi(w.weightKg, user.heightCm)?.let { payload.put("bmi", it) }
            bf?.let { payload.put("body_fat_percent", round1(it)) }
            lean?.let { payload.put("lean_body_mass_kg", round2(it)) }
            water?.let { payload.put("body_water_mass_kg", round2(it)) }
            bone?.let { payload.put("bone_mass_kg", round2(it)) }
            bmr?.let { payload.put("bmr_kcal", it.roundToInt()) }
            out.add(
                CloudRecord(
                    recordType = TYPE_BODY_COMPOSITION,
                    recordKey = "hc:${w.hcId}",
                    localDate = localDateFromIso(w.time, zoneId),
                    recordedAt = w.time,
                    payload = payload,
                ),
            )
        }

        // Exercise sessions: coordinate-free `km_splits` & structured `strength_exercises` are ON
        // by default; free-text `notes` & simplified `route_points` stay gated behind opt-in switches.
        for (ex in records.exerciseSessions) {
            val startMs = epochMsFromIso(ex.startTime)
            val endMs = epochMsFromIso(ex.endTime)
            val durMin = if (endMs > startMs) ((endMs - startMs) / 60_000L).toInt().coerceAtLeast(1) else 0
            val exHrTimed = if (startMs > 0 && endMs > startMs) {
                hrPoints.filter { (t, _) -> t in startMs..endMs }.map { it.first to it.second.toInt() }
            } else emptyList()
            val exHrs = exHrTimed.map { it.second.toFloat() }
            val exDist = records.distance
                .filter { overlaps(epochMsFromIso(it.startTime), epochMsFromIso(it.endTime), startMs, endMs) }
                .sumOf { it.meters }
                .takeIf { it > 0.0 }
            val exActiveKcal = records.activeCaloriesBurned
                .filter { overlaps(epochMsFromIso(it.startTime), epochMsFromIso(it.endTime), startMs, endMs) }
                .sumOf { it.kcal }
                .takeIf { it > 0.0 }

            val trackSummary = if (ex.route.isNotEmpty()) {
                val rawSamples = ex.route.map { pt ->
                    TrackSample(
                        lat = pt.latitude,
                        lon = pt.longitude,
                        elevationMeters = pt.altitudeM?.takeIf { it.isFinite() },
                        timestampMs = epochMsFromIso(pt.time).takeIf { it > 0L },
                    )
                }
                val hrForTrack = if (startMs > 0 && endMs > startMs) {
                    hrPoints.filter { (t, _) ->
                        t in (startMs - HR_TRACK_ENRICH_WINDOW_MS)..(endMs + HR_TRACK_ENRICH_WINDOW_MS)
                    }.map { it.first to it.second.toInt() }
                } else emptyList()
                val enriched = VitaBridgeWorkoutTrackLoader.enrichTrackHeartRates(rawSamples, hrForTrack)
                VitaBridgeTrackAnalytics.analyze(enriched, workoutCategoryFromHcType(ex.exerciseType))
            } else null

            val workoutKey = "hc:${ex.hcId}"
            val payload = JSONObject()
                .put("exercise_type", ex.exerciseType)
                .put("start_time", ex.startTime)
                .put("end_time", ex.endTime)
                .put("duration_minutes", durMin)
                .put("data_origin", ex.dataOrigin)
                .put("has_gps_route_locally", ex.route.isNotEmpty())
            ex.title?.takeIf { it.isNotBlank() }?.let { payload.put("title", it) }
            exActiveKcal?.let { payload.put("active_calories_kcal", it.roundToInt()) }
            exDist?.let { d ->
                payload.put("distance_meters", round1(d))
                if (durMin > 0 && d >= 100.0) {
                    val paceSecPerKm = ((endMs - startMs) / 1000.0) / (d / 1000.0)
                    payload.put("avg_pace_sec_per_km", paceSecPerKm.roundToInt())
                }
            }
            if (exHrs.isNotEmpty()) {
                payload.put("avg_heart_rate", exHrs.map { it.toDouble() }.average().roundToInt())
                payload.put("max_heart_rate", exHrs.max().roundToInt())
                computeHrZonesMinutes(exHrs, durMin, user.ageYears)?.let {
                    payload.put("hr_zones_minutes", it)
                }
            }
            if (trackSummary != null) {
                buildKmSplitsJson(trackSummary.splits)?.let { payload.put("km_splits", it) }
                if (user.includeWorkoutRoutes) {
                    buildRoutePointsJson(
                        validPoints = trackSummary.validPoints,
                        workoutStartMs = startMs,
                        hideEndpoints = user.hideRouteEndpoints,
                    )?.let { (arr, trimmedMeters) ->
                        payload.put("route_points", arr)
                        if (trimmedMeters > 0) payload.put("route_trimmed_meters", trimmedMeters)
                    }
                }
            }
            if (ex.segments.isNotEmpty()) {
                val segArr = JSONArray()
                for (seg in ex.segments.take(100)) {
                    segArr.put(
                        JSONObject()
                            .put("segment_type", seg.segmentType)
                            .put("repetitions", seg.repetitions)
                            .put("start_time", seg.startTime)
                            .put("end_time", seg.endTime),
                    )
                }
                payload.put("segments", segArr)
            }
            if (!ex.notes.isNullOrBlank()) {
                buildStrengthSummaryJson(ex.notes, ex.dataOrigin)?.let {
                    payload.put("strength_exercises", it)
                }
                if (user.includeWorkoutNotes) {
                    payload.put("notes", ex.notes.take(4000))
                }
            }
            out.add(
                CloudRecord(
                    recordType = TYPE_EXERCISE_SESSION,
                    recordKey = workoutKey,
                    localDate = localDateFromIso(ex.startTime, zoneId),
                    recordedAt = ex.startTime,
                    payload = payload,
                ),
            )
            if (includeHighResSeries && startMs > 0L && endMs > startMs) {
                val seriesPoints = when {
                    trackSummary != null && trackSummary.validPoints.isNotEmpty() ->
                        extractWorkoutSeriesPointsFromTrack(trackSummary.validPoints)
                    else -> {
                        val combined = mutableListOf<WorkoutSeriesPoint>()
                        for ((t, bpm) in exHrTimed) {
                            combined.add(WorkoutSeriesPoint(timeMs = t, hrBpm = bpm))
                        }
                        for ((t, mps) in speedPoints) {
                            if (t in startMs..endMs) {
                                speedToPaceSecPerKm(mps)?.let { pace ->
                                    combined.add(WorkoutSeriesPoint(timeMs = t, paceSecPerKm = pace))
                                }
                            }
                        }
                        combined
                    }
                }
                buildWorkoutSeriesRecord(
                    workoutRecordKey = workoutKey,
                    startTimeMs = startMs,
                    endTimeMs = endMs,
                    points = seriesPoints,
                    zoneId = zoneId,
                    dataOrigin = ex.dataOrigin,
                )?.let(out::add)
            }
        }

        // Compatible lightweight single-point vitals (no raw delta waveforms).
        for (bp in records.bloodPressure) {
            out.add(
                CloudRecord(
                    recordType = TYPE_VITAL_POINT,
                    recordKey = "hc:${bp.hcId}",
                    localDate = localDateFromIso(bp.time, zoneId),
                    recordedAt = bp.time,
                    payload = JSONObject()
                        .put("vital_type", "blood_pressure")
                        .put("systolic_mmhg", round1(bp.systolicMmHg))
                        .put("diastolic_mmhg", round1(bp.diastolicMmHg))
                        .put("data_origin", bp.dataOrigin),
                ),
            )
        }
        for (bg in records.bloodGlucose) {
            out.add(
                CloudRecord(
                    recordType = TYPE_VITAL_POINT,
                    recordKey = "hc:${bg.hcId}",
                    localDate = localDateFromIso(bg.time, zoneId),
                    recordedAt = bg.time,
                    payload = JSONObject()
                        .put("vital_type", "blood_glucose")
                        .put("level_mmol_l", round2(bg.levelMmolL))
                        .put("level_mg_dl", round1(bg.levelMgDl))
                        .put("value", round2(bg.levelMmolL))
                        .put("meal_type", bg.mealType)
                        .put("data_origin", bg.dataOrigin),
                ),
            )
        }
        for (bt in records.bodyTemperature) {
            out.add(
                CloudRecord(
                    recordType = TYPE_VITAL_POINT,
                    recordKey = "hc:${bt.hcId}",
                    localDate = localDateFromIso(bt.time, zoneId),
                    recordedAt = bt.time,
                    payload = JSONObject()
                        .put("vital_type", "body_temperature")
                        .put("temperature_celsius", round2(bt.temperatureCelsius))
                        .put("value", round2(bt.temperatureCelsius))
                        .put("data_origin", bt.dataOrigin),
                ),
            )
        }
        for (st in records.skinTemperature) {
            val deltaVals = st.deltas.map { it.deltaCelsius }
            val p = JSONObject()
                .put("vital_type", "skin_temperature")
                .put("start_time", st.startTime)
                .put("end_time", st.endTime)
                .put("data_origin", st.dataOrigin)
            st.baselineCelsius?.let {
                p.put("baseline_celsius", round2(it))
                p.put("value", round2(it))
            }
            if (deltaVals.isNotEmpty()) {
                p.put("delta_avg_celsius", round2(deltaVals.average()))
                p.put("delta_min_celsius", round2(deltaVals.min()))
                p.put("delta_max_celsius", round2(deltaVals.max()))
            }
            out.add(
                CloudRecord(
                    recordType = TYPE_VITAL_POINT,
                    recordKey = "hc:${st.hcId}",
                    localDate = localDateFromIso(st.startTime, zoneId),
                    recordedAt = st.startTime,
                    payload = p,
                ),
            )
        }
        for (rr in records.respiratoryRate) {
            out.add(
                CloudRecord(
                    recordType = TYPE_VITAL_POINT,
                    recordKey = "hc:${rr.hcId}",
                    localDate = localDateFromIso(rr.time, zoneId),
                    recordedAt = rr.time,
                    payload = JSONObject()
                        .put("vital_type", "respiratory_rate")
                        .put("value", round1(rr.breathsPerMinute))
                        .put("data_origin", rr.dataOrigin),
                ),
            )
        }
        for (vm in records.vo2Max) {
            out.add(
                CloudRecord(
                    recordType = TYPE_VITAL_POINT,
                    recordKey = "hc:${vm.hcId}",
                    localDate = localDateFromIso(vm.time, zoneId),
                    recordedAt = vm.time,
                    payload = JSONObject()
                        .put("vital_type", "vo2_max")
                        .put("value", round1(vm.vo2MlPerMinKg))
                        .put("data_origin", vm.dataOrigin),
                ),
            )
        }

        return out
    }

    /**
     * Converts a local [TodaySnapshot] (which fuses Gadgetbridge DB + Health Connect, including
     * local-only metrics such as stress, naps, and active minutes) into a single `daily_summary`.
     */
    fun dailySummaryFromSnapshot(
        snapshot: TodaySnapshot,
        zoneId: ZoneId,
        hydrationLiters: Double? = null,
        elevationGainedM: Double? = null,
        respiratoryRateBpm: Double? = null,
        vo2Max: Double? = null,
    ): CloudRecord? {
        val payload = JSONObject()
        snapshot.steps?.let { payload.put("steps", it.total) }
        snapshot.distance?.let { payload.put("distance_m", round1(it.meters.toDouble())) }
        snapshot.kcal?.let {
            payload.put("active_kcal", it.active)
            payload.put("total_kcal", it.total)
            payload.put("resting_kcal", it.resting)
        }
        snapshot.activeTime?.let { payload.put("active_minutes", it.minutes) }
        snapshot.hr?.let {
            if (it.resting > 0) payload.put("resting_hr", it.resting)
            if (it.avg > 0) payload.put("avg_hr", it.avg)
            if (it.min > 0) payload.put("min_hr", it.min)
            if (it.max > 0) payload.put("max_hr", it.max)
        }
        snapshot.hrv?.let { hrv ->
            if (hrv.lastNight > 0) payload.put("hrv_rmssd_ms", hrv.lastNight)
            if (hrv.weeklyAverage > 0) payload.put("hrv_weekly_avg_ms", hrv.weeklyAverage)
        }
        snapshot.spo2?.let {
            if (it.latest > 0) payload.put("spo2_avg", it.latest)
            if (it.lowest > 0) payload.put("spo2_min", it.lowest)
        }
        snapshot.stress?.takeIf { it.value > 0 }?.let { payload.put("stress_avg", it.value) }
        snapshot.stressMin?.takeIf { it > 0 }?.let { payload.put("stress_min", it) }
        snapshot.stressMax?.takeIf { it > 0 }?.let { payload.put("stress_max", it) }
        val goalsObj = JSONObject()
        snapshot.steps?.goal?.takeIf { it > 0 }?.let { goalsObj.put("steps_goal", it) }
        snapshot.distance?.goalMeters?.takeIf { it > 0 }?.let { goalsObj.put("distance_goal_m", it) }
        snapshot.activeTime?.goalMinutes?.takeIf { it > 0 }?.let { goalsObj.put("active_minutes_goal", it) }
        if (goalsObj.length() > 0) {
            payload.put("goals", goalsObj)
        }
        if (snapshot.napCount > 0) {
            payload.put("nap_count", snapshot.napCount)
            payload.put("nap_minutes", snapshot.napMinutes)
        }
        hydrationLiters?.takeIf { it > 0.0 }?.let { payload.put("hydration_liters", round2(it)) }
        elevationGainedM?.takeIf { it > 0.0 }?.let { payload.put("elevation_gained_m", round1(it)) }
        respiratoryRateBpm?.takeIf { it > 0.0 }?.let { payload.put("respiratory_rate_bpm", round1(it)) }
        vo2Max?.takeIf { it > 0.0 }?.let { payload.put("vo2_max", round1(it)) }

        if (payload.length() == 0) return null
        val localDate = snapshot.day.toString()
        val endOfDay = snapshot.day.atTime(23, 59, 0).atZone(zoneId).toInstant()
        return CloudRecord(
            recordType = TYPE_DAILY_SUMMARY,
            recordKey = localDate,
            localDate = localDate,
            recordedAt = VitaBridgeJson.formatTimestamp(endOfDay, zoneId),
            payload = payload,
        )
    }

    fun workoutRecordKey(workout: UnifiedWorkout): String =
        workout.localSummaryId?.let { "local:summary:$it" }
            ?: workout.hcRecordId?.takeIf { it.isNotBlank() }?.let { "hc:$it" }
            ?: "local:wo:${workout.startTimeMs}:${workout.category.name.lowercase()}"

    /**
     * Converts a local [UnifiedWorkout] into an `exercise_session` record (summary HR + Z1–Z5 zone
     * minutes + default coordinate-free `km_splits` & structured `strength_exercises` + opt-in
     * free-text `notes` and opt-in simplified `route_points`).
     */
    fun exerciseFromUnifiedWorkout(
        workout: UnifiedWorkout,
        zoneId: ZoneId,
        user: UserContext,
        trackSummary: TrackSummary? = null,
    ): CloudRecord {
        val startIso = VitaBridgeJson.formatTimestamp(Instant.ofEpochMilli(workout.startTimeMs), zoneId)
        val endIso = VitaBridgeJson.formatTimestamp(Instant.ofEpochMilli(workout.endTimeMs), zoneId)
        val localDate = Instant.ofEpochMilli(workout.startTimeMs).atZone(zoneId).toLocalDate().toString()
        val recordKey = workoutRecordKey(workout)
        val hasLocalRoute = !workout.importedTrackPath.isNullOrBlank() ||
            (trackSummary != null && trackSummary.validPoints.isNotEmpty())

        val payload = JSONObject()
            .put("category", workout.category.name.lowercase())
            .put("title", workout.title)
            .put("start_time", startIso)
            .put("end_time", endIso)
            .put("duration_minutes", workout.durationMinutes)
            .put("source", workout.sourceLabel)
            .put("has_gps_route_locally", hasLocalRoute)
        workout.activeCaloriesKcal?.let { payload.put("active_calories_kcal", it) }
        workout.distanceMeters?.takeIf { it > 0.0 }?.let { dist ->
            payload.put("distance_meters", round1(dist))
            val sec = (workout.endTimeMs - workout.startTimeMs) / 1000.0
            if (sec > 0 && dist >= 100.0) {
                payload.put("avg_pace_sec_per_km", (sec / (dist / 1000.0)).roundToInt())
            }
        }
        workout.avgSpeedMps?.takeIf { it > 0.0 }?.let { payload.put("avg_speed_mps", round2(it)) }
        val elevGain = workout.elevationGainMeters?.takeIf { it > 0.0 }
            ?: trackSummary?.elevationGainMeters?.takeIf { it > 0.0 }
        elevGain?.let { payload.put("elevation_gain_meters", round1(it)) }
        workout.avgHeartRate?.takeIf { it > 0 }?.let { payload.put("avg_heart_rate", it) }
        workout.maxHeartRate?.takeIf { it > 0 }?.let { payload.put("max_heart_rate", it) }
        workout.avgCadenceSpm?.takeIf { it > 0 }?.let { payload.put("avg_cadence_spm", it) }
        if (workout.hrSeries.isNotEmpty()) {
            computeHrZonesMinutes(workout.hrSeries, workout.durationMinutes, user.ageYears)?.let {
                payload.put("hr_zones_minutes", it)
            }
        }
        if (trackSummary != null) {
            buildKmSplitsJson(trackSummary.splits)?.let { payload.put("km_splits", it) }
            if (user.includeWorkoutRoutes) {
                buildRoutePointsJson(
                    validPoints = trackSummary.validPoints,
                    workoutStartMs = workout.startTimeMs,
                    hideEndpoints = user.hideRouteEndpoints,
                )?.let { (arr, trimmedMeters) ->
                    payload.put("route_points", arr)
                    if (trimmedMeters > 0) payload.put("route_trimmed_meters", trimmedMeters)
                }
            }
        }
        if (workout.segments.isNotEmpty()) {
            val arr = JSONArray()
            for (seg in workout.segments.take(100)) {
                arr.put(
                    JSONObject()
                        .put("label", seg.label)
                        .put("repetitions", seg.repetitions),
                )
            }
            payload.put("segments", arr)
        }
        if (!workout.notes.isNullOrBlank()) {
            buildStrengthSummaryJson(workout.notes, workout.notesSourcePackage)?.let {
                payload.put("strength_exercises", it)
            }
            if (user.includeWorkoutNotes) {
                payload.put("notes", workout.notes.take(4000))
            }
        }
        return CloudRecord(
            recordType = TYPE_EXERCISE_SESSION,
            recordKey = recordKey,
            localDate = localDate,
            recordedAt = startIso,
            payload = payload,
        )
    }

    /**
     * Converts a stabilized local scale weigh-in ([VitaBridgeBodyFatStabilizer.Output]) into a
     * `body_composition` record prioritizing calibrated/stabilized body fat %.
     */
    fun bodyCompositionFromStabilized(
        sample: VitaBridgeBodyFatStabilizer.Output,
        zoneId: ZoneId,
        user: UserContext,
        source: String = "local_scale",
        calibrationWaistCm: Float? = sample.calibratedWaistCm,
    ): CloudRecord {
        val tsIso = VitaBridgeJson.formatTimestamp(Instant.ofEpochMilli(sample.timestampMs), zoneId)
        val localDate = Instant.ofEpochMilli(sample.timestampMs).atZone(zoneId).toLocalDate().toString()
        val weightKg = sample.weightKg.toDouble()
        val comp = sample.effectiveComposition
        val payload = JSONObject()
            .put("time", tsIso)
            .put("weight_kg", round2(weightKg))
            .put("was_stabilized", sample.wasStabilized)
            .put("source", source)
        computeBmi(weightKg, user.heightCm)?.let { payload.put("bmi", it) }
        sample.impedanceOhm?.takeIf { it > 0 }?.let { payload.put("impedance_ohm", it) }
        sample.baselineBodyFatPercent?.takeIf { it.isFinite() && it > 0f }?.let {
            payload.put("body_fat_trend_percent", round1(it.toDouble()))
        }
        if (comp != null) {
            val bf = comp.bodyFatPercent.toDouble()
            if (bf.isFinite() && bf in 1.0..80.0) {
                payload.put("body_fat_percent", round1(bf))
                payload.put("lean_body_mass_kg", round2(weightKg * (1.0 - bf / 100.0)))
            }
            if (comp.muscleMassKg.isFinite() && comp.muscleMassKg > 0f) {
                payload.put("muscle_mass_kg", round2(comp.muscleMassKg.toDouble()))
            }
            if (comp.bodyWaterPercent.isFinite() && comp.bodyWaterPercent > 0f) {
                payload.put("body_water_percent", round1(comp.bodyWaterPercent.toDouble()))
                payload.put("body_water_mass_kg", round2(weightKg * comp.bodyWaterPercent / 100.0))
            }
            if (comp.boneMassKg.isFinite() && comp.boneMassKg > 0f) {
                payload.put("bone_mass_kg", round2(comp.boneMassKg.toDouble()))
            }
            if (comp.basalMetabolicRate > 0) {
                payload.put("bmr_kcal", comp.basalMetabolicRate)
            }
        }
        calibrationWaistCm?.takeIf { it.isFinite() && it > 0f }?.let {
            payload.put("calibration_waist_cm", round1(it.toDouble()))
        }
        return CloudRecord(
            recordType = TYPE_BODY_COMPOSITION,
            recordKey = "local:wt:${sample.timestampMs}",
            localDate = localDate,
            recordedAt = tsIso,
            payload = payload,
        )
    }

    /**
     * Converts an imported vendor weigh-in ([ImportedWeightRecord]) into a `/v1/`
     * `body_composition` record adhering strictly to the existing `/v1/` payload allowlist.
     */
    fun bodyCompositionFromImported(
        record: ImportedWeightRecord,
        zoneId: ZoneId,
        user: UserContext,
    ): CloudRecord {
        val tsIso = VitaBridgeJson.formatTimestamp(Instant.ofEpochMilli(record.timestampMs), zoneId)
        val localDate = Instant.ofEpochMilli(record.timestampMs).atZone(zoneId).toLocalDate().toString()
        val weightKg = record.weightKg.toDouble()
        val payload = JSONObject()
            .put("time", tsIso)
            .put("weight_kg", round2(weightKg))
            .put("was_stabilized", false)
            .put("source", "imported_${record.sourceVendor.id}")

        val bmi = record.bmi?.takeIf { it.isFinite() && it > 0f }?.let { round1(it.toDouble()) }
            ?: computeBmi(weightKg, user.heightCm)
        bmi?.let { payload.put("bmi", it) }

        val bf = record.bodyFatPct?.toDouble()
        if (bf != null && bf.isFinite() && bf in 1.0..80.0) {
            payload.put("body_fat_percent", round1(bf))
            payload.put("lean_body_mass_kg", round2(weightKg * (1.0 - bf / 100.0)))
        }
        val muscle = record.muscleMassKg?.toDouble()
        if (muscle != null && muscle.isFinite() && muscle > 0.0) {
            payload.put("muscle_mass_kg", round2(muscle))
        }
        val waterPct = record.waterPct?.toDouble()
        if (waterPct != null && waterPct.isFinite() && waterPct > 0.0) {
            payload.put("body_water_percent", round1(waterPct))
            payload.put("body_water_mass_kg", round2(weightKg * waterPct / 100.0))
        }
        val bone = record.boneMassKg?.toDouble()
        if (bone != null && bone.isFinite() && bone > 0.0) {
            payload.put("bone_mass_kg", round2(bone))
        }
        val bmr = record.bmrKcal
        if (bmr != null && bmr > 0) {
            payload.put("bmr_kcal", bmr)
        }

        return CloudRecord(
            recordType = TYPE_BODY_COMPOSITION,
            recordKey = "imported:weight:${record.timestampMs}",
            localDate = localDate,
            recordedAt = tsIso,
            payload = payload,
        )
    }

    /**
     * Converts a local [TodaySnapshot.SleepData] into a `sleep_session` fallback record when
     * Health Connect sleep records are absent (e.g. HarmonyOS or non-HC local DB backfill).
     */
    fun sleepFromSnapshot(
        day: LocalDate,
        sleep: TodaySnapshot.SleepData,
        zoneId: ZoneId,
    ): CloudRecord? {
        if (sleep.isNapOnly) return null
        val totalMin = sleep.mainTotalMinutes ?: sleep.totalMinutes
        if (totalMin <= 0) return null
        val startMs = sleep.startEpochMs
        val endMs = sleep.endEpochMs ?: day.atTime(7, 0).atZone(zoneId).toInstant().toEpochMilli()
        val endIso = VitaBridgeJson.formatTimestamp(Instant.ofEpochMilli(endMs), zoneId)
        val payload = JSONObject()
            .put("is_nap", false)
            .put("total_sleep_minutes", totalMin)
            .put("deep_minutes", sleep.mainDeepMinutes ?: sleep.deepMinutes)
            .put("light_minutes", sleep.mainLightMinutes ?: sleep.lightMinutes)
            .put("rem_minutes", sleep.mainRemMinutes ?: sleep.remMinutes)
            .put("awake_minutes", sleep.mainAwakeMinutes ?: sleep.awakeMinutes)
            .put("awake_count", sleep.mainAwakeCount ?: sleep.awakeCount)
            .put("end_time", endIso)
            .put("source", "local_db")
        if (startMs != null && startMs > 0L) {
            payload.put("start_time", VitaBridgeJson.formatTimestamp(Instant.ofEpochMilli(startMs), zoneId))
        }
        if (sleep.score > 0) payload.put("score", sleep.score)
        buildSleepStagesFromSegments(sleep.stages, zoneId)?.let {
            payload.put("stages", it)
        }
        val key = if (startMs != null && startMs > 0L) "local:sleep:$startMs" else "local:sleep:$day"
        return CloudRecord(
            recordType = TYPE_SLEEP_SESSION,
            recordKey = key,
            localDate = day.toString(),
            recordedAt = endIso,
            payload = payload,
        )
    }

    /**
     * Converts merged standalone naps from [TodaySnapshot.naps] into `sleep_session` (`is_nap=true`)
     * records so they are deduplicated alongside Health Connect sleep records.
     */
    fun napsFromSnapshot(
        day: LocalDate,
        naps: List<TodaySnapshot.NapData>,
        zoneId: ZoneId,
    ): List<CloudRecord> {
        if (naps.isEmpty()) return emptyList()
        val out = mutableListOf<CloudRecord>()
        for (nap in naps) {
            if (!nap.isLocal) continue
            if (nap.durationMinutes <= 0 || nap.endEpochMs <= nap.startEpochMs) continue
            val startIso = VitaBridgeJson.formatTimestamp(Instant.ofEpochMilli(nap.startEpochMs), zoneId)
            val endIso = VitaBridgeJson.formatTimestamp(Instant.ofEpochMilli(nap.endEpochMs), zoneId)
            val localDate = Instant.ofEpochMilli(nap.endEpochMs).atZone(zoneId).toLocalDate().toString()
                .ifBlank { day.toString() }
            val payload = JSONObject()
                .put("is_nap", true)
                .put("start_time", startIso)
                .put("end_time", endIso)
                .put("total_sleep_minutes", nap.durationMinutes)
                .put("deep_minutes", 0)
                .put("light_minutes", 0)
                .put("rem_minutes", 0)
                .put("awake_minutes", 0)
                .put("awake_count", 0)
                .put("source", nap.source?.takeIf { it.isNotBlank() } ?: "local_db")
            out.add(
                CloudRecord(
                    recordType = TYPE_SLEEP_SESSION,
                    recordKey = "local:nap:${nap.startEpochMs}",
                    localDate = localDate,
                    recordedAt = endIso,
                    payload = payload,
                ),
            )
        }
        return out
    }

    fun localBodyTemperatureVital(
        timestampMs: Long,
        celsius: Double,
        zoneId: ZoneId,
        source: String = "local_db",
    ): CloudRecord? {
        if (timestampMs <= 0L || !celsius.isFinite() || celsius !in 25.0..45.0) return null
        val c = round2(celsius)
        return buildLocalVitalRecord(
            vitalType = "body_temperature",
            timestampMs = timestampMs,
            zoneId = zoneId,
            source = source,
            payload = JSONObject()
                .put("temperature_celsius", c)
                .put("value", c),
        )
    }

    fun localSkinTemperatureVital(
        timestampMs: Long,
        celsius: Double,
        zoneId: ZoneId,
        source: String = "local_db",
    ): CloudRecord? {
        if (timestampMs <= 0L || !celsius.isFinite() || celsius !in 15.0..45.0) return null
        val c = round2(celsius)
        return buildLocalVitalRecord(
            vitalType = "skin_temperature",
            timestampMs = timestampMs,
            zoneId = zoneId,
            source = source,
            payload = JSONObject()
                .put("baseline_celsius", c)
                .put("value", c),
        )
    }

    fun localRespiratoryRateVital(
        timestampMs: Long,
        breathsPerMinute: Double,
        zoneId: ZoneId,
        source: String = "local_db",
    ): CloudRecord? {
        if (timestampMs <= 0L || !breathsPerMinute.isFinite() || breathsPerMinute <= 0.0 || breathsPerMinute > 120.0) {
            return null
        }
        return buildLocalVitalRecord(
            vitalType = "respiratory_rate",
            timestampMs = timestampMs,
            zoneId = zoneId,
            source = source,
            payload = JSONObject().put("value", round1(breathsPerMinute)),
        )
    }

    fun localBloodPressureVital(
        timestampMs: Long,
        systolicMmHg: Double,
        diastolicMmHg: Double,
        zoneId: ZoneId,
        source: String = "local_db",
    ): CloudRecord? {
        if (timestampMs <= 0L || !systolicMmHg.isFinite() || !diastolicMmHg.isFinite()) return null
        if (systolicMmHg !in 20.0..300.0 || diastolicMmHg !in 10.0..200.0) return null
        return buildLocalVitalRecord(
            vitalType = "blood_pressure",
            timestampMs = timestampMs,
            zoneId = zoneId,
            source = source,
            payload = JSONObject()
                .put("systolic_mmhg", round1(systolicMmHg))
                .put("diastolic_mmhg", round1(diastolicMmHg)),
        )
    }

    fun localBloodGlucoseVital(
        timestampMs: Long,
        mgDl: Double,
        zoneId: ZoneId,
        source: String = "local_db",
    ): CloudRecord? {
        if (timestampMs <= 0L || !mgDl.isFinite() || mgDl <= 0.0 || mgDl > 900.91) return null
        val mmol = round2(mgDl / MG_DL_PER_MMOL_L)
        return buildLocalVitalRecord(
            vitalType = "blood_glucose",
            timestampMs = timestampMs,
            zoneId = zoneId,
            source = source,
            payload = JSONObject()
                .put("level_mmol_l", mmol)
                .put("level_mg_dl", round1(mgDl))
                .put("value", mmol),
        )
    }

    fun localVo2MaxVital(
        timestampMs: Long,
        vo2MlPerMinKg: Double,
        zoneId: ZoneId,
        source: String = "local_db",
    ): CloudRecord? {
        if (timestampMs <= 0L || !vo2MlPerMinKg.isFinite() || vo2MlPerMinKg <= 0.0 || vo2MlPerMinKg > 100.0) {
            return null
        }
        return buildLocalVitalRecord(
            vitalType = "vo2_max",
            timestampMs = timestampMs,
            zoneId = zoneId,
            source = source,
            payload = JSONObject().put("value", round1(vo2MlPerMinKg)),
        )
    }

    private fun buildLocalVitalRecord(
        vitalType: String,
        timestampMs: Long,
        zoneId: ZoneId,
        source: String,
        payload: JSONObject,
    ): CloudRecord {
        val instant = Instant.ofEpochMilli(timestampMs)
        val iso = VitaBridgeJson.formatTimestamp(instant, zoneId)
        val localDate = instant.atZone(zoneId).toLocalDate().toString()
        payload.put("vital_type", vitalType)
        payload.put("source", source.ifBlank { "local_db" })
        return CloudRecord(
            recordType = TYPE_VITAL_POINT,
            recordKey = "local:vital:$vitalType:$timestampMs",
            localDate = localDate,
            recordedAt = iso,
            payload = payload,
        )
    }

    /**
     * Builds a compact 1-minute `intraday_series` row for a single local calendar date (DST-safe
     * up to [MAX_INTRADAY_MINUTES] = 1500 entries). Trims leading and trailing nulls via
     * `offset_min` and returns `null` when the day has zero valid readings.
     */
    fun buildIntradaySeriesRecord(
        day: LocalDate,
        metric: String,
        samples: List<Pair<Long, Int>>,
        zoneId: ZoneId,
    ): CloudRecord? {
        val metricKey = metric.trim().lowercase()
        val unit = when (metricKey) {
            "hr" -> "bpm"
            "steps" -> "count"
            "stress" -> "score"
            "spo2" -> "%"
            else -> return null
        }
        if (samples.isEmpty()) return null

        val dayStartInstant = day.atStartOfDay(zoneId).toInstant()
        val dayEndInstant = day.plusDays(1).atStartOfDay(zoneId).toInstant()
        val dayStartMs = dayStartInstant.toEpochMilli()
        val dayEndMs = dayEndInstant.toEpochMilli()
        val dayMinutes = ((dayEndMs - dayStartMs) / 60_000L).toInt().coerceIn(1, MAX_INTRADAY_MINUTES)

        val sums = LongArray(dayMinutes)
        val counts = IntArray(dayMinutes)
        for ((tsMs, rawVal) in samples) {
            if (tsMs < dayStartMs || tsMs >= dayEndMs) continue
            val valid = when (metricKey) {
                "hr" -> rawVal in 30..240
                "steps" -> rawVal > 0
                "stress" -> rawVal in 1..100
                "spo2" -> rawVal in 70..100
                else -> false
            }
            if (!valid) continue
            val idx = ((tsMs - dayStartMs) / 60_000L).toInt()
            if (idx !in 0 until dayMinutes) continue
            sums[idx] += rawVal.toLong()
            counts[idx]++
        }

        var firstValid = -1
        var lastValid = -1
        for (i in 0 until dayMinutes) {
            if (counts[i] > 0) {
                if (firstValid < 0) firstValid = i
                lastValid = i
            }
        }
        if (firstValid < 0 || lastValid < firstValid) return null

        val arr = JSONArray()
        var validCount = 0
        var minVal = Int.MAX_VALUE
        var maxVal = Int.MIN_VALUE
        var sumVal = 0L
        for (i in firstValid..lastValid) {
            if (counts[i] == 0) {
                arr.put(JSONObject.NULL)
            } else {
                val v = if (metricKey == "steps") {
                    sums[i].coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
                } else {
                    (sums[i].toDouble() / counts[i]).roundToInt()
                }
                arr.put(v)
                validCount++
                if (v < minVal) minVal = v
                if (v > maxVal) maxVal = v
                sumVal += v.toLong()
            }
        }
        if (validCount == 0) return null

        val payload = JSONObject()
            .put("metric", metricKey)
            .put("unit", unit)
            .put("interval_sec", 60)
            .put("day_start", VitaBridgeJson.formatTimestamp(dayStartInstant, zoneId))
            .put("valid_count", validCount)
            .put("min", minVal)
            .put("max", maxVal)
            .put("avg", round1(sumVal.toDouble() / validCount))
            .put("values", arr)
        if (firstValid > 0) {
            payload.put("offset_min", firstValid)
        }
        if (metricKey == "steps") {
            payload.put("total", sumVal)
        }

        val localDate = day.toString()
        val recordedIso = VitaBridgeJson.formatTimestamp(
            day.atTime(23, 59, 0).atZone(zoneId).toInstant(),
            zoneId,
        )
        return CloudRecord(
            recordType = TYPE_INTRADAY_SERIES,
            recordKey = "local:intraday:$localDate:$metricKey",
            localDate = localDate,
            recordedAt = recordedIso,
            payload = payload,
        )
    }

    /**
     * Converts sanitized [TrackSample] points into [WorkoutSeriesPoint] curves without any lat/lng
     * coordinates, deriving instantaneous pace from consecutive points when `speedMps` is absent.
     */
    fun extractWorkoutSeriesPointsFromTrack(validPoints: List<TrackSample>): List<WorkoutSeriesPoint> {
        if (validPoints.isEmpty()) return emptyList()
        val out = ArrayList<WorkoutSeriesPoint>(validPoints.size)
        for (i in validPoints.indices) {
            val pt = validPoints[i]
            val ts = pt.timestampMs ?: continue
            var pace = pt.speedMps?.let { speedToPaceSecPerKm(it.toDouble()) }
            if (pace == null && i > 0) {
                val prev = validPoints[i - 1]
                val prevTs = prev.timestampMs
                if (prevTs != null && ts > prevTs) {
                    val dtSec = (ts - prevTs) / 1000.0
                    if (dtSec >= 1.0) {
                        val dist = VitaBridgeTrackAnalytics.haversineMeters(prev.lat, prev.lon, pt.lat, pt.lon)
                        if (dist >= 1.0) {
                            pace = speedToPaceSecPerKm(dist / dtSec)
                        }
                    }
                }
            }
            val hr = pt.heartRateBpm?.takeIf { it in 30..240 }
            val alt = pt.elevationMeters?.takeIf { it.isFinite() }
            val cad = pt.cadenceSpm?.takeIf { it in 1..400 }
            if (hr == null && pace == null && alt == null && cad == null) continue
            out.add(WorkoutSeriesPoint(ts, hr, pace, alt, cad))
        }
        return out
    }

    /**
     * Builds a compact per-workout `workout_series` record keyed identically to its parent
     * `exercise_session`. Automatically downsamples uniformly when point count exceeds
     * [maxPoints] (`3600` by default — e.g. >4h sessions or dense 1 Hz tracks).
     */
    fun buildWorkoutSeriesRecord(
        workoutRecordKey: String,
        startTimeMs: Long,
        endTimeMs: Long,
        points: List<WorkoutSeriesPoint>,
        zoneId: ZoneId,
        maxPoints: Int = MAX_WORKOUT_SERIES_POINTS,
        dataOrigin: String? = null,
    ): CloudRecord? {
        if (workoutRecordKey.isBlank() || startTimeMs <= 0L || endTimeMs <= startTimeMs) return null
        val cap = maxPoints.coerceIn(2, MAX_WORKOUT_SERIES_POINTS)

        // Merge same-second points across sensors (last non-null wins within the same second).
        val bySecond = java.util.TreeMap<Int, WorkoutSeriesPoint>()
        for (p in points) {
            val hr = p.hrBpm?.takeIf { it in 30..240 }
            val pace = p.paceSecPerKm?.takeIf { it in 60..3600 }
            val alt = p.altitudeM?.takeIf { it.isFinite() }
            val cad = p.cadenceSpm?.takeIf { it in 1..400 }
            if (hr == null && pace == null && alt == null && cad == null) continue
            if (p.timeMs < startTimeMs - 60_000L || p.timeMs > endTimeMs + 60_000L) continue
            val tSec = ((p.timeMs - startTimeMs) / 1000L).coerceAtLeast(0L).toInt()
            val prev = bySecond[tSec]
            bySecond[tSec] = if (prev == null) {
                WorkoutSeriesPoint(tSec.toLong(), hr, pace, alt, cad)
            } else {
                WorkoutSeriesPoint(
                    timeMs = tSec.toLong(),
                    hrBpm = hr ?: prev.hrBpm,
                    paceSecPerKm = pace ?: prev.paceSecPerKm,
                    altitudeM = alt ?: prev.altitudeM,
                    cadenceSpm = cad ?: prev.cadenceSpm,
                )
            }
        }
        if (bySecond.size < 2) return null

        val sorted = bySecond.values.toList()
        val finalPts = if (sorted.size <= cap) {
            sorted
        } else {
            val binned = ArrayList<WorkoutSeriesPoint>(cap)
            val n = sorted.size
            for (b in 0 until cap) {
                val sIdx = ((b.toLong() * n) / cap).toInt()
                val eIdx = ((((b + 1).toLong() * n) / cap).toInt()).coerceAtLeast(sIdx + 1).coerceAtMost(n)
                val repT = when (b) {
                    0 -> sorted.first().timeMs
                    cap - 1 -> sorted.last().timeMs
                    else -> sorted[(sIdx + eIdx - 1) / 2].timeMs
                }
                var hrSum = 0; var hrCnt = 0
                var paceSum = 0; var paceCnt = 0
                var altSum = 0.0; var altCnt = 0
                var cadSum = 0; var cadCnt = 0
                for (i in sIdx until eIdx) {
                    val item = sorted[i]
                    item.hrBpm?.let { hrSum += it; hrCnt++ }
                    item.paceSecPerKm?.let { paceSum += it; paceCnt++ }
                    item.altitudeM?.let { altSum += it; altCnt++ }
                    item.cadenceSpm?.let { cadSum += it; cadCnt++ }
                }
                binned.add(
                    WorkoutSeriesPoint(
                        timeMs = repT,
                        hrBpm = if (hrCnt > 0) (hrSum.toDouble() / hrCnt).roundToInt() else null,
                        paceSecPerKm = if (paceCnt > 0) (paceSum.toDouble() / paceCnt).roundToInt() else null,
                        altitudeM = if (altCnt > 0) round1(altSum / altCnt) else null,
                        cadenceSpm = if (cadCnt > 0) (cadSum.toDouble() / cadCnt).roundToInt() else null,
                    ),
                )
            }
            binned
        }

        val hasHr = finalPts.any { it.hrBpm != null }
        val hasPace = finalPts.any { it.paceSecPerKm != null }
        val hasAlt = finalPts.any { it.altitudeM != null }
        val hasCad = finalPts.any { it.cadenceSpm != null }
        if (!hasHr && !hasPace && !hasAlt && !hasCad) return null

        val tArr = JSONArray()
        val hrArr = if (hasHr) JSONArray() else null
        val paceArr = if (hasPace) JSONArray() else null
        val altArr = if (hasAlt) JSONArray() else null
        val cadArr = if (hasCad) JSONArray() else null
        val diffs = ArrayList<Int>(finalPts.size)
        for (i in finalPts.indices) {
            val pt = finalPts[i]
            tArr.put(pt.timeMs.toInt())
            if (i > 0) {
                val d = (pt.timeMs - finalPts[i - 1].timeMs).toInt()
                if (d > 0) diffs.add(d)
            }
            hrArr?.put(pt.hrBpm ?: JSONObject.NULL)
            paceArr?.put(pt.paceSecPerKm ?: JSONObject.NULL)
            altArr?.put(pt.altitudeM?.let(::round1) ?: JSONObject.NULL)
            cadArr?.put(pt.cadenceSpm ?: JSONObject.NULL)
        }
        diffs.sort()
        val intervalSec = if (diffs.isEmpty()) 1 else diffs[diffs.size / 2].coerceAtLeast(1)

        val startIso = VitaBridgeJson.formatTimestamp(Instant.ofEpochMilli(startTimeMs), zoneId)
        val endIso = VitaBridgeJson.formatTimestamp(Instant.ofEpochMilli(endTimeMs), zoneId)
        val localDate = Instant.ofEpochMilli(startTimeMs).atZone(zoneId).toLocalDate().toString()
        val payload = JSONObject()
            .put("workout_record_key", workoutRecordKey)
            .put("start_time", startIso)
            .put("end_time", endIso)
            .put("sample_interval_sec", intervalSec)
            .put("point_count", finalPts.size)
            .put("t_sec", tArr)
        hrArr?.let { payload.put("hr", it) }
        paceArr?.let { payload.put("pace_sec_per_km", it) }
        altArr?.let { payload.put("altitude_m", it) }
        cadArr?.let { payload.put("cadence_spm", it) }
        dataOrigin?.takeIf { it.isNotBlank() }?.let { payload.put("data_origin", it) }

        return CloudRecord(
            recordType = TYPE_WORKOUT_SERIES,
            recordKey = workoutRecordKey,
            localDate = localDate,
            recordedAt = startIso,
            payload = payload,
        )
    }

    fun buildKmSplitsJson(splits: List<KmSplit>): JSONArray? {
        if (splits.isEmpty()) return null
        val arr = JSONArray()
        for (s in splits.take(MAX_KM_SPLITS)) {
            if (s.durationSeconds <= 0 && s.paceSecPerKm <= 0 && s.distanceMeters <= 0.0) continue
            val obj = JSONObject()
                .put("km", s.index)
                .put("duration_sec", s.durationSeconds)
                .put("pace_sec_per_km", s.paceSecPerKm)
                .put("distance_m", round1(s.distanceMeters))
            s.avgHeartRateBpm?.takeIf { it in 30..240 }?.let { obj.put("avg_hr", it) }
            s.elevationDeltaMeters?.takeIf { it.isFinite() }?.let { obj.put("elevation_gain_m", round1(it)) }
            if (s.isPartial) obj.put("is_partial", true)
            arr.put(obj)
        }
        return if (arr.length() > 0) arr else null
    }

    fun buildRoutePointsJson(
        validPoints: List<TrackSample>,
        workoutStartMs: Long,
        hideEndpoints: Boolean = true,
        maxPoints: Int = MAX_ROUTE_POINTS,
        trimMeters: Double = DEFAULT_ROUTE_TRIM_METERS,
    ): Pair<JSONArray, Int>? {
        if (validPoints.size < 2) return null
        val basePts = if (hideEndpoints) {
            VitaBridgeTrackAnalytics.trimRouteEndpoints(validPoints, trimMeters)
        } else {
            validPoints
        }
        if (basePts.size < 2) return null
        val simplified = VitaBridgeTrackAnalytics.simplifyTrack(basePts, maxPoints.coerceIn(2, MAX_ROUTE_POINTS))
        if (simplified.size < 2) return null

        val originMs = if (workoutStartMs > 0L) {
            workoutStartMs
        } else {
            validPoints.firstNotNullOfOrNull { it.timestampMs } ?: 0L
        }
        val arr = JSONArray()
        for (p in simplified) {
            val pt = JSONArray()
                .put(round5(p.lat))
                .put(round5(p.lon))
            val ele = p.elevationMeters?.takeIf { it.isFinite() }?.let(::round1)
            val offsetSec = if (originMs > 0L && p.timestampMs != null) {
                ((p.timestampMs - originMs) / 1000L).coerceAtLeast(0L)
            } else {
                null
            }
            when {
                ele != null && offsetSec != null -> pt.put(ele).put(offsetSec)
                ele != null -> pt.put(ele)
                offsetSec != null -> pt.put(JSONObject.NULL).put(offsetSec)
            }
            arr.put(pt)
        }
        val trimmed = if (hideEndpoints && trimMeters > 0.0) trimMeters.roundToInt() else 0
        return arr to trimmed
    }

    private fun speedToPaceSecPerKm(speedMps: Double): Int? {
        if (!speedMps.isFinite() || speedMps < 0.28) return null
        val pace = (1000.0 / speedMps).roundToInt()
        return pace.takeIf { it in 60..3600 }
    }

    private fun workoutCategoryFromHcType(hcType: Int): WorkoutCategory = when (hcType) {
        56, 57 -> WorkoutCategory.RUNNING
        79 -> WorkoutCategory.WALKING
        8, 9 -> WorkoutCategory.CYCLING
        73, 74 -> WorkoutCategory.SWIMMING
        13, 35, 80, 81 -> WorkoutCategory.STRENGTH
        else -> WorkoutCategory.OTHER
    }

    /**
     * Single source of truth for cross-source deduplication & field-level merging between
     * Health Connect records and local VitaBridge SQLite records (shared by live sync & backfill).
     *
     * Rules:
     * - `daily_summary`: local primary; missing or non-positive fields backfilled from HC
     *   (e.g. `hrv_rmssd_ms`, `hydration_liters`, `elevation_gained_m`, `respiratory_rate_bpm`, `vo2_max`).
     * - `sleep_session`: drops self-package HC loopback (after harvesting `sleep_hr_*`); merges
     *   overlapping / same-wake-day overnight sleeps & overlapping naps, keeping local primary and
     *   enriching missing stages or `sleep_hr_*` from HC; also deduplicates multi-app HC sleeps.
     * - `body_composition`: drops self-package HC loopback; merges within ±3 min and ≤0.2 kg weight
     *   delta, strictly keeping ONLY the local stabilized/calibrated record as the primary value
     *   (never attaching conflicting HC `body_fat_percent`). Retains external-only HC weigh-ins.
     * - `exercise_session`: drops self-package HC loopback; matches exact `recordKey` or overlapping
     *   same-kind sessions (≥50% overlap) / strongly overlapping sessions (≥70% max-span overlap),
     *   keeping `UnifiedWorkout` primary and filling only missing optional fields from HC.
     * - `vital_point`: drops self-package HC loopback (now that local wearable vitals are collected
     *   directly), deduplicating external HC readings within the same `(vital_type, minute)` and
     *   nearly identical values.
     * - `workout_series`: drops self-package HC loopback, remaps merged HC workout keys to the
     *   kept parent `exercise_session.recordKey`, and prefers local series on key collision.
     */
    data class MergeResult(
        val records: List<CloudRecord>,
        val supersededDeletions: Set<CloudDeletion> = emptySet(),
    ) {
        val supersededRecordKeys: Set<String>
            get() = supersededDeletions.mapTo(LinkedHashSet()) { it.recordKey }
    }

    fun mergeAndDeduplicate(
        hcRecords: List<CloudRecord>,
        localRecords: List<CloudRecord>,
        selfPackageName: String? = null,
    ): List<CloudRecord> = mergeAndDeduplicateWithSuperseded(
        hcRecords = hcRecords,
        localRecords = localRecords,
        selfPackageName = selfPackageName,
    ).records

    fun mergeAndDeduplicateWithSuperseded(
        hcRecords: List<CloudRecord>,
        localRecords: List<CloudRecord>,
        selfPackageName: String? = null,
        keepLocalEnergy: Boolean = false,
    ): MergeResult {
        val result = mutableListOf<CloudRecord>()
        val superseded = LinkedHashSet<CloudDeletion>()

        val hcByType = hcRecords.groupBy { it.recordType }
        val localByType = localRecords.groupBy { it.recordType }

        // 1. Daily summaries: field-level merge (local primary, HC fills gaps).
        result.addAll(
            mergeDailySummaries(
                hc = hcByType[TYPE_DAILY_SUMMARY].orEmpty(),
                local = localByType[TYPE_DAILY_SUMMARY].orEmpty(),
                keepLocalEnergy = keepLocalEnergy,
            ),
        )

        // 2. Sleep sessions (overnight + naps).
        result.addAll(
            mergeSleepSessions(
                hc = hcByType[TYPE_SLEEP_SESSION].orEmpty(),
                local = localByType[TYPE_SLEEP_SESSION].orEmpty(),
                selfPackageName = selfPackageName,
            ),
        )

        // 3. Body composition (local calibrated/stabilized strictly wins, no hc_body_fat_percent).
        result.addAll(
            mergeBodyComposition(
                hc = hcByType[TYPE_BODY_COMPOSITION].orEmpty(),
                local = localByType[TYPE_BODY_COMPOSITION].orEmpty(),
                selfPackageName = selfPackageName,
                superseded = superseded,
            ),
        )

        // 4. Exercise sessions (plus remapped HC keys for workout_series alignment).
        val (mergedExercises, remappedWorkoutKeys) = mergeExerciseSessions(
            hc = hcByType[TYPE_EXERCISE_SESSION].orEmpty(),
            local = localByType[TYPE_EXERCISE_SESSION].orEmpty(),
            selfPackageName = selfPackageName,
        )
        result.addAll(mergedExercises)

        // 5. Vital points (drops self-origin HC loopback; dedups same vital_type + minute + close value).
        result.addAll(
            mergeVitalPoints(
                hc = hcByType[TYPE_VITAL_POINT].orEmpty(),
                local = localByType[TYPE_VITAL_POINT].orEmpty(),
                selfPackageName = selfPackageName,
            ),
        )

        // 6. Workout high-res series (drops self-origin HC, re-keys merged sessions, local wins).
        result.addAll(
            mergeWorkoutSeries(
                hc = hcByType[TYPE_WORKOUT_SERIES].orEmpty(),
                local = localByType[TYPE_WORKOUT_SERIES].orEmpty(),
                selfPackageName = selfPackageName,
                remappedKeys = remappedWorkoutKeys,
            ),
        )

        // 7. Pass-through additive record types (e.g. `intraday_series`, local wins on collision).
        val handledTypes = setOf(
            TYPE_DAILY_SUMMARY,
            TYPE_SLEEP_SESSION,
            TYPE_BODY_COMPOSITION,
            TYPE_EXERCISE_SESSION,
            TYPE_VITAL_POINT,
            TYPE_WORKOUT_SERIES,
        )
        val extra = LinkedHashMap<Pair<String, String>, CloudRecord>()
        for (r in hcRecords) {
            if (r.recordType !in handledTypes) extra[r.recordType to r.recordKey] = r
        }
        for (r in localRecords) {
            if (r.recordType !in handledTypes) extra[r.recordType to r.recordKey] = r
        }
        result.addAll(extra.values)

        remappedWorkoutKeys.keys.mapTo(superseded) { CloudDeletion(it) }
        val keptKeys = result.mapTo(HashSet()) { it.recordKey }
        val keptTypedKeys = result.mapTo(HashSet()) { it.recordType to it.recordKey }
        superseded.removeAll { d ->
            if (d.recordType == null) d.recordKey in keptKeys else (d.recordType to d.recordKey) in keptTypedKeys
        }
        return MergeResult(records = result, supersededDeletions = superseded)
    }

    private fun mergeDailySummaries(
        hc: List<CloudRecord>,
        local: List<CloudRecord>,
        keepLocalEnergy: Boolean,
    ): List<CloudRecord> {
        val hcMap = LinkedHashMap<String, CloudRecord>()
        for (r in hc) hcMap[r.recordKey] = r
        val localMap = LinkedHashMap<String, CloudRecord>()
        for (r in local) localMap[r.recordKey] = r

        val keys = LinkedHashSet<String>()
        keys.addAll(localMap.keys)
        keys.addAll(hcMap.keys)

        val out = ArrayList<CloudRecord>(keys.size)
        for (k in keys) {
            val loc = localMap[k]
            val h = hcMap[k]
            when {
                loc != null && h != null -> {
                    val merged = copyJson(loc.payload)
                    fillMissingOrNonPositiveFields(target = merged, source = h.payload)
                    if (keepLocalEnergy) {
                        for (field in listOf("active_kcal", "resting_kcal", "total_kcal")) {
                            if (loc.payload.has(field)) merged.put(field, loc.payload.get(field))
                        }
                    }
                    out.add(loc.copy(payload = merged))
                }
                loc != null -> out.add(loc.copy(payload = copyJson(loc.payload)))
                h != null -> out.add(h.copy(payload = copyJson(h.payload)))
            }
        }
        return out
    }

    private fun mergeSleepSessions(
        hc: List<CloudRecord>,
        local: List<CloudRecord>,
        selfPackageName: String?,
    ): List<CloudRecord> {
        val dedupLocal = LinkedHashMap<String, CloudRecord>()
        for (r in local) dedupLocal[r.recordKey] = r.copy(payload = copyJson(r.payload))
        val keptLocal = dedupLocal.values.toMutableList()

        val selfHc = mutableListOf<CloudRecord>()
        val extHc = mutableListOf<CloudRecord>()
        for (r in hc) {
            if (isSelfOrigin(r, selfPackageName)) selfHc.add(r) else extHc.add(r)
        }

        // Harvest sleep HR metrics and stage timeline from self-origin HC sleep before dropping loopback.
        for (s in selfHc) {
            val match = bestSleepMatch(keptLocal, s) ?: continue
            copySleepHrStats(target = match.payload, source = s.payload)
            copySleepStageTimeline(target = match.payload, source = s.payload)
        }

        val keptExt = mutableListOf<CloudRecord>()
        for (raw in extHc) {
            val localMatch = bestSleepMatch(keptLocal, raw)
            if (localMatch != null) {
                copySleepHrStats(target = localMatch.payload, source = raw.payload)
                copySleepStageTimeline(target = localMatch.payload, source = raw.payload)
                if (!hasSleepStages(localMatch.payload) && hasSleepStages(raw.payload)) {
                    for (fld in SLEEP_STAGE_KEYS) {
                        if (raw.payload.has(fld)) localMatch.payload.put(fld, raw.payload.opt(fld))
                    }
                    if (localMatch.payload.optInt("total_sleep_minutes", 0) <= 0 &&
                        raw.payload.optInt("total_sleep_minutes", 0) > 0
                    ) {
                        localMatch.payload.put("total_sleep_minutes", raw.payload.optInt("total_sleep_minutes"))
                    }
                }
                continue
            }

            val extMatch = bestSleepMatch(keptExt, raw)
            val extIdx = if (extMatch != null) keptExt.indexOf(extMatch) else -1
            if (extIdx >= 0) {
                val existing = keptExt[extIdx]
                if (isRicherSleep(raw.payload, existing.payload)) {
                    val replacement = raw.copy(payload = copyJson(raw.payload))
                    copySleepHrStats(target = replacement.payload, source = existing.payload)
                    copySleepStageTimeline(target = replacement.payload, source = existing.payload)
                    keptExt[extIdx] = replacement
                } else {
                    copySleepHrStats(target = existing.payload, source = raw.payload)
                    copySleepStageTimeline(target = existing.payload, source = raw.payload)
                }
            } else {
                keptExt.add(raw.copy(payload = copyJson(raw.payload)))
            }
        }

        return keptLocal + keptExt
    }

    private fun mergeBodyComposition(
        hc: List<CloudRecord>,
        local: List<CloudRecord>,
        selfPackageName: String?,
        superseded: MutableSet<CloudDeletion>,
    ): List<CloudRecord> {
        val dedupLocal = LinkedHashMap<String, CloudRecord>()
        for (r in local) dedupLocal[r.recordKey] = r.copy(payload = copyJson(r.payload))
        val keptLocal = dedupLocal.values.toList()

        val keptExt = mutableListOf<CloudRecord>()
        for (raw in hc) {
            if (isSelfOrigin(raw, selfPackageName) || keptLocal.any { bodyCompMatches(it, raw) }) {
                if (raw.recordKey.startsWith("hc:")) {
                    superseded.add(CloudDeletion(raw.recordKey, TYPE_BODY_COMPOSITION))
                }
                continue
            }

            val extIdx = keptExt.indexOfFirst { bodyCompMatches(it, raw) }
            if (extIdx >= 0) {
                val existing = keptExt[extIdx]
                if (bodyCompRichness(raw.payload) > bodyCompRichness(existing.payload)) {
                    keptExt[extIdx] = raw.copy(payload = copyJson(raw.payload))
                }
            } else {
                keptExt.add(raw.copy(payload = copyJson(raw.payload)))
            }
        }

        return keptLocal + keptExt
    }

    private fun mergeExerciseSessions(
        hc: List<CloudRecord>,
        local: List<CloudRecord>,
        selfPackageName: String?,
    ): Pair<List<CloudRecord>, Map<String, String>> {
        val remappedKeys = HashMap<String, String>()
        val keptLocal = mutableListOf<CloudRecord>()
        val localNative = LinkedHashMap<String, CloudRecord>()
        val localFromHc = LinkedHashMap<String, CloudRecord>()
        for (r in local) {
            if (r.recordKey.startsWith("hc:")) {
                localFromHc[r.recordKey] = r
            } else {
                localNative[r.recordKey] = r
            }
        }
        for (r in localNative.values) {
            keptLocal.add(r.copy(payload = copyJson(r.payload)))
        }
        // Deduplicate HC-backed UnifiedWorkouts against native local workouts (e.g. 50%-59% overlap
        // or yoga/rowing/elliptical that WorkoutAssembler did not merge).
        for (r in localFromHc.values) {
            val dup = keptLocal.firstOrNull { it.recordKey == r.recordKey || exerciseMatches(it, r) }
            if (dup != null) {
                fillMissingExerciseFields(target = dup.payload, source = r.payload)
                if (dup.recordKey != r.recordKey) remappedKeys[r.recordKey] = dup.recordKey
            } else {
                keptLocal.add(r.copy(payload = copyJson(r.payload)))
            }
        }

        val keptExt = mutableListOf<CloudRecord>()
        for (raw in hc) {
            if (isSelfOrigin(raw, selfPackageName)) continue

            val byKey = keptLocal.firstOrNull { it.recordKey == raw.recordKey }
            if (byKey != null) {
                fillMissingExerciseFields(target = byKey.payload, source = raw.payload)
                continue
            }

            val byOverlap = keptLocal.firstOrNull { exerciseMatches(it, raw) }
            if (byOverlap != null) {
                fillMissingExerciseFields(target = byOverlap.payload, source = raw.payload)
                remappedKeys[raw.recordKey] = byOverlap.recordKey
                continue
            }

            val extIdx = keptExt.indexOfFirst { ext ->
                ext.recordKey == raw.recordKey ||
                    exerciseStrictMatches(ext, raw)
            }
            if (extIdx >= 0) {
                val existing = keptExt[extIdx]
                if (raw.payload.length() > existing.payload.length()) {
                    val replacement = raw.copy(payload = copyJson(raw.payload))
                    fillMissingExerciseFields(target = replacement.payload, source = existing.payload)
                    remappedKeys[existing.recordKey] = replacement.recordKey
                    keptExt[extIdx] = replacement
                } else {
                    fillMissingExerciseFields(target = existing.payload, source = raw.payload)
                    remappedKeys[raw.recordKey] = existing.recordKey
                }
            } else {
                keptExt.add(raw.copy(payload = copyJson(raw.payload)))
            }
        }

        return (keptLocal + keptExt) to remappedKeys
    }

    private fun mergeWorkoutSeries(
        hc: List<CloudRecord>,
        local: List<CloudRecord>,
        selfPackageName: String?,
        remappedKeys: Map<String, String>,
    ): List<CloudRecord> {
        val out = LinkedHashMap<String, CloudRecord>()
        fun resolveTarget(key: String): String {
            var targetKey = key
            var hops = 0
            while (remappedKeys.containsKey(targetKey) && hops < 4) {
                val next = remappedKeys[targetKey] ?: break
                if (next == targetKey) break
                targetKey = next
                hops++
            }
            return targetKey
        }
        for (r in local) {
            val targetKey = resolveTarget(r.recordKey)
            if (targetKey == r.recordKey || !out.containsKey(targetKey)) {
                val payloadCopy = copyJson(r.payload)
                payloadCopy.put("workout_record_key", targetKey)
                out[targetKey] = r.copy(recordKey = targetKey, payload = payloadCopy)
            }
        }
        for (raw in hc) {
            if (isSelfOrigin(raw, selfPackageName)) continue
            val targetKey = resolveTarget(raw.recordKey)
            if (out.containsKey(targetKey)) continue
            val payloadCopy = copyJson(raw.payload)
            payloadCopy.put("workout_record_key", targetKey)
            out[targetKey] = raw.copy(recordKey = targetKey, payload = payloadCopy)
        }
        return out.values.toList()
    }

    private data class IndexedVital(
        val epochMs: Long,
        val origin: String,
        val payload: JSONObject,
    )

    private fun mergeVitalPoints(
        hc: List<CloudRecord>,
        local: List<CloudRecord>,
        selfPackageName: String?,
    ): List<CloudRecord> {
        val out = mutableListOf<CloudRecord>()
        val seenKeys = HashSet<String>()
        val byType = HashMap<String, MutableList<IndexedVital>>()
        fun tryAdd(raw: CloudRecord) {
            if (!seenKeys.add(raw.recordKey)) return
            val vType = raw.payload.optString("vital_type", "")
            val rawTs = epochMsFromIso(raw.recordedAt)
            val rawOrigin = raw.payload.optString("data_origin", "").ifBlank {
                raw.payload.optString("source", "")
            }
            if (vType.isNotEmpty() && rawTs > 0L) {
                val bucket = byType[vType]
                val dup = bucket?.any { existing ->
                    val deltaMs = abs(existing.epochMs - rawTs)
                    if (deltaMs > 60_000L) return@any false
                    val sameOrigin = rawOrigin.isNotBlank() &&
                        existing.origin.equals(rawOrigin, ignoreCase = true)
                    // Preserve legitimate repeat measurements from the same app >5 s apart (e.g. two BP readings),
                    // while deduplicating identical replay timestamps (<=5 s) and cross-source copies (<=60 s).
                    if (sameOrigin && deltaMs > 5_000L) return@any false
                    vitalValuesMatch(existing.payload, raw.payload)
                } == true
                if (dup) return
                val copy = copyJson(raw.payload)
                out.add(raw.copy(payload = copy))
                byType.getOrPut(vType) { mutableListOf() }.add(IndexedVital(rawTs, rawOrigin, copy))
                return
            }
            out.add(raw.copy(payload = copyJson(raw.payload)))
        }
        local.forEach(::tryAdd)
        hc.filterNot { isSelfOrigin(it, selfPackageName) }.forEach(::tryAdd)
        return out
    }

    private val SLEEP_HR_KEYS = listOf("sleep_hr_avg", "sleep_hr_min", "sleep_hr_max")
    private val SLEEP_STAGE_KEYS = listOf("deep_minutes", "light_minutes", "rem_minutes", "awake_minutes", "awake_count")
    private val BODY_COMP_RICH_KEYS = listOf(
        "body_fat_percent",
        "lean_body_mass_kg",
        "muscle_mass_kg",
        "body_water_mass_kg",
        "bone_mass_kg",
        "bmr_kcal",
    )
    private val EXERCISE_ENRICH_KEYS = listOf(
        "data_origin",
        "exercise_type",
        "active_calories_kcal",
        "distance_meters",
        "avg_pace_sec_per_km",
        "avg_heart_rate",
        "max_heart_rate",
        "hr_zones_minutes",
        "km_splits",
        "route_points",
        "route_trimmed_meters",
        "segments",
        "notes",
        "strength_exercises",
    )

    private fun copyJson(source: JSONObject): JSONObject = JSONObject(source.toString())

    private fun isSelfOrigin(record: CloudRecord, selfPackageName: String?): Boolean {
        if (selfPackageName.isNullOrBlank()) return false
        val origin = record.payload.optString("data_origin", "")
        return origin.isNotBlank() && origin.equals(selfPackageName, ignoreCase = true)
    }

    private fun cloneJsonValue(value: Any): Any = when (value) {
        is JSONObject -> JSONObject(value.toString())
        is JSONArray -> JSONArray(value.toString())
        else -> value
    }

    private fun fillMissingOrNonPositiveFields(target: JSONObject, source: JSONObject) {
        val keys = source.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val srcVal = source.opt(k)
            if (srcVal == null || srcVal == JSONObject.NULL) continue
            if (!target.has(k) || target.isNull(k)) {
                target.put(k, cloneJsonValue(srcVal))
            } else {
                val cur = target.opt(k)
                if (cur is Number && srcVal is Number && cur.toDouble() <= 0.0 && srcVal.toDouble() > 0.0) {
                    target.put(k, srcVal)
                }
            }
        }
    }

    private fun copySleepHrStats(target: JSONObject, source: JSONObject) {
        for (k in SLEEP_HR_KEYS) {
            if ((!target.has(k) || target.isNull(k)) && source.has(k) && !source.isNull(k)) {
                target.put(k, source.opt(k))
            }
        }
    }

    private fun copySleepStageTimeline(target: JSONObject, source: JSONObject) {
        val existing = target.optJSONArray("stages")
        if (existing != null && existing.length() > 0) return
        val incoming = source.optJSONArray("stages") ?: return
        if (incoming.length() == 0) return
        target.put("stages", JSONArray(incoming.toString()))
    }

    private fun hasSleepStages(p: JSONObject): Boolean =
        p.optInt("deep_minutes", 0) + p.optInt("light_minutes", 0) + p.optInt("rem_minutes", 0) > 0

    private fun isRicherSleep(candidate: JSONObject, current: JSONObject): Boolean {
        val candStages = hasSleepStages(candidate)
        val curStages = hasSleepStages(current)
        if (candStages != curStages) return candStages
        return candidate.optInt("total_sleep_minutes", 0) > current.optInt("total_sleep_minutes", 0)
    }

    private fun sleepSpanMs(r: CloudRecord): Pair<Long, Long> {
        val start = r.payload.optString("start_time", "").takeIf { it.isNotBlank() }?.let(::epochMsFromIso) ?: 0L
        val end = r.payload.optString("end_time", "").takeIf { it.isNotBlank() }?.let(::epochMsFromIso)
            ?: epochMsFromIso(r.recordedAt)
        return start to end
    }

    private fun sleepOverlapMs(a: CloudRecord, b: CloudRecord): Long {
        val (aStart, aEnd) = sleepSpanMs(a)
        val (bStart, bEnd) = sleepSpanMs(b)
        if (aStart <= 0L || bStart <= 0L || aEnd <= aStart || bEnd <= bStart) return 0L
        return (minOf(aEnd, bEnd) - maxOf(aStart, bStart)).coerceAtLeast(0L)
    }

    private fun bestSleepMatch(candidates: List<CloudRecord>, target: CloudRecord): CloudRecord? =
        candidates
            .filter { sleepMatches(it, target) }
            .maxByOrNull { sleepOverlapMs(it, target) }

    private fun sleepMatches(a: CloudRecord, b: CloudRecord): Boolean {
        val aNap = a.payload.optBoolean("is_nap", false)
        val bNap = b.payload.optBoolean("is_nap", false)
        val (aStart, aEnd) = sleepSpanMs(a)
        val (bStart, bEnd) = sleepSpanMs(b)
        val aValid = aStart > 0L && aEnd > aStart
        val bValid = bStart > 0L && bEnd > bStart
        if (aValid && bValid) {
            return intervalsMatch(aStart, aEnd, bStart, bEnd, SLEEP_DEDUP_BOUNDARY_MS, SLEEP_DEDUP_OVERLAP_RATIO)
        }
        return !aNap && !bNap && a.localDate.isNotBlank() && a.localDate == b.localDate
    }

    private fun bodyCompMatches(a: CloudRecord, b: CloudRecord): Boolean {
        val aTs = epochMsFromIso(a.payload.optString("time", "").ifBlank { a.recordedAt })
        val bTs = epochMsFromIso(b.payload.optString("time", "").ifBlank { b.recordedAt })
        if (aTs <= 0L || bTs <= 0L) return false
        if (abs(aTs - bTs) > BODY_DEDUP_WINDOW_MS) return false
        val aW = a.payload.optDouble("weight_kg", Double.NaN)
        val bW = b.payload.optDouble("weight_kg", Double.NaN)
        if (!aW.isFinite() || !bW.isFinite()) return false
        return abs(aW - bW) <= BODY_DEDUP_WEIGHT_DELTA_KG
    }

    private fun bodyCompRichness(p: JSONObject): Int =
        BODY_COMP_RICH_KEYS.count { p.has(it) && !p.isNull(it) }

    private fun exerciseSpanMs(r: CloudRecord): Pair<Long, Long> {
        val start = epochMsFromIso(r.payload.optString("start_time", "").ifBlank { r.recordedAt })
        val end = epochMsFromIso(r.payload.optString("end_time", ""))
        return start to end
    }

    private fun exerciseMatches(a: CloudRecord, b: CloudRecord): Boolean {
        val (aStart, aEnd) = exerciseSpanMs(a)
        val (bStart, bEnd) = exerciseSpanMs(b)
        if (overlapRatioMax(aStart, aEnd, bStart, bEnd) >= EXERCISE_DEDUP_STRICT_OVERLAP_RATIO) return true
        return exerciseKindsCompatible(a.payload, b.payload) &&
            intervalsMatch(aStart, aEnd, bStart, bEnd, EXERCISE_DEDUP_BOUNDARY_MS, EXERCISE_DEDUP_OVERLAP_RATIO)
    }

    private fun exerciseStrictMatches(a: CloudRecord, b: CloudRecord): Boolean {
        val (aStart, aEnd) = exerciseSpanMs(a)
        val (bStart, bEnd) = exerciseSpanMs(b)
        return overlapRatioMax(aStart, aEnd, bStart, bEnd) >= EXERCISE_DEDUP_STRICT_OVERLAP_RATIO ||
            (aStart > 0L && bStart > 0L && aEnd > aStart && bEnd > bStart &&
                abs(aStart - bStart) <= BODY_DEDUP_WINDOW_MS && abs(aEnd - bEnd) <= BODY_DEDUP_WINDOW_MS)
    }

    private fun normalizedExerciseKind(p: JSONObject): String? {
        val cat = p.optString("category", "").trim().lowercase()
        if (cat.isNotEmpty() && cat != "other" && cat != "unknown") {
            return when {
                "run" in cat || "treadmill" in cat -> "running"
                "walk" in cat -> "walking"
                "cycl" in cat || "bik" in cat -> "cycling"
                "strength" in cat || "weight" in cat || "gym" in cat || "calisthenics" in cat -> "strength"
                "swim" in cat -> "swimming"
                "hik" in cat -> "hiking"
                "yoga" in cat || "pilates" in cat -> "yoga"
                "row" in cat -> "rowing"
                "elliptical" in cat -> "elliptical"
                else -> cat
            }
        }
        val hcType = p.optInt("exercise_type", -1)
        return when (hcType) {
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
            ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL -> "running"
            ExerciseSessionRecord.EXERCISE_TYPE_WALKING -> "walking"
            ExerciseSessionRecord.EXERCISE_TYPE_BIKING,
            ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY -> "cycling"
            ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING,
            ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING,
            ExerciseSessionRecord.EXERCISE_TYPE_CALISTHENICS,
            ExerciseSessionRecord.EXERCISE_TYPE_BOOT_CAMP,
            ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING -> "strength"
            ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER,
            ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL -> "swimming"
            ExerciseSessionRecord.EXERCISE_TYPE_HIKING -> "hiking"
            ExerciseSessionRecord.EXERCISE_TYPE_PILATES,
            ExerciseSessionRecord.EXERCISE_TYPE_YOGA -> "yoga"
            ExerciseSessionRecord.EXERCISE_TYPE_ROWING,
            ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE -> "rowing"
            ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL -> "elliptical"
            else -> null
        }
    }

    private fun exerciseKindsCompatible(a: JSONObject, b: JSONObject): Boolean {
        val ka = normalizedExerciseKind(a)
        val kb = normalizedExerciseKind(b)
        return ka != null && kb != null && ka == kb
    }

    private fun fillMissingExerciseFields(target: JSONObject, source: JSONObject) {
        if (source.optBoolean("has_gps_route_locally", false)) {
            target.put("has_gps_route_locally", true)
        }
        for (k in EXERCISE_ENRICH_KEYS) {
            val v = source.opt(k) ?: continue
            if (v == JSONObject.NULL) continue
            if (!target.has(k) || target.isNull(k)) {
                target.put(k, cloneJsonValue(v))
            }
        }
    }

    private fun vitalValuesMatch(a: JSONObject, b: JSONObject): Boolean {
        val vType = a.optString("vital_type", "")
        if (vType == "blood_pressure") {
            val aSys = a.optDouble("systolic_mmhg", Double.NaN)
            val bSys = b.optDouble("systolic_mmhg", Double.NaN)
            val aDia = a.optDouble("diastolic_mmhg", Double.NaN)
            val bDia = b.optDouble("diastolic_mmhg", Double.NaN)
            return aSys.isFinite() && bSys.isFinite() && aDia.isFinite() && bDia.isFinite() &&
                abs(aSys - bSys) <= 0.5 && abs(aDia - bDia) <= 0.5
        }
        val av = a.optDouble("value", Double.NaN)
        val bv = b.optDouble("value", Double.NaN)
        if (av.isFinite() && bv.isFinite()) {
            return abs(av - bv) <= VITAL_DEDUP_EPSILON
        }
        return false
    }

    private fun intervalsMatch(
        aStart: Long,
        aEnd: Long,
        bStart: Long,
        bEnd: Long,
        boundaryTolMs: Long,
        minOverlapRatio: Double,
    ): Boolean {
        if (aStart <= 0L || bStart <= 0L || aEnd <= aStart || bEnd <= bStart) return false
        if (abs(aStart - bStart) <= boundaryTolMs && abs(aEnd - bEnd) <= boundaryTolMs) return true
        val inter = (minOf(aEnd, bEnd) - maxOf(aStart, bStart)).coerceAtLeast(0L)
        if (inter <= 0L) return false
        val minDur = minOf(aEnd - aStart, bEnd - bStart).toDouble()
        return minDur > 0.0 && (inter.toDouble() / minDur) >= minOverlapRatio
    }

    private fun overlapRatioMax(aStart: Long, aEnd: Long, bStart: Long, bEnd: Long): Double {
        if (aStart <= 0L || bStart <= 0L || aEnd <= aStart || bEnd <= bStart) return 0.0
        val inter = (minOf(aEnd, bEnd) - maxOf(aStart, bStart)).coerceAtLeast(0L)
        if (inter <= 0L) return 0.0
        val maxDur = maxOf(aEnd - aStart, bEnd - bStart).toDouble()
        return if (maxDur > 0.0) inter.toDouble() / maxDur else 0.0
    }

    /**
     * Builds a sanitized `POST /v1/ingest` JSON string, enforcing record chunking bounds
     * (`maxItems <= 300`, `maxBytes <= 850_000` by default).
     */
    fun buildChunkedIngestBodies(
        deliveryIdPrefix: String,
        mode: String,
        timezone: String,
        sentAt: String,
        records: List<CloudRecord>,
        deletions: List<CloudDeletion> = emptyList(),
        events: List<CloudEvent> = emptyList(),
        devices: List<DeviceStatusSnapshot> = emptyList(),
        maxItems: Int = VitaBridgeCloudClient.SAFE_CHUNK_MAX_ITEMS,
        maxBytes: Int = VitaBridgeCloudClient.SAFE_CHUNK_MAX_BYTES,
    ): List<Pair<String, Int>> {
        val effectiveEvents = if (mode == MODE_BACKFILL) emptyList() else events
        if (records.isEmpty() && deletions.isEmpty() && effectiveEvents.isEmpty() && devices.isEmpty()) {
            return emptyList()
        }

        val results = mutableListOf<Pair<String, Int>>()
        var chunkIndex = 0
        var recCursor = 0
        var delCursor = 0
        var evtCursor = 0
        var sentDevices = false

        while (recCursor < records.size ||
            delCursor < deletions.size ||
            evtCursor < effectiveEvents.size ||
            (!sentDevices && devices.isNotEmpty())
        ) {
            val deliveryId = if (chunkIndex == 0 &&
                records.size + deletions.size + effectiveEvents.size <= maxItems
            ) {
                deliveryIdPrefix
            } else {
                "$deliveryIdPrefix:$chunkIndex"
            }

            val recArr = JSONArray()
            val delArr = JSONArray()
            val evtArr = JSONArray()
            val devArr = JSONArray()
            var countInChunk = 0
            var approxBytes = 256

            if (!sentDevices && devices.isNotEmpty()) {
                for (d in devices) {
                    val obj = JSONObject()
                        .put("device_key", d.addressHash.ifBlank { "dev_${d.name.hashCode()}" })
                        .put("name", d.name)
                        .put("type", d.type)
                        .put("state", d.state)
                    d.batteryPercent?.let { obj.put("battery_percent", it) }
                    val size = obj.toString().toByteArray(StandardCharsets.UTF_8).size + 2
                    if (approxBytes + size < maxBytes) {
                        devArr.put(obj)
                        approxBytes += size
                    }
                }
                sentDevices = true
            }

            while (delCursor < deletions.size && countInChunk < maxItems) {
                val obj = deletions[delCursor].toJsonObject()
                val size = obj.toString().toByteArray(StandardCharsets.UTF_8).size + 2
                if (countInChunk > 0 && approxBytes + size > maxBytes) break
                delArr.put(obj)
                approxBytes += size
                countInChunk++
                delCursor++
            }

            var recordsAdded = 0
            // A deletion that missed the byte budget still takes priority in the next chunk.
            // The server applies deletions before records within each request.
            while (delCursor == deletions.size && recCursor < records.size && countInChunk < maxItems) {
                val obj = records[recCursor].toJsonObject()
                val size = obj.toString().toByteArray(StandardCharsets.UTF_8).size + 2
                if (countInChunk > 0 && approxBytes + size > maxBytes) break
                recArr.put(obj)
                approxBytes += size
                countInChunk++
                recordsAdded++
                recCursor++
            }

            while (evtCursor < effectiveEvents.size && countInChunk < maxItems) {
                val obj = effectiveEvents[evtCursor].toJsonObject()
                val size = obj.toString().toByteArray(StandardCharsets.UTF_8).size + 2
                if (countInChunk > 0 && approxBytes + size > maxBytes) break
                evtArr.put(obj)
                approxBytes += size
                countInChunk++
                evtCursor++
            }

            val root = JSONObject()
                .put("schema_version", 1)
                .put("delivery_id", deliveryId)
                .put("mode", mode)
                .put("timezone", timezone)
                .put("sent_at", sentAt)
                .put("records", recArr)
                .put("deletions", delArr)
                .put("events", evtArr)
                .put("devices", devArr)
            results.add(root.toString() to recordsAdded)
            chunkIndex++
        }
        return results
    }

    fun cloudEventFromEnvelope(
        envelope: VitaBridgeEnvelope,
        zoneId: ZoneId,
        deviceHash: String? = null,
    ): CloudEvent? {
        val ev = envelope.event ?: return null
        val occurredMs = epochMsFromIso(ev.occurredAt)
        val localDate = localDateFromIso(ev.occurredAt, zoneId)
        val devObj = ev.device?.let {
            JSONObject().put("name", it.name).put("type", it.type)
        }
        val payloadObj = mapToSanitizedJsonObject(ev.payload)
        return CloudEvent(
            clientEventId = deterministicEventId(ev.type, deviceHash ?: ev.device?.name, occurredMs),
            eventType = ev.type,
            localDate = localDate,
            occurredAt = ev.occurredAt,
            device = devObj,
            payload = payloadObj,
        )
    }

    fun sanitizeJsonObject(
        source: JSONObject,
        recordType: String? = null,
        depth: Int = 0,
    ): JSONObject {
        val out = JSONObject()
        val keys = source.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val lower = k.lowercase()
            if (lower in BLACKLISTED_KEYS || lower in DISALLOWED_UNSTRUCTURED_SENSOR_KEYS) continue
            if (lower == "route_points" && (recordType != TYPE_EXERCISE_SESSION || depth > 0)) continue
            val v = source.opt(k)
            when (v) {
                is JSONObject -> out.put(k, sanitizeJsonObject(v, recordType = recordType, depth = depth + 1))
                is JSONArray -> out.put(k, sanitizeJsonArray(v, recordType = recordType, depth = depth + 1))
                else -> out.put(k, v)
            }
        }
        return out
    }

    private fun sanitizeJsonArray(
        source: JSONArray,
        recordType: String? = null,
        depth: Int = 0,
    ): JSONArray {
        val out = JSONArray()
        for (i in 0 until source.length()) {
            when (val v = source.opt(i)) {
                is JSONObject -> out.put(sanitizeJsonObject(v, recordType = recordType, depth = depth + 1))
                is JSONArray -> out.put(sanitizeJsonArray(v, recordType = recordType, depth = depth + 1))
                else -> out.put(v)
            }
        }
        return out
    }

    private fun mapToSanitizedJsonObject(map: Map<String, Any?>): JSONObject {
        val out = JSONObject()
        for ((k, v) in map) {
            val lower = k.lowercase()
            if (lower in BLACKLISTED_KEYS || lower in DISALLOWED_UNSTRUCTURED_SENSOR_KEYS || lower == "route_points" || v == null) {
                continue
            }
            when (v) {
                is Map<*, *> -> {
                    val nested = JSONObject()
                    for ((nk, nv) in v) {
                        val keyStr = nk?.toString() ?: continue
                        val nLower = keyStr.lowercase()
                        if (nLower in BLACKLISTED_KEYS || nLower in DISALLOWED_UNSTRUCTURED_SENSOR_KEYS || nLower == "route_points" || nv == null) {
                            continue
                        }
                        nested.put(keyStr, nv)
                    }
                    out.put(k, nested)
                }
                is Iterable<*> -> {
                    val arr = JSONArray()
                    v.forEach { if (it != null) arr.put(it) }
                    out.put(k, arr)
                }
                else -> out.put(k, v)
            }
        }
        return out
    }

    private fun buildDailySummariesFromHc(
        records: SyncRecords,
        hrPoints: List<Pair<Long, Long>>,
        zoneId: ZoneId,
    ): List<CloudRecord> {
        val stepsByDay = linkedMapOf<String, Long>()
        val distByDay = linkedMapOf<String, Double>()
        val activeKcalByDay = linkedMapOf<String, Double>()
        val totalKcalByDay = linkedMapOf<String, Double>()
        val hrByDay = linkedMapOf<String, MutableList<Long>>()
        val rhrByDay = linkedMapOf<String, MutableList<Long>>()
        val hrvByDay = linkedMapOf<String, MutableList<Double>>()
        val spo2ByDay = linkedMapOf<String, MutableList<Double>>()
        val hydrationByDay = linkedMapOf<String, Double>()
        val elevByDay = linkedMapOf<String, Double>()
        val rrByDay = linkedMapOf<String, MutableList<Double>>()
        val vo2ByDay = linkedMapOf<String, MutableList<Double>>()

        for (s in records.steps) {
            val d = localDateFromIso(s.startTime, zoneId)
            stepsByDay[d] = (stepsByDay[d] ?: 0L) + s.count
        }
        for (dist in records.distance) {
            val d = localDateFromIso(dist.startTime, zoneId)
            distByDay[d] = (distByDay[d] ?: 0.0) + dist.meters
        }
        for (c in records.activeCaloriesBurned) {
            val d = localDateFromIso(c.startTime, zoneId)
            activeKcalByDay[d] = (activeKcalByDay[d] ?: 0.0) + c.kcal
        }
        for (c in records.totalCaloriesBurned) {
            val d = localDateFromIso(c.startTime, zoneId)
            totalKcalByDay[d] = (totalKcalByDay[d] ?: 0.0) + c.kcal
        }
        for ((tsMs, bpm) in hrPoints) {
            if (tsMs <= 0L) continue
            val d = Instant.ofEpochMilli(tsMs).atZone(zoneId).toLocalDate().toString()
            hrByDay.getOrPut(d) { mutableListOf() }.add(bpm)
        }
        for (r in records.restingHeartRate) {
            val d = localDateFromIso(r.time, zoneId)
            rhrByDay.getOrPut(d) { mutableListOf() }.add(r.bpm)
        }
        for (h in records.hrvRmssd) {
            val d = localDateFromIso(h.time, zoneId)
            hrvByDay.getOrPut(d) { mutableListOf() }.add(h.rmssdMs)
        }
        for (sp in records.spo2) {
            val d = localDateFromIso(sp.time, zoneId)
            spo2ByDay.getOrPut(d) { mutableListOf() }.add(sp.percentage)
        }
        for (hy in records.hydration) {
            val d = localDateFromIso(hy.startTime, zoneId)
            hydrationByDay[d] = (hydrationByDay[d] ?: 0.0) + hy.volumeLiters
        }
        for (el in records.elevationGained) {
            val d = localDateFromIso(el.startTime, zoneId)
            elevByDay[d] = (elevByDay[d] ?: 0.0) + el.elevationMeters
        }
        for (rr in records.respiratoryRate) {
            val d = localDateFromIso(rr.time, zoneId)
            rrByDay.getOrPut(d) { mutableListOf() }.add(rr.breathsPerMinute)
        }
        for (vm in records.vo2Max) {
            val d = localDateFromIso(vm.time, zoneId)
            vo2ByDay.getOrPut(d) { mutableListOf() }.add(vm.vo2MlPerMinKg)
        }

        val allDays = sortedSetOf<String>()
        allDays.addAll(stepsByDay.keys)
        allDays.addAll(distByDay.keys)
        allDays.addAll(activeKcalByDay.keys)
        allDays.addAll(totalKcalByDay.keys)
        allDays.addAll(hrByDay.keys)
        allDays.addAll(rhrByDay.keys)
        allDays.addAll(hrvByDay.keys)
        allDays.addAll(spo2ByDay.keys)
        allDays.addAll(hydrationByDay.keys)
        allDays.addAll(elevByDay.keys)
        allDays.addAll(rrByDay.keys)
        allDays.addAll(vo2ByDay.keys)

        return allDays.mapNotNull { day ->
            val p = JSONObject()
            stepsByDay[day]?.let { p.put("steps", it) }
            distByDay[day]?.let { p.put("distance_m", round1(it)) }
            activeKcalByDay[day]?.let { p.put("active_kcal", it.roundToInt()) }
            totalKcalByDay[day]?.let { p.put("total_kcal", it.roundToInt()) }
            hrByDay[day]?.takeIf { it.isNotEmpty() }?.let { hrs ->
                p.put("avg_hr", round1(hrs.average()))
                p.put("min_hr", hrs.min())
                p.put("max_hr", hrs.max())
            }
            rhrByDay[day]?.takeIf { it.isNotEmpty() }?.let { p.put("resting_hr", round1(it.average())) }
            hrvByDay[day]?.takeIf { it.isNotEmpty() }?.let { p.put("hrv_rmssd_ms", round1(it.average())) }
            spo2ByDay[day]?.takeIf { it.isNotEmpty() }?.let {
                p.put("spo2_avg", round1(it.average()))
                p.put("spo2_min", round1(it.min()))
            }
            hydrationByDay[day]?.let { p.put("hydration_liters", round2(it)) }
            elevByDay[day]?.let { p.put("elevation_gained_m", round1(it)) }
            rrByDay[day]?.takeIf { it.isNotEmpty() }?.let { p.put("respiratory_rate_bpm", round1(it.average())) }
            vo2ByDay[day]?.takeIf { it.isNotEmpty() }?.let { p.put("vo2_max", round1(it.average())) }
            if (p.length() == 0) return@mapNotNull null

            val ld = runCatching { LocalDate.parse(day) }.getOrNull() ?: return@mapNotNull null
            val recordedIso = VitaBridgeJson.formatTimestamp(
                ld.atTime(23, 59, 0).atZone(zoneId).toInstant(),
                zoneId,
            )
            CloudRecord(
                recordType = TYPE_DAILY_SUMMARY,
                recordKey = day,
                localDate = day,
                recordedAt = recordedIso,
                payload = p,
            )
        }
    }

    private data class SleepStats(
        val totalSleepMinutes: Int,
        val deepMinutes: Int,
        val lightMinutes: Int,
        val remMinutes: Int,
        val awakeMinutes: Int,
        val awakeCount: Int,
    )

    private fun computeSleepStats(session: SleepSessionEntry): SleepStats {
        var deepSec = 0L
        var lightSec = 0L
        var remSec = 0L
        var asleepGenericSec = 0L
        var awakeSec = 0L
        var awakeCount = 0
        for (stage in session.stages) {
            val durSec = ((epochMsFromIso(stage.endTime) - epochMsFromIso(stage.startTime)) / 1000L)
                .coerceAtLeast(0L)
            when (stage.stage) {
                SleepSessionRecord.STAGE_TYPE_DEEP -> deepSec += durSec
                SleepSessionRecord.STAGE_TYPE_LIGHT -> lightSec += durSec
                SleepSessionRecord.STAGE_TYPE_REM -> remSec += durSec
                SleepSessionRecord.STAGE_TYPE_AWAKE,
                SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED,
                SleepSessionRecord.STAGE_TYPE_OUT_OF_BED -> {
                    awakeSec += durSec
                    if (durSec > 0) awakeCount++
                }
                SleepSessionRecord.STAGE_TYPE_SLEEPING -> asleepGenericSec += durSec
            }
        }
        val summedSleepMin = ((deepSec + lightSec + remSec + asleepGenericSec) / 60L).toInt()
        val spanMin = ((epochMsFromIso(session.endTime) - epochMsFromIso(session.startTime)) / 60_000L)
            .toInt()
            .coerceAtLeast(0)
        val totalSleepMin = if (summedSleepMin > 0) summedSleepMin else (spanMin - (awakeSec / 60L).toInt()).coerceAtLeast(0)
        return SleepStats(
            totalSleepMinutes = totalSleepMin,
            deepMinutes = (deepSec / 60L).toInt(),
            lightMinutes = (lightSec / 60L).toInt(),
            remMinutes = (remSec / 60L).toInt(),
            awakeMinutes = (awakeSec / 60L).toInt(),
            awakeCount = awakeCount,
        )
    }

    private fun canonicalHcSleepStage(stageType: Int): String? = when (stageType) {
        SleepSessionRecord.STAGE_TYPE_DEEP -> "deep"
        SleepSessionRecord.STAGE_TYPE_LIGHT -> "light"
        SleepSessionRecord.STAGE_TYPE_REM -> "rem"
        SleepSessionRecord.STAGE_TYPE_AWAKE,
        SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED,
        SleepSessionRecord.STAGE_TYPE_OUT_OF_BED -> "awake"
        SleepSessionRecord.STAGE_TYPE_SLEEPING -> "sleeping"
        else -> null
    }

    private fun buildSleepStagesFromHc(
        stages: List<SleepStageEntry>,
        zoneId: ZoneId,
    ): JSONArray? {
        if (stages.isEmpty()) return null
        val normalized = stages.mapNotNull { st ->
            val label = canonicalHcSleepStage(st.stage) ?: return@mapNotNull null
            val startMs = epochMsFromIso(st.startTime)
            val endMs = epochMsFromIso(st.endTime)
            if (startMs <= 0L || endMs <= startMs) return@mapNotNull null
            TodaySnapshot.SleepStageSegment(label, startMs, endMs)
        }
        return buildSleepStagesFromSegments(normalized, zoneId)
    }

    private fun buildSleepStagesFromSegments(
        segments: List<TodaySnapshot.SleepStageSegment>,
        zoneId: ZoneId,
    ): JSONArray? {
        if (segments.isEmpty()) return null
        val valid = segments.mapNotNull { seg ->
            val label = seg.stage.trim().lowercase()
            if (label !in CANONICAL_SLEEP_STAGES) return@mapNotNull null
            if (seg.startEpochMs <= 0L || seg.endEpochMs <= seg.startEpochMs) return@mapNotNull null
            seg.copy(stage = label)
        }.sortedBy { it.startEpochMs }
        if (valid.isEmpty()) return null

        // Merge contiguous identical canonical stages so minute-sampled providers stay compact.
        val merged = ArrayList<TodaySnapshot.SleepStageSegment>(valid.size)
        for (seg in valid) {
            val prev = merged.lastOrNull()
            if (prev != null && prev.stage == seg.stage && seg.startEpochMs <= prev.endEpochMs) {
                merged[merged.lastIndex] = prev.copy(endEpochMs = maxOf(prev.endEpochMs, seg.endEpochMs))
            } else {
                merged.add(seg)
            }
        }

        val arr = JSONArray()
        for (seg in merged.take(MAX_SLEEP_STAGES)) {
            arr.put(
                JSONObject()
                    .put("stage", seg.stage)
                    .put("start", VitaBridgeJson.formatTimestamp(Instant.ofEpochMilli(seg.startEpochMs), zoneId))
                    .put("end", VitaBridgeJson.formatTimestamp(Instant.ofEpochMilli(seg.endEpochMs), zoneId)),
            )
        }
        return if (arr.length() > 0) arr else null
    }

    private val CANONICAL_SLEEP_STAGES = setOf("deep", "light", "rem", "awake", "sleeping")

    private fun buildStrengthSummaryJson(notes: String, sourcePackage: String?): JSONArray? {
        val parsed = runCatching { VitaBridgeStrengthNotesParser.parse(notes, sourcePackage) }.getOrNull()
            ?: return null
        if (parsed.exercises.isEmpty()) return null
        val arr = JSONArray()
        for (ex in parsed.exercises.take(40)) {
            val setsArr = JSONArray()
            for (s in ex.sets.take(20)) {
                val obj = JSONObject().put("reps", s.reps)
                if (s.volume > 0.0) obj.put("volume", round1(s.volume))
                s.parts.firstOrNull()?.weight?.let { obj.put("weight", round2(it)) }
                s.tag?.let { obj.put("tag", it) }
                if (s.parts.size > 1) {
                    val partsArr = JSONArray()
                    for (part in s.parts.take(10)) {
                        val pObj = JSONObject().put("reps", part.reps)
                        part.weight?.let { pObj.put("weight", round2(it)) }
                        partsArr.put(pObj)
                    }
                    obj.put("parts", partsArr)
                }
                setsArr.put(obj)
            }
            arr.put(
                JSONObject()
                    .put("name", ex.name)
                    .put("set_count", ex.sets.size)
                    .put("total_reps", ex.totalReps)
                    .put("total_volume", round1(ex.totalVolume))
                    .put("unit", parsed.weightUnit ?: "kg")
                    .put("sets", setsArr),
            )
        }
        return arr
    }

    private fun <T> nearestWithin(candidates: List<Pair<Long, T>>, targetMs: Long): T? =
        candidates
            .filter { (t, _) -> t > 0L && abs(t - targetMs) <= BODY_COMP_PAIR_WINDOW_MS }
            .minByOrNull { (t, _) -> abs(t - targetMs) }
            ?.second

    private fun overlaps(aStart: Long, aEnd: Long, bStart: Long, bEnd: Long): Boolean =
        aStart < bEnd && aEnd > bStart

    private fun round1(v: Double): Double = (v * 10.0).roundToLong() / 10.0
    private fun round2(v: Double): Double = (v * 100.0).roundToLong() / 100.0
    private fun round5(v: Double): Double = (v * 100_000.0).roundToLong() / 100_000.0
}
