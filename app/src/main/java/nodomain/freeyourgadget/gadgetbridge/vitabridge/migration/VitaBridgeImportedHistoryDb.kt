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
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.database.sqlite.SQLiteStatement
import nodomain.freeyourgadget.gadgetbridge.vitabridge.WorkoutCategory
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

class EmptyImportException(
    message: String = "No valid health records were found in this export archive"
) : IllegalStateException(message)

class DuplicateImportException(
    val existingBatchId: String,
    message: String = "This export archive has already been imported (batchId=$existingBatchId)"
) : IllegalStateException(message)

/**
 * Standalone SQLite store (`vb_imported_history.db`) for immutable vendor-export import batches.
 *
 * Key properties:
 * - Zero dependency on upstream GreenDAO schema.
 * - Every child table includes `batch_id` in its primary/unique constraint with `ON DELETE CASCADE`,
 *   making each imported batch an isolated immutable snapshot so overlapping exports can be added
 *   or undone in any order without corrupting sibling batches.
 * - Guarded by an instance-local [ReentrantReadWriteLock] with generation-stamped `hasAnyData()`
 *   caching that never creates an empty DB file on read.
 * - Full WAL-safe backup/restore contract (`exportForBackup`, `importFromBackup`, `deleteAllForRestoreEmpty`).
 */
