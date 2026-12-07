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
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ActiveCaloriesBurnedRecord
import androidx.health.connect.client.records.BasalMetabolicRateRecord
import androidx.health.connect.client.records.BloodGlucoseRecord
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.BodyFatRecord
import androidx.health.connect.client.records.BodyTemperatureRecord
import androidx.health.connect.client.records.BodyWaterMassRecord
import androidx.health.connect.client.records.BoneMassRecord
import androidx.health.connect.client.records.CyclingPedalingCadenceRecord
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.ElevationGainedRecord
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.HeartRateVariabilityRmssdRecord
import androidx.health.connect.client.records.HydrationRecord
import androidx.health.connect.client.records.LeanBodyMassRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.PowerRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.RespiratoryRateRecord
import androidx.health.connect.client.records.RestingHeartRateRecord
import androidx.health.connect.client.records.SkinTemperatureRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.SpeedRecord
import androidx.health.connect.client.records.StepsCadenceRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.TotalCaloriesBurnedRecord
import androidx.health.connect.client.records.Vo2MaxRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import kotlinx.coroutines.CancellationException
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.activities.preferences.HealthConnectPreferencesActivity.HealthConnectPreferencesFragment.HEALTH_CONNECT_ONETIME_WORK_NAME
import nodomain.freeyourgadget.gadgetbridge.activities.preferences.HealthConnectPreferencesActivity.HealthConnectPreferencesFragment.HEALTH_CONNECT_SYNC_WORKER_TAG
import nodomain.freeyourgadget.gadgetbridge.entities.HealthConnectSyncStateDao
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectPermissionManager
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectPermissionManager.HealthConnectDataType
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectSyncWorker
import org.slf4j.LoggerFactory
import java.time.Instant
import kotlin.reflect.KClass

/**
 * Isolated maintenance helpers for Health Connect data owned by VitaBridge itself:
 * - Automatic historical `BODY_COMPOSITION` re-export when body calibration changes/resets.
 * - Confirmed selective cleanup (`deleteRecords` scoped strictly by Android to this app's package)
 *   + cursor reset + clean re-export from local SQLite.
 */
object VitaBridgeHealthConnectMaintenance {
    private val LOG = LoggerFactory.getLogger(VitaBridgeHealthConnectMaintenance::class.java)

    enum class RebuildScope(
        val dataTypes: Set<HealthConnectDataType>,
        val recordClasses: List<KClass<out Record>>,
    ) {
        BODY_WEIGHT(
            dataTypes = setOf(
                HealthConnectDataType.WEIGHT,
                HealthConnectDataType.BODY_COMPOSITION,
                HealthConnectDataType.BASAL_METABOLIC_RATE,
            ),
            recordClasses = listOf(
                WeightRecord::class,
                BodyFatRecord::class,
                BodyWaterMassRecord::class,
                LeanBodyMassRecord::class,
                BoneMassRecord::class,
                BasalMetabolicRateRecord::class,
            ),
        ),
        SLEEP(
            dataTypes = setOf(HealthConnectDataType.SLEEP),
            recordClasses = listOf(SleepSessionRecord::class),
        ),
        ALL(
            dataTypes = HealthConnectDataType.entries.toSet(),
            recordClasses = listOf(
                StepsRecord::class,
                HeartRateRecord::class,
                RestingHeartRateRecord::class,
                HeartRateVariabilityRmssdRecord::class,
                OxygenSaturationRecord::class,
                DistanceRecord::class,
                ActiveCaloriesBurnedRecord::class,
                TotalCaloriesBurnedRecord::class,
                SleepSessionRecord::class,
                WeightRecord::class,
                BodyFatRecord::class,
                BodyWaterMassRecord::class,
                LeanBodyMassRecord::class,
                BoneMassRecord::class,
                BasalMetabolicRateRecord::class,
                BodyTemperatureRecord::class,
                SkinTemperatureRecord::class,
                RespiratoryRateRecord::class,
                Vo2MaxRecord::class,
                BloodGlucoseRecord::class,
                BloodPressureRecord::class,
                HydrationRecord::class,
                ExerciseSessionRecord::class,
                ElevationGainedRecord::class,
                SpeedRecord::class,
                PowerRecord::class,
                StepsCadenceRecord::class,
                CyclingPedalingCadenceRecord::class,
            ),
        );

        companion object {
            fun fromName(raw: String?): RebuildScope? =
                raw?.let { name -> entries.firstOrNull { it.name == name } }
        }
    }

    private const val BODY_COMP_RESYNC_WORK_NAME = "HealthConnectBodyCompResync"

    data class CleanupReport(
        val clearedRecordTypes: Int,
        val skippedUnpermittedTypes: Int,
        val failedRecordTypes: Int,
        val resetDataTypes: Set<HealthConnectDataType> = emptySet(),
        val reexportDataTypes: Set<HealthConnectDataType> = resetDataTypes,
        val failedDataTypes: Set<HealthConnectDataType> = emptySet(),
        val skippedDataTypes: Set<HealthConnectDataType> = emptySet(),
    )

