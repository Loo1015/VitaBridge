package nodomain.freeyourgadget.gadgetbridge.vitabridge.diagnostics

import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.AtomicFile
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

object VitaBridgeDiagnostics {
    const val ACTION_STATE_CHANGED =
        "nodomain.freeyourgadget.gadgetbridge.vitabridge.DIAGNOSTICS_STATE_CHANGED"

    enum class Stage { SCAN, PAIR, CONNECTION, SYNC, DRIVER }
    enum class Outcome { STARTED, SUCCESS, FAILED, OBSERVED }
    enum class Phase { IDLE, RECORDING, READY }

    internal data class Event(val stage: Stage, val outcome: Outcome, val elapsedMs: Long) {
        fun json(): JSONObject = JSONObject()
            .put("stage", stage.name.lowercase(Locale.ROOT))
            .put("outcome", outcome.name.lowercase(Locale.ROOT))
            .put("elapsed_ms", elapsedMs)
    }

    internal data class SessionSnapshot(
        val phase: Phase,
        val pairing: Boolean,
        val address: String?,
        val model: String?,
        val firmware: String?,
        val startedAtWallMs: Long,
        val startedAtElapsedMs: Long,
        val endedAtWallMs: Long?,
        val durationMs: Long,
        val eventCount: Int,
    ) {
        fun remainingMs(nowElapsedMs: Long = SystemClock.elapsedRealtime()): Long {
            if (phase != Phase.RECORDING) return 0L
            val elapsed = (nowElapsedMs - startedAtElapsedMs).coerceAtLeast(0L)
            return (WINDOW_MS - elapsed).coerceIn(0L, WINDOW_MS)
        }
    }

    internal data class Capture(
        val events: JSONArray,
        val model: String?,
        val firmware: String? = null,
        val durationMs: Long = 0L,
        val fromRecording: Boolean = false,
        val pairing: Boolean = false,
        val address: String? = null,
    )

    internal class Recording(
        val pairing: Boolean,
        var address: String?,
        val start: Long,
        val startedAtWallMs: Long = System.currentTimeMillis(),
        var firmware: String? = null,
    ) {
        val events = mutableListOf<Event>()
        var model: String? = null
        var sealed: Boolean = false
        var endedAtWallMs: Long? = null
        var finalDurationMs: Long = 0L

        fun record(now: Long, stage: Stage, outcome: Outcome, target: String?): Boolean {
            if (sealed) return false
            val elapsed = now - start
            if (elapsed !in 0 until WINDOW_MS) return false
            val matches = when (stage) {
                Stage.SCAN -> pairing && address == null
                Stage.PAIR -> pairing && address != null && address == target
                else -> address != null && address == target
            }
            if (matches) {
                if (events.size >= MAX_EVENTS) {
                    events.removeAt(HEAD_RESERVE_EVENTS)
                }
                events.add(Event(stage, outcome, elapsed))
            }
            return matches
        }
    }

    private enum class DiskLoadOutcome {
        ABSENT,
        CORRUPT,
        PRUNED,
        RESTORED,
        RESTORED_NEEDS_PERSIST,
    }

    private data class SideEffectDispatch(
        val context: Context,
        val snapshot: SessionSnapshot,
        val generation: Long,
        val immediate: Boolean,
        val nowElapsedMs: Long,
        val autoSealed: Boolean = false,
    )

    private const val SESSION_FILE_NAME = "vitabridge-diagnostics-session.json"
    internal const val WINDOW_MS = 120_000L
    internal const val MAX_EVENTS = 100
    internal const val HEAD_RESERVE_EVENTS = 20
    internal const val READY_SESSION_TTL_MS = 24L * 60L * 60L * 1000L
    private const val RECORDING_NOTIF_THROTTLE_MS = 1_000L

