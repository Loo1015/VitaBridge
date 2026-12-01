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

import nodomain.freeyourgadget.gadgetbridge.util.BodyCompositionCalculator.BodyComposition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class VitaBridgeBodyFatStabilizerTest {

    private val dayMs = 24L * 60L * 60L * 1000L
    private val baseTs = 1_760_000_000_000L

    private fun comp(weightKg: Float, fatPct: Float): BodyComposition {
        val ffm = weightKg * (1f - fatPct / 100f)
        val bone = 2.8f
        val muscle = (ffm - bone).coerceAtLeast(10f)
        val water = (100f - fatPct) * 0.7f
        val bmr = Math.round(21.6f * ffm + 370f)
        return BodyComposition(fatPct, water, muscle, bone, bmr)
    }

    private fun input(dayOffset: Double, weightKg: Float, fatPct: Float?, ohm: Int? = 500) =
        VitaBridgeBodyFatStabilizer.Input(
            timestampMs = baseTs + (dayOffset * dayMs).toLong(),
            weightKg = weightKg,
            impedanceOhm = if (fatPct != null) ohm else null,
            rawComposition = fatPct?.let { comp(weightKg, it) }
        )

    @Test
    fun coldStart_doesNotClampFirstTwoReadings() {
        val result = VitaBridgeBodyFatStabilizer.stabilize(
            listOf(
                input(0.0, 65.5f, 18.0f),
                input(0.5, 65.5f, 21.5f)
            )
        )
        assertFalse(result[0].wasStabilized)
        assertFalse(result[1].wasStabilized)
        assertEquals(21.5f, result[1].effectiveComposition!!.bodyFatPercent, 1e-4f)
    }

    @Test
    fun isolatedSpikeAtSameWeight_isStabilizedDeterministicallyNearBaseline() {
        val list = listOf(
            input(0.0, 65.6f, 18.2f),
            input(1.0, 65.8f, 18.6f),
            input(2.0, 65.8f, 18.4f),
            input(2.2, 65.8f, 22.1f, ohm = 720) // sudden dry-foot spike
        )
        val out = VitaBridgeBodyFatStabilizer.stabilize(list)

        assertFalse(out[0].wasStabilized)
        assertFalse(out[1].wasStabilized)
        assertFalse(out[2].wasStabilized)
        assertTrue(out[3].wasStabilized)

        val baseline = (18.2f + 18.6f + 18.4f) / 3f // 18.4%
        val effFat = out[3].effectiveComposition!!.bodyFatPercent
        assertTrue("Stabilized fat $effFat should stay within +-0.4% of $baseline", abs(effFat - baseline) <= 0.45f)
        assertEquals(22.1f, out[3].rawComposition!!.bodyFatPercent, 1e-4f)

        // Determinism check: reversed input order produces bit-for-bit identical effective value
        val reversedOut = VitaBridgeBodyFatStabilizer.stabilize(list.reversed())
        assertEquals(effFat, reversedOut[0].effectiveComposition!!.bodyFatPercent, 0f)
        assertEquals(out[3].effectiveComposition!!.basalMetabolicRate, reversedOut[0].effectiveComposition!!.basalMetabolicRate)
    }

    @Test
    fun prefersSameWeightMeanOverDifferentWeightHistory() {
        val list = listOf(
            input(0.0, 70.0f, 22.0f),
            input(1.0, 70.2f, 22.2f),
            input(3.0, 65.6f, 18.0f),
            input(4.0, 65.8f, 18.4f),
            input(4.5, 65.8f, 21.8f) // spike at 65.8 kg -> must anchor near 18.2%, not 22.1%
        )
        val out = VitaBridgeBodyFatStabilizer.stabilize(list)
        assertTrue(out[4].wasStabilized)
        val effFat = out[4].effectiveComposition!!.bodyFatPercent
        assertTrue("Expected anchor around 18.2%, got $effFat", effFat in 17.7f..18.7f)
    }

    @Test
    fun consecutiveAgreement_unlocksRealLevelShift() {
        val list = listOf(
            input(0.0, 65.8f, 18.2f),
            input(1.0, 65.8f, 18.4f),
            input(2.0, 65.8f, 21.0f), // first jump -> stabilized
            input(2.5, 65.8f, 21.3f)  // second consecutive reading agrees -> unlocked!
        )
        val out = VitaBridgeBodyFatStabilizer.stabilize(list)
        assertTrue(out[2].wasStabilized)
        assertFalse(out[3].wasStabilized)
        assertEquals(21.3f, out[3].effectiveComposition!!.bodyFatPercent, 1e-4f)
    }

    @Test
    fun physicallyAbsurdGymLikeReading_isAlwaysStabilizedEvenIfRepeated() {
        val list = listOf(
            input(0.0, 65.8f, 18.2f),
            input(1.0, 65.8f, 18.4f),
            input(2.0, 65.8f, 3.2f),
            input(2.1, 65.8f, 3.4f)
        )
        val out = VitaBridgeBodyFatStabilizer.stabilize(list)
        assertTrue(out[2].wasStabilized)
        assertTrue(out[3].wasStabilized)
        assertTrue(out[2].effectiveComposition!!.bodyFatPercent in 17.8f..18.8f)
        assertTrue(out[3].effectiveComposition!!.bodyFatPercent in 17.8f..18.8f)
    }

    @Test
    fun weightOnlySamples_passThroughWithoutBreakingBaseline() {
        val list = listOf(
            input(0.0, 65.8f, 18.2f),
            input(0.5, 65.8f, null),
            input(1.0, 65.8f, 18.4f),
            input(1.5, 65.8f, null),
            input(2.0, 65.8f, 21.9f)
        )
        val out = VitaBridgeBodyFatStabilizer.stabilize(list)
        assertNull(out[1].effectiveComposition)
        assertFalse(out[1].wasStabilized)
        assertNull(out[3].effectiveComposition)
        assertTrue(out[4].wasStabilized)
        assertNotNull(out[4].effectiveComposition)
    }

    @Test
    fun gradualRealTrendOrLargeWeightChange_isNotClamped() {
        val list = listOf(
            input(0.0, 68.0f, 20.0f),
            input(2.0, 67.6f, 19.6f),
            input(4.0, 67.1f, 19.1f),
            input(6.0, 65.0f, 17.0f) // weight dropped 2.1 kg -> real change, not clamped
        )
        val out = VitaBridgeBodyFatStabilizer.stabilize(list)
        assertTrue(out.none { it.wasStabilized })
        assertEquals(17.0f, out[3].effectiveComposition!!.bodyFatPercent, 1e-4f)
    }
}
