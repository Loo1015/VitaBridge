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
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeLiveHeartRateController.LiveHrState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VitaBridgeLiveHeartRateControllerTest {
    private class RecordingTransport : VitaBridgeLiveHeartRateController.Transport {
        val enabled = mutableListOf<Boolean>()
        var oneShotRequests = 0
        var renewals = 0

        override fun setRealtimeEnabled(enabled: Boolean) {
            this.enabled += enabled
        }

        override fun requestOneShotMeasurement() {
            oneShotRequests++
        }

        override fun renewContinuousStream() {
            renewals++
        }
    }

    private class Fixture {
        var clockMs = 1_000_000L
        val transport = RecordingTransport()
        val controller = VitaBridgeLiveHeartRateController(
            nowMs = { clockMs },
            transport = transport,
        )

        fun bind(mode: RealtimeHeartRateMode) = controller.bindDevice(mode, isConnected = true)
    }

    @Test
    fun continuousStream_startTicksSamplesStatsAndStop() {
        val f = Fixture()
        f.bind(RealtimeHeartRateMode.CONTINUOUS_STREAM)

        f.controller.start()
        assertTrue(f.controller.state is LiveHrState.CONNECTING)
        assertEquals(listOf(true), f.transport.enabled)

        f.clockMs += 1_000L
        f.controller.onTick()
        assertEquals(1, f.transport.renewals)
        f.clockMs += 1_000L
        f.controller.onTick()
        assertEquals(2, f.transport.renewals)

        f.controller.onHeartRateSample(72, f.clockMs)
        val streaming = f.controller.state as LiveHrState.STREAMING
        assertEquals(72, streaming.stats.currentBpm)
        assertEquals(72, streaming.stats.minBpm)
        assertEquals(72, streaming.stats.maxBpm)
        assertEquals(72, streaming.stats.avgBpm)
        assertEquals(1, streaming.stats.sampleCount)

        f.controller.onHeartRateSample(80, f.clockMs + 1_000L)
        f.controller.onHeartRateSample(66, f.clockMs + 2_000L)
        val stats = (f.controller.state as LiveHrState.STREAMING).stats
        assertEquals(66, stats.minBpm)
        assertEquals(80, stats.maxBpm)
        assertEquals(72, stats.avgBpm)
        assertEquals(3, stats.sampleCount)
        assertEquals(
            listOf(
                f.clockMs to 72,
                f.clockMs + 1_000L to 80,
                f.clockMs + 2_000L to 66,
            ),
            stats.samples,
        )

        f.controller.stop()
        assertTrue(f.controller.state is LiveHrState.IDLE)
        assertEquals(66, (f.controller.state as LiveHrState.IDLE).lastBpm)
        assertEquals(listOf(true, false), f.transport.enabled)
    }

    @Test
    fun firstSampleTimeout_at15Seconds() {
        val f = Fixture()
        f.bind(RealtimeHeartRateMode.CONTINUOUS_STREAM)
        f.controller.start()

        f.clockMs += VitaBridgeLiveHeartRateController.FIRST_SAMPLE_TIMEOUT_MS
        f.controller.onTick()

        assertTrue(f.controller.state is LiveHrState.TIMED_OUT)
        assertEquals(listOf(true, false), f.transport.enabled)
        assertEquals(0, f.transport.renewals)
    }

    @Test
    fun oneShot_requestsMeasurementAndDoesNotRenew() {
        val f = Fixture()
        f.bind(RealtimeHeartRateMode.ONE_SHOT)

        f.controller.start()
        assertEquals(1, f.transport.oneShotRequests)
        assertTrue(f.controller.state is LiveHrState.CONNECTING)

        f.clockMs += 5_000L
        f.controller.onTick()
        assertEquals(0, f.transport.renewals)
        assertTrue(f.transport.enabled.isEmpty())

        f.controller.onHeartRateSample(77, f.clockMs)
        val done = f.controller.state as LiveHrState.ONE_SHOT_DONE
        assertEquals(77, done.stats.currentBpm)
        assertEquals(1, done.stats.sampleCount)
        assertEquals(0, f.transport.renewals)
    }

    @Test
    fun deviceManaged_staysPassiveButTracksStats() {
        val f = Fixture()
        f.bind(RealtimeHeartRateMode.DEVICE_MANAGED)

        f.controller.start()
        assertTrue(f.controller.state is LiveHrState.DEVICE_MANAGED)
        assertTrue(f.transport.enabled.isEmpty())

        f.controller.onHeartRateSample(70, f.clockMs)
        f.controller.onHeartRateSample(90, f.clockMs + 1_000L)
        val managed = f.controller.state as LiveHrState.DEVICE_MANAGED
        assertEquals(70, managed.stats.minBpm)
        assertEquals(90, managed.stats.maxBpm)
        assertEquals(80, managed.stats.avgBpm)
        assertEquals(2, managed.stats.sampleCount)
        assertTrue(f.transport.enabled.isEmpty())
        assertEquals(0, f.transport.renewals)
        assertEquals(0, f.transport.oneShotRequests)
    }

    @Test
    fun connectionDropMidStream_transitionsToDisconnected() {
        val f = Fixture()
        f.bind(RealtimeHeartRateMode.CONTINUOUS_STREAM)
        f.controller.start()
        f.controller.onHeartRateSample(75, f.clockMs)

        f.controller.onConnectionChanged(false)

        assertTrue(f.controller.state is LiveHrState.DISCONNECTED)
    }

    @Test
    fun backgroundedMidStream_returnsToIdleAndDisablesRealtime() {
        val f = Fixture()
        f.bind(RealtimeHeartRateMode.CONTINUOUS_STREAM)
        f.controller.start()
        f.controller.onHeartRateSample(75, f.clockMs)

        f.controller.onBackgrounded()

        assertTrue(f.controller.state is LiveHrState.IDLE)
        assertEquals(75, (f.controller.state as LiveHrState.IDLE).lastBpm)
        assertEquals(listOf(true, false), f.transport.enabled)
    }

    @Test
    fun invalidBpmSamplesAreIgnored() {
        val f = Fixture()
        f.bind(RealtimeHeartRateMode.CONTINUOUS_STREAM)
        f.controller.start()
        f.controller.onHeartRateSample(70, f.clockMs)

        listOf(0, -5, 300).forEach { bpm ->
            f.controller.onHeartRateSample(bpm, f.clockMs + 1_000L)
        }

        val stats = (f.controller.state as LiveHrState.STREAMING).stats
        assertEquals(1, stats.sampleCount)
        assertEquals(70, stats.currentBpm)
        assertEquals(70, stats.minBpm)
        assertEquals(70, stats.maxBpm)
    }

    @Test
    fun unsupportedDevice_startIsNoOp() {
        val f = Fixture()
        f.bind(RealtimeHeartRateMode.UNSUPPORTED)

        f.controller.start()

        assertTrue(f.controller.state is LiveHrState.UNSUPPORTED)
        assertTrue(f.transport.enabled.isEmpty())
        assertEquals(0, f.transport.oneShotRequests)
    }

    @Test
    fun startWhileDisconnected_transitionsToDisconnected() {
        val f = Fixture()
        f.controller.bindDevice(RealtimeHeartRateMode.CONTINUOUS_STREAM, isConnected = false)

        f.controller.start()

        assertTrue(f.controller.state is LiveHrState.DISCONNECTED)
        assertTrue(f.transport.enabled.isEmpty())
    }

    @Test
    fun throttledTransport_forwardsOneShotAndThrottlesRenewalTo10Seconds() {
        var now = 500_000L
        val realtimeCalls = mutableListOf<Boolean>()
        var oneShotCount = 0
        val throttled = VitaBridgeThrottledLiveHrTransport(
            nowMs = { now },
            onSetRealtimeEnabled = { realtimeCalls += it },
            onRequestOneShot = { oneShotCount++ },
        )

        throttled.requestOneShotMeasurement()
        assertEquals(1, oneShotCount)
        assertTrue(realtimeCalls.isEmpty())

        throttled.setRealtimeEnabled(true)
        assertEquals(listOf(true), realtimeCalls)

        // Ticks every 1s for 9 seconds must not send duplicate enable packets
        repeat(9) {
            now += 1_000L
            throttled.renewContinuousStream()
        }
        assertEquals(listOf(true), realtimeCalls)

        // At exactly 10s elapsed, renewal fires once
        now += 1_000L
        throttled.renewContinuousStream()
        assertEquals(listOf(true, true), realtimeCalls)

        // Next 9s remain throttled
        repeat(9) {
            now += 1_000L
            throttled.renewContinuousStream()
        }
        assertEquals(listOf(true, true), realtimeCalls)

        // Stop resets throttle state and sends false
        throttled.setRealtimeEnabled(false)
        assertEquals(listOf(true, true, false), realtimeCalls)

        // Fresh start sets new baseline
        now += 500L
        throttled.setRealtimeEnabled(true)
        now += 5_000L
        throttled.renewContinuousStream()
        assertEquals(listOf(true, true, false, true), realtimeCalls)
    }
}
