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
import nodomain.freeyourgadget.gadgetbridge.util.BodyCompositionCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VitaBridgeScaleFormulaResolverTest {

    @Test
    fun formulaFamilyDispatchesEachImpedanceScaleBrand() {
        assertEquals(
            VitaBridgeScaleFormulaResolver.FormulaFamily.XIAOMI_MISCALE,
            VitaBridgeScaleFormulaResolver.formulaFamilyFor(DeviceType.MICOMPOSITIONSCALE)
        )
        assertEquals(
            VitaBridgeScaleFormulaResolver.FormulaFamily.ONEBYONE_HOLTEK,
            VitaBridgeScaleFormulaResolver.formulaFamilyFor(DeviceType.ONEBYONE_SCALE)
        )
        assertEquals(
            VitaBridgeScaleFormulaResolver.FormulaFamily.QN_TRISA,
            VitaBridgeScaleFormulaResolver.formulaFamilyFor(DeviceType.QN_SCALE)
        )
        assertEquals(
            VitaBridgeScaleFormulaResolver.FormulaFamily.STANDARD_SUN_2003,
            VitaBridgeScaleFormulaResolver.formulaFamilyFor(DeviceType.GENERIC_WEIGHT_SCALE)
        )
        assertEquals(
            VitaBridgeScaleFormulaResolver.FormulaFamily.STANDARD_SUN_2003,
            VitaBridgeScaleFormulaResolver.formulaFamilyFor(null)
        )
    }

    @Test
    fun xiaomiMiScale_matchesOpenScaleRegressionFixtures() {
        val male30 = VitaBridgeScaleFormulaResolver.compute(
            DeviceType.MICOMPOSITIONSCALE,
            ActivityUser.GENDER_MALE,
            30,
            180,
            80f,
            500f
        )
        assertNotNull(male30)
        assertEquals(23.315f, male30!!.bodyFatPercent, 0.05f)
        assertEquals(52.606f, male30.bodyWaterPercent, 0.05f)
        assertEquals(3.125f, male30.boneMassKg, 0.05f)

        val female28 = VitaBridgeScaleFormulaResolver.compute(
            DeviceType.MICOMPOSITIONSCALE,
            ActivityUser.GENDER_FEMALE,
            28,
            165,
            60f,
            520f
        )
        assertNotNull(female28)
        assertEquals(30.362f, female28!!.bodyFatPercent, 0.05f)
        assertEquals(49.722f, female28.bodyWaterPercent, 0.05f)
        assertEquals(2.487f, female28.boneMassKg, 0.05f)
    }

    @Test
    fun xiaomiMiScale_dramaticallyReducesImpedanceSwingComparedToSun2003() {
        val impLow = 468f
        val impHigh = 526f
        val sunLow = BodyCompositionCalculator.compute(ActivityUser.GENDER_MALE, 28, 169, 65.8f, impLow)!!
        val sunHigh = BodyCompositionCalculator.compute(ActivityUser.GENDER_MALE, 28, 169, 65.8f, impHigh)!!
        val miLow = VitaBridgeScaleFormulaResolver.compute(
            DeviceType.MICOMPOSITIONSCALE, ActivityUser.GENDER_MALE, 28, 169, 65.8f, impLow
        )!!
        val miHigh = VitaBridgeScaleFormulaResolver.compute(
            DeviceType.MICOMPOSITIONSCALE, ActivityUser.GENDER_MALE, 28, 169, 65.8f, impHigh
        )!!

        val sunDelta = sunHigh.bodyFatPercent - sunLow.bodyFatPercent
        val miDelta = miHigh.bodyFatPercent - miLow.bodyFatPercent
        assertTrue("Sun 2003 should swing heavily (>4%), was $sunDelta", sunDelta > 4.0f)
        assertTrue("Xiaomi MiScale should stay under 1%, was $miDelta", miDelta in 0.2f..1.0f)
    }

    @Test
    fun oneByoneScale_computesStablePlausibleComposition() {
        val c1 = VitaBridgeScaleFormulaResolver.compute(
            DeviceType.ONEBYONE_SCALE, ActivityUser.GENDER_MALE, 30, 175, 72f, 490f
        )
        val c2 = VitaBridgeScaleFormulaResolver.compute(
            DeviceType.ONEBYONE_SCALE, ActivityUser.GENDER_MALE, 30, 175, 72f, 540f
        )
        assertNotNull(c1)
        assertNotNull(c2)
        assertTrue(c1!!.bodyFatPercent in 10f..30f)
        assertTrue("50 ohm jump should shift <1%, was ${c2!!.bodyFatPercent - c1.bodyFatPercent}",
            (c2.bodyFatPercent - c1.bodyFatPercent) in 0.2f..1.0f)
    }

    @Test
    fun qnScale_computesTrisaNormalizedComposition() {
        val male = VitaBridgeScaleFormulaResolver.compute(
            DeviceType.QN_SCALE, ActivityUser.GENDER_MALE, 30, 180, 80f, 500f
        )
        assertNotNull(male)
        // trisaImp = 0.3 * (500 - 400) = 30.0
        // bmi = 24.6914 -> fat = 24.6914 * (1.479 + 0.00044 * 30) + 3.0 - 21.764 = 18.08%
        assertEquals(18.08f, male!!.bodyFatPercent, 0.15f)
        assertTrue(male.bodyWaterPercent in 45f..70f)
        assertTrue(male.muscleMassKg in 20f..65f)
        assertTrue(male.boneMassKg in 1.5f..6.0f)
    }

    @Test
    fun unknownDeviceType_fallsBackExactlyToSun2003() {
        val sun = BodyCompositionCalculator.compute(ActivityUser.GENDER_MALE, 30, 180, 80f, 500f)
        val resolved = VitaBridgeScaleFormulaResolver.compute(
            null, ActivityUser.GENDER_MALE, 30, 180, 80f, 500f
        )
        assertNotNull(sun)
        assertNotNull(resolved)
        assertEquals(sun!!.bodyFatPercent, resolved!!.bodyFatPercent, 1e-4f)
        assertEquals(sun.bodyWaterPercent, resolved.bodyWaterPercent, 1e-4f)
        assertEquals(sun.muscleMassKg, resolved.muscleMassKg, 1e-4f)
        assertEquals(sun.boneMassKg, resolved.boneMassKg, 1e-4f)
        assertEquals(sun.basalMetabolicRate, resolved.basalMetabolicRate)
    }

    @Test
    fun otherGender_blendsMaleAndFemale() {
        val m = VitaBridgeScaleFormulaResolver.compute(
            DeviceType.MICOMPOSITIONSCALE, ActivityUser.GENDER_MALE, 30, 172, 68f, 500f
        )!!
        val f = VitaBridgeScaleFormulaResolver.compute(
            DeviceType.MICOMPOSITIONSCALE, ActivityUser.GENDER_FEMALE, 30, 172, 68f, 500f
        )!!
        val o = VitaBridgeScaleFormulaResolver.compute(
            DeviceType.MICOMPOSITIONSCALE, ActivityUser.GENDER_OTHER, 30, 172, 68f, 500f
        )!!
        assertEquals((m.bodyFatPercent + f.bodyFatPercent) / 2f, o.bodyFatPercent, 0.05f)
    }

    @Test
    fun rejectsImplausibleInputs() {
        assertNull(VitaBridgeScaleFormulaResolver.compute(DeviceType.MICOMPOSITIONSCALE, ActivityUser.GENDER_MALE, 30, 175, 70f, 10f))
        assertNull(VitaBridgeScaleFormulaResolver.compute(DeviceType.MICOMPOSITIONSCALE, ActivityUser.GENDER_MALE, 30, 175, 70f, 2000f))
        assertNull(VitaBridgeScaleFormulaResolver.compute(DeviceType.QN_SCALE, ActivityUser.GENDER_MALE, 0, 175, 70f, 500f))
    }

    @Test
    fun recomputeForClampedBodyFat_keepsDerivedMetricsConsistent() {
        val raw = VitaBridgeScaleFormulaResolver.compute(
            DeviceType.MICOMPOSITIONSCALE, ActivityUser.GENDER_MALE, 28, 169, 65.8f, 520f
        )!!
        val clamped = VitaBridgeScaleFormulaResolver.recomputeForClampedBodyFat(raw, 65.8f, 18.8f)
        assertEquals(18.8f, clamped.bodyFatPercent, 1e-4f)
        val expectedFfm = 65.8 * (1.0 - 18.8 / 100.0)
        assertEquals(Math.round(21.6 * expectedFfm + 370.0).toInt(), clamped.basalMetabolicRate)
        assertTrue(clamped.muscleMassKg + clamped.boneMassKg <= expectedFfm + 0.1)
    }
}
