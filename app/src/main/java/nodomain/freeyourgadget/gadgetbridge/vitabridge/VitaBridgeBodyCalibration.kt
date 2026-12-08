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
import java.time.LocalDate
import java.time.Period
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

    private const val KEY_K = "vitabridge_body_cal_k"
    private const val KEY_WAIST_CM = "vitabridge_body_cal_waist_cm"
    const val KEY_NECK_CM = "vitabridge_body_cal_neck_cm"
    const val KEY_HIP_CM = "vitabridge_body_cal_hip_cm"
    private const val KEY_ENABLED = "vitabridge_body_cal_enabled"

    data class StoredCalibration(
        val enabled: Boolean = false,
        val calibrationK: Float? = null,
        val waistCm: Float? = null,
        val neckCm: Float? = null,
        val hipCm: Float? = null,
    ) {
        val hasValidWaist: Boolean
            get() = waistCm != null && waistCm.isFinite() && waistCm in WAIST_MIN_CM..WAIST_MAX_CM

        val hasAnchorK: Boolean
            get() = calibrationK != null && calibrationK.isFinite() && calibrationK.toDouble() in K_MIN..K_MAX
    }

    data class UserMetrics(
        val gender: Int,
        val heightCm: Int,
        val ageYears: Int,
    )

    data class WeighInPoint(
        val weightKg: Float,
        val impedanceOhm: Int,
    )

    data class RuntimeCalibration(
        val stored: StoredCalibration,
        val user: UserMetrics,
        val onAnchorResolved: ((Double) -> Unit)? = null,
    )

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

    // -------------------------------------------------------------------------
    // Preferences & runtime helpers
    // -------------------------------------------------------------------------

    @JvmStatic
    fun load(context: Context): StoredCalibration =
        load(PreferenceManager.getDefaultSharedPreferences(context.applicationContext))

    @JvmStatic
    fun load(prefs: SharedPreferences): StoredCalibration {
        val enabled = prefs.getBoolean(KEY_ENABLED, false)
        if (!enabled) return StoredCalibration(enabled = false)
        val waist = prefs.getFloat(KEY_WAIST_CM, Float.NaN).takeIf { it.isFinite() }
        val neck = prefs.getFloat(KEY_NECK_CM, Float.NaN).takeIf { it.isFinite() }
        val hip = prefs.getFloat(KEY_HIP_CM, Float.NaN).takeIf { it.isFinite() }
        val k = prefs.getFloat(KEY_K, Float.NaN).takeIf { it.isFinite() }
        return StoredCalibration(
            enabled = true,
            calibrationK = k,
            waistCm = waist,
            neckCm = neck,
            hipCm = hip,
        )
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
        val anchorBf = estimateAnchorBodyFatPercent(
            waistCm = waistCm.toDouble(),
            neckCm = neckCm?.toDouble(),
            hipCm = hipCm?.toDouble(),
            heightCm = user.heightCm.toDouble(),
            gender = user.gender,
        )
        val k = anchorBf?.let { computeCalibrationK(it, recentPoints, user) }?.toFloat()
        prefs.edit {
            putBoolean(KEY_ENABLED, true)
            putFloat(KEY_WAIST_CM, waistCm)
            if (neckCm != null && neckCm.isFinite()) putFloat(KEY_NECK_CM, neckCm) else remove(KEY_NECK_CM)
            if (hipCm != null && hipCm.isFinite()) putFloat(KEY_HIP_CM, hipCm) else remove(KEY_HIP_CM)
            if (k != null && k.isFinite()) putFloat(KEY_K, k) else remove(KEY_K)
        }
        return load(prefs)
    }

    @JvmStatic
    fun persistResolvedAnchorK(context: Context, k: Double) {
        if (!k.isFinite() || k !in K_MIN..K_MAX) return
        val prefs = PreferenceManager.getDefaultSharedPreferences(context.applicationContext)
        if (!prefs.getBoolean(KEY_ENABLED, false)) return
        prefs.edit { putFloat(KEY_K, k.toFloat()) }
    }

    @JvmStatic
    fun reset(context: Context) {
        reset(PreferenceManager.getDefaultSharedPreferences(context.applicationContext))
    }

    @JvmStatic
    fun reset(prefs: SharedPreferences) {
        prefs.edit {
            remove(KEY_ENABLED)
            remove(KEY_K)
            remove(KEY_WAIST_CM)
            remove(KEY_NECK_CM)
            remove(KEY_HIP_CM)
        }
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
    fun loadRuntimeSafe(): RuntimeCalibration? {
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
     * Collects recent valid impedance weigh-ins across paired scales that explicitly opt into
     * standard 50 kHz ohm impedance calibration. Must be called off the main thread.
     */
    @JvmStatic
    fun loadRecentImpedanceWeighIns(lookbackDays: Long = 90L): List<WeighInPoint> {
        return runCatching {
            val nowMs = System.currentTimeMillis()
            val fromMs = (nowMs - lookbackDays * 24L * 60L * 60L * 1000L).coerceAtLeast(0L)
            val points = mutableListOf<Pair<Long, WeighInPoint>>()
            val scales = GBApplication.app().deviceManager.devices.filter { dev ->
                runCatching {
                    dev.deviceCoordinator.getDeviceKind(dev) == DeviceCoordinator.DeviceKind.SCALE &&
                        dev.deviceCoordinator.supportsWeightMeasurement(dev) &&
                        dev.deviceCoordinator.supportsStandardImpedanceCalibration(dev)
                }.getOrDefault(false)
            }
            if (scales.isEmpty()) return@runCatching emptyList()
            GBApplication.acquireDbReadOnly().use { db ->
                for (dev in scales) {
                    val provider = dev.deviceCoordinator.getWeightSampleProvider(dev, db.daoSession) ?: continue
                    for (s in provider.getAllSamples(fromMs, nowMs)) {
                        val imp = s.impedanceOhm ?: continue
                        if (s.weightKg.isFinite() && s.weightKg in 30f..250f && imp.toDouble() in IMPEDANCE_MIN_OHM..IMPEDANCE_MAX_OHM) {
                            points.add(s.timestamp to WeighInPoint(s.weightKg, imp))
                        }
                    }
                }
            }
            points.sortedBy { it.first }.map { it.second }.takeLast(MAX_ANCHOR_SAMPLES)
        }.getOrDefault(emptyList())
    }
}
