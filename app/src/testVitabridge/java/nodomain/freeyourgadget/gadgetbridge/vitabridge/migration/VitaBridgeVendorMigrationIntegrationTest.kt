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

import androidx.preference.PreferenceManager
import kotlinx.coroutines.runBlocking
import net.lingala.zip4j.ZipFile as Zip4jFile
import net.lingala.zip4j.model.ZipParameters
import nodomain.freeyourgadget.gadgetbridge.test.GBTestApplication
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.util.backup.VitaBridgeZipBackupHelper
import nodomain.freeyourgadget.gadgetbridge.vitabridge.BmrMethod
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricDetailRange
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBodyFatFallback
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCalorieEstimator
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCloudBackfillWorker
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCloudCollector
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCloudPayloadBuilder
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeMetricDetailRepository
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWorkoutAssembler
import nodomain.freeyourgadget.gadgetbridge.vitabridge.WorkoutCategory
import nodomain.freeyourgadget.gadgetbridge.vitabridge.WorkoutRawItem
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeCalendarSheet
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayCardId
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodaySnapshotLoader
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeWeightDetailActivity
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.charset.StandardCharsets
import java.time.LocalDate
import java.time.ZoneId
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

@Config(sdk = [24], application = GBTestApplication::class)
class VitaBridgeVendorMigrationIntegrationTest : TestBase() {

    @Rule
    @JvmField
    val tempFolder = TemporaryFolder()

    private val zone: ZoneId = ZoneId.systemDefault()

    @Before
    fun clearStateBefore() {
        resetAll()
    }

    @After
    fun clearStateAfter() {
        resetAll()
    }

    private fun resetAll() {
        VitaBridgeImportedHistoryDb.getInstance(app).deleteAllForRestoreEmpty()
        VitaBridgeTodaySnapshotLoader.invalidateCache()
        VitaBridgeMetricDetailRepository.invalidateCache()
        VitaBridgeCalendarSheet.invalidateCache()
        PreferenceManager.getDefaultSharedPreferences(app).edit().clear().commit()
    }

    @Test
    fun bilingualMigrationStringsPreservePlaceholdersAndHaveNoHanInEnglish() {
        val repoRoot = locateRepoRoot()
        val enXml = File(repoRoot, "app/src/main/res/values/vitabridge_strings_migration.xml")
        val zhXml = File(repoRoot, "app/src/main/res/values-zh-rCN/vitabridge_strings_migration.xml")
        assertTrue("Missing EN strings XML", enXml.isFile)
        assertTrue("Missing ZH strings XML", zhXml.isFile)

        val enStrings = readStrings(enXml)
        val zhStrings = readStrings(zhXml)
        assertEquals("EN and ZH string keys must match exactly", enStrings.keys, zhStrings.keys)

        val formatRegex = Regex("""%(?:(\d+)\$)?[+#0,(]*(?:\d+)?(?:\.\d+)?([sdfboxXeEgGaAcChH])""")
        val hanRegex = Regex("""\p{IsHan}""")
        for ((key, enVal) in enStrings) {
            val zhVal = zhStrings[key].orEmpty()
            assertTrue("Blank EN string: $key", enVal.isNotBlank())
            assertTrue("Blank ZH string: $key", zhVal.isNotBlank())
            assertFalse("EN string $key must not contain Han characters", hanRegex.containsMatchIn(enVal))
            assertEquals(
                "Placeholder mismatch for $key",
                formatRegex.findAll(enVal).map { it.value }.toSet(),
                formatRegex.findAll(zhVal).map { it.value }.toSet(),
            )
        }
    }

