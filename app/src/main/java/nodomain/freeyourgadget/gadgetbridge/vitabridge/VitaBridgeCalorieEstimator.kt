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
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.TimeSampleProvider
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.model.WeightSample
import nodomain.freeyourgadget.gadgetbridge.util.BodyCompositionEstimates
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ImportedWeightRecord
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.VitaBridgeImportedHistoryDb
import java.time.LocalDate
import java.time.Period
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

enum class BmrMethod {
    KATCH_MCARDLE,
    MIFFLIN_ST_JEOR
}

data class CalorieUserProfile(
    val weightKg: Double,
    val heightCm: Double,
    val ageYears: Int,
    val isMale: Boolean,
    val bodyFatPercent: Double? = null,
    val restingHrBpm: Int = 60,
    val vo2Max: Double? = null
)

data class BmrResult(
    val kcalPerDay: Double,
    val method: BmrMethod
)

data class DailyEnergyEstimate(
    val totalKcal: Int,
    val restingKcal: Int,
    val neatKcal: Int,
    val workoutKcal: Int,
    val totalActiveKcal: Int,
    val bmrPerDayKcal: Int,
    val bmrMethod: BmrMethod,
    val hourlyActive: FloatArray
)

/**
 * Branched daily energy expenditure estimator combining:
 * 1) Resting BMR: Katch-McArdle (when body fat % is available from scale) or Mifflin-St Jeor fallback.
 * 2) Non-exercise activity (NEAT): band accelerometer/step active calories outside workout windows.
 * 3) Exercise activity (EAT):
 *    - Steady-state aerobic (running/cycling/swimming/walking): Keytel (2005) HR-energy equation (net of BMR),
 *      falling back to Compendium METs if HR is absent.
 *    - Resistance / strength training (e.g. OpenGym): conservative 3.5-5.5 METs modulated by %HRR,
 *      avoiding the 20-50% HR overestimation typical of steady-state formulas during weightlifting.
 *    - Workout time windows replace overlapping band hourly active calories to prevent double-counting.
 */
object VitaBridgeCalorieEstimator {

    private const val MINUTES_PER_DAY = 1440.0
    private const val KJ_PER_KCAL = 4.184

    fun estimateBmr(profile: CalorieUserProfile): BmrResult {
        val w = profile.weightKg.coerceIn(30.0, 250.0)
        val bf = profile.bodyFatPercent
        if (bf != null && bf in 4.0..60.0) {
            val lbm = w * (1.0 - bf / 100.0)
            return BmrResult(
                kcalPerDay = (370.0 + 21.6 * lbm).coerceAtLeast(800.0),
                method = BmrMethod.KATCH_MCARDLE
            )
        }
        val h = profile.heightCm.coerceIn(100.0, 240.0)
        val a = profile.ageYears.coerceIn(12, 100)
        val base = 10.0 * w + 6.25 * h - 5.0 * a + if (profile.isMale) 5.0 else -161.0
        return BmrResult(
            kcalPerDay = base.coerceAtLeast(800.0),
            method = BmrMethod.MIFFLIN_ST_JEOR
        )
    }

    /**
     * Tanaka (2001) age-predicted max heart rate: 208 - 0.7 * age.
     */
    fun estimateMaxHr(ageYears: Int): Double =
        (208.0 - 0.7 * ageYears.coerceIn(12, 100)).coerceIn(130.0, 210.0)

