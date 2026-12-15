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

import nodomain.freeyourgadget.gadgetbridge.devices.RealtimeHeartRateMode

/**
 * Framework-independent state machine for live heart rate display.
 *
 * The controller owns no Android objects and no BLE state: the host supplies a clock and
 * a [Transport] that translates the three commands into device-specific actions. This keeps
 * the timing rules (first-sample timeout, continuous-stream renewal, background stop)
 * testable with a virtual clock, for every device brand alike.
 */
class VitaBridgeLiveHeartRateController(
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val transport: Transport = object : Transport {},
) {
    /** Transport hooks a host wires to its realtime heart rate implementation. */
    interface Transport {
        /** Enable or disable the device's continuous realtime heart rate stream. */
        fun setRealtimeEnabled(enabled: Boolean) {}

        /** Ask the device for a single heart rate reading. */
        fun requestOneShotMeasurement() {}

        /** Renew an already active continuous stream before the device lets it lapse. */
        fun renewContinuousStream() {}
    }

    /** Snapshot of the samples collected during the current session. */
    data class HrStats(
        val currentBpm: Int = 0,
        val minBpm: Int = 0,
        val maxBpm: Int = 0,
        val avgBpm: Int = 0,
        val sampleCount: Int = 0,
        val samples: List<Pair<Long, Int>> = emptyList(),
    ) {
        /** Records [bpm] and recomputes the derived values. */
        fun plus(timestampMs: Long, bpm: Int): HrStats {
            val updated = samples + (timestampMs to bpm)
            return copy(
                currentBpm = bpm,
                minBpm = if (sampleCount == 0) bpm else minOf(minBpm, bpm),
                maxBpm = if (sampleCount == 0) bpm else maxOf(maxBpm, bpm),
                avgBpm = updated.sumOf { it.second } / updated.size,
                sampleCount = sampleCount + 1,
                samples = updated,
            )
        }
    }

    /** Observable state of the live heart rate session. */
    sealed class LiveHrState {
        /** The device does not support realtime heart rate. */
        data object UNSUPPORTED : LiveHrState()

        /** Idle, ready to start; retains the last known reading between sessions. */
        data class IDLE(
            val lastBpm: Int = 0,
            val lastSampleTimeMs: Long = 0L,
            val errorMessage: String? = null,
        ) : LiveHrState()

        /** Waiting for the first sample, with a [FIRST_SAMPLE_TIMEOUT_MS] deadline. */
        data class CONNECTING(
            val connectStartedAtMs: Long,
            val lastPulseAtMs: Long = connectStartedAtMs,
        ) : LiveHrState()

        /** Receiving a continuous stream of samples. */
        data class STREAMING(
            val connectStartedAtMs: Long,
            val lastPulseAtMs: Long,
            val stats: HrStats,
        ) : LiveHrState()

        /** A single measurement completed. */
        data class ONE_SHOT_DONE(val stats: HrStats) : LiveHrState()

        /** Passive listener mode: samples arrive without an explicit request. */
        data class DEVICE_MANAGED(val stats: HrStats) : LiveHrState()

        /** No valid sample arrived within the first-sample timeout. */
        data class TIMED_OUT(val errorMessage: String = "First heart rate sample timed out") : LiveHrState()

        /** The device disconnected while a session was active. */
        data class DISCONNECTED(val errorMessage: String = "Device disconnected") : LiveHrState()
    }

    companion object {
        /** Deadline for the first sample after [start]. */
        const val FIRST_SAMPLE_TIMEOUT_MS = 15_000L

        /** How often an active continuous stream is renewed. */
        const val PULSE_RENEWAL_INTERVAL_MS = 1_000L

        /** Highest bpm accepted as a valid sample. */
        const val MAX_VALID_BPM = 250
    }

    /** Current observable state. */
    var state: LiveHrState = LiveHrState.IDLE()
        private set

    private var mode: RealtimeHeartRateMode = RealtimeHeartRateMode.UNSUPPORTED
    private var isConnected: Boolean = false
    private var lastBpm: Int = 0
    private var lastSampleTimeMs: Long = 0L

    /** Binds the device capability and connection status; resets to IDLE. */
    fun bindDevice(mode: RealtimeHeartRateMode, isConnected: Boolean) {
        this.mode = mode
        this.isConnected = isConnected
        state = if (mode == RealtimeHeartRateMode.UNSUPPORTED) {
            LiveHrState.UNSUPPORTED
        } else {
            LiveHrState.IDLE(lastBpm, lastSampleTimeMs)
        }
    }

    /** Begins a session according to the bound [mode]. */
    fun start() {
        if (mode == RealtimeHeartRateMode.UNSUPPORTED) {
            state = LiveHrState.UNSUPPORTED
            return
        }
        if (!isConnected) {
            state = LiveHrState.DISCONNECTED()
            return
        }
        when (mode) {
            RealtimeHeartRateMode.DEVICE_MANAGED -> {
                state = LiveHrState.DEVICE_MANAGED(HrStats())
            }
            RealtimeHeartRateMode.ONE_SHOT -> {
                state = LiveHrState.CONNECTING(nowMs())
                transport.requestOneShotMeasurement()
            }
            RealtimeHeartRateMode.CONTINUOUS_STREAM -> {
                val now = nowMs()
                state = LiveHrState.CONNECTING(now, now)
                transport.setRealtimeEnabled(true)
            }
            RealtimeHeartRateMode.UNSUPPORTED -> Unit
        }
    }

    /** Stops an active continuous session; [fromBackground] marks an app-background stop. */
    fun stop(fromBackground: Boolean = false) {
        val active = state is LiveHrState.CONNECTING || state is LiveHrState.STREAMING
        if (active && mode == RealtimeHeartRateMode.CONTINUOUS_STREAM) {
            transport.setRealtimeEnabled(false)
        }
        if (active || state is LiveHrState.ONE_SHOT_DONE || state is LiveHrState.TIMED_OUT) {
            state = LiveHrState.IDLE(lastBpm, lastSampleTimeMs)
        }
    }

    /** Called when the app goes to the background: stops an active session. */
    fun onBackgrounded() {
        if (state is LiveHrState.CONNECTING || state is LiveHrState.STREAMING) {
            stop(fromBackground = true)
        }
    }

    /** Called when device connectivity changes; a drop during a session ends it. */
    fun onConnectionChanged(isConnected: Boolean) {
        this.isConnected = isConnected
        if (!isConnected && (state is LiveHrState.CONNECTING || state is LiveHrState.STREAMING)) {
            state = LiveHrState.DISCONNECTED()
        }
    }

    /** Accepts a heart rate sample, ignoring readings outside the valid range. */
    fun onHeartRateSample(bpm: Int, timestampMs: Long = nowMs()) {
        if (bpm <= 0 || bpm > MAX_VALID_BPM) return
        lastBpm = bpm
        lastSampleTimeMs = timestampMs

        when (val current = state) {
            is LiveHrState.CONNECTING -> when (mode) {
                RealtimeHeartRateMode.ONE_SHOT ->
                    state = LiveHrState.ONE_SHOT_DONE(HrStats().plus(timestampMs, bpm))
                RealtimeHeartRateMode.CONTINUOUS_STREAM ->
                    state = LiveHrState.STREAMING(
                        current.connectStartedAtMs,
                        current.lastPulseAtMs,
                        HrStats().plus(timestampMs, bpm),
                    )
                else -> Unit
            }
            is LiveHrState.STREAMING ->
                state = current.copy(stats = current.stats.plus(timestampMs, bpm))
            is LiveHrState.DEVICE_MANAGED ->
                state = current.copy(stats = current.stats.plus(timestampMs, bpm))
            else -> Unit
        }
    }

    /** Advances time-based rules: first-sample timeout and continuous-stream renewal. */
    fun onTick(currentTimeMs: Long = nowMs()) {
        when (val current = state) {
            is LiveHrState.CONNECTING -> {
                if (currentTimeMs - current.connectStartedAtMs >= FIRST_SAMPLE_TIMEOUT_MS) {
                    if (mode == RealtimeHeartRateMode.CONTINUOUS_STREAM) {
                        transport.setRealtimeEnabled(false)
                    }
                    state = LiveHrState.TIMED_OUT()
                } else {
                    renewIfDue(currentTimeMs, current.lastPulseAtMs)
                }
            }
            is LiveHrState.STREAMING -> {
                renewIfDue(currentTimeMs, current.lastPulseAtMs)
            }
            else -> Unit
        }
    }

    private fun renewIfDue(currentTimeMs: Long, lastPulseAtMs: Long) {
        if (mode != RealtimeHeartRateMode.CONTINUOUS_STREAM) return
        if (currentTimeMs - lastPulseAtMs < PULSE_RENEWAL_INTERVAL_MS) return
        transport.renewContinuousStream()
        val newPulseAt = currentTimeMs
        when (val current = state) {
            is LiveHrState.CONNECTING -> state = current.copy(lastPulseAtMs = newPulseAt)
            is LiveHrState.STREAMING -> state = current.copy(lastPulseAtMs = newPulseAt)
            else -> Unit
        }
    }
}

