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
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.util.BodyCompositionCalculator.BodyComposition
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.Period
import java.time.ZoneId
import java.util.UUID
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.roundToInt

/**
 * Brand-neutral personal body-composition calibration & impedance EWMA smoothing engine.
 *
 * Applies automatically to any bio-impedance scale (`DeviceKind.SCALE`) that reports raw
 * `WeightSample.impedanceOhm` (e.g. Mi Body Composition Scale, 1byone/LeFu, QN-Scale) while
 * leaving weight-only scales and uncalibrated users completely untouched.
 *
 * Design invariants:
 * - Zero database schema changes: stores only lightweight anchor preferences (`k` + optional
 *   circumferences) and replays impedance EWMA deterministically from raw DB samples so UI,
 *   widgets, Health Connect, and webhooks always see identical smooth numbers.
 * - Full sex & missing-field fallbacks:
 *   - Male: U.S. Navy (waist - neck) -> RFM (64 - 20 * H / waist) if neck omitted.
 *   - Female: U.S. Navy (waist + hip - neck) -> RFM (76 - 20 * H / waist) if neck or hip omitted.
 *   - Unset / other sex: midpoint of male & female estimates (never fails).
 *   - Missing DOB/age: falls back to 28 years.
 *   - Zero prior impedance weigh-ins on save: persists circumferences cleanly and auto-anchors `k`
 *     silently once the first valid impedance reading arrives.
 */
object VitaBridgeBodyCalibration {

    const val IMPEDANCE_MIN_OHM = 150.0
    const val IMPEDANCE_MAX_OHM = 1200.0
    const val JUMP_THRESHOLD_OHM = 40.0
    const val ALPHA_NORMAL = 0.25
    const val ALPHA_OUTLIER = 0.05
    const val K_MIN = 0.85
    const val K_MAX = 1.25
    const val BF_MIN = 3.0
    const val BF_MAX = 50.0

    const val WAIST_MIN_CM = 40f
    const val WAIST_MAX_CM = 200f
    const val NECK_MIN_CM = 20f
    const val NECK_MAX_CM = 70f
    const val HIP_MIN_CM = 50f
    const val HIP_MAX_CM = 200f

    private const val MAX_ANCHOR_SAMPLES = 7
    private const val DEFAULT_AGE_YEARS = 28
    private const val ANCHOR_PRIMARY_WINDOW_MS = 14L * 24L * 60L * 60L * 1000L
    private const val ANCHOR_FALLBACK_WINDOW_MS = 90L * 24L * 60L * 60L * 1000L
    private const val DAY_MS = 24L * 60L * 60L * 1000L

    private const val KEY_K = "vitabridge_body_cal_k"
    private const val KEY_WAIST_CM = "vitabridge_body_cal_waist_cm"
    const val KEY_NECK_CM = "vitabridge_body_cal_neck_cm"
    const val KEY_HIP_CM = "vitabridge_body_cal_hip_cm"
    private const val KEY_ENABLED = "vitabridge_body_cal_enabled"
    private const val KEY_RECORDS_V2 = "vitabridge_body_cal_records_v2"
    private const val KEY_REVISION = "vitabridge_body_cal_revision"

    data class CircumferenceRecord(
        val id: String,
        val recordedAtMs: Long,
        val localDate: String,
        val waistCm: Float,
        val neckCm: Float? = null,
        val hipCm: Float? = null,
        val resolvedK: Float? = null,
        val profileSignature: String? = null,
        val updatedAtMs: Long = recordedAtMs,
    ) {
        val hasValidWaist: Boolean
            get() = waistCm.isFinite() && waistCm in WAIST_MIN_CM..WAIST_MAX_CM

        fun hasUsableK(currentSignature: String?): Boolean =
            resolvedK != null &&
                resolvedK.isFinite() &&
                resolvedK.toDouble() in K_MIN..K_MAX &&
                (profileSignature == null || currentSignature == null || profileSignature == currentSignature)
    }

    data class StoredCalibration(
        val enabled: Boolean = false,
        val calibrationK: Float? = null,
        val waistCm: Float? = null,
        val neckCm: Float? = null,
        val hipCm: Float? = null,
        val records: List<CircumferenceRecord> = emptyList(),
    ) {
        val hasValidWaist: Boolean
            get() = records.any { it.hasValidWaist } ||
                (waistCm != null && waistCm.isFinite() && waistCm in WAIST_MIN_CM..WAIST_MAX_CM)

        val hasAnchorK: Boolean
            get() = calibrationK != null && calibrationK.isFinite() && calibrationK.toDouble() in K_MIN..K_MAX

        val latestRecord: CircumferenceRecord?
            get() = records.filter { it.hasValidWaist }.maxWithOrNull(
                compareBy<CircumferenceRecord> { it.recordedAtMs }.thenBy { it.updatedAtMs }
            )

        /**
         * Returns time-sorted valid circumference records; synthesizes a single legacy record when
         * only single-point fields were populated (e.g. direct unit-test construction).
         */
        fun effectiveRecords(): List<CircumferenceRecord> {
            val valid = records
                .filter { it.hasValidWaist }
                .sortedWith(compareBy<CircumferenceRecord> { it.recordedAtMs }.thenBy { it.updatedAtMs })
            if (valid.isNotEmpty()) return valid
            val w = waistCm?.takeIf { it.isFinite() && it in WAIST_MIN_CM..WAIST_MAX_CM } ?: return emptyList()
            return listOf(
                CircumferenceRecord(
                    id = LEGACY_RECORD_ID,
                    recordedAtMs = 0L,
                    localDate = "",
                    waistCm = w,
                    neckCm = neckCm?.takeIf { it.isFinite() },
                    hipCm = hipCm?.takeIf { it.isFinite() },
                    resolvedK = calibrationK?.takeIf { it.isFinite() && it.toDouble() in K_MIN..K_MAX },
                    profileSignature = null,
                    updatedAtMs = 0L,
                )
            )
        }
    }

