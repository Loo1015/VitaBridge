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
import android.content.Intent
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.preference.PreferenceManager
import org.json.JSONArray
import org.json.JSONObject
import org.slf4j.LoggerFactory

enum class SinkErrorKind {
    NONE,
    AUTH,
    NETWORK,
    SERVER,
    SAF_URI,
    HC_PERMISSION,
    CONFIG,
    UNKNOWN
}

data class SinkHealth(
    val sinkId: String,
    val lastAttemptMs: Long = 0L,
    val lastSuccessMs: Long = 0L,
    val lastRecordCount: Int = 0,
    val consecutiveFailures: Int = 0,
    val pendingCount: Int = 0,
    val errorKind: SinkErrorKind = SinkErrorKind.NONE,
    val httpCode: Int? = null,
    val lastMessage: String = ""
) {
    val needsAttention: Boolean
        get() = errorKind != SinkErrorKind.NONE || consecutiveFailures > 0
}

data class DeliveryLogEntry(
    val timestampMs: Long,
    val sinkId: String,
    val kind: String,
    val eventType: String?,
    val success: Boolean,
    val recordCount: Int,
    val httpCode: Int?,
    val errorKind: SinkErrorKind,
    val message: String
)

data class ScaleWeighInSnapshot(
    val deviceAddress: String,
    val deviceName: String,
    val timestampMs: Long,
    val weightKg: Float,
    val fieldsWritten: Int
)

/**
 * Structured health state, 50-entry delivery log ring buffer, and latest scale weigh-in snapshot
 * for VitaBridge UI surfaces (Today bottom bridge status, Devices pipeline & outlets, Settings badges).
 */
