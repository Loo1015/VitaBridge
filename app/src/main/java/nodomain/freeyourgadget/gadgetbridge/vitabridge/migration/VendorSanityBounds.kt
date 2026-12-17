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

/**
 * Unified physiological and timestamp sanity bounds shared across all vendor export parsers.
 */
object VendorSanityBounds {
    val WEIGHT_KG: ClosedFloatingPointRange<Float> = 20.0f..300.0f
    val BODY_FAT_PCT: ClosedFloatingPointRange<Float> = 3.0f..70.0f
    val WATER_PCT: ClosedFloatingPointRange<Float> = 20.0f..85.0f
    val BONE_MASS_KG: ClosedFloatingPointRange<Float> = 0.5f..10.0f
    val VISCERAL_FAT: ClosedFloatingPointRange<Float> = 1.0f..60.0f
    val BMR_KCAL: IntRange = 400..5000
    val BMI: ClosedFloatingPointRange<Float> = 10.0f..80.0f
    val HR_BPM: IntRange = 20..250
    val RHR_BPM: IntRange = 20..200
    val SPO2_PCT: IntRange = 50..100
    val STRESS_SCORE: IntRange = 1..100

    /** 2000-01-01T00:00:00Z in epoch seconds. */
    const val MIN_EPOCH_SEC: Long = 946_684_800L
    /** 2100-01-01T00:00:00Z in epoch seconds. */
    const val MAX_EPOCH_SEC: Long = 4_102_444_800L
    const val MIN_EPOCH_MS: Long = MIN_EPOCH_SEC * 1_000L
    const val MAX_EPOCH_MS: Long = MAX_EPOCH_SEC * 1_000L

    const val MAX_DAILY_STEPS: Int = 300_000
    const val MAX_DAILY_DISTANCE_M: Int = 500_000
    const val MAX_DAILY_ACTIVE_KCAL: Int = 20_000
    const val MAX_DAILY_ACTIVE_MINUTES: Int = 1_440
    const val MAX_SLEEP_MINUTES: Int = 24 * 60
    const val MAX_SLEEP_STAGES_PER_SESSION: Int = 300
    val SLEEP_SCORE: IntRange = 1..100
    /** Mi Fitness quarter-hour timezone offsets: UTC-12:00 (-48) to UTC+14:00 (+56). */
    val QUARTER_HOUR_TZ_RANGE: IntRange = -48..56

    const val MIN_WORKOUT_DURATION_SEC: Int = 10
    const val MAX_WORKOUT_DURATION_SEC: Int = 48 * 3600
    const val MAX_WORKOUT_DISTANCE_M: Double = 500_000.0
    const val MAX_WORKOUT_KCAL: Int = 15_000
    const val MAX_WORKOUT_ELEVATION_M: Double = 20_000.0
    val WORKOUT_HR_BPM: IntRange = 30..240
    val WORKOUT_CADENCE_SPM: IntRange = 30..260
    val WORKOUT_SPEED_MPS: ClosedFloatingPointRange<Double> = 0.05..45.0

    fun isValidWeightKg(value: Float): Boolean = value.isFinite() && value in WEIGHT_KG

    fun validWeightKgOrNull(value: Float?): Float? =
        value?.takeIf { it.isFinite() && it in WEIGHT_KG }

    fun validBodyFatPctOrNull(value: Float?): Float? =
        value?.takeIf { it.isFinite() && it in BODY_FAT_PCT }

    fun validWaterPctOrNull(value: Float?): Float? =
        value?.takeIf { it.isFinite() && it in WATER_PCT }

    fun validBoneMassKgOrNull(value: Float?): Float? =
        value?.takeIf { it.isFinite() && it in BONE_MASS_KG }

    fun validVisceralFatOrNull(value: Float?): Float? =
        value?.takeIf { it.isFinite() && it in VISCERAL_FAT }

    fun validBmrKcalOrNull(value: Int?): Int? =
        value?.takeIf { it in BMR_KCAL }

    fun validBmiOrNull(value: Float?): Float? =
        value?.takeIf { it.isFinite() && it in BMI }

    fun validMuscleMassKgOrNull(muscleKg: Float?, weightKg: Float): Float? {
        if (muscleKg == null || !muscleKg.isFinite() || !isValidWeightKg(weightKg)) return null
        return muscleKg.takeIf { it >= 5.0f && it <= weightKg * 0.90f }
    }