    data class UserMetrics(
        val gender: Int,
        val heightCm: Int,
        val ageYears: Int,
    ) {
        val profileSignature: String
            get() = "$gender|$heightCm|$ageYears"
    }

    data class WeighInPoint(
        val weightKg: Float,
        val impedanceOhm: Int,
    )

    data class TimestampedWeighIn(
        val timestampMs: Long,
        val weightKg: Float,
        val impedanceOhm: Int,
    ) {
        fun toPoint(): WeighInPoint = WeighInPoint(weightKg, impedanceOhm)
    }

    data class ResolvedAnchor(
        val recordId: String,
        val recordedAtMs: Long,
        val localDate: String,
        val waistCm: Float,
        val k: Double,
        val updatedAtMs: Long = recordedAtMs,
    )

    data class ResolvedAtTime(
        val k: Double,
        val matchedWaistCm: Float,
    )

    data class AnchorPointSelection(
        val points: List<WeighInPoint>,
        val isPrimaryWindow: Boolean,
    )

    data class RuntimeCalibration(
        val stored: StoredCalibration,
        val user: UserMetrics,
        val onAnchorResolved: ((Double) -> Unit)? = null,
        val onRecordAnchorResolved: ((recordId: String, k: Double, profileSignature: String) -> Unit)? = null,
        val loadWeighInsAround: ((centerMs: Long) -> List<TimestampedWeighIn>)? = null,
    )

    private const val LEGACY_RECORD_ID = "legacy-single-anchor"

    // -------------------------------------------------------------------------
    // Pure mathematical pipeline (100% deterministic & JVM unit-testable)
    // -------------------------------------------------------------------------

    /**
     * Computes anchor body fat % from tape circumferences using U.S. Navy equations with
     * graceful RFM fallback when neck/hip are omitted, and midpoint fallback when sex is unset.
     */
    @JvmStatic
    fun estimateAnchorBodyFatPercent(
        waistCm: Double,
        neckCm: Double?,
        hipCm: Double?,
        heightCm: Double,
        gender: Int,
    ): Double? {
        if (!heightCm.isFinite() || heightCm !in 100.0..240.0) return null
        if (!waistCm.isFinite() || waistCm !in WAIST_MIN_CM.toDouble()..WAIST_MAX_CM.toDouble()) return null

        val validNeck = neckCm?.takeIf { it.isFinite() && it in NECK_MIN_CM.toDouble()..NECK_MAX_CM.toDouble() }
        val validHip = hipCm?.takeIf { it.isFinite() && it in HIP_MIN_CM.toDouble()..HIP_MAX_CM.toDouble() }

        fun maleEstimate(): Double {
            if (validNeck != null && waistCm - validNeck > 5.0) {
                val denom = 1.0324 - 0.19077 * log10(waistCm - validNeck) + 0.15456 * log10(heightCm)
                if (denom > 0.2) return 495.0 / denom - 450.0
            }
            return 64.0 - 20.0 * (heightCm / waistCm)
        }

        fun femaleEstimate(): Double {
            if (validNeck != null && validHip != null && waistCm + validHip - validNeck > 5.0) {
                val denom = 1.29579 - 0.35004 * log10(waistCm + validHip - validNeck) + 0.22100 * log10(heightCm)
                if (denom > 0.2) return 495.0 / denom - 450.0
            }
            return 76.0 - 20.0 * (heightCm / waistCm)
        }

        val raw = when (gender) {
            ActivityUser.GENDER_MALE -> maleEstimate()
            ActivityUser.GENDER_FEMALE -> femaleEstimate()
            else -> 0.5 * (maleEstimate() + femaleEstimate())
        }
        return raw.takeIf { it.isFinite() }?.coerceIn(BF_MIN, BF_MAX)
    }

    /**
     * Raw H^2/R lean body mass model (kg) before personal anchor scaling.
     */
    @JvmStatic
    fun rawLbmKg(
        gender: Int,
        heightCm: Double,
        weightKg: Double,
        ageYears: Int,
        impedanceOhm: Double,
    ): Double? {
        if (!heightCm.isFinite() || heightCm !in 100.0..240.0) return null
        if (!weightKg.isFinite() || weightKg !in 30.0..250.0) return null
        if (!impedanceOhm.isFinite() || impedanceOhm !in IMPEDANCE_MIN_OHM..IMPEDANCE_MAX_OHM) return null

        val age = if (ageYears in 12..100) ageYears.toDouble() else DEFAULT_AGE_YEARS.toDouble()
        val h2r = (heightCm * heightCm) / impedanceOhm

        fun maleLbm() = 0.637 * h2r + 0.205 * weightKg - 0.180 * age + 12.5
        fun femaleLbm() = 0.530 * h2r + 0.205 * weightKg - 0.120 * age + 3.5

        val lbm = when (gender) {
            ActivityUser.GENDER_MALE -> maleLbm()
            ActivityUser.GENDER_FEMALE -> femaleLbm()
            else -> 0.5 * (maleLbm() + femaleLbm())
        }
        return lbm.takeIf { it.isFinite() && it > 10.0 }
    }

