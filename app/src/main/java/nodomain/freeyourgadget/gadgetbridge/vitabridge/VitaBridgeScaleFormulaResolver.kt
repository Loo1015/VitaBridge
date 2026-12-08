/*  Copyright (C) 2026 VitaBridge contributors
    Portions ported from openScale (GPL-3.0-or-later, combined with AGPL-3.0 per Section 13):
    Copyright (C) 2014-2026 olie.xdev <olie.xdeveloper@googlemail.com> and openScale contributors
    Copyright (C) 2026 Dany Mestas (S400BodyComposition)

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

import nodomain.freeyourgadget.gadgetbridge.entities.AbstractTimeSample
import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession
import nodomain.freeyourgadget.gadgetbridge.entities.MiScaleWeightSample
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.model.WeightSample
import nodomain.freeyourgadget.gadgetbridge.util.BodyCompositionCalculator
import nodomain.freeyourgadget.gadgetbridge.util.BodyCompositionCalculator.BodyComposition
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Brand-aware BIA body composition formula dispatcher.
 *
 * Consumer foot-to-foot BIA scales transmit raw impedance values calibrated against their own
 * vendor regression curves. Feeding those raw impedances into Sun et al. (2003) whole-body
 * tetrapolar equations amplifies small 20-50 ohm foot-hydration swings into 2-5% body-fat jumps.
 *
 * This resolver automatically dispatches each supported impedance-only scale family to its
 * matching open-source regression curve (mirroring openScale GPLv3 libraries), and falls back
 * to upstream [BodyCompositionCalculator] (Sun et al. 2003) for unknown/other scales:
 * - [DeviceType.MICOMPOSITIONSCALE] -> Xiaomi MiScaleLib (Zepp Life / prototux reverse-engineered)
 * - [DeviceType.ONEBYONE_SCALE] -> 1byone / Holtek OneByoneLib
 * - [DeviceType.QN_SCALE] -> QN-Scale / TrisaBodyAnalyzeLib
 * - Others -> [BodyCompositionCalculator.compute] (Sun et al. 2003)
 */
object VitaBridgeScaleFormulaResolver {

    private const val MIN_IMPEDANCE_OHM = 50f
    private const val MAX_IMPEDANCE_OHM = 1200f

    enum class FormulaFamily {
        XIAOMI_MISCALE,
        XIAOMI_S400,
        ONEBYONE_HOLTEK,
        QN_TRISA,
        OKOK_V2,
        YUNMAI,
        STANDARD_SUN_2003
    }

    @JvmStatic
    fun formulaFamilyFor(deviceType: DeviceType?): FormulaFamily = when (deviceType) {
        DeviceType.MICOMPOSITIONSCALE -> FormulaFamily.XIAOMI_MISCALE
        DeviceType.XIAOMI_SCALE_S400 -> FormulaFamily.XIAOMI_S400
        DeviceType.ONEBYONE_SCALE -> FormulaFamily.ONEBYONE_HOLTEK
        DeviceType.QN_SCALE -> FormulaFamily.QN_TRISA
        DeviceType.OKOK_SCALE -> FormulaFamily.OKOK_V2
        DeviceType.YUNMAI_SCALE -> FormulaFamily.YUNMAI
        else -> FormulaFamily.STANDARD_SUN_2003
    }

    @JvmStatic
    fun resolveDeviceType(session: DaoSession?, sample: WeightSample?): DeviceType? {
        if (sample == null) return null
        if (sample is AbstractTimeSample && session != null) {
            val device = runCatching { session.deviceDao.load(sample.deviceId) }.getOrNull()
            if (device != null && !device.typeName.isNullOrEmpty()) {
                val parsed = DeviceType.fromName(device.typeName)
                if (parsed != DeviceType.UNKNOWN) {
                    return parsed
                }
            }
        }
        if (sample is MiScaleWeightSample) {
            return DeviceType.MICOMPOSITIONSCALE
        }
        return null
    }

