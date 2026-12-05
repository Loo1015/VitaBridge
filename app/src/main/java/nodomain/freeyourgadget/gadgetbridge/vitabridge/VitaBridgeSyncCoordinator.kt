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
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectClientProvider
import org.slf4j.LoggerFactory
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
    private val nowProvider: () -> Instant = { Instant.now() }
) {
    data class SyncRunSummary(
        val anyEnabled: Boolean,
        val shouldRetry: Boolean,
        val messages: List<String>,
        val externalRecordCount: Int? = null
    )

    suspend fun runSync(
        runWebhook: Boolean = prefs.webhookEnabled && prefs.webhookUrl.isNotBlank(),
        runSaf: Boolean = prefs.safEnabled && prefs.safTreeUri.isNotBlank(),
        pullWithoutSinks: Boolean = false
    ): SyncRunSummary {
        if (!runWebhook && !runSaf && !pullWithoutSinks) {
            return SyncRunSummary(
                anyEnabled = false,
                shouldRetry = false,
                messages = listOf(context.getString(R.string.vb_r2_hc_sync_no_active_outlet)),
            )
        }

        return deliveryMutex.withLock {
            VitaBridgeHealthConnectSyncGuard.setVitaBridgeSyncActive(true)
            try {
                runSyncInternal(runWebhook, runSaf)
            } finally {
                VitaBridgeHealthConnectSyncGuard.setVitaBridgeSyncActive(false)
            }
        }
    }

    private suspend fun runSyncInternal(
        runWebhook: Boolean,
        runSaf: Boolean
    ): SyncRunSummary {

        val hcClient = HealthConnectClientProvider.healthConnectInit(context)
        if (hcClient == null) {
            val msg = context.getString(R.string.vb_r2_hc_unavailable)
            LOG.warn(msg)
            return SyncRunSummary(anyEnabled = true, shouldRetry = false, messages = listOf(msg))
        }

        val reader = VitaBridgeHealthReader(hcClient, zoneId, nowProvider)
        if (!runWebhook && !runSaf) {
            val count = reader.countRecentExternalRecords(context.packageName, prefs.initialLookbackDays)
            return SyncRunSummary(false, false, emptyList(), externalRecordCount = count)
        }
        val devices = collectDeviceSnapshots()
        val messages = mutableListOf<String>()
        var shouldRetry = false

        if (runWebhook) {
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
        deliverSaf: Boolean = prefs.safEnabled && prefs.safTreeUri.isNotBlank()
    ): SyncRunSummary {
        val envelope = buildEventEnvelope(eventType, occurredAt, device, payload, zoneId, nowProvider())
        return deliverEvent(envelope, VitaBridgeJson.toJson(envelope), deliverWebhook, deliverSaf)
    }

    internal suspend fun deliverEvent(
        envelope: VitaBridgeEnvelope,
        rawJson: String,
        deliverWebhook: Boolean,
        deliverSaf: Boolean
    ): SyncRunSummary = deliveryMutex.withLock {
        if (!deliverWebhook && !deliverSaf) {
            return@withLock SyncRunSummary(anyEnabled = false, shouldRetry = false, messages = emptyList())
        }

        val eventType = requireNotNull(envelope.event).type
        val messages = mutableListOf<String>()
        var shouldRetry = false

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

        // Skip empty incremental pushes to avoid noise, but persist fresh token if one changed.
        if (syncPayload.mode == VitaBridgeHealthReader.MODE_INCREMENTAL && syncPayload.totalRecordCount() == 0) {
            if (!syncPayload.hcTokenAfter.isNullOrBlank()) {
                prefs.setChangesToken(sinkId, syncPayload.hcTokenAfter)
            }
            val msg = context.getString(R.string.vb_r2_hc_sync_up_to_date)
            val nowMs = nowProvider().toEpochMilli()
            prefs.recordSyncStatus(sinkId, nowMs, msg)
            val skipped = DeliveryOutcome.Skipped(msg)
            healthStore.recordDelivery(sinkId, nowMs, "sync", null, 0, skipped)
            return skipped
        }

        val envelope = buildSyncEnvelope(syncPayload, devices, zoneId, nowProvider())
        val rawJson = VitaBridgeJson.toJson(envelope)
        val outcome = deliver(envelope, rawJson)

        val nowMs = nowProvider().toEpochMilli()
        val count = syncPayload.totalRecordCount()
        when (outcome) {
            is DeliveryOutcome.Success -> {
                prefs.setChangesToken(sinkId, syncPayload.hcTokenAfter)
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
                flavor = BuildConfig.FLAVOR,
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
                    flavor = BuildConfig.FLAVOR,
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