    @Test
    fun todaySnapshotAndMetricDetailFuseImportedHistoryWithZeroPairedDevicesAndCorrectSemantics() = runBlocking {
        val db = VitaBridgeImportedHistoryDb.getInstance(app)
        val day = LocalDate.now(zone).minusDays(3)
        val prevDay = day.minusDays(1)
        val napOnlyDay = day.minusDays(2)

        val dayStartMs = day.atStartOfDay(zone).toInstant().toEpochMilli()
        val sleepStartMs = day.minusDays(1).atTime(23, 0).atZone(zone).toInstant().toEpochMilli()
        val sleepEndMs = day.atTime(7, 0).atZone(zone).toInstant().toEpochMilli()
        val napStartMs = day.atTime(13, 0).atZone(zone).toInstant().toEpochMilli()
        val napEndMs = day.atTime(13, 30).atZone(zone).toInstant().toEpochMilli()
        val napOnlyStartMs = napOnlyDay.atTime(14, 0).atZone(zone).toInstant().toEpochMilli()
        val napOnlyEndMs = napOnlyDay.atTime(14, 45).atZone(zone).toInstant().toEpochMilli()
        val weightTsMs = day.atTime(8, 15).atZone(zone).toInstant().toEpochMilli()

        db.commitImport(
            batchId = "batch-full-1",
            vendor = ExportVendor.MI_FITNESS,
            fileName = "mi_export.zip",
            fileSha256 = "sha-full-1",
            importedAtMs = System.currentTimeMillis(),
            zoneId = zone,
        ) { sink ->
            // Daily activity for 2 consecutive days (meeting default steps/distance/active goals)
            sink.onDailyActivity(
                ImportedDailyActivityRecord(
                    localDate = prevDay.toString(),
                    steps = 12_000,
                    distanceMeters = 9_000,
                    activeKcal = 420,
                    activeMinutes = 65,
                    sourceVendor = ExportVendor.MI_FITNESS,
                ),
            )
            sink.onDailyActivity(
                ImportedDailyActivityRecord(
                    localDate = day.toString(),
                    steps = 11_500,
                    distanceMeters = 8_600,
                    activeKcal = 360,
                    activeMinutes = 65,
                    sourceVendor = ExportVendor.MI_FITNESS,
                ),
            )

            // HR daily summary ONLY (no 15m vital points, no RESTING_HR) -> must NOT crash!
            sink.onVitalDaily(
                ImportedVitalDailyRecord(
                    localDate = day.toString(),
                    metric = ImportedVitalMetric.HEART_RATE,
                    avgValue = 72.4f,
                    minValue = 54,
                    maxValue = 132,
                    latestValue = 68,
                    latestTimestampMs = dayStartMs + 36_000_000L,
                    sampleCount = 40,
                    sourceVendor = ExportVendor.MI_FITNESS,
                ),
            )

            // Stress daily summary with avg=35.6 (rounds to 36) and latest=78 -> Today MUST show avg=36, NOT latest=78!
            sink.onVitalDaily(
                ImportedVitalDailyRecord(
                    localDate = day.toString(),
                    metric = ImportedVitalMetric.STRESS,
                    avgValue = 35.6f,
                    minValue = 20,
                    maxValue = 82,
                    latestValue = 78,
                    latestTimestampMs = dayStartMs + 50_000_000L,
                    sampleCount = 24,
                    sourceVendor = ExportVendor.MI_FITNESS,
                ),
            )
            // Only 2 stress curve points (1 relaxed, 1 normal) while daily sampleCount=24 -> relaxed % must be 50% (1/2), not 1/24
            sink.onVitalPoint(
                ImportedVitalPointRecord(
                    localDate = day.toString(),
                    metric = ImportedVitalMetric.STRESS,
                    timestampMs = dayStartMs + 36_000_000L,
                    value = 25,
                    sourceVendor = ExportVendor.MI_FITNESS,
                ),
            )
            sink.onVitalPoint(
                ImportedVitalPointRecord(
                    localDate = day.toString(),
                    metric = ImportedVitalMetric.STRESS,
                    timestampMs = dayStartMs + 40_000_000L,
                    value = 50,
                    sourceVendor = ExportVendor.MI_FITNESS,
                ),
            )

            // SpO2 daily summary
            sink.onVitalDaily(
                ImportedVitalDailyRecord(
                    localDate = day.toString(),
                    metric = ImportedVitalMetric.SPO2,
                    avgValue = 97.5f,
                    minValue = 94,
                    maxValue = 99,
                    latestValue = 98,
                    latestTimestampMs = dayStartMs + 42_000_000L,
                    sampleCount = 12,
                    sourceVendor = ExportVendor.MI_FITNESS,
                ),
            )

            // Sleep on day (main sleep with missing score & null awakeCount + 1 awake stage + 1 nap)
            sink.onSleep(
                ImportedSleepRecord(
                    localDate = day.toString(),
                    startMs = sleepStartMs,
                    endMs = sleepEndMs,
                    isNap = false,
                    totalMinutes = 460,
                    deepMinutes = 110,
                    lightMinutes = 250,
                    remMinutes = 100,
                    awakeMinutes = 20,
                    awakeCount = null,
                    score = null,
                    stages = listOf(
                        ImportedSleepStage(ImportedSleepStage.STAGE_DEEP, sleepStartMs, sleepStartMs + 3_600_000L),
                        ImportedSleepStage(ImportedSleepStage.STAGE_AWAKE, sleepStartMs + 3_600_000L, sleepStartMs + 4_200_000L),
                        ImportedSleepStage(ImportedSleepStage.STAGE_LIGHT, sleepStartMs + 4_200_000L, sleepEndMs),
                    ),
                    sourceVendor = ExportVendor.MI_FITNESS,
                ),
            )
            sink.onSleep(
                ImportedSleepRecord(
                    localDate = day.toString(),
                    startMs = napStartMs,
                    endMs = napEndMs,
                    isNap = true,
                    totalMinutes = 30,
                    deepMinutes = 0,
                    lightMinutes = 30,
                    remMinutes = 0,
                    awakeMinutes = 0,
                    sourceVendor = ExportVendor.MI_FITNESS,
                ),
            )
            // Sleep on prevDay for goal streak continuity
            sink.onSleep(
                ImportedSleepRecord(
                    localDate = prevDay.toString(),
                    startMs = prevDay.minusDays(1).atTime(23, 0).atZone(zone).toInstant().toEpochMilli(),
                    endMs = prevDay.atTime(7, 30).atZone(zone).toInstant().toEpochMilli(),
                    isNap = false,
                    totalMinutes = 500,
                    deepMinutes = 120,
                    lightMinutes = 280,
                    remMinutes = 100,
                    awakeMinutes = 10,
                    score = 88,
                    sourceVendor = ExportVendor.MI_FITNESS,
                ),
            )
            // Pure nap-only day
            sink.onSleep(
                ImportedSleepRecord(
                    localDate = napOnlyDay.toString(),
                    startMs = napOnlyStartMs,
                    endMs = napOnlyEndMs,
                    isNap = true,
                    totalMinutes = 45,
                    deepMinutes = 0,
                    lightMinutes = 45,
                    remMinutes = 0,
                    awakeMinutes = 0,
                    sourceVendor = ExportVendor.MI_FITNESS,
                ),
            )

            // Imported weight with body fat & muscle mass
            sink.onWeight(
                ImportedWeightRecord(
                    timestampMs = weightTsMs,
                    weightKg = 71.2f,
                    bodyFatPct = 17.5f,
                    muscleMassKg = 34.0f,
                    waterPct = 58.0f,
                    boneMassKg = 3.1f,
                    visceralFat = 7.0f,
                    bmrKcal = 1650,
                    bmi = 22.8f,
                    sourceVendor = ExportVendor.MI_FITNESS,
                ),
            )

            VendorParseReport(ExportVendor.MI_FITNESS, listOf("fitness_data.csv"))
        }

        // --- 1. TodaySnapshotLoader ---
        val snap = VitaBridgeTodaySnapshotLoader.load(app, day, forceRefresh = true)
        assertNotNull("HR daily-only without points must load cleanly", snap.hr)
        assertEquals(68, snap.hr!!.latest)
        assertEquals("Resting HR falls back to minValue when RESTING_HR & points absent", 54, snap.hr!!.resting)
        assertEquals(54, snap.hr!!.min)
        assertEquals(132, snap.hr!!.max)
        assertEquals(72, snap.hr!!.avg)

        assertNotNull("Stress must load from imported history", snap.stress)
        assertEquals("Stress value must be daily average (36), NOT latestValue (78)", 36, snap.stress!!.value)
        assertEquals(20, snap.stressMin)
        assertEquals(82, snap.stressMax)

        assertNotNull("SpO2 must load from imported history", snap.spo2)
        assertEquals(98, snap.spo2!!.latest)
        assertEquals(94, snap.spo2!!.lowest)

        assertNotNull("Steps must load from imported history", snap.steps)
        assertEquals(11_500, snap.steps!!.total)
        assertNotNull(snap.distance)
        assertEquals(8_600f, snap.distance!!.meters, 0.1f)
        val activeTime = requireNotNull(snap.activeTime)
        assertEquals(65, activeTime.minutes)

        val sleep = requireNotNull(snap.sleep) { "Sleep must load from imported history" }
        assertEquals(-1, sleep.score)
        assertEquals(490, sleep.totalMinutes)
        assertEquals(460, sleep.mainTotalMinutes)
        assertEquals(110, sleep.mainDeepMinutes)
        assertEquals(250, sleep.mainLightMinutes)
        assertEquals(100, sleep.mainRemMinutes)
        assertEquals(20, sleep.mainAwakeMinutes)
        assertEquals("awakeCount falls back to counting STAGE_AWAKE segments", 1, sleep.awakeCount)
        assertEquals(1, sleep.mainAwakeCount)
        assertFalse(sleep.isNapOnly)
        assertEquals("Imported nap must appear in TodaySnapshot.naps", 1, snap.naps.size)
        assertTrue("Imported nap must have isLocal = true for cloud upload", snap.naps.first().isLocal)
        assertEquals(1, VitaBridgeCloudPayloadBuilder.napsFromSnapshot(day, snap.naps, zone).size)

        val weight = requireNotNull(snap.weight) { "Weight must load from imported history with zero hardware scales" }
        assertEquals(71.2f, weight.weightKg, 0.01f)
        assertEquals(17.5f, requireNotNull(weight.bodyFatPercent), 0.01f)
        assertEquals(34.0f, requireNotNull(weight.muscleMassKg), 0.01f)

        val goals = requireNotNull(snap.goals) { "Goals card must populate with zero paired devices" }
        assertEquals("Goals streak must look back across imported history", 2, goals.streakDays)

        // P1-3: peekCached(day) with context = null must HIT the cache created by load(app, day)
        val cachedHit = requireNotNull(VitaBridgeTodaySnapshotLoader.peekCached(day)) {
            "peekCached(day) with context=null must match load() fingerprint"
        }
        assertEquals(requireNotNull(snap.steps).total, requireNotNull(cachedHit.snapshot.steps).total)

        // Pure nap-only day preserves start/end for rendering while sleepFromSnapshot suppresses main upload
        val napOnlySnap = VitaBridgeTodaySnapshotLoader.load(app, napOnlyDay, forceRefresh = true)
        val napOnlySleep = requireNotNull(napOnlySnap.sleep)
        assertTrue(napOnlySleep.isNapOnly)
        assertEquals(napOnlyStartMs, napOnlySleep.startEpochMs)
        assertEquals(napOnlyEndMs, napOnlySleep.endEpochMs)
        assertNull(
            "Pure nap-only day must not be emitted as main overnight sleep_session",
            VitaBridgeCloudPayloadBuilder.sleepFromSnapshot(napOnlyDay, napOnlySleep, zone),
        )

        // --- 2. MetricDetailRepository ---
        val hrDetail = VitaBridgeMetricDetailRepository.load(app, TodayCardId.HR, day, MetricDetailRange.WEEK, forceRefresh = true)
        assertTrue("HR daily-only detail must render without checkNotNull crash", hrDetail.dayDetail.hasData)
        assertEquals("68", hrDetail.dayDetail.heroValue)

        val goalsDetail = VitaBridgeMetricDetailRepository.load(app, TodayCardId.GOALS, day, MetricDetailRange.WEEK, forceRefresh = true)
        assertTrue("GOALS detail must be non-empty with zero paired devices", goalsDetail.dayDetail.hasData)

        val sleepDetail = VitaBridgeMetricDetailRepository.load(app, TodayCardId.SLEEP, day, MetricDetailRange.WEEK, forceRefresh = true)
        assertTrue(sleepDetail.dayDetail.hasData)
        assertEquals("Sleep detail must expose imported nap", 1, sleepDetail.sleepNaps.size)
        // Verify stage cells order: deep=110m (1h50m), light=280m (4h40m), rem=100m (1h40m), awake=20m
        assertEquals(4, sleepDetail.dayDetail.stats.size)
        assertTrue(sleepDetail.dayDetail.stats[0].value.contains("1")) // deep 110m
        assertTrue(sleepDetail.dayDetail.stats[3].value.contains("20")) // awake 20m

        val stressDetail = VitaBridgeMetricDetailRepository.load(app, TodayCardId.STRESS, day, MetricDetailRange.WEEK, forceRefresh = true)
        assertTrue(stressDetail.dayDetail.hasData)
        assertEquals("Relaxed pct must use dayReadings.size (1/2 = 50%), not vital.count (24)", "50%", stressDetail.dayDetail.stats.last().value)

        // Verify fingerprint changes when importedHistoryVersion changes
        val fpA = VitaBridgeMetricDetailRepository.buildTargetsFingerprint(emptyList(), 8000, 5000, 30, 480, 70, importedHistoryVersion = 1L)
        val fpB = VitaBridgeMetricDetailRepository.buildTargetsFingerprint(emptyList(), 8000, 5000, 30, 480, 70, importedHistoryVersion = 2L)
        assertFalse(fpA == fpB)

        // After deleteBatch, peekCached must miss because dataVersion() incremented
        assertNotNull(db.deleteBatch("batch-full-1"))
        assertNull("After batch undo, stale Today snapshot must not hit cache", VitaBridgeTodaySnapshotLoader.peekCached(day))
    }

