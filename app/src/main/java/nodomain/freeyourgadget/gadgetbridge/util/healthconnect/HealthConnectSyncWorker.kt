/*  Copyright (C) 2025-2026 Gideon Zenz

    This file is part of Gadgetbridge.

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
package nodomain.freeyourgadget.gadgetbridge.util.healthconnect

import android.app.Notification
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.health.connect.client.HealthConnectClient
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthConnectMaintenance
import org.slf4j.LoggerFactory
import java.util.function.BiConsumer

class HealthConnectSyncWorker(context: Context, workerParams: WorkerParameters) :
    CoroutineWorker(context, workerParams) {

    companion object {
        private val LOG = LoggerFactory.getLogger(HealthConnectSyncWorker::class.java)
        private const val NOTIFICATION_ID = 123
        const val INPUT_DEVICE_ADDRESS = "device_address"
        const val INPUT_BACKFILL_START_EPOCH_SECONDS = "backfill_start_epoch_seconds"
        const val INPUT_DATA_TYPES = "data_types"
        const val INPUT_REBUILD_SCOPE = "rebuild_scope"
        const val BACKFILL_ALL_HISTORY = -1L

        // Serializes all Health Connect sync/resync/rebuild workers even when enqueued under
        // distinct unique work names (NewDataReceiver, VitaBridgeEventWorker, calibration resync).
        private val syncMutex = Mutex()

        internal suspend fun tryPromoteForeground(promote: suspend () -> Unit): Boolean {
            return runCatching {
                promote()
                true
            }.getOrElse { e ->
                when (e) {
                    is CancellationException -> throw e
                    is IllegalStateException, is SecurityException -> {
                        LOG.warn(
                            "Unable to promote HealthConnectSyncWorker to foreground; degrading to background execution: {}",
                            e.message,
                            e,
                        )
                        false
                    }
                    else -> throw e
                }
            }
        }
    }

    override suspend fun doWork(): Result {
        LOG.info("Health Connect sync worker started")

        return try {
            performSync()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            LOG.error("Health Connect sync worker failed", e)
            Result.failure()
        }
    }

    private suspend fun performSync(): Result {
        val prefs = GBApplication.getPrefs()

        if (!prefs.getBoolean(GBPrefs.HEALTH_CONNECT_ENABLED, false)) {
            LOG.info("Health Connect is disabled, aborting sync.")
            return Result.failure()
        }

        tryPromoteForeground { setForeground(createForegroundInfo()) }
        setProgress(
            Data.Builder().putString("progress", applicationContext.getString(R.string.health_connect_syncing)).build()
        )

        val healthConnectClient = HealthConnectClientProvider.healthConnectInit(applicationContext)
        if (healthConnectClient == null) {
            LOG.error("SyncWorker: HealthConnectClient is null, cannot perform HC sync")
            return Result.success()
        }

        val retryCalibrationRebuild = syncMutex.withLock {
            try {
                performHealthConnectSync(healthConnectClient)
            } finally {
                HealthConnectWorkoutSync.notifyStateChanged(applicationContext)
            }
        }
        if (retryCalibrationRebuild) return Result.retry()
        LOG.info("Health Connect sync worker finished successfully.")
        return Result.success()
    }

    private suspend fun performHealthConnectSync(healthConnectClient: HealthConnectClient): Boolean {
        LOG.info("SyncWorker: Starting HC data sync")

        // Extract device address from input data, if provided
        val deviceAddress = inputData.getString(INPUT_DEVICE_ADDRESS)
        if (!deviceAddress.isNullOrEmpty()) {
            LOG.info("SyncWorker: Syncing specific device: {}", deviceAddress)
        } else {
            LOG.info("SyncWorker: Syncing all selected devices")
        }

        var failedCleanupLabel: String? = null
        val summaryCallback = BiConsumer<String, Boolean> { summary, inProgress ->
            val decorated = if (!inProgress && !failedCleanupLabel.isNullOrBlank()) {
                "$summary ($failedCleanupLabel)"
            } else {
                summary
            }
            if (!inProgress) {
                GBApplication.getPrefs().preferences.edit()
                    .putString(GBPrefs.HEALTH_CONNECT_SYNC_STATUS, decorated)
                    .apply()
            }
            setProgressAsync(Data.Builder().putString("progress", decorated).build())
        }

        val rebuildScope = VitaBridgeHealthConnectMaintenance.RebuildScope.fromName(
            inputData.getString(INPUT_REBUILD_SCOPE)
        )
        val calibrationRebuild = rebuildScope == VitaBridgeHealthConnectMaintenance.RebuildScope.BODY_COMPOSITION_AND_BMR
        val explicitTypes = inputData.getStringArray(INPUT_DATA_TYPES)
            ?.mapNotNull { name ->
                runCatching { HealthConnectPermissionManager.HealthConnectDataType.valueOf(name) }.getOrNull()
            }
            ?.toSet()
            ?.takeIf { it.isNotEmpty() }

        val effectiveBackfillStart: Long?
        val effectiveDataTypes: Set<HealthConnectPermissionManager.HealthConnectDataType>?
        val persistCursor: Boolean

        if (rebuildScope != null) {
            val cleaningMsg = applicationContext.getString(R.string.vb_r2_hc_rebuild_cleaning_progress)
            setProgressAsync(Data.Builder().putString("progress", cleaningMsg).build())
            val report = VitaBridgeHealthConnectMaintenance.deleteOwnedRecordsAndResetCursors(
                context = applicationContext,
                healthConnectClient = healthConnectClient,
                scope = rebuildScope,
            )
            LOG.info(
                "SyncWorker: HC rebuild cleanup finished for scope={} (deletedTypes={}, failedTypes={}, resetDataTypes={})",
                rebuildScope.name,
                report.clearedRecordTypes,
                report.failedRecordTypes,
                report.resetDataTypes.size,
            )
            if (report.failedDataTypes.isNotEmpty()) {
                failedCleanupLabel = "cleanup failed: ${report.failedDataTypes.joinToString(", ") { it.name }}"
            }
            if (report.reexportDataTypes.isEmpty()) {
                val baseMsg = if (report.failedDataTypes.isNotEmpty()) {
                    applicationContext.getString(R.string.health_connect_finished_with_errors)
                } else {
                    applicationContext.getString(R.string.health_connect_no_permissions)
                }
                summaryCallback.accept(baseMsg, false)
                return calibrationRebuild && report.failedRecordTypes > 0
            }
            val reexportMsg = applicationContext.getString(R.string.vb_r2_hc_rebuild_reexport_progress)
            setProgressAsync(Data.Builder().putString("progress", reexportMsg).build())
            effectiveBackfillStart = BACKFILL_ALL_HISTORY
            effectiveDataTypes = if (rebuildScope == VitaBridgeHealthConnectMaintenance.RebuildScope.ALL &&
                report.failedDataTypes.isEmpty() &&
                report.skippedDataTypes.isEmpty()
            ) {
                null
            } else {
                report.reexportDataTypes
            }
            persistCursor = report.reexportDataTypes == report.resetDataTypes
        } else {
            effectiveBackfillStart = inputData.getLong(INPUT_BACKFILL_START_EPOCH_SECONDS, Long.MIN_VALUE)
                .takeUnless { it == Long.MIN_VALUE }
            effectiveDataTypes = explicitTypes
            persistCursor = false
        }

        // Refresh cached permission set if user updated Health Connect grants in system settings.
        runCatching { HealthConnectPermissionManager.checkPermissionChange(applicationContext) }

        val synced = HealthConnectUtils().healthConnectDataSync(
            applicationContext,
            healthConnectClient,
            summaryCallback,
            this,
            deviceAddress,
            backfillStartEpochSeconds = effectiveBackfillStart,
            dataTypesFilter = effectiveDataTypes,
            persistCursorOnBackfill = persistCursor
        )
        LOG.info("SyncWorker: HC data sync completed")
        return calibrationRebuild && (failedCleanupLabel != null || !synced)
    }

    private fun createForegroundInfo(): ForegroundInfo {
        val context = applicationContext
        val channelId = GB.NOTIFICATION_CHANNEL_ID_HEALTH_CONNECT_SYNC
        val title = context.getString(R.string.health_connect_sync_notification_title)
        val message = context.getString(R.string.health_connect_sync_notification_message)

        val notification: Notification = NotificationCompat.Builder(context, channelId)
            .setContentTitle(title)
            .setContentText(message)
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }
}
