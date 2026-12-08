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

import io.mockk.every
import io.mockk.mockk
import nodomain.freeyourgadget.gadgetbridge.devices.TimeSampleProvider
import nodomain.freeyourgadget.gadgetbridge.model.WeightSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class VitaBridgeCalorieEstimatorTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    @Test
    fun `historical BMR uses the latest weigh-in by local date across providers`() {
        val firstDate = LocalDate.of(2026, 11, 27)
        val secondDate = firstDate.plusDays(3)
        fun sample(date: LocalDate, weight: Float): WeightSample = mockk {
            every { timestamp } returns date.atTime(23, 30).atZone(zone).toInstant().toEpochMilli()
            every { weightKg } returns weight
        }
        fun provider(sample: WeightSample): TimeSampleProvider<WeightSample> = mockk {
            every { firstSample } returns sample
            every { getLatestSample(any()) } answers { sample.takeIf { it.timestamp <= firstArg<Long>() } }
        }
        val first = sample(firstDate, 80f)
        val second = sample(secondDate, 75f)
        val providers = listOf(provider(second), provider(first))
        val profile = CalorieUserProfile(80.0, 175.0, 30, true)
        fun resting(date: LocalDate, calibratedFat: Float): Int {
            val cutoff = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1
            val weight = VitaBridgeCalorieEstimator.selectWeighIn(providers, cutoff)!!.second.weightKg
            val calibrated = VitaBridgeBodyCalibration.buildCompositionFromBodyFat(weight, calibratedFat)
            val energy = VitaBridgeCalorieEstimator.estimateDailyEnergy(
                date, profile.copy(weightKg = weight.toDouble(), bodyFatPercent = calibrated.bodyFatPercent.toDouble()),
                1440, FloatArray(24), emptyList(), zone,
            )
            assertEquals(BmrMethod.KATCH_MCARDLE, energy.bmrMethod)
            assertEquals(calibrated.basalMetabolicRate, energy.restingKcal)
            return energy.restingKcal
        }
        assertEquals(1752, resting(firstDate.minusDays(1), 20f))
        assertEquals(1752, resting(secondDate.minusDays(1), 20f))
        assertEquals(1666, resting(secondDate, 20f))
        assertEquals(1585, resting(secondDate, 25f))
    }

    @Test
    fun `BMR uses Katch-McArdle when body fat present and Mifflin-St Jeor when absent`() {
        val withBf = CalorieUserProfile(
            weightKg = 72.4,
            heightCm = 175.0,
            ageYears = 28,
            isMale = true,
            bodyFatPercent = 21.6
        )
        val r1 = VitaBridgeCalorieEstimator.estimateBmr(withBf)
        assertEquals(BmrMethod.KATCH_MCARDLE, r1.method)
        // LBM = 72.4 * 0.784 = 56.7616 -> 370 + 21.6 * 56.7616 = 1596.05
        assertEquals(1596.0, r1.kcalPerDay, 2.0)

        val noBf = withBf.copy(bodyFatPercent = null)
        val r2 = VitaBridgeCalorieEstimator.estimateBmr(noBf)
        assertEquals(BmrMethod.MIFFLIN_ST_JEOR, r2.method)
        // 10*72.4 + 6.25*175 - 5*28 + 5 = 1682.75
        assertEquals(1682.75, r2.kcalPerDay, 1.0)
    }

    @Test
    fun `strength training stays conservative compared to Keytel steady-state aerobic at same HR`() {
        val profile = CalorieUserProfile(
            weightKg = 72.4,
            heightCm = 175.0,
            ageYears = 28,
            isMale = true,
            bodyFatPercent = 21.6,
            restingHrBpm = 58
        )
        val strengthKcal = VitaBridgeCalorieEstimator.estimateWorkoutNetKcal(
            category = WorkoutCategory.STRENGTH,
            durationMinutes = 60,
            avgHrBpm = 128,
            profile = profile
        )
        val runKcal = VitaBridgeCalorieEstimator.estimateWorkoutNetKcal(
            category = WorkoutCategory.RUNNING,
            durationMinutes = 60,
            avgHrBpm = 148,
            profile = profile
        )
        // 60 min strength @ 128 bpm for 72.4 kg should be ~250-320 net kcal, not inflated 600+
        assertTrue("Expected conservative strength kcal in 200..360, got $strengthKcal", strengthKcal in 200..360)
        assertTrue("Expected running @ 148 bpm > strength @ 128 bpm ($runKcal vs $strengthKcal)", runKcal > strengthKcal + 150)
    }

    @Test
    fun `daily branched fusion replaces overlapping band hour without double counting`() {
        val day = LocalDate.of(2026, 11, 29)
        val profile = CalorieUserProfile(
            weightKg = 72.4,
            heightCm = 175.0,
            ageYears = 28,
            isMale = true,
            bodyFatPercent = 21.6,
            restingHrBpm = 58
        )

        val hourlyBand = FloatArray(24)
        hourlyBand[10] = 50f // pure NEAT hour
        hourlyBand[18] = 60f // band recorded 60 kcal during 18:00-19:00 gym hour

        val gym = UnifiedWorkout(
            id = "hc_opengym",
            title = "力量训练",
            category = WorkoutCategory.STRENGTH,
            startTimeMs = day.atTime(18, 0).atZone(zone).toInstant().toEpochMilli(),
            endTimeMs = day.atTime(19, 0).atZone(zone).toInstant().toEpochMilli(),
            durationMinutes = 60,
            sourcePackage = "com.opengym",
            sourceLabel = "OpenGym",
            isLocalDb = false,
            localSummaryId = null,
            localDeviceAddress = null,
            mergedSourceCount = 1,
            avgHeartRate = 128,
            maxHeartRate = 162,
            hrSeries = emptyList(),
            hrSourceLabel = "荣耀手环 10",
            hrLinkedByTimeWindow = true,
            activeCaloriesKcal = null,
            distanceMeters = null,
            avgSpeedMps = null,
            elevationGainMeters = null
        )

        val est = VitaBridgeCalorieEstimator.estimateDailyEnergy(
            date = day,
            profile = profile,
            elapsedMinutesOfDay = 1440,
            hourlyBandActiveKcal = hourlyBand,
            dayWorkouts = listOf(gym),
            zoneId = zone
        )

        // Hour 18 band 60 kcal is 100% replaced by workout; only Hour 10's 50 kcal remains as NEAT!
        assertEquals(50, est.neatKcal)
        assertTrue(est.workoutKcal in 200..360)
        assertEquals(est.restingKcal + est.neatKcal + est.workoutKcal, est.totalKcal)
    }
}