    @Test
    fun calorieEstimatorFallsBackToImportedWeightAndSkipsTombstonedRecord() {
        val db = VitaBridgeImportedHistoryDb.getInstance(app)
        val day1 = LocalDate.of(2025, 5, 1)
        val day2 = LocalDate.of(2025, 5, 10)
        val ts1 = day1.atTime(8, 0).atZone(zone).toInstant().toEpochMilli()
        val ts2 = day2.atTime(8, 0).atZone(zone).toInstant().toEpochMilli()

        db.commitImport(
            batchId = "batch-cal-1",
            vendor = ExportVendor.ZEPP_LIFE,
            fileName = "zepp.zip",
            fileSha256 = "sha-cal-1",
            importedAtMs = System.currentTimeMillis(),
            zoneId = zone,
        ) { sink ->
            sink.onWeight(ImportedWeightRecord(timestampMs = ts1, weightKg = 68.5f, bodyFatPct = 16.0f, sourceVendor = ExportVendor.ZEPP_LIFE))
            sink.onWeight(ImportedWeightRecord(timestampMs = ts2, weightKg = 74.0f, bodyFatPct = 21.0f, sourceVendor = ExportVendor.ZEPP_LIFE))
            VendorParseReport(ExportVendor.ZEPP_LIFE, listOf("BODY/BODY.csv"))
        }

        val beforeDelete = VitaBridgeCalorieEstimator.loadUserProfileForDate(app, day2, zone)
        assertEquals(74.0, beforeDelete.weightKg, 0.01)
        assertEquals(21.0, beforeDelete.bodyFatPercent!!, 0.01)
        assertEquals(BmrMethod.KATCH_MCARDLE, VitaBridgeCalorieEstimator.estimateBmr(beforeDelete).method)

        // Tombstone latest imported weight (ts2) -> must seamlessly scan to ts1!
        VitaBridgeBodyFatFallback.markDeleted(app, ts2, 74.0f)

        val afterDelete = VitaBridgeCalorieEstimator.loadUserProfileForDate(app, day2, zone)
        assertEquals(68.5, afterDelete.weightKg, 0.01)
        assertEquals(16.0, afterDelete.bodyFatPercent!!, 0.01)
    }

