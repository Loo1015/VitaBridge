package nodomain.freeyourgadget.gadgetbridge.vitabridge.diagnostics

import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

object VitaBridgeDiagnostics {
    enum class Stage { SCAN, PAIR, CONNECTION, SYNC, DRIVER }
    enum class Outcome { STARTED, SUCCESS, FAILED, OBSERVED }

    internal data class Event(val stage: Stage, val outcome: Outcome, val elapsedMs: Long) {
        fun json() = JSONObject()
            .put("stage", stage.name.lowercase(Locale.ROOT))
            .put("outcome", outcome.name.lowercase(Locale.ROOT))
            .put("elapsed_ms", elapsedMs)
    }

    internal class Recording(val pairing: Boolean, var address: String?, val start: Long) {
        val events = mutableListOf<Event>()
        var model: String? = null

        fun record(now: Long, stage: Stage, outcome: Outcome, target: String?) {
            val elapsed = now - start
            if (elapsed !in 0 until WINDOW_MS || events.size >= MAX_EVENTS) return
            val matches = when (stage) {
                Stage.SCAN -> pairing && address == null
                Stage.PAIR -> pairing && address != null && address == target
                else -> address != null && address == target
            }
            if (matches) events.add(Event(stage, outcome, elapsed))
        }
    }

    private var recording: Recording? = null

    @Synchronized
    internal fun begin(pairing: Boolean, address: String?) {
        recording = Recording(pairing, address, SystemClock.elapsedRealtime())
    }

    @Synchronized
    internal fun current(pairing: Boolean, address: String?): Boolean =
        recording?.let {
            it.pairing == pairing && (it.address == address || (pairing && (it.address == null || address == null)))
        } == true

    @Synchronized
    internal fun finish(pairing: Boolean, address: String?): Capture {
        if (!current(pairing, address)) return Capture(JSONArray(), null)
        val completed = checkNotNull(recording)
        recording = null
        return Capture(JSONArray(completed.events.map(Event::json)), completed.model)
    }

    internal data class Capture(val events: JSONArray, val model: String?)

    @JvmStatic
    @Synchronized
    fun pairingStarted(address: String, model: String) {
        val active = recording ?: return
        if (!active.pairing || SystemClock.elapsedRealtime() - active.start >= WINDOW_MS) return
        if (active.address == null || active.address == address) {
            active.address = address
            active.model = model
            record(Stage.PAIR, Outcome.STARTED, address)
        }
    }

    @JvmStatic
    @Synchronized
    fun record(stage: Stage, outcome: Outcome, target: String?) {
        recording?.record(SystemClock.elapsedRealtime(), stage, outcome, target)
    }

    internal const val WINDOW_MS = 120_000L
    private const val MAX_EVENTS = 40
}
