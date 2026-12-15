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

import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHrvQuickTestEngine.FailureReason
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHrvQuickTestEngine.HrvTestState
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHrvQuickTestEngine.RriSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt

class VitaBridgeHrvQuickTestEngineTest {
    private class RecordingTransport : VitaBridgeHrvQuickTestEngine.Transport {
        val enabledCalls = mutableListOf<Boolean>()
        override fun setRriEnabled(enabled: Boolean) {
            enabledCalls += enabled
        }
    }

    private class Fixture {
        var clockMs = 10_000_000L
        val transport = RecordingTransport()
        val engine = VitaBridgeHrvQuickTestEngine(
            nowMs = { clockMs },
            transport = transport,
        )
    }

    @Test
    fun computeMetrics_exactMathOnKnownAlternatingSeries() {
        // 30 alternating beats: 800, 860, 800, 860, ...
        // Every adjacent diff has |diff| = 60 (> 50 ms), so:
        // RMSSD = 60.0 ms, pNN50 = 100.0%, meanNn = 830.0 ms, meanHr = round(60000/830) = 72 bpm
        // SDNN = sqrt(30 * 30^2 / 29) = sqrt(27000 / 29)
        val samples = List(30) { idx -> RriSample(if (idx % 2 == 0) 800 else 860, sqi = 100) }
        val result = VitaBridgeHrvQuickTestEngine.computeMetrics(samples, measuredAtMs = 123_456L)

        assertNotNull(result)
        result!!
        assertEquals(123_456L, result.measuredAtMs)
        assertEquals(60.0, result.rmssdMs, 0.001)
        assertEquals(sqrt(27_000.0 / 29.0), result.sdnnMs, 0.001)
        assertEquals(100.0, result.pnn50Pct, 0.001)
        assertEquals(72, result.meanHrBpm)
        assertEquals(30, result.validBeats)
        assertEquals(30, result.totalBeats)
        assertEquals(100, result.signalQualityPct)
    }

    @Test
    fun computeMetrics_filtersEctopicBeatAndNeverDiffsAcrossDroppedGap() {
        // First 12 beats at 800 ms (diff = 0 across 11 adjacent pairs),
        // then 1 ectopic outlier at 1300 ms (> +20% of 800 ms) — rejected,
        // then 12 beats at 900 ms (diff = 0 across 11 adjacent pairs).
        // If RMSSD mistakenly diffed across the removed ectopic beat (900 - 800 = 100), RMSSD > 0 & pNN50 > 0.
        // Because strictly adjacent rawIndex pairs are required, all 22 adjacent diffs are 0!
        val samples = buildList {
            repeat(12) { add(RriSample(800, sqi = 100)) }
            add(RriSample(1_300, sqi = 100)) // ectopic spike (> 20% deviation from local median)
            repeat(12) { add(RriSample(900, sqi = 100)) }
        }
        val result = VitaBridgeHrvQuickTestEngine.computeMetrics(samples, measuredAtMs = 999L)

        assertNotNull(result)
        result!!
        assertEquals(24, result.validBeats)
        assertEquals(25, result.totalBeats)
        assertEquals(0.0, result.rmssdMs, 0.0001)
        assertEquals(0.0, result.pnn50Pct, 0.0001)
    }

    @Test
    fun computeMetrics_sqiZeroRejectedAndNeverBridgedWhileSqiNullAccepted() {
        val withSqiZeroGap = buildList {
            repeat(12) { add(RriSample(750, sqi = 90)) }
            add(RriSample(800, sqi = 0)) // bad SQI -> dropped
            repeat(12) { add(RriSample(850, sqi = 90)) }
        }
        val gapResult = VitaBridgeHrvQuickTestEngine.computeMetrics(withSqiZeroGap, measuredAtMs = 1L)
        assertNotNull(gapResult)
        assertEquals(24, gapResult!!.validBeats)
        assertEquals(25, gapResult.totalBeats)
        assertEquals(0.0, gapResult.rmssdMs, 0.0001)

        // Vendors without SQI report sqi == null and must be accepted cleanly
        val noSqiSamples = List(25) { idx -> RriSample(800 + (idx % 2) * 20, sqi = null) }
        val noSqiResult = VitaBridgeHrvQuickTestEngine.computeMetrics(noSqiSamples, measuredAtMs = 2L)
        assertNotNull(noSqiResult)
        assertEquals(25, noSqiResult!!.validBeats)
        assertEquals(20.0, noSqiResult.rmssdMs, 0.001)
        assertEquals(100, noSqiResult.signalQualityPct)
    }

    @Test
    fun computeMetrics_emptyAndTooFewCandidatesReturnNullAndEvenWindowMedianHandled() {
        assertNull(VitaBridgeHrvQuickTestEngine.computeMetrics(emptyList(), measuredAtMs = 0L))

        val tooFew = List(VitaBridgeHrvQuickTestEngine.MIN_VALID_INTERVALS - 1) { RriSample(800, 100) }
        assertNull(VitaBridgeHrvQuickTestEngine.computeMetrics(tooFew, measuredAtMs = 0L))

        // Out-of-range beats (< 300 or > 2000) are filtered before median check
        val outOfRange = List(25) { idx -> RriSample(if (idx % 2 == 0) 250 else 2500, 100) }
        assertNull(VitaBridgeHrvQuickTestEngine.computeMetrics(outOfRange, measuredAtMs = 0L))

        // Edge index 1 has an even 4-element sliding window [0..3]:
        // sorted [700, 800, 900, 1000] -> exact even median = (800 + 900) / 2.0 = 850.0.
        // At index 1, rri = 1000: |1000 - 850| / 850 = 17.65% <= 20% (accepted),
        // whereas with an unaveraged upper/lower element it would misclassify boundary values.
        val evenEdge = buildList {
            add(RriSample(700, 100))
            add(RriSample(1_000, 100))
            add(RriSample(800, 100))
            add(RriSample(900, 100))
            repeat(20) { add(RriSample(850, 100)) }
        }
        val edgeResult = VitaBridgeHrvQuickTestEngine.computeMetrics(evenEdge, measuredAtMs = 5L)
        assertNotNull(edgeResult)
        assertEquals(24, edgeResult!!.validBeats)
    }

