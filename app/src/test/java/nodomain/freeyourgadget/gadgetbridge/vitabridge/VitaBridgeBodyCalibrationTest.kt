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

import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.util.BodyCompositionCalculator.BodyComposition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VitaBridgeBodyCalibrationTest {

    @Test
    fun maleNavyAndRfmFallbackProducePlausibleAnchorBodyFat() {
        val navyBf = VitaBridgeBodyCalibration.estimateAnchorBodyFatPercent(
            waistCm = 82.0,
            neckCm = 38.0,
            hipCm = null,
            heightCm = 178.0,
            gender = ActivityUser.GENDER_MALE,
        )
        assertNotNull(navyBf)
        assertTrue("Expected realistic male Navy BF (10..20%), got $navyBf", navyBf!! in 10.0..20.0)

        // Omitting neck cleanly falls back to male RFM: 64 - 20 * (178 / 82) ~= 20.59%
        val rfmBf = VitaBridgeBodyCalibration.estimateAnchorBodyFatPercent(
            waistCm = 82.0,
            neckCm = null,
            hipCm = null,
            heightCm = 178.0,
            gender = ActivityUser.GENDER_MALE,
        )
        assertNotNull(rfmBf)
        assertEquals(64.0 - 20.0 * (178.0 / 82.0), rfmBf!!, 0.01)
    }

    @Test
    fun femaleNavyHipAndOmittedHipRfmFallbackBothWork() {
        val navyFemale = VitaBridgeBodyCalibration.estimateAnchorBodyFatPercent(
            waistCm = 70.0,
            neckCm = 32.0,
            hipCm = 94.0,
            heightCm = 165.0,
            gender = ActivityUser.GENDER_FEMALE,
        )
        assertNotNull(navyFemale)
        assertTrue("Expected realistic female Navy BF (18..32%), got $navyFemale", navyFemale!! in 18.0..32.0)

        // Omitting hip falls back to female RFM: 76 - 20 * (165 / 70) ~= 28.86%
        val rfmFemale = VitaBridgeBodyCalibration.estimateAnchorBodyFatPercent(
            waistCm = 70.0,
            neckCm = 32.0,
            hipCm = null,
            heightCm = 165.0,
            gender = ActivityUser.GENDER_FEMALE,
        )
        assertNotNull(rfmFemale)
        assertEquals(76.0 - 20.0 * (165.0 / 70.0), rfmFemale!!, 0.01)
    }

    @Test
    fun unsetGenderFallsBackToMidpointAndInvalidInputsReturnNull() {
        val male = VitaBridgeBodyCalibration.estimateAnchorBodyFatPercent(80.0, null, null, 170.0, ActivityUser.GENDER_MALE)!!
        val female = VitaBridgeBodyCalibration.estimateAnchorBodyFatPercent(80.0, null, null, 170.0, ActivityUser.GENDER_FEMALE)!!
        val other = VitaBridgeBodyCalibration.estimateAnchorBodyFatPercent(80.0, null, null, 170.0, ActivityUser.GENDER_OTHER)!!
        assertEquals((male + female) / 2.0, other, 0.01)

        assertNull(VitaBridgeBodyCalibration.estimateAnchorBodyFatPercent(80.0, 38.0, null, 0.0, ActivityUser.GENDER_MALE))
        assertNull(VitaBridgeBodyCalibration.estimateAnchorBodyFatPercent(10.0, 38.0, null, 175.0, ActivityUser.GENDER_MALE))
    }

    @Test
    fun calibrationKClampsToSafetyBoundsAndHandlesColdStart() {
        val user = VitaBridgeBodyCalibration.UserMetrics(ActivityUser.GENDER_MALE, heightCm = 178, ageYears = 29)
        // Cold start (0 impedance weigh-ins) -> null (deferred anchoring)
        assertNull(VitaBridgeBodyCalibration.computeCalibrationK(15.0, emptyList(), user))

        val normalPoints = listOf(
            VitaBridgeBodyCalibration.WeighInPoint(74.0f, 480),
            VitaBridgeBodyCalibration.WeighInPoint(74.2f, 485),
            VitaBridgeBodyCalibration.WeighInPoint(73.8f, 478),
        )
        val kNormal = VitaBridgeBodyCalibration.computeCalibrationK(15.0, normalPoints, user)!!
        assertTrue("Expected k inside [0.85, 1.25], got $kNormal", kNormal in 0.85..1.25)

        // Extreme bogus BF (49%) must clamp k to K_MIN (0.85), never fly out of bounds
        val kLow = VitaBridgeBodyCalibration.computeCalibrationK(49.0, normalPoints, user)!!
        assertEquals(VitaBridgeBodyCalibration.K_MIN, kLow, 0.0001)
    }

    @Test
    fun ewmaImpedanceAttenuatesSpikesAndHoldsOutOfRange() {
        val first = VitaBridgeBodyCalibration.nextEwmaImpedance(500, null)!!
        assertEquals(500.0, first, 0.001)

        // Normal shift (+20 ohm <= 40 ohm) -> alpha = 0.25 => 500 + 0.25*20 = 505
        val normal = VitaBridgeBodyCalibration.nextEwmaImpedance(520, first)!!
        assertEquals(505.0, normal, 0.001)

        // Spike (+100 ohm > 40 ohm) -> alpha = 0.05 => 505 + 0.05*(605 - 505) = 510
        val spike = VitaBridgeBodyCalibration.nextEwmaImpedance(605, normal)!!
        assertEquals(510.0, spike, 0.001)

        // Out of range (90 ohm or 1800 ohm) -> preserves previous EWMA (510)
        assertEquals(510.0, VitaBridgeBodyCalibration.nextEwmaImpedance(90, spike)!!, 0.001)
        assertEquals(510.0, VitaBridgeBodyCalibration.nextEwmaImpedance(1800, spike)!!, 0.001)
    }

    @Test
    fun stabilizerAppliesCalibrationDeferredAnchorAndSkipsWeightOnlyScales() {
        val user = VitaBridgeBodyCalibration.UserMetrics(ActivityUser.GENDER_MALE, heightCm = 178, ageYears = 29)
        var resolvedK: Double? = null
        val runtime = VitaBridgeBodyCalibration.RuntimeCalibration(
            stored = VitaBridgeBodyCalibration.StoredCalibration(
                enabled = true,
                calibrationK = null, // Deferred cold-start anchoring
                waistCm = 80f,
                neckCm = 38f,
                hipCm = null,
            ),
            user = user,
            onAnchorResolved = { resolvedK = it },
        )

        val dayMs = 24L * 60 * 60 * 1000
        val baseComp = BodyComposition(21.0f, 56.0f, 54.0f, 3.2f, 1650)
        val inputs = listOf(
            // Weight-only scale sample (no impedance, no raw composition) -> must remain null!
            VitaBridgeBodyFatStabilizer.Input(1L * dayMs, 74.0f, null, null),
            // Normal impedance readings
            VitaBridgeBodyFatStabilizer.Input(2L * dayMs, 74.0f, 480, baseComp),
            VitaBridgeBodyFatStabilizer.Input(3L * dayMs, 74.0f, 484, baseComp),
            // Dry-foot impedance spike (+110 ohm jump)
            VitaBridgeBodyFatStabilizer.Input(4L * dayMs, 74.0f, 594, baseComp),
        )

        val out = VitaBridgeBodyFatStabilizer.stabilize(inputs, runtime)
        assertNotNull("Deferred cold-start k must auto-resolve", resolvedK)
        assertNull("Weight-only sample must stay null", out[0].effectiveComposition)
        assertNotNull(out[1].effectiveComposition)
        assertNotNull(out[2].effectiveComposition)
        assertNotNull(out[3].effectiveComposition)

        val normalBf = out[2].effectiveComposition!!.bodyFatPercent
        val spikeBf = out[3].effectiveComposition!!.bodyFatPercent
        assertFalse(out[2].wasStabilized)
        assertTrue("Large >40 ohm jump must be flagged as attenuated", out[3].wasStabilized)
        assertTrue(
            "EWMA alpha=0.05 must keep body fat stable across a +110 ohm spike (normal=$normalBf, spike=$spikeBf)",
            kotlin.math.abs(spikeBf - normalBf) < 1.0f,
        )
    }

    @Test
    fun protocolWhitelistAllowsVerified50kHzOhmScalesOnlyAndPassesThroughOthers() {
        assertTrue(VitaBridgeBodyCalibration.supportsStandardImpedanceCalibration(DeviceType.MICOMPOSITIONSCALE))
        assertTrue(VitaBridgeBodyCalibration.supportsStandardImpedanceCalibration(DeviceType.ONEBYONE_SCALE))
        assertFalse(VitaBridgeBodyCalibration.supportsStandardImpedanceCalibration(DeviceType.QN_SCALE))
        assertFalse(VitaBridgeBodyCalibration.supportsStandardImpedanceCalibration(DeviceType.F8SCALE))
        assertFalse(VitaBridgeBodyCalibration.supportsStandardImpedanceCalibration(DeviceType.MISMARTSCALE))
        assertFalse(VitaBridgeBodyCalibration.supportsStandardImpedanceCalibration(DeviceType.GENERIC_WEIGHT_SCALE))
        assertFalse(VitaBridgeBodyCalibration.supportsStandardImpedanceCalibration(null))

        val user = VitaBridgeBodyCalibration.UserMetrics(ActivityUser.GENDER_MALE, heightCm = 178, ageYears = 29)
        val runtime = VitaBridgeBodyCalibration.RuntimeCalibration(
            stored = VitaBridgeBodyCalibration.StoredCalibration(
                enabled = true,
                calibrationK = 1.05f,
                waistCm = 80f,
                neckCm = 38f,
            ),
            user = user,
        )
        val vendorComp = BodyComposition(22.4f, 55.0f, 53.0f, 3.1f, 1620)
        val unverifiedSample = VitaBridgeBodyFatStabilizer.Input(
            timestampMs = 1_000_000L,
            weightKg = 74.0f,
            impedanceOhm = 500,
            rawComposition = vendorComp,
            supportsStandardImpedanceCalibration = false,
        )
        val out = VitaBridgeBodyFatStabilizer.stabilize(listOf(unverifiedSample), runtime)
        assertEquals(22.4f, out.single().effectiveComposition!!.bodyFatPercent, 0.001f)
        assertFalse(out.single().wasStabilized)
    }
}
