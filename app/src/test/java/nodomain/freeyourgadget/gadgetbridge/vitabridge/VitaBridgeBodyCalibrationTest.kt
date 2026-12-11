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
        assertNull(VitaBridgeBodyCalibration.estimateAnchorBodyFatPercent(Double.NaN, 38.0, null, 175.0, ActivityUser.GENDER_MALE))
        assertNull(VitaBridgeBodyCalibration.estimateAnchorBodyFatPercent(80.0, 38.0, null, Double.POSITIVE_INFINITY, ActivityUser.GENDER_MALE))
    }

    @Test
    fun maleNavyWaistLessEqualNeckOrDeltaFiveFallsBackToRfmAndHandlesNonFiniteInputs() {
        // waist <= neck (with valid neck <= 70) -> must not throw or return NaN; gracefully falls back to RFM
        assertEquals(
            64.0 - 20.0 * (178.0 / 60.0),
            VitaBridgeBodyCalibration.estimateAnchorBodyFatPercent(60.0, 65.0, null, 178.0, ActivityUser.GENDER_MALE)!!,
            0.01,
        )
        // waist - neck == 5.0 (45 vs 40) -> RFM = 64 - 20*(178/45) = -15.11 -> clamped to BF_MIN (3.0)
        assertEquals(
            VitaBridgeBodyCalibration.BF_MIN,
            VitaBridgeBodyCalibration.estimateAnchorBodyFatPercent(45.0, 40.0, null, 178.0, ActivityUser.GENDER_MALE)!!,
            0.01,
        )
        // waist = 75, neck = 70 -> waist - neck == 5.0 -> RFM = 64 - 20 * (178 / 75) = 16.533%
        assertEquals(
            64.0 - 20.0 * (178.0 / 75.0),
            VitaBridgeBodyCalibration.estimateAnchorBodyFatPercent(75.0, 70.0, null, 178.0, ActivityUser.GENDER_MALE)!!,
            0.01,
        )

        val user = VitaBridgeBodyCalibration.UserMetrics(ActivityUser.GENDER_MALE, heightCm = 178, ageYears = 29)
        assertNull(VitaBridgeBodyCalibration.computeCalibrationK(Double.NaN, listOf(VitaBridgeBodyCalibration.WeighInPoint(74f, 480)), user))
        assertNull(VitaBridgeBodyCalibration.computeCalibrationK(Double.POSITIVE_INFINITY, listOf(VitaBridgeBodyCalibration.WeighInPoint(74f, 480)), user))
        assertNull(VitaBridgeBodyCalibration.computeCalibratedBodyFatPercent(Double.NaN, 500.0, 1.0, user))
        assertNull(VitaBridgeBodyCalibration.computeCalibratedBodyFatPercent(74.0, 500.0, Double.NaN, user))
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

    @Test
    fun segmentedCalibrationLeavesPreT0NullAndUsesCausalStepIntervalsWithExactInteriorBoundaries() {
        val dayMs = 24L * 60L * 60L * 1000L
        val t0 = 10L * dayMs
        val t1 = 30L * dayMs
        val t2 = 50L * dayMs
        val anchors = listOf(
            // Deliberately unsorted to verify deterministic sorting
            VitaBridgeBodyCalibration.ResolvedAnchor("r2", t2, "2026-04-19", waistCm = 76f, k = 1.12),
            VitaBridgeBodyCalibration.ResolvedAnchor("r0", t0, "2026-03-10", waistCm = 88f, k = 0.96),
            VitaBridgeBodyCalibration.ResolvedAnchor("r1", t1, "2026-03-30", waistCm = 80f, k = 1.08),
            // Non-finite k must be filtered out rather than poisoning coerceIn
            VitaBridgeBodyCalibration.ResolvedAnchor("bad", 25L * dayMs, "2026-03-25", waistCm = 84f, k = Double.NaN),
        )

        // Earlier than first record (pre-t_0) -> null (uncalibrated)
        assertNull(VitaBridgeBodyCalibration.resolveAnchorForTimestamp(5L * dayMs, anchors))
        assertNull(VitaBridgeBodyCalibration.resolveAnchorForTimestamp(t0 - 1L, anchors))

        // Exact t_0 -> r0
        val atT0 = VitaBridgeBodyCalibration.resolveAnchorForTimestamp(t0, anchors)!!
        assertEquals(0.96, atT0.k, 0.0001)
        assertEquals(88f, atT0.matchedWaistCm, 0.001f)

        // Interior of [t_0, t_1) -> still r0 (never retroactively shifted by r1)
        val mid01 = VitaBridgeBodyCalibration.resolveAnchorForTimestamp(20L * dayMs, anchors)!!
        assertEquals(0.96, mid01.k, 0.0001)
        assertEquals(88f, mid01.matchedWaistCm, 0.001f)

        // Exact interior boundary t_1 with 3+ anchors -> MUST return BOTH r1.k AND r1.waistCm
        val atT1 = VitaBridgeBodyCalibration.resolveAnchorForTimestamp(t1, anchors)!!
        assertEquals(1.08, atT1.k, 0.0001)
        assertEquals(80f, atT1.matchedWaistCm, 0.001f)

        // Interior of [t_1, t_2) -> r1
        val mid12 = VitaBridgeBodyCalibration.resolveAnchorForTimestamp(40L * dayMs, anchors)!!
        assertEquals(1.08, mid12.k, 0.0001)
        assertEquals(80f, mid12.matchedWaistCm, 0.001f)

        // At and after t_2 -> r2
        val atT2 = VitaBridgeBodyCalibration.resolveAnchorForTimestamp(t2, anchors)!!
        assertEquals(1.12, atT2.k, 0.0001)
        assertEquals(76f, atT2.matchedWaistCm, 0.001f)
        val after = VitaBridgeBodyCalibration.resolveAnchorForTimestamp(65L * dayMs, anchors)!!
        assertEquals(1.12, after.k, 0.0001)
        assertEquals(76f, after.matchedWaistCm, 0.001f)
    }

    @Test
    fun duplicateTimestampsDeterministicallySelectLatestUpdatedAtMsAndOutOfOrderWaistMatches() {
        val dayMs = 24L * 60L * 60L * 1000L
        val t0 = 10L * dayMs
        val dupOlder = VitaBridgeBodyCalibration.ResolvedAnchor("old", t0, "2026-03-10", waistCm = 86f, k = 0.95, updatedAtMs = 100L)
        val dupNewer = VitaBridgeBodyCalibration.ResolvedAnchor("new", t0, "2026-03-10", waistCm = 82f, k = 1.04, updatedAtMs = 200L)

        // Regardless of list order, t0 and t0+1 must select dupNewer
        for (list in listOf(listOf(dupOlder, dupNewer), listOf(dupNewer, dupOlder))) {
            val atT0 = VitaBridgeBodyCalibration.resolveAnchorForTimestamp(t0, list)!!
            assertEquals(1.04, atT0.k, 0.0001)
            assertEquals(82f, atT0.matchedWaistCm, 0.001f)
            val afterT0 = VitaBridgeBodyCalibration.resolveAnchorForTimestamp(t0 + 1L, list)!!
            assertEquals(1.04, afterT0.k, 0.0001)
            assertEquals(82f, afterT0.matchedWaistCm, 0.001f)
        }

        val stored = VitaBridgeBodyCalibration.StoredCalibration(
            enabled = true,
            records = listOf(
                VitaBridgeBodyCalibration.CircumferenceRecord("r2", 30L * dayMs, "2026-03-30", 78f, updatedAtMs = 300L),
                VitaBridgeBodyCalibration.CircumferenceRecord("r1_old", t0, "2026-03-10", 88f, updatedAtMs = 100L),
                VitaBridgeBodyCalibration.CircumferenceRecord("r1_new", t0, "2026-03-10", 84f, updatedAtMs = 200L),
            ),
        )
        assertNull(VitaBridgeBodyCalibration.resolveCalibrationWaistForTimestamp(stored, t0 - 1L))
        assertEquals(84f, VitaBridgeBodyCalibration.resolveCalibrationWaistForTimestamp(stored, t0)!!, 0.001f)
        assertEquals(84f, VitaBridgeBodyCalibration.resolveCalibrationWaistForTimestamp(stored, 20L * dayMs)!!, 0.001f)
        assertEquals(78f, VitaBridgeBodyCalibration.resolveCalibrationWaistForTimestamp(stored, 30L * dayMs)!!, 0.001f)
    }

    @Test
    fun stabilizerRoutesPreT0ThroughOutlierStabilizerAndIsolatesSegmentsRetroactively() {
        val user = VitaBridgeBodyCalibration.UserMetrics(ActivityUser.GENDER_MALE, heightCm = 178, ageYears = 29)
        val dayMs = 24L * 60L * 60L * 1000L
        val t0 = 10L * dayMs
        val t1 = 30L * dayMs
        val t2 = 50L * dayMs

        val recEarly = VitaBridgeBodyCalibration.CircumferenceRecord(
            id = "early",
            recordedAtMs = t0,
            localDate = "2026-03-10",
            waistCm = 90f,
            neckCm = 38f,
            resolvedK = 0.94f,
            profileSignature = user.profileSignature,
        )
        val recMid = VitaBridgeBodyCalibration.CircumferenceRecord(
            id = "mid",
            recordedAtMs = t1,
            localDate = "2026-03-30",
            waistCm = 78f,
            neckCm = 38f,
            resolvedK = 1.10f,
            profileSignature = user.profileSignature,
        )
        val recLate = VitaBridgeBodyCalibration.CircumferenceRecord(
            id = "late",
            recordedAtMs = t2,
            localDate = "2026-04-19",
            waistCm = 74f,
            neckCm = 38f,
            resolvedK = 1.16f,
            profileSignature = user.profileSignature,
        )

        val baseComp = BodyComposition(20.0f, 56.0f, 54.0f, 3.2f, 1650)
        val spikeComp = BodyComposition(25.5f, 52.0f, 50.0f, 3.0f, 1580)
        val inputs = listOf(
            // Pre-t0 baseline + dry-foot spike (must be stabilized by 14d outlier stabilizer, NOT calibrated!)
            VitaBridgeBodyFatStabilizer.Input(2L * dayMs, 75.0f, 500, baseComp),
            VitaBridgeBodyFatStabilizer.Input(3L * dayMs, 75.0f, 502, baseComp),
            VitaBridgeBodyFatStabilizer.Input(4L * dayMs, 75.0f, 700, spikeComp),
            // [t0, t1) -> recEarly (waist 90, k 0.94)
            VitaBridgeBodyFatStabilizer.Input(t0, 75.0f, 500, baseComp),
            VitaBridgeBodyFatStabilizer.Input(20L * dayMs, 75.0f, 500, baseComp),
            // [t1, t2) -> recMid (waist 78, k 1.10)
            VitaBridgeBodyFatStabilizer.Input(t1, 75.0f, 500, baseComp),
            VitaBridgeBodyFatStabilizer.Input(40L * dayMs, 75.0f, 500, baseComp),
            // [t2, ...) -> recLate (waist 74, k 1.16)
            VitaBridgeBodyFatStabilizer.Input(55L * dayMs, 75.0f, 500, baseComp),
        )

        val runtimeTwo = VitaBridgeBodyCalibration.RuntimeCalibration(
            stored = VitaBridgeBodyCalibration.StoredCalibration(enabled = true, records = listOf(recEarly, recMid)),
            user = user,
        )
        val runtimeThree = VitaBridgeBodyCalibration.RuntimeCalibration(
            stored = VitaBridgeBodyCalibration.StoredCalibration(enabled = true, records = listOf(recEarly, recMid, recLate)),
            user = user,
        )

        val outTwo = VitaBridgeBodyFatStabilizer.stabilize(inputs, runtimeTwo)
        val outThree = VitaBridgeBodyFatStabilizer.stabilize(inputs, runtimeThree)

        // Pre-t0 spike was stabilized by the 14d outlier stabilizer and has null calibratedWaistCm
        assertEquals(20.0f, outThree[0].effectiveComposition!!.bodyFatPercent, 0.01f)
        assertTrue("Pre-t0 spike must be stabilized by 14d outlier stabilizer", outThree[2].wasStabilized)
        assertTrue(outThree[2].effectiveComposition!!.bodyFatPercent < 20.6f)
        assertNull(outThree[0].calibratedWaistCm)
        assertNull(outThree[2].calibratedWaistCm)

        // [t0, t1) uses recEarly cleanly; [t1, t2) uses recMid cleanly
        assertEquals(90f, outThree[3].calibratedWaistCm!!, 0.01f)
        assertEquals(90f, outThree[4].calibratedWaistCm!!, 0.01f)
        assertEquals(outThree[3].effectiveComposition!!.bodyFatPercent, outThree[4].effectiveComposition!!.bodyFatPercent, 0.01f)
        assertEquals(78f, outThree[5].calibratedWaistCm!!, 0.01f)
        assertEquals(78f, outThree[6].calibratedWaistCm!!, 0.01f)
        assertEquals(74f, outThree[7].calibratedWaistCm!!, 0.01f)

        // Retroactive isolation: adding recLate (t2) MUST NOT alter any reading prior to t2!
        for (i in 0..6) {
            assertEquals(
                "Sample $i prior to t2 must stay identical when adding t2",
                outTwo[i].effectiveComposition!!.bodyFatPercent,
                outThree[i].effectiveComposition!!.bodyFatPercent,
                0.0001f,
            )
            assertEquals(outTwo[i].calibratedWaistCm, outThree[i].calibratedWaistCm)
        }
    }

    @Test
    fun narrowFourteenDaySliceDoesNotPersistCorruptedFallbackK() {
        val user = VitaBridgeBodyCalibration.UserMetrics(ActivityUser.GENDER_MALE, heightCm = 178, ageYears = 29)
        val dayMs = 24L * 60L * 60L * 1000L
        val t0 = 10L * dayMs // Anchor at Day 10, unresolved k (e.g. stale profileSignature)
        val rec = VitaBridgeBodyCalibration.CircumferenceRecord(
            id = "r0",
            recordedAtMs = t0,
            localDate = "2026-03-10",
            waistCm = 82f,
            neckCm = 38f,
            resolvedK = null,
            profileSignature = null,
        )
        var persistedCount = 0
        val baseComp = BodyComposition(20.0f, 56.0f, 54.0f, 3.2f, 1650)

        // Narrow 14-day slice 30..44 days later (outside [t0 - 14d, t0 + 14d], inside ±90d fallback)
        val narrowSlice = listOf(
            VitaBridgeBodyFatStabilizer.Input(40L * dayMs, 78.0f, 620, baseComp),
            VitaBridgeBodyFatStabilizer.Input(44L * dayMs, 78.5f, 625, baseComp),
        )
        val runtimeNoLoader = VitaBridgeBodyCalibration.RuntimeCalibration(
            stored = VitaBridgeBodyCalibration.StoredCalibration(enabled = true, records = listOf(rec)),
            user = user,
            onAnchorResolved = { persistedCount++ },
            onRecordAnchorResolved = { _, _, _ -> persistedCount++ },
            loadWeighInsAround = null,
        )
        VitaBridgeBodyFatStabilizer.stabilize(narrowSlice, runtimeNoLoader)
        assertEquals("Narrow slice hitting ±90d fallback must NEVER persist resolvedK", 0, persistedCount)

        // When loadWeighInsAround supplies the full anchor neighborhood around t0, it resolves & persists cleanly
        val aroundT0 = listOf(
            VitaBridgeBodyCalibration.TimestampedWeighIn(t0 - 1L * dayMs, 74.0f, 480),
            VitaBridgeBodyCalibration.TimestampedWeighIn(t0, 74.2f, 482),
        )
        var resolvedK: Double? = null
        var resolvedSig: String? = null
        val runtimeWithLoader = VitaBridgeBodyCalibration.RuntimeCalibration(
            stored = VitaBridgeBodyCalibration.StoredCalibration(enabled = true, records = listOf(rec)),
            user = user,
            onRecordAnchorResolved = { _, k, sig ->
                resolvedK = k
                resolvedSig = sig
                persistedCount++
            },
            loadWeighInsAround = { aroundT0 },
        )
        VitaBridgeBodyFatStabilizer.stabilize(narrowSlice, runtimeWithLoader)
        assertEquals(1, persistedCount)
        assertNotNull(resolvedK)
        assertEquals(user.profileSignature, resolvedSig)
        assertTrue(user.profileSignature.endsWith("|29"))
    }

    @Test
    fun enabledWithZeroRecordsOrDisabledFallsBackToOutlierStabilizerAndNullWaistAttribution() {
        val user = VitaBridgeBodyCalibration.UserMetrics(ActivityUser.GENDER_MALE, heightCm = 178, ageYears = 29)
        val vendorComp = BodyComposition(22.4f, 55.0f, 53.0f, 3.1f, 1620)
        val sample = VitaBridgeBodyFatStabilizer.Input(1_000_000L, 74.0f, 500, vendorComp)

        val emptyStored = VitaBridgeBodyCalibration.StoredCalibration(enabled = true, records = emptyList())
        val outEmpty = VitaBridgeBodyFatStabilizer.stabilize(
            listOf(sample),
            VitaBridgeBodyCalibration.RuntimeCalibration(emptyStored, user),
        )
        assertEquals(22.4f, outEmpty.single().effectiveComposition!!.bodyFatPercent, 0.001f)
        assertNull(VitaBridgeBodyCalibration.resolveCalibrationWaistForTimestamp(emptyStored, 1_000_000L))

        val disabledStored = VitaBridgeBodyCalibration.StoredCalibration(
            enabled = false,
            records = listOf(
                VitaBridgeBodyCalibration.CircumferenceRecord("r1", 500_000L, "2026-03-01", 80f, resolvedK = 1.05f),
            ),
        )
        val outDisabled = VitaBridgeBodyFatStabilizer.stabilize(
            listOf(sample),
            VitaBridgeBodyCalibration.RuntimeCalibration(disabledStored, user),
        )
        assertEquals(22.4f, outDisabled.single().effectiveComposition!!.bodyFatPercent, 0.001f)
        assertNull(VitaBridgeBodyCalibration.resolveCalibrationWaistForTimestamp(disabledStored, 1_000_000L))
    }

    @Test
    fun recordsJsonRoundTripPreservesFieldsAndSortsChronologically() {
        val rLate = VitaBridgeBodyCalibration.CircumferenceRecord(
            id = "b",
            recordedAtMs = 2000L,
            localDate = "2026-04-01",
            waistCm = 79.5f,
            neckCm = 38.0f,
            hipCm = null,
            resolvedK = 1.06f,
            profileSignature = "1|178",
            updatedAtMs = 2500L,
        )
        val rEarly = VitaBridgeBodyCalibration.CircumferenceRecord(
            id = "a",
            recordedAtMs = 1000L,
            localDate = "2026-03-01",
            waistCm = 84.0f,
            neckCm = null,
            hipCm = 95.5f,
            resolvedK = null,
            profileSignature = null,
            updatedAtMs = 1500L,
        )
        val json = VitaBridgeBodyCalibration.serializeRecordsJson(listOf(rLate, rEarly))
        val parsed = VitaBridgeBodyCalibration.parseRecordsJson(json)
        assertEquals(2, parsed.size)
        assertEquals("a", parsed[0].id)
        assertEquals(84.0f, parsed[0].waistCm, 0.01f)
        assertNull(parsed[0].neckCm)
        assertEquals(95.5f, parsed[0].hipCm!!, 0.01f)
        assertEquals("b", parsed[1].id)
        assertEquals(1.06f, parsed[1].resolvedK!!, 0.001f)
        assertEquals("1|178", parsed[1].profileSignature)
    }
}
