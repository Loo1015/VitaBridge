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
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequest
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.RecordedDataTypes
import nodomain.freeyourgadget.gadgetbridge.model.SleepSession
import nodomain.freeyourgadget.gadgetbridge.util.BodyCompositionEstimates
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectSyncWorker
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.TimeUnit

class VitaBridgeEventWorker(
    context: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(context, workerParams) {

    override suspend fun doWork(): Result {
        val prefs = VitaBridgePrefs(applicationContext)
        if (!prefs.hasAnyActiveSink()) {
            return Result.success()
        }

        val deviceAddress = inputData.getString(INPUT_DEVICE_ADDRESS)?.takeIf { it.isNotBlank() }
            ?: return Result.success()

        val device = GBApplication.app().deviceManager.getDeviceByAddress(deviceAddress)
            ?: return Result.success()

        val now = Instant.now()
        val zoneId = ZoneId.systemDefault()
        val coordinator = device.deviceCoordinator
        val deviceKind = runCatching { coordinator.getDeviceKind(device) }
            .getOrDefault(DeviceCoordinator.DeviceKind.UNKNOWN)

        val syncCoordinator = VitaBridgeSyncCoordinator(applicationContext, prefs = prefs, zoneId = zoneId)

        if (deviceKind == DeviceCoordinator.DeviceKind.SCALE) {
            return handleScaleEvent(prefs, syncCoordinator, device, now)
        }

        val morningResult = morningWakeupMutex.withLock {
            val pending = prefs.pendingMorningWakeup
            when {
                pending != null && prefs.eventMorningWakeupEnabled ->
                    deliverMorningWakeup(prefs, syncCoordinator, pending)
                prefs.eventMorningWakeupEnabled ->
                    maybeHandleMorningWakeup(prefs, syncCoordinator, device, now, zoneId)
                else -> null
            }
        }
        if (morningResult != null) return morningResult

        if (prefs.eventDeviceSyncedEnabled) {
            // Pull newly connected wearables + flush local DB into Health Connect before emitting,
            // so the pushed HC deltas already contain the freshest source data.
            runCatching {
                refreshSourcesBestEffort(applicationContext, skipDeviceAddress = device.address)
            }
            val summary = syncCoordinator.emitEvent(
                eventType = EVENT_DEVICE_SYNCED,
                occurredAt = now,
                device = device,
                payload = mapOf(
                    "battery_percent" to device.getBatteryLevel(0).takeIf { it in 0..100 },
                    "state" to device.state.name.lowercase()
                )
            )
            LOG.info("Emitted device_synced for {}: {}", device.aliasOrName, summary.messages.joinToString("; "))
            runCatching { syncCoordinator.runSync() }
            VitaBridgeScheduler.triggerOneTimeSync(applicationContext, delaySeconds = 20)
            if (summary.shouldRetry) return Result.retry()
        }

        return Result.success()
    }

    private suspend fun handleScaleEvent(
        prefs: VitaBridgePrefs,
        syncCoordinator: VitaBridgeSyncCoordinator,
        device: GBDevice,
        now: Instant
    ): Result {
        if (!prefs.eventScaleWeighedEnabled) {
            return Result.success()
        }

        var occurredAt = now
        var snapshot: Map<String, Any?>? = null

        try {
            GBApplication.acquireDbReadOnly().use { db ->
                val provider = device.deviceCoordinator.getWeightSampleProvider(device, db.daoSession)
                val latest = provider?.latestSample
                if (latest != null && now.toEpochMilli() - latest.timestamp <= SCALE_FRESH_WINDOW_MILLIS) {
                    occurredAt = Instant.ofEpochMilli(latest.timestamp)
                    val lookbackFrom = (latest.timestamp - VitaBridgeBodyFatStabilizer.LOOKBACK_WINDOW_MS).coerceAtLeast(0L)
                    val contextSamples = provider.getAllSamples(lookbackFrom, latest.timestamp)
                    val stabilized = VitaBridgeBodyFatStabilizer.stabilizeSamples(db.daoSession, contextSamples)
                    val composition = stabilized
                        .lastOrNull { it.timestampMs == latest.timestamp }
                        ?.effectiveComposition
                        ?: BodyCompositionEstimates.composition(db.daoSession, latest)
                    snapshot = buildMap {
                        put("weight_kg", latest.weightKg)
                        latest.impedanceOhm?.let { put("impedance_ohm", it) }
                        if (composition != null) {
                            put("body_fat_percent", composition.bodyFatPercent)
                            put("body_water_percent", composition.bodyWaterPercent)
                            put("muscle_mass_kg", composition.muscleMassKg)
                            put("bone_mass_kg", composition.boneMassKg)
                            put("bmr_kcal", composition.basalMetabolicRate)
                        }
                    }
                    val fieldsWritten = snapshot?.size ?: 1
                    VitaBridgeHealthStore(applicationContext).recordScaleWeighIn(
                        ScaleWeighInSnapshot(
                            deviceAddress = device.address.orEmpty(),
                            deviceName = device.aliasOrName.orEmpty(),
                            timestampMs = latest.timestamp,
                            weightKg = latest.weightKg,
                            fieldsWritten = fieldsWritten
                        )
                    )
                    VitaBridgeScaleWeightSync.syncLatestScaleWeightToProfile(applicationContext)
                }
            }
        } catch (e: Exception) {
            LOG.warn("Failed reading latest weight sample for scale_weighed event", e)
        }

        val payload = snapshot ?: return Result.success()
        // 上秤后先全量拉取已连手环 + 将本地库刷入 HC，再发事件，最后立刻推送 HC 增量。
        runCatching { refreshSourcesBestEffort(applicationContext, skipDeviceAddress = device.address) }
        val summary = syncCoordinator.emitEvent(
            eventType = EVENT_SCALE_WEIGHED,
            occurredAt = occurredAt,
            device = device,
            payload = payload
        )
        LOG.info("Emitted scale_weighed for {}: {}", device.aliasOrName, summary.messages.joinToString("; "))
        runCatching { syncCoordinator.runSync() }
        // Follow up with Health Connect delta sync once HC worker finishes writing full records.
        VitaBridgeScheduler.triggerOneTimeSync(applicationContext, delaySeconds = 20)
        return if (summary.shouldRetry) Result.retry() else Result.success()
    }

    private suspend fun maybeHandleMorningWakeup(
        prefs: VitaBridgePrefs,
        syncCoordinator: VitaBridgeSyncCoordinator,
        device: GBDevice,
        now: Instant,
        zoneId: ZoneId
    ): Result? {
        val localNow = now.atZone(zoneId)
        val todayStr = localNow.toLocalDate().toString()
        val nowMinute = localNow.hour * 60 + localNow.minute

        val morningSleep = findMorningSleepSession(device, localNow.toLocalDate(), now, zoneId)
            ?: return null
        val sleepDurationMs = morningSleep.endTime - morningSleep.startTime
        val awakeSinceMs = now.toEpochMilli() - morningSleep.endTime
        val postWakeSteps = queryStepsSince(device, morningSleep.endTime, now.toEpochMilli())

        // 3-gate anti-false-trigger: once/day + user window + real main sleep + confirmed awake.
        if (!shouldTriggerMorningWakeup(
                lastTriggeredDate = prefs.lastMorningWakeupDate,
                todayDate = todayStr,
                nowMinuteOfDay = nowMinute,
                windowStartMinute = prefs.morningWakeupStartMinute,
                windowEndMinute = prefs.morningWakeupEndMinute,
                sleepDurationMillis = sleepDurationMs,
                awakeSinceSleepEndMillis = awakeSinceMs,
                postWakeSteps = postWakeSteps
            )
        ) {
            return null
        }

        // 全量刷新已连设备与 Health Connect，再发事件并立即推送增量。
        runCatching { refreshSourcesBestEffort(applicationContext, skipDeviceAddress = device.address) }
        val payload = buildSleepSnapshot(morningSleep, zoneId)
        val occurredAt = Instant.ofEpochMilli(morningSleep.endTime)
        val envelope = VitaBridgeSyncCoordinator.buildEventEnvelope(
            EVENT_MORNING_WAKEUP, occurredAt, device, payload, zoneId, now
        )
        val hasCloudSession = runCatching { VitaBridgeSecretStore(applicationContext).cloudV1Session() }.getOrNull() != null
        val sinks = buildSet {
            if (prefs.cloudEnabled && prefs.cloudServer.isNotBlank() && hasCloudSession) add(VitaBridgePrefs.SINK_CLOUD)
            if (prefs.webhookEnabled && prefs.webhookUrl.isNotBlank()) add(VitaBridgePrefs.SINK_WEBHOOK)
            if (prefs.safEnabled && prefs.safTreeUri.isNotBlank()) add(VitaBridgePrefs.SINK_SAF)
        }
        if (sinks.isEmpty()) return null

        // Preserve the original payload and delivery ID even if the retry misses today's window.
        val pending = VitaBridgePrefs.PendingMorningWakeup(todayStr, VitaBridgeJson.toJson(envelope), sinks)
        prefs.saveMorningWakeup(pending)
        val result = deliverMorningWakeup(prefs, syncCoordinator, pending)
        runCatching { syncCoordinator.runSync() }
        VitaBridgeScheduler.triggerOneTimeSync(applicationContext, delaySeconds = 20)
        return result
    }

    private suspend fun deliverMorningWakeup(
        prefs: VitaBridgePrefs,
        syncCoordinator: VitaBridgeSyncCoordinator,
        pending: VitaBridgePrefs.PendingMorningWakeup
    ): Result {
        val envelope = VitaBridgeJson.gson.fromJson(pending.envelopeJson, VitaBridgeEnvelope::class.java)
        var remaining = pending.sinks
        val hasCloudSession = runCatching { VitaBridgeSecretStore(applicationContext).cloudV1Session() }.getOrNull() != null
        for (sink in pending.sinks) {
            val summary = syncCoordinator.deliverEvent(
                envelope = envelope,
                rawJson = pending.envelopeJson,
                deliverWebhook = sink == VitaBridgePrefs.SINK_WEBHOOK && prefs.webhookEnabled && prefs.webhookUrl.isNotBlank(),
                deliverSaf = sink == VitaBridgePrefs.SINK_SAF && prefs.safEnabled && prefs.safTreeUri.isNotBlank(),
                deliverCloud = sink == VitaBridgePrefs.SINK_CLOUD && prefs.cloudEnabled && prefs.cloudServer.isNotBlank() && hasCloudSession,
            )
            LOG.info("morning_wakeup {} via {}: {}", pending.date, sink, summary.messages.joinToString("; "))
            if (!summary.shouldRetry) {
                remaining = remaining - sink
                prefs.saveMorningWakeup(pending.copy(sinks = remaining))
            }
        }
        return if (remaining.isEmpty()) Result.success() else Result.retry()
    }

    /** Sums post-wake steps from the device's activity provider; 0 on any error or unsupported provider. */
    private fun queryStepsSince(device: GBDevice, fromMs: Long, toMs: Long): Int = runCatching {
        GBApplication.acquireDbReadOnly().use { db ->
            val provider = device.deviceCoordinator.getSampleProvider(device, db.daoSession)
                ?: return@runCatching 0
            val fromSec = (fromMs / 1000L).toInt()
            val toSec = (toMs / 1000L).toInt()
            provider.getActivitySamples(fromSec, toSec).sumOf { sample -> sample.steps.coerceAtLeast(0) }
        }
    }.getOrDefault(0)

    private fun findMorningSleepSession(
        device: GBDevice,
        today: LocalDate,
        now: Instant,
        zoneId: ZoneId
    ): SleepSession? {
        return try {
            GBApplication.acquireDbReadOnly().use { db ->
                val provider = device.deviceCoordinator.getSleepSessionProvider(device, db.daoSession)
                val earliestWakeSec = today.atTime(LocalTime.of(3, 0)).atZone(zoneId).toEpochSecond().toInt()
                val nowSec = now.epochSecond.toInt()
                provider.getSleepSessionsEndingIn(earliestWakeSec, nowSec)
                    .filter { (it.endTime - it.startTime) >= MIN_MAIN_SLEEP_MILLIS }
                    .maxByOrNull { it.endTime }
            }
        } catch (e: Exception) {
            LOG.debug("Unable to query sleep sessions for morning_wakeup", e)
            null
        }
    }

    companion object {
        private val LOG = LoggerFactory.getLogger(VitaBridgeEventWorker::class.java)
        private val morningWakeupMutex = Mutex()
        private const val WORK_TAG = "VitaBridgeEventWorker"
        private const val DEBOUNCE_SECONDS = 5L
        private const val SCALE_FRESH_WINDOW_MILLIS = 15 * 60 * 1000L
        private const val MIN_MAIN_SLEEP_MILLIS = 3 * 60 * 60 * 1000L
        private const val MIN_AWAKE_CONFIRM_MILLIS = 15 * 60 * 1000L
        private const val MIN_POST_WAKE_STEPS = 50

        const val INPUT_DEVICE_ADDRESS = "device_address"
        const val EVENT_SCALE_WEIGHED = "scale_weighed"
        const val EVENT_MORNING_WAKEUP = "morning_wakeup"
        const val EVENT_DEVICE_SYNCED = "device_synced"

        /**
         * Pure deterministic 3-gate anti-false-trigger decision for the morning wakeup event.
         * Gate 1: max once/day + inside the user-configured window.
         * Gate 2: a real main sleep (>= 3h) that has ended (never a future timestamp).
         * Gate 3: confirmed awake (15m awake without re-sleeping OR >= 50 steps since wake).
         */
        @JvmStatic
        fun shouldTriggerMorningWakeup(
            lastTriggeredDate: String,
            todayDate: String,
            nowMinuteOfDay: Int,
            windowStartMinute: Int,
            windowEndMinute: Int,
            sleepDurationMillis: Long,
            awakeSinceSleepEndMillis: Long,
            postWakeSteps: Int
        ): Boolean {
            if (lastTriggeredDate == todayDate) return false
            if (!VitaBridgeScalePowerManager.isMinuteInWindow(nowMinuteOfDay, windowStartMinute, windowEndMinute)) {
                return false
            }
            if (sleepDurationMillis < MIN_MAIN_SLEEP_MILLIS) return false
            if (awakeSinceSleepEndMillis < 0L) return false
            return awakeSinceSleepEndMillis >= MIN_AWAKE_CONFIRM_MILLIS || postWakeSteps >= MIN_POST_WAKE_STEPS
        }

        /**
         * Best-effort pre-event source refresh. Pulls every connected non-scale wearable and
         * flushes the local DB to Health Connect so the event's HC deltas contain fresh data.
         * Never throws: Bluetooth/DB/HC glitches must not block event delivery.
         */
        @JvmStatic
        suspend fun refreshSourcesBestEffort(context: Context, skipDeviceAddress: String? = null) {
            runCatching {
                // Step 1: pull connected wearables (skip scales and the device that triggered us).
                val triggered = mutableListOf<GBDevice>()
                for (dev in GBApplication.app().deviceManager.devices) {
                    if (VitaBridgeScalePowerManager.isScaleDevice(dev)) continue
                    if (!dev.isInitialized) continue
                    if (dev.address == skipDeviceAddress) continue
                    if (runCatching { dev.deviceCoordinator.supportsDataFetching(dev) }.getOrDefault(false).not()) continue
                    if (dev.isBusy) continue
                    val started = runCatching {
                        GBApplication.deviceService(dev).onFetchRecordedData(RecordedDataTypes.TYPE_SYNC)
                    }.isSuccess
                    if (started) triggered.add(dev)
                }
                // Bounded wait (~4.8s) until all triggered devices finish fetching.
                repeat(12) {
                    if (triggered.isEmpty() || triggered.none { it.isBusy }) return@repeat
                    delay(400)
                }

                // Step 2: flush local DB -> Health Connect when enabled and not busy.
                val hcEnabled = GBApplication.getPrefs().getBoolean(GBPrefs.HEALTH_CONNECT_ENABLED, false)
                if (hcEnabled && VitaBridgeHealthConnectSyncGuard.checkBusyReason(context) == null) {
                    val request = OneTimeWorkRequest.Builder(HealthConnectSyncWorker::class.java)
                        .setInputData(Data.Builder().putBoolean("initial_sync", false).build())
                        .build()
                    WorkManager.getInstance(context).enqueueUniqueWork(
                        "HealthConnectSyncWorker_PreEvent",
                        ExistingWorkPolicy.KEEP,
                        request
                    )
                    delay(2000)
                }
            }.onFailure { e ->
                LOG.warn("Pre-event source refresh failed best-effort", e)
            }
        }

        @JvmStatic
        fun buildSleepSnapshot(session: SleepSession, zoneId: ZoneId): Map<String, Any?> {
            val totalMinutes = ((session.endTime - session.startTime) / 60_000L).coerceAtLeast(0L)
            return mapOf(
                "sleep_start" to VitaBridgeJson.formatTimestamp(Instant.ofEpochMilli(session.startTime), zoneId),
                "sleep_end" to VitaBridgeJson.formatTimestamp(Instant.ofEpochMilli(session.endTime), zoneId),
                "duration_minutes" to totalMinutes,
                "light_sleep_minutes" to session.lightSleepDuration / 60L,
                "deep_sleep_minutes" to session.deepSleepDuration / 60L,
                "rem_sleep_minutes" to session.remSleepDuration / 60L
            )
        }

        @JvmStatic
        fun enqueue(context: Context, deviceAddress: String?) {
            if (deviceAddress.isNullOrBlank()) return
            val prefs = VitaBridgePrefs(context)
            if (!prefs.hasAnyActiveSink()) return
            if (!prefs.eventScaleWeighedEnabled && !prefs.eventMorningWakeupEnabled && !prefs.eventDeviceSyncedEnabled) {
                return
            }

            val workName = "${WORK_TAG}_$deviceAddress"
            val request = OneTimeWorkRequest.Builder(VitaBridgeEventWorker::class.java)
                .addTag(WORK_TAG)
                .setInitialDelay(DEBOUNCE_SECONDS, TimeUnit.SECONDS)
                .setInputData(
                    Data.Builder()
                        .putString(INPUT_DEVICE_ADDRESS, deviceAddress)
                        .build()
                )
                .build()

            WorkManager.getInstance(context).enqueueUniqueWork(
                workName,
                ExistingWorkPolicy.REPLACE,
                request
            )
        }
    }
}