    @JvmStatic
    fun compute(
        deviceType: DeviceType?,
        gender: Int,
        ageYears: Int,
        heightCm: Int,
        weightKg: Float,
        impedanceOhm: Float
    ): BodyComposition? {
        if (heightCm <= 0 || ageYears <= 0 || weightKg <= 0f) {
            return null
        }
        return when (formulaFamilyFor(deviceType)) {
            FormulaFamily.XIAOMI_MISCALE -> computeXiaomiMiScale(gender, ageYears, heightCm, weightKg, impedanceOhm)
            FormulaFamily.XIAOMI_S400 -> computeXiaomiS400(gender, ageYears, heightCm, weightKg, impedanceOhm)
            FormulaFamily.ONEBYONE_HOLTEK -> computeOneByone(gender, ageYears, heightCm, weightKg, impedanceOhm)
            FormulaFamily.QN_TRISA -> computeQnTrisa(gender, ageYears, heightCm, weightKg, impedanceOhm)
            FormulaFamily.OKOK_V2 -> computeOkOkV2(gender, ageYears, heightCm, weightKg, impedanceOhm)
            FormulaFamily.YUNMAI -> computeYunmai(gender, ageYears, heightCm, weightKg, impedanceOhm)
            FormulaFamily.STANDARD_SUN_2003 ->
                BodyCompositionCalculator.compute(gender, ageYears, heightCm, weightKg, impedanceOhm)
        }
    }

    /**
     * Rebuilds a mathematically self-consistent [BodyComposition] when [bodyFatPercent] has been
     * adjusted by the outlier stabilizer, keeping water, muscle, bone, and BMR aligned with the
     * effective fat-free mass.
     */
    @JvmStatic
    fun recomputeForClampedBodyFat(
        raw: BodyComposition,
        weightKg: Float,
        newBodyFatPercent: Float
    ): BodyComposition {
        if (weightKg <= 0f || !newBodyFatPercent.isFinite() || newBodyFatPercent <= 0f || newBodyFatPercent >= 100f) {
            return raw
        }
        val rawFfm = (weightKg * (1.0 - raw.bodyFatPercent / 100.0)).coerceAtLeast(1.0)
        val newFfm = (weightKg * (1.0 - newBodyFatPercent / 100.0)).coerceAtLeast(1.0)
        val ffmRatio = newFfm / rawFfm

        val newWaterPct = (raw.bodyWaterPercent * ffmRatio).coerceIn(20.0, 80.0).toFloat()
        val newBoneKg = raw.boneMassKg.coerceIn(0.5f, (newFfm * 0.2).toFloat().coerceAtLeast(0.5f))
        val maxMuscleKg = (newFfm - newBoneKg).coerceAtLeast(1.0).toFloat()
        val newMuscleKg = (raw.muscleMassKg * ffmRatio).toFloat().coerceIn(1.0f, maxMuscleKg)
        val newBmr = (21.6 * newFfm + 370.0).roundToInt().coerceAtLeast(500)

        return BodyComposition(
            newBodyFatPercent,
            newWaterPct,
            newMuscleKg,
            newBoneKg,
            newBmr
        )
    }

    // -------------------------------------------------------------------------
    // 1. Xiaomi Mi Body Composition Scale (openScale MiScaleLib / Zepp Life)
    // -------------------------------------------------------------------------

    private fun computeXiaomiMiScale(
        gender: Int,
        ageYears: Int,
        heightCm: Int,
        weightKg: Float,
        impedanceOhm: Float
    ): BodyComposition? {
        if (impedanceOhm < MIN_IMPEDANCE_OHM || impedanceOhm > MAX_IMPEDANCE_OHM) {
            return null
        }
        return when (gender) {
            ActivityUser.GENDER_MALE -> computeXiaomiSingleSex(true, ageYears, heightCm, weightKg, impedanceOhm)
            ActivityUser.GENDER_FEMALE -> computeXiaomiSingleSex(false, ageYears, heightCm, weightKg, impedanceOhm)
            else -> blendCompositions(
                computeXiaomiSingleSex(true, ageYears, heightCm, weightKg, impedanceOhm),
                computeXiaomiSingleSex(false, ageYears, heightCm, weightKg, impedanceOhm)
            )
        }
    }