    /**
     * Solves personal anchor multiplier `k` from 1..7 recent valid impedance weigh-ins, clamped to
     * [K_MIN, K_MAX]. Returns null if no valid impedance weigh-in exists yet (deferred anchoring).
     */
    @JvmStatic
    fun computeCalibrationK(
        anchorBodyFatPct: Double,
        recentPoints: List<WeighInPoint>,
        user: UserMetrics,
    ): Double? {
        if (!anchorBodyFatPct.isFinite() || anchorBodyFatPct !in BF_MIN..BF_MAX) return null
        val valid = recentPoints
            .filter { it.weightKg.isFinite() && it.weightKg in 30f..250f && it.impedanceOhm.toDouble() in IMPEDANCE_MIN_OHM..IMPEDANCE_MAX_OHM }
            .takeLast(MAX_ANCHOR_SAMPLES)
        if (valid.isEmpty()) return null

        val w0 = valid.map { it.weightKg.toDouble() }.average()
        val r0 = valid.map { it.impedanceOhm.toDouble() }.average()
        val lbm0 = w0 * (1.0 - anchorBodyFatPct / 100.0)
        val lbmRaw = rawLbmKg(user.gender, user.heightCm.toDouble(), w0, user.ageYears, r0) ?: return null
        if (lbmRaw <= 0.0) return null
        return (lbm0 / lbmRaw).coerceIn(K_MIN, K_MAX)
    }

    /**
     * Single EWMA step for raw impedance:
     * - Out of [150, 1200] ohm -> holds previous smoothed value.
     * - Jump > 40 ohm -> heavy attenuation (alpha = 0.05).
     * - Normal reading -> responsive smoothing (alpha = 0.25).
     */
    @JvmStatic
    fun nextEwmaImpedance(rawImpedanceOhm: Int?, prevEwmaOhm: Double?): Double? {
        if (rawImpedanceOhm == null || rawImpedanceOhm.toDouble() !in IMPEDANCE_MIN_OHM..IMPEDANCE_MAX_OHM) {
            return prevEwmaOhm
        }
        val r = rawImpedanceOhm.toDouble()
        if (prevEwmaOhm == null || !prevEwmaOhm.isFinite()) {
            return r
        }
        val alpha = if (abs(r - prevEwmaOhm) > JUMP_THRESHOLD_OHM) ALPHA_OUTLIER else ALPHA_NORMAL
        return alpha * r + (1.0 - alpha) * prevEwmaOhm
    }

    /**
     * Computes final calibrated body fat % (rounded to 0.1%) from weight, EWMA impedance, and `k`.
     */
    @JvmStatic
    fun computeCalibratedBodyFatPercent(
        weightKg: Double,
        smoothedImpedanceOhm: Double,
        calibrationK: Double,
        user: UserMetrics,
    ): Float? {
        if (!weightKg.isFinite() || weightKg !in 30.0..250.0) return null
        if (!calibrationK.isFinite()) return null
        val lbmRaw = rawLbmKg(user.gender, user.heightCm.toDouble(), weightKg, user.ageYears, smoothedImpedanceOhm)
            ?: return null
        val k = calibrationK.coerceIn(K_MIN, K_MAX)
        val lbm = lbmRaw * k
        val bf = ((weightKg - lbm) / weightKg * 100.0).coerceIn(BF_MIN, BF_MAX)
        return ((bf * 10.0).roundToInt() / 10.0).toFloat()
    }

    /**
     * Builds a self-consistent [BodyComposition] from calibrated [bodyFatPercent] when no raw
     * vendor composition was available (e.g., an isolated out-of-range impedance reading carried
     * forward via EWMA).
     */
    @JvmStatic
    fun buildCompositionFromBodyFat(weightKg: Float, bodyFatPercent: Float): BodyComposition {
        val bf = bodyFatPercent.toDouble().coerceIn(BF_MIN, BF_MAX)
        val ffm = (weightKg * (1.0 - bf / 100.0)).coerceAtLeast(1.0)
        val waterPct = ((100.0 - bf) * 0.72).coerceIn(20.0, 80.0).toFloat()
        val boneKg = (ffm * 0.055).coerceIn(0.5, 6.0).toFloat()
        val muscleKg = (ffm - boneKg).coerceIn(1.0, (weightKg - 0.1).coerceAtLeast(1.0)).toFloat()
        val bmr = (21.6 * ffm + 370.0).roundToInt().coerceAtLeast(500)
        return BodyComposition(bf.toFloat(), waterPct, muscleKg, boneKg, bmr)
    }