class VitaBridgeHealthStore(
    private val prefs: SharedPreferences,
    private val appContext: Context? = null
) {
    constructor(context: Context) : this(
        PreferenceManager.getDefaultSharedPreferences(context.applicationContext),
        context.applicationContext
    )

    fun getSinkHealth(sinkId: String): SinkHealth {
        val raw = prefs.getString("$KEY_SINK_HEALTH_PREFIX$sinkId", null)
        if (raw.isNullOrBlank()) {
            val legacyMs = prefs.getLong("vitabridge_last_sync_ms_$sinkId", 0L)
            val legacyStatus = prefs.getString("vitabridge_last_sync_status_$sinkId", "").orEmpty()
            return SinkHealth(
                sinkId = sinkId,
                lastAttemptMs = legacyMs,
                lastSuccessMs = if (legacyStatus.startsWith("Synced") || legacyStatus.startsWith("Up to date")) legacyMs else 0L,
                lastMessage = legacyStatus
            )
        }
        return try {
            val o = JSONObject(raw)
            SinkHealth(
                sinkId = sinkId,
                lastAttemptMs = o.optLong("lastAttemptMs", 0L),
                lastSuccessMs = o.optLong("lastSuccessMs", 0L),
                lastRecordCount = o.optInt("lastRecordCount", 0),
                consecutiveFailures = o.optInt("consecutiveFailures", 0),
                pendingCount = o.optInt("pendingCount", 0),
                errorKind = runCatching { SinkErrorKind.valueOf(o.optString("errorKind", "NONE")) }
                    .getOrDefault(SinkErrorKind.NONE),
                httpCode = if (o.has("httpCode") && !o.isNull("httpCode")) o.optInt("httpCode") else null,
                lastMessage = o.optString("lastMessage", "")
            )
        } catch (e: Exception) {
            LOG.warn("Failed parsing SinkHealth for {}", sinkId, e)
            SinkHealth(sinkId = sinkId)
        }
    }

    fun recordDelivery(
        sinkId: String,
        timestampMs: Long,
        kind: String,
        eventType: String?,
        recordCount: Int,
        outcome: DeliveryOutcome
    ): SinkHealth {
        val prev = getSinkHealth(sinkId)
        val (errorKind, httpCode) = classifyOutcome(outcome, sinkId)
        val isSuccess = outcome is DeliveryOutcome.Success
        val isSkippedNoChange = outcome is DeliveryOutcome.Skipped && errorKind == SinkErrorKind.NONE

        val updated = when {
            isSuccess -> prev.copy(
                lastAttemptMs = timestampMs,
                lastSuccessMs = timestampMs,
                lastRecordCount = if (recordCount > 0) recordCount else prev.lastRecordCount,
                consecutiveFailures = 0,
                pendingCount = 0,
                errorKind = SinkErrorKind.NONE,
                httpCode = httpCode,
                lastMessage = outcome.details
            )
            isSkippedNoChange -> prev.copy(
                lastAttemptMs = timestampMs,
                lastSuccessMs = if (prev.lastSuccessMs == 0L) timestampMs else prev.lastSuccessMs,
                consecutiveFailures = 0,
                pendingCount = 0,
                errorKind = SinkErrorKind.NONE,
                httpCode = null,
                lastMessage = (outcome as DeliveryOutcome.Skipped).reason
            )
            else -> prev.copy(
                lastAttemptMs = timestampMs,
                consecutiveFailures = prev.consecutiveFailures + 1,
                pendingCount = if (recordCount > 0) recordCount else prev.pendingCount,
                errorKind = errorKind,
                httpCode = httpCode,
                lastMessage = when (outcome) {
                    is DeliveryOutcome.RetryableFailure -> outcome.reason
                    is DeliveryOutcome.PermanentFailure -> outcome.reason
                    is DeliveryOutcome.Skipped -> outcome.reason
                    is DeliveryOutcome.Success -> outcome.details
                }
            )
        }

        saveSinkHealth(updated)

        // Append non-empty delivery or failure to 50-entry ring buffer
        if (!isSkippedNoChange) {
            appendLog(
                DeliveryLogEntry(
                    timestampMs = timestampMs,
                    sinkId = sinkId,
                    kind = kind,
                    eventType = eventType,
                    success = isSuccess,
                    recordCount = recordCount,
                    httpCode = httpCode,
                    errorKind = errorKind,
                    message = updated.lastMessage
                )
            )
        }

        notifyUpdated()
        return updated
    }

    private fun saveSinkHealth(h: SinkHealth) {
        val o = JSONObject().apply {
            put("lastAttemptMs", h.lastAttemptMs)
            put("lastSuccessMs", h.lastSuccessMs)
            put("lastRecordCount", h.lastRecordCount)
            put("consecutiveFailures", h.consecutiveFailures)
            put("pendingCount", h.pendingCount)
            put("errorKind", h.errorKind.name)
            if (h.httpCode != null) put("httpCode", h.httpCode) else put("httpCode", JSONObject.NULL)
            put("lastMessage", h.lastMessage)
        }
        prefs.edit { putString("$KEY_SINK_HEALTH_PREFIX${h.sinkId}", o.toString()) }
    }

    fun getDeliveryLog(): List<DeliveryLogEntry> {
        val raw = prefs.getString(KEY_DELIVERY_LOG, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            buildList(arr.length()) {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        DeliveryLogEntry(
                            timestampMs = o.optLong("ts", 0L),
                            sinkId = o.optString("sink", ""),
                            kind = o.optString("kind", "sync"),
                            eventType = o.optString("event", "").takeIf { it.isNotBlank() },
                            success = o.optBoolean("ok", false),
                            recordCount = o.optInt("count", 0),
                            httpCode = if (o.has("code") && !o.isNull("code")) o.optInt("code") else null,
                            errorKind = runCatching { SinkErrorKind.valueOf(o.optString("err", "NONE")) }
                                .getOrDefault(SinkErrorKind.NONE),
                            message = o.optString("msg", "")
                        )
                    )
                }
            }
        } catch (e: Exception) {
            LOG.warn("Failed reading delivery log", e)
            emptyList()
        }
    }

    private fun appendLog(entry: DeliveryLogEntry) {
        val current = getDeliveryLog().toMutableList()
        current.add(0, entry)
        val trimmed = current.take(MAX_LOG_ENTRIES)
        val arr = JSONArray()
        for (item in trimmed) {
            arr.put(
                JSONObject().apply {
                    put("ts", item.timestampMs)
                    put("sink", item.sinkId)
                    put("kind", item.kind)
                    if (item.eventType != null) put("event", item.eventType)
                    put("ok", item.success)
                    put("count", item.recordCount)
                    if (item.httpCode != null) put("code", item.httpCode)
                    put("err", item.errorKind.name)
                    put("msg", item.message)
                }
            )
        }
        prefs.edit { putString(KEY_DELIVERY_LOG, arr.toString()) }
    }

    fun recordScaleWeighIn(snapshot: ScaleWeighInSnapshot) {
        val o = JSONObject().apply {
            put("addr", snapshot.deviceAddress)
            put("name", snapshot.deviceName)
            put("ts", snapshot.timestampMs)
            put("kg", snapshot.weightKg.toDouble())
            put("fields", snapshot.fieldsWritten)
        }
        prefs.edit {
            putString("$KEY_SCALE_PREFIX${snapshot.deviceAddress}", o.toString())
            putString(KEY_SCALE_LATEST, o.toString())
        }
        notifyUpdated()
    }

    fun getScaleWeighIn(deviceAddress: String): ScaleWeighInSnapshot? =
        parseScale(prefs.getString("$KEY_SCALE_PREFIX$deviceAddress", null))

    fun getLatestScaleWeighIn(): ScaleWeighInSnapshot? =
        parseScale(prefs.getString(KEY_SCALE_LATEST, null))

    private fun parseScale(raw: String?): ScaleWeighInSnapshot? {
        if (raw.isNullOrBlank()) return null
        return try {
            val o = JSONObject(raw)
            ScaleWeighInSnapshot(
                deviceAddress = o.optString("addr", ""),
                deviceName = o.optString("name", ""),
                timestampMs = o.optLong("ts", 0L),
                weightKg = o.optDouble("kg", 0.0).toFloat(),
                fieldsWritten = o.optInt("fields", 1)
            )
        } catch (e: Exception) {
            null
        }
    }

    fun countActionNeededSinks(vbPrefs: VitaBridgePrefs): Int {
        var count = 0
        if (vbPrefs.cloudEnabled && vbPrefs.cloudServer.isNotBlank() &&
            getSinkHealth(VitaBridgePrefs.SINK_CLOUD).needsAttention
        ) {
            count++
        }
        if (vbPrefs.webhookEnabled && vbPrefs.webhookUrl.isNotBlank() &&
            getSinkHealth(VitaBridgePrefs.SINK_WEBHOOK).needsAttention
        ) {
            count++
        }
        if (vbPrefs.safEnabled && vbPrefs.safTreeUri.isNotBlank() &&
            getSinkHealth(VitaBridgePrefs.SINK_SAF).needsAttention
        ) {
            count++
        }
        return count
    }

    fun hasAnyActionNeeded(vbPrefs: VitaBridgePrefs): Boolean =
        countActionNeededSinks(vbPrefs) > 0

    internal fun notifyUpdated() {
        val ctx = appContext ?: return
        runCatching {
            LocalBroadcastManager.getInstance(ctx).sendBroadcast(Intent(ACTION_HEALTH_UPDATED))
        }
    }

    companion object {
        private val LOG = LoggerFactory.getLogger(VitaBridgeHealthStore::class.java)
        const val ACTION_HEALTH_UPDATED = "nodomain.freeyourgadget.gadgetbridge.vitabridge.ACTION_HEALTH_UPDATED"
        const val MAX_LOG_ENTRIES = 50

        /**
         * Broadcasts [ACTION_HEALTH_UPDATED] so Today / Devices / Settings re-read outlet state
         * immediately after a configuration change (enable toggles, URL / folder picks), instead of
         * waiting for the next delivery cycle and drifting into a stale lamp colour.
         */
        fun notifyOutletsChanged(context: Context) {
            runCatching {
                LocalBroadcastManager.getInstance(context.applicationContext)
                    .sendBroadcast(Intent(ACTION_HEALTH_UPDATED))
            }
        }

        private const val KEY_SINK_HEALTH_PREFIX = "vitabridge_sink_health_"
        private const val KEY_DELIVERY_LOG = "vitabridge_delivery_log_v1"
        private const val KEY_SCALE_PREFIX = "vitabridge_scale_weighin_"
        private const val KEY_SCALE_LATEST = "vitabridge_scale_weighin_latest"

        private val HTTP_CODE_REGEX = Regex("\\bHTTP\\s+(\\d{3})\\b")

        fun classifyOutcome(outcome: DeliveryOutcome, sinkId: String): Pair<SinkErrorKind, Int?> {
            return when (outcome) {
                is DeliveryOutcome.Success -> {
                    val code = outcome.httpCode ?: extractHttpCode(outcome.details)
                    SinkErrorKind.NONE to code
                }
                is DeliveryOutcome.Skipped -> {
                    val lower = outcome.reason.lowercase()
                    when {
                        lower.contains("permission") || lower.contains("read_*") ->
                            SinkErrorKind.HC_PERMISSION to null
                        else -> SinkErrorKind.NONE to null
                    }
                }
                is DeliveryOutcome.RetryableFailure -> {
                    val code = outcome.httpCode ?: extractHttpCode(outcome.reason)
                    val kind = outcome.errorKind.takeIf { it != SinkErrorKind.UNKNOWN }
                        ?: inferErrorKind(outcome.reason, code, sinkId)
                    kind to code
                }
                is DeliveryOutcome.PermanentFailure -> {
                    val code = outcome.httpCode ?: extractHttpCode(outcome.reason)
                    val kind = outcome.errorKind.takeIf { it != SinkErrorKind.UNKNOWN }
                        ?: inferErrorKind(outcome.reason, code, sinkId)
                    kind to code
                }
            }
        }

        private fun inferErrorKind(reason: String, httpCode: Int?, sinkId: String): SinkErrorKind {
            val lower = reason.lowercase()
            return when {
                httpCode == 401 || httpCode == 403 -> SinkErrorKind.AUTH
                httpCode != null && (httpCode == 408 || httpCode == 429 || httpCode in 500..599) -> SinkErrorKind.SERVER
                lower.contains("health connect") || lower.contains("read/background") || lower.contains("read_*") ->
                    SinkErrorKind.HC_PERMISSION
                lower.contains("invalid webhook url") || lower.contains("no file") || lower.contains("not configured") ->
                    SinkErrorKind.CONFIG
                sinkId == VitaBridgePrefs.SINK_SAF && (lower.contains("uri") || lower.contains("document") || lower.contains("permission") || lower.contains("saf") || lower.contains("open")) ->
                    SinkErrorKind.SAF_URI
                lower.contains("network") || lower.contains("timeout") || lower.contains("unable to resolve") || lower.contains("connect") ->
                    SinkErrorKind.NETWORK
                else -> SinkErrorKind.UNKNOWN
            }
        }

        private fun extractHttpCode(text: String): Int? =
            HTTP_CODE_REGEX.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
    }
}