    private fun computeXiaomiSingleSex(
        isMale: Boolean,
        ageYears: Int,
        heightCm: Int,
        weightKg: Float,
        impedanceOhm: Float
    ): BodyComposition? {
        val h = heightCm.toDouble()
        val w = weightKg.toDouble()
        val r = impedanceOhm.toDouble()
        val age = ageYears.toDouble()

        val lbmCoeff = (h * 9.058 / 100.0) * (h / 100.0) + w * 0.32 + 12.226 - r * 0.0068 - age * 0.0542
        val lbmSub = when {
            isMale -> 0.8
            ageYears <= 49 -> 9.25
            else -> 7.25
        }

        var coeff = 1.0
        if (isMale && w < 61.0) {
            coeff = 0.98
        } else if (!isMale && w > 60.0) {
            coeff = 0.96
            if (h > 160.0) coeff *= 1.03
        } else if (!isMale && w < 50.0) {
            coeff = 1.02
            if (h > 160.0) coeff *= 1.03
        }

        var bodyFat = (1.0 - (((lbmCoeff - lbmSub) * coeff) / w)) * 100.0
        if (bodyFat > 63.0) {
            bodyFat = 75.0
        }
        if (!bodyFat.isFinite() || bodyFat <= 0.0 || bodyFat >= 100.0) {
            return null
        }

        val rawWater = (100.0 - bodyFat) * 0.7
        val bodyWater = rawWater * if (rawWater < 50.0) 1.02 else 0.98

        val boneBase = if (isMale) 0.18016894 else 0.245691014
        var boneMass = (boneBase - lbmCoeff * 0.05158) * -1.0
        boneMass = if (boneMass > 2.2) boneMass + 0.1 else boneMass - 0.1
        if ((!isMale && boneMass > 5.1) || (isMale && boneMass > 5.2)) {
            boneMass = 8.0
        }
        boneMass = boneMass.coerceIn(0.5, 8.0)

        val ffmKg = w * (1.0 - bodyFat / 100.0)
        // Total muscle mass (kg) = FFM - bone mass, matching Zepp Life / BodyMiScaleLib and
        // staying free of 1/R sensitivity spikes.
        val muscleMassKg = (ffmKg - boneMass).coerceIn(1.0, (w - 0.1).coerceAtLeast(1.0))
        val bmr = (21.6 * ffmKg + 370.0).roundToInt()

        if (bodyWater <= 0.0 || bodyWater >= 100.0 || muscleMassKg <= 0.0 || muscleMassKg >= w) {
            return null
        }
        return BodyComposition(
            bodyFat.toFloat(),
            bodyWater.toFloat(),
            muscleMassKg.toFloat(),
            boneMass.toFloat(),
            bmr
        )
    }

    // -------------------------------------------------------------------------
    // 2. 1byone / LeFu Scale (openScale OneByoneLib, standard adult profile)
    // -------------------------------------------------------------------------

    private fun computeOneByone(
        gender: Int,
        ageYears: Int,
        heightCm: Int,
        weightKg: Float,
        impedanceOhm: Float
    ): BodyComposition? {
        if (impedanceOhm < MIN_IMPEDANCE_OHM || impedanceOhm > MAX_IMPEDANCE_OHM) {
            return null
        }
        return when (gender) {
            ActivityUser.GENDER_MALE -> computeOneByoneSingleSex(true, ageYears, heightCm, weightKg, impedanceOhm)
            ActivityUser.GENDER_FEMALE -> computeOneByoneSingleSex(false, ageYears, heightCm, weightKg, impedanceOhm)
            else -> blendCompositions(
                computeOneByoneSingleSex(true, ageYears, heightCm, weightKg, impedanceOhm),
                computeOneByoneSingleSex(false, ageYears, heightCm, weightKg, impedanceOhm)
            )
        }
    }