    /**
     * Selects up to [MAX_ANCHOR_SAMPLES] valid impedance weigh-ins around [anchorTimestampMs] and
     * indicates whether the points came from the anchor's primary 14-day neighborhood (`true`) or
     * the wider ±90-day fallback (`false`).
     */
    @JvmStatic
    fun selectAnchorPointsWithWindow(
        anchorTimestampMs: Long,
        weighIns: List<TimestampedWeighIn>,
    ): AnchorPointSelection {
        val valid = weighIns
            .filter {
                it.weightKg.isFinite() &&
                    it.weightKg in 30f..250f &&
                    it.impedanceOhm.toDouble() in IMPEDANCE_MIN_OHM..IMPEDANCE_MAX_OHM
            }
            .sortedBy { it.timestampMs }
        if (valid.isEmpty()) return AnchorPointSelection(emptyList(), isPrimaryWindow = false)
        if (anchorTimestampMs <= 0L) {
            return AnchorPointSelection(valid.takeLast(MAX_ANCHOR_SAMPLES).map { it.toPoint() }, isPrimaryWindow = true)
        }

        val endOfAnchorDay = anchorTimestampMs + DAY_MS - 1L
        val priorWindow = valid.filter { it.timestampMs in (anchorTimestampMs - ANCHOR_PRIMARY_WINDOW_MS)..endOfAnchorDay }
        if (priorWindow.isNotEmpty()) {
            return AnchorPointSelection(priorWindow.takeLast(MAX_ANCHOR_SAMPLES).map { it.toPoint() }, isPrimaryWindow = true)
        }

        val afterWindow = valid.filter { it.timestampMs in anchorTimestampMs..(anchorTimestampMs + ANCHOR_PRIMARY_WINDOW_MS) }
        if (afterWindow.isNotEmpty()) {
            return AnchorPointSelection(afterWindow.take(MAX_ANCHOR_SAMPLES).map { it.toPoint() }, isPrimaryWindow = true)
        }

        val wideWindow = valid
            .filter { abs(it.timestampMs - anchorTimestampMs) <= ANCHOR_FALLBACK_WINDOW_MS }
            .sortedBy { abs(it.timestampMs - anchorTimestampMs) }
            .take(MAX_ANCHOR_SAMPLES)
            .sortedBy { it.timestampMs }
        return AnchorPointSelection(wideWindow.map { it.toPoint() }, isPrimaryWindow = false)
    }

    /**
     * Selects up to [MAX_ANCHOR_SAMPLES] valid impedance weigh-ins around [anchorTimestampMs]:
     * 1. Prefer readings in `[T - 14d, T + 1d)` (taking the most recent 7 up to end of anchor day).
     * 2. Otherwise widen forward to `[T, T + 14d]` (taking the earliest 7).
     * 3. Otherwise pick the closest 7 readings within ±90 days around `T`.
     */
    @JvmStatic
    fun selectAnchorPointsForTimestamp(
        anchorTimestampMs: Long,
        weighIns: List<TimestampedWeighIn>,
    ): List<WeighInPoint> = selectAnchorPointsWithWindow(anchorTimestampMs, weighIns).points

    /**
     * Resolves the calibration factor `k` and matched waist at [timestampMs] using causal
     * piecewise-constant step intervals (`[T_i, T_{i+1})` uses `r[i]`):
     * - Earlier than the first anchor (`timestampMs < r[0].recordedAtMs`) -> returns `null` so
     *   pre-baseline history stays uncalibrated on the 14-day outlier stabilizer.
     * - At or after `r[i]` and before `r[i+1]` -> selects `r[i]`, never retroactively altered by
     *   newer anchors.
     * - Duplicate `recordedAtMs` deterministically select the latest `updatedAtMs`.
     */
    @JvmStatic
    fun resolveAnchorForTimestamp(
        timestampMs: Long,
        resolvedAnchors: List<ResolvedAnchor>,
    ): ResolvedAtTime? {
        val sorted = resolvedAnchors
            .filter { it.k.isFinite() && it.waistCm.isFinite() }
            .sortedWith(compareBy<ResolvedAnchor> { it.recordedAtMs }.thenBy { it.updatedAtMs })
        if (sorted.isEmpty()) return null
        val active = sorted.lastOrNull { it.recordedAtMs <= timestampMs } ?: return null
        return ResolvedAtTime(
            k = active.k.coerceIn(K_MIN, K_MAX),
            matchedWaistCm = active.waistCm,
        )
    }

    /**
     * Resolves the recorded waist anchor (cm) associated with [timestampMs] for cloud/export
     * attribution. Returns `null` when calibration is disabled, has no valid records, or
     * [timestampMs] predates the first recorded anchor.
     */
    @JvmStatic
    fun resolveCalibrationWaistForTimestamp(
        stored: StoredCalibration?,
        timestampMs: Long,
    ): Float? {
        if (stored == null || !stored.enabled) return null
        val records = stored.effectiveRecords()
        if (records.isEmpty()) return null
        return records.lastOrNull { it.recordedAtMs <= timestampMs }?.waistCm
    }

    @JvmStatic
    fun localDateToEpochMs(date: LocalDate, zoneId: ZoneId = ZoneId.systemDefault()): Long =
        date.atStartOfDay(zoneId).toInstant().toEpochMilli()

    // -------------------------------------------------------------------------
    // Preferences & runtime helpers
    // -------------------------------------------------------------------------