    /**
     * Estimates NET active calories (excluding resting BMR during the session) for a single workout.
     */
    fun estimateWorkoutNetKcal(
        category: WorkoutCategory,
        durationMinutes: Int,
        avgHrBpm: Int?,
        profile: CalorieUserProfile
    ): Int {
        val mins = durationMinutes.coerceAtLeast(1)
        val hours = mins / 60.0
        val w = profile.weightKg.coerceIn(30.0, 250.0)
        val bmrPerMin = estimateBmr(profile).kcalPerDay / MINUTES_PER_DAY
        val rhr = profile.restingHrBpm.coerceIn(38, 100)
        val maxHr = estimateMaxHr(profile.ageYears)

        val validHr = avgHrBpm?.takeIf { it in 55..220 }

        val netKcal = when (category) {
            WorkoutCategory.STRENGTH -> {
                // Resistance training: conservative 3.5..5.5 gross METs anchored by %HRR
                val grossMet = if (validHr != null) {
                    val hrr = ((validHr - rhr) / (maxHr - rhr).coerceAtLeast(40.0)).coerceIn(0.0, 1.0)
                    3.5 + 2.0 * hrr
                } else {
                    4.0
                }
                (grossMet - 1.0).coerceAtLeast(1.5) * w * hours
            }

            WorkoutCategory.RUNNING,
            WorkoutCategory.CYCLING,
            WorkoutCategory.SWIMMING,
            WorkoutCategory.WALKING -> {
                if (validHr != null && validHr >= rhr + 12) {
                    val grossPerMin = keytelGrossKcalPerMin(validHr.toDouble(), profile)
                    max(1.0, grossPerMin - bmrPerMin) * mins
                } else {
                    val met = defaultGrossMet(category)
                    (met - 1.0).coerceAtLeast(1.5) * w * hours
                }
            }

            WorkoutCategory.OTHER -> {
                val metNet = (defaultGrossMet(category) - 1.0) * w * hours
                if (validHr != null && validHr >= rhr + 15) {
                    val keytelNet = max(1.0, keytelGrossKcalPerMin(validHr.toDouble(), profile) - bmrPerMin) * mins
                    0.5 * metNet + 0.5 * keytelNet
                } else {
                    metNet
                }
            }
        }

        return netKcal.roundToInt().coerceAtLeast(1)
    }

    /**
     * Keytel et al. (2005) Journal of Sports Sciences submaximal HR energy expenditure equation.
     * Returns gross kcal/min.
     */
    fun keytelGrossKcalPerMin(hrBpm: Double, profile: CalorieUserProfile): Double {
        val w = profile.weightKg.coerceIn(30.0, 250.0)
        val a = profile.ageYears.coerceIn(12, 100).toDouble()
        val vo2 = profile.vo2Max?.takeIf { it in 18.0..90.0 }
        val kjPerMin = if (vo2 != null) {
            if (profile.isMale) {
                -95.7735 + 0.634 * hrBpm + 0.404 * vo2 + 0.394 * w + 0.271 * a
            } else {
                -59.3954 + 0.450 * hrBpm + 0.380 * vo2 + 0.103 * w + 0.274 * a
            }
        } else {
            if (profile.isMale) {
                -55.0969 + 0.6309 * hrBpm + 0.1988 * w + 0.2017 * a
            } else {
                -20.4022 + 0.4472 * hrBpm - 0.1263 * w + 0.074 * a
            }
        }
        return (kjPerMin / KJ_PER_KCAL).coerceAtLeast(1.0)
    }

    private fun defaultGrossMet(category: WorkoutCategory): Double = when (category) {
        WorkoutCategory.RUNNING -> 8.3
        WorkoutCategory.CYCLING -> 7.5
        WorkoutCategory.SWIMMING -> 7.0
        WorkoutCategory.WALKING -> 3.5
        WorkoutCategory.STRENGTH -> 4.0
        WorkoutCategory.OTHER -> 4.5
    }