    private fun computeOneByoneSingleSex(
        isMale: Boolean,
        ageYears: Int,
        heightCm: Int,
        weightKg: Float,
        impedanceOhm: Float
    ): BodyComposition? {
        val h = heightCm.toDouble()
        val w = weightKg.toDouble()
        val r = impedanceOhm.toDouble()
        val age = ageYears.toDouble()

        val impTerm = when {
            r >= 1200.0 -> 8.16
            r >= 200.0 -> 0.0068 * r
            else -> 1.36
        }

        val lbmSub = when {
            isMale -> 0.8
            ageYears > 49 -> 7.25
            else -> 9.25
        }

        var bodyVar = (9.058 * h / 100.0) * (h / 100.0) + 12.226 + 0.32 * w - impTerm - lbmSub - age * 0.0542
        if (isMale) {
            if (w < 61.0) bodyVar *= 0.98
        } else {
            if (w < 50.0) bodyVar *= 1.02
            if (w > 60.0) bodyVar *= 0.96
            if (h > 160.0) bodyVar *= 1.03
        }

        val bodyFat = (100.0 * (1.0 - bodyVar / w)).coerceIn(1.0, 45.0)
        val rawWater = (100.0 - bodyFat) * 0.7
        val bodyWater = rawWater * if (rawWater < 50.0) 1.02 else 0.98

        val sexConst = if (isMale) 3.49305 else 4.76325
        var boneMass = (9.058 * (h / 100.0) * (h / 100.0) + 12.226 + 0.32 * w - 0.0068 * r) - sexConst - age * 0.0542
        boneMass = if (boneMass <= 2.2) boneMass - 0.1 else boneMass + 0.1
        boneMass = (boneMass * 0.05158).coerceIn(0.5, 8.0)

        val ffmKg = w * (1.0 - bodyFat / 100.0)
        val muscleMassKg = (ffmKg - boneMass).coerceIn(1.0, (w - 0.1).coerceAtLeast(1.0))
        val bmr = (21.6 * ffmKg + 370.0).roundToInt()

        if (!bodyFat.isFinite() || bodyWater <= 0.0 || bodyWater >= 100.0 || muscleMassKg <= 0.0 || muscleMassKg >= w) {
            return null
        }
        return BodyComposition(
            bodyFat.toFloat(),
            bodyWater.toFloat(),
            muscleMassKg.toFloat(),
            boneMass.toFloat(),
            bmr
        )
    }

    // -------------------------------------------------------------------------
    // 3. QN-Scale / Chipsea CS20 (openScale QNHandler + TrisaBodyAnalyzeLib)
    // -------------------------------------------------------------------------

    private fun computeQnTrisa(
        gender: Int,
        ageYears: Int,
        heightCm: Int,
        weightKg: Float,
        impedanceOhm: Float
    ): BodyComposition? {
        if (impedanceOhm < MIN_IMPEDANCE_OHM || impedanceOhm > MAX_IMPEDANCE_OHM) {
            return null
        }
        return when (gender) {
            ActivityUser.GENDER_MALE -> computeQnTrisaSingleSex(true, ageYears, heightCm, weightKg, impedanceOhm)
            ActivityUser.GENDER_FEMALE -> computeQnTrisaSingleSex(false, ageYears, heightCm, weightKg, impedanceOhm)
            else -> blendCompositions(
                computeQnTrisaSingleSex(true, ageYears, heightCm, weightKg, impedanceOhm),
                computeQnTrisaSingleSex(false, ageYears, heightCm, weightKg, impedanceOhm)
            )
        }
    }

    private fun computeQnTrisaSingleSex(
        isMale: Boolean,
        ageYears: Int,
        heightCm: Int,
        weightKg: Float,
        impedanceOhm: Float
    ): BodyComposition? {
        val h = heightCm.toDouble()
        val w = weightKg.toDouble()
        val age = ageYears.toDouble()
        val bmi = w * 1e4 / (h * h)

        // Matches openScale QNHandler resistance-to-Trisa impedance normalization
        val trisaImp = if (impedanceOhm < 410f) 3.0 else 0.3 * (impedanceOhm.toDouble() - 400.0)

        val bodyFat = if (isMale) {
            bmi * (1.479 + 4.4e-4 * trisaImp) + 0.1 * age - 21.764
        } else {
            bmi * (1.506 + 3.908e-4 * trisaImp) + 0.1 * age - 12.834
        }
        val bodyWater = if (isMale) {
            87.51 + (-1.162 * bmi - 0.00813 * trisaImp + 0.07594 * age)
        } else {
            77.721 + (-1.148 * bmi - 0.00573 * trisaImp + 0.06448 * age)
        }
        val musclePct = if (isMale) {
            74.627 + (-0.811 * bmi - 0.00565 * trisaImp - 0.367 * age)
        } else {
            57.0 + (-0.694 * bmi - 0.00344 * trisaImp - 0.255 * age)
        }
        val bonePct = if (isMale) {
            7.829 + (-0.0855 * bmi - 5.92e-4 * trisaImp - 0.0389 * age)
        } else {
            7.98 + (-0.0973 * bmi - 4.84e-4 * trisaImp - 0.036 * age)
        }

        if (!bodyFat.isFinite() || bodyFat <= 0.0 || bodyFat >= 100.0 ||
            !bodyWater.isFinite() || bodyWater <= 0.0 || bodyWater >= 100.0
        ) {
            return null
        }

        val muscleMassKg = (w * musclePct / 100.0).coerceIn(1.0, (w - 0.1).coerceAtLeast(1.0))
        val boneMassKg = (w * bonePct / 100.0).coerceIn(0.5, 8.0)
        val ffmKg = w * (1.0 - bodyFat / 100.0)
        val bmr = (21.6 * ffmKg + 370.0).roundToInt()

        return BodyComposition(
            bodyFat.toFloat(),
            bodyWater.toFloat(),
            muscleMassKg.toFloat(),
            boneMassKg.toFloat(),
            bmr
        )
    }

