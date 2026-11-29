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

    const val PERIODIC_WORK_NAME = "VitaBridgePeriodicSync"
    const val ONE_TIME_WORK_NAME = "VitaBridgeOneTimeSync"

    @JvmStatic
    fun reschedulePeriodicSync(context: Context) {
        val prefs = VitaBridgePrefs(context)
        val workManager = WorkManager.getInstance(context)

        val webhookReady = prefs.webhookEnabled && prefs.webhookUrl.isNotBlank()
        val safReady = prefs.safEnabled && prefs.safTreeUri.isNotBlank()

        if (!webhookReady && !safReady) {
            LOG.info("No active VitaBridge sinks configured; cancelling periodic sync")
            workManager.cancelUniqueWork(PERIODIC_WORK_NAME)
            return
        }

        val intervalMinutes = prefs.effectivePeriodicIntervalMinutes().toLong()
        val requiredNetwork = if (webhookReady && !safReady) {
            NetworkType.CONNECTED
        } else {
            NetworkType.NOT_REQUIRED
        }

        val request = PeriodicWorkRequest.Builder(
            VitaBridgeSyncWorker::class.java,
            intervalMinutes,
            TimeUnit.MINUTES
        )
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(requiredNetwork)
                    .build()
            )
            .addTag(PERIODIC_WORK_NAME)
            .build()

        workManager.enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
        LOG.info("Scheduled VitaBridge periodic sync every {} minute(s)", intervalMinutes)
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
