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
import android.database.sqlite.SQLiteDatabase
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.ZipParameters
import nodomain.freeyourgadget.gadgetbridge.test.GBTestApplication
import nodomain.freeyourgadget.gadgetbridge.vitabridge.WorkoutCategory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneOffset
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = GBTestApplication::class)
class VitaBridgeImportedHistoryDbAndArbiterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var context: Context
    private val openedDbs = mutableListOf<VitaBridgeImportedHistoryDb>()
    private val utc = ZoneOffset.UTC

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
    }

    @After
    fun tearDown() {
        for (db in openedDbs) {
            db.deleteAllForRestoreEmpty()
            db.close()
        }
        openedDbs.clear()
    }

    private fun newIsolatedDb(suffix: String = UUID.randomUUID().toString().take(8)): VitaBridgeImportedHistoryDb {
        val db = VitaBridgeImportedHistoryDb(context, "test_vb_imported_$suffix.db")
        openedDbs.add(db)
        return db
    }

    @Test
    fun `hasAnyData does not create database file and isolates caches per DB instance`() {
        val dbA = newIsolatedDb("iso_a")
        val dbB = newIsolatedDb("iso_b")

        assertFalse(dbA.databaseFile().exists())
        assertFalse(dbA.hasAnyData())
        assertFalse(dbA.databaseFile().exists()) // MUST NOT create DB file on read!

        assertFalse(dbB.hasAnyData())
        assertFalse(dbB.databaseFile().exists())

        dbA.commitImport(
            batchId = "batch-a",
            vendor = ExportVendor.ZEPP_LIFE,
            fileName = "a.zip",
            fileSha256 = "sha-a",
            importedAtMs = 1_000L,
            zoneId = utc
        ) { sink ->
            sink.onDailyActivity(
                ImportedDailyActivityRecord(localDate = "2026-06-01", steps = 5000, sourceVendor = ExportVendor.ZEPP_LIFE)
            )
            VendorParseReport(ExportVendor.ZEPP_LIFE, listOf("ACTIVITY_1.csv"))
        }

        assertTrue(dbA.hasAnyData())
        assertFalse(dbB.hasAnyData())
        assertFalse(dbB.databaseFile().exists())
    }

    @Test
    fun `empty import and mid-parse exception roll back cleanly without leaving empty batches, and intra-batch duplicates succeed via INSERT OR REPLACE`() {
        val db = newIsolatedDb("tx")

        // 1. Empty import rolls back
        try {
            db.commitImport(
                batchId = "empty-batch",
                vendor = ExportVendor.MI_FITNESS,
                fileName = "empty.zip",
                fileSha256 = "sha-empty",
                importedAtMs = 1_000L,
                zoneId = utc
            ) { _ ->
                VendorParseReport(ExportVendor.MI_FITNESS, emptyList())
            }
            fail("Expected EmptyImportException")
        } catch (_: EmptyImportException) {
            // expected
        }
        assertFalse(db.hasAnyData())
        assertTrue(db.listBatches().isEmpty())

        // 2. Exception mid-parse rolls back atomically
        try {
            db.commitImport(
                batchId = "boom-batch",
                vendor = ExportVendor.MI_FITNESS,
                fileName = "boom.zip",
                fileSha256 = "sha-boom",
                importedAtMs = 2_000L,
                zoneId = utc
            ) { sink ->
                sink.onDailyActivity(
                    ImportedDailyActivityRecord(localDate = "2026-06-01", steps = 4000, sourceVendor = ExportVendor.MI_FITNESS)
                )
                throw IllegalStateException("simulated mid-stream failure")
            }
            fail("Expected IllegalStateException")
        } catch (_: IllegalStateException) {
            // expected
        }
        assertFalse(db.hasAnyData())
        assertTrue(db.queryDailyActivity("2026-01-01", "2026-12-31").isEmpty())

        // 3. Reviewer #4a: Intra-batch duplicate rows succeed via INSERT OR REPLACE and keep exact counts
        val ts = Instant.parse("2026-06-01T08:00:00Z").toEpochMilli()
        val summary = db.commitImport(
            batchId = "dup-inner-batch",
            vendor = ExportVendor.MI_FITNESS,
            fileName = "dup_inner.zip",
            fileSha256 = "sha-dup-inner",
            importedAtMs = 3_000L,
            zoneId = utc
        ) { sink ->
            sink.onDailyActivity(
                ImportedDailyActivityRecord(localDate = "2026-06-01", steps = 4000, sourceVendor = ExportVendor.MI_FITNESS)
            )
            sink.onDailyActivity(
                ImportedDailyActivityRecord(localDate = "2026-06-01", steps = 4500, sourceVendor = ExportVendor.MI_FITNESS)
            )
            sink.onWeight(
                ImportedWeightRecord(timestampMs = ts, weightKg = 70.0f, sourceVendor = ExportVendor.MI_FITNESS)
            )
            sink.onWeight(
                ImportedWeightRecord(timestampMs = ts, weightKg = 70.2f, sourceVendor = ExportVendor.MI_FITNESS)
            )
            VendorParseReport(ExportVendor.MI_FITNESS, listOf("hlth_center_fitness_data.csv"))
        }
        assertEquals(1, summary.dailyActivityCount)
        assertEquals(1, summary.weightCount)
        assertEquals(4500, db.queryDailyActivity("2026-06-01", "2026-06-01").single().steps)
        assertEquals(70.2f, db.queryWeights(ts, ts).single().weightKg, 0.01f)

        // 4. Duplicate fileSha256 rejected
        try {
            db.commitImport(
                batchId = "dup-sha-batch",
                vendor = ExportVendor.MI_FITNESS,
                fileName = "dup_inner_copy.zip",
                fileSha256 = "sha-dup-inner",
                importedAtMs = 4_000L,
                zoneId = utc
            ) { sink ->
                sink.onDailyActivity(
                    ImportedDailyActivityRecord(localDate = "2026-06-02", steps = 1000, sourceVendor = ExportVendor.MI_FITNESS)
                )
                VendorParseReport(ExportVendor.MI_FITNESS, emptyList())
            }
            fail("Expected DuplicateImportException")
        } catch (e: DuplicateImportException) {
            assertEquals("dup-inner-batch", e.existingBatchId)
        }
    }

    @Test
    fun `overlapping two-batch snapshot isolation preserves new batch when deleting old batch and rolls back cleanly when deleting new batch`() {
        val db = newIsolatedDb("overlap")
        val wTs = Instant.parse("2026-02-10T08:00:00Z").toEpochMilli()
        val sleepStart = Instant.parse("2026-02-09T23:00:00Z").toEpochMilli()
        val sleepEnd = Instant.parse("2026-02-10T06:30:00Z").toEpochMilli()
        val ptTs = Instant.parse("2026-02-10T09:00:00Z").toEpochMilli()

        fun seedOldBatch(batchId: String = "batch-jan", sha: String = "sha-jan") {
            db.commitImport(
                batchId = batchId,
                vendor = ExportVendor.MI_FITNESS,
                fileName = "jan.zip",
                fileSha256 = sha,
                importedAtMs = 10_000L,
                zoneId = utc
            ) { sink ->
                sink.onWeight(ImportedWeightRecord(timestampMs = wTs, weightKg = 72.0f, sourceVendor = ExportVendor.MI_FITNESS))
                sink.onDailyActivity(ImportedDailyActivityRecord(localDate = "2026-02-10", steps = 6000, sourceVendor = ExportVendor.MI_FITNESS))
                sink.onSleep(
                    ImportedSleepRecord(
                        localDate = "2026-02-10",
                        startMs = sleepStart,
                        endMs = sleepEnd,
                        isNap = false,
                        totalMinutes = 420,
                        deepMinutes = 90,
                        lightMinutes = 250,
                        remMinutes = 80,
                        awakeMinutes = 30,
                        stages = listOf(ImportedSleepStage(ImportedSleepStage.STAGE_DEEP, sleepStart, sleepStart + 3600_000L)),
                        sourceVendor = ExportVendor.MI_FITNESS
                    )
                )
                sink.onVitalDaily(
                    ImportedVitalDailyRecord(
                        localDate = "2026-02-10",
                        metric = ImportedVitalMetric.HEART_RATE,
                        avgValue = 68f,
                        minValue = 55,
                        maxValue = 110,
                        latestValue = 70,
                        latestTimestampMs = ptTs,
                        sampleCount = 10,
                        sourceVendor = ExportVendor.MI_FITNESS
                    )
                )
                sink.onVitalPoint(
                    ImportedVitalPointRecord(
                        localDate = "2026-02-10",
                        metric = ImportedVitalMetric.HEART_RATE,
                        timestampMs = ptTs,
                        value = 68,
                        sourceVendor = ExportVendor.MI_FITNESS
                    )
                )
                VendorParseReport(ExportVendor.MI_FITNESS, listOf("jan.csv"))
            }
        }

        fun seedNewBatch(batchId: String = "batch-jun", sha: String = "sha-jun") {
            db.commitImport(
                batchId = batchId,
                vendor = ExportVendor.MI_FITNESS,
                fileName = "jun.zip",
                fileSha256 = sha,
                importedAtMs = 20_000L,
                zoneId = utc
            ) { sink ->
                sink.onWeight(ImportedWeightRecord(timestampMs = wTs, weightKg = 71.5f, sourceVendor = ExportVendor.MI_FITNESS))
                sink.onDailyActivity(ImportedDailyActivityRecord(localDate = "2026-02-10", steps = 6500, sourceVendor = ExportVendor.MI_FITNESS))
                sink.onDailyActivity(ImportedDailyActivityRecord(localDate = "2026-06-01", steps = 9000, sourceVendor = ExportVendor.MI_FITNESS))
                sink.onSleep(
                    ImportedSleepRecord(
                        localDate = "2026-02-10",
                        startMs = sleepStart,
                        endMs = sleepEnd,
                        isNap = false,
                        totalMinutes = 435,
                        deepMinutes = 100,
                        lightMinutes = 250,
                        remMinutes = 85,
                        awakeMinutes = 15,
                        stages = listOf(ImportedSleepStage(ImportedSleepStage.STAGE_DEEP, sleepStart, sleepStart + 3600_000L)),
                        sourceVendor = ExportVendor.MI_FITNESS
                    )
                )
                sink.onVitalDaily(
                    ImportedVitalDailyRecord(
                        localDate = "2026-02-10",
                        metric = ImportedVitalMetric.HEART_RATE,
                        avgValue = 66f,
                        minValue = 54,
                        maxValue = 108,
                        latestValue = 69,
                        latestTimestampMs = ptTs,
                        sampleCount = 12,
                        sourceVendor = ExportVendor.MI_FITNESS
                    )
                )
                sink.onVitalPoint(
                    ImportedVitalPointRecord(
                        localDate = "2026-02-10",
                        metric = ImportedVitalMetric.HEART_RATE,
                        timestampMs = ptTs,
                        value = 66,
                        sourceVendor = ExportVendor.MI_FITNESS
                    )
                )
                VendorParseReport(ExportVendor.MI_FITNESS, listOf("jun.csv"))
            }
        }

        // Scenario A: Import old + new overlapping -> delete OLD -> NEW remains 100% intact across all 5 child tables
        seedOldBatch()
        val overlaps = db.findOverlappingBatches(ExportVendor.MI_FITNESS, "2026-02-01", "2026-06-01")
        assertEquals(1, overlaps.size)
        assertEquals("batch-jan", overlaps[0].batchId)
        seedNewBatch()

        // Close & reopen helper to verify FK constraints stay enabled after connection reopen
        db.close()

        val deletedOld = db.deleteBatch("batch-jan")
        assertNotNull(deletedOld)
        assertEquals("batch-jan", deletedOld!!.batchId)
        assertEquals(1, db.listBatches().size)
        assertEquals(1, db.queryWeights(wTs - 1000, wTs + 1000).size)
        assertEquals(71.5f, db.queryWeights(wTs - 1000, wTs + 1000).single().weightKg, 0.01f)
        assertEquals(6500, db.queryDailyActivity("2026-02-10", "2026-02-10").single().steps)
        assertEquals(435, db.querySleep("2026-02-10", "2026-02-10").single().totalMinutes)
        assertEquals(66f, db.queryVitalDaily("2026-02-10", "2026-02-10", ImportedVitalMetric.HEART_RATE).single().avgValue, 0.01f)
        assertEquals(66, db.queryVitalPoints(ImportedVitalMetric.HEART_RATE, "2026-02-10").single().value)

        // Scenario B: Re-seed old + delete NEW -> lossless rollback to OLD across all 5 child tables!
        seedOldBatch(batchId = "batch-jan-2", sha = "sha-jan-2")
        val deletedNew = db.deleteBatch("batch-jun")
        assertNotNull(deletedNew)
        assertEquals("batch-jun", deletedNew!!.batchId)
        assertEquals(72.0f, db.queryWeights(wTs - 1000, wTs + 1000).single().weightKg, 0.01f)
        assertEquals(6000, db.queryDailyActivity("2026-02-10", "2026-02-10").single().steps)
        assertTrue(db.queryDailyActivity("2026-06-01", "2026-06-01").isEmpty())
        assertEquals(420, db.querySleep("2026-02-10", "2026-02-10").single().totalMinutes)
        assertEquals(68f, db.queryVitalDaily("2026-02-10", "2026-02-10", ImportedVitalMetric.HEART_RATE).single().avgValue, 0.01f)
        assertEquals(68, db.queryVitalPoints(ImportedVitalMetric.HEART_RATE, "2026-02-10").single().value)
    }

    @Test
    fun `backup export checkpoints WAL, restore validates integrity and schema version, and deleteAllForRestoreEmpty wipes cleanly`() {
        val srcDb = newIsolatedDb("backup_src")
        val dstDb = newIsolatedDb("backup_dst")

        // Export on non-existent DB returns false
        assertFalse(srcDb.exportForBackup(ByteArrayOutputStream()))

        val wTs = Instant.parse("2026-05-15T07:30:00Z").toEpochMilli()
        srcDb.commitImport(
            batchId = "b-backup",
            vendor = ExportVendor.HUAWEI_HEALTH,
            fileName = "huawei.zip",
            fileSha256 = "sha-huawei",
            importedAtMs = 50_000L,
            zoneId = utc
        ) { sink ->
            sink.onWeight(ImportedWeightRecord(timestampMs = wTs, weightKg = 69.8f, bodyFatPct = 17.5f, sourceVendor = ExportVendor.HUAWEI_HEALTH))
            sink.onDailyActivity(ImportedDailyActivityRecord(localDate = "2026-05-15", steps = 11200, activeKcal = 420, sourceVendor = ExportVendor.HUAWEI_HEALTH))
            VendorParseReport(ExportVendor.HUAWEI_HEALTH, listOf("health detail data.json"))
        }

        val baos = ByteArrayOutputStream()
        assertTrue(srcDb.exportForBackup(baos))
        val backupBytes = baos.toByteArray()
        assertTrue(backupBytes.isNotEmpty())

        // Restore into fresh dstDb
        dstDb.importFromBackup(ByteArrayInputStream(backupBytes))
        assertTrue(dstDb.hasAnyData())
        assertEquals(1, dstDb.listBatches().size)
        assertEquals(69.8f, dstDb.queryEarliestWeight()!!.weightKg, 0.01f)
        assertEquals(11200, dstDb.queryDailyActivity("2026-05-15", "2026-05-15").single().steps)

        // Corrupted stream rejected without harming dstDb
        try {
            dstDb.importFromBackup(ByteArrayInputStream("not a valid sqlite database".toByteArray()))
            fail("Expected IOException for corrupted backup")
        } catch (_: Exception) {
            // expected
        }
        assertTrue(dstDb.hasAnyData())
        assertEquals(11200, dstDb.queryDailyActivity("2026-05-15", "2026-05-15").single().steps)

        // Reviewer #4b: Backup DB with future schema version > SCHEMA_VERSION rejected without harming dstDb
        val futureDbFile = File(tempFolder.root, "future_schema.db")
        SQLiteDatabase.openOrCreateDatabase(futureDbFile, null).use { futureDb ->
            futureDb.execSQL("CREATE TABLE import_batches (batch_id TEXT PRIMARY KEY)")
            futureDb.version = VitaBridgeImportedHistoryDb.SCHEMA_VERSION + 5
        }
        try {
            dstDb.importFromBackup(ByteArrayInputStream(futureDbFile.readBytes()))
            fail("Expected IOException for future schema version")
        } catch (e: IOException) {
            assertTrue(e.message.orEmpty().contains("version"))
        }
        assertEquals(11200, dstDb.queryDailyActivity("2026-05-15", "2026-05-15").single().steps)

        // deleteAllForRestoreEmpty removes DB and flips hasAnyData() to false
        dstDb.deleteAllForRestoreEmpty()
        assertFalse(dstDb.hasAnyData())
        assertFalse(dstDb.databaseFile().exists())
    }

    @Test
    fun `Item 2B query contract supports weight queries, earliestLocalDate, vitalDaily null metric, vitalPointsRange, and sleep stage codec`() {
        val db = newIsolatedDb("queries")
        val w1 = Instant.parse("2025-11-01T08:00:00Z").toEpochMilli()
        val w2 = Instant.parse("2026-01-10T08:00:00Z").toEpochMilli()
        val w3 = Instant.parse("2026-03-20T08:00:00Z").toEpochMilli()
        val sStart = Instant.parse("2026-01-10T23:00:00Z").toEpochMilli()
        val sEnd = Instant.parse("2026-01-11T06:00:00Z").toEpochMilli()
        val p1 = Instant.parse("2026-01-10T10:00:00Z").toEpochMilli()
        val p2 = Instant.parse("2026-01-11T10:00:00Z").toEpochMilli()

        // Create 310 stages to confirm 300-stage cap in SleepStagesCodec
        val manyStages = (0 until 310).map { i ->
            ImportedSleepStage(
                stage = if (i % 2 == 0) ImportedSleepStage.STAGE_LIGHT else ImportedSleepStage.STAGE_DEEP,
                startMs = sStart + i * 60_000L,
                endMs = sStart + (i + 1) * 60_000L
            )
        }

        db.commitImport(
            batchId = "b-q",
            vendor = ExportVendor.ZEPP_LIFE,
            fileName = "q.zip",
            fileSha256 = "sha-q",
            importedAtMs = 1_000L,
            zoneId = utc
        ) { sink ->
            sink.onWeight(ImportedWeightRecord(timestampMs = w1, weightKg = 74.0f, sourceVendor = ExportVendor.ZEPP_LIFE))
            sink.onWeight(ImportedWeightRecord(timestampMs = w2, weightKg = 72.5f, sourceVendor = ExportVendor.ZEPP_LIFE))
            sink.onWeight(ImportedWeightRecord(timestampMs = w3, weightKg = 71.0f, sourceVendor = ExportVendor.ZEPP_LIFE))
            sink.onSleep(
                ImportedSleepRecord(
                    localDate = "2026-01-11",
                    startMs = sStart,
                    endMs = sEnd,
                    isNap = false,
                    totalMinutes = 400,
                    deepMinutes = 100,
                    lightMinutes = 220,
                    remMinutes = 80,
                    awakeMinutes = 20,
                    stages = manyStages,
                    sourceVendor = ExportVendor.ZEPP_LIFE
                )
            )
            sink.onVitalDaily(
                ImportedVitalDailyRecord(
                    localDate = "2026-01-10",
                    metric = ImportedVitalMetric.HEART_RATE,
                    avgValue = 70f,
                    minValue = 58,
                    maxValue = 115,
                    latestValue = 72,
                    latestTimestampMs = p1,
                    sampleCount = 40,
                    sourceVendor = ExportVendor.ZEPP_LIFE
                )
            )
            sink.onVitalDaily(
                ImportedVitalDailyRecord(
                    localDate = "2026-01-10",
                    metric = ImportedVitalMetric.SPO2,
                    avgValue = 98f,
                    minValue = 96,
                    maxValue = 99,
                    latestValue = 98,
                    latestTimestampMs = p1,
                    sampleCount = 10,
                    sourceVendor = ExportVendor.ZEPP_LIFE
                )
            )
            sink.onVitalPoint(
                ImportedVitalPointRecord(
                    localDate = "2026-01-10",
                    metric = ImportedVitalMetric.HEART_RATE,
                    timestampMs = p1,
                    value = 72,
                    sourceVendor = ExportVendor.ZEPP_LIFE
                )
            )
            sink.onVitalPoint(
                ImportedVitalPointRecord(
                    localDate = "2026-01-11",
                    metric = ImportedVitalMetric.HEART_RATE,
                    timestampMs = p2,
                    value = 69,
                    sourceVendor = ExportVendor.ZEPP_LIFE
                )
            )
            VendorParseReport(ExportVendor.ZEPP_LIFE, listOf("BODY.csv"))
        }

        assertEquals(74.0f, db.queryEarliestWeight()!!.weightKg, 0.01f)
        assertEquals(72.5f, db.queryLatestWeightBefore(w2 + 10_000L)!!.weightKg, 0.01f)
        assertNull(db.queryLatestWeightBefore(w1 - 1L))
        assertEquals("2025-11-01", db.earliestLocalDate(utc))

        // queryVitalDaily(metric = null) returns ALL metrics in range
        val allVitals = db.queryVitalDaily("2026-01-01", "2026-01-31", metric = null)
        assertEquals(2, allVitals.size)
        assertEquals(setOf(ImportedVitalMetric.HEART_RATE, ImportedVitalMetric.SPO2), allVitals.map { it.metric }.toSet())

        // queryVitalPointsRange returns multi-day points in order
        val rangePts = db.queryVitalPointsRange(ImportedVitalMetric.HEART_RATE, "2026-01-10", "2026-01-11")
        assertEquals(2, rangePts.size)
        assertEquals(72, rangePts[0].value)
        assertEquals(69, rangePts[1].value)

        // Sleep stages decoded intact and capped at 300
        val sleep = db.querySleep("2026-01-11", "2026-01-11").single()
        assertEquals(300, sleep.stages.size)
        assertEquals(ImportedSleepStage.STAGE_LIGHT, sleep.stages[0].stage)
        assertEquals(ImportedSleepStage.STAGE_DEEP, sleep.stages[1].stage)
    }

    @Test
    fun `arbiter enforces hardware priority, latest batch wins, same-day main sleep plus all naps retention, and plus-minus 2 minute weight dedup`() {
        // 1. Daily activity: hardware wins on 2026-06-01; latest imported batch wins on 2026-06-02
        val actFallback = VitaBridgeImportedHistoryArbiter.selectDailyActivityFallback(
            hardwareValidDates = setOf("2026-06-01"),
            importedRecords = listOf(
                ImportedDailyActivityRecord(batchId = "old", importedAtMs = 100L, localDate = "2026-06-01", steps = 9999, sourceVendor = ExportVendor.ZEPP_LIFE),
                ImportedDailyActivityRecord(batchId = "old", importedAtMs = 100L, localDate = "2026-06-02", steps = 5000, sourceVendor = ExportVendor.ZEPP_LIFE),
                ImportedDailyActivityRecord(batchId = "new", importedAtMs = 200L, localDate = "2026-06-02", steps = 5400, sourceVendor = ExportVendor.ZEPP_LIFE)
            )
        )
        assertFalse(actFallback.containsKey("2026-06-01"))
        assertEquals(5400, actFallback["2026-06-02"]!!.steps)

        // 2. Daily sleep: preserves MAIN sleep + ALL naps from the winning batch (never collapses to 1!)
        val sleepFallback = VitaBridgeImportedHistoryArbiter.selectSleepFallbackByDate(
            hardwareSleepDates = setOf("2026-06-01"),
            importedRecords = listOf(
                ImportedSleepRecord(batchId = "new", importedAtMs = 200L, localDate = "2026-06-01", startMs = 1000, endMs = 2000, isNap = false, totalMinutes = 400, deepMinutes = 100, lightMinutes = 220, remMinutes = 80, awakeMinutes = 10, sourceVendor = ExportVendor.MI_FITNESS),
                // Day 2 has old batch main sleep + new batch main sleep + 2 naps
                ImportedSleepRecord(batchId = "old", importedAtMs = 100L, localDate = "2026-06-02", startMs = 1000, endMs = 5000, isNap = false, totalMinutes = 380, deepMinutes = 80, lightMinutes = 220, remMinutes = 80, awakeMinutes = 10, sourceVendor = ExportVendor.MI_FITNESS),
                ImportedSleepRecord(batchId = "new", importedAtMs = 200L, localDate = "2026-06-02", startMs = 1000, endMs = 5000, isNap = false, totalMinutes = 410, deepMinutes = 100, lightMinutes = 230, remMinutes = 80, awakeMinutes = 10, sourceVendor = ExportVendor.MI_FITNESS),
                ImportedSleepRecord(batchId = "new", importedAtMs = 200L, localDate = "2026-06-02", startMs = 8000, endMs = 9000, isNap = true, totalMinutes = 30, deepMinutes = 0, lightMinutes = 30, remMinutes = 0, awakeMinutes = 0, sourceVendor = ExportVendor.MI_FITNESS),
                ImportedSleepRecord(batchId = "new", importedAtMs = 200L, localDate = "2026-06-02", startMs = 11000, endMs = 12000, isNap = true, totalMinutes = 20, deepMinutes = 0, lightMinutes = 20, remMinutes = 0, awakeMinutes = 0, sourceVendor = ExportVendor.MI_FITNESS)
            )
        )
        assertFalse(sleepFallback.containsKey("2026-06-01"))
        val jun2Sessions = sleepFallback["2026-06-02"]!!
        assertEquals(3, jun2Sessions.size)
        assertFalse(jun2Sessions[0].isNap)
        assertEquals(410, jun2Sessions[0].totalMinutes)
        assertTrue(jun2Sessions[1].isNap)
        assertTrue(jun2Sessions[2].isNap)

        // 3. Weight arbitration: ±2 min (120_000L) cross-batch & hardware dedup + chronological merge
        val baseTs = 1_780_000_000_000L
        val hwWeights = listOf("hw-weigh-in" to baseTs)
        val merged = VitaBridgeImportedHistoryArbiter.mergeWeights(
            hardwareWeights = hwWeights,
            hardwareTimestampOf = { it.second },
            importedRecords = listOf(
                // Within ±2 min of hardware (baseTs + 120_000L) -> suppressed!
                ImportedWeightRecord(batchId = "new", importedAtMs = 200L, timestampMs = baseTs + 120_000L, weightKg = 70.1f, sourceVendor = ExportVendor.ZEPP_LIFE),
                // Beyond ±2 min of hardware on opposite side (baseTs - 120_001L) -> kept!
                ImportedWeightRecord(batchId = "old", importedAtMs = 100L, timestampMs = baseTs - 120_001L, weightKg = 70.5f, sourceVendor = ExportVendor.ZEPP_LIFE),
                // Cross-batch overlap at baseTs - 500_000L (60s apart) -> newest batch wins!
                ImportedWeightRecord(batchId = "old", importedAtMs = 100L, timestampMs = baseTs - 500_000L, weightKg = 71.9f, sourceVendor = ExportVendor.ZEPP_LIFE),
                ImportedWeightRecord(batchId = "new", importedAtMs = 200L, timestampMs = baseTs - 440_000L, weightKg = 71.2f, sourceVendor = ExportVendor.ZEPP_LIFE)
            )
        )
        assertEquals(3, merged.size)
        assertEquals(71.2f, (merged[0] as VitaBridgeImportedHistoryArbiter.ArbitratedWeight.Imported).record.weightKg, 0.01f)
        assertEquals(70.5f, (merged[1] as VitaBridgeImportedHistoryArbiter.ArbitratedWeight.Imported).record.weightKg, 0.01f)
        assertTrue(merged[2] is VitaBridgeImportedHistoryArbiter.ArbitratedWeight.Hardware)

        // 4. Single-day vital points: suppressed when hardware has ANY point, else winning batch only
        val pts = listOf(
            ImportedVitalPointRecord(batchId = "old", importedAtMs = 100L, localDate = "2026-06-02", metric = ImportedVitalMetric.HEART_RATE, timestampMs = 1000L, value = 65, sourceVendor = ExportVendor.MI_FITNESS),
            ImportedVitalPointRecord(batchId = "new", importedAtMs = 200L, localDate = "2026-06-02", metric = ImportedVitalMetric.HEART_RATE, timestampMs = 1000L, value = 67, sourceVendor = ExportVendor.MI_FITNESS),
            ImportedVitalPointRecord(batchId = "new", importedAtMs = 200L, localDate = "2026-06-02", metric = ImportedVitalMetric.HEART_RATE, timestampMs = 2000L, value = 71, sourceVendor = ExportVendor.MI_FITNESS)
        )
        assertTrue(VitaBridgeImportedHistoryArbiter.selectVitalPointsForDay(hardwareHasAnyPoint = true, importedPointsForDay = pts).isEmpty())
        val selectedPts = VitaBridgeImportedHistoryArbiter.selectVitalPointsForDay(hardwareHasAnyPoint = false, importedPointsForDay = pts)
        assertEquals(listOf(67, 71), selectedPts.map { it.value })
    }

    @Test
    fun `migration engine runs end-to-end preview and transactional import with duplicate and overlap detection`() {
        val db = newIsolatedDb("e2e")
        val zipFile = File(tempFolder.root, "zepp_export.zip")
        val csv = """
            date,steps,distance,calories
            2026-06-01,8000,5600,300
            2026-06-02,9200,6400,350
        """.trimIndent().toByteArray(StandardCharsets.UTF_8)
        ZipFile(zipFile).use { zf ->
            zf.addStream(ByteArrayInputStream(csv), ZipParameters().apply { fileNameInZip = "ACTIVITY/ACTIVITY_20260602.csv" })
        }
        val sha = VendorExportTempStaging.computeSha256(zipFile)

        val previewBefore = VendorExportMigrationEngine.preview(zipFile, sha, db, zoneId = utc)
        assertEquals(ExportVendor.ZEPP_LIFE, previewBefore.vendor)
        assertEquals(2, previewBefore.dailyActivityCount)
        assertEquals("2026-06-01", previewBefore.dateMin)
        assertEquals("2026-06-02", previewBefore.dateMax)
        assertNull(previewBefore.alreadyImportedBatchId)
        assertTrue(previewBefore.overlappingBatches.isEmpty())

        val summary = VendorExportMigrationEngine.import(
            zipFile = zipFile,
            fileName = zipFile.name,
            fileSha256 = sha,
            db = db,
            batchId = "e2e-batch-1",
            importedAtMs = 100_000L,
            zoneId = utc
        )
        assertEquals(2, summary.dailyActivityCount)
        assertTrue(db.hasAnyData())

        val previewAfter = VendorExportMigrationEngine.preview(zipFile, sha, db, zoneId = utc)
        assertEquals("e2e-batch-1", previewAfter.alreadyImportedBatchId)
    }

    @Test
    fun `dataVersion increments on mutations and weight predicate scans skip filtered rows`() {
        val db = newIsolatedDb("version_and_predicate")
        val v0 = db.dataVersion()
        assertFalse(db.hasAnyData())
        assertEquals("Reads must not bump dataVersion", v0, db.dataVersion())

        val ts1 = 1_700_000_000_000L
        val ts2 = 1_700_100_000_000L
        val ts3 = 1_700_200_000_000L
        db.commitImport(
            batchId = "batch-pred",
            vendor = ExportVendor.ZEPP_LIFE,
            fileName = "weights.zip",
            fileSha256 = "sha-pred",
            importedAtMs = 1_700_300_000_000L,
            zoneId = utc
        ) { sink ->
            sink.onWeight(ImportedWeightRecord(timestampMs = ts1, weightKg = 25.0f, sourceVendor = ExportVendor.ZEPP_LIFE)) // out of 30..250 range
            sink.onWeight(ImportedWeightRecord(timestampMs = ts2, weightKg = 71.5f, bodyFatPct = 18.2f, sourceVendor = ExportVendor.ZEPP_LIFE))
            sink.onWeight(ImportedWeightRecord(timestampMs = ts3, weightKg = 72.0f, bodyFatPct = 19.0f, sourceVendor = ExportVendor.ZEPP_LIFE))
            VendorParseReport(ExportVendor.ZEPP_LIFE, listOf("BODY/BODY.csv"))
        }
        val v1 = db.dataVersion()
        assertTrue("commitImport must increment dataVersion", v1 > v0)

        // Skip latest (ts3) via predicate (simulating tombstone) -> must return ts2!
        val latestNonDeleted = db.queryLatestWeightBefore(ts3 + 1000L) { it.timestampMs != ts3 && it.weightKg in 30f..250f }
        assertNotNull(latestNonDeleted)
        assertEquals(ts2, latestNonDeleted!!.timestampMs)
        assertEquals(71.5f, latestNonDeleted.weightKg, 0.01f)

        // Skip earliest (ts1, weight 25kg) via predicate -> must return ts2!
        val earliestValid = db.queryEarliestWeight { it.weightKg in 30f..250f }
        assertNotNull(earliestValid)
        assertEquals(ts2, earliestValid!!.timestampMs)

        // When no row satisfies predicate -> returns null cleanly
        assertNull(db.queryLatestWeightBefore(ts3 + 1000L) { false })
        assertNull(db.queryEarliestWeight { false })

        // deleteBatch increments dataVersion
        assertNotNull(db.deleteBatch("batch-pred"))
        val v2 = db.dataVersion()
        assertTrue("deleteBatch must increment dataVersion", v2 > v1)

        // deleteAllForRestoreEmpty increments dataVersion
        db.deleteAllForRestoreEmpty()
        val v3 = db.dataVersion()
        assertTrue("deleteAllForRestoreEmpty must increment dataVersion", v3 > v2)
    }

    @Test
    fun `preview propagates skippedSubUserWeights from Huawei Health parser`() {
        val db = newIsolatedDb("subuser_preview")
        val zipFile = File(tempFolder.root, "huawei_subuser.zip")
        val wTsPrimary = 1_780_000_000_000L
        val wTsSubUser = 1_780_000_300_000L
        val detailJson = """
            [
              {
                "timeZone": "+0800",
                "startTime": $wTsPrimary,
                "endTime": $wTsPrimary,
                "samplePoints": [
                  {
                    "key": "WEIGHT_BODYFAT_BROAD",
                    "value": "{\"bodyWeight\":71.6,\"bodyFatRate\":17.8}"
                  }
                ]
              },
              {
                "timeZone": "+0800",
                "subUser": "family_member_2",
                "startTime": $wTsSubUser,
                "endTime": $wTsSubUser,
                "samplePoints": [
                  {
                    "key": "WEIGHT_BODYFAT_BROAD",
                    "value": "{\"bodyWeight\":52.0,\"bodyFatRate\":24.0}"
                  }
                ]
              }
            ]
        """.trimIndent().toByteArray(StandardCharsets.UTF_8)
        ZipFile(zipFile).use { zf ->
            zf.addStream(
                ByteArrayInputStream(detailJson),
                ZipParameters().apply { fileNameInZip = "Health detail data & description/health detail data.json" }
            )
        }
        val sha = VendorExportTempStaging.computeSha256(zipFile)
        val preview = VendorExportMigrationEngine.preview(zipFile, sha, db, zoneId = utc)
        assertEquals(ExportVendor.HUAWEI_HEALTH, preview.vendor)
        assertEquals(1, preview.weightCount)
        assertEquals(1, preview.skippedSubUserWeights)
    }

    @Test
    fun `schema upgrades cleanly from v1 to v2, supports atomic replaceBatchId upgrade with rollback safety, and arbitrates cross-batch workouts`() {
        val dbName = "test_vb_v1_upgrade_${UUID.randomUUID().toString().take(8)}.db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()

        // 1. Seed a genuine v0.2.0 schema v1 SQLite database (no workout_count column, no imported_workouts table)
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { raw ->
            raw.version = 1
            raw.execSQL(
                """
                CREATE TABLE import_batches (
                    batch_id TEXT PRIMARY KEY,
                    vendor TEXT NOT NULL,
                    file_name TEXT NOT NULL,
                    file_sha256 TEXT NOT NULL UNIQUE,
                    imported_at_ms INTEGER NOT NULL,
                    date_min TEXT,
                    date_max TEXT,
                    weight_count INTEGER NOT NULL,
                    daily_activity_count INTEGER NOT NULL,
                    sleep_count INTEGER NOT NULL,
                    vital_daily_count INTEGER NOT NULL,
                    vital_point_count INTEGER NOT NULL
                )
                """.trimIndent()
            )
            raw.execSQL(
                """
                CREATE TABLE imported_weight (
                    row_id INTEGER PRIMARY KEY AUTOINCREMENT,
                    batch_id TEXT NOT NULL REFERENCES import_batches(batch_id) ON DELETE CASCADE,
                    timestamp_ms INTEGER NOT NULL,
                    weight_kg REAL NOT NULL,
                    body_fat_pct REAL,
                    muscle_mass_kg REAL,
                    water_pct REAL,
                    bone_mass_kg REAL,
                    visceral_fat REAL,
                    bmr_kcal INTEGER,
                    bmi REAL,
                    source_vendor TEXT NOT NULL,
                    UNIQUE(batch_id, timestamp_ms)
                )
                """.trimIndent()
            )
            raw.execSQL(
                """
                CREATE TABLE imported_daily_activity (
                    batch_id TEXT NOT NULL REFERENCES import_batches(batch_id) ON DELETE CASCADE,
                    local_date TEXT NOT NULL,
                    steps INTEGER NOT NULL,
                    distance_m INTEGER,
                    active_kcal INTEGER,
                    active_minutes INTEGER,
                    source_vendor TEXT NOT NULL,
                    PRIMARY KEY(batch_id, local_date)
                )
                """.trimIndent()
            )
            raw.execSQL(
                """
                CREATE TABLE imported_sleep (
                    batch_id TEXT NOT NULL REFERENCES import_batches(batch_id) ON DELETE CASCADE,
                    local_date TEXT NOT NULL,
                    start_ms INTEGER NOT NULL,
                    end_ms INTEGER NOT NULL,
                    is_nap INTEGER NOT NULL,
                    total_min INTEGER NOT NULL,
                    deep_min INTEGER NOT NULL,
                    light_min INTEGER NOT NULL,
                    rem_min INTEGER NOT NULL,
                    awake_min INTEGER NOT NULL,
                    awake_count INTEGER,
                    score INTEGER,
                    stages_json TEXT,
                    source_vendor TEXT NOT NULL,
                    UNIQUE(batch_id, start_ms, end_ms)
                )
                """.trimIndent()
            )
            raw.execSQL(
                """
                CREATE TABLE imported_vital_daily (
                    batch_id TEXT NOT NULL REFERENCES import_batches(batch_id) ON DELETE CASCADE,
                    local_date TEXT NOT NULL,
                    metric_type TEXT NOT NULL,
                    avg_val REAL NOT NULL,
                    min_val INTEGER NOT NULL,
                    max_val INTEGER NOT NULL,
                    latest_val INTEGER NOT NULL,
                    latest_ts_ms INTEGER NOT NULL,
                    sample_count INTEGER NOT NULL,
                    source_vendor TEXT NOT NULL,
                    PRIMARY KEY(batch_id, local_date, metric_type)
                )
                """.trimIndent()
            )
            raw.execSQL(
                """
                CREATE TABLE imported_vital_points (
                    batch_id TEXT NOT NULL REFERENCES import_batches(batch_id) ON DELETE CASCADE,
                    local_date TEXT NOT NULL,
                    metric_type TEXT NOT NULL,
                    timestamp_ms INTEGER NOT NULL,
                    value INTEGER NOT NULL,
                    source_vendor TEXT NOT NULL,
                    UNIQUE(batch_id, metric_type, timestamp_ms)
                )
                """.trimIndent()
            )
            raw.execSQL(
                """
                INSERT INTO import_batches VALUES (
                    'v1-batch', 'mi_fitness', 'mi.zip', 'sha-v1-same', 10000,
                    '2026-06-01', '2026-06-01', 0, 1, 0, 0, 0
                )
                """.trimIndent()
            )
            raw.execSQL(
                """
                INSERT INTO imported_daily_activity VALUES (
                    'v1-batch', '2026-06-01', 7777, 5200, 280, 45, 'mi_fitness'
                )
                """.trimIndent()
            )
        }

        val db = VitaBridgeImportedHistoryDb(context, dbName).also { openedDbs.add(it) }
        val existing = db.listBatches().single()
        assertEquals("v1-batch", existing.batchId)
        assertEquals(0, existing.workoutCount)
        assertEquals(7777, db.queryDailyActivity("2026-06-01", "2026-06-01").single().steps)

        // 2. Failed replaceBatchId must roll back and preserve the original v1 batch intact!
        try {
            db.commitImport(
                batchId = "v2-failed",
                vendor = ExportVendor.MI_FITNESS,
                fileName = "mi.zip",
                fileSha256 = "sha-v1-same",
                importedAtMs = 20_000L,
                zoneId = utc,
                replaceBatchId = "v1-batch"
            ) { _ ->
                throw IllegalStateException("simulated failure during upgrade")
            }
            fail("Expected IllegalStateException")
        } catch (_: IllegalStateException) {
            // expected
        }
        assertEquals("v1-batch", db.listBatches().single().batchId)
        assertEquals(7777, db.queryDailyActivity("2026-06-01", "2026-06-01").single().steps)

        // 3. Successful atomic replaceBatchId upgrades the batch with workouts
        val wStart = Instant.parse("2026-06-01T07:00:00Z").toEpochMilli()
        val wEnd = wStart + 1800_000L
        val upgraded = db.commitImport(
            batchId = "v2-upgraded",
            vendor = ExportVendor.MI_FITNESS,
            fileName = "mi.zip",
            fileSha256 = "sha-v1-same",
            importedAtMs = 30_000L,
            zoneId = utc,
            replaceBatchId = "v1-batch"
        ) { sink ->
            sink.onDailyActivity(
                ImportedDailyActivityRecord(localDate = "2026-06-01", steps = 7777, sourceVendor = ExportVendor.MI_FITNESS)
            )
            sink.onWorkout(
                ImportedWorkoutRecord(
                    localDate = "2026-06-01",
                    startMs = wStart,
                    endMs = wEnd,
                    durationSec = 1800,
                    category = WorkoutCategory.RUNNING,
                    sportTypeKey = "outdoor_running",
                    distanceMeters = 5000.0,
                    activeKcal = 320,
                    avgHeartRate = 152,
                    maxHeartRate = 176,
                    sourceVendor = ExportVendor.MI_FITNESS
                )
            )
            VendorParseReport(ExportVendor.MI_FITNESS, listOf("hlth_center_sport_record.csv"))
        }
        assertEquals(1, upgraded.workoutCount)
        assertEquals(2, upgraded.totalRecordCount)
        assertEquals(1, db.listBatches().size)
        assertEquals("v2-upgraded", db.listBatches().single().batchId)
        assertEquals(wStart, db.queryLatestWorkout()!!.startMs)

        // 4. Cross-batch workout arbitration keeps newer batch on >=60% overlap & preserves distinct workouts
        val w2Start = Instant.parse("2026-06-02T07:00:00Z").toEpochMilli()
        val w2End = w2Start + 2400_000L
        db.commitImport(
            batchId = "v2-newer",
            vendor = ExportVendor.MI_FITNESS,
            fileName = "mi_newer.zip",
            fileSha256 = "sha-v2-newer",
            importedAtMs = 40_000L,
            zoneId = utc
        ) { sink ->
            // Overlaps v2-upgraded run by 100% with updated calories (340 vs 320)
            sink.onWorkout(
                ImportedWorkoutRecord(
                    localDate = "2026-06-01",
                    startMs = wStart,
                    endMs = wEnd,
                    durationSec = 1800,
                    category = WorkoutCategory.RUNNING,
                    sportTypeKey = "outdoor_running",
                    distanceMeters = 5100.0,
                    activeKcal = 340,
                    sourceVendor = ExportVendor.MI_FITNESS
                )
            )
            sink.onWorkout(
                ImportedWorkoutRecord(
                    localDate = "2026-06-02",
                    startMs = w2Start,
                    endMs = w2End,
                    durationSec = 2400,
                    category = WorkoutCategory.STRENGTH,
                    sportTypeKey = "strength_training",
                    activeKcal = 250,
                    sourceVendor = ExportVendor.MI_FITNESS
                )
            )
            VendorParseReport(ExportVendor.MI_FITNESS, listOf("hlth_center_sport_record.csv"))
        }

        val rawWorkouts = db.queryWorkouts(wStart - 1000L, w2End + 1000L)
        assertEquals(3, rawWorkouts.size)
        val arbitrated = VitaBridgeImportedHistoryArbiter.arbitrateImportedWorkouts(rawWorkouts)
        assertEquals(2, arbitrated.size)
        assertEquals(w2Start, arbitrated[0].startMs)
        assertEquals(340, arbitrated[1].activeKcal) // newer batch won overlap

        // 5. Cascade delete removes only deleted batch workouts
        assertNotNull(db.deleteBatch("v2-newer"))
        val remaining = db.queryWorkouts(wStart - 1000L, w2End + 1000L)
        assertEquals(1, remaining.size)
        assertEquals(320, remaining.single().activeKcal)
    }
}