    /**
     * Xiaomi Body Composition Scale S400 / S400 Pro (MJTZC01YM / MJTZC03YM) body composition model.
     *
     * Ported from openScale's GPLv3 S400BodyComposition (copyright 2026 Dany Mestas):
     * applies the foot-to-foot correction factor (1.10) to the 250 kHz impedance, estimates total
     * body water (Kushner/Deurenberg), fat-free mass (TBW / 0.732), Janssen skeletal muscle,
     * Mi-legacy bone mass, and Katch-McArdle BMR. Falls back to [computeXiaomiMiScale] if inputs
     * fall outside the validated S400 adult envelope.
     */
    private fun computeXiaomiS400(
        gender: Int,
        ageYears: Int,
        heightCm: Int,
        weightKg: Float,
        impedanceOhm: Float,
    ): BodyComposition? {
        if (impedanceOhm < MIN_IMPEDANCE_OHM || impedanceOhm > MAX_IMPEDANCE_OHM) {
            return null
        }
        return when (gender) {
            ActivityUser.GENDER_MALE -> computeXiaomiS400SingleSex(true, ageYears, heightCm, weightKg, impedanceOhm)
            ActivityUser.GENDER_FEMALE -> computeXiaomiS400SingleSex(false, ageYears, heightCm, weightKg, impedanceOhm)
            else -> blendCompositions(
                computeXiaomiS400SingleSex(true, ageYears, heightCm, weightKg, impedanceOhm),
                computeXiaomiS400SingleSex(false, ageYears, heightCm, weightKg, impedanceOhm),
            )
        } ?: computeXiaomiMiScale(gender, ageYears, heightCm, weightKg, impedanceOhm)
    }

    private fun computeXiaomiS400SingleSex(
        isMale: Boolean,
        ageYears: Int,
        heightCm: Int,
        weightKg: Float,
        impedanceOhm: Float,
    ): BodyComposition? {
        val h = heightCm.toDouble()
        val w = weightKg.toDouble()
        val bmi = w * 1e4 / (h * h)
        if (ageYears !in 18..120 || h !in 100.0..230.0 || w !in 20.0..250.0 ||
            impedanceOhm !in 200f..1500f || bmi !in 12.0..60.0
        ) {
            return null
        }
        val correctedHigh = impedanceOhm.toDouble() * 1.10
        val tbwKg = if (isMale) {
            1.20 + 0.45 * (h * h / correctedHigh) + 0.18 * w
        } else {
            3.75 + 0.45 * (h * h / correctedHigh) + 0.11 * w
        }
        if (tbwKg !in (0.30 * w)..(0.75 * w)) return null
        val ffmKg = tbwKg / 0.732
        if ((ffmKg / w) !in 0.30..0.97) return null
        val bodyFatPct = ((w - ffmKg) / w) * 100.0
        val minBf = if (isMale) 3.0 else 8.0
        val maxBf = if (isMale) 60.0 else 70.0
        if (!bodyFatPct.isFinite() || bodyFatPct !in minBf..maxBf) return null

        val waterPct = ((tbwKg / w) * 100.0).coerceIn(20.0, 80.0)
        val maleFlag = if (isMale) 1.0 else 0.0
        val muscleMassKg = (0.401 * (h * h / correctedHigh) + 3.825 * maleFlag - 0.071 * ageYears + 5.102)
            .coerceIn(8.0, (w - 0.1).coerceAtLeast(8.0))
        val lbmCoeff = (h * 9.058 / 100.0) * (h / 100.0) + 0.32 * w + 12.226 -
            0.0068 * impedanceOhm.toDouble() - 0.0542 * ageYears
        val boneBase = if (isMale) 0.18016894 else 0.245691014
        val boneRaw = -(boneBase - 0.05158 * lbmCoeff)
        val boneMassKg = (if (boneRaw > 2.2) boneRaw + 0.1 else boneRaw - 0.1).coerceIn(1.0, 6.0)
        val bmr = (370.0 + 21.6 * ffmKg).roundToInt().coerceIn(800, 4000)

        return BodyComposition(
            bodyFatPct.toFloat(),
            waterPct.toFloat(),
            muscleMassKg.toFloat(),
            boneMassKg.toFloat(),
            bmr,
        )
    }

