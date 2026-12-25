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
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.ingest.VitaBridgeWorkoutInboxScanner
import org.slf4j.LoggerFactory

class VitaBridgeSyncWorker(
    context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        val prefs = VitaBridgePrefs(applicationContext)
        val mode = inputData.getString(INPUT_MODE) ?: MODE_ALL

        runCatching {
            val scan = VitaBridgeWorkoutInboxScanner.scanNow(applicationContext, force = false)
            if (scan.importedCount > 0) {
                LOG.info("VitaBridgeSyncWorker imported {} new workout(s) from SAF inbox", scan.importedCount)
            }
        }.onFailure { e ->
            LOG.warn("Best-effort SAF workout inbox scan failed in sync worker", e)
        }

        val secrets = VitaBridgeSecretStore(applicationContext)
        val runCloud = (mode == MODE_ALL || mode == MODE_CLOUD) &&
            prefs.cloudEnabled &&
            prefs.cloudServer.isNotBlank() &&
            runCatching { secrets.cloudV1Session() }.getOrNull() != null
        val runWebhook = (mode == MODE_ALL || mode == MODE_WEBHOOK) &&
            prefs.webhookEnabled && prefs.webhookUrl.isNotBlank()
        val runSaf = (mode == MODE_ALL || mode == MODE_SAF) &&
            prefs.safEnabled && prefs.safTreeUri.isNotBlank()

        if (!runCloud && !runWebhook && !runSaf) {
            LOG.debug("Skipping VitaBridgeSyncWorker (mode={}): no active configured sinks", mode)
            return Result.success()
        }

        val summary = VitaBridgeSyncCoordinator(applicationContext).runSync(
            runWebhook = runWebhook,
            runSaf = runSaf,
            runCloud = runCloud,
        )
        LOG.info("VitaBridgeSyncWorker finished: {}", summary.messages.joinToString("; "))
        return if (summary.shouldRetry) Result.retry() else Result.success()
    }

    companion object {
        private val LOG = LoggerFactory.getLogger(VitaBridgeSyncWorker::class.java)
        const val INPUT_MODE = "mode"
        const val MODE_ALL = "all"
        const val MODE_CLOUD = "cloud"
        const val MODE_WEBHOOK = "webhook"
        const val MODE_SAF = "saf"
        const val MODE_INBOX = "inbox"
    }
}