    @Test
    fun cloudPayloadAndCollectorHonorV1ContractClampingAndHalfOpenWindows() {
        val db = VitaBridgeImportedHistoryDb.getInstance(app)
        val user = VitaBridgeCloudPayloadBuilder.UserContext(heightCm = 175, ageYears = 30)

        // 1. Payload allowlist & derived lean/water masses
        val rec = ImportedWeightRecord(
            timestampMs = LocalDate.of(2026, 6, 15).atTime(8, 30).atZone(zone).toInstant().toEpochMilli(),
            weightKg = 72.0f,
            bodyFatPct = 20.0f,
            muscleMassKg = 33.4f,
            waterPct = 55.0f,
            boneMassKg = 3.2f,
            visceralFat = 8.0f,
            bmrKcal = 1680,
            bmi = 23.5f,
            sourceVendor = ExportVendor.ZEPP_LIFE,
        )
        val cloud = VitaBridgeCloudPayloadBuilder.bodyCompositionFromImported(rec, zone, user)
        assertEquals(VitaBridgeCloudPayloadBuilder.TYPE_BODY_COMPOSITION, cloud.recordType)
        assertEquals("imported:weight:${rec.timestampMs}", cloud.recordKey)
        assertEquals("2026-06-15", cloud.localDate)
        assertEquals("imported_zepp_life", cloud.payload.getString("source"))
        assertFalse(cloud.payload.getBoolean("was_stabilized"))
        assertEquals(72.0, cloud.payload.getDouble("weight_kg"), 0.01)
        assertEquals(23.5, cloud.payload.getDouble("bmi"), 0.01)
        assertEquals(20.0, cloud.payload.getDouble("body_fat_percent"), 0.01)
        assertEquals(57.6, cloud.payload.getDouble("lean_body_mass_kg"), 0.01)
        assertEquals(33.4, cloud.payload.getDouble("muscle_mass_kg"), 0.01)
        assertEquals(55.0, cloud.payload.getDouble("body_water_percent"), 0.01)
        assertEquals(39.6, cloud.payload.getDouble("body_water_mass_kg"), 0.01)
        assertEquals(3.2, cloud.payload.getDouble("bone_mass_kg"), 0.01)
        assertEquals(1680, cloud.payload.getInt("bmr_kcal"))
        assertFalse("Must not emit calibration_waist_cm", cloud.payload.has("calibration_waist_cm"))
        assertFalse("Must not emit impedance_ohm", cloud.payload.has("impedance_ohm"))
        assertFalse("Must not emit visceral_fat", cloud.payload.has("visceral_fat"))

        // 2. Half-open window [startMs, endMs) & includeImported = false (CALIBRATION_BACKFILL)
        val startMs = LocalDate.of(2026, 6, 15).atStartOfDay(zone).toInstant().toEpochMilli()
        val endMs = LocalDate.of(2026, 6, 16).atStartOfDay(zone).toInstant().toEpochMilli()
        db.commitImport(
            batchId = "batch-cloud-win",
            vendor = ExportVendor.ZEPP_LIFE,
            fileName = "win.zip",
            fileSha256 = "sha-cloud-win",
            importedAtMs = System.currentTimeMillis(),
            zoneId = zone,
        ) { sink ->
            sink.onWeight(rec.copy(timestampMs = endMs - 1L))
            sink.onWeight(rec.copy(timestampMs = endMs)) // exactly at exclusive upper bound -> excluded!
            VendorParseReport(ExportVendor.ZEPP_LIFE, listOf("BODY/BODY.csv"))
        }
        val standardCollected = VitaBridgeCloudCollector.collectLocalBodyComposition(
            context = app,
            startMs = startMs,
            endMs = endMs,
            zoneId = zone,
            user = user,
            strict = false,
            includeImported = true,
        )
        assertEquals(1, standardCollected.size)
        assertEquals("imported:weight:${endMs - 1L}", standardCollected.single().recordKey)

        val calOnlyCollected = VitaBridgeCloudCollector.collectLocalBodyComposition(
            context = app,
            startMs = startMs,
            endMs = endMs,
            zoneId = zone,
            user = user,
            strict = false,
            includeImported = false,
        )
        assertTrue("CALIBRATION_BACKFILL must skip imported weights", calOnlyCollected.isEmpty())

        // 3. P1-2: findEarliestLocalDate clamps >10y spanning batch to floorMs instead of degrading to 1y!
        db.deleteAllForRestoreEmpty()
        val today = LocalDate.of(2026, 12, 15)
        val floor = today.minusYears(10) // 2016-12-15
        db.commitImport(
            batchId = "batch-12y",
            vendor = ExportVendor.ZEPP_LIFE,
            fileName = "span_2014_2026.zip",
            fileSha256 = "sha-span-12y",
            importedAtMs = System.currentTimeMillis(),
            zoneId = zone,
        ) { sink ->
            sink.onDailyActivity(ImportedDailyActivityRecord(localDate = "2014-03-01", steps = 5000, sourceVendor = ExportVendor.ZEPP_LIFE))
            sink.onDailyActivity(ImportedDailyActivityRecord(localDate = "2026-06-01", steps = 9000, sourceVendor = ExportVendor.ZEPP_LIFE))
            VendorParseReport(ExportVendor.ZEPP_LIFE, listOf("ACTIVITY/ACTIVITY.csv"))
        }
        assertEquals(
            "Batch spanning 2014..2026 must clamp RANGE_ALL start to 10-year floor",
            floor,
            VitaBridgeCloudCollector.resolveStartDate(VitaBridgeCloudBackfillWorker.RANGE_ALL, today, zone, app),
        )

        // Batch completely older than 10 years (2010..2012) must NOT force scanning 10 empty years -> fallback 1y
        db.deleteAllForRestoreEmpty()
        db.commitImport(
            batchId = "batch-ancient",
            vendor = ExportVendor.ZEPP_LIFE,
            fileName = "old_2010_2012.zip",
            fileSha256 = "sha-ancient",
            importedAtMs = System.currentTimeMillis(),
            zoneId = zone,
        ) { sink ->
            sink.onDailyActivity(ImportedDailyActivityRecord(localDate = "2010-05-01", steps = 4000, sourceVendor = ExportVendor.ZEPP_LIFE))
            sink.onDailyActivity(ImportedDailyActivityRecord(localDate = "2012-05-01", steps = 4200, sourceVendor = ExportVendor.ZEPP_LIFE))
            VendorParseReport(ExportVendor.ZEPP_LIFE, listOf("ACTIVITY/ACTIVITY.csv"))
        }
        assertEquals(
            "All-pre-floor batch must degrade to 1 year instead of scanning 10 empty years",
            today.minusDays(364),
            VitaBridgeCloudCollector.findEarliestLocalDate(today, zone, app),
        )
    }

