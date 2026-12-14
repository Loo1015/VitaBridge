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
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Background worker for on-demand historical cloud backfill (`90d` / `1y` / `all`).
 *
 * - Phase 1 (`counting`): scans whitelisted records in the requested range to calculate total
 *   record count and earliest local date.
 * - Phase 2 (`uploading`): pushes newest -> oldest in 30-day slices (sub-chunked to <= 300 items
 *   and <= 850 KB UTF-8 JSON, gzip-compressed) with `mode="backfill"` so records expire after
 *   `BACKFILL_RETENTION_DAYS` (default 7d) and NEVER spam `health_events`.
 * - Deterministic `delivery_id` + persisted cursor date support safe cancellation and idempotent resume.
 */
class VitaBridgeCloudBackfillWorker(
    context: Context,
    workerParams: WorkerParameters,
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        val appCtx = applicationContext
        val prefs = VitaBridgePrefs(appCtx)
        val secrets = VitaBridgeSecretStore(appCtx)
        val session = runCatching { secrets.cloudV1Session() }.getOrNull()
            ?: return Result.failure(errorData("Not signed in to VitaBridge cloud server"))

        val rangeKey = inputData.getString(INPUT_RANGE)?.takeIf { it.isNotBlank() } ?: RANGE_90D
        val resumeRequested = inputData.getBoolean(INPUT_RESUME, false)
        val zoneId = ZoneId.systemDefault()
        val today = LocalDate.now(zoneId)
        val user = VitaBridgeCloudCollector.loadUserContext(appCtx, prefs)

        val resolvedStart = VitaBridgeCloudCollector.resolveStartDate(rangeKey, today, zoneId, context = appCtx)
        val effectiveEnd = if (resumeRequested &&
            prefs.cloudBackfillResumeRange == rangeKey &&
            prefs.cloudBackfillResumeCursorDate.isNotBlank()
        ) {
            runCatching { LocalDate.parse(prefs.cloudBackfillResumeCursorDate) }
                .getOrDefault(today)
                .let { if (it.isAfter(today)) today else it }
        } else {
            prefs.clearCloudBackfillCheckpoint()
            today
        }

        val slices = VitaBridgeCloudCollector.reverseDateSlices(resolvedStart, effectiveEnd, SLICE_DAYS)
        if (slices.isEmpty()) {
            prefs.clearCloudBackfillCheckpoint()
            val done = progressData(
                state = STATE_COMPLETED,
                range = rangeKey,
                uploaded = prefs.cloudBackfillResumeUploaded,
                total = prefs.cloudBackfillResumeTotal,
                currentMonth = MONTH_FMT.format(resolvedStart),
                earliestDate = resolvedStart.toString(),
            )
            setProgress(done)
            return Result.success(done)
        }

        // Phase 1: Count target whitelisted records & find actual earliest date.
        setProgress(
            progressData(
                state = STATE_COUNTING,
                range = rangeKey,
                uploaded = if (resumeRequested) prefs.cloudBackfillResumeUploaded else 0,
                total = if (resumeRequested) prefs.cloudBackfillResumeTotal else 0,
                currentMonth = MONTH_FMT.format(effectiveEnd),
                earliestDate = resolvedStart.toString(),
            ),
        )

        val sliceCounts = IntArray(slices.size)
        var remainingTotal = 0
        var actualEarliest: LocalDate? = null
        try {
            for (idx in slices.indices) {
                if (isStopped) return Result.failure(cancelledData(rangeKey, prefs))
                val (sStart, sEnd) = slices[idx]
                val records = VitaBridgeCloudCollector.collectSlice(
                    context = appCtx,
                    startDate = sStart,
                    endDate = sEnd,
                    zoneId = zoneId,
                    user = user,
                    includeHighResSeries = false,
                    includeTrackDetails = false,
                    isCancelled = { isStopped },
                )
                sliceCounts[idx] = records.size
                remainingTotal += records.size
                for (r in records) {
                    val d = runCatching { LocalDate.parse(r.localDate) }.getOrNull() ?: continue
                    if (actualEarliest == null || d.isBefore(actualEarliest)) actualEarliest = d
                }
            }
        } catch (cancel: CancellationException) {
            throw cancel
        }

        val priorUploaded = if (resumeRequested) prefs.cloudBackfillResumeUploaded else 0
        val grandTotal = (priorUploaded + remainingTotal).coerceAtLeast(priorUploaded)
        val earliestStr = actualEarliest?.toString()
            ?: prefs.cloudBackfillResumeEarliestDate.ifBlank { resolvedStart.toString() }

        if (remainingTotal == 0) {
            prefs.clearCloudBackfillCheckpoint()
            val done = progressData(
                state = STATE_COMPLETED,
                range = rangeKey,
                uploaded = priorUploaded,
                total = grandTotal,
                currentMonth = MONTH_FMT.format(resolvedStart),
                earliestDate = earliestStr,
            )
            setProgress(done)
            return Result.success(done)
        }

        // Persist initial checkpoint so interruption resumes smoothly.
        prefs.cloudBackfillResumeRange = rangeKey
        prefs.cloudBackfillResumeCursorDate = effectiveEnd.toString()
        prefs.cloudBackfillResumeUploaded = priorUploaded
        prefs.cloudBackfillResumeTotal = grandTotal
        prefs.cloudBackfillResumeEarliestDate = earliestStr

        val client = VitaBridgeCloudClient(session.server)
        var uploaded = priorUploaded

        setProgress(
            progressData(
                state = STATE_UPLOADING,
                range = rangeKey,
                uploaded = uploaded,
                total = grandTotal,
                currentMonth = MONTH_FMT.format(effectiveEnd),
                earliestDate = earliestStr,
            ),
        )

        for (idx in slices.indices) {
            if (isStopped) return Result.failure(cancelledData(rangeKey, prefs))
            if (sliceCounts[idx] == 0) {
                val nextCursor = slices[idx].first.minusDays(1L)
                prefs.cloudBackfillResumeCursorDate = nextCursor.toString()
                continue
            }

            val (sStart, sEnd) = slices[idx]
            // Serialize each slice with live calibration delivery so neither can overwrite
            // the other's payload with data collected before an intervening calibration edit.
            val failure = VitaBridgeSyncCoordinator.withCloudDeliveryLock {
                val currentMonth = MONTH_FMT.format(sEnd)
                val records = VitaBridgeCloudCollector.collectSlice(
                    context = appCtx,
                    startDate = sStart,
                    endDate = sEnd,
                    zoneId = zoneId,
                    user = VitaBridgeCloudCollector.loadUserContext(appCtx, prefs),
                    includeHighResSeries = false,
                    includeTrackDetails = true,
                    isCancelled = { isStopped },
                )
                if (records.isEmpty()) {
                    prefs.cloudBackfillResumeCursorDate = sStart.minusDays(1L).toString()
                    return@withCloudDeliveryLock null
                }

                val sentAt = VitaBridgeJson.formatTimestamp(Instant.now(), zoneId)
                val chunks = VitaBridgeCloudPayloadBuilder.buildChunkedIngestBodies(
                    deliveryIdPrefix = "bf:${session.accountId}:$rangeKey:$sStart:$sEnd",
                    mode = VitaBridgeCloudPayloadBuilder.MODE_BACKFILL,
                    timezone = zoneId.id,
                    sentAt = sentAt,
                    records = records,
                    maxItems = VitaBridgeCloudClient.SAFE_CHUNK_MAX_ITEMS,
                    maxBytes = VitaBridgeCloudClient.SAFE_CHUNK_MAX_BYTES,
                )

                var recordOffset = 0
                for ((bodyJson, chunkRecordCount) in chunks) {
                    if (isStopped) return@withCloudDeliveryLock Result.failure(cancelledData(rangeKey, prefs))
                    try {
                        val result = client.executeWithAutoRefresh(secrets, expectedSession = session) { accessToken ->
                            client.ingest(accessToken, bodyJson, gzip = true)
                        }
                        if (!result.deduplicated) {
                            val sentRecords = records.subList(recordOffset, recordOffset + chunkRecordCount)
                            val affectedDates = VitaBridgeBodyCalibrationResync.replacementRecords(sentRecords)
                                .mapTo(HashSet()) { it.localDate }
                            prefs.recordCloudBackfillDates(session, affectedDates, Instant.now())
                        }
                        recordOffset += chunkRecordCount
                        uploaded = (uploaded + chunkRecordCount).coerceAtMost(grandTotal)
                        prefs.cloudBackfillResumeUploaded = uploaded
                        setProgress(
                            progressData(
                                state = STATE_UPLOADING,
                                range = rangeKey,
                                uploaded = uploaded,
                                total = grandTotal,
                                currentMonth = currentMonth,
                                earliestDate = earliestStr,
                            ),
                        )
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (err: Exception) {
                        val outcome = VitaBridgeCloudClient.outcomeFromThrowable(appCtx, err)
                        val reason = when (outcome) {
                            is DeliveryOutcome.PermanentFailure -> outcome.reason
                            is DeliveryOutcome.RetryableFailure -> outcome.reason
                            is DeliveryOutcome.Skipped -> outcome.reason
                            is DeliveryOutcome.Success -> outcome.details
                        }
                        LOG.warn("Cloud backfill failed on slice {}..{}: {}", sStart, sEnd, reason)
                        VitaBridgeHealthStore(appCtx).recordDelivery(
                            sinkId = VitaBridgePrefs.SINK_CLOUD,
                            timestampMs = System.currentTimeMillis(),
                            kind = "backfill",
                            eventType = rangeKey,
                            recordCount = uploaded,
                            outcome = outcome,
                        )
                        return@withCloudDeliveryLock Result.failure(
                            progressData(
                                state = STATE_FAILED,
                                range = rangeKey,
                                uploaded = uploaded,
                                total = grandTotal,
                                currentMonth = currentMonth,
                                earliestDate = earliestStr,
                                errorMessage = reason,
                            ),
                        )
                    }
                }

                // Advance checkpoint strictly after every chunk in this 30-day slice succeeded.
                prefs.cloudBackfillResumeCursorDate = sStart.minusDays(1L).toString()
                null
            }
            if (failure != null) return failure
        }

        prefs.clearCloudBackfillCheckpoint()
        VitaBridgeHealthStore(appCtx).recordDelivery(
            sinkId = VitaBridgePrefs.SINK_CLOUD,
            timestampMs = System.currentTimeMillis(),
            kind = "backfill",
            eventType = rangeKey,
            recordCount = uploaded,
            outcome = DeliveryOutcome.Success("Backfill $rangeKey ($uploaded)", httpCode = 200),
        )
        val completed = progressData(
            state = STATE_COMPLETED,
            range = rangeKey,
            uploaded = uploaded,
            total = grandTotal.coerceAtLeast(uploaded),
            currentMonth = MONTH_FMT.format(actualEarliest ?: resolvedStart),
            earliestDate = earliestStr,
        )
        setProgress(completed)
        return Result.success(completed)
    }

    private fun cancelledData(range: String, prefs: VitaBridgePrefs): Data = progressData(
        state = STATE_CANCELLED,
        range = range,
        uploaded = prefs.cloudBackfillResumeUploaded,
        total = prefs.cloudBackfillResumeTotal,
        currentMonth = prefs.cloudBackfillResumeCursorDate.take(7),
        earliestDate = prefs.cloudBackfillResumeEarliestDate,
    )

    private fun errorData(message: String): Data = Data.Builder()
        .putString(KEY_STATE, STATE_FAILED)
        .putString(KEY_ERROR_MESSAGE, message)
        .build()

    companion object {
        private val LOG = LoggerFactory.getLogger(VitaBridgeCloudBackfillWorker::class.java)
        private val MONTH_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM")

        const val UNIQUE_WORK_NAME = "VitaBridgeCloudBackfill"
        const val SLICE_DAYS = 30

        const val RANGE_90D = "90d"
        const val RANGE_1Y = "1y"
        const val RANGE_ALL = "all"

        const val INPUT_RANGE = "range"
        const val INPUT_RESUME = "resume"

        const val KEY_STATE = "state"
        const val KEY_RANGE = "range"
        const val KEY_UPLOADED = "uploaded"
        const val KEY_TOTAL = "total"
        const val KEY_PERCENT = "percent"
        const val KEY_CURRENT_MONTH = "current_month"
        const val KEY_EARLIEST_DATE = "earliest_date"
        const val KEY_ERROR_MESSAGE = "error_message"

        const val STATE_COUNTING = "counting"
        const val STATE_UPLOADING = "uploading"
        const val STATE_COMPLETED = "completed"
        const val STATE_FAILED = "failed"
        const val STATE_CANCELLED = "cancelled"

        fun progressData(
            state: String,
            range: String,
            uploaded: Int,
            total: Int,
            currentMonth: String,
            earliestDate: String,
            errorMessage: String = "",
        ): Data {
            val pct = when {
                state == STATE_COMPLETED -> 100
                total <= 0 -> 0
                else -> ((uploaded.toLong() * 100L) / total.toLong()).toInt().coerceIn(0, 99)
            }
            return Data.Builder()
                .putString(KEY_STATE, state)
                .putString(KEY_RANGE, range)
                .putInt(KEY_UPLOADED, uploaded)
                .putInt(KEY_TOTAL, total)
                .putInt(KEY_PERCENT, pct)
                .putString(KEY_CURRENT_MONTH, currentMonth)
                .putString(KEY_EARLIEST_DATE, earliestDate)
                .putString(KEY_ERROR_MESSAGE, errorMessage)
                .build()
        }

        fun enqueue(context: Context, range: String, resume: Boolean = false) {
            val data = Data.Builder()
                .putString(INPUT_RANGE, range)
                .putBoolean(INPUT_RESUME, resume)
                .build()
            val req = OneTimeWorkRequestBuilder<VitaBridgeCloudBackfillWorker>()
                .setInputData(data)
                .setConstraints(
                    Constraints.Builder()
                        .setRequiredNetworkType(NetworkType.CONNECTED)
                        .build(),
                )
                .addTag(UNIQUE_WORK_NAME)
                .build()
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.REPLACE,
                req,
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context.applicationContext).cancelUniqueWork(UNIQUE_WORK_NAME)
        }
    }
}