/**
 * Brand-neutral [VitaBridgeLiveHeartRateController.Transport] wrapper that forwards one-shot
 * requests directly and throttles continuous-stream keep-alive renewals to [renewalIntervalMs]
 * (default 10s) so 1-second UI ticks never flood BLE/BR transports with redundant start packets.
 */
class VitaBridgeThrottledLiveHrTransport(
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val renewalIntervalMs: Long = DEFAULT_RENEWAL_INTERVAL_MS,
    private val onSetRealtimeEnabled: (Boolean) -> Unit,
    private val onRequestOneShot: () -> Unit,
) : VitaBridgeLiveHeartRateController.Transport {
    companion object {
        const val DEFAULT_RENEWAL_INTERVAL_MS = 10_000L
    }

    private var lastSentAtMs: Long = 0L

    override fun setRealtimeEnabled(enabled: Boolean) {
        lastSentAtMs = if (enabled) nowMs() else 0L
        onSetRealtimeEnabled(enabled)
    }

    override fun requestOneShotMeasurement() {
        onRequestOneShot()
    }

    override fun renewContinuousStream() {
        val now = nowMs()
        if (now - lastSentAtMs >= renewalIntervalMs) {
            lastSentAtMs = now
            onSetRealtimeEnabled(true)
        }
    }
}
