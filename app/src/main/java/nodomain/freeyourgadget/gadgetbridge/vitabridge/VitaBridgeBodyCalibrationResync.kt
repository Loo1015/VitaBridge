/* SPDX-License-Identifier: AGPL-3.0-or-later */
package nodomain.freeyourgadget.gadgetbridge.vitabridge

import android.content.Context
import androidx.annotation.MainThread
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCloudPayloadBuilder.CloudDeletion
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCloudPayloadBuilder.CloudRecord
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeCalendarSheet
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodaySnapshotLoader
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeWorkoutCache
import org.slf4j.LoggerFactory
import java.time.LocalDate

internal object VitaBridgeBodyCalibrationResync {
    private val log = LoggerFactory.getLogger(VitaBridgeBodyCalibrationResync::class.java)

    @MainThread
    fun onCalibrationChanged(context: Context) {
        val appContext = context.applicationContext
        val prefs = VitaBridgePrefs(appContext)
        VitaBridgeTodaySnapshotLoader.invalidateCache()
        VitaBridgeMetricDetailRepository.invalidateCache()
        VitaBridgeCalendarSheet.invalidateCache()
        VitaBridgeWorkoutCache.invalidate()
        prefs.markCloudBodyCalibrationResync()
        VitaBridgeHealthStore(appContext).notifyUpdated()

        runCatching { VitaBridgeHealthConnectMaintenance.enqueueBodyCompositionResync(appContext) }
            .onFailure { log.warn("Could not schedule the Health Connect calibration rebuild", it) }
        if (prefs.cloudEnabled && prefs.cloudServer.isNotBlank()) {
            runCatching { VitaBridgeScheduler.triggerOneTimeSync(appContext, mode = VitaBridgeSyncWorker.MODE_CLOUD) }
                .onFailure { log.warn("Could not schedule the cloud calibration rebuild", it) }
        }
    }

    fun liveFloor(today: LocalDate, session: CloudV1Session): LocalDate =
        today.minusDays(maxOf(session.retentionDays, VitaBridgePrefs.CLOUD_INITIAL_LOOKBACK_DAYS).toLong() - 1)

    fun replacementRecords(records: List<CloudRecord>): List<CloudRecord> = records.filter {
        when (it.recordType) {
            VitaBridgeCloudPayloadBuilder.TYPE_BODY_COMPOSITION -> it.recordKey.startsWith("local:wt:")
            VitaBridgeCloudPayloadBuilder.TYPE_DAILY_SUMMARY -> it.payload.has("resting_kcal")
            else -> false
        }
    }

    fun replacementDeletions(records: List<CloudRecord>): List<CloudDeletion> =
        records.map { CloudDeletion(it.recordKey, it.recordType) }
}
