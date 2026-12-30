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
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Percentage
import androidx.health.connect.client.units.Power
import org.robolectric.RuntimeEnvironment
import nodomain.freeyourgadget.gadgetbridge.vitabridge.WorkoutCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = android.app.Application::class)
class HealthConnectHistoryRecoveryEngineTest {

    private val zone: ZoneId = ZoneId.of("Asia/Shanghai")
    private val offset: ZoneOffset = ZoneOffset.ofHours(8)
    private val meta: Metadata = Metadata.unknownRecordingMethod()

    private fun inst(iso: String): Instant = Instant.parse(iso)

    @Test
    fun emitsDailyActivitySleepVitalsWeightsAndWorkouts() {
        val raw = HcRecoveryRawData(
            steps = listOf(
                StepsRecord(inst("2026-12-10T01:00:00Z"), offset, inst("2026-12-10T01:01:00Z"), offset, 120L, meta),
                StepsRecord(inst("2026-12-10T01:05:00Z"), offset, inst("2026-12-10T01:06:00Z"), offset, 880L, meta),
            ),
            distances = listOf(
                DistanceRecord(inst("2026-12-10T01:00:00Z"), offset, inst("2026-12-10T01:06:00Z"), offset, Length.meters(750.0), meta),
            ),
            activeCalories = listOf(
                ActiveCaloriesBurnedRecord(inst("2026-12-10T01:00:00Z"), offset, inst("2026-12-10T01:06:00Z"), offset, Energy.kilocalories(65.0), meta),
                ActiveCaloriesBurnedRecord(inst("2026-12-10T10:00:00Z"), offset, inst("2026-12-10T10:30:00Z"), offset, Energy.kilocalories(250.0), meta),
            ),
            sleepSessions = listOf(
                // Main overnight sleep with stages
                SleepSessionRecord(
                    startTime = inst("2026-12-09T15:30:00Z"),
                    startZoneOffset = offset,
                    endTime = inst("2026-12-09T23:00:00Z"),
                    endZoneOffset = offset,
                    metadata = meta,
                    stages = listOf(
                        SleepSessionRecord.Stage(inst("2026-12-09T15:30:00Z"), inst("2026-12-09T17:00:00Z"), SleepSessionRecord.STAGE_TYPE_DEEP),
                        SleepSessionRecord.Stage(inst("2026-12-09T17:00:00Z"), inst("2026-12-09T21:00:00Z"), SleepSessionRecord.STAGE_TYPE_LIGHT),
                        SleepSessionRecord.Stage(inst("2026-12-09T21:00:00Z"), inst("2026-12-09T22:30:00Z"), SleepSessionRecord.STAGE_TYPE_REM),
                        SleepSessionRecord.Stage(inst("2026-12-09T22:30:00Z"), inst("2026-12-09T23:00:00Z"), SleepSessionRecord.STAGE_TYPE_AWAKE),
                    ),
                ),
                // Duplicate overlapping copy without stages -> should be deduped
                SleepSessionRecord(
                    startTime = inst("2026-12-09T15:35:00Z"),
                    startZoneOffset = offset,
                    endTime = inst("2026-12-09T22:55:00Z"),
                    endZoneOffset = offset,
                    metadata = meta,
                ),
                // Afternoon nap on same day
                SleepSessionRecord(
                    startTime = inst("2026-12-10T05:00:00Z"),
                    startZoneOffset = offset,
                    endTime = inst("2026-12-10T05:30:00Z"),
                    endZoneOffset = offset,
                    metadata = meta,
                ),
            ),
            heartRates = listOf(
                HeartRateRecord(
                    startTime = inst("2026-12-10T10:00:00Z"),
                    startZoneOffset = offset,
                    endTime = inst("2026-12-10T10:10:00Z"),
                    endZoneOffset = offset,
                    metadata = meta,
                    samples = listOf(
                        HeartRateRecord.Sample(inst("2026-12-10T10:00:10Z"), 140L),
                        HeartRateRecord.Sample(inst("2026-12-10T10:00:40Z"), 145L), // same minute, replaces 140
                        HeartRateRecord.Sample(inst("2026-12-10T10:05:00Z"), 155L),
                    ),
                ),
            ),
            restingHeartRates = listOf(
                RestingHeartRateRecord(inst("2026-12-10T00:00:00Z"), offset, 58L, meta),
            ),
            spo2 = listOf(
                OxygenSaturationRecord(inst("2026-12-10T02:00:00Z"), offset, Percentage(97.6), meta),
            ),
            weights = listOf(
                WeightRecord(inst("2026-12-10T00:20:00Z"), offset, Mass.kilograms(65.0), meta),
            ),
            bodyFats = listOf(
                BodyFatRecord(inst("2026-12-10T00:20:10Z"), offset, Percentage(13.2), meta),
            ),
            bodyWaterMasses = listOf(
                BodyWaterMassRecord(inst("2026-12-10T00:20:10Z"), offset, Mass.kilograms(40.3), meta),
            ),
            leanBodyMasses = listOf(
                LeanBodyMassRecord(inst("2026-12-10T00:20:10Z"), offset, Mass.kilograms(56.4), meta),
            ),
            boneMasses = listOf(
                BoneMassRecord(inst("2026-12-10T00:20:10Z"), offset, Mass.kilograms(3.1), meta),
            ),
            bmrs = listOf(
                BasalMetabolicRateRecord(inst("2026-12-10T00:20:10Z"), offset, Power.kilocaloriesPerDay(1600.0), meta),
            ),
            exerciseSessions = listOf(
                ExerciseSessionRecord(
                    startTime = inst("2026-12-10T10:00:00Z"),
                    startZoneOffset = offset,
                    endTime = inst("2026-12-10T10:30:00Z"),
                    endZoneOffset = offset,
                    metadata = meta,
                    exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_RUNNING,
                ),
            ),
        )

        val sink = CollectingRecordSink()
        val report = HealthConnectHistoryRecoveryEngine.emitNormalizedRecords(raw, sink, zone)
        assertEquals(ExportVendor.HEALTH_CONNECT, report.vendor)

        assertEquals(1, sink.dailyActivities.size)
        val act = sink.dailyActivities.first()
        assertEquals("2026-12-10", act.localDate)
        assertEquals(1000, act.steps)
        assertEquals(750, act.distanceMeters)
        assertEquals(315, act.activeKcal)
        assertEquals(3, act.activeMinutes)

        assertEquals(2, sink.sleeps.size)
        val mainSleep = sink.sleeps.first { !it.isNap }
        val nap = sink.sleeps.first { it.isNap }
        assertEquals(90, mainSleep.deepMinutes)
        assertEquals(240, mainSleep.lightMinutes)
        assertEquals(90, mainSleep.remMinutes)
        assertEquals(30, mainSleep.awakeMinutes)
        assertEquals(1, mainSleep.awakeCount)
        assertEquals(420, mainSleep.totalMinutes)
        assertEquals(30, nap.totalMinutes)

        val hrPoints = sink.vitalPoints.filter { it.metric == ImportedVitalMetric.HEART_RATE }
        assertEquals(2, hrPoints.size)
        assertEquals(145, hrPoints.first().value)
        assertEquals(155, hrPoints.last().value)
        assertEquals(58, sink.vitalDailies.first { it.metric == ImportedVitalMetric.RESTING_HR }.latestValue)
        assertEquals(98, sink.vitalDailies.first { it.metric == ImportedVitalMetric.SPO2 }.latestValue)

        assertEquals(1, sink.weights.size)
        val w = sink.weights.first()
        assertEquals(65.0f, w.weightKg, 0.01f)
        assertEquals(13.2f, w.bodyFatPct!!, 0.01f)
        assertEquals(62.0f, w.waterPct!!, 0.1f)
        assertEquals(56.4f, w.muscleMassKg!!, 0.01f)
        assertEquals(3.1f, w.boneMassKg!!, 0.01f)
        assertEquals(1600, w.bmrKcal)

        assertEquals(1, sink.workouts.size)
        val wo = sink.workouts.first()
        assertEquals(WorkoutCategory.RUNNING, wo.category)
        assertEquals(1800, wo.durationSec)
        assertEquals(250, wo.activeKcal)
        assertEquals(147, wo.avgHeartRate)
        assertEquals(155, wo.maxHeartRate)
    }

