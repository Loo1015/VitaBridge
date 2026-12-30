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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectClientProvider
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/**
 * Coordinates reading Health Connect deltas (per-sink ChangesToken) and delivering
 * VitaBridge v1 envelopes to enabled sinks (Webhook and/or SAF directory export).
 */
class VitaBridgeSyncCoordinator(
    private val context: Context,
    private val prefs: VitaBridgePrefs = VitaBridgePrefs(context),
    private val secretStore: VitaBridgeSecretStore = VitaBridgeSecretStore(context),
    private val webhookClient: VitaBridgeWebhookClient = VitaBridgeWebhookClient(),
    private val healthStore: VitaBridgeHealthStore = VitaBridgeHealthStore(context),
    private val zoneId: ZoneId = ZoneId.systemDefault(),
    private val nowProvider: () -> Instant = { Instant.now() },
    private val cloudClientFactory: (String) -> VitaBridgeCloudClient = { VitaBridgeCloudClient(it) },
) {
    data class SyncRunSummary(
        val anyEnabled: Boolean,
        val shouldRetry: Boolean,
        val messages: List<String>,
        val externalRecordCount: Int? = null
    )

    private fun isCloudSinkConfigured(): Boolean =
        prefs.cloudEnabled &&
            prefs.cloudServer.isNotBlank() &&
            runCatching { secretStore.cloudV1Session() }.getOrNull() != null

    suspend fun runSync(
        runWebhook: Boolean = prefs.webhookEnabled && prefs.webhookUrl.isNotBlank(),
        runSaf: Boolean = prefs.safEnabled && prefs.safTreeUri.isNotBlank(),
        pullWithoutSinks: Boolean = false,
        runCloud: Boolean = isCloudSinkConfigured(),
    ): SyncRunSummary {
        if (!runCloud && !runWebhook && !runSaf && !pullWithoutSinks) {
            return SyncRunSummary(
                anyEnabled = false,
                shouldRetry = false,
                messages = listOf(context.getString(R.string.vb_r2_hc_sync_no_active_outlet)),
            )
        }

        return deliveryMutex.withLock {
            VitaBridgeHealthConnectSyncGuard.setVitaBridgeSyncActive(true)
            try {
                runSyncInternal(runCloud = runCloud, runWebhook = runWebhook, runSaf = runSaf)
            } finally {
                VitaBridgeHealthConnectSyncGuard.setVitaBridgeSyncActive(false)
            }
        }
    }

    private suspend fun runSyncInternal(
        runCloud: Boolean,
        runWebhook: Boolean,
        runSaf: Boolean,
    ): SyncRunSummary {
        val hcClient = HealthConnectClientProvider.healthConnectInit(context)
        val devices = collectDeviceSnapshots()
        val messages = mutableListOf<String>()
        var shouldRetry = false

        if (runCloud) {
            val outcome = syncCloudSink(hcClient, devices)
            if (outcome is DeliveryOutcome.RetryableFailure) shouldRetry = true
            messages.add(context.getString(R.string.vb_cloud_sync_prefix, describeOutcome(outcome)))
        }

        val useWebhookSummary = runWebhook &&
            !prefs.isCloudWebhook &&
            prefs.webhookPayloadMode == VitaBridgePrefs.WEBHOOK_MODE_SUMMARY
        if (useWebhookSummary) {
            val outcome = syncWebhookSummarySink(hcClient, devices)
            if (outcome is DeliveryOutcome.RetryableFailure) shouldRetry = true
            messages.add(context.getString(R.string.vb_r2_hc_sync_webhook_prefix, describeOutcome(outcome)))
        }

        if (hcClient == null) {
            if ((runWebhook && !useWebhookSummary) || runSaf || (!runCloud && !useWebhookSummary)) {
                val msg = context.getString(R.string.vb_r2_hc_unavailable)
                LOG.warn(msg)
                messages.add(msg)
            }
            return SyncRunSummary(anyEnabled = true, shouldRetry = shouldRetry, messages = messages)
        }

        val reader = VitaBridgeHealthReader(hcClient, zoneId, nowProvider)
        if (!runCloud && !runWebhook && !runSaf) {
            val count = reader.countRecentExternalRecords(context.packageName, prefs.initialLookbackDays)
            return SyncRunSummary(false, false, emptyList(), externalRecordCount = count)
        }

        if (runWebhook && !useWebhookSummary) {
            val outcome = syncSingleSink(
                sinkId = VitaBridgePrefs.SINK_WEBHOOK,
                reader = reader,
                devices = devices
            ) { envelope, rawJson ->
                sendWebhook(envelope, rawJson)
            }
            if (outcome is DeliveryOutcome.RetryableFailure) shouldRetry = true
            messages.add(context.getString(R.string.vb_r2_hc_sync_webhook_prefix, describeOutcome(outcome)))
        }

        if (runSaf) {
            val exporter = VitaBridgeSafExporter(
                fileWriter = VitaBridgeSafExporter.AndroidSafFileWriter(context, prefs.safTreeUri, prefs.safMaxLines),
                zoneId = zoneId,
                nowProvider = nowProvider,
                context = context,
            )
            val outcome = syncSingleSink(
                sinkId = VitaBridgePrefs.SINK_SAF,
                reader = reader,
                devices = devices
            ) { envelope, rawJson ->
                exporter.export(envelope, rawJson)
            }
            if (outcome is DeliveryOutcome.RetryableFailure) shouldRetry = true
            messages.add(context.getString(R.string.vb_r2_hc_sync_saf_prefix, describeOutcome(outcome)))
        }

        return SyncRunSummary(anyEnabled = true, shouldRetry = shouldRetry, messages = messages)
    }

    suspend fun emitEvent(
        eventType: String,
        occurredAt: Instant,
        device: GBDevice?,
        payload: Map<String, Any?>,
        deliverWebhook: Boolean = prefs.webhookEnabled && prefs.webhookUrl.isNotBlank(),
        deliverSaf: Boolean = prefs.safEnabled && prefs.safTreeUri.isNotBlank(),
        deliverCloud: Boolean = isCloudSinkConfigured(),
    ): SyncRunSummary {
        val envelope = buildEventEnvelope(eventType, occurredAt, device, payload, zoneId, nowProvider())
        return deliverEvent(
            envelope = envelope,
            rawJson = VitaBridgeJson.toJson(envelope),
            deliverWebhook = deliverWebhook,
            deliverSaf = deliverSaf,
            deliverCloud = deliverCloud,
            deviceHash = device?.address?.let(::hashAddress),
        )
    }

    internal suspend fun deliverEvent(
        envelope: VitaBridgeEnvelope,
        rawJson: String,
        deliverWebhook: Boolean,
        deliverSaf: Boolean,
        deliverCloud: Boolean = false,
        deviceHash: String? = null,
    ): SyncRunSummary = deliveryMutex.withLock {
        if (!deliverCloud && !deliverWebhook && !deliverSaf) {
            return@withLock SyncRunSummary(anyEnabled = false, shouldRetry = false, messages = emptyList())
        }

        val eventType = requireNotNull(envelope.event).type
        val messages = mutableListOf<String>()
        var shouldRetry = false

        if (deliverCloud) {
            val outcome = sendCloudEvent(envelope, deviceHash)
            healthStore.recordDelivery(
                sinkId = VitaBridgePrefs.SINK_CLOUD,
                timestampMs = nowProvider().toEpochMilli(),
                kind = "event",
                eventType = eventType,
                recordCount = 1,
                outcome = outcome,
            )
            if (outcome is DeliveryOutcome.RetryableFailure) shouldRetry = true
            messages.add(context.getString(R.string.vb_cloud_sync_prefix, describeOutcome(outcome)))
        }

        if (deliverWebhook) {
            val outcome = sendWebhook(envelope, rawJson)
            healthStore.recordDelivery(
                sinkId = VitaBridgePrefs.SINK_WEBHOOK,
                timestampMs = nowProvider().toEpochMilli(),
                kind = "event",
                eventType = eventType,
                recordCount = 1,
                outcome = outcome
            )
            if (outcome is DeliveryOutcome.RetryableFailure) shouldRetry = true
            val prefixRes = if (eventType == "test_ping") {
                R.string.vb_r2_hc_sync_webhook_test_prefix
            } else {
                R.string.vb_r2_hc_sync_webhook_prefix
            }
            messages.add(context.getString(prefixRes, describeOutcome(outcome)))
        }

        if (deliverSaf && eventType != "test_ping") {
            val exporter = VitaBridgeSafExporter(
                fileWriter = VitaBridgeSafExporter.AndroidSafFileWriter(context, prefs.safTreeUri, prefs.safMaxLines),
                zoneId = zoneId,
                nowProvider = nowProvider,
                context = context,
            )
            val outcome = exporter.export(envelope, rawJson)
            healthStore.recordDelivery(
                sinkId = VitaBridgePrefs.SINK_SAF,
                timestampMs = nowProvider().toEpochMilli(),
                kind = "event",
                eventType = eventType,
                recordCount = 1,
                outcome = outcome
            )
            if (outcome is DeliveryOutcome.RetryableFailure) shouldRetry = true
            messages.add(context.getString(R.string.vb_r2_hc_sync_saf_prefix, describeOutcome(outcome)))
        }

        SyncRunSummary(anyEnabled = true, shouldRetry = shouldRetry, messages = messages)
    }

    private suspend fun syncCloudSink(
        hcClient: androidx.health.connect.client.HealthConnectClient?,
        devices: List<DeviceStatusSnapshot>,
    ): DeliveryOutcome {
        val now = nowProvider()
        val nowMs = now.toEpochMilli()
        if (!BuildConfig.INTERNET_ACCESS) {
            return DeliveryOutcome.Skipped(context.getString(R.string.vb_cloud_network_disabled))
        }
        val session = runCatching { secretStore.cloudV1Session() }.getOrNull()
            ?: return DeliveryOutcome.PermanentFailure(
                context.getString(R.string.vb_r2_hc_sync_cloud_token_unavailable),
                errorKind = SinkErrorKind.AUTH,
            )

        val user = VitaBridgeCloudCollector.loadUserContext(context, prefs)
        val storedToken = prefs.getChangesToken(VitaBridgePrefs.SINK_CLOUD)
        var nextToken: String? = storedToken
        val deletions = mutableListOf<VitaBridgeCloudPayloadBuilder.CloudDeletion>()

        val isInitialCloudSync = storedToken.isNullOrBlank() &&
            prefs.getLastSuccessTimeMillis(VitaBridgePrefs.SINK_CLOUD) <= 0L
        val today = now.atZone(zoneId).toLocalDate()
        val calibrationRevision = prefs.cloudBodyCalibrationResyncRevision
        val hotFloor = if (calibrationRevision == null) {
            today.minusDays(VitaBridgePrefs.CLOUD_INITIAL_LOOKBACK_DAYS.toLong() - 1)
        } else {
            VitaBridgeBodyCalibrationResync.liveFloor(today, session)
        }
        val enrichDates = LinkedHashSet<java.time.LocalDate>()
        val baseDays = if (isInitialCloudSync || calibrationRevision != null) {
            java.time.temporal.ChronoUnit.DAYS.between(hotFloor, today) + 1
        } else {
            2L
        }
        val backfillDates = if (calibrationRevision != null) {
            prefs.recentCloudBackfillDates(session, now).filter { it < hotFloor }.sortedDescending()
        } else {
            emptyList()
        }
        for (offset in 0L until baseDays) {
            enrichDates.add(today.minusDays(offset))
        }

        // Use Health Connect Changes API ONLY to discover affected calendar dates & deletions;
        // then read full calendar-day HC windows per affected date so partial deltas never
        // overwrite full-day totals and idle syncs never erase previously enriched HC fields.
        if (hcClient != null) {
            val reader = VitaBridgeHealthReader(hcClient, zoneId, nowProvider)
            if (storedToken.isNullOrBlank()) {
                val freshToken = runCatching { reader.acquireChangesToken() }
                    .onFailure { LOG.warn("Cloud HC ChangesToken acquisition skipped", it) }
                    .getOrNull()
                if (!freshToken.isNullOrBlank()) {
                    nextToken = freshToken
                    // Expand to full 30-day hot cache ONLY when a ChangesToken was actually acquired
                    // (avoids re-uploading 30 days on every 30-minute tick when HC read perms are denied;
                    // local-only first sync is already covered by `isInitialCloudSync` above).
                    val lookbackDays = VitaBridgePrefs.CLOUD_INITIAL_LOOKBACK_DAYS.toLong()
                    for (offset in 0L until lookbackDays) {
                        enrichDates.add(today.minusDays(offset))
                    }
                }
            } else {
                val lookback = prefs.initialLookbackDays.coerceIn(7, 30)
                val readResult = runCatching { reader.readDelta(storedToken, lookback) }
                    .onFailure { LOG.warn("Cloud HC delta read skipped", it) }
                    .getOrNull()
                val payload = readResult?.syncPayload
                if (payload != null) {
                    nextToken = payload.hcTokenAfter
                    if (payload.mode == VitaBridgeHealthReader.MODE_BACKFILL) {
                        // ChangesToken expired: rebuild full calendar days across lookback window.
                        for (offset in 0L until lookback.toLong()) {
                            enrichDates.add(today.minusDays(offset))
                        }
                    } else {
                        val deltaMapped = VitaBridgeCloudPayloadBuilder.fromSyncRecords(
                            records = payload.records,
                            zoneId = zoneId,
                            user = user,
                            aggregateDailySummaries = true,
                            includeHighResSeries = false,
                        )
                        for (rec in deltaMapped) {
                            val d = runCatching { java.time.LocalDate.parse(rec.localDate) }.getOrNull() ?: continue
                            if (!d.isBefore(hotFloor) && !d.isAfter(today)) {
                                enrichDates.add(d)
                            }
                        }
                        // Under SleepRangeMode.EVENING (18:00) or NOON (12:00), a sleep ending at
                        // hour >= 12 on day `d` may belong to `d + 1`'s local TodaySnapshot.
                        for (slp in payload.records.sleepSessions) {
                            val endMs = VitaBridgeCloudPayloadBuilder.epochMsFromIso(slp.endTime)
                            if (endMs <= 0L) continue
                            val endZdt = Instant.ofEpochMilli(endMs).atZone(zoneId)
                            val d = endZdt.toLocalDate()
                            if (!d.isBefore(hotFloor) && !d.isAfter(today)) enrichDates.add(d)
                            if (endZdt.hour >= 12) {
                                val nextDay = d.plusDays(1)
                                if (!nextDay.isBefore(hotFloor) && !nextDay.isAfter(today)) {
                                    enrichDates.add(nextDay)
                                }
                            }
                        }
                    }
                    payload.deletions.forEach { d ->
                        deletions.add(VitaBridgeCloudPayloadBuilder.CloudDeletion(recordKey = "hc:${d.hcId}"))
                    }
                }
            }
        }

        val collected = try {
            VitaBridgeCloudCollector.collectForDatesWithDeletions(
                context = context,
                dates = enrichDates,
                zoneId = zoneId,
                user = user,
                includeHealthConnect = hcClient != null,
                includeHighResSeries = true,
                mode = if (calibrationRevision == null) VitaBridgeCloudCollector.CollectionMode.STANDARD
                    else VitaBridgeCloudCollector.CollectionMode.CALIBRATION_LIVE,
            )
        } catch (err: Exception) {
            if (err is kotlinx.coroutines.CancellationException) throw err
            // Do NOT advance `nextToken` when collection fails so delta dates are retried next run.
            LOG.warn("Cloud slice collection failed; holding ChangesToken for retry", err)
            val fail = DeliveryOutcome.RetryableFailure(err.message ?: "slice collection failed")
            prefs.recordSyncStatus(
                VitaBridgePrefs.SINK_CLOUD,
                nowMs,
                context.getString(R.string.vb_r2_hc_sync_status_retry, fail.reason),
            )
            healthStore.recordDelivery(VitaBridgePrefs.SINK_CLOUD, nowMs, "sync", null, 0, fail)
            return fail
        }
        val finalRecords = collected.records
        val delSeen = deletions.mapTo(HashSet()) { it.recordType to it.recordKey }
        for (d in collected.deletions) {
            if (delSeen.add(d.recordType to d.recordKey)) deletions.add(d)
        }
        if (calibrationRevision != null) {
            val replacements = VitaBridgeBodyCalibrationResync.replacementRecords(finalRecords)
            for (d in VitaBridgeBodyCalibrationResync.replacementDeletions(replacements)) {
                if (delSeen.add(d.recordType to d.recordKey)) deletions.add(d)
            }
        }
        if (finalRecords.isEmpty() && deletions.isEmpty() && devices.isEmpty() && backfillDates.isEmpty()) {
            if (!nextToken.isNullOrBlank()) prefs.setChangesToken(VitaBridgePrefs.SINK_CLOUD, nextToken)
            val msg = context.getString(R.string.vb_r2_hc_sync_up_to_date)
            prefs.recordSyncStatus(VitaBridgePrefs.SINK_CLOUD, nowMs, msg)
            prefs.recordSyncSuccess(VitaBridgePrefs.SINK_CLOUD, nowMs)
            val skipped = DeliveryOutcome.Skipped(msg)
            prefs.finishCloudBodyCalibrationResync(calibrationRevision, skipped)
            healthStore.recordDelivery(VitaBridgePrefs.SINK_CLOUD, nowMs, "sync", null, 0, skipped)
            return skipped
        }

        var count = finalRecords.size + deletions.size
        val outcome = try {
            val client = cloudClientFactory(session.server)
            val sentAt = VitaBridgeJson.formatTimestamp(now, zoneId)
            suspend fun send(
                mode: String,
                records: List<VitaBridgeCloudPayloadBuilder.CloudRecord>,
                deletionBatch: List<VitaBridgeCloudPayloadBuilder.CloudDeletion>,
                snapshots: List<DeviceStatusSnapshot> = emptyList(),
            ) {
                val chunks = VitaBridgeCloudPayloadBuilder.buildChunkedIngestBodies(
                    deliveryIdPrefix = "$mode:${UUID.randomUUID()}",
                    mode = mode,
                    timezone = zoneId.id,
                    sentAt = sentAt,
                    records = records,
                    deletions = deletionBatch,
                    devices = snapshots,
                )
                for ((bodyJson, _) in chunks) {
                    currentCoroutineContext().ensureActive()
                    client.executeWithAutoRefresh(secretStore, expectedSession = session) { accessToken ->
                        client.ingest(accessToken, bodyJson, gzip = true)
                    }
                }
            }
            send(VitaBridgeCloudPayloadBuilder.MODE_LIVE, finalRecords, deletions, devices)
            for (dates in backfillDates.chunked(VitaBridgeCloudBackfillWorker.SLICE_DAYS)) {
                val older = try {
                    VitaBridgeCloudCollector.collectForDatesWithDeletions(
                        context = context,
                        dates = dates.toSet(),
                        zoneId = zoneId,
                        user = user,
                        includeHealthConnect = hcClient != null,
                        mode = VitaBridgeCloudCollector.CollectionMode.CALIBRATION_BACKFILL,
                    )
                } catch (err: CancellationException) {
                    throw err
                } catch (err: Exception) {
                    LOG.warn("Cloud calibration backfill collection failed", err)
                    throw IOException("Cloud calibration backfill collection failed", err)
                }
                val replacements = VitaBridgeBodyCalibrationResync.replacementRecords(older.records)
                val olderDeletions = (older.deletions + VitaBridgeBodyCalibrationResync.replacementDeletions(replacements)).distinct()
                send(VitaBridgeCloudPayloadBuilder.MODE_BACKFILL, replacements, olderDeletions)
                prefs.recordCloudBackfillDates(session, replacements.mapTo(HashSet()) { it.localDate }, nowProvider())
                count += replacements.size + olderDeletions.size
            }
            DeliveryOutcome.Success(
                context.getString(R.string.vb_r2_hc_webhook_success_http, 200),
                httpCode = 200,
            )
        } catch (err: Exception) {
            if (err is CancellationException) throw err
            VitaBridgeCloudClient.outcomeFromThrowable(context, err)
        }

        prefs.finishCloudBodyCalibrationResync(calibrationRevision, outcome)
        when (outcome) {
            is DeliveryOutcome.Success -> {
                if (!nextToken.isNullOrBlank()) prefs.setChangesToken(VitaBridgePrefs.SINK_CLOUD, nextToken)
                prefs.recordSyncStatus(
                    VitaBridgePrefs.SINK_CLOUD,
                    nowMs,
                    context.resources.getQuantityString(
                        R.plurals.vb_r2_hc_sync_synced_records,
                        count,
                        count,
                        outcome.details,
                    ),
                )
                prefs.recordSyncSuccess(VitaBridgePrefs.SINK_CLOUD, nowMs)
            }
            is DeliveryOutcome.RetryableFailure ->
                prefs.recordSyncStatus(VitaBridgePrefs.SINK_CLOUD, nowMs, context.getString(R.string.vb_r2_hc_sync_status_retry, outcome.reason))
            is DeliveryOutcome.PermanentFailure ->
                prefs.recordSyncStatus(VitaBridgePrefs.SINK_CLOUD, nowMs, context.getString(R.string.vb_r2_hc_sync_status_failed, outcome.reason))
            is DeliveryOutcome.Skipped -> {
                prefs.recordSyncStatus(VitaBridgePrefs.SINK_CLOUD, nowMs, outcome.reason)
                prefs.recordSyncSuccess(VitaBridgePrefs.SINK_CLOUD, nowMs)
            }
        }
        healthStore.recordDelivery(VitaBridgePrefs.SINK_CLOUD, nowMs, "sync", null, count, outcome)
        return outcome
    }

    private fun sendCloudEvent(envelope: VitaBridgeEnvelope, deviceHash: String?): DeliveryOutcome {
        if (!BuildConfig.INTERNET_ACCESS) {
            return DeliveryOutcome.Skipped(context.getString(R.string.vb_cloud_network_disabled))
        }
        val session = runCatching { secretStore.cloudV1Session() }.getOrNull()
            ?: return DeliveryOutcome.PermanentFailure(
                context.getString(R.string.vb_r2_hc_sync_cloud_token_unavailable),
                errorKind = SinkErrorKind.AUTH,
            )
        val cloudEvent = VitaBridgeCloudPayloadBuilder.cloudEventFromEnvelope(envelope, zoneId, deviceHash)
            ?: return DeliveryOutcome.Skipped("Empty event payload")
        val chunks = VitaBridgeCloudPayloadBuilder.buildChunkedIngestBodies(
            deliveryIdPrefix = "evt:${envelope.deliveryId}",
            mode = VitaBridgeCloudPayloadBuilder.MODE_LIVE,
            timezone = envelope.timezone,
            sentAt = envelope.sentAt,
            records = emptyList(),
            events = listOf(cloudEvent),
        )
        return try {
            val client = VitaBridgeCloudClient(session.server)
            for ((bodyJson, _) in chunks) {
                client.executeWithAutoRefresh(secretStore) { accessToken ->
                    client.ingest(accessToken, bodyJson, gzip = true)
                }
            }
            DeliveryOutcome.Success(
                context.getString(R.string.vb_r2_hc_webhook_success_http, 200),
                httpCode = 200,
            )
        } catch (err: Exception) {
            VitaBridgeCloudClient.outcomeFromThrowable(context, err)
        }
    }

    private fun sendWebhook(envelope: VitaBridgeEnvelope, rawJson: String): DeliveryOutcome {
        val url = prefs.webhookUrl
        val managed = prefs.isCloudWebhook
        val token = if (managed) {
            runCatching { secretStore.cloudPushToken(url) }.getOrNull()
                ?: return DeliveryOutcome.PermanentFailure(
                    context.getString(R.string.vb_r2_hc_sync_cloud_token_unavailable),
                    errorKind = SinkErrorKind.AUTH,
                )
        } else {
            secretStore.bearerToken
        }
        return webhookClient.send(
            url = url,
            bearerToken = token,
            hmacSecret = if (managed) "" else secretStore.hmacSecret,
            envelope = envelope,
            rawJson = rawJson,
            followRedirects = !managed,
            context = context,
        )
    }

    private suspend fun syncSingleSink(
        sinkId: String,
        reader: VitaBridgeHealthReader,
        devices: List<DeviceStatusSnapshot>,
        deliver: (VitaBridgeEnvelope, String) -> DeliveryOutcome
    ): DeliveryOutcome {
        val storedToken = prefs.getChangesToken(sinkId)
        val readResult = try {
            reader.readDelta(storedToken, prefs.initialLookbackDays)
        } catch (e: SecurityException) {
            val reason = context.getString(R.string.vb_r2_hc_sync_missing_read_or_bg_perm)
            LOG.warn("Health Connect read denied for sink={}: {}", sinkId, e.message)
            val nowMs = nowProvider().toEpochMilli()
            prefs.recordSyncStatus(sinkId, nowMs, reason)
            val fail = DeliveryOutcome.PermanentFailure(reason, errorKind = SinkErrorKind.HC_PERMISSION)
            healthStore.recordDelivery(sinkId, nowMs, "sync", null, 0, fail)
            return fail
        } catch (e: Exception) {
            val reason = context.getString(R.string.vb_r2_hc_sync_read_failed)
            LOG.error("Failed reading Health Connect delta for sink={}", sinkId, e)
            val nowMs = nowProvider().toEpochMilli()
            prefs.recordSyncStatus(sinkId, nowMs, reason)
            val fail = DeliveryOutcome.RetryableFailure(reason)
            healthStore.recordDelivery(sinkId, nowMs, "sync", null, 0, fail)
            return fail
        }

        val syncPayload = readResult.syncPayload
        if (readResult.missingReadPermissions || syncPayload == null) {
            val msg = context.getString(R.string.vb_r2_hc_sync_missing_read_perm)
            val nowMs = nowProvider().toEpochMilli()
            prefs.recordSyncStatus(sinkId, nowMs, msg)
            val skipped = DeliveryOutcome.Skipped(msg)
            healthStore.recordDelivery(sinkId, nowMs, "sync", null, 0, skipped)
            return skipped
        }

        val effectivePayload = if (sinkId == VitaBridgePrefs.SINK_WEBHOOK && !prefs.isCloudWebhook) {
            val excluded = prefs.webhookExcludedRecordTypes
            if (excluded.isNotEmpty()) syncPayload.withoutRecordTypes(excluded) else syncPayload
        } else {
            syncPayload
        }

        // Skip empty incremental pushes to avoid noise, but persist fresh token if one changed.
        if (effectivePayload.mode == VitaBridgeHealthReader.MODE_INCREMENTAL && effectivePayload.totalRecordCount() == 0) {
            if (!effectivePayload.hcTokenAfter.isNullOrBlank()) {
                prefs.setChangesToken(sinkId, effectivePayload.hcTokenAfter)
            }
            val msg = context.getString(R.string.vb_r2_hc_sync_up_to_date)
            val nowMs = nowProvider().toEpochMilli()
            prefs.recordSyncStatus(sinkId, nowMs, msg)
            val skipped = DeliveryOutcome.Skipped(msg)
            healthStore.recordDelivery(sinkId, nowMs, "sync", null, 0, skipped)
            return skipped
        }

        val envelope = buildSyncEnvelope(effectivePayload, devices, zoneId, nowProvider())
        val rawJson = VitaBridgeJson.toJson(envelope)
        val outcome = deliver(envelope, rawJson)

        val nowMs = nowProvider().toEpochMilli()
        val count = effectivePayload.totalRecordCount()
        when (outcome) {
            is DeliveryOutcome.Success -> {
                prefs.setChangesToken(sinkId, effectivePayload.hcTokenAfter)
                prefs.recordSyncStatus(
                    sinkId,
                    nowMs,
                    context.resources.getQuantityString(
                        R.plurals.vb_r2_hc_sync_synced_records,
                        count,
                        count,
                        outcome.details,
                    )
                )
            }
            is DeliveryOutcome.RetryableFailure -> {
                prefs.recordSyncStatus(sinkId, nowMs, context.getString(R.string.vb_r2_hc_sync_status_retry, outcome.reason))
            }
            is DeliveryOutcome.PermanentFailure -> {
                prefs.recordSyncStatus(sinkId, nowMs, context.getString(R.string.vb_r2_hc_sync_status_failed, outcome.reason))
            }
            is DeliveryOutcome.Skipped -> {
                prefs.recordSyncStatus(sinkId, nowMs, outcome.reason)
            }
        }
        healthStore.recordDelivery(sinkId, nowMs, "sync", null, count, outcome)
        return outcome
    }

    private suspend fun syncWebhookSummarySink(
        hcClient: androidx.health.connect.client.HealthConnectClient?,
        devices: List<DeviceStatusSnapshot>,
    ): DeliveryOutcome {
        val sentAt = nowProvider()
        val nowMs = sentAt.toEpochMilli()
        val today = sentAt.atZone(zoneId).toLocalDate()
        val windowDays = prefs.initialLookbackDays.coerceIn(1, 30)
        val startDate = today.minusDays(windowDays.toLong() - 1L)
        val records = try {
            VitaBridgeCloudCollector.collectSlice(
                context = context,
                startDate = startDate,
                endDate = today,
                zoneId = zoneId,
                user = VitaBridgeCloudCollector.loadUserContext(context, prefs),
                includeHealthConnect = hcClient != null,
                includeHighResSeries = false,
                includeTrackDetails = false,
            )
        } catch (err: CancellationException) {
            throw err
        } catch (err: Exception) {
            val reason = context.getString(R.string.vb_r2_hc_sync_read_failed)
            LOG.error("Failed collecting summary snapshot for Webhook", err)
            val fail = DeliveryOutcome.RetryableFailure(reason)
            prefs.recordSyncStatus(VitaBridgePrefs.SINK_WEBHOOK, nowMs, context.getString(R.string.vb_r2_hc_sync_status_retry, reason))
            healthStore.recordDelivery(VitaBridgePrefs.SINK_WEBHOOK, nowMs, "summary", null, 0, fail)
            return fail
        }

        val (envelope, rawJson) = buildSummaryWebhookPayload(
            windowDays = windowDays,
            startDate = startDate,
            endDate = today,
            records = records,
            devices = devices,
            zoneId = zoneId,
            sentAt = sentAt,
        )
        val outcome = sendWebhook(envelope, rawJson)
        val count = records.size
        when (outcome) {
            is DeliveryOutcome.Success -> {
                prefs.recordSyncStatus(
                    VitaBridgePrefs.SINK_WEBHOOK,
                    nowMs,
                    context.resources.getQuantityString(
                        R.plurals.vb_r2_hc_sync_synced_records,
                        count,
                        count,
                        outcome.details,
                    ),
                )
                prefs.recordSyncSuccess(VitaBridgePrefs.SINK_WEBHOOK, nowMs)
            }
            is DeliveryOutcome.RetryableFailure -> {
                prefs.recordSyncStatus(VitaBridgePrefs.SINK_WEBHOOK, nowMs, context.getString(R.string.vb_r2_hc_sync_status_retry, outcome.reason))
            }
            is DeliveryOutcome.PermanentFailure -> {
                prefs.recordSyncStatus(VitaBridgePrefs.SINK_WEBHOOK, nowMs, context.getString(R.string.vb_r2_hc_sync_status_failed, outcome.reason))
            }
            is DeliveryOutcome.Skipped -> {
                prefs.recordSyncStatus(VitaBridgePrefs.SINK_WEBHOOK, nowMs, outcome.reason)
            }
        }
        healthStore.recordDelivery(VitaBridgePrefs.SINK_WEBHOOK, nowMs, "summary", null, count, outcome)
        return outcome
    }

    private fun collectDeviceSnapshots(): List<DeviceStatusSnapshot> {
        return try {
            GBApplication.app().deviceManager.devices.map { dev ->
                val battery = dev.getBatteryLevel(0).takeIf { it in 0..100 }
                val kindName = runCatching { dev.deviceCoordinator.getDeviceKind(dev).name.lowercase() }
                    .getOrDefault("unknown")
                DeviceStatusSnapshot(
                    name = dev.aliasOrName,
                    type = kindName,
                    addressHash = hashAddress(dev.address),
                    batteryPercent = battery,
                    state = dev.state.name.lowercase()
                )
            }
        } catch (e: Exception) {
            LOG.debug("Unable to collect device snapshots", e)
            emptyList()
        }
    }

    companion object {
        private val LOG = LoggerFactory.getLogger(VitaBridgeSyncCoordinator::class.java)
        private val deliveryMutex = Mutex()

        internal suspend fun <T> updateWebhookConfiguration(update: () -> T): T =
            deliveryMutex.withLock { update() }

        internal suspend fun <T> withCloudDeliveryLock(deliver: suspend () -> T): T =
            deliveryMutex.withLock { deliver() }

        fun buildSummaryWebhookPayload(
            windowDays: Int,
            startDate: java.time.LocalDate,
            endDate: java.time.LocalDate,
            records: List<VitaBridgeCloudPayloadBuilder.CloudRecord>,
            devices: List<DeviceStatusSnapshot>,
            zoneId: ZoneId,
            sentAt: Instant,
        ): Pair<VitaBridgeEnvelope, String> {
            val deliveryId = UUID.randomUUID().toString()
            val sentAtIso = VitaBridgeJson.formatTimestamp(sentAt, zoneId)
            val appInfo = AppInfo(
                flavor = "vitabridge",
                versionName = BuildConfig.VERSION_NAME,
                versionCode = BuildConfig.VERSION_CODE,
            )
            val envelope = VitaBridgeEnvelope(
                schemaVersion = 1,
                deliveryId = deliveryId,
                sentAt = sentAtIso,
                timezone = zoneId.id,
                kind = "summary",
                app = appInfo,
                devices = devices,
            )
            val recordsArr = org.json.JSONArray()
            for (rec in records) {
                recordsArr.put(rec.toJsonObject())
            }
            val devicesArr = org.json.JSONArray()
            for (dev in devices) {
                devicesArr.put(
                    org.json.JSONObject()
                        .put("name", dev.name)
                        .put("type", dev.type)
                        .put("address_hash", dev.addressHash)
                        .put("state", dev.state)
                        .apply {
                            if (dev.batteryPercent != null) put("battery_percent", dev.batteryPercent)
                        },
                )
            }
            val root = org.json.JSONObject()
                .put("schema_version", 1)
                .put("delivery_id", deliveryId)
                .put("sent_at", sentAtIso)
                .put("timezone", zoneId.id)
                .put("kind", "summary")
                .put(
                    "app",
                    org.json.JSONObject()
                        .put("flavor", appInfo.flavor)
                        .put("version_name", appInfo.versionName)
                        .put("version_code", appInfo.versionCode),
                )
                .put(
                    "summary",
                    org.json.JSONObject()
                        .put("window_days", windowDays)
                        .put("date_start", startDate.toString())
                        .put("date_end", endDate.toString())
                        .put("records", recordsArr),
                )
                .put("devices", devicesArr)
            return envelope to root.toString()
        }

        fun buildSyncEnvelope(
            syncPayload: SyncPayload,
            devices: List<DeviceStatusSnapshot>,
            zoneId: ZoneId,
            sentAt: Instant
        ): VitaBridgeEnvelope = VitaBridgeEnvelope(
            schemaVersion = 1,
            deliveryId = UUID.randomUUID().toString(),
            sentAt = VitaBridgeJson.formatTimestamp(sentAt, zoneId),
            timezone = zoneId.id,
            kind = "sync",
            app = AppInfo(
                flavor = "vitabridge",
                versionName = BuildConfig.VERSION_NAME,
                versionCode = BuildConfig.VERSION_CODE
            ),
            sync = syncPayload,
            devices = devices
        )

        fun buildEventEnvelope(
            eventType: String,
            occurredAt: Instant,
            device: GBDevice?,
            payload: Map<String, Any?>,
            zoneId: ZoneId,
            sentAt: Instant
        ): VitaBridgeEnvelope {
            val eventDevice = device?.let {
                val kind = runCatching { it.deviceCoordinator.getDeviceKind(it).name.lowercase() }
                    .getOrDefault("unknown")
                EventDeviceInfo(name = it.aliasOrName, type = kind)
            }
            return VitaBridgeEnvelope(
                schemaVersion = 1,
                deliveryId = UUID.randomUUID().toString(),
                sentAt = VitaBridgeJson.formatTimestamp(sentAt, zoneId),
                timezone = zoneId.id,
                kind = "event",
                app = AppInfo(
                    flavor = "vitabridge",
                    versionName = BuildConfig.VERSION_NAME,
                    versionCode = BuildConfig.VERSION_CODE
                ),
                event = EventPayload(
                    type = eventType,
                    occurredAt = VitaBridgeJson.formatTimestamp(occurredAt, zoneId),
                    device = eventDevice,
                    payload = payload
                )
            )
        }

        private fun hashAddress(address: String?): String {
            if (address.isNullOrBlank()) return ""
            val digest = MessageDigest.getInstance("SHA-256")
                .digest(address.toByteArray(StandardCharsets.UTF_8))
            return digest.take(6).joinToString("") { "%02x".format(it) }
        }

        private fun describeOutcome(outcome: DeliveryOutcome): String = when (outcome) {
            is DeliveryOutcome.Success -> outcome.details
            is DeliveryOutcome.RetryableFailure -> outcome.reason
            is DeliveryOutcome.PermanentFailure -> outcome.reason
            is DeliveryOutcome.Skipped -> outcome.reason
        }
    }
}
