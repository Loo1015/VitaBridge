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
 * - Resolves the requested date range into 30-day slices (emitting brief `counting` state while
 *   resolving the start boundary), without a redundant full history double-scan.
 * - Uploads newest -> oldest in a single pass per slice (sub-chunked to <= 300 items and
 *   <= 850 KB UTF-8 JSON, gzip-compressed) with `mode="backfill"` so records expire after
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
        val hasValidCheckpoint = resumeRequested &&
            prefs.cloudBackfillResumeRange == rangeKey &&
            prefs.cloudBackfillResumeCursorDate.isNotBlank()
        val effectiveEnd = if (hasValidCheckpoint) {
            runCatching { LocalDate.parse(prefs.cloudBackfillResumeCursorDate) }
                .getOrDefault(today)
                .let { if (it.isAfter(today)) today else it }
        } else {
            prefs.clearCloudBackfillCheckpoint()
            today
        }

        val priorUploaded = if (hasValidCheckpoint) prefs.cloudBackfillResumeUploaded else 0
        val priorTotal = if (hasValidCheckpoint) prefs.cloudBackfillResumeTotal else 0
        var actualEarliest: LocalDate? = if (hasValidCheckpoint) {
            prefs.cloudBackfillResumeEarliestDate
                .takeIf { it.isNotBlank() }
                ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        } else {
            null
        }

        // Briefly report counting state while resolving the start boundary for the requested range.
        setProgress(
            progressData(
                state = STATE_COUNTING,
                range = rangeKey,
                uploaded = priorUploaded,
                total = priorTotal,
                currentMonth = MONTH_FMT.format(effectiveEnd),
                earliestDate = actualEarliest?.toString().orEmpty(),
            ),
        )

        val resolvedStart = VitaBridgeCloudCollector.resolveStartDate(rangeKey, today, zoneId, context = appCtx)
        if (isStopped) return Result.failure(cancelledData(rangeKey, prefs))

        val allSlices = VitaBridgeCloudCollector.reverseDateSlices(resolvedStart, today, SLICE_DAYS)
        val slices = VitaBridgeCloudCollector.reverseDateSlices(resolvedStart, effectiveEnd, SLICE_DAYS)
        if (isStopped) return Result.failure(cancelledData(rangeKey, prefs))

        val displayEarliest = resolvedStart.toString()
        if (slices.isEmpty()) {
            prefs.clearCloudBackfillCheckpoint()
            val done = progressData(
                state = STATE_COMPLETED,
                range = rangeKey,
                uploaded = priorUploaded,
                total = priorUploaded,
                currentMonth = MONTH_FMT.format(resolvedStart),
                earliestDate = actualEarliest?.toString() ?: displayEarliest,
            )
            setProgress(done)
            return Result.success(done)
        }

        val totalSlices = allSlices.size.coerceAtLeast(slices.size)
        val priorCompletedSlices = (totalSlices - slices.size).coerceAtLeast(0)
        var uploaded = priorUploaded
        var knownTotal = priorTotal.coerceAtLeast(priorUploaded)

        // Persist initial checkpoint so interruption resumes smoothly.
        prefs.cloudBackfillResumeRange = rangeKey
        prefs.cloudBackfillResumeCursorDate = effectiveEnd.toString()
        prefs.cloudBackfillResumeUploaded = priorUploaded
        prefs.cloudBackfillResumeTotal = knownTotal
        actualEarliest?.let { prefs.cloudBackfillResumeEarliestDate = it.toString() }

        val client = VitaBridgeCloudClient(session.server)

        setProgress(
            progressData(
                state = STATE_UPLOADING,
                range = rangeKey,
                uploaded = uploaded,
                total = knownTotal,
                currentMonth = MONTH_FMT.format(effectiveEnd),
                earliestDate = actualEarliest?.toString() ?: displayEarliest,
                percent = computeSlicePercent(priorCompletedSlices, totalSlices),
            ),
        )

        for (idx in slices.indices) {
            if (isStopped) {
                return Result.failure(
                    cancelledData(rangeKey, prefs, computeSlicePercent(priorCompletedSlices + idx, totalSlices)),
                )
            }

            val completedBeforeSlice = priorCompletedSlices + idx
            val (sStart, sEnd) = slices[idx]
            // Serialize each slice with live calibration delivery so neither can overwrite
            // the other's payload with data collected before an intervening calibration edit.
            val failure = VitaBridgeSyncCoordinator.withCloudDeliveryLock {
                if (isStopped) {
                    return@withCloudDeliveryLock Result.failure(
                        cancelledData(rangeKey, prefs, computeSlicePercent(completedBeforeSlice, totalSlices)),
                    )
                }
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
                // Always check cancellation BEFORE treating an empty list as a completed slice,
                // otherwise stopping mid-slice would advance the cursor past un-uploaded records.
                if (isStopped) {
                    return@withCloudDeliveryLock Result.failure(
                        cancelledData(rangeKey, prefs, computeSlicePercent(completedBeforeSlice, totalSlices)),
                    )
                }
                if (records.isEmpty()) {
                    prefs.cloudBackfillResumeCursorDate = sStart.minusDays(1L).toString()
                    setProgress(
                        progressData(
                            state = STATE_UPLOADING,
                            range = rangeKey,
                            uploaded = uploaded,
                            total = knownTotal,
                            currentMonth = currentMonth,
                            earliestDate = actualEarliest?.toString() ?: displayEarliest,
                            percent = computeSlicePercent(completedBeforeSlice + 1, totalSlices),
                        ),
                    )
                    return@withCloudDeliveryLock null
                }

                knownTotal = (uploaded + records.size).coerceAtLeast(knownTotal)
                prefs.cloudBackfillResumeTotal = knownTotal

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
                    if (isStopped) {
                        return@withCloudDeliveryLock Result.failure(
                            cancelledData(
                                rangeKey,
                                prefs,
                                computeSlicePercent(completedBeforeSlice, totalSlices, recordOffset, records.size),
                            ),
                        )
                    }
                    try {
                        val result = client.executeWithAutoRefresh(secrets, expectedSession = session) { accessToken ->
                            client.ingest(accessToken, bodyJson, gzip = true)
                        }
                        val sentRecords = records.subList(recordOffset, recordOffset + chunkRecordCount)
                        if (!result.deduplicated) {
                            val affectedDates = VitaBridgeBodyCalibrationResync.replacementRecords(sentRecords)
                                .mapTo(HashSet()) { it.localDate }
                            prefs.recordCloudBackfillDates(session, affectedDates, Instant.now())
                        }
                        for (r in sentRecords) {
                            val d = runCatching { LocalDate.parse(r.localDate) }.getOrNull() ?: continue
                            val currentEarliest = actualEarliest
                            if (currentEarliest == null || d.isBefore(currentEarliest)) {
                                actualEarliest = d
                            }
                        }
                        actualEarliest?.let { prefs.cloudBackfillResumeEarliestDate = it.toString() }
                        recordOffset += chunkRecordCount
                        val accounting = accountUploadedChunk(
                            uploaded = uploaded,
                            knownTotal = knownTotal,
                            chunkRecordCount = chunkRecordCount,
                            deduplicated = result.deduplicated,
                        )
                        uploaded = accounting.uploaded
                        knownTotal = accounting.knownTotal
                        prefs.cloudBackfillResumeUploaded = uploaded
                        prefs.cloudBackfillResumeTotal = knownTotal
                        setProgress(
                            progressData(
                                state = STATE_UPLOADING,
                                range = rangeKey,
                                uploaded = uploaded,
                                total = knownTotal,
                                currentMonth = currentMonth,
                                earliestDate = actualEarliest?.toString() ?: displayEarliest,
                                percent = computeSlicePercent(completedBeforeSlice, totalSlices, recordOffset, records.size),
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
                                total = knownTotal,
                                currentMonth = currentMonth,
                                earliestDate = actualEarliest?.toString() ?: displayEarliest,
                                errorMessage = reason,
                                percent = computeSlicePercent(completedBeforeSlice, totalSlices, recordOffset, records.size),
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

        if (isStopped) {
            return Result.failure(
                cancelledData(rangeKey, prefs, computeSlicePercent(totalSlices, totalSlices)),
            )
        }

        val finalEarliest = actualEarliest ?: resolvedStart
        val earliestStr = finalEarliest.toString()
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
            total = uploaded,
            currentMonth = MONTH_FMT.format(finalEarliest),
            earliestDate = earliestStr,
        )
        setProgress(completed)
        return Result.success(completed)
    }

    private fun cancelledData(range: String, prefs: VitaBridgePrefs, percent: Int? = null): Data = progressData(
        state = STATE_CANCELLED,
        range = range,
        uploaded = prefs.cloudBackfillResumeUploaded,
        total = prefs.cloudBackfillResumeTotal,
        currentMonth = prefs.cloudBackfillResumeCursorDate.take(7),
        earliestDate = prefs.cloudBackfillResumeEarliestDate,
        percent = percent,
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

        internal data class ChunkAccounting(
            val uploaded: Int,
            val knownTotal: Int,
        )

        internal fun accountUploadedChunk(
            uploaded: Int,
            knownTotal: Int,
            chunkRecordCount: Int,
            deduplicated: Boolean,
        ): ChunkAccounting {
            if (chunkRecordCount <= 0) {
                return ChunkAccounting(uploaded = uploaded, knownTotal = knownTotal.coerceAtLeast(uploaded))
            }
            return if (deduplicated) {
                // Chunk was already counted before a mid-slice interruption/resume; do not double-count
                // uploaded records, and trim the slice's optimistic knownTotal inflation accordingly.
                val adjustedTotal = (knownTotal - chunkRecordCount).coerceAtLeast(uploaded)
                ChunkAccounting(uploaded = uploaded, knownTotal = adjustedTotal)
            } else {
                val nextUploaded = uploaded + chunkRecordCount
                ChunkAccounting(uploaded = nextUploaded, knownTotal = knownTotal.coerceAtLeast(nextUploaded))
            }
        }

        internal fun computeSlicePercent(
            completedSlices: Int,
            totalSlices: Int,
            sliceRecordsUploaded: Int = 0,
            sliceRecordCount: Int = 0,
        ): Int {
            if (totalSlices <= 0) return 0
            val clampedCompleted = completedSlices.coerceIn(0, totalSlices)
            val sliceFraction = if (sliceRecordCount > 0) {
                (sliceRecordsUploaded.toDouble() / sliceRecordCount.toDouble()).coerceIn(0.0, 1.0)
            } else {
                0.0
            }
            return (((clampedCompleted + sliceFraction) / totalSlices.toDouble()) * 100.0)
                .toInt()
                .coerceIn(0, 99)
        }

        fun progressData(
            state: String,
            range: String,
            uploaded: Int,
            total: Int,
            currentMonth: String,
            earliestDate: String,
            errorMessage: String = "",
            percent: Int? = null,
        ): Data {
            val pct = when {
                state == STATE_COMPLETED -> 100
                percent != null -> percent.coerceIn(0, 99)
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