    @JvmStatic
    fun revision(context: Context): Long =
        PreferenceManager.getDefaultSharedPreferences(context.applicationContext).getLong(KEY_REVISION, 0L)

    @JvmStatic
    fun load(context: Context): StoredCalibration =
        load(PreferenceManager.getDefaultSharedPreferences(context.applicationContext))

    @JvmStatic
    fun load(prefs: SharedPreferences): StoredCalibration {
        val enabled = prefs.getBoolean(KEY_ENABLED, false)
        val hasV2 = prefs.contains(KEY_RECORDS_V2)
        val records = if (hasV2) {
            parseRecordsJson(prefs.getString(KEY_RECORDS_V2, null))
        } else {
            val migrated = migrateLegacyRecord(prefs)
            if (migrated != null) {
                val list = listOf(migrated)
                persistState(prefs, enabled = enabled, records = list, bumpRevision = false)
                list
            } else {
                emptyList()
            }
        }
        val latest = records.maxWithOrNull(
            compareBy<CircumferenceRecord> { it.recordedAtMs }.thenBy { it.updatedAtMs }
        )
        return StoredCalibration(
            enabled = enabled,
            calibrationK = latest?.resolvedK ?: if (!hasV2) prefs.getFloat(KEY_K, Float.NaN).takeIf { it.isFinite() } else null,
            waistCm = latest?.waistCm ?: if (!hasV2) prefs.getFloat(KEY_WAIST_CM, Float.NaN).takeIf { it.isFinite() } else null,
            neckCm = latest?.neckCm ?: if (!hasV2) prefs.getFloat(KEY_NECK_CM, Float.NaN).takeIf { it.isFinite() } else null,
            hipCm = latest?.hipCm ?: if (!hasV2) prefs.getFloat(KEY_HIP_CM, Float.NaN).takeIf { it.isFinite() } else null,
            records = records,
        )
    }

    @JvmStatic
    fun setEnabled(context: Context, enabled: Boolean): StoredCalibration =
        setEnabled(PreferenceManager.getDefaultSharedPreferences(context.applicationContext), enabled)

    @JvmStatic
    fun setEnabled(prefs: SharedPreferences, enabled: Boolean): StoredCalibration {
        val current = load(prefs)
        persistState(prefs, enabled = enabled, records = current.records)
        return load(prefs)
    }

    /**
     * Inserts or overwrites the circumference record for [localDate] (one record per day),
     * atomically replacing [replacingRecordId] if provided (e.g. when editing a record's date),
     * solves its personal anchor `k` from weigh-ins around [localDate], and persists the list.
     * Out-of-range or non-finite inputs are rejected cleanly without mutating existing records.
     */
    @JvmStatic
    @JvmOverloads
    fun upsertRecord(
        context: Context,
        localDate: LocalDate,
        waistCm: Float,
        neckCm: Float?,
        hipCm: Float?,
        weighIns: List<TimestampedWeighIn>,
        user: UserMetrics = currentUserMetrics(),
        enableIfNeeded: Boolean = true,
        zoneId: ZoneId = ZoneId.systemDefault(),
        replacingRecordId: String? = null,
    ): StoredCalibration = upsertRecord(
        prefs = PreferenceManager.getDefaultSharedPreferences(context.applicationContext),
        localDate = localDate,
        waistCm = waistCm,
        neckCm = neckCm,
        hipCm = hipCm,
        weighIns = weighIns,
        user = user,
        enableIfNeeded = enableIfNeeded,
        zoneId = zoneId,
        replacingRecordId = replacingRecordId,
    )

    @JvmStatic
    @JvmOverloads
    fun upsertRecord(
        prefs: SharedPreferences,
        localDate: LocalDate,
        waistCm: Float,
        neckCm: Float?,
        hipCm: Float?,
        weighIns: List<TimestampedWeighIn>,
        user: UserMetrics,
        enableIfNeeded: Boolean = true,
        zoneId: ZoneId = ZoneId.systemDefault(),
        replacingRecordId: String? = null,
    ): StoredCalibration {
        val current = load(prefs)
        if (!waistCm.isFinite() || waistCm !in WAIST_MIN_CM..WAIST_MAX_CM) return current
        if (neckCm != null && (!neckCm.isFinite() || neckCm !in NECK_MIN_CM..NECK_MAX_CM)) return current
        if (hipCm != null && (!hipCm.isFinite() || hipCm !in HIP_MIN_CM..HIP_MAX_CM)) return current

        val dateStr = localDate.toString()
        val recordedAtMs = localDateToEpochMs(localDate, zoneId)
        val anchorBf = estimateAnchorBodyFatPercent(
            waistCm = waistCm.toDouble(),
            neckCm = neckCm?.toDouble(),
            hipCm = hipCm?.toDouble(),
            heightCm = user.heightCm.toDouble(),
            gender = user.gender,
        )
        val selection = selectAnchorPointsWithWindow(recordedAtMs, weighIns)
        val k = if (selection.isPrimaryWindow) {
            anchorBf?.let { computeCalibrationK(it, selection.points, user) }?.toFloat()
        } else {
            null
        }
        val existingOnDate = current.records.firstOrNull { it.localDate == dateStr }
        val replacingExisting = replacingRecordId?.let { rid -> current.records.firstOrNull { it.id == rid } }
        val preservedId = existingOnDate?.id ?: replacingExisting?.id ?: UUID.randomUUID().toString()
        val updatedRecord = CircumferenceRecord(
            id = preservedId,
            recordedAtMs = recordedAtMs,
            localDate = dateStr,
            waistCm = waistCm,
            neckCm = neckCm,
            hipCm = hipCm,
            resolvedK = k?.takeIf { it.isFinite() },
            profileSignature = if (k != null && k.isFinite()) user.profileSignature else null,
            updatedAtMs = System.currentTimeMillis(),
        )
        val nextRecords = (current.records.filterNot {
            it.localDate == dateStr || (replacingRecordId != null && it.id == replacingRecordId)
        } + updatedRecord)
            .sortedWith(compareBy<CircumferenceRecord> { it.recordedAtMs }.thenBy { it.updatedAtMs })
        val nextEnabled = if (enableIfNeeded) true else current.enabled
        persistState(prefs, enabled = nextEnabled, records = nextRecords)
        return load(prefs)
    }