    @Test
    fun commitReplaceAndUndoInImportedHistoryDb() {
        val ctx: Context = RuntimeEnvironment.getApplication()
        val db = VitaBridgeImportedHistoryDb(ctx, "test_hc_recovery_${System.nanoTime()}.db")
        try {
            val raw1 = HcRecoveryRawData(
                steps = listOf(
                    StepsRecord(inst("2026-12-01T01:00:00Z"), offset, inst("2026-12-01T01:10:00Z"), offset, 5000L, meta),
                ),
            )
            val preview1 = HealthConnectHistoryRecoveryEngine.buildPreview(raw1, emptyList(), HealthConnectRecoveryScope.OWN_APP_ONLY, zone)
            assertEquals(1, preview1.dailyActivityCount)
            assertEquals("2026-12-01", preview1.dateMin)

            val summary1 = HealthConnectHistoryRecoveryEngine.commitRecovery(
                context = null,
                db = db,
                raw = raw1,
                scope = HealthConnectRecoveryScope.OWN_APP_ONLY,
                nowMs = 1_765_000_000_000L,
                zoneId = zone,
            )
            assertEquals(ExportVendor.HEALTH_CONNECT, summary1.vendor)
            assertEquals(1, db.listBatches().size)
            assertEquals(5000, db.queryDailyActivity("2026-12-01", "2026-12-01").first().steps)

            // Re-recovering same scope replaces previous batch cleanly
            val raw2 = HcRecoveryRawData(
                steps = listOf(
                    StepsRecord(inst("2026-12-01T01:00:00Z"), offset, inst("2026-12-01T01:10:00Z"), offset, 7200L, meta),
                ),
            )
            val preview2 = HealthConnectHistoryRecoveryEngine.buildPreview(raw2, db.listBatches(), HealthConnectRecoveryScope.OWN_APP_ONLY, zone)
            assertNotNull(preview2.existingBatchId)

            val summary2 = HealthConnectHistoryRecoveryEngine.commitRecovery(
                context = null,
                db = db,
                raw = raw2,
                scope = HealthConnectRecoveryScope.OWN_APP_ONLY,
                nowMs = 1_765_000_100_000L,
                zoneId = zone,
            )
            assertEquals(1, db.listBatches().size)
            assertEquals(7200, db.queryDailyActivity("2026-12-01", "2026-12-01").first().steps)

            // Hardware priority arbitration excludes dates present in hardware
            val fallback = VitaBridgeImportedHistoryArbiter.selectDailyActivityFallback(
                hardwareValidDates = setOf("2026-12-01"),
                importedRecords = db.queryDailyActivity("2026-12-01", "2026-12-01"),
            )
            assertTrue(fallback.isEmpty())

            // Undo removes batch completely
            assertNotNull(db.deleteBatch(summary2.batchId))
            assertFalse(db.hasAnyData())
        } finally {
            db.close()
            db.databaseFile().delete()
        }
    }