    /**
     * Fuses BMR + non-exercise band hourly active calories + day workouts without double-counting.
     */
    fun estimateDailyEnergy(
        date: LocalDate,
        profile: CalorieUserProfile,
        elapsedMinutesOfDay: Int,
        hourlyBandActiveKcal: FloatArray,
        dayWorkouts: List<UnifiedWorkout>,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): DailyEnergyEstimate {
        val bmr = estimateBmr(profile)
        val elapsedMins = elapsedMinutesOfDay.coerceIn(0, 1440)
        val restingKcal = (bmr.kcalPerDay * (elapsedMins / MINUTES_PER_DAY)).roundToInt()

        val dayStartMs = date.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val hourMs = 3_600_000L

        val mergedHourly = FloatArray(24)
        var neatSum = 0.0
        var workoutSum = 0.0

        // Precompute each workout's net active calories
        val workoutNetKcal = dayWorkouts.map { w ->
            val est = estimateWorkoutNetKcal(w.category, w.durationMinutes, w.avgHeartRate, profile)
            val chosen = when {
                // For strength training, prefer our conservative branched estimator to avoid watch HR inflation
                w.category == WorkoutCategory.STRENGTH -> est
                // For aerobic sessions with authoritative source calories, keep if reasonable, else use Keytel
                w.activeCaloriesKcal != null && w.activeCaloriesKcal > 0 -> w.activeCaloriesKcal
                else -> est
            }
            w to chosen.toDouble()
        }

        for (h in 0 until 24) {
            val hStart = dayStartMs + h * hourMs
            val hEnd = hStart + hourMs

            // Calculate fraction of this hour occupied by workouts (capped at 1.0)
            var coveredMs = 0L
            var hourWorkoutKcal = 0.0
            for ((w, netKcal) in workoutNetKcal) {
                val interStart = max(hStart, w.startTimeMs)
                val interEnd = min(hEnd, w.endTimeMs)
                if (interEnd > interStart) {
                    val interMs = interEnd - interStart
                    coveredMs += interMs
                    val totalDurMs = (w.endTimeMs - w.startTimeMs).coerceAtLeast(1L)
                    hourWorkoutKcal += netKcal * (interMs.toDouble() / totalDurMs.toDouble())
                }
            }
            val overlapFrac = (coveredMs.toDouble() / hourMs.toDouble()).coerceIn(0.0, 1.0)
            val bandHour = hourlyBandActiveKcal.getOrNull(h)?.coerceAtLeast(0f)?.toDouble() ?: 0.0
            val hourNeat = bandHour * (1.0 - overlapFrac)

            neatSum += hourNeat
            workoutSum += hourWorkoutKcal
            mergedHourly[h] = (hourNeat + hourWorkoutKcal).toFloat()
        }

        val neatInt = neatSum.roundToInt()
        val workoutInt = workoutSum.roundToInt()
        val activeInt = neatInt + workoutInt

        return DailyEnergyEstimate(
            totalKcal = restingKcal + activeInt,
            restingKcal = restingKcal,
            neatKcal = neatInt,
            workoutKcal = workoutInt,
            totalActiveKcal = activeInt,
            bmrPerDayKcal = bmr.kcalPerDay.roundToInt(),
            bmrMethod = bmr.method,
            hourlyActive = mergedHourly
        )
    }

    /**
     * Loads the user's real physiological profile from ActivityUser + latest scale weigh-in/body fat.
     */
    fun loadUserProfile(context: Context): CalorieUserProfile {
        val user = ActivityUser()
        var weightKg = user.weightKg.takeIf { it in 30..250 }?.toDouble() ?: 70.0
        var bodyFatPct: Double? = null
        var hasHardwareWeight = false

        runCatching {
            val store = VitaBridgeHealthStore(context)
            store.getLatestScaleWeighIn()?.weightKg?.takeIf { it in 30f..250f }?.let {
                weightKg = it.toDouble()
                hasHardwareWeight = true
            }
            GBApplication.acquireDbReadOnly().use { db ->
                val scale = GBApplication.app().deviceManager.devices.firstOrNull { dev ->
                    runCatching { dev.deviceCoordinator.getDeviceKind(dev) }.getOrNull() ==
                        DeviceCoordinator.DeviceKind.SCALE
                }
                if (scale != null) {
                    val provider = scale.deviceCoordinator.getWeightSampleProvider(scale, db.daoSession)
                    val latest = provider?.latestSample
                    if (latest != null && latest.weightKg in 30f..250f) {
                        weightKg = latest.weightKg.toDouble()
                        bodyFatPct = effectiveBodyFat(db.daoSession, provider, latest)
                        hasHardwareWeight = true
                    }
                }
            }
        }

        if (!hasHardwareWeight) {
            findImportedWeightFallback(context, System.currentTimeMillis())?.let { imported ->
                weightKg = imported.weightKg.toDouble()
                bodyFatPct = imported.bodyFatPct?.takeIf { it in 4f..60f }?.toDouble()
            }
        }

        return profile(user, weightKg, bodyFatPct)
    }