    // -------------------------------------------------------------------------
    // 5. OKOK / Chipsea broadcast scales (openScale OkOkV2Lib)
    // -------------------------------------------------------------------------

    private fun computeOkOkV2(
        gender: Int,
        ageYears: Int,
        heightCm: Int,
        weightKg: Float,
        impedanceOhm: Float,
    ): BodyComposition? {
        if (impedanceOhm < MIN_IMPEDANCE_OHM || impedanceOhm > MAX_IMPEDANCE_OHM) {
            return BodyCompositionCalculator.compute(gender, ageYears, heightCm, weightKg, impedanceOhm)
        }
        return when (gender) {
            ActivityUser.GENDER_MALE -> computeOkOkV2SingleSex(true, ageYears, heightCm, weightKg, impedanceOhm)
            ActivityUser.GENDER_FEMALE -> computeOkOkV2SingleSex(false, ageYears, heightCm, weightKg, impedanceOhm)
            else -> blendCompositions(
                computeOkOkV2SingleSex(true, ageYears, heightCm, weightKg, impedanceOhm),
                computeOkOkV2SingleSex(false, ageYears, heightCm, weightKg, impedanceOhm),
            )
        } ?: BodyCompositionCalculator.compute(gender, ageYears, heightCm, weightKg, impedanceOhm)
    }

    private fun computeOkOkV2SingleSex(
        isMale: Boolean,
        ageYears: Int,
        heightCm: Int,
        weightKg: Float,
        impedanceOhm: Float,
    ): BodyComposition? {
        val h = heightCm.toDouble()
        val w = weightKg.toDouble()
        val imp = impedanceOhm.toDouble()
        val fatMass = if (isMale) {
            (h * -0.3315) + (w * 0.6216) + (ageYears * 0.0183) + (imp * 0.0085) + 22.554
        } else {
            (h * -0.3332) + (w * 0.7509) + (ageYears * 0.0196) + (imp * 0.0072) + 22.7193
        }
        val bodyFatPct = ((fatMass / w) * 100.0).coerceIn(5.0, 45.0)
        if (!bodyFatPct.isFinite()) return null

        val waterKg = if (isMale) {
            (h * 0.0939) + (w * 0.3758) - (ageYears * 0.0032) - (imp * 0.006925) + 0.097
        } else {
            (h * 0.0877) + (w * 0.2973) - (ageYears * 0.0128) - (imp * 0.00603) + 0.5175
        }
        val waterPct = ((waterKg / w) * 100.0).coerceIn(20.0, 85.0)

        val muscleKg = (if (isMale) {
            (h * 0.2867) + (w * 0.3894) - (ageYears * 0.0408) - (imp * 0.01235) - 15.7665
        } else {
            (h * 0.3186) + (w * 0.1934) - (ageYears * 0.0206) - (imp * 0.0132) - 16.4556
        }).coerceIn(10.0, (w - fatMass).coerceAtLeast(10.0))

        val boneKg = (w - fatMass - muscleKg).coerceIn(1.0, 4.5)
        val ffmKg = (w * (1.0 - bodyFatPct / 100.0)).coerceAtLeast(1.0)
        val bmr = (370.0 + 21.6 * ffmKg).roundToInt().coerceIn(800, 4000)

        return BodyComposition(
            bodyFatPct.toFloat(),
            waterPct.toFloat(),
            muscleKg.toFloat(),
            boneKg.toFloat(),
            bmr,
        )
    }