    @JvmStatic
    fun deleteRecord(context: Context, recordId: String): StoredCalibration =
        deleteRecord(PreferenceManager.getDefaultSharedPreferences(context.applicationContext), recordId)

    @JvmStatic
    fun deleteRecord(prefs: SharedPreferences, recordId: String): StoredCalibration {
        val current = load(prefs)
        val nextRecords = current.records.filterNot { it.id == recordId }
        persistState(prefs, enabled = current.enabled, records = nextRecords)
        return load(prefs)
    }

    @JvmStatic
    fun saveAndAnchor(
        context: Context,
        waistCm: Float,
        neckCm: Float?,
        hipCm: Float?,
        recentPoints: List<WeighInPoint>,
        user: UserMetrics = currentUserMetrics(),
    ): StoredCalibration {
        val prefs = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
        return saveAndAnchor(prefs, waistCm, neckCm, hipCm, recentPoints, user)
    }

    @JvmStatic
    fun saveAndAnchor(
        prefs: SharedPreferences,
        waistCm: Float,
        neckCm: Float?,
        hipCm: Float?,
        recentPoints: List<WeighInPoint>,
        user: UserMetrics,
    ): StoredCalibration {
        val today = LocalDate.now()
        val nowMs = localDateToEpochMs(today)
        val timestamped = recentPoints.mapIndexed { idx, p ->
            TimestampedWeighIn(nowMs - (recentPoints.size - idx).toLong() * 60_000L, p.weightKg, p.impedanceOhm)
        }
        return upsertRecord(
            prefs = prefs,
            localDate = today,
            waistCm = waistCm,
            neckCm = neckCm,
            hipCm = hipCm,
            weighIns = timestamped,
            user = user,
            enableIfNeeded = true,
        )
    }

    @JvmStatic
    fun persistResolvedAnchorK(context: Context, k: Double) {
        if (!k.isFinite() || k !in K_MIN..K_MAX) return
        val prefs = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
        if (!prefs.getBoolean(KEY_ENABLED, false)) return
        prefs.edit { putFloat(KEY_K, k.toFloat()) }
    }

    @JvmStatic
    fun persistResolvedRecordAnchorK(
        context: Context,
        recordId: String,
        k: Double,
        profileSignature: String,
    ) {
        if (!k.isFinite() || k !in K_MIN..K_MAX) return
        val prefs = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
        persistResolvedRecordAnchorK(prefs, recordId, k, profileSignature)
    }

    @JvmStatic
    fun persistResolvedRecordAnchorK(
        prefs: SharedPreferences,
        recordId: String,
        k: Double,
        profileSignature: String,
    ) {
        if (!k.isFinite() || k !in K_MIN..K_MAX) return
        val current = load(prefs)
        if (!current.enabled || current.records.isEmpty()) return
        var changed = false
        val updated = current.records.map { rec ->
            if (rec.id == recordId) {
                changed = true
                rec.copy(resolvedK = k.toFloat(), profileSignature = profileSignature)
            } else {
                rec
            }
        }
        if (changed) {
            persistState(prefs, enabled = current.enabled, records = updated, bumpRevision = false)
        }
    }

    @JvmStatic
    fun reset(context: Context) {
        reset(PreferenceManager.getDefaultSharedPreferences(context.applicationContext))
    }

    @JvmStatic
    fun reset(prefs: SharedPreferences) {
        val nextRev = prefs.getLong(KEY_REVISION, 0L) + 1L
        prefs.edit {
            remove(KEY_ENABLED)
            remove(KEY_K)
            remove(KEY_WAIST_CM)
            remove(KEY_NECK_CM)
            remove(KEY_HIP_CM)
            remove(KEY_RECORDS_V2)
            putLong(KEY_REVISION, nextRev)
        }
    }