    @Test
    fun zipBackupRoundTripAndManifestCompatibilityForImportedHistoryDb() {
        val db = VitaBridgeImportedHistoryDb.getInstance(app)
        db.commitImport(
            batchId = "batch-zip-1",
            vendor = ExportVendor.HUAWEI_HEALTH,
            fileName = "huawei.zip",
            fileSha256 = "sha-zip-1",
            importedAtMs = 1_780_000_000_000L,
            zoneId = zone,
        ) { sink ->
            sink.onDailyActivity(ImportedDailyActivityRecord(localDate = "2026-07-01", steps = 8888, sourceVendor = ExportVendor.HUAWEI_HEALTH))
            VendorParseReport(ExportVendor.HUAWEI_HEALTH, listOf("motion.json"))
        }

        // 1. Export full backup ZIP containing imported history DB
        val fullZip = tempFolder.newFile("full_with_imported.zip")
        ZipOutputStream(FileOutputStream(fullZip)).use { zos ->
            VitaBridgeZipBackupHelper.exportPrivateData(app, zos)
        }
        ZipFile(fullZip).use { zf ->
            assertNotNull("Backup ZIP must include imported history DB entry", zf.getEntry(VitaBridgeZipBackupHelper.IMPORTED_HISTORY_DB_ENTRY))
            val manifest = JSONObject(zf.getInputStream(zf.getEntry(VitaBridgeZipBackupHelper.MANIFEST_ENTRY)).bufferedReader().readText())
            assertEquals("Schema version must stay 1", 1, manifest.getInt("schemaVersion"))
            assertTrue(manifest.getBoolean(VitaBridgeZipBackupHelper.MANIFEST_KEY_IMPORTED_HISTORY_DB))
        }

        // Wipe and restore -> DB must come back intact
        db.deleteAllForRestoreEmpty()
        assertFalse(db.hasAnyData())
        val failed1 = mutableListOf<String>()
        ZipFile(fullZip).use { zf ->
            VitaBridgeZipBackupHelper.importPrivateData(app, zf, failed1)
        }
        assertTrue("Unexpected failures: $failed1", failed1.isEmpty())
        assertTrue(db.hasAnyData())
        assertEquals(8888, db.queryDailyActivity("2026-07-01", "2026-07-01").single().steps)

        // 2. Restore a newer backup with importedHistoryDb=false -> wipes local imported history DB
        val emptyBackupZip = tempFolder.newFile("empty_imported_false.zip")
        ZipOutputStream(FileOutputStream(emptyBackupZip)).use { zos ->
            zos.putNextEntry(ZipEntry(VitaBridgeZipBackupHelper.MANIFEST_ENTRY))
            zos.write(VitaBridgeZipBackupHelper.buildManifestJson(importedHistoryDb = false).toString(2).toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()
        }
        val failed2 = mutableListOf<String>()
        ZipFile(emptyBackupZip).use { zf ->
            VitaBridgeZipBackupHelper.importPrivateData(app, zf, failed2)
        }
        assertTrue(failed2.isEmpty())
        assertFalse("importedHistoryDb=false manifest must wipe local imported history", db.hasAnyData())

        // 3. Restore a backup with ONLY the DB entry (no manifest.json) -> still restores!
        val dbOnlyZip = tempFolder.newFile("db_only_no_manifest.zip")
        ZipFile(fullZip).use { src ->
            val dbBytes = src.getInputStream(src.getEntry(VitaBridgeZipBackupHelper.IMPORTED_HISTORY_DB_ENTRY)).readBytes()
            ZipOutputStream(FileOutputStream(dbOnlyZip)).use { zos ->
                zos.putNextEntry(ZipEntry(VitaBridgeZipBackupHelper.IMPORTED_HISTORY_DB_ENTRY))
                zos.write(dbBytes)
                zos.closeEntry()
            }
        }
        val failed3 = mutableListOf<String>()
        ZipFile(dbOnlyZip).use { zf ->
            VitaBridgeZipBackupHelper.importPrivateData(app, zf, failed3)
        }
        assertTrue(failed3.isEmpty())
        assertTrue(db.hasAnyData())
        assertEquals(8888, db.queryDailyActivity("2026-07-01", "2026-07-01").single().steps)

        // 4. Restore legacy backup (manifest without importedHistoryDb key) -> preserves existing local DB!
        val legacyZip = tempFolder.newFile("legacy_manifest_null.zip")
        val legacyManifest = JSONObject()
            .put("schemaVersion", 1)
            .put("includedDirs", org.json.JSONArray(VitaBridgeZipBackupHelper.WHITELIST_DIRS))
            .put("includedFiles", org.json.JSONArray(VitaBridgeZipBackupHelper.WHITELIST_FILES))
            .put("includedPrefs", org.json.JSONArray(VitaBridgeZipBackupHelper.WHITELIST_PREFS))
        ZipOutputStream(FileOutputStream(legacyZip)).use { zos ->
            zos.putNextEntry(ZipEntry(VitaBridgeZipBackupHelper.MANIFEST_ENTRY))
            zos.write(legacyManifest.toString(2).toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()
        }
        val failed4 = mutableListOf<String>()
        ZipFile(legacyZip).use { zf ->
            VitaBridgeZipBackupHelper.importPrivateData(app, zf, failed4)
        }
        assertTrue(failed4.isEmpty())
        assertTrue("Legacy backup without importedHistoryDb key must preserve local imported history", db.hasAnyData())

        // 5. Manifest declares importedHistoryDb=true but DB entry is missing -> recorded in failedFiles
        val brokenManifestZip = tempFolder.newFile("missing_db_entry.zip")
        ZipOutputStream(FileOutputStream(brokenManifestZip)).use { zos ->
            zos.putNextEntry(ZipEntry(VitaBridgeZipBackupHelper.MANIFEST_ENTRY))
            zos.write(VitaBridgeZipBackupHelper.buildManifestJson(importedHistoryDb = true).toString(2).toByteArray(StandardCharsets.UTF_8))
            zos.closeEntry()
        }
        val failed5 = mutableListOf<String>()
        ZipFile(brokenManifestZip).use { zf ->
            VitaBridgeZipBackupHelper.importPrivateData(app, zf, failed5)
        }
        assertTrue(VitaBridgeZipBackupHelper.IMPORTED_HISTORY_DB_ENTRY in failed5)
    }

    @Test
    fun weightDetailActivityExcludesImportedWeightsFromImpedanceCalibrationAndRendersSafely() {
        val controller = Robolectric.buildActivity(VitaBridgeWeightDetailActivity::class.java).setup()
        val activity = controller.get()
        val imported = ImportedWeightRecord(
            timestampMs = System.currentTimeMillis() - 60_000L,
            weightKg = 70.4f,
            bodyFatPct = 18.0f,
            visceralFat = 6.0f,
            bmi = 22.4f,
            sourceVendor = ExportVendor.ZEPP_LIFE,
        )
        activity.setItemsForTest(
            listOf(
                VitaBridgeWeightDetailActivity.WeightItem(
                    device = null,
                    sample = null,
                    composition = null,
                    importedRecord = imported,
                ),
            ),
        )
        assertFalse(
            "Imported weight records must never qualify for hardware impedance calibration",
            activity.hasCalibrationEligibleSample(),
        )
        assertEquals(1, activity.latestContainer.childCount)
    }

    @Test
    fun emptyArchiveProducesZeroCountPreviewAndThrowsEmptyImportException() {
        val db = VitaBridgeImportedHistoryDb.getInstance(app)
        val zipFile = File(tempFolder.root, "empty_zepp.zip")
        val headerOnlyCsv = "date,steps,distance,calories\n".toByteArray(StandardCharsets.UTF_8)
        Zip4jFile(zipFile).use { zf ->
            zf.addStream(
                ByteArrayInputStream(headerOnlyCsv),
                ZipParameters().apply { fileNameInZip = "ACTIVITY/ACTIVITY_20260601.csv" },
            )
        }
        val sha = VendorExportTempStaging.computeSha256(zipFile)
        val preview = VendorExportMigrationEngine.preview(zipFile, sha, db, zoneId = zone)
        assertEquals(0, preview.totalRecordCount)

        var threwEmpty = false
        try {
            VendorExportMigrationEngine.import(zipFile, zipFile.name, sha, db, zoneId = zone)
        } catch (_: EmptyImportException) {
            threwEmpty = true
        }
        assertTrue("Importing zero-record archive must throw EmptyImportException", threwEmpty)
    }

    @Test
    fun miFitnessZipWorkoutsIntegrateWithAssemblerCloudAndBatchUpgradeAndUndo() = runBlocking {
        val db = VitaBridgeImportedHistoryDb.getInstance(app)
        val day = LocalDate.now(zone).minusDays(2)
        val runStartSec = day.atTime(7, 30).atZone(zone).toEpochSecond()
        val runEndSec = runStartSec + 1800L
        val zipFile = File(tempFolder.root, "mi_fitness_with_workouts.zip")

        val fitnessCsv = """
            Uid,Sid,Key,Time,Value,UpdateTime
            1,watch1,steps,$runStartSec,"{""time"":$runStartSec,""steps"":6200,""distance"":4600,""calories"":230,""timezone"":0}",100
        """.trimIndent().toByteArray(StandardCharsets.UTF_8)
        val sportCsv = """
            Uid,Sid,Key,Time,Category,Value,UpdateTime
            1,watch1,outdoor_running,$runStartSec,running,"{""start_time"":$runStartSec,""end_time"":$runEndSec,""duration"":1800,""distance"":5200,""calories"":340,""avg_hrm"":151,""max_hrm"":176,""rise_height"":38.0,""avg_step_freq"":174}",200
        """.trimIndent().toByteArray(StandardCharsets.UTF_8)

        Zip4jFile(zipFile).use { zf ->
            zf.addStream(
                ByteArrayInputStream(fitnessCsv),
                ZipParameters().apply { fileNameInZip = "20261215_1_MiFitness_hlth_center_fitness_data.csv" },
            )
            zf.addStream(
                ByteArrayInputStream(sportCsv),
                ZipParameters().apply { fileNameInZip = "20261215_1_MiFitness_hlth_center_sport_record.csv" },
            )
        }
        val sha = VendorExportTempStaging.computeSha256(zipFile)

        // 1. Simulate a pre-v0.2.1 batch with the SAME sha256 and 0 workouts -> preview must offer upgrade!
        db.commitImport(
            batchId = "legacy-v020-batch",
            vendor = ExportVendor.MI_FITNESS,
            fileName = zipFile.name,
            fileSha256 = sha,
            importedAtMs = System.currentTimeMillis() - 60_000L,
            zoneId = zone,
        ) { sink ->
            sink.onDailyActivity(
                ImportedDailyActivityRecord(
                    localDate = day.toString(),
                    steps = 6200,
                    sourceVendor = ExportVendor.MI_FITNESS,
                ),
            )
            VendorParseReport(ExportVendor.MI_FITNESS, listOf("20261215_1_MiFitness_hlth_center_fitness_data.csv"))
        }

        val upgradePreview = VendorExportMigrationEngine.preview(zipFile, sha, db, zoneId = zone)
        assertEquals(1, upgradePreview.workoutCount)
        assertEquals("legacy-v020-batch", upgradePreview.alreadyImportedBatchId)
        assertTrue("Existing batch with 0 workouts must be marked upgradable", upgradePreview.existingBatchCanUpgrade)

        // 2. Upgrade atomically via replaceBatchId -> workouts appear in VitaBridgeWorkoutAssembler & CloudCollector
        val upgraded = VendorExportMigrationEngine.import(
            zipFile = zipFile,
            fileName = zipFile.name,
            fileSha256 = sha,
            db = db,
            zoneId = zone,
            replaceBatchId = upgradePreview.alreadyImportedBatchId,
        )
        assertEquals(1, upgraded.workoutCount)

        val previewAfterUpgrade = VendorExportMigrationEngine.preview(zipFile, sha, db, zoneId = zone)
        assertFalse("Already-upgraded identical batch must not re-trigger upgrade", previewAfterUpgrade.existingBatchCanUpgrade)

        val loaded = VitaBridgeWorkoutAssembler.loadUnifiedWorkouts(
            context = app,
            zoneId = zone,
            dateRange = day..day,
        )
        assertEquals(1, loaded.workouts.size)
        val wo = loaded.workouts.single()
        assertEquals(WorkoutCategory.RUNNING, wo.category)
        assertEquals(5200.0, wo.distanceMeters!!, 0.1)
        assertEquals(340, wo.activeCaloriesKcal)
        assertEquals(151, wo.avgHeartRate)
        assertEquals(176, wo.maxHeartRate)
        assertEquals(174, wo.avgCadenceSpm)
        assertEquals(38.0, wo.elevationGainMeters!!, 0.1)
        assertNull(wo.importedTrackPath)
        assertTrue(wo.sourcePackage!!.startsWith(VitaBridgeWorkoutAssembler.VENDOR_MIGRATION_SOURCE_PREFIX))

        // 3. Hardware priority check: overlapping local DB workout suppresses vendor-migrated duplicate
        val localRaw = WorkoutRawItem(
            id = "local_99",
            title = "Outdoor Running",
            category = WorkoutCategory.RUNNING,
            startTimeMs = runStartSec * 1000L,
            endTimeMs = runEndSec * 1000L,
            sourcePackage = app.packageName,
            sourceLabel = "Xiaomi Band",
            isLocalDb = true,
            localSummaryId = 99L,
            activeCaloriesKcal = 350,
            distanceMeters = 5250.0,
        )
        val migratedRaw = WorkoutRawItem(
            id = wo.id,
            title = wo.title,
            category = wo.category,
            startTimeMs = wo.startTimeMs,
            endTimeMs = wo.endTimeMs,
            sourcePackage = wo.sourcePackage,
            sourceLabel = wo.sourceLabel,
            isLocalDb = false,
            activeCaloriesKcal = wo.activeCaloriesKcal,
            distanceMeters = wo.distanceMeters,
        )
        val deduped = VitaBridgeWorkoutAssembler.assemble(
            localItems = listOf(localRaw),
            hcItems = emptyList(),
            hrPoints = emptyList(),
            zoneId = zone,
            weekReferenceDate = day,
            vendorMigratedItems = listOf(migratedRaw),
        )
        assertEquals(1, deduped.workouts.size)
        assertTrue(deduped.workouts.single().isLocalDb)
        assertEquals(1, deduped.workouts.single().mergedSourceCount)

        // 4. Cloud collector serializes imported workout into standard /v1/ exercise_session payload
        val cloudRecords = VitaBridgeCloudCollector.collectSlice(
            context = app,
            startDate = day,
            endDate = day,
            zoneId = zone,
            user = VitaBridgeCloudPayloadBuilder.UserContext(ageYears = 30),
            includeHealthConnect = false,
            includeHighResSeries = false,
            includeTrackDetails = false,
        )
        val cloudWorkout = cloudRecords.firstOrNull { it.recordType == VitaBridgeCloudPayloadBuilder.TYPE_EXERCISE_SESSION }
        assertNotNull("Cloud collector must include migrated workouts", cloudWorkout)
        assertEquals("running", cloudWorkout!!.payload.getString("category"))
        assertEquals(340, cloudWorkout.payload.getInt("active_calories_kcal"))
        assertEquals(151, cloudWorkout.payload.getInt("avg_heart_rate"))
        assertFalse(cloudWorkout.payload.getBoolean("has_gps_route_locally"))

        // 5. Batch undo cleanly removes migrated workouts
        assertNotNull(db.deleteBatch(upgraded.batchId))
        val afterUndo = VitaBridgeWorkoutAssembler.loadUnifiedWorkouts(
            context = app,
            zoneId = zone,
            dateRange = day..day,
        )
        assertTrue(afterUndo.workouts.isEmpty())
    }

    private fun readStrings(xmlFile: File): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(xmlFile)
        val nodes = doc.getElementsByTagName("string")
        val map = LinkedHashMap<String, String>()
        for (i in 0 until nodes.length) {
            val el = nodes.item(i) as Element
            map[el.getAttribute("name")] = el.textContent
        }
        return map
    }

    private fun locateRepoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            if (File(dir, "app/src/main/java").isDirectory && File(dir, "settings.gradle.kts").isFile) return dir
            dir = dir.parentFile
        }
        throw IllegalStateException("Could not locate repo root from ${System.getProperty("user.dir")}")
    }
}
