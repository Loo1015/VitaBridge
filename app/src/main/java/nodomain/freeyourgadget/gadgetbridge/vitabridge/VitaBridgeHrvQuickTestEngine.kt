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

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Pure-Kotlin, brand-neutral 60-second HRV Quick Test engine and transparent Task Force (1996)
 * time-domain HRV calculator (RMSSD, SDNN, pNN50, mean HR, signal quality).
 *
 * The 60-second measurement window begins only when the first plausible beat-to-beat RR interval
 * arrives, so warm-up / PPG lock-on time never shortens the collected beat-to-beat series.
 */
class VitaBridgeHrvQuickTestEngine(
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val transport: Transport = object : Transport {},
) {
    /** Host transport hook that starts or stops live beat-to-beat RRI streaming on the wearable. */
    interface Transport {
        fun setRriEnabled(enabled: Boolean) {}
    }

    /** A single beat-to-beat RR interval reading (in milliseconds) with optional vendor SQI. */
    data class RriSample(
        val rriMs: Int,
        val sqi: Int? = null,
    )

    /** Failure reasons surfaced to the UI with actionable recovery guidance. */
    enum class FailureReason {
        NO_SIGNAL_TIMEOUT,
        INSUFFICIENT_SIGNAL,
        DISCONNECTED,
    }

    /** Transparent time-domain HRV summary computed from a completed 60-second test. */
    data class HrvQuickTestResult(
        val measuredAtMs: Long,
        val rmssdMs: Double,
        val sdnnMs: Double,
        val pnn50Pct: Double,
        val meanHrBpm: Int,
        val validBeats: Int,
        val totalBeats: Int,
        val signalQualityPct: Int,
    )

    /** Observable state machine for a 60-second HRV quick test session. */
    sealed class HrvTestState {
        data class IDLE(val lastResult: HrvQuickTestResult? = null) : HrvTestState()

        data class WAITING_SIGNAL(
            val waitStartedAtMs: Long,
            val remainingSec: Int = TEST_DURATION_SECONDS,
        ) : HrvTestState()

        data class MEASURING(
            val measuringStartedAtMs: Long,
            val remainingSec: Int,
            val liveBpm: Int,
            val validBeats: Int,
            val totalBeats: Int,
            val signalQualityPct: Int,
        ) : HrvTestState()

        data class COMPLETED(val result: HrvQuickTestResult) : HrvTestState()

        data class FAILED(val reason: FailureReason) : HrvTestState()
    }

    private data class IndexedCandidate(val rawIndex: Int, val rriMs: Int)

    companion object {
        const val TEST_DURATION_MS = 60_000L
        const val TEST_DURATION_SECONDS = 60
        const val FIRST_SIGNAL_TIMEOUT_MS = 15_000L
        const val MIN_VALID_RR_MS = 300
        const val MAX_VALID_RR_MS = 2_000
        const val ECTOPIC_MAX_REL_DIFF = 0.20
        const val MIN_VALID_INTERVALS = 20
        const val MIN_ADJACENT_PAIRS = 15
        private const val MEDIAN_WINDOW_RADIUS = 2

        internal fun isPlausibleBeat(rriMs: Int, sqi: Int?): Boolean =
            (sqi == null || sqi > 0) && rriMs in MIN_VALID_RR_MS..MAX_VALID_RR_MS

        /**
         * Computes RMSSD, SDNN, pNN50, mean HR, and signal quality from raw beat-to-beat RR
         * intervals using Malik / Task Force 1996 artifact rejection:
         * 1. Physiological range filter (`300..2000 ms`) + SQI filter (`sqi == null || sqi > 0`).
         * 2. Local 5-beat sliding-window median filter rejecting beats deviating by `> 20%`.
         * 3. Strictly adjacent beat pairs (`rawIndex[k] == rawIndex[k-1] + 1`) for RMSSD and pNN50
         *    so dropped or ectopic beats never fabricate artificial beat-to-beat differences.
         */
        @JvmStatic
        fun computeMetrics(rawSamples: List<RriSample>, measuredAtMs: Long): HrvQuickTestResult? {
            if (rawSamples.isEmpty()) return null

            val candidates = ArrayList<IndexedCandidate>(rawSamples.size)
            for (index in rawSamples.indices) {
                val sample = rawSamples[index]
                if (isPlausibleBeat(sample.rriMs, sample.sqi)) {
                    candidates.add(IndexedCandidate(index, sample.rriMs))
                }
            }
            if (candidates.size < MIN_VALID_INTERVALS) return null

            val accepted = ArrayList<IndexedCandidate>(candidates.size)
            for (i in candidates.indices) {
                val start = maxOf(0, i - MEDIAN_WINDOW_RADIUS)
                val end = minOf(candidates.lastIndex, i + MEDIAN_WINDOW_RADIUS)
                val window = IntArray(end - start + 1) { offset -> candidates[start + offset].rriMs }
                window.sort()
                val mid = window.size / 2
                val localMedian = if (window.size % 2 == 1) {
                    window[mid].toDouble()
                } else {
                    (window[mid - 1] + window[mid]) / 2.0
                }
                val candidate = candidates[i]
                if (localMedian > 0.0 && abs(candidate.rriMs - localMedian) / localMedian <= ECTOPIC_MAX_REL_DIFF) {
                    accepted.add(candidate)
                }
            }
            if (accepted.size < MIN_VALID_INTERVALS) return null

            val adjacentDiffs = ArrayList<Int>(accepted.size)
            for (k in 1 until accepted.size) {
                if (accepted[k].rawIndex == accepted[k - 1].rawIndex + 1) {
                    adjacentDiffs.add(accepted[k].rriMs - accepted[k - 1].rriMs)
                }
            }
            if (adjacentDiffs.size < MIN_ADJACENT_PAIRS) return null

            val rmssdMs = sqrt(
                adjacentDiffs.sumOf { diff ->
                    val d = diff.toDouble()
                    d * d
                } / adjacentDiffs.size,
            )
            val meanNn = accepted.sumOf { it.rriMs.toDouble() } / accepted.size
            val sdnnMs = sqrt(
                accepted.sumOf { (it.rriMs - meanNn).pow(2) } / (accepted.size - 1),
            )
            val pnn50Pct = 100.0 * adjacentDiffs.count { abs(it) > 50 } / adjacentDiffs.size
            val meanHrBpm = (60_000.0 / meanNn).roundToInt()
            val signalQualityPct = (100.0 * accepted.size / rawSamples.size).roundToInt().coerceIn(0, 100)

            return HrvQuickTestResult(
                measuredAtMs = measuredAtMs,
                rmssdMs = rmssdMs,
                sdnnMs = sdnnMs,
                pnn50Pct = pnn50Pct,
                meanHrBpm = meanHrBpm,
                validBeats = accepted.size,
                totalBeats = rawSamples.size,
                signalQualityPct = signalQualityPct,
            )
        }
    }

    var state: HrvTestState = HrvTestState.IDLE()
        private set

    private var streamActive: Boolean = false
    private var lastResult: HrvQuickTestResult? = null
    private val rawSamples = mutableListOf<RriSample>()
    private var validBeatCount: Int = 0
    private var latestValidRriMs: Int = 0

    /** Starts a fresh 60-second HRV quick test session from IDLE, COMPLETED, or FAILED. */
    fun start(isConnected: Boolean = true) {
        if (state is HrvTestState.WAITING_SIGNAL || state is HrvTestState.MEASURING) return
        if (!isConnected) {
            streamActive = false
            state = HrvTestState.FAILED(FailureReason.DISCONNECTED)
            return
        }
        rawSamples.clear()
        validBeatCount = 0
        latestValidRriMs = 0
        state = HrvTestState.WAITING_SIGNAL(
            waitStartedAtMs = nowMs(),
            remainingSec = TEST_DURATION_SECONDS,
        )
        streamActive = true
        transport.setRriEnabled(true)
    }

    /** Feeds a batch of beat-to-beat RR intervals (and optional SQI values) from the wearable. */
    fun onRriSamples(rriMs: IntArray, sqi: IntArray? = null, timestampMs: Long = nowMs()) {
        if (state !is HrvTestState.WAITING_SIGNAL && state !is HrvTestState.MEASURING) return
        if (rriMs.isEmpty()) return

        for (i in rriMs.indices) {
            val rr = rriMs[i]
            val q = sqi?.getOrNull(i)
            val plausible = isPlausibleBeat(rr, q)
            if (state is HrvTestState.WAITING_SIGNAL) {
                if (!plausible) {
                    continue
                }
                state = HrvTestState.MEASURING(
                    measuringStartedAtMs = timestampMs,
                    remainingSec = TEST_DURATION_SECONDS,
                    liveBpm = (60_000.0 / rr).roundToInt(),
                    validBeats = 0,
                    totalBeats = 0,
                    signalQualityPct = 100,
                )
            }
            rawSamples.add(RriSample(rr, q))
            if (plausible) {
                validBeatCount++
                latestValidRriMs = rr
            }
        }

        val current = state
        if (current is HrvTestState.MEASURING) {
            val elapsed = (timestampMs - current.measuringStartedAtMs).coerceAtLeast(0L)
            val remainingSec = ceil((TEST_DURATION_MS - elapsed).coerceAtLeast(1L) / 1_000.0)
                .toInt()
                .coerceIn(1, TEST_DURATION_SECONDS)
            val liveBpm = if (latestValidRriMs > 0) (60_000.0 / latestValidRriMs).roundToInt() else current.liveBpm
            val qualityPct = if (rawSamples.isEmpty()) 0 else {
                (100.0 * validBeatCount / rawSamples.size).roundToInt().coerceIn(0, 100)
            }
            state = current.copy(
                remainingSec = remainingSec,
                liveBpm = liveBpm,
                validBeats = validBeatCount,
                totalBeats = rawSamples.size,
                signalQualityPct = qualityPct,
            )
        }
    }

    /** Advances time-based rules: 15s first-signal timeout and 60s countdown completion. */
    fun onTick(currentTimeMs: Long = nowMs()) {
        when (val current = state) {
            is HrvTestState.WAITING_SIGNAL -> {
                if (currentTimeMs - current.waitStartedAtMs >= FIRST_SIGNAL_TIMEOUT_MS) {
                    stopStreamOnce()
                    state = HrvTestState.FAILED(FailureReason.NO_SIGNAL_TIMEOUT)
                }
            }
            is HrvTestState.MEASURING -> {
                val elapsed = currentTimeMs - current.measuringStartedAtMs
                if (elapsed >= TEST_DURATION_MS) {
                    stopStreamOnce()
                    val result = computeMetrics(rawSamples, currentTimeMs)
                    if (result != null) {
                        lastResult = result
                        state = HrvTestState.COMPLETED(result)
                    } else {
                        state = HrvTestState.FAILED(FailureReason.INSUFFICIENT_SIGNAL)
                    }
                } else {
                    val remaining = ceil((TEST_DURATION_MS - elapsed) / 1_000.0)
                        .toInt()
                        .coerceIn(1, TEST_DURATION_SECONDS)
                    state = current.copy(remainingSec = remaining)
                }
            }
            else -> Unit
        }
    }

    /** Stops any active RRI stream idempotently and returns to IDLE. */
    fun stop() {
        stopStreamOnce()
        rawSamples.clear()
        validBeatCount = 0
        latestValidRriMs = 0
        state = HrvTestState.IDLE(lastResult)
    }

    /** Stops an active RRI stream when the host screen backgrounds; preserves completed results. */
    fun onBackgrounded() {
        if (state is HrvTestState.WAITING_SIGNAL || state is HrvTestState.MEASURING) {
            stop()
        } else {
            stopStreamOnce()
        }
    }

    /** Marks a mid-test connection loss without writing stop packets over a disconnected transport. */
    fun onConnectionChanged(isConnected: Boolean) {
        if (!isConnected) {
            streamActive = false
            if (state is HrvTestState.WAITING_SIGNAL || state is HrvTestState.MEASURING) {
                state = HrvTestState.FAILED(FailureReason.DISCONNECTED)
            }
        }
    }

    private fun stopStreamOnce() {
        if (streamActive) {
            streamActive = false
            transport.setRriEnabled(false)
        }
    }
}