    /** Loads the most recent supported weigh-in through the end of [date], or the first ever. */
    fun loadUserProfileForDate(
        context: Context,
        date: LocalDate,
        zone: ZoneId = ZoneId.systemDefault(),
    ): CalorieUserProfile {
        val user = ActivityUser()
        val cutoff = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1
        val hardwareProfile = runCatching {
            val devices = GBApplication.app().deviceManager.devices
            if (devices.isEmpty()) return@runCatching null
            GBApplication.acquireDbReadOnly().use { db ->
                val providers = devices.mapNotNull { device ->
                    device.deviceCoordinator.getWeightSampleProvider(device, db.daoSession)
                }
                selectWeighIn(providers, cutoff)?.let { (provider, sample) ->
                    profile(user, sample.weightKg.toDouble(), effectiveBodyFat(db.daoSession, provider, sample))
                }
            }
        }.getOrNull()
        if (hardwareProfile != null) {
            return hardwareProfile
        }

        findImportedWeightFallback(context, cutoff)?.let { imported ->
            return profile(
                user,
                imported.weightKg.toDouble(),
                imported.bodyFatPct?.takeIf { it in 4f..60f }?.toDouble(),
            )
        }

        val weight = VitaBridgeHealthStore(context).getLatestScaleWeighIn()?.weightKg
            ?.takeIf { it in 30f..250f }?.toDouble()
            ?: user.weightKg.takeIf { it in 30..250 }?.toDouble() ?: 70.0
        return profile(user, weight, null)
    }

    private fun findImportedWeightFallback(context: Context, cutoffMs: Long): ImportedWeightRecord? {
        val historyDb = VitaBridgeImportedHistoryDb.getInstance(context)
        if (!runCatching { historyDb.hasAnyData() }.getOrDefault(false)) return null
        val isValid: (ImportedWeightRecord) -> Boolean = { rec ->
            rec.weightKg in 30f..250f && !VitaBridgeBodyFatFallback.isDeleted(context, rec.timestampMs, rec.weightKg)
        }
        return runCatching {
            historyDb.queryLatestWeightBefore(cutoffMs, isValid)
                ?: historyDb.queryEarliestWeight(isValid)
        }.getOrNull()
    }

    internal fun selectWeighIn(
        providers: List<TimeSampleProvider<out WeightSample>>,
        cutoff: Long,
    ): Pair<TimeSampleProvider<out WeightSample>, WeightSample>? =
        providers.mapNotNull { provider ->
            provider.getLatestSample(cutoff)?.takeIf { it.weightKg in 30f..250f }?.let { provider to it }
        }.maxByOrNull { (_, sample) -> sample.timestamp }
            ?: providers.mapNotNull { provider ->
                provider.firstSample?.takeIf { it.weightKg in 30f..250f }?.let { provider to it }
            }.minByOrNull { (_, sample) -> sample.timestamp }

    private fun effectiveBodyFat(
        daoSession: DaoSession,
        provider: TimeSampleProvider<out WeightSample>,
        sample: WeightSample,
    ): Double? {
        val lookback = (sample.timestamp - VitaBridgeBodyFatStabilizer.LOOKBACK_WINDOW_MS).coerceAtLeast(0L)
        val samples = provider.getAllSamples(lookback, sample.timestamp)
        val stabilized = VitaBridgeBodyFatStabilizer.stabilizeSamples(daoSession, samples)
        val fat = stabilized.lastOrNull { it.effectiveComposition != null }?.effectiveComposition?.bodyFatPercent
            ?: BodyCompositionEstimates.composition(daoSession, sample)?.bodyFatPercent
        return fat?.takeIf { it in 4f..60f }?.toDouble()
    }

    private fun profile(user: ActivityUser, weightKg: Double, bodyFatPct: Double?): CalorieUserProfile {
        val age = runCatching {
            val dob = user.dateOfBirth
            if (dob != null) Period.between(dob, LocalDate.now()).years.coerceIn(12, 100) else 28
        }.getOrDefault(28)

        return CalorieUserProfile(
            weightKg = weightKg,
            heightCm = user.heightCm.toDouble(),
            ageYears = age,
            isMale = user.gender != ActivityUser.GENDER_FEMALE,
            bodyFatPercent = bodyFatPct,
            restingHrBpm = 60
        )
    }
}