class VitaBridgeImportedHistoryDb(
    context: Context,
    private val dbName: String = DEFAULT_DB_NAME
) : Closeable {

    private val appContext: Context = context.applicationContext ?: context
    private val dbFile: File = appContext.getDatabasePath(dbName)
    private val rwLock = ReentrantReadWriteLock()

    @Volatile
    private var helper: HistoryOpenHelper? = null
    private val helperInitLock = Any()

    @Volatile
    private var writeGeneration: Long = 0L

    @Volatile
    private var cachedHasAny: Pair<Long, Boolean>? = null

    fun databaseFile(): File = dbFile

    /**
     * Monotonic in-memory write generation counter incremented on every commit, batch delete,
     * backup restore, or empty-restore wipe. Zero disk I/O; suitable for cache fingerprints.
     */
    fun dataVersion(): Long = writeGeneration

    /**
     * Fast check for whether any imported batch exists.
     * Does NOT create the database file when it does not exist yet.
     */
    fun hasAnyData(): Boolean = rwLock.read {
        val gen = writeGeneration
        val cached = cachedHasAny
        if (cached != null && cached.first == gen) {
            return@read cached.second
        }
        if (!dbFile.exists() || dbFile.length() == 0L) {
            cachedHasAny = gen to false
            return@read false
        }
        val exists = getOrCreateHelperLocked().readableDatabase.rawQuery(
            "SELECT EXISTS(SELECT 1 FROM $TABLE_BATCHES LIMIT 1)",
            null
        ).use { cursor ->
            cursor.moveToFirst() && cursor.getInt(0) != 0
        }
        cachedHasAny = gen to exists
        exists
    }

    /**
     * Streams parsed records directly into SQLite inside a single transaction using precompiled
     * `INSERT OR REPLACE` statements. Rolls back automatically on any exception or if zero valid
     * records were produced.
     */
    fun commitImport(
        batchId: String,
        vendor: ExportVendor,
        fileName: String,
        fileSha256: String,
        importedAtMs: Long,
        zoneId: ZoneId = ZoneId.systemDefault(),
        replaceBatchId: String? = null,
        parseBlock: (ParsedRecordSink) -> VendorParseReport
    ): ImportBatchSummary = rwLock.write {
        val db = getOrCreateHelperLocked().writableDatabase
        var weightStmt: SQLiteStatement? = null
        var activityStmt: SQLiteStatement? = null
        var sleepStmt: SQLiteStatement? = null
        var vitalDailyStmt: SQLiteStatement? = null
        var vitalPointStmt: SQLiteStatement? = null
        var workoutStmt: SQLiteStatement? = null

        var dateMin: String? = null
        var dateMax: String? = null
        fun trackDate(localDate: String) {
            if (localDate.length != 10) return
            if (dateMin == null || localDate < dateMin!!) dateMin = localDate
            if (dateMax == null || localDate > dateMax!!) dateMax = localDate
        }

        db.beginTransaction()
        try {
            val existingBySha = findBatchBySha256Locked(db, fileSha256)
            if (existingBySha != null && existingBySha.batchId != replaceBatchId) {
                throw DuplicateImportException(existingBySha.batchId)
            }
            if (replaceBatchId != null) {
                db.execSQL("DELETE FROM $TABLE_BATCHES WHERE batch_id = ?", arrayOf(replaceBatchId))
            }

            // Insert placeholder batch row first to satisfy foreign key constraints during streaming.
            db.execSQL(
                """
                INSERT INTO $TABLE_BATCHES (
                    batch_id, vendor, file_name, file_sha256, imported_at_ms,
                    date_min, date_max,
                    weight_count, daily_activity_count, sleep_count, vital_daily_count, vital_point_count,
                    workout_count
                ) VALUES (?, ?, ?, ?, ?, NULL, NULL, 0, 0, 0, 0, 0, 0)
                """.trimIndent(),
                arrayOf<Any?>(batchId, vendor.id, fileName, fileSha256, importedAtMs)
            )

            weightStmt = db.compileStatement(
                """
                INSERT OR REPLACE INTO $TABLE_WEIGHT (
                    batch_id, timestamp_ms, weight_kg, body_fat_pct, muscle_mass_kg,
                    water_pct, bone_mass_kg, visceral_fat, bmr_kcal, bmi, source_vendor
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent()
            )
            activityStmt = db.compileStatement(
                """
                INSERT OR REPLACE INTO $TABLE_DAILY_ACTIVITY (
                    batch_id, local_date, steps, distance_m, active_kcal, active_minutes, source_vendor
                ) VALUES (?, ?, ?, ?, ?, ?, ?)
                """.trimIndent()
            )
            sleepStmt = db.compileStatement(
                """
                INSERT OR REPLACE INTO $TABLE_SLEEP (
                    batch_id, local_date, start_ms, end_ms, is_nap,
                    total_min, deep_min, light_min, rem_min, awake_min,
                    awake_count, score, stages_json, source_vendor
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent()
            )
            vitalDailyStmt = db.compileStatement(
                """
                INSERT OR REPLACE INTO $TABLE_VITAL_DAILY (
                    batch_id, local_date, metric_type, avg_val, min_val, max_val,
                    latest_val, latest_ts_ms, sample_count, source_vendor
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent()
            )
            vitalPointStmt = db.compileStatement(
                """
                INSERT OR REPLACE INTO $TABLE_VITAL_POINTS (
                    batch_id, local_date, metric_type, timestamp_ms, value, source_vendor
                ) VALUES (?, ?, ?, ?, ?, ?)
                """.trimIndent()
            )
            workoutStmt = db.compileStatement(
                """
                INSERT OR REPLACE INTO $TABLE_WORKOUTS (
                    batch_id, local_date, start_ms, end_ms, duration_sec, category,
                    sport_type_key, distance_m, active_kcal, avg_hr, max_hr,
                    avg_speed_mps, elevation_gain_m, avg_cadence_spm, source_vendor
                ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """.trimIndent()
            )

            val streamingSink = object : ParsedRecordSink {
                override fun onWeight(record: ImportedWeightRecord) {
                    val s = weightStmt!!
                    s.clearBindings()
                    s.bindString(1, batchId)
                    s.bindLong(2, record.timestampMs)
                    s.bindDouble(3, record.weightKg.toDouble())
                    s.bindNullableFloat(4, record.bodyFatPct)
                    s.bindNullableFloat(5, record.muscleMassKg)
                    s.bindNullableFloat(6, record.waterPct)
                    s.bindNullableFloat(7, record.boneMassKg)
                    s.bindNullableFloat(8, record.visceralFat)
                    s.bindNullableInt(9, record.bmrKcal)
                    s.bindNullableFloat(10, record.bmi)
                    s.bindString(11, record.sourceVendor.id)
                    s.executeInsert()
                    trackDate(Instant.ofEpochMilli(record.timestampMs).atZone(zoneId).toLocalDate().toString())
                }

                override fun onDailyActivity(record: ImportedDailyActivityRecord) {
                    val s = activityStmt!!
                    s.clearBindings()
                    s.bindString(1, batchId)
                    s.bindString(2, record.localDate)
                    s.bindLong(3, record.steps.toLong())
                    s.bindNullableInt(4, record.distanceMeters)
                    s.bindNullableInt(5, record.activeKcal)
                    s.bindNullableInt(6, record.activeMinutes)
                    s.bindString(7, record.sourceVendor.id)
                    s.executeInsert()
                    trackDate(record.localDate)
                }

                override fun onSleep(record: ImportedSleepRecord) {
                    val s = sleepStmt!!
                    s.clearBindings()
                    s.bindString(1, batchId)
                    s.bindString(2, record.localDate)
                    s.bindLong(3, record.startMs)
                    s.bindLong(4, record.endMs)
                    s.bindLong(5, if (record.isNap) 1L else 0L)
                    s.bindLong(6, record.totalMinutes.toLong())
                    s.bindLong(7, record.deepMinutes.toLong())
                    s.bindLong(8, record.lightMinutes.toLong())
                    s.bindLong(9, record.remMinutes.toLong())
                    s.bindLong(10, record.awakeMinutes.toLong())
                    s.bindNullableInt(11, record.awakeCount)
                    s.bindNullableInt(12, record.score)
                    val encodedStages = SleepStagesCodec.encode(record.stages)
                    if (encodedStages != null) s.bindString(13, encodedStages) else s.bindNull(13)
                    s.bindString(14, record.sourceVendor.id)
                    s.executeInsert()
                    trackDate(record.localDate)
                }

                override fun onVitalDaily(record: ImportedVitalDailyRecord) {
                    val s = vitalDailyStmt!!
                    s.clearBindings()
                    s.bindString(1, batchId)
                    s.bindString(2, record.localDate)
                    s.bindString(3, record.metric.id)
                    s.bindDouble(4, record.avgValue.toDouble())
                    s.bindLong(5, record.minValue.toLong())
                    s.bindLong(6, record.maxValue.toLong())
                    s.bindLong(7, record.latestValue.toLong())
                    s.bindLong(8, record.latestTimestampMs)
                    s.bindLong(9, record.sampleCount.toLong())
                    s.bindString(10, record.sourceVendor.id)
                    s.executeInsert()
                    trackDate(record.localDate)
                }

                override fun onVitalPoint(record: ImportedVitalPointRecord) {
                    val s = vitalPointStmt!!
                    s.clearBindings()
                    s.bindString(1, batchId)
                    s.bindString(2, record.localDate)
                    s.bindString(3, record.metric.id)
                    s.bindLong(4, record.timestampMs)
                    s.bindLong(5, record.value.toLong())
                    s.bindString(6, record.sourceVendor.id)
                    s.executeInsert()
                    trackDate(record.localDate)
                }

                override fun onWorkout(record: ImportedWorkoutRecord) {
                    val s = workoutStmt!!
                    s.clearBindings()
                    s.bindString(1, batchId)
                    s.bindString(2, record.localDate)
                    s.bindLong(3, record.startMs)
                    s.bindLong(4, record.endMs)
                    s.bindLong(5, record.durationSec.toLong())
                    s.bindString(6, record.category.name)
                    s.bindNullableString(7, record.sportTypeKey)
                    s.bindNullableDouble(8, record.distanceMeters)
                    s.bindNullableInt(9, record.activeKcal)
                    s.bindNullableInt(10, record.avgHeartRate)
                    s.bindNullableInt(11, record.maxHeartRate)
                    s.bindNullableDouble(12, record.avgSpeedMps)
                    s.bindNullableDouble(13, record.elevationGainMeters)
                    s.bindNullableInt(14, record.avgCadenceSpm)
                    s.bindString(15, record.sourceVendor.id)
                    s.executeInsert()
                    trackDate(record.localDate)
                }
            }

            parseBlock(streamingSink)

            // Query exact stored counts for this batch so INSERT OR REPLACE intra-batch dedups stay exact.
            val weightCount = countRowsForBatchLocked(db, TABLE_WEIGHT, batchId)
            val activityCount = countRowsForBatchLocked(db, TABLE_DAILY_ACTIVITY, batchId)
            val sleepCount = countRowsForBatchLocked(db, TABLE_SLEEP, batchId)
            val vitalDailyCount = countRowsForBatchLocked(db, TABLE_VITAL_DAILY, batchId)
            val vitalPointCount = countRowsForBatchLocked(db, TABLE_VITAL_POINTS, batchId)
            val workoutCount = countRowsForBatchLocked(db, TABLE_WORKOUTS, batchId)
            val totalCount = weightCount + activityCount + sleepCount + vitalDailyCount + vitalPointCount + workoutCount

            if (totalCount == 0) {
                throw EmptyImportException()
            }

            db.execSQL(
                """
                UPDATE $TABLE_BATCHES
                SET date_min = ?, date_max = ?,
                    weight_count = ?, daily_activity_count = ?, sleep_count = ?,
                    vital_daily_count = ?, vital_point_count = ?, workout_count = ?
                WHERE batch_id = ?
                """.trimIndent(),
                arrayOf<Any?>(
                    dateMin,
                    dateMax,
                    weightCount,
                    activityCount,
                    sleepCount,
                    vitalDailyCount,
                    vitalPointCount,
                    workoutCount,
                    batchId
                )
            )
            db.setTransactionSuccessful()
            writeGeneration++
            cachedHasAny = writeGeneration to true

            ImportBatchSummary(
                batchId = batchId,
                vendor = vendor,
                fileName = fileName,
                fileSha256 = fileSha256,
                importedAtMs = importedAtMs,
                dateMin = dateMin,
                dateMax = dateMax,
                weightCount = weightCount,
                dailyActivityCount = activityCount,
                sleepCount = sleepCount,
                vitalDailyCount = vitalDailyCount,
                vitalPointCount = vitalPointCount,
                workoutCount = workoutCount
            )
        } finally {
            runCatching { weightStmt?.close() }
            runCatching { activityStmt?.close() }
            runCatching { sleepStmt?.close() }
            runCatching { vitalDailyStmt?.close() }
            runCatching { vitalPointStmt?.close() }
            runCatching { workoutStmt?.close() }
            db.endTransaction()
        }
    }

    /**
     * Deletes a single import batch and cascades to all 5 child tables for that `batchId` only.
     * Returns the deleted [ImportBatchSummary] for targeted cache invalidation, or `null` if absent.
     */
    fun deleteBatch(batchId: String): ImportBatchSummary? = rwLock.write {
        if (!dbFile.exists() || dbFile.length() == 0L) return@write null
        val db = getOrCreateHelperLocked().writableDatabase
        db.beginTransaction()
        try {
            val summary = db.rawQuery(
                "SELECT * FROM $TABLE_BATCHES WHERE batch_id = ? LIMIT 1",
                arrayOf(batchId)
            ).use { cursor ->
                if (cursor.moveToFirst()) readBatchSummary(cursor) else null
            } ?: return@write null

            db.execSQL("DELETE FROM $TABLE_BATCHES WHERE batch_id = ?", arrayOf(batchId))
            db.setTransactionSuccessful()
            writeGeneration++
            cachedHasAny = null
            summary
        } finally {
            db.endTransaction()
        }
    }

    /**
     * WAL-checkpoints and streams the main database file to [dest] for VitaBridge full backup.
     * Returns `false` if the database file does not exist yet.
     */
    fun exportForBackup(dest: OutputStream): Boolean = rwLock.write {
        if (!dbFile.exists() || dbFile.length() == 0L) return@write false
        val db = getOrCreateHelperLocked().writableDatabase
        db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { cursor ->
            cursor.moveToFirst()
        }
        closeHelperLocked()

        FileInputStream(dbFile).use { input ->
            input.copyTo(dest)
        }
        dest.flush()
        true
    }

    /**
     * Validates an incoming backup stream in a temporary file (`isDatabaseIntegrityOk`,
     * `version <= SCHEMA_VERSION`, and presence of `import_batches`), explicitly closes the
     * verification connection, cleans temp WAL/SHM sidecars, and atomically replaces the live DB.
     */
    fun importFromBackup(input: InputStream) = rwLock.write {
        closeHelperLocked()
        val parentDir = dbFile.parentFile ?: throw IOException("Database parent directory unavailable")
        if (!parentDir.exists()) {
            parentDir.mkdirs()
        }
        val tmpFile = File(parentDir, "${dbFile.name}.restore.${UUID.randomUUID()}.tmp")
        try {
            FileOutputStream(tmpFile).use { output ->
                val copied = input.copyTo(output)
                output.flush()
                if (copied <= 0L) {
                    throw IOException("Backup stream is empty")
                }
            }

            var verifyDb: SQLiteDatabase? = null
            try {
                verifyDb = SQLiteDatabase.openDatabase(
                    tmpFile.absolutePath,
                    null,
                    SQLiteDatabase.OPEN_READONLY
                )
                if (!verifyDb.isDatabaseIntegrityOk) {
                    throw IOException("Backup database failed SQLite integrity check")
                }
                if (verifyDb.version > SCHEMA_VERSION) {
                    throw IOException(
                        "Backup database schema version ${verifyDb.version} exceeds supported version $SCHEMA_VERSION"
                    )
                }
                val hasBatchesTable = verifyDb.rawQuery(
                    "SELECT name FROM sqlite_master WHERE type='table' AND name=?",
                    arrayOf(TABLE_BATCHES)
                ).use { cursor -> cursor.moveToFirst() }
                if (!hasBatchesTable) {
                    throw IOException("Backup database is missing required $TABLE_BATCHES table")
                }
            } finally {
                runCatching { verifyDb?.close() }
                deleteSidecarFiles(tmpFile)
            }

            deleteSidecarFiles(dbFile)
            if (dbFile.exists() && !dbFile.delete()) {
                throw IOException("Failed to remove existing database before restore")
            }
            if (!tmpFile.renameTo(dbFile)) {
                FileInputStream(tmpFile).use { src ->
                    FileOutputStream(dbFile).use { dst ->
                        src.copyTo(dst)
                        dst.flush()
                    }
                }
                tmpFile.delete()
            }
            writeGeneration++
            cachedHasAny = null
        } catch (t: Throwable) {
            tmpFile.delete()
            deleteSidecarFiles(tmpFile)
            throw t
        }
    }

    /**
     * Removes the imported history database and all WAL/SHM/journal sidecar files when restoring
     * a backup that had no imported history DB.
     */
    fun deleteAllForRestoreEmpty() = rwLock.write {
        closeHelperLocked()
        if (dbFile.exists()) {
            dbFile.delete()
        }
        deleteSidecarFiles(dbFile)
        writeGeneration++
        cachedHasAny = writeGeneration to false
    }

    // ---------------------------------------------------------------------------------------------
    // Item 2B Read Queries (single-query JOIN import_batches, zero N+1)
    // ---------------------------------------------------------------------------------------------

    fun queryWeights(fromMs: Long, toMs: Long): List<ImportedWeightRecord> = rwLock.read {
        if (!dbFile.exists() || dbFile.length() == 0L) return@read emptyList()
        val db = getOrCreateHelperLocked().readableDatabase
        db.rawQuery(
            """
            SELECT w.row_id, w.batch_id, b.imported_at_ms, w.timestamp_ms, w.weight_kg,
                   w.body_fat_pct, w.muscle_mass_kg, w.water_pct, w.bone_mass_kg,
                   w.visceral_fat, w.bmr_kcal, w.bmi, w.source_vendor
            FROM $TABLE_WEIGHT w
            INNER JOIN $TABLE_BATCHES b ON w.batch_id = b.batch_id
            WHERE w.timestamp_ms BETWEEN ? AND ?
            ORDER BY w.timestamp_ms ASC, b.imported_at_ms DESC
            """.trimIndent(),
            arrayOf(fromMs.toString(), toMs.toString())
        ).use { cursor ->
            val list = ArrayList<ImportedWeightRecord>(cursor.count)
            while (cursor.moveToNext()) {
                readWeightRecord(cursor)?.let { list.add(it) }
            }
            list
        }
    }

    fun queryLatestWeightBefore(cutoffMs: Long): ImportedWeightRecord? =
        queryLatestWeightBefore(cutoffMs) { true }

    fun queryLatestWeightBefore(
        cutoffMs: Long,
        predicate: (ImportedWeightRecord) -> Boolean
    ): ImportedWeightRecord? = rwLock.read {
        if (!dbFile.exists() || dbFile.length() == 0L) return@read null
        val db = getOrCreateHelperLocked().readableDatabase
        db.rawQuery(
            """
            SELECT w.row_id, w.batch_id, b.imported_at_ms, w.timestamp_ms, w.weight_kg,
                   w.body_fat_pct, w.muscle_mass_kg, w.water_pct, w.bone_mass_kg,
                   w.visceral_fat, w.bmr_kcal, w.bmi, w.source_vendor
            FROM $TABLE_WEIGHT w
            INNER JOIN $TABLE_BATCHES b ON w.batch_id = b.batch_id
            WHERE w.timestamp_ms <= ?
            ORDER BY w.timestamp_ms DESC, b.imported_at_ms DESC
            """.trimIndent(),
            arrayOf(cutoffMs.toString())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val rec = readWeightRecord(cursor) ?: continue
                if (predicate(rec)) return@read rec
            }
            null
        }
    }

    fun queryEarliestWeight(): ImportedWeightRecord? =
        queryEarliestWeight { true }

    fun queryEarliestWeight(
        predicate: (ImportedWeightRecord) -> Boolean
    ): ImportedWeightRecord? = rwLock.read {
        if (!dbFile.exists() || dbFile.length() == 0L) return@read null
        val db = getOrCreateHelperLocked().readableDatabase
        db.rawQuery(
            """
            SELECT w.row_id, w.batch_id, b.imported_at_ms, w.timestamp_ms, w.weight_kg,
                   w.body_fat_pct, w.muscle_mass_kg, w.water_pct, w.bone_mass_kg,
                   w.visceral_fat, w.bmr_kcal, w.bmi, w.source_vendor
            FROM $TABLE_WEIGHT w
            INNER JOIN $TABLE_BATCHES b ON w.batch_id = b.batch_id
            ORDER BY w.timestamp_ms ASC, b.imported_at_ms DESC
            """.trimIndent(),
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val rec = readWeightRecord(cursor) ?: continue
                if (predicate(rec)) return@read rec
            }
            null
        }
    }

    fun queryDailyActivity(fromDate: String, toDate: String): List<ImportedDailyActivityRecord> = rwLock.read {
        if (!dbFile.exists() || dbFile.length() == 0L) return@read emptyList()
        val db = getOrCreateHelperLocked().readableDatabase
        db.rawQuery(
            """
            SELECT a.batch_id, b.imported_at_ms, a.local_date, a.steps,
                   a.distance_m, a.active_kcal, a.active_minutes, a.source_vendor
            FROM $TABLE_DAILY_ACTIVITY a
            INNER JOIN $TABLE_BATCHES b ON a.batch_id = b.batch_id
            WHERE a.local_date BETWEEN ? AND ?
            ORDER BY a.local_date ASC, b.imported_at_ms DESC
            """.trimIndent(),
            arrayOf(fromDate, toDate)
        ).use { cursor ->
            val list = ArrayList<ImportedDailyActivityRecord>(cursor.count)
            while (cursor.moveToNext()) {
                val vendor = ExportVendor.fromId(cursor.getString(7)) ?: continue
                list.add(
                    ImportedDailyActivityRecord(
                        batchId = cursor.getString(0),
                        importedAtMs = cursor.getLong(1),
                        localDate = cursor.getString(2),
                        steps = cursor.getInt(3),
                        distanceMeters = cursor.getNullableInt(4),
                        activeKcal = cursor.getNullableInt(5),
                        activeMinutes = cursor.getNullableInt(6),
                        sourceVendor = vendor
                    )
                )
            }
            list
        }
    }

    fun querySleep(fromDate: String, toDate: String): List<ImportedSleepRecord> = rwLock.read {
        if (!dbFile.exists() || dbFile.length() == 0L) return@read emptyList()
        val db = getOrCreateHelperLocked().readableDatabase
        db.rawQuery(
            """
            SELECT s.batch_id, b.imported_at_ms, s.local_date, s.start_ms, s.end_ms, s.is_nap,
                   s.total_min, s.deep_min, s.light_min, s.rem_min, s.awake_min,
                   s.awake_count, s.score, s.stages_json, s.source_vendor
            FROM $TABLE_SLEEP s
            INNER JOIN $TABLE_BATCHES b ON s.batch_id = b.batch_id
            WHERE s.local_date BETWEEN ? AND ?
            ORDER BY s.local_date ASC, b.imported_at_ms DESC, s.start_ms ASC
            """.trimIndent(),
            arrayOf(fromDate, toDate)
        ).use { cursor ->
            val list = ArrayList<ImportedSleepRecord>(cursor.count)
            while (cursor.moveToNext()) {
                val vendor = ExportVendor.fromId(cursor.getString(14)) ?: continue
                list.add(
                    ImportedSleepRecord(
                        batchId = cursor.getString(0),
                        importedAtMs = cursor.getLong(1),
                        localDate = cursor.getString(2),
                        startMs = cursor.getLong(3),
                        endMs = cursor.getLong(4),
                        isNap = cursor.getInt(5) != 0,
                        totalMinutes = cursor.getInt(6),
                        deepMinutes = cursor.getInt(7),
                        lightMinutes = cursor.getInt(8),
                        remMinutes = cursor.getInt(9),
                        awakeMinutes = cursor.getInt(10),
                        awakeCount = cursor.getNullableInt(11),
                        score = cursor.getNullableInt(12),
                        stages = SleepStagesCodec.decode(cursor.getNullableString(13)),
                        sourceVendor = vendor
                    )
                )
            }
            list
        }
    }

    fun queryVitalDaily(
        fromDate: String,
        toDate: String,
        metric: ImportedVitalMetric? = null
    ): List<ImportedVitalDailyRecord> = rwLock.read {
        if (!dbFile.exists() || dbFile.length() == 0L) return@read emptyList()
        val db = getOrCreateHelperLocked().readableDatabase
        val sql: String
        val args: Array<String>
        if (metric != null) {
            sql = """
                SELECT v.batch_id, b.imported_at_ms, v.local_date, v.metric_type,
                       v.avg_val, v.min_val, v.max_val, v.latest_val, v.latest_ts_ms,
                       v.sample_count, v.source_vendor
                FROM $TABLE_VITAL_DAILY v
                INNER JOIN $TABLE_BATCHES b ON v.batch_id = b.batch_id
                WHERE v.local_date BETWEEN ? AND ? AND v.metric_type = ?
                ORDER BY v.local_date ASC, v.metric_type ASC, b.imported_at_ms DESC
            """.trimIndent()
            args = arrayOf(fromDate, toDate, metric.id)
        } else {
            sql = """
                SELECT v.batch_id, b.imported_at_ms, v.local_date, v.metric_type,
                       v.avg_val, v.min_val, v.max_val, v.latest_val, v.latest_ts_ms,
                       v.sample_count, v.source_vendor
                FROM $TABLE_VITAL_DAILY v
                INNER JOIN $TABLE_BATCHES b ON v.batch_id = b.batch_id
                WHERE v.local_date BETWEEN ? AND ?
                ORDER BY v.local_date ASC, v.metric_type ASC, b.imported_at_ms DESC
            """.trimIndent()
            args = arrayOf(fromDate, toDate)
        }
        db.rawQuery(sql, args).use { cursor ->
            val list = ArrayList<ImportedVitalDailyRecord>(cursor.count)
            while (cursor.moveToNext()) {
                val parsedMetric = ImportedVitalMetric.fromId(cursor.getString(3)) ?: continue
                val vendor = ExportVendor.fromId(cursor.getString(10)) ?: continue
                list.add(
                    ImportedVitalDailyRecord(
                        batchId = cursor.getString(0),
                        importedAtMs = cursor.getLong(1),
                        localDate = cursor.getString(2),
                        metric = parsedMetric,
                        avgValue = cursor.getFloat(4),
                        minValue = cursor.getInt(5),
                        maxValue = cursor.getInt(6),
                        latestValue = cursor.getInt(7),
                        latestTimestampMs = cursor.getLong(8),
                        sampleCount = cursor.getInt(9),
                        sourceVendor = vendor
                    )
                )
            }
            list
        }
    }

    fun queryVitalPoints(
        metric: ImportedVitalMetric,
        localDate: String
    ): List<ImportedVitalPointRecord> = rwLock.read {
        if (!dbFile.exists() || dbFile.length() == 0L) return@read emptyList()
        val db = getOrCreateHelperLocked().readableDatabase
        db.rawQuery(
            """
            SELECT p.batch_id, b.imported_at_ms, p.local_date, p.metric_type,
                   p.timestamp_ms, p.value, p.source_vendor
            FROM $TABLE_VITAL_POINTS p
            INNER JOIN $TABLE_BATCHES b ON p.batch_id = b.batch_id
            WHERE p.metric_type = ? AND p.local_date = ?
            ORDER BY b.imported_at_ms DESC, p.timestamp_ms ASC
            """.trimIndent(),
            arrayOf(metric.id, localDate)
        ).use { cursor ->
            readVitalPoints(cursor)
        }
    }

    fun queryVitalPointsRange(
        metric: ImportedVitalMetric,
        fromDate: String,
        toDate: String
    ): List<ImportedVitalPointRecord> = rwLock.read {
        if (!dbFile.exists() || dbFile.length() == 0L) return@read emptyList()
        val db = getOrCreateHelperLocked().readableDatabase
        db.rawQuery(
            """
            SELECT p.batch_id, b.imported_at_ms, p.local_date, p.metric_type,
                   p.timestamp_ms, p.value, p.source_vendor
            FROM $TABLE_VITAL_POINTS p
            INNER JOIN $TABLE_BATCHES b ON p.batch_id = b.batch_id
            WHERE p.metric_type = ? AND p.local_date BETWEEN ? AND ?
            ORDER BY p.local_date ASC, b.imported_at_ms DESC, p.timestamp_ms ASC
            """.trimIndent(),
            arrayOf(metric.id, fromDate, toDate)
        ).use { cursor ->
            readVitalPoints(cursor)
        }
    }

    fun queryWorkouts(
        fromMs: Long,
        toMs: Long,
        includeOverlappingStart: Boolean = false
    ): List<ImportedWorkoutRecord> = rwLock.read {
        if (!dbFile.exists() || dbFile.length() == 0L) return@read emptyList()
        val db = getOrCreateHelperLocked().readableDatabase
        val whereClause = if (includeOverlappingStart) {
            "w.end_ms > ? AND w.start_ms < ?"
        } else {
            "w.start_ms >= ? AND w.start_ms < ?"
        }
        db.rawQuery(
            """
            SELECT w.batch_id, b.imported_at_ms, w.local_date, w.start_ms, w.end_ms, w.duration_sec,
                   w.category, w.sport_type_key, w.distance_m, w.active_kcal, w.avg_hr, w.max_hr,
                   w.avg_speed_mps, w.elevation_gain_m, w.avg_cadence_spm, w.source_vendor
            FROM $TABLE_WORKOUTS w
            INNER JOIN $TABLE_BATCHES b ON w.batch_id = b.batch_id
            WHERE $whereClause
            ORDER BY w.start_ms DESC, b.imported_at_ms DESC
            """.trimIndent(),
            arrayOf(fromMs.toString(), toMs.toString())
        ).use { cursor ->
            val list = ArrayList<ImportedWorkoutRecord>(cursor.count)
            while (cursor.moveToNext()) {
                readWorkoutRecord(cursor)?.let { list.add(it) }
            }
            list
        }
    }

    fun queryLatestWorkout(): ImportedWorkoutRecord? = rwLock.read {
        if (!dbFile.exists() || dbFile.length() == 0L) return@read null
        val db = getOrCreateHelperLocked().readableDatabase
        db.rawQuery(
            """
            SELECT w.batch_id, b.imported_at_ms, w.local_date, w.start_ms, w.end_ms, w.duration_sec,
                   w.category, w.sport_type_key, w.distance_m, w.active_kcal, w.avg_hr, w.max_hr,
                   w.avg_speed_mps, w.elevation_gain_m, w.avg_cadence_spm, w.source_vendor
            FROM $TABLE_WORKOUTS w
            INNER JOIN $TABLE_BATCHES b ON w.batch_id = b.batch_id
            ORDER BY w.start_ms DESC, b.imported_at_ms DESC
            LIMIT 1
            """.trimIndent(),
            null
        ).use { cursor ->
            if (cursor.moveToFirst()) readWorkoutRecord(cursor) else null
        }
    }

    fun earliestLocalDate(zoneId: ZoneId = ZoneId.systemDefault()): String? = rwLock.read {
        if (!dbFile.exists() || dbFile.length() == 0L) return@read null
        val db = getOrCreateHelperLocked().readableDatabase
        val batchMin = db.rawQuery(
            "SELECT MIN(date_min) FROM $TABLE_BATCHES WHERE date_min IS NOT NULL",
            null
        ).use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) cursor.getString(0) else null
        }
        val weightMinDate = db.rawQuery(
            "SELECT MIN(timestamp_ms) FROM $TABLE_WEIGHT",
            null
        ).use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) {
                Instant.ofEpochMilli(cursor.getLong(0)).atZone(zoneId).toLocalDate().toString()
            } else {
                null
            }
        }
        when {
            batchMin == null -> weightMinDate
            weightMinDate == null -> batchMin
            else -> minOf(batchMin, weightMinDate)
        }
    }

    fun listBatches(): List<ImportBatchSummary> = rwLock.read {
        if (!dbFile.exists() || dbFile.length() == 0L) return@read emptyList()
        val db = getOrCreateHelperLocked().readableDatabase
        db.rawQuery(
            "SELECT * FROM $TABLE_BATCHES ORDER BY imported_at_ms DESC, batch_id DESC",
            null
        ).use { cursor ->
            val list = ArrayList<ImportBatchSummary>(cursor.count)
            while (cursor.moveToNext()) {
                readBatchSummary(cursor)?.let { list.add(it) }
            }
            list
        }
    }

    fun findBatchBySha256(sha256: String): ImportBatchSummary? = rwLock.read {
        if (!dbFile.exists() || dbFile.length() == 0L) return@read null
        findBatchBySha256Locked(getOrCreateHelperLocked().readableDatabase, sha256)
    }

    fun findOverlappingBatches(
        vendor: ExportVendor,
        dateMin: String?,
        dateMax: String?
    ): List<ImportBatchSummary> = rwLock.read {
        if (dateMin == null || dateMax == null) return@read emptyList()
        if (!dbFile.exists() || dbFile.length() == 0L) return@read emptyList()
        val db = getOrCreateHelperLocked().readableDatabase
        db.rawQuery(
            """
            SELECT * FROM $TABLE_BATCHES
            WHERE vendor = ?
              AND date_min IS NOT NULL
              AND date_max IS NOT NULL
              AND date_min <= ?
              AND date_max >= ?
            ORDER BY imported_at_ms DESC, batch_id DESC
            """.trimIndent(),
            arrayOf(vendor.id, dateMax, dateMin)
        ).use { cursor ->
            val list = ArrayList<ImportBatchSummary>(cursor.count)
            while (cursor.moveToNext()) {
                readBatchSummary(cursor)?.let { list.add(it) }
            }
            list
        }
    }

    override fun close() = rwLock.write {
        closeHelperLocked()
    }

    // ---------------------------------------------------------------------------------------------
    // Internals
    // ---------------------------------------------------------------------------------------------

    private fun getOrCreateHelperLocked(): HistoryOpenHelper {
        helper?.let { return it }
        return synchronized(helperInitLock) {
            helper ?: HistoryOpenHelper(appContext, dbName).also { helper = it }
        }
    }

    private fun closeHelperLocked() {
        synchronized(helperInitLock) {
            runCatching { helper?.close() }
            helper = null
        }
    }

    private fun deleteSidecarFiles(baseFile: File) {
        for (suffix in arrayOf("-wal", "-shm", "-journal")) {
            val sidecar = File(baseFile.absolutePath + suffix)
            if (sidecar.exists()) {
                sidecar.delete()
            }
        }
    }

    private fun findBatchBySha256Locked(db: SQLiteDatabase, sha256: String): ImportBatchSummary? =
        db.rawQuery(
            "SELECT * FROM $TABLE_BATCHES WHERE file_sha256 = ? LIMIT 1",
            arrayOf(sha256)
        ).use { cursor ->
            if (cursor.moveToFirst()) readBatchSummary(cursor) else null
        }

    private fun countRowsForBatchLocked(db: SQLiteDatabase, table: String, batchId: String): Int =
        db.rawQuery(
            "SELECT COUNT(*) FROM $table WHERE batch_id = ?",
            arrayOf(batchId)
        ).use { cursor ->
            if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }

    private fun readBatchSummary(cursor: Cursor): ImportBatchSummary? {
        val vendor = ExportVendor.fromId(cursor.getString(cursor.getColumnIndexOrThrow("vendor"))) ?: return null
        val workoutIdx = cursor.getColumnIndex("workout_count")
        return ImportBatchSummary(
            batchId = cursor.getString(cursor.getColumnIndexOrThrow("batch_id")),
            vendor = vendor,
            fileName = cursor.getString(cursor.getColumnIndexOrThrow("file_name")),
            fileSha256 = cursor.getString(cursor.getColumnIndexOrThrow("file_sha256")),
            importedAtMs = cursor.getLong(cursor.getColumnIndexOrThrow("imported_at_ms")),
            dateMin = cursor.getNullableString(cursor.getColumnIndexOrThrow("date_min")),
            dateMax = cursor.getNullableString(cursor.getColumnIndexOrThrow("date_max")),
            weightCount = cursor.getInt(cursor.getColumnIndexOrThrow("weight_count")),
            dailyActivityCount = cursor.getInt(cursor.getColumnIndexOrThrow("daily_activity_count")),
            sleepCount = cursor.getInt(cursor.getColumnIndexOrThrow("sleep_count")),
            vitalDailyCount = cursor.getInt(cursor.getColumnIndexOrThrow("vital_daily_count")),
            vitalPointCount = cursor.getInt(cursor.getColumnIndexOrThrow("vital_point_count")),
            workoutCount = if (workoutIdx >= 0 && !cursor.isNull(workoutIdx)) cursor.getInt(workoutIdx) else 0
        )
    }

    private fun readWorkoutRecord(cursor: Cursor): ImportedWorkoutRecord? {
        val vendor = ExportVendor.fromId(cursor.getString(15)) ?: return null
        val category = runCatching { WorkoutCategory.valueOf(cursor.getString(6)) }.getOrDefault(WorkoutCategory.OTHER)
        return ImportedWorkoutRecord(
            batchId = cursor.getString(0),
            importedAtMs = cursor.getLong(1),
            localDate = cursor.getString(2),
            startMs = cursor.getLong(3),
            endMs = cursor.getLong(4),
            durationSec = cursor.getInt(5),
            category = category,
            sportTypeKey = cursor.getNullableString(7),
            distanceMeters = cursor.getNullableDouble(8),
            activeKcal = cursor.getNullableInt(9),
            avgHeartRate = cursor.getNullableInt(10),
            maxHeartRate = cursor.getNullableInt(11),
            avgSpeedMps = cursor.getNullableDouble(12),
            elevationGainMeters = cursor.getNullableDouble(13),
            avgCadenceSpm = cursor.getNullableInt(14),
            sourceVendor = vendor
        )
    }

    private fun readWeightRecord(cursor: Cursor): ImportedWeightRecord? {
        val vendor = ExportVendor.fromId(cursor.getString(12)) ?: return null
        return ImportedWeightRecord(
            rowId = cursor.getLong(0),
            batchId = cursor.getString(1),
            importedAtMs = cursor.getLong(2),
            timestampMs = cursor.getLong(3),
            weightKg = cursor.getFloat(4),
            bodyFatPct = cursor.getNullableFloat(5),
            muscleMassKg = cursor.getNullableFloat(6),
            waterPct = cursor.getNullableFloat(7),
            boneMassKg = cursor.getNullableFloat(8),
            visceralFat = cursor.getNullableFloat(9),
            bmrKcal = cursor.getNullableInt(10),
            bmi = cursor.getNullableFloat(11),
            sourceVendor = vendor
        )
    }

    private fun readVitalPoints(cursor: Cursor): List<ImportedVitalPointRecord> {
        val list = ArrayList<ImportedVitalPointRecord>(cursor.count)
        while (cursor.moveToNext()) {
            val metric = ImportedVitalMetric.fromId(cursor.getString(3)) ?: continue
            val vendor = ExportVendor.fromId(cursor.getString(6)) ?: continue
            list.add(
                ImportedVitalPointRecord(
                    batchId = cursor.getString(0),
                    importedAtMs = cursor.getLong(1),
                    localDate = cursor.getString(2),
                    metric = metric,
                    timestampMs = cursor.getLong(4),
                    value = cursor.getInt(5),
                    sourceVendor = vendor
                )
            )
        }
        return list
    }

    private class HistoryOpenHelper(
        context: Context,
        dbName: String
    ) : SQLiteOpenHelper(context, dbName, null, SCHEMA_VERSION) {

        override fun onConfigure(db: SQLiteDatabase) {
            super.onConfigure(db)
            db.setForeignKeyConstraintsEnabled(true)
            db.enableWriteAheadLogging()
        }

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_BATCHES (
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
                    vital_point_count INTEGER NOT NULL,
                    workout_count INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent()
            )
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_WEIGHT (
                    row_id INTEGER PRIMARY KEY AUTOINCREMENT,
                    batch_id TEXT NOT NULL REFERENCES $TABLE_BATCHES(batch_id) ON DELETE CASCADE,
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
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_imported_weight_ts ON $TABLE_WEIGHT(timestamp_ms)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_imported_weight_batch ON $TABLE_WEIGHT(batch_id)")

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_DAILY_ACTIVITY (
                    batch_id TEXT NOT NULL REFERENCES $TABLE_BATCHES(batch_id) ON DELETE CASCADE,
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
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_imported_daily_activity_date ON $TABLE_DAILY_ACTIVITY(local_date)")

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_SLEEP (
                    batch_id TEXT NOT NULL REFERENCES $TABLE_BATCHES(batch_id) ON DELETE CASCADE,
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
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_imported_sleep_date ON $TABLE_SLEEP(local_date)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_imported_sleep_batch ON $TABLE_SLEEP(batch_id)")

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_VITAL_DAILY (
                    batch_id TEXT NOT NULL REFERENCES $TABLE_BATCHES(batch_id) ON DELETE CASCADE,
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
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS idx_imported_vital_daily_date_metric ON $TABLE_VITAL_DAILY(local_date, metric_type)"
            )

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_VITAL_POINTS (
                    batch_id TEXT NOT NULL REFERENCES $TABLE_BATCHES(batch_id) ON DELETE CASCADE,
                    local_date TEXT NOT NULL,
                    metric_type TEXT NOT NULL,
                    timestamp_ms INTEGER NOT NULL,
                    value INTEGER NOT NULL,
                    source_vendor TEXT NOT NULL,
                    UNIQUE(batch_id, metric_type, timestamp_ms)
                )
                """.trimIndent()
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS idx_imported_vital_points_date_metric ON $TABLE_VITAL_POINTS(local_date, metric_type)"
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_imported_vital_points_batch ON $TABLE_VITAL_POINTS(batch_id)")

            createWorkoutsTable(db)
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion < 2) {
                if (!hasColumn(db, TABLE_BATCHES, "workout_count")) {
                    db.execSQL("ALTER TABLE $TABLE_BATCHES ADD COLUMN workout_count INTEGER NOT NULL DEFAULT 0")
                }
                createWorkoutsTable(db)
            }
        }

        private fun createWorkoutsTable(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_WORKOUTS (
                    batch_id TEXT NOT NULL REFERENCES $TABLE_BATCHES(batch_id) ON DELETE CASCADE,
                    local_date TEXT NOT NULL,
                    start_ms INTEGER NOT NULL,
                    end_ms INTEGER NOT NULL,
                    duration_sec INTEGER NOT NULL,
                    category TEXT NOT NULL,
                    sport_type_key TEXT,
                    distance_m REAL,
                    active_kcal INTEGER,
                    avg_hr INTEGER,
                    max_hr INTEGER,
                    avg_speed_mps REAL,
                    elevation_gain_m REAL,
                    avg_cadence_spm INTEGER,
                    source_vendor TEXT NOT NULL,
                    UNIQUE(batch_id, start_ms, end_ms)
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_imported_workouts_start ON $TABLE_WORKOUTS(start_ms)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_imported_workouts_date ON $TABLE_WORKOUTS(local_date)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_imported_workouts_batch ON $TABLE_WORKOUTS(batch_id)")
        }

        private fun hasColumn(db: SQLiteDatabase, table: String, column: String): Boolean =
            db.rawQuery("PRAGMA table_info($table)", null).use { cursor ->
                val nameIdx = cursor.getColumnIndex("name")
                while (cursor.moveToNext()) {
                    if (nameIdx >= 0 && cursor.getString(nameIdx).equals(column, ignoreCase = true)) {
                        return true
                    }
                }
                false
            }
    }

    companion object {
        const val DEFAULT_DB_NAME: String = "vb_imported_history.db"
        const val SCHEMA_VERSION: Int = 2

        private const val TABLE_BATCHES = "import_batches"
        private const val TABLE_WEIGHT = "imported_weight"
        private const val TABLE_DAILY_ACTIVITY = "imported_daily_activity"
        private const val TABLE_SLEEP = "imported_sleep"
        private const val TABLE_VITAL_DAILY = "imported_vital_daily"
        private const val TABLE_VITAL_POINTS = "imported_vital_points"
        private const val TABLE_WORKOUTS = "imported_workouts"

        private val instances = ConcurrentHashMap<String, VitaBridgeImportedHistoryDb>()

        fun getInstance(context: Context, dbName: String = DEFAULT_DB_NAME): VitaBridgeImportedHistoryDb {
            val appCtx = context.applicationContext ?: context
            val key = appCtx.getDatabasePath(dbName).absolutePath
            return instances.computeIfAbsent(key) { VitaBridgeImportedHistoryDb(appCtx, dbName) }
        }
    }
}

private fun SQLiteStatement.bindNullableFloat(index: Int, value: Float?) {
    if (value != null && value.isFinite()) bindDouble(index, value.toDouble()) else bindNull(index)
}

private fun SQLiteStatement.bindNullableDouble(index: Int, value: Double?) {
    if (value != null && value.isFinite()) bindDouble(index, value) else bindNull(index)
}

private fun SQLiteStatement.bindNullableInt(index: Int, value: Int?) {
    if (value != null) bindLong(index, value.toLong()) else bindNull(index)
}

private fun SQLiteStatement.bindNullableString(index: Int, value: String?) {
    if (value != null) bindString(index, value) else bindNull(index)
}

private fun Cursor.getNullableInt(index: Int): Int? = if (isNull(index)) null else getInt(index)

private fun Cursor.getNullableFloat(index: Int): Float? = if (isNull(index)) null else getFloat(index)

private fun Cursor.getNullableDouble(index: Int): Double? = if (isNull(index)) null else getDouble(index)

private fun Cursor.getNullableString(index: Int): String? = if (isNull(index)) null else getString(index)