    private fun persistState(
        prefs: SharedPreferences,
        enabled: Boolean,
        records: List<CircumferenceRecord>,
        bumpRevision: Boolean = true,
    ) {
        val sorted = records
            .filter { it.hasValidWaist }
            .sortedWith(compareBy<CircumferenceRecord> { it.recordedAtMs }.thenBy { it.updatedAtMs })
        val latest = sorted.lastOrNull()
        val nextRev = prefs.getLong(KEY_REVISION, 0L) + if (bumpRevision) 1L else 0L
        prefs.edit {
            putBoolean(KEY_ENABLED, enabled)
            putString(KEY_RECORDS_V2, serializeRecordsJson(sorted))
            if (latest != null) {
                putFloat(KEY_WAIST_CM, latest.waistCm)
                if (latest.neckCm != null && latest.neckCm.isFinite()) putFloat(KEY_NECK_CM, latest.neckCm) else remove(KEY_NECK_CM)
                if (latest.hipCm != null && latest.hipCm.isFinite()) putFloat(KEY_HIP_CM, latest.hipCm) else remove(KEY_HIP_CM)
                if (latest.resolvedK != null && latest.resolvedK.isFinite()) putFloat(KEY_K, latest.resolvedK) else remove(KEY_K)
            } else {
                remove(KEY_WAIST_CM)
                remove(KEY_NECK_CM)
                remove(KEY_HIP_CM)
                remove(KEY_K)
            }
            if (bumpRevision) {
                putLong(KEY_REVISION, nextRev)
            }
        }
    }

    private fun migrateLegacyRecord(prefs: SharedPreferences): CircumferenceRecord? {
        val waist = prefs.getFloat(KEY_WAIST_CM, Float.NaN).takeIf { it.isFinite() && it in WAIST_MIN_CM..WAIST_MAX_CM }
            ?: return null
        val neck = prefs.getFloat(KEY_NECK_CM, Float.NaN).takeIf { it.isFinite() && it in NECK_MIN_CM..NECK_MAX_CM }
        val hip = prefs.getFloat(KEY_HIP_CM, Float.NaN).takeIf { it.isFinite() && it in HIP_MIN_CM..HIP_MAX_CM }
        val k = prefs.getFloat(KEY_K, Float.NaN).takeIf { it.isFinite() && it.toDouble() in K_MIN..K_MAX }
        return CircumferenceRecord(
            id = LEGACY_RECORD_ID,
            recordedAtMs = 0L,
            localDate = "",
            waistCm = waist,
            neckCm = neck,
            hipCm = hip,
            resolvedK = k,
            profileSignature = null,
            updatedAtMs = 0L,
        )
    }

    internal fun serializeRecordsJson(records: List<CircumferenceRecord>): String {
        val arr = JSONArray()
        for (r in records) {
            val obj = JSONObject()
            obj.put("id", r.id)
            obj.put("recordedAtMs", r.recordedAtMs)
            obj.put("localDate", r.localDate)
            obj.put("waistCm", r.waistCm.toDouble())
            r.neckCm?.takeIf { it.isFinite() }?.let { obj.put("neckCm", it.toDouble()) }
            r.hipCm?.takeIf { it.isFinite() }?.let { obj.put("hipCm", it.toDouble()) }
            r.resolvedK?.takeIf { it.isFinite() }?.let { obj.put("resolvedK", it.toDouble()) }
            r.profileSignature?.let { obj.put("profileSignature", it) }
            obj.put("updatedAtMs", r.updatedAtMs)
            arr.put(obj)
        }
        return arr.toString()
    }