    @Test
    fun waitingSignal_timesOutAt15SecondsAndDisablesRriOnce() {
        val f = Fixture()
        f.engine.start()
        assertTrue(f.engine.state is HrvTestState.WAITING_SIGNAL)
        assertEquals(listOf(true), f.transport.enabledCalls)

        // Invalid beats while waiting must not start the 60s measurement window
        f.clockMs += 5_000L
        f.engine.onRriSamples(intArrayOf(0, 800), intArrayOf(0, 0), f.clockMs)
        assertTrue(f.engine.state is HrvTestState.WAITING_SIGNAL)

        f.clockMs += 10_000L // total 15s elapsed since start
        f.engine.onTick()
        val failed = f.engine.state as HrvTestState.FAILED
        assertEquals(FailureReason.NO_SIGNAL_TIMEOUT, failed.reason)
        assertEquals(listOf(true, false), f.transport.enabledCalls)
    }

    @Test
    fun sixtySecondWindowStartsOnFirstValidBeatAndComputesResultAtEnd() {
        val f = Fixture()
        f.engine.start()

        // 8s warm-up before first valid beat
        f.clockMs += 8_000L
        f.engine.onTick()
        assertTrue(f.engine.state is HrvTestState.WAITING_SIGNAL)

        // First valid beat arrives at t = +8s -> transitions to MEASURING with full 60s remaining
        val firstValidMs = f.clockMs
        f.engine.onRriSamples(intArrayOf(800), intArrayOf(100), firstValidMs)
        val measuringStart = f.engine.state as HrvTestState.MEASURING
        assertEquals(firstValidMs, measuringStart.measuringStartedAtMs)
        assertEquals(60, measuringStart.remainingSec)
        assertEquals(75, measuringStart.liveBpm)

        // Feed 59 more beats over the next 59 seconds
        for (sec in 1..59) {
            f.clockMs = firstValidMs + sec * 1_000L
            val rr = if (sec % 2 == 0) 800 else 860
            f.engine.onRriSamples(intArrayOf(rr), intArrayOf(100), f.clockMs)
            f.engine.onTick()
            assertTrue("Should still be measuring at +${sec}s", f.engine.state is HrvTestState.MEASURING)
            assertEquals(60 - sec, (f.engine.state as HrvTestState.MEASURING).remainingSec)
        }

        // At exactly +60s from first valid beat -> COMPLETED
        f.clockMs = firstValidMs + VitaBridgeHrvQuickTestEngine.TEST_DURATION_MS
        f.engine.onTick()
        val completed = f.engine.state as HrvTestState.COMPLETED
        assertEquals(60.0, completed.result.rmssdMs, 0.001)
        assertEquals(60, completed.result.validBeats)
        assertEquals(listOf(true, false), f.transport.enabledCalls)
    }

    @Test
    fun fewerThan20ValidBeatsAfter60SecondsFailsWithInsufficientSignal() {
        val f = Fixture()
        f.engine.start()
        val startMs = f.clockMs
        f.engine.onRriSamples(IntArray(10) { 800 }, IntArray(10) { 100 }, startMs)
        assertTrue(f.engine.state is HrvTestState.MEASURING)

        f.clockMs = startMs + VitaBridgeHrvQuickTestEngine.TEST_DURATION_MS
        f.engine.onTick()

        val failed = f.engine.state as HrvTestState.FAILED
        assertEquals(FailureReason.INSUFFICIENT_SIGNAL, failed.reason)
        assertEquals(listOf(true, false), f.transport.enabledCalls)
    }

    @Test
    fun stopAndBackgroundedDisableStreamIdempotentlyWhileDisconnectSendsZeroBleWrites() {
        val f = Fixture()
        f.engine.start()
        f.engine.onRriSamples(intArrayOf(800), intArrayOf(100), f.clockMs)

        f.engine.stop()
        f.engine.stop()
        f.engine.onBackgrounded()
        assertTrue(f.engine.state is HrvTestState.IDLE)
        assertEquals(listOf(true, false), f.transport.enabledCalls)

        // Start a second session and simulate connection drop: zero BLE writes on disconnect
        f.transport.enabledCalls.clear()
        f.engine.start()
        f.engine.onRriSamples(intArrayOf(820), intArrayOf(100), f.clockMs)
        assertEquals(listOf(true), f.transport.enabledCalls)

        f.engine.onConnectionChanged(false)
        val failed = f.engine.state as HrvTestState.FAILED
        assertEquals(FailureReason.DISCONNECTED, failed.reason)
        assertEquals(listOf(true), f.transport.enabledCalls)

        // Subsequent stop after disconnect also sends zero BLE writes
        f.engine.stop()
        assertEquals(listOf(true), f.transport.enabledCalls)

        // Starting while already disconnected surfaces FAILED(DISCONNECTED) without BLE writes
        f.transport.enabledCalls.clear()
        f.engine.start(isConnected = false)
        assertEquals(FailureReason.DISCONNECTED, (f.engine.state as HrvTestState.FAILED).reason)
        assertTrue(f.transport.enabledCalls.isEmpty())
    }
}