    internal fun recordClassesForDataType(dataType: HealthConnectDataType): Set<KClass<out Record>> = when (dataType) {
        HealthConnectDataType.ACTIVITY -> setOf(
            StepsRecord::class,
            HeartRateRecord::class,
            ExerciseSessionRecord::class,
            TotalCaloriesBurnedRecord::class,
            DistanceRecord::class,
        )
        HealthConnectDataType.SLEEP -> setOf(SleepSessionRecord::class)
        HealthConnectDataType.VO2MAX -> setOf(Vo2MaxRecord::class)
        HealthConnectDataType.HRV -> setOf(HeartRateVariabilityRmssdRecord::class)
        HealthConnectDataType.WEIGHT -> setOf(WeightRecord::class)
        HealthConnectDataType.BODY_COMPOSITION -> setOf(
            BodyFatRecord::class,
            BodyWaterMassRecord::class,
            LeanBodyMassRecord::class,
            BoneMassRecord::class,
            BasalMetabolicRateRecord::class,
        )
        HealthConnectDataType.SPO2 -> setOf(OxygenSaturationRecord::class)
        HealthConnectDataType.RESPIRATORY_RATE -> setOf(RespiratoryRateRecord::class)
        HealthConnectDataType.RESTING_HEART_RATE -> setOf(RestingHeartRateRecord::class)
        HealthConnectDataType.BASAL_METABOLIC_RATE -> setOf(BasalMetabolicRateRecord::class)
        HealthConnectDataType.BLOOD_GLUCOSE -> setOf(BloodGlucoseRecord::class)
        HealthConnectDataType.BLOOD_PRESSURE -> setOf(BloodPressureRecord::class)
        HealthConnectDataType.HYDRATION -> setOf(HydrationRecord::class)
        HealthConnectDataType.TEMPERATURE -> setOf(BodyTemperatureRecord::class, SkinTemperatureRecord::class)
        HealthConnectDataType.WORKOUTS -> setOf(
            ExerciseSessionRecord::class,
            DistanceRecord::class,
            HeartRateRecord::class,
            TotalCaloriesBurnedRecord::class,
            ActiveCaloriesBurnedRecord::class,
            ElevationGainedRecord::class,
            SpeedRecord::class,
            PowerRecord::class,
            StepsRecord::class,
            StepsCadenceRecord::class,
            CyclingPedalingCadenceRecord::class,
        )
    }

    /**
     * Enqueues a background `BODY_COMPOSITION` full-history upsert so previously synced
     * `BodyFatRecord` / `LeanBodyMassRecord` / `BodyWaterMassRecord` / `BoneMassRecord` /
     * `BasalMetabolicRateRecord` entries reflect updated (or reset) waist/neck/hip calibration.
     *
     * Uses a dedicated unique work name with [ExistingWorkPolicy.REPLACE] so rapid consecutive
     * calibration edits coalesce into a single run; actual execution is serialized with all other
     * Health Connect workers via [HealthConnectSyncWorker.syncMutex]. Does not rely on stale
     * cached permission prefs (the worker verifies live grants before writing).
     */
    fun enqueueBodyCompositionResync(context: Context): Boolean {
        val appCtx = context.applicationContext
        val prefs = runCatching { GBApplication.getPrefs() }.getOrNull() ?: return false
        if (!prefs.getBoolean(GBPrefs.HEALTH_CONNECT_ENABLED, false)) return false

        val selected = prefs.getStringSet(GBPrefs.HEALTH_CONNECT_DEVICE_SELECTION, emptySet())
        if (selected.isNullOrEmpty()) return false

        val data = Data.Builder()
            .putBoolean("initial_sync", true)
            .putLong(
                HealthConnectSyncWorker.INPUT_BACKFILL_START_EPOCH_SECONDS,
                HealthConnectSyncWorker.BACKFILL_ALL_HISTORY,
            )
            .putStringArray(
                HealthConnectSyncWorker.INPUT_DATA_TYPES,
                arrayOf(HealthConnectDataType.BODY_COMPOSITION.name),
            )
            .build()

        val request = OneTimeWorkRequest.Builder(HealthConnectSyncWorker::class.java)
            .setInputData(data)
            .addTag(HEALTH_CONNECT_SYNC_WORKER_TAG)
            .build()

        WorkManager.getInstance(appCtx).enqueueUniqueWork(
            BODY_COMP_RESYNC_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request,
        )
        LOG.info("Enqueued Health Connect BODY_COMPOSITION resync after body calibration update.")
        return true
    }