    @Test
    fun deduplicatesCoarseWorkoutSpansOverlappingFineBuckets() {
        val fineSteps = (0 until 6).map { min ->
            val start = inst("2026-12-12T02:0${min}:00Z")
            val end = inst("2026-12-12T02:0${min + 1}:00Z")
            StepsRecord(start, offset, end, offset, 100L, meta)
        }
        val fineDistances = (0 until 6).map { min ->
            val start = inst("2026-12-12T02:0${min}:00Z")
            val end = inst("2026-12-12T02:0${min + 1}:00Z")
            DistanceRecord(start, offset, end, offset, Length.meters(80.0), meta)
        }
        val fineCalories = (0 until 6).map { min ->
            val start = inst("2026-12-12T02:0${min}:00Z")
            val end = inst("2026-12-12T02:0${min + 1}:00Z")
            ActiveCaloriesBurnedRecord(start, offset, end, offset, Energy.kilocalories(10.0), meta)
        }

        val raw = HcRecoveryRawData(
            steps = fineSteps + listOf(
                // Overlapping coarse workout (100% covered) -> skipped
                StepsRecord(inst("2026-12-12T02:00:00Z"), offset, inst("2026-12-12T02:06:00Z"), offset, 600L, meta),
                // Standalone non-overlapping workout -> kept
                StepsRecord(inst("2026-12-12T09:00:00Z"), offset, inst("2026-12-12T09:30:00Z"), offset, 2000L, meta),
            ),
            distances = fineDistances + listOf(
                // Overlapping coarse workout (6/10 = 60% covered) -> skipped
                DistanceRecord(inst("2026-12-12T02:00:00Z"), offset, inst("2026-12-12T02:10:00Z"), offset, Length.meters(800.0), meta),
                // Standalone non-overlapping workout -> kept
                DistanceRecord(inst("2026-12-12T09:00:00Z"), offset, inst("2026-12-12T09:30:00Z"), offset, Length.meters(1600.0), meta),
            ),
            activeCalories = fineCalories + listOf(
                // Overlapping coarse workout (100% covered) -> skipped
                ActiveCaloriesBurnedRecord(inst("2026-12-12T02:00:00Z"), offset, inst("2026-12-12T02:06:00Z"), offset, Energy.kilocalories(60.0), meta),
                // Standalone non-overlapping workout -> kept
                ActiveCaloriesBurnedRecord(inst("2026-12-12T09:00:00Z"), offset, inst("2026-12-12T09:30:00Z"), offset, Energy.kilocalories(150.0), meta),
            ),
        )

        val sink = CollectingRecordSink()
        HealthConnectHistoryRecoveryEngine.emitNormalizedRecords(raw, sink, zone)
        assertEquals(1, sink.dailyActivities.size)
        val act = sink.dailyActivities.first()
        assertEquals(2600, act.steps)
        assertEquals(2080, act.distanceMeters)
        assertEquals(210, act.activeKcal)
    }
}