    internal fun parseRecordsJson(raw: String?): List<CircumferenceRecord> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            val list = mutableListOf<CircumferenceRecord>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val waist = obj.optDouble("waistCm", Double.NaN).toFloat()
                if (!waist.isFinite() || waist !in WAIST_MIN_CM..WAIST_MAX_CM) continue
                val id = obj.optString("id", "").ifBlank { UUID.randomUUID().toString() }
                val recordedAtMs = obj.optLong("recordedAtMs", 0L)
                val localDate = obj.optString("localDate", "").let { rawDate ->
                    if (rawDate.isNotBlank() || recordedAtMs <= 0L) rawDate
                    else runCatching {
                        Instant.ofEpochMilli(recordedAtMs).atZone(ZoneId.systemDefault()).toLocalDate().toString()
                    }.getOrDefault("")
                }
                val neck = if (obj.has("neckCm") && !obj.isNull("neckCm")) {
                    obj.optDouble("neckCm", Double.NaN).toFloat().takeIf { it.isFinite() }
                } else null
                val hip = if (obj.has("hipCm") && !obj.isNull("hipCm")) {
                    obj.optDouble("hipCm", Double.NaN).toFloat().takeIf { it.isFinite() }
                } else null
                val k = if (obj.has("resolvedK") && !obj.isNull("resolvedK")) {
                    obj.optDouble("resolvedK", Double.NaN).toFloat().takeIf { it.isFinite() }
                } else null
                val sig = if (obj.has("profileSignature") && !obj.isNull("profileSignature")) {
                    obj.optString("profileSignature", "").ifBlank { null }
                } else null
                val updatedAtMs = obj.optLong("updatedAtMs", recordedAtMs)
                list.add(
                    CircumferenceRecord(
                        id = id,
                        recordedAtMs = recordedAtMs,
                        localDate = localDate,
                        waistCm = waist,
                        neckCm = neck,
                        hipCm = hip,
                        resolvedK = k,
                        profileSignature = sig,
                        updatedAtMs = updatedAtMs,
                    )
                )
            }
            list.sortedWith(compareBy<CircumferenceRecord> { it.recordedAtMs }.thenBy { it.updatedAtMs })
        }.getOrDefault(emptyList())
    }

    @JvmStatic
    fun currentUserMetrics(): UserMetrics {
        val user = ActivityUser()
        val age = runCatching {
            val dob = user.dateOfBirth
            if (dob != null) Period.between(dob, LocalDate.now()).years.coerceIn(12, 100)
            else DEFAULT_AGE_YEARS
        }.getOrDefault(DEFAULT_AGE_YEARS)
        return UserMetrics(
            gender = user.gender,
            heightCm = user.heightCm,
            ageYears = age,
        )
    }

    /**
     * Loads the active runtime calibration if enabled and profile height is usable; returns null
     * when uncalibrated or in headless JVM tests without an initialized Android Context.
     */
    @JvmStatic
    @JvmOverloads
    fun loadRuntimeSafe(daoSession: nodomain.freeyourgadget.gadgetbridge.entities.DaoSession? = null): RuntimeCalibration? {
        return runCatching {
            val ctx = GBApplication.getContext()
            val stored = load(ctx)
            if (!stored.enabled || !stored.hasValidWaist) return null
            val user = currentUserMetrics()
            if (user.heightCm !in 100..240) return null
            RuntimeCalibration(
                stored = stored,
                user = user,
                onAnchorResolved = { k -> runCatching { persistResolvedAnchorK(ctx, k) } },
                onRecordAnchorResolved = { recordId, k, sig ->
                    runCatching { persistResolvedRecordAnchorK(ctx, recordId, k, sig) }
                },
                loadWeighInsAround = { centerMs ->
                    loadTimestampedImpedanceWeighInsAround(centerMs, daoSession = daoSession)
                },
            )
        }.getOrNull()
    }

    /**
     * Explicit protocol capability whitelist for normalized 50 kHz single-frequency ohm impedance.
     * Scales with unverified impedance scaling, multi-frequency 8-electrode tables, or firmware-only
     * body-fat outputs default to false so they stay on their native paths untouched.
     */
    @JvmStatic
    fun supportsStandardImpedanceCalibration(deviceType: DeviceType?): Boolean = when (deviceType) {
        DeviceType.MICOMPOSITIONSCALE,
        DeviceType.XIAOMI_SCALE_S400,
        DeviceType.OKOK_SCALE,
        DeviceType.YUNMAI_SCALE,
        DeviceType.PICOOC_SCALE,
        DeviceType.ONEBYONE_SCALE -> true
        else -> false
    }

    /**
     * Collects timestamped valid impedance weigh-ins around [centerMs] (±[windowDays]) across
     * paired scales that explicitly opt into standard 50 kHz ohm impedance calibration.
     * Must be called off the main thread.
     */
    @JvmStatic
    @JvmOverloads
    fun loadTimestampedImpedanceWeighInsAround(
        centerMs: Long,
        windowDays: Long = 90L,
        daoSession: nodomain.freeyourgadget.gadgetbridge.entities.DaoSession? = null,
    ): List<TimestampedWeighIn> {
        return runCatching {
            val effectiveCenter = if (centerMs <= 0L) System.currentTimeMillis() else centerMs
            val windowMs = windowDays * DAY_MS
            val fromMs = (effectiveCenter - windowMs).coerceAtLeast(0L)
            val toMs = (effectiveCenter + windowMs).coerceAtMost(System.currentTimeMillis() + DAY_MS)
            val scales = GBApplication.app().deviceManager.devices.filter { dev ->
                runCatching {
                    dev.deviceCoordinator.getDeviceKind(dev) == DeviceCoordinator.DeviceKind.SCALE &&
                        dev.deviceCoordinator.supportsWeightMeasurement(dev) &&
                        dev.deviceCoordinator.supportsStandardImpedanceCalibration(dev)
                }.getOrDefault(false)
            }
            if (scales.isEmpty()) return@runCatching emptyList()
            fun collectFromSession(session: nodomain.freeyourgadget.gadgetbridge.entities.DaoSession): List<TimestampedWeighIn> {
                val points = mutableListOf<TimestampedWeighIn>()
                for (dev in scales) {
                    val provider = dev.deviceCoordinator.getWeightSampleProvider(dev, session) ?: continue
                    for (s in provider.getAllSamples(fromMs, toMs)) {
                        val imp = s.impedanceOhm ?: continue
                        if (s.weightKg.isFinite() && s.weightKg in 30f..250f && imp.toDouble() in IMPEDANCE_MIN_OHM..IMPEDANCE_MAX_OHM) {
                            points.add(TimestampedWeighIn(s.timestamp, s.weightKg, imp))
                        }
                    }
                }
                return points.sortedBy { it.timestampMs }
            }
            if (daoSession != null) {
                collectFromSession(daoSession)
            } else {
                GBApplication.acquireDbReadOnly().use { db -> collectFromSession(db.daoSession) }
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Collects recent valid impedance weigh-ins across paired scales that explicitly opt into
     * standard 50 kHz ohm impedance calibration. Must be called off the main thread.
     */
    @JvmStatic
    fun loadRecentImpedanceWeighIns(lookbackDays: Long = 90L): List<WeighInPoint> =
        loadTimestampedImpedanceWeighInsAround(System.currentTimeMillis(), lookbackDays)
            .takeLast(MAX_ANCHOR_SAMPLES)
            .map { it.toPoint() }
}