    /**
     * Enqueues a serialized WorkManager job that deletes ONLY VitaBridge-owned Health Connect
     * records within [scope], resets the matching incremental cursors, and re-exports clean data
     * from local SQLite.
     */
    fun enqueueRebuild(context: Context, scope: RebuildScope) {
        val data = Data.Builder()
            .putBoolean("initial_sync", true)
            .putString(HealthConnectSyncWorker.INPUT_REBUILD_SCOPE, scope.name)
            .build()

        val request = OneTimeWorkRequest.Builder(HealthConnectSyncWorker::class.java)
            .setInputData(data)
            .addTag(HEALTH_CONNECT_SYNC_WORKER_TAG)
            .build()

        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            HEALTH_CONNECT_ONETIME_WORK_NAME,
            ExistingWorkPolicy.KEEP,
            request,
        )
        LOG.info("Enqueued Health Connect cleanup & rebuild for scope={}", scope.name)
    }

    /**
     * Deletes all Health Connect records written by THIS app's package inside [scope] (Android
     * Health Connect enforces package-ownership isolation, so third-party apps' records are never
     * touched) and clears matching local incremental sync cursors.
     */
    suspend fun deleteOwnedRecordsAndResetCursors(
        context: Context,
        healthConnectClient: HealthConnectClient,
        scope: RebuildScope,
        nowProvider: () -> Instant = { Instant.now() },
        resetLocalCursors: (Set<HealthConnectDataType>) -> Unit = ::resetSyncCursorsInDb,
    ): CleanupReport {
        val granted = try {
            healthConnectClient.permissionController.getGrantedPermissions()
        } catch (c: CancellationException) {
            throw c
        } catch (e: Exception) {
            LOG.warn("Could not read live HC permissions during rebuild; falling back to cached set", e)
            GBApplication.getPrefs().preferences.getStringSet(
                HealthConnectPermissionManager.PREF_KEY_LAST_GRANTED_HC_PERMISSIONS,
                emptySet(),
            ).orEmpty()
        }

        val endBound = nowProvider().plusSeconds(86_400L)
        val filter = TimeRangeFilter.between(Instant.EPOCH, endBound)
        var cleared = 0
        var skipped = 0
        var failed = 0
        val clearedClasses = LinkedHashSet<KClass<out Record>>()
        val failedClasses = LinkedHashSet<KClass<out Record>>()
        val skippedClasses = LinkedHashSet<KClass<out Record>>()

        for (recordClass in scope.recordClasses) {
            val writePerm = HealthPermission.getWritePermission(recordClass)
            if (writePerm !in granted) {
                skipped++
                skippedClasses.add(recordClass)
                continue
            }
            try {
                healthConnectClient.deleteRecords(recordClass, filter)
                cleared++
                clearedClasses.add(recordClass)
            } catch (c: CancellationException) {
                throw c
            } catch (e: Exception) {
                LOG.warn("Failed deleting VitaBridge-owned HC records for {}", recordClass.simpleName, e)
                failed++
                failedClasses.add(recordClass)
            }
        }

        // Reset cursors & SleepSessionRow mappings ONLY for data types whose associated record
        // classes ALL cleared (never drop frozen SleepSession clientRecordIds when skipped/failed).
        // Re-export any data type where at least one associated record class was actually cleared
        // so partial grants (e.g. BodyFat granted without BoneMass) never leave cleared rows empty.
        val failedDataTypes = scope.dataTypes
            .filterTo(LinkedHashSet()) { dt -> recordClassesForDataType(dt).any { it in failedClasses } }
        val skippedDataTypes = scope.dataTypes
            .filterTo(LinkedHashSet()) { dt ->
                dt !in failedDataTypes && recordClassesForDataType(dt).any { it in skippedClasses }
            }
        val resettableDataTypes = scope.dataTypes
            .filterTo(LinkedHashSet()) { dt ->
                val classes = recordClassesForDataType(dt)
                classes.isNotEmpty() && classes.all { it in clearedClasses }
            }
        val reexportDataTypes = scope.dataTypes
            .filterTo(LinkedHashSet()) { dt ->
                recordClassesForDataType(dt).any { it in clearedClasses }
            }

        if (resettableDataTypes.isNotEmpty()) {
            runCatching { resetLocalCursors(resettableDataTypes) }
                .onFailure { LOG.warn("Failed resetting local HC sync cursors for {}", scope.name, it) }
        }

        return CleanupReport(
            clearedRecordTypes = cleared,
            skippedUnpermittedTypes = skipped,
            failedRecordTypes = failed,
            resetDataTypes = resettableDataTypes,
            reexportDataTypes = reexportDataTypes,
            failedDataTypes = failedDataTypes,
            skippedDataTypes = skippedDataTypes,
        )
    }

    private fun resetSyncCursorsInDb(dataTypes: Set<HealthConnectDataType>) {
        if (dataTypes.isEmpty()) return
        val typeNames = dataTypes.map { it.name }
        GBApplication.acquireDB().use { db ->
            val syncStateDao = db.daoSession.healthConnectSyncStateDao
            if (dataTypes.size == HealthConnectDataType.entries.size) {
                syncStateDao.deleteAll()
            } else {
                syncStateDao.queryBuilder()
                    .where(HealthConnectSyncStateDao.Properties.DataType.`in`(typeNames))
                    .buildDelete()
                    .executeDeleteWithoutDetachingEntities()
            }
            if (HealthConnectDataType.SLEEP in dataTypes) {
                db.daoSession.healthConnectSleepSessionDao.deleteAll()
            }
            if (HealthConnectDataType.WORKOUTS in dataTypes) {
                db.daoSession.healthConnectWorkoutSyncFailureDao.deleteAll()
            }
            db.daoSession.clear()
        }
    }
}