    // -------------------------------------------------------------------------
    // 6. Yunmai SE / Mini / Scale-3 (openScale YunmaiLib)
    // -------------------------------------------------------------------------

    private fun computeYunmai(
        gender: Int,
        ageYears: Int,
        heightCm: Int,
        weightKg: Float,
        impedanceOhm: Float,
    ): BodyComposition? {
        if (impedanceOhm < MIN_IMPEDANCE_OHM || impedanceOhm > MAX_IMPEDANCE_OHM) {
            return BodyCompositionCalculator.compute(gender, ageYears, heightCm, weightKg, impedanceOhm)
        }
        return when (gender) {
            ActivityUser.GENDER_MALE -> computeYunmaiSingleSex(true, ageYears, heightCm, weightKg, impedanceOhm)
            ActivityUser.GENDER_FEMALE -> computeYunmaiSingleSex(false, ageYears, heightCm, weightKg, impedanceOhm)
            else -> blendCompositions(
                computeYunmaiSingleSex(true, ageYears, heightCm, weightKg, impedanceOhm),
                computeYunmaiSingleSex(false, ageYears, heightCm, weightKg, impedanceOhm),
            )
        } ?: BodyCompositionCalculator.compute(gender, ageYears, heightCm, weightKg, impedanceOhm)
    }

    private fun computeYunmaiSingleSex(
        isMale: Boolean,
        ageYears: Int,
        heightCm: Int,
        weightKg: Float,
        impedanceOhm: Float,
    ): BodyComposition? {
        var r = (impedanceOhm.toDouble() - 100.0) / 100.0
        if (r >= 1.0) {
            r = sqrt(r)
        }
        val hMeters = heightCm / 100.0
        if (hMeters <= 0.0) return null
        var fat = (weightKg.toDouble() * 1.5 / hMeters / hMeters) + (ageYears * 0.08)
        if (isMale) fat -= 10.8
        fat = (fat - 7.4) + r
        if (!fat.isFinite() || fat < 5.0 || fat > 75.0) return null

        val waterPct = ((100.0 - fat) * 0.726).coerceIn(20.0, 80.0)
        val musclePct = ((100.0 - fat) * 0.67).coerceIn(20.0, 85.0)
        val muscleKg = (weightKg.toDouble() * musclePct / 100.0).coerceIn(8.0, weightKg.toDouble())
        val hDiff = heightCm - 170.0
        val boneRaw = if (isMale) {
            ((weightKg.toDouble() * (musclePct / 100.0) * 4.0) / 7.0 * 0.22 * 0.6) + (hDiff / 100.0)
        } else {
            ((weightKg.toDouble() * (musclePct / 100.0) * 4.0) / 7.0 * 0.34 * 0.45) + (hDiff / 100.0)
        }
        val boneKg = boneRaw.coerceIn(1.0, 5.5)
        val ffmKg = (weightKg.toDouble() * (1.0 - fat / 100.0)).coerceAtLeast(1.0)
        val bmr = (370.0 + 21.6 * ffmKg).roundToInt().coerceIn(800, 4000)

        return BodyComposition(
            fat.toFloat(),
            waterPct.toFloat(),
            muscleKg.toFloat(),
            boneKg.toFloat(),
            bmr,
        )
    }

    private fun blendCompositions(male: BodyComposition?, female: BodyComposition?): BodyComposition? {
        if (male == null || female == null) return male ?: female
        return BodyComposition(
            (male.bodyFatPercent + female.bodyFatPercent) / 2f,
            (male.bodyWaterPercent + female.bodyWaterPercent) / 2f,
            (male.muscleMassKg + female.muscleMassKg) / 2f,
            (male.boneMassKg + female.boneMassKg) / 2f,
            ((male.basalMetabolicRate + female.basalMetabolicRate) / 2.0).roundToInt()
        )
    }
}
