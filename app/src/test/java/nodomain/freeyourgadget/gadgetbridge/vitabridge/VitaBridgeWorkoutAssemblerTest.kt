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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class VitaBridgeWorkoutAssemblerTest {

    private val zone = ZoneId.of("Asia/Shanghai")

    @Test
    fun `heart rate query windows merge overlaps and skip time without workouts`() {
        val windows = listOf(40L..60L, 1L..10L, 8L..20L, 80L..90L)
        assertEquals(listOf(1L..20L, 40L..50L), VitaBridgeWorkoutAssembler.mergeHeartRateWindows(windows, 50L))
    }

    private fun ms(date: LocalDate, hour: Int, minute: Int): Long =
        date.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun `HC record query covers wearable batches that start before the workout`() {
        val day = LocalDate.of(2026, 11, 28)
        val now = Instant.ofEpochMilli(ms(day, 22, 0))
        val firstWorkout = ms(day, 17, 0)..ms(day, 18, 0)
        val secondWorkout = ms(day, 19, 0)..ms(day, 20, 0)
        val windows = VitaBridgeWorkoutAssembler.heartRateRecordWindows(listOf(firstWorkout, secondWorkout), now, zone)

        assertEquals(listOf(ms(day, 0, 0)..secondWorkout.last), windows)
        assertTrue(ms(day, 8, 0) in windows.single())
    }

    @Test
    fun `OpenGym falls back to local wearable HR inside the workout and drops incidental distance`() {
        val day = LocalDate.of(2026, 11, 28)
        val start = ms(day, 17, 0)
        val end = ms(day, 18, 0)
        val strength = WorkoutRawItem(
            id = "opengym",
            title = "Strength",
            category = WorkoutCategory.STRENGTH,
            startTimeMs = start,
            endTimeMs = end,
            sourcePackage = "ch.duartesantos.opengym",
            sourceLabel = "OpenGym",
            isLocalDb = false,
            distanceMeters = 20.0,
            avgSpeedMps = 20.0 / 3600.0
        )
        val result = VitaBridgeWorkoutAssembler.assemble(
            localItems = emptyList(),
            hcItems = listOf(strength),
            hrPoints = listOf(WorkoutHrPoint(start, 255, "Other app", true)),
            zoneId = zone,
            weekReferenceDate = day,
            loadLocalHeartRates = { windows ->
                assertEquals(listOf(start..end), windows)
                listOf(
                    WorkoutHrPoint(start - 1, 180, "Wearable", true),
                    WorkoutHrPoint(start, 110, "Wearable", true),
                    WorkoutHrPoint(end, 130, "Wearable", true),
                    WorkoutHrPoint(end + 1, 190, "Wearable", true)
                )
            }
        )

        val workout = result.workouts.single()
        assertNull(workout.distanceMeters)
        assertNull(workout.avgSpeedMps)
        assertEquals(0.0, result.weeklyStats.totalDistanceKm, 0.0)
        assertEquals(120, workout.avgHeartRate)
        assertEquals(130, workout.maxHeartRate)
        assertEquals(listOf(110f, 130f), workout.hrSeries)
        assertEquals("Wearable", workout.hrSourceLabel)
        assertTrue(workout.hrLinkedByTimeWindow)
    }

    @Test
    fun `merged notes keep their own source package`() {
        val day = LocalDate.of(2026, 12, 1)
        val local = WorkoutRawItem(
            id = "local",
            title = "Strength",
            category = WorkoutCategory.STRENGTH,
            startTimeMs = ms(day, 18, 0),
            endTimeMs = ms(day, 19, 0),
            sourcePackage = "nodomain.freeyourgadget.vitabridge",
            sourceLabel = "Band",
            isLocalDb = true,
            distanceMeters = 20.0,
        )
        val openGym = local.copy(
            id = "openGym",
            sourcePackage = "ch.duartesantos.opengym",
            sourceLabel = "openGym",
            isLocalDb = false,
            notes = "Press\n20×8 (RIR 1)",
            distanceMeters = 60.0,
        )
        val workout = VitaBridgeWorkoutAssembler.assemble(
            localItems = listOf(local),
            hcItems = listOf(openGym),
            hrPoints = emptyList(),
            ownPackages = setOf("nodomain.freeyourgadget.vitabridge"),
            zoneId = zone,
            weekReferenceDate = day,
        ).workouts.single()

        assertEquals(local.sourcePackage, workout.sourcePackage)
        assertEquals(openGym.notes, workout.notes)
        assertEquals(openGym.sourcePackage, workout.notesSourcePackage)
        assertEquals(60.0, workout.distanceMeters ?: 0.0, 0.0)
    }

    @Test
    fun `deduplicates self-written HC session, merges distinct 70pct overlap, and links band HR by time window`() {
        val sun = LocalDate.of(2026, 11, 29)
        val fri = LocalDate.of(2026, 11, 27)
        val thu = LocalDate.of(2026, 11, 26)

        val localRun = WorkoutRawItem(
            id = "local_1",
            title = "户外跑步",
            category = WorkoutCategory.RUNNING,
            startTimeMs = ms(fri, 19, 20),
            endTimeMs = ms(fri, 19, 52),
            sourcePackage = "nodomain.freeyourgadget.vitabridge",
            sourceLabel = "荣耀手环 10",
            isLocalDb = true,
            localSummaryId = 1L,
            avgHeartRate = 148,
            activeCaloriesKcal = 362,
            distanceMeters = 5200.0
        )

        val hcSelfCopyRun = WorkoutRawItem(
            id = "hc_self_run",
            title = "户外跑步",
            category = WorkoutCategory.RUNNING,
            startTimeMs = ms(fri, 19, 20),
            endTimeMs = ms(fri, 19, 52),
            sourcePackage = "nodomain.freeyourgadget.vitabridge",
            sourceLabel = "VitaBridge",
            isLocalDb = false
        )

        val hcThirdPartyOverlapRun = WorkoutRawItem(
            id = "hc_other_run",
            title = "Run",
            category = WorkoutCategory.RUNNING,
            startTimeMs = ms(fri, 19, 21),
            endTimeMs = ms(fri, 19, 51),
            sourcePackage = "com.strava",
            sourceLabel = "Strava",
            isLocalDb = false,
            elevationGainMeters = 45.0
        )

        val hcOpenGymStrength = WorkoutRawItem(
            id = "hc_opengym",
            title = "力量训练",
            category = WorkoutCategory.STRENGTH,
            startTimeMs = ms(sun, 17, 58),
            endTimeMs = ms(sun, 19, 1),
            sourcePackage = "com.opengym.app",
            sourceLabel = "OpenGym",
            isLocalDb = false,
            activeCaloriesKcal = 386
        )

        val hcStravaRide = WorkoutRawItem(
            id = "hc_ride",
            title = "户外骑行",
            category = WorkoutCategory.CYCLING,
            startTimeMs = ms(thu, 7, 15),
            endTimeMs = ms(thu, 8, 13),
            sourcePackage = "com.strava",
            sourceLabel = "Strava",
            isLocalDb = false,
            activeCaloriesKcal = 514,
            distanceMeters = 24800.0,
            elevationGainMeters = 186.0
        )

        // Band HR points recorded during OpenGym strength session
        val hrPoints = listOf(115, 128, 145, 162, 120).mapIndexed { i, bpm ->
            WorkoutHrPoint(
                timeMs = ms(sun, 18, 5 + i * 10),
                bpm = bpm,
                sourceLabel = "荣耀手环 10",
                isBandOrigin = true
            )
        }

        val result = VitaBridgeWorkoutAssembler.assemble(
            localItems = listOf(localRun),
            hcItems = listOf(hcSelfCopyRun, hcThirdPartyOverlapRun, hcOpenGymStrength, hcStravaRide),
            hrPoints = hrPoints,
            ownPackages = setOf("nodomain.freeyourgadget.vitabridge"),
            zoneId = zone,
            weekReferenceDate = sun
        )

        // 3 unified workouts (self copy deduped, Strava run merged with local run)
        assertEquals(3, result.workouts.size)

        // 1) Sunday OpenGym strength linked to band HR via time window
        val strength = result.workouts[0]
        assertEquals("OpenGym", strength.sourceLabel)
        assertTrue(strength.hrLinkedByTimeWindow)
        assertEquals("荣耀手环 10", strength.hrSourceLabel)
        assertEquals(134, strength.avgHeartRate)
        assertEquals(162, strength.maxHeartRate)
        assertEquals(5, strength.hrSeries.size)

        // 2) Friday run deduplicated self-copy and merged external Strava -> mergedSourceCount == 2
        val run = result.workouts[1]
        assertEquals(2, run.mergedSourceCount)
        assertEquals(45.0, run.elevationGainMeters ?: 0.0, 0.01)
        assertFalse(run.hrLinkedByTimeWindow)

        // 3) Weekly totals & 7-day Mon-Sun bar chart
        val stats = result.weeklyStats
        assertEquals(3, stats.sessionCount)
        assertEquals(63 + 32 + 58, stats.totalMinutes)
        assertEquals(386 + 362 + 514, stats.totalCaloriesKcal)
        assertEquals(30.0, stats.totalDistanceKm, 0.05)
        assertEquals(141, stats.avgHeartRateBpm)
        assertEquals(7, stats.dailyBars.size)
        assertEquals(DayOfWeek.MONDAY, stats.dailyBars[0].dayOfWeek)
        assertEquals(WorkoutCategory.CYCLING, stats.dailyBars[3].dominantCategory)
        assertEquals(WorkoutCategory.RUNNING, stats.dailyBars[4].dominantCategory)
        assertEquals(WorkoutCategory.STRENGTH, stats.dailyBars[6].dominantCategory)
    }

    @Test
    fun `resolveQueryWindow anchors historical weeks beyond 90 days cleanly`() {
        val now = LocalDate.of(2026, 12, 3).atTime(12, 0).atZone(zone).toInstant()
        val oldWeekDay = LocalDate.of(2026, 6, 17) // Wednesday, >160 days before now

        val (since, end) = VitaBridgeWorkoutAssembler.resolveQueryWindow(
            now = now,
            zoneId = zone,
            weekReferenceDate = oldWeekDay,
            lookbackDays = 45,
            targetDay = null
        )

        val expectedMonday = LocalDate.of(2026, 6, 15)
        val expectedSince = expectedMonday.minusDays(45).atStartOfDay(zone).toInstant()
        val expectedEnd = expectedMonday.plusDays(7).atStartOfDay(zone).toInstant()
        assertEquals(expectedSince, since)
        assertEquals(expectedEnd, end)
    }

    @Test
    fun `resolveQueryWindow clamps current week end to now`() {
        val now = LocalDate.of(2026, 12, 3).atTime(15, 30).atZone(zone).toInstant()
        val (since, end) = VitaBridgeWorkoutAssembler.resolveQueryWindow(
            now = now,
            zoneId = zone,
            weekReferenceDate = LocalDate.of(2026, 12, 3),
            lookbackDays = 45,
            targetDay = null
        )

        val expectedMonday = LocalDate.of(2026, 11, 30)
        assertEquals(expectedMonday.minusDays(45).atStartOfDay(zone).toInstant(), since)
        assertEquals(now, end)
    }

    @Test
    fun `resolveQueryWindow keeps the rolling lookback when no date is selected`() {
        val now = LocalDate.of(2026, 12, 3).atTime(15, 30).atZone(zone).toInstant()
        val (since, end) = VitaBridgeWorkoutAssembler.resolveQueryWindow(
            now = now,
            zoneId = zone,
            weekReferenceDate = null
        )

        assertEquals(now.minus(Duration.ofDays(30)), since)
        assertEquals(now, end)
    }

    @Test
    fun `midnight-crossing OpenGym workout splits energy cleanly across both days and preserves HR`() {
        val dec5 = LocalDate.of(2026, 12, 5)
        val dec6 = LocalDate.of(2026, 12, 6)
        val startMs = ms(dec5, 23, 30)
        val endMs = ms(dec6, 0, 30)

        val sessionStart = Instant.ofEpochMilli(startMs)
        val sessionEnd = Instant.ofEpochMilli(endMs)
        val dec6Start = dec6.atStartOfDay(zone).toInstant()
        val dec6End = dec6.plusDays(1).atStartOfDay(zone).toInstant()

        assertFalse(
            VitaBridgeWorkoutAssembler.sessionMatchesWindow(sessionStart, sessionEnd, dec6Start, dec6End, includeOverlappingStart = false),
        )
        assertTrue(
            VitaBridgeWorkoutAssembler.sessionMatchesWindow(sessionStart, sessionEnd, dec6Start, dec6End, includeOverlappingStart = true),
        )

        val openGym = WorkoutRawItem(
            id = "hc:opengym-cross",
            title = "Late Strength",
            category = WorkoutCategory.STRENGTH,
            startTimeMs = startMs,
            endTimeMs = endMs,
            sourcePackage = "com.opengym.app",
            sourceLabel = "OpenGym",
            isLocalDb = false,
        )
        val hrPoints = listOf(
            WorkoutHrPoint(ms(dec5, 23, 40), 124, "Band", isBandOrigin = true),
            WorkoutHrPoint(ms(dec5, 23, 55), 132, "Band", isBandOrigin = true),
            WorkoutHrPoint(ms(dec6, 0, 10), 128, "Band", isBandOrigin = true),
            WorkoutHrPoint(ms(dec6, 0, 25), 120, "Band", isBandOrigin = true),
        )
        val assembled = VitaBridgeWorkoutAssembler.assemble(
            localItems = emptyList(),
            hcItems = listOf(openGym),
            hrPoints = hrPoints,
            zoneId = zone,
            weekReferenceDate = dec6,
        )
        val workout = assembled.workouts.single()
        assertEquals(60, workout.durationMinutes)
        assertEquals(126, workout.avgHeartRate)
        assertEquals(1, VitaBridgeWorkoutAssembler.workoutsOverlappingDay(assembled.workouts, dec5, zone).size)
        assertEquals(1, VitaBridgeWorkoutAssembler.workoutsOverlappingDay(assembled.workouts, dec6, zone).size)

        val profile = CalorieUserProfile(weightKg = 72.0, heightCm = 176.0, ageYears = 28, isMale = true, restingHrBpm = 58)
        val fullNet = VitaBridgeCalorieEstimator.estimateWorkoutNetKcal(workout.category, workout.durationMinutes, workout.avgHeartRate, profile)
        val bandDec5 = FloatArray(24).apply { this[23] = 80f }
        val bandDec6 = FloatArray(24).apply { this[0] = 80f }
        val estDec5 = VitaBridgeCalorieEstimator.estimateDailyEnergy(
            dec5, profile, 1440, bandDec5, VitaBridgeWorkoutAssembler.workoutsOverlappingDay(assembled.workouts, dec5, zone), zone,
        )
        val estDec6 = VitaBridgeCalorieEstimator.estimateDailyEnergy(
            dec6, profile, 1440, bandDec6, VitaBridgeWorkoutAssembler.workoutsOverlappingDay(assembled.workouts, dec6, zone), zone,
        )
        // Half before midnight, half after midnight; overlapping NEAT in both hours deducted by 50% (80 -> 40).
        assertEquals(40, estDec5.neatKcal)
        assertEquals(40, estDec6.neatKcal)
        assertTrue(kotlin.math.abs((estDec5.workoutKcal + estDec6.workoutKcal) - fullNet) <= 1)
    }
}
