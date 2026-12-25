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
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import org.slf4j.LoggerFactory
import java.util.concurrent.TimeUnit

object VitaBridgeScheduler {
    private val LOG = LoggerFactory.getLogger(VitaBridgeScheduler::class.java)

    private const val LEGACY_PERIODIC_WORK = "VitaBridgePeriodicSync"
    private const val CLOUD_PERIODIC_WORK = "VitaBridgePeriodicSync_Cloud"
    private const val WEBHOOK_PERIODIC_WORK = "VitaBridgePeriodicSync_Webhook"
    private const val SAF_PERIODIC_WORK = "VitaBridgePeriodicSync_Saf"
    internal const val WORKOUT_INBOX_PERIODIC_WORK = "VitaBridgePeriodicSync_WorkoutInbox"
    internal const val WORKOUT_INBOX_INTERVAL_MINUTES = 60
    const val ONE_TIME_WORK_NAME = "VitaBridgeOneTimeSync"

    @JvmStatic
    fun reschedulePeriodicSync(context: Context) {
        val prefs = VitaBridgePrefs(context)
        val workManager = WorkManager.getInstance(context)

        // Cancel the combined periodic job left by older versions after an in-place update.
        workManager.cancelUniqueWork(LEGACY_PERIODIC_WORK)
        val hasCloudSession = runCatching { VitaBridgeSecretStore(context).cloudV1Session() }.getOrNull() != null
        scheduleSink(
            workManager, CLOUD_PERIODIC_WORK, VitaBridgeSyncWorker.MODE_CLOUD,
            prefs.cloudIntervalMinutes, NetworkType.CONNECTED,
            prefs.cloudEnabled && prefs.cloudServer.isNotBlank() && hasCloudSession,
        )
        scheduleSink(
            workManager, WEBHOOK_PERIODIC_WORK, VitaBridgeSyncWorker.MODE_WEBHOOK,
            prefs.webhookIntervalMinutes, NetworkType.CONNECTED,
            prefs.webhookEnabled && prefs.webhookUrl.isNotBlank()
        )
        scheduleSink(
            workManager, SAF_PERIODIC_WORK, VitaBridgeSyncWorker.MODE_SAF,
            prefs.safIntervalMinutes, NetworkType.NOT_REQUIRED,
            prefs.safEnabled && prefs.safTreeUri.isNotBlank()
        )
        scheduleSink(
            workManager, WORKOUT_INBOX_PERIODIC_WORK, VitaBridgeSyncWorker.MODE_INBOX,
            WORKOUT_INBOX_INTERVAL_MINUTES, NetworkType.NOT_REQUIRED,
            !prefs.workoutInboxTreeUri.isNullOrBlank()
        )
    }

    private fun scheduleSink(
        workManager: WorkManager,
        name: String,
        mode: String,
        intervalMinutes: Int,
        network: NetworkType,
        enabled: Boolean
    ) {
        if (!enabled) {
            workManager.cancelUniqueWork(name)
            return
        }
        val request = PeriodicWorkRequest.Builder(
            VitaBridgeSyncWorker::class.java,
            intervalMinutes.toLong(),
            TimeUnit.MINUTES
        )
            .setInputData(Data.Builder().putString(VitaBridgeSyncWorker.INPUT_MODE, mode).build())
            .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
            .addTag(name)
            .build()

        workManager.enqueueUniquePeriodicWork(name, ExistingPeriodicWorkPolicy.UPDATE, request)
        LOG.info("Scheduled VitaBridge {} sync every {} minute(s)", mode, intervalMinutes)
    }

    @JvmStatic
    fun triggerOneTimeSync(
        context: Context,
        delaySeconds: Long = 0L,
        mode: String = VitaBridgeSyncWorker.MODE_ALL
    ) {
        val data = Data.Builder()
            .putString(VitaBridgeSyncWorker.INPUT_MODE, mode)
            .build()

        val builder = OneTimeWorkRequest.Builder(VitaBridgeSyncWorker::class.java)
            .setInputData(data)
            .addTag(ONE_TIME_WORK_NAME)

        if (delaySeconds > 0) {
            builder.setInitialDelay(delaySeconds, TimeUnit.SECONDS)
        }

        WorkManager.getInstance(context).enqueueUniqueWork(
            ONE_TIME_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            builder.build()
        )
    }
}