    private val persistExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "vb-diag-persist").apply { isDaemon = true }
    }
    private val notifLock = Any()

    private var recording: Recording? = null
    private var appContext: Context? = null
    private var loadedFromDisk = false
    private var activeAutoSeal: Pair<Handler, Runnable>? = null
    private var lastRecordingNotifAtElapsedMs: Long = Long.MIN_VALUE
    private var sessionGeneration: Long = 0L

    @JvmStatic
    fun restoreIfPresent(context: Context) {
        val appCtx = context.applicationContext ?: context
        val file = sessionFile(appCtx)
        val backup = File("${file.path}.bak")
        if (!file.exists() && !backup.exists()) return
        snapshot(appCtx)
    }

    internal fun snapshot(
        context: Context,
        nowWallMs: Long = System.currentTimeMillis(),
        nowElapsedMs: Long = SystemClock.elapsedRealtime(),
    ): SessionSnapshot {
        val (snap, dispatch) = synchronized(this) {
            val appCtx = context.applicationContext ?: context
            appContext = appCtx
            val (changed, autoSealed) = ensureLoadedAndEvaluateLocked(appCtx, nowWallMs, nowElapsedMs)
            val currentSnap = buildSnapshotLocked(nowElapsedMs)
            val sideEffect = if (changed) {
                SideEffectDispatch(
                    appCtx,
                    currentSnap,
                    sessionGeneration,
                    immediate = true,
                    nowElapsedMs = nowElapsedMs,
                    autoSealed = autoSealed,
                )
            } else {
                null
            }
            currentSnap to sideEffect
        }
        if (dispatch != null) {
            dispatchUiSideEffects(dispatch)
        }
        return snap
    }

    internal fun begin(
        context: Context,
        pairing: Boolean,
        address: String?,
        model: String? = null,
        firmware: String? = null,
        nowWallMs: Long = System.currentTimeMillis(),
        nowElapsedMs: Long = SystemClock.elapsedRealtime(),
    ): SessionSnapshot {
        val (snap, dispatch) = synchronized(this) {
            val appCtx = context.applicationContext ?: context
            appContext = appCtx
            loadedFromDisk = true
            cancelAutoSealLocked()

            val next = Recording(
                pairing = pairing,
                address = address?.takeIf { it.isNotBlank() },
                start = nowElapsedMs,
                startedAtWallMs = nowWallMs,
                firmware = firmware?.takeIf { it.isNotBlank() },
            ).apply {
                this.model = model?.takeIf { it.isNotBlank() }
            }
            recording = next
            lastRecordingNotifAtElapsedMs = Long.MIN_VALUE
            val gen = ++sessionGeneration
            scheduleAutoSealLocked(WINDOW_MS)
            enqueueWrite(appCtx, serializeLocked(next))

            val currentSnap = buildSnapshotLocked(nowElapsedMs)
            currentSnap to SideEffectDispatch(appCtx, currentSnap, gen, immediate = true, nowElapsedMs = nowElapsedMs)
        }
        VitaBridgeDiagnosticsPrompt.clearPending()
        dispatchUiSideEffects(dispatch)
        return snap
    }

    internal fun begin(pairing: Boolean, address: String?) {
        val nowElapsedMs = SystemClock.elapsedRealtime()
        val nowWallMs = System.currentTimeMillis()
        val dispatch = synchronized(this) {
            loadedFromDisk = true
            cancelAutoSealLocked()
            val next = Recording(
                pairing = pairing,
                address = address?.takeIf { it.isNotBlank() },
                start = nowElapsedMs,
                startedAtWallMs = nowWallMs,
            )
            recording = next
            lastRecordingNotifAtElapsedMs = Long.MIN_VALUE
            val gen = ++sessionGeneration
            scheduleAutoSealLocked(WINDOW_MS)
            val ctx = appContext
            if (ctx != null) {
                enqueueWrite(ctx, serializeLocked(next))
                SideEffectDispatch(ctx, buildSnapshotLocked(nowElapsedMs), gen, immediate = true, nowElapsedMs = nowElapsedMs)
            } else {
                null
            }
        }
        if (dispatch != null) {
            dispatchUiSideEffects(dispatch)
        }
    }

    internal fun stopRecording(
        context: Context,
        nowWallMs: Long = System.currentTimeMillis(),
        nowElapsedMs: Long = SystemClock.elapsedRealtime(),
    ): Capture {
        val (capture, dispatch) = synchronized(this) {
            val appCtx = context.applicationContext ?: context
            appContext = appCtx
            var stateChanged = ensureLoadedAndEvaluateLocked(appCtx, nowWallMs, nowElapsedMs).first
            val active = recording
            if (active != null && !active.sealed) {
                val duration = if (nowElapsedMs < active.start) {
                    active.events.lastOrNull()?.elapsedMs?.coerceIn(0L, WINDOW_MS) ?: 0L
                } else {
                    (nowElapsedMs - active.start).coerceIn(0L, WINDOW_MS)
                }
                sealLocked(active, finalDurationMs = duration, endedAtWallMs = nowWallMs)
                sessionGeneration++
                enqueueWrite(appCtx, serializeLocked(active))
                stateChanged = true
            }
            val resultCapture = recording?.let { buildCaptureLocked(it, nowElapsedMs) }
                ?: Capture(JSONArray(), null, fromRecording = false)
            val sideEffect = if (stateChanged) {
                SideEffectDispatch(
                    appCtx,
                    buildSnapshotLocked(nowElapsedMs),
                    sessionGeneration,
                    immediate = true,
                    nowElapsedMs = nowElapsedMs,
                )
            } else {
                null
            }
            resultCapture to sideEffect
        }
        VitaBridgeDiagnosticsPrompt.clearPending()
        if (dispatch != null) {
            dispatchUiSideEffects(dispatch)
        }
        return capture
    }

    internal fun peekCapture(
        context: Context,
        nowWallMs: Long = System.currentTimeMillis(),
        nowElapsedMs: Long = SystemClock.elapsedRealtime(),
    ): Capture? {
        snapshot(context, nowWallMs, nowElapsedMs)
        return synchronized(this) {
            recording?.let { buildCaptureLocked(it, nowElapsedMs) }
        }
    }

    internal fun clearSession(context: Context? = null) {
        val nowElapsedMs = SystemClock.elapsedRealtime()
        val dispatch = synchronized(this) {
            val effectiveCtx = context?.applicationContext ?: context ?: appContext
            if (effectiveCtx != null) {
                appContext = effectiveCtx
            }
            loadedFromDisk = true
            cancelAutoSealLocked()
            recording = null
            lastRecordingNotifAtElapsedMs = Long.MIN_VALUE
            val gen = ++sessionGeneration
            if (effectiveCtx != null) {
                enqueueDelete(effectiveCtx)
                SideEffectDispatch(
                    effectiveCtx,
                    idleSnapshot(),
                    gen,
                    immediate = true,
                    nowElapsedMs = nowElapsedMs,
                )
            } else {
                null
            }
        }
        VitaBridgeDiagnosticsPrompt.clearPending()
        if (dispatch != null) {
            dispatchUiSideEffects(dispatch)
        }
    }

    @JvmStatic
    fun pairingStarted(address: String, model: String) {
        val nowWallMs = System.currentTimeMillis()
        val nowElapsedMs = SystemClock.elapsedRealtime()
        val dispatch = synchronized(this) {
            val active = recording ?: return@synchronized null
            if (active.sealed) return@synchronized null

            if (nowElapsedMs < active.start || nowElapsedMs - active.start >= WINDOW_MS) {
                val ctx = appContext
                val sealedOrPruned = sealOrPruneExpiredLocked(active, ctx, nowWallMs, nowElapsedMs)
                if (sealedOrPruned && ctx != null) {
                    return@synchronized SideEffectDispatch(
                        ctx,
                        buildSnapshotLocked(nowElapsedMs),
                        sessionGeneration,
                        immediate = true,
                        nowElapsedMs = nowElapsedMs,
                        autoSealed = recording?.sealed == true,
                    )
                }
                return@synchronized null
            }

            if (!active.pairing) return@synchronized null
            if (active.address == null || active.address == address) {
                active.address = address
                active.model = model
                active.record(nowElapsedMs, Stage.PAIR, Outcome.STARTED, address)
                val gen = ++sessionGeneration
                val ctx = appContext
                if (ctx != null) {
                    enqueueWrite(ctx, serializeLocked(active))
                    return@synchronized SideEffectDispatch(
                        ctx,
                        buildSnapshotLocked(nowElapsedMs),
                        gen,
                        immediate = false,
                        nowElapsedMs = nowElapsedMs,
                    )
                }
            }
            null
        }
        if (dispatch != null) {
            dispatchUiSideEffects(dispatch)
        }
    }

    @JvmStatic
    fun record(stage: Stage, outcome: Outcome, target: String?) {
        val nowElapsedMs = SystemClock.elapsedRealtime()
        val nowWallMs = System.currentTimeMillis()
        val dispatch = synchronized(this) {
            val active = recording ?: return@synchronized null
            if (active.sealed) return@synchronized null

            if (nowElapsedMs < active.start || nowElapsedMs - active.start >= WINDOW_MS) {
                val ctx = appContext
                val sealedOrPruned = sealOrPruneExpiredLocked(active, ctx, nowWallMs, nowElapsedMs)
                if (sealedOrPruned && ctx != null) {
                    return@synchronized SideEffectDispatch(
                        ctx,
                        buildSnapshotLocked(nowElapsedMs),
                        sessionGeneration,
                        immediate = true,
                        nowElapsedMs = nowElapsedMs,
                        autoSealed = recording?.sealed == true,
                    )
                }
                return@synchronized null
            }

            if (!active.record(nowElapsedMs, stage, outcome, target)) {
                return@synchronized null
            }
            val gen = ++sessionGeneration
            val ctx = appContext
            if (ctx != null) {
                enqueueWrite(ctx, serializeLocked(active))
                SideEffectDispatch(
                    ctx,
                    buildSnapshotLocked(nowElapsedMs),
                    gen,
                    immediate = false,
                    nowElapsedMs = nowElapsedMs,
                )
            } else {
                null
            }
        }
        if (dispatch != null) {
            dispatchUiSideEffects(dispatch)
        }
    }

    internal fun flushPersistenceForTesting(timeoutMs: Long = 5_000L) {
        persistExecutor.submit {}.get(timeoutMs, TimeUnit.MILLISECONDS)
    }

    internal fun simulateProcessRestartForTesting() {
        synchronized(this) {
            cancelAutoSealLocked()
            recording = null
            loadedFromDisk = false
            appContext = null
            lastRecordingNotifAtElapsedMs = Long.MIN_VALUE
            sessionGeneration++
        }
    }

    internal fun resetForTesting(context: Context? = null) {
        val effectiveCtx = synchronized(this) {
            val ctx = context?.applicationContext ?: context ?: appContext
            cancelAutoSealLocked()
            recording = null
            loadedFromDisk = false
            appContext = null
            lastRecordingNotifAtElapsedMs = Long.MIN_VALUE
            sessionGeneration++
            if (ctx != null) {
                enqueueDelete(ctx)
            }
            ctx
        }
        flushPersistenceForTesting()
        if (effectiveCtx != null) {
            synchronized(notifLock) {
                VitaBridgeDiagnosticsNotifier.cancel(effectiveCtx)
            }
        }
    }

    internal fun formatCountdown(remainingMs: Long): String {
        val totalSeconds = (remainingMs.coerceAtLeast(0L) + 999L) / 1_000L
        return String.format(Locale.ROOT, "%02d:%02d", totalSeconds / 60L, totalSeconds % 60L)
    }

    internal fun formatDuration(durationMs: Long): String {
        val totalSeconds = durationMs.coerceAtLeast(0L) / 1_000L
        return String.format(Locale.ROOT, "%02d:%02d", totalSeconds / 60L, totalSeconds % 60L)
    }

    /**
     * Loads persisted session on first access (if not yet loaded) and evaluates expiry / 24h TTL.
     * Returns true ONLY when the logical state actually changed (loaded active session, auto-sealed,
     * or pruned a stale session), never on steady-state reads.
     */
    private fun ensureLoadedAndEvaluateLocked(
        appCtx: Context,
        nowWallMs: Long,
        nowElapsedMs: Long,
    ): Pair<Boolean, Boolean> {
        var stateChanged = false
        var autoSealed = false
        if (!loadedFromDisk) {
            loadedFromDisk = true
            if (recording == null) {
                when (loadFromDiskLocked(appCtx, nowWallMs, nowElapsedMs)) {
                    DiskLoadOutcome.ABSENT -> Unit
                    DiskLoadOutcome.CORRUPT -> enqueueDelete(appCtx)
                    DiskLoadOutcome.PRUNED -> {
                        enqueueDelete(appCtx)
                        sessionGeneration++
                        stateChanged = true
                    }
                    DiskLoadOutcome.RESTORED -> {
                        sessionGeneration++
                        stateChanged = true
                    }
                    DiskLoadOutcome.RESTORED_NEEDS_PERSIST -> {
                        recording?.let { enqueueWrite(appCtx, serializeLocked(it)) }
                        sessionGeneration++
                        stateChanged = true
                    }
                }
            }
        }

        val current = recording ?: return stateChanged to autoSealed
        if (!current.sealed) {
            if (nowElapsedMs < current.start || nowElapsedMs - current.start >= WINDOW_MS) {
                if (sealOrPruneExpiredLocked(current, appCtx, nowWallMs, nowElapsedMs)) {
                    stateChanged = true
                    autoSealed = recording?.sealed == true
                }
            }
        } else if (isStaleReady(current.endedAtWallMs, current.startedAtWallMs, nowWallMs)) {
            cancelAutoSealLocked()
            recording = null
            lastRecordingNotifAtElapsedMs = Long.MIN_VALUE
            enqueueDelete(appCtx)
            sessionGeneration++
            stateChanged = true
        }
        return stateChanged to autoSealed
    }

    private fun sealOrPruneExpiredLocked(
        active: Recording,
        appCtx: Context?,
        nowWallMs: Long,
        nowElapsedMs: Long,
    ): Boolean {
        if (active.sealed) return false
        val finalDuration = if (nowElapsedMs < active.start) {
            active.events.lastOrNull()?.elapsedMs?.coerceIn(0L, WINDOW_MS) ?: 0L
        } else {
            WINDOW_MS
        }
        val endedAtWall = active.startedAtWallMs + finalDuration
        if (isStaleReady(endedAtWall, active.startedAtWallMs, nowWallMs)) {
            cancelAutoSealLocked()
            recording = null
            lastRecordingNotifAtElapsedMs = Long.MIN_VALUE
            if (appCtx != null) enqueueDelete(appCtx)
            sessionGeneration++
            return true
        }
        sealLocked(active, finalDurationMs = finalDuration, endedAtWallMs = endedAtWall)
        if (appCtx != null) enqueueWrite(appCtx, serializeLocked(active))
        sessionGeneration++
        return true
    }

    private fun sealLocked(active: Recording, finalDurationMs: Long, endedAtWallMs: Long) {
        cancelAutoSealLocked()
        active.sealed = true
        active.finalDurationMs = finalDurationMs.coerceIn(0L, WINDOW_MS)
        active.endedAtWallMs = endedAtWallMs
    }

    private fun isStaleReady(endedAtWallMs: Long?, startedAtWallMs: Long, nowWallMs: Long): Boolean {
        val ref = endedAtWallMs ?: startedAtWallMs
        return nowWallMs - ref > READY_SESSION_TTL_MS
    }

    private fun loadFromDiskLocked(
        appCtx: Context,
        nowWallMs: Long,
        nowElapsedMs: Long,
    ): DiskLoadOutcome {
        val raw = try {
            AtomicFile(sessionFile(appCtx)).readFully()
        } catch (_: FileNotFoundException) {
            return DiskLoadOutcome.ABSENT
        } catch (_: Exception) {
            return DiskLoadOutcome.CORRUPT
        }

        val parsed = try {
            parsePersistedRecording(raw)
        } catch (_: Exception) {
            return DiskLoadOutcome.CORRUPT
        }

        if (parsed.sealed) {
            if (isStaleReady(parsed.endedAtWallMs, parsed.startedAtWallMs, nowWallMs)) {
                recording = null
                return DiskLoadOutcome.PRUNED
            }
            recording = parsed
            return DiskLoadOutcome.RESTORED
        }

        // Unsealed RECORDING recovered from disk
        if (nowElapsedMs < parsed.start) {
            // Device rebooted before the recording was sealed
            val finalDuration = parsed.events.lastOrNull()?.elapsedMs?.coerceIn(0L, WINDOW_MS) ?: 0L
            val endedAtWall = parsed.startedAtWallMs + finalDuration
            if (isStaleReady(endedAtWall, parsed.startedAtWallMs, nowWallMs)) {
                recording = null
                return DiskLoadOutcome.PRUNED
            }
            sealLocked(parsed, finalDurationMs = finalDuration, endedAtWallMs = endedAtWall)
            recording = parsed
            return DiskLoadOutcome.RESTORED_NEEDS_PERSIST
        }

        val elapsed = nowElapsedMs - parsed.start
        if (elapsed >= WINDOW_MS) {
            val endedAtWall = parsed.startedAtWallMs + WINDOW_MS
            if (isStaleReady(endedAtWall, parsed.startedAtWallMs, nowWallMs)) {
                recording = null
                return DiskLoadOutcome.PRUNED
            }
            sealLocked(parsed, finalDurationMs = WINDOW_MS, endedAtWallMs = endedAtWall)
            recording = parsed
            return DiskLoadOutcome.RESTORED_NEEDS_PERSIST
        }

        recording = parsed
        scheduleAutoSealLocked(WINDOW_MS - elapsed)
        return DiskLoadOutcome.RESTORED
    }

    private fun parsePersistedRecording(raw: ByteArray): Recording {
        val json = JSONObject(raw.toString(Charsets.UTF_8))
        if (!json.has("pairing") ||
            !json.has("started_at_wall_ms") ||
            !json.has("started_at_elapsed_ms") ||
            !json.has("sealed")
        ) {
            throw IllegalArgumentException("Missing required diagnostics session fields")
        }
        val pairing = json.getBoolean("pairing")
        val startedAtWallMs = json.getLong("started_at_wall_ms")
        val startedAtElapsedMs = json.getLong("started_at_elapsed_ms")
        val sealed = json.getBoolean("sealed")
        if (startedAtWallMs < 0L || startedAtElapsedMs < 0L) {
            throw IllegalArgumentException("Negative timestamps in diagnostics session")
        }
        val address = json.optNullableString("address")
        val model = json.optNullableString("model")
        val firmware = json.optNullableString("firmware")
        val endedAtWallMs = if (json.isNull("ended_at_wall_ms")) null else json.getLong("ended_at_wall_ms")
        val durationMs = json.optLong("duration_ms", 0L).coerceIn(0L, WINDOW_MS)

        val eventsArray = json.getJSONArray("events")
        val rec = Recording(
            pairing = pairing,
            address = address,
            start = startedAtElapsedMs,
            startedAtWallMs = startedAtWallMs,
            firmware = firmware,
        ).apply {
            this.model = model
            this.sealed = sealed
            this.endedAtWallMs = endedAtWallMs
            this.finalDurationMs = durationMs
        }

        val limit = minOf(eventsArray.length(), MAX_EVENTS)
        for (i in 0 until limit) {
            val item = eventsArray.getJSONObject(i)
            val stageStr = item.getString("stage")
            val outcomeStr = item.getString("outcome")
            val elapsedMs = item.getLong("elapsed_ms")
            val stage = Stage.entries.firstOrNull { it.name.lowercase(Locale.ROOT) == stageStr }
                ?: throw IllegalArgumentException("Invalid stage: $stageStr")
            val outcome = Outcome.entries.firstOrNull { it.name.lowercase(Locale.ROOT) == outcomeStr }
                ?: throw IllegalArgumentException("Invalid outcome: $outcomeStr")
            if (elapsedMs !in 0L until WINDOW_MS) {
                throw IllegalArgumentException("Invalid elapsed_ms: $elapsedMs")
            }
            rec.events.add(Event(stage, outcome, elapsedMs))
        }
        return rec
    }

    private fun serializeLocked(rec: Recording): ByteArray {
        val eventsJson = JSONArray()
        for (event in rec.events) {
            eventsJson.put(event.json())
        }
        val root = JSONObject()
            .put("pairing", rec.pairing)
            .put("address", rec.address ?: JSONObject.NULL)
            .put("model", rec.model ?: JSONObject.NULL)
            .put("firmware", rec.firmware ?: JSONObject.NULL)
            .put("started_at_wall_ms", rec.startedAtWallMs)
            .put("started_at_elapsed_ms", rec.start)
            .put("ended_at_wall_ms", rec.endedAtWallMs ?: JSONObject.NULL)
            .put("duration_ms", rec.finalDurationMs)
            .put("sealed", rec.sealed)
            .put("events", eventsJson)
        return root.toString().toByteArray(Charsets.UTF_8)
    }

    private fun buildSnapshotLocked(nowElapsedMs: Long): SessionSnapshot {
        val current = recording ?: return idleSnapshot()
        val phase = if (current.sealed) Phase.READY else Phase.RECORDING
        val durationMs = if (current.sealed) {
            current.finalDurationMs.coerceIn(0L, WINDOW_MS)
        } else {
            (nowElapsedMs - current.start).coerceIn(0L, WINDOW_MS)
        }
        return SessionSnapshot(
            phase = phase,
            pairing = current.pairing,
            address = current.address,
            model = current.model,
            firmware = current.firmware,
            startedAtWallMs = current.startedAtWallMs,
            startedAtElapsedMs = current.start,
            endedAtWallMs = current.endedAtWallMs,
            durationMs = durationMs,
            eventCount = current.events.size,
        )
    }

    private fun buildCaptureLocked(rec: Recording, nowElapsedMs: Long): Capture {
        val durationMs = if (rec.sealed) {
            rec.finalDurationMs.coerceIn(0L, WINDOW_MS)
        } else {
            (nowElapsedMs - rec.start).coerceIn(0L, WINDOW_MS)
        }
        return Capture(
            events = JSONArray(rec.events.map(Event::json)),
            model = rec.model,
            firmware = rec.firmware,
            durationMs = durationMs,
            fromRecording = true,
            pairing = rec.pairing,
            address = rec.address,
        )
    }

    private fun idleSnapshot(): SessionSnapshot = SessionSnapshot(
        phase = Phase.IDLE,
        pairing = false,
        address = null,
        model = null,
        firmware = null,
        startedAtWallMs = 0L,
        startedAtElapsedMs = 0L,
        endedAtWallMs = null,
        durationMs = 0L,
        eventCount = 0,
    )

    private fun scheduleAutoSealLocked(delayMs: Long) {
        cancelAutoSealLocked()
        val mainLooper = runCatching { Looper.getMainLooper() }.getOrNull() ?: return
        val handler = Handler(mainLooper)
        val runnable = Runnable { onAutoSealTimer() }
        activeAutoSeal = handler to runnable
        handler.postDelayed(runnable, delayMs.coerceAtLeast(0L))
    }

    private fun cancelAutoSealLocked() {
        val pair = activeAutoSeal ?: return
        pair.first.removeCallbacks(pair.second)
        activeAutoSeal = null
    }

    private fun onAutoSealTimer() {
        val ctx = synchronized(this) { appContext }
        if (ctx != null) {
            val snap = snapshot(ctx)
            if (snap.phase == Phase.RECORDING) {
                synchronized(this) {
                    val active = recording
                    if (active != null && !active.sealed) {
                        val rem = (WINDOW_MS - (SystemClock.elapsedRealtime() - active.start).coerceAtLeast(0L))
                            .coerceAtLeast(0L)
                        if (rem > 0L) scheduleAutoSealLocked(rem)
                    }
                }
            }
            return
        }

        synchronized(this) {
            val active = recording ?: return
            if (active.sealed) return
            val nowElapsed = SystemClock.elapsedRealtime()
            val nowWall = System.currentTimeMillis()
            if (nowElapsed < active.start || nowElapsed - active.start >= WINDOW_MS) {
                sealOrPruneExpiredLocked(active, null, nowWall, nowElapsed)
            } else {
                scheduleAutoSealLocked(WINDOW_MS - (nowElapsed - active.start))
            }
        }
    }

    private fun dispatchUiSideEffects(dispatch: SideEffectDispatch) {
        val stillCurrent = synchronized(this) { dispatch.generation == sessionGeneration }
        if (stillCurrent) {
            runCatching {
                LocalBroadcastManager.getInstance(dispatch.context)
                    .sendBroadcast(Intent(ACTION_STATE_CHANGED))
            }
        }

        synchronized(notifLock) {
            val shouldNotify = synchronized(this) {
                if (dispatch.generation != sessionGeneration) return@synchronized false
                if (dispatch.snapshot.phase != Phase.RECORDING || dispatch.immediate) {
                    lastRecordingNotifAtElapsedMs = if (dispatch.snapshot.phase == Phase.RECORDING) {
                        dispatch.nowElapsedMs
                    } else {
                        Long.MIN_VALUE
                    }
                    true
                } else {
                    val due = lastRecordingNotifAtElapsedMs == Long.MIN_VALUE ||
                        (dispatch.nowElapsedMs - lastRecordingNotifAtElapsedMs) >= RECORDING_NOTIF_THROTTLE_MS
                    if (due) {
                        lastRecordingNotifAtElapsedMs = dispatch.nowElapsedMs
                    }
                    due
                }
            }
            if (shouldNotify) {
                if (dispatch.snapshot.phase == Phase.IDLE) {
                    VitaBridgeDiagnosticsNotifier.cancel(dispatch.context)
                } else {
                    VitaBridgeDiagnosticsNotifier.update(dispatch.context, dispatch.snapshot)
                }
            }
        }
        if (stillCurrent && dispatch.autoSealed && dispatch.snapshot.phase == Phase.READY) {
            VitaBridgeDiagnosticsPrompt.onAutoSealed(dispatch.context, dispatch.snapshot, dispatch.generation)
        }
    }

    private fun sessionFile(context: Context): File =
        File(context.noBackupFilesDir, SESSION_FILE_NAME)

    private fun enqueueWrite(context: Context, bytes: ByteArray) {
        val file = sessionFile(context)
        persistExecutor.execute {
            val atomic = AtomicFile(file)
            var stream: FileOutputStream? = null
            try {
                stream = atomic.startWrite()
                stream.write(bytes)
                atomic.finishWrite(stream)
            } catch (_: IOException) {
                if (stream != null) atomic.failWrite(stream)
            }
        }
    }

    private fun enqueueDelete(context: Context) {
        val file = sessionFile(context)
        persistExecutor.execute {
            runCatching { AtomicFile(file).delete() }
        }
    }

    private fun JSONObject.optNullableString(key: String): String? =
        if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }
}