    /**
     * Resolves muscle mass (kg) from Zepp Life BODY CSV columns.
     *
     * `muscleMass` is always treated as kilograms.
     * `muscleRate` varies across Zepp Life exports (some versions store percentage, others store kg):
     * - If `muscleRate > weightKg * 0.85f` or (`fatRate != null && muscleRate > weightKg * (1f - fatRate / 100f)`),
     *   it is physiologically impossible as kilograms and is treated as a percentage (`weightKg * muscleRate / 100f`).
     * - Otherwise, if it falls within `10f..(weightKg * 0.85f)`, it is treated as kilograms.
     */
    fun resolveZeppMuscleMassKg(
        weightKg: Float,
        fatRatePct: Float?,
        muscleMassCol: Float?,
        muscleRateCol: Float?
    ): Float? {
        if (!isValidWeightKg(weightKg)) return null
        val maxPlausibleKg = if (fatRatePct != null && fatRatePct.isFinite() && fatRatePct in BODY_FAT_PCT) {
            minOf(weightKg * 0.85f, weightKg * (1.0f - fatRatePct / 100.0f))
        } else {
            weightKg * 0.85f
        }
        if (muscleMassCol != null && muscleMassCol.isFinite() && muscleMassCol in 5.0f..maxPlausibleKg) {
            return muscleMassCol
        }
        if (muscleRateCol == null || !muscleRateCol.isFinite() || muscleRateCol <= 0.0f) {
            return null
        }
        val validFat = fatRatePct?.takeIf { it.isFinite() && it in BODY_FAT_PCT }
        val isPercentage = muscleRateCol > weightKg * 0.85f ||
            (validFat != null && muscleRateCol > weightKg * (1.0f - validFat / 100.0f))
        return if (isPercentage) {
            if (muscleRateCol in 10.0f..90.0f) {
                val convertedKg = weightKg * muscleRateCol / 100.0f
                convertedKg.takeIf { it in 5.0f..(weightKg * 0.90f) }
            } else {
                null
            }
        } else if (muscleRateCol in 10.0f..(weightKg * 0.85f)) {
            muscleRateCol
        } else {
            null
        }
    }

    fun validVitalValueOrNull(metric: ImportedVitalMetric, value: Int?): Int? {
        if (value == null) return null
        return when (metric) {
            ImportedVitalMetric.HEART_RATE -> value.takeIf { it in HR_BPM }
            ImportedVitalMetric.RESTING_HR -> value.takeIf { it in RHR_BPM }
            ImportedVitalMetric.SPO2 -> value.takeIf { it in SPO2_PCT }
            ImportedVitalMetric.STRESS -> value.takeIf { it in STRESS_SCORE }
        }
    }

    fun isValidEpochSec(sec: Long): Boolean = sec in MIN_EPOCH_SEC..MAX_EPOCH_SEC

    fun isValidEpochMs(ms: Long): Boolean = ms in MIN_EPOCH_MS..MAX_EPOCH_MS

    fun normalizeEpochToMs(raw: Long?): Long? {
        if (raw == null) return null
        return when {
            raw in MIN_EPOCH_SEC..MAX_EPOCH_SEC -> raw * 1_000L
            raw in MIN_EPOCH_MS..MAX_EPOCH_MS -> raw
            raw / 1_000_000L in MIN_EPOCH_MS..MAX_EPOCH_MS -> raw / 1_000_000L
            else -> null
        }
    }

    fun validWorkoutDistanceMetersOrNull(value: Double?): Double? =
        value?.takeIf { it.isFinite() && it > 0.0 && it <= MAX_WORKOUT_DISTANCE_M }

    fun validWorkoutKcalOrNull(value: Int?): Int? =
        value?.takeIf { it in 1..MAX_WORKOUT_KCAL }

    fun validWorkoutHrOrNull(value: Int?): Int? =
        value?.takeIf { it in WORKOUT_HR_BPM }

    fun validWorkoutSpeedMpsOrNull(value: Double?): Double? =
        value?.takeIf { it.isFinite() && it in WORKOUT_SPEED_MPS }

    fun validWorkoutElevationMetersOrNull(value: Double?): Double? =
        value?.takeIf { it.isFinite() && it > 0.0 && it <= MAX_WORKOUT_ELEVATION_M }

    fun validWorkoutCadenceSpmOrNull(value: Int?): Int? =
        value?.takeIf { it in WORKOUT_CADENCE_SPM }
}
