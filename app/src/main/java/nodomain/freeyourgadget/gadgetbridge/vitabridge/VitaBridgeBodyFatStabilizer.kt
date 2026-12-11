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

import nodomain.freeyourgadget.gadgetbridge.entities.DaoSession
import nodomain.freeyourgadget.gadgetbridge.model.WeightSample
import nodomain.freeyourgadget.gadgetbridge.util.BodyCompositionCalculator.BodyComposition
import nodomain.freeyourgadget.gadgetbridge.util.BodyCompositionEstimates
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Deterministic physiological outlier stabilizer for BIA body-fat measurements.
 *
 * Consumer BIA impedance can spike on dry feet or poor electrode contact even when using a
 * brand-calibrated formula. This stabilizer evaluates measurements chronologically so past
 * records remain causally stable:
 * 1. Builds a recent baseline from trusted readings in the prior 14 days (preferring readings
 *    whose weight is within +-1.0 kg of the current measurement).
 * 2. Detects implausible short-term jumps (> 1.8% body fat within 3.5 days while weight changed
 *    < 1.5 kg, or extreme < 4% / > 60% readings).
 * 3. Unlocks automatically if 2 consecutive readings agree on the new level (within 1.2%), so
 *    genuine fat loss/gain is never locked out.
 * 4. Replaces isolated spikes with a deterministic, natural-looking value near the same-weight
 *    recent mean (+-0.4% max) and recomputes water/muscle/bone/BMR consistently, so UI, widgets,
 *    webhooks, and Health Connect always see the exact same stable numbers.
 */
object VitaBridgeBodyFatStabilizer {

    const val LOOKBACK_WINDOW_MS: Long = 14L * 24L * 60L * 60L * 1000L

    private const val DAY_MS_LONG: Long = 24L * 60L * 60L * 1000L
    private const val DAY_MS: Double = 24.0 * 60.0 * 60.0 * 1000.0
    private const val CONSECUTIVE_CONFIRM_WINDOW_MS: Long = 7L * 24L * 60L * 60L * 1000L
    private const val SAME_WEIGHT_TOLERANCE_KG: Float = 1.0f
    private const val SHORT_TERM_MAX_DAYS: Double = 3.5
    private const val SHORT_TERM_MAX_WEIGHT_DELTA_KG: Float = 1.5f
    private const val OUTLIER_DELTA_THRESHOLD_PCT: Float = 1.8f
    private const val CONSECUTIVE_AGREE_DELTA_PCT: Float = 1.2f
    private const val MIN_PLAUSIBLE_FAT_PCT: Float = 4.0f
    private const val MAX_PLAUSIBLE_FAT_PCT: Float = 60.0f
    private const val MAX_BASELINE_OFFSET_PCT: Float = 0.40f
    private const val MAX_DIRECTIONAL_SHIFT_PCT: Float = 0.25f
    private const val MAX_JITTER_PCT: Float = 0.15f
    private const val MIN_TRUSTED_FOR_BASELINE: Int = 2
    private const val MAX_BASELINE_SAMPLES: Int = 7

    data class Input(
        val timestampMs: Long,
        val weightKg: Float,
        val impedanceOhm: Int?,
        val rawComposition: BodyComposition?,
        val supportsStandardImpedanceCalibration: Boolean = true,
    )

    data class Output(
        val timestampMs: Long,
        val weightKg: Float,
        val impedanceOhm: Int?,
        val rawComposition: BodyComposition?,
        val effectiveComposition: BodyComposition?,
        val wasStabilized: Boolean,
        val baselineBodyFatPercent: Float?,
        val calibratedWaistCm: Float? = null,
    )

    private data class TrustedPoint(
        val timestampMs: Long,
        val weightKg: Float,
        val bodyFatPercent: Float
    )

    private data class OutlierPoint(
        val timestampMs: Long,
        val rawBodyFatPercent: Float
    )

    private class OutlierStabilizerState {
        private val trusted = mutableListOf<TrustedPoint>()
        private var lastOutlier: OutlierPoint? = null

        fun process(item: Input): Output {
            val rawComp = item.rawComposition
            val rawFat = rawComp?.bodyFatPercent?.takeIf { it.isFinite() && it > 0f && it < 100f }
            if (rawComp == null || rawFat == null || item.weightKg <= 0f) {
                return Output(
                    timestampMs = item.timestampMs,
                    weightKg = item.weightKg,
                    impedanceOhm = item.impedanceOhm,
                    rawComposition = rawComp,
                    effectiveComposition = rawComp,
                    wasStabilized = false,
                    baselineBodyFatPercent = null,
                    calibratedWaistCm = null,
                )
            }

            val windowStart = item.timestampMs - LOOKBACK_WINDOW_MS
            val recentTrusted = trusted.filter { it.timestampMs in windowStart until item.timestampMs }

            if (recentTrusted.size < MIN_TRUSTED_FOR_BASELINE) {
                trusted.add(TrustedPoint(item.timestampMs, item.weightKg, rawFat))
                lastOutlier = null
                return Output(
                    timestampMs = item.timestampMs,
                    weightKg = item.weightKg,
                    impedanceOhm = item.impedanceOhm,
                    rawComposition = rawComp,
                    effectiveComposition = rawComp,
                    wasStabilized = false,
                    baselineBodyFatPercent = null,
                    calibratedWaistCm = null,
                )
            }

            val baseline = computeBaseline(recentTrusted, item.weightKg)
            val lastTrusted = recentTrusted.last()
            val daysSinceLast = (item.timestampMs - lastTrusted.timestampMs).toDouble() / DAY_MS
            val weightDelta = abs(item.weightKg - lastTrusted.weightKg)
            val fatDelta = abs(rawFat - baseline)

            val isPhysicallyAbsurd = rawFat < MIN_PLAUSIBLE_FAT_PCT || rawFat > MAX_PLAUSIBLE_FAT_PCT
            val isShortTermSpike = daysSinceLast <= SHORT_TERM_MAX_DAYS &&
                weightDelta < SHORT_TERM_MAX_WEIGHT_DELTA_KG &&
                fatDelta > OUTLIER_DELTA_THRESHOLD_PCT

            val isOutlierCandidate = isPhysicallyAbsurd || isShortTermSpike
            val confirmedNewLevel = !isPhysicallyAbsurd &&
                lastOutlier != null &&
                (item.timestampMs - lastOutlier!!.timestampMs) in 0L..CONSECUTIVE_CONFIRM_WINDOW_MS &&
                abs(rawFat - lastOutlier!!.rawBodyFatPercent) <= CONSECUTIVE_AGREE_DELTA_PCT

            return if (isOutlierCandidate && !confirmedNewLevel) {
                val stabilizedFat = computeDeterministicNearBaseline(
                    baseline = baseline,
                    rawFat = rawFat,
                    timestampMs = item.timestampMs,
                    weightKg = item.weightKg,
                )
                val stabilizedComp = VitaBridgeScaleFormulaResolver.recomputeForClampedBodyFat(
                    raw = rawComp,
                    weightKg = item.weightKg,
                    newBodyFatPercent = stabilizedFat,
                )
                lastOutlier = OutlierPoint(item.timestampMs, rawFat)
                Output(
                    timestampMs = item.timestampMs,
                    weightKg = item.weightKg,
                    impedanceOhm = item.impedanceOhm,
                    rawComposition = rawComp,
                    effectiveComposition = stabilizedComp,
                    wasStabilized = true,
                    baselineBodyFatPercent = baseline,
                    calibratedWaistCm = null,
                )
            } else {
                trusted.add(TrustedPoint(item.timestampMs, item.weightKg, rawFat))
                lastOutlier = null
                Output(
                    timestampMs = item.timestampMs,
                    weightKg = item.weightKg,
                    impedanceOhm = item.impedanceOhm,
                    rawComposition = rawComp,
                    effectiveComposition = rawComp,
                    wasStabilized = false,
                    baselineBodyFatPercent = baseline,
                    calibratedWaistCm = null,
                )
            }
        }
    }

    /**
     * Stabilizes [inputs] chronologically and returns results aligned 1-to-1 with [inputs]'s order.
     * When the user has configured personal body calibration ([VitaBridgeBodyCalibration]),
     * applies deterministic impedance EWMA smoothing + anchor scaling across all impedance-bearing
     * weigh-ins from the first anchor date onward while keeping pre-anchor, weight-only, and
     * non-whitelisted samples on the 14-day outlier stabilizer.
     */
    @JvmStatic
    fun stabilize(inputs: List<Input>): List<Output> =
        stabilize(inputs, VitaBridgeBodyCalibration.loadRuntimeSafe())

    @JvmStatic
    fun stabilize(
        inputs: List<Input>,
        calibration: VitaBridgeBodyCalibration.RuntimeCalibration?,
    ): List<Output> {
        if (inputs.isEmpty()) return emptyList()

        val indexedChronological = inputs.withIndex().sortedWith(
            compareBy<IndexedValue<Input>> { it.value.timestampMs }.thenBy { it.index }
        )

        if (calibration != null && calibration.stored.enabled && calibration.stored.hasValidWaist) {
            val calibrated = tryStabilizeWithCalibration(indexedChronological, inputs.size, calibration)
            if (calibrated != null) return calibrated
        }

        val outputs = arrayOfNulls<Output>(inputs.size)
        val outlierState = OutlierStabilizerState()
        for ((origIdx, item) in indexedChronological) {
            outputs[origIdx] = outlierState.process(item)
        }

        return outputs.map { it!! }
    }

    private fun tryStabilizeWithCalibration(
        indexedChronological: List<IndexedValue<Input>>,
        totalSize: Int,
        calibration: VitaBridgeBodyCalibration.RuntimeCalibration,
    ): List<Output>? {
        val stored = calibration.stored
        val user = calibration.user
        val records = stored.effectiveRecords()
        if (records.isEmpty()) return null

        val validWeighIns by lazy {
            indexedChronological.mapNotNull { (_, item) ->
                if (!item.supportsStandardImpedanceCalibration) return@mapNotNull null
                val imp = item.impedanceOhm ?: return@mapNotNull null
                if (item.weightKg.isFinite() && item.weightKg in 30f..250f &&
                    imp.toDouble() in VitaBridgeBodyCalibration.IMPEDANCE_MIN_OHM..VitaBridgeBodyCalibration.IMPEDANCE_MAX_OHM
                ) {
                    VitaBridgeBodyCalibration.TimestampedWeighIn(item.timestampMs, item.weightKg, imp)
                } else {
                    null
                }
            }
        }

        val resolvedAnchors = mutableListOf<VitaBridgeBodyCalibration.ResolvedAnchor>()
        val profileSig = user.profileSignature
        val externalLoader = calibration.loadWeighInsAround
        for (record in records) {
            val k: Double = if (record.hasUsableK(profileSig)) {
                record.resolvedK!!.toDouble()
            } else {
                val anchorBf = VitaBridgeBodyCalibration.estimateAnchorBodyFatPercent(
                    waistCm = record.waistCm.toDouble(),
                    neckCm = record.neckCm?.toDouble(),
                    hipCm = record.hipCm?.toDouble(),
                    heightCm = user.heightCm.toDouble(),
                    gender = user.gender,
                ) ?: continue

                val selection: VitaBridgeBodyCalibration.AnchorPointSelection
                val canPersist: Boolean
                if (externalLoader != null) {
                    val fullWeighIns = externalLoader(record.recordedAtMs)
                    selection = VitaBridgeBodyCalibration.selectAnchorPointsWithWindow(
                        anchorTimestampMs = record.recordedAtMs,
                        weighIns = fullWeighIns,
                    )
                    canPersist = selection.isPrimaryWindow
                } else {
                    selection = VitaBridgeBodyCalibration.selectAnchorPointsWithWindow(
                        anchorTimestampMs = record.recordedAtMs,
                        weighIns = validWeighIns,
                    )
                    val sliceMinTs = validWeighIns.firstOrNull()?.timestampMs
                    // Never persist a fallback k computed from a partial/narrow slice that misses
                    // the anchor's primary neighborhood.
                    canPersist = selection.isPrimaryWindow && (
                        record.recordedAtMs <= 0L ||
                            (sliceMinTs != null && sliceMinTs <= record.recordedAtMs + DAY_MS_LONG)
                        )
                }

                val resolved = VitaBridgeBodyCalibration.computeCalibrationK(anchorBf, selection.points, user)
                    ?: continue
                if (canPersist) {
                    calibration.onRecordAnchorResolved?.invoke(record.id, resolved, profileSig)
                    if (records.size == 1) {
                        calibration.onAnchorResolved?.invoke(resolved)
                    }
                }
                resolved
            }
            resolvedAnchors.add(
                VitaBridgeBodyCalibration.ResolvedAnchor(
                    recordId = record.id,
                    recordedAtMs = record.recordedAtMs,
                    localDate = record.localDate,
                    waistCm = record.waistCm,
                    k = k,
                    updatedAtMs = record.updatedAtMs,
                )
            )
        }
        if (resolvedAnchors.isEmpty()) return null

        val outputs = arrayOfNulls<Output>(totalSize)
        val outlierState = OutlierStabilizerState()
        var ewmaImpedance: Double? = null

        for ((origIdx, item) in indexedChronological) {
            val rawComp = item.rawComposition
            val rawImp = item.impedanceOhm
            if (!item.supportsStandardImpedanceCalibration || rawImp == null || !item.weightKg.isFinite() || item.weightKg <= 0f) {
                outputs[origIdx] = outlierState.process(item)
                continue
            }

            val anchorAtTime = VitaBridgeBodyCalibration.resolveAnchorForTimestamp(item.timestampMs, resolvedAnchors)
            if (anchorAtTime == null) {
                // Pre-t_0 historical sample: keep uncalibrated and route through the 14-day outlier stabilizer.
                outputs[origIdx] = outlierState.process(item)
                continue
            }

            val prevEwma = ewmaImpedance
            val outOfRange = rawImp.toDouble() !in VitaBridgeBodyCalibration.IMPEDANCE_MIN_OHM..VitaBridgeBodyCalibration.IMPEDANCE_MAX_OHM
            val jumped = !outOfRange && prevEwma != null && abs(rawImp - prevEwma) > VitaBridgeBodyCalibration.JUMP_THRESHOLD_OHM
            val nextEwma = VitaBridgeBodyCalibration.nextEwmaImpedance(rawImp, prevEwma)
            ewmaImpedance = nextEwma

            val calibratedBf = if (nextEwma != null) {
                VitaBridgeBodyCalibration.computeCalibratedBodyFatPercent(
                    weightKg = item.weightKg.toDouble(),
                    smoothedImpedanceOhm = nextEwma,
                    calibrationK = anchorAtTime.k,
                    user = user,
                )
            } else {
                null
            }
            if (calibratedBf == null) {
                outputs[origIdx] = outlierState.process(item)
                continue
            }

            val effectiveComp = if (rawComp != null) {
                VitaBridgeScaleFormulaResolver.recomputeForClampedBodyFat(
                    raw = rawComp,
                    weightKg = item.weightKg,
                    newBodyFatPercent = calibratedBf,
                )
            } else {
                VitaBridgeBodyCalibration.buildCompositionFromBodyFat(item.weightKg, calibratedBf)
            }
            outputs[origIdx] = Output(
                timestampMs = item.timestampMs,
                weightKg = item.weightKg,
                impedanceOhm = rawImp,
                rawComposition = rawComp,
                effectiveComposition = effectiveComp,
                wasStabilized = outOfRange || jumped,
                baselineBodyFatPercent = calibratedBf,
                calibratedWaistCm = anchorAtTime.matchedWaistCm,
            )
        }

        return outputs.map { it!! }
    }

    /**
     * Convenience helper: computes brand-adapted raw composition for each [WeightSample] and
     * runs chronological outlier stabilization, returning results aligned with [samples].
     */
    @JvmStatic
    fun stabilizeSamples(session: DaoSession, samples: List<WeightSample>): List<Output> {
        if (samples.isEmpty()) return emptyList()
        val inputs = samples.map { s ->
            val deviceType = VitaBridgeScaleFormulaResolver.resolveDeviceType(session, s)
            Input(
                timestampMs = s.timestamp,
                weightKg = s.weightKg,
                impedanceOhm = s.impedanceOhm,
                rawComposition = BodyCompositionEstimates.composition(session, s),
                supportsStandardImpedanceCalibration = VitaBridgeBodyCalibration.supportsStandardImpedanceCalibration(deviceType),
            )
        }
        return stabilize(inputs, VitaBridgeBodyCalibration.loadRuntimeSafe(session))
    }

    private fun computeBaseline(recentTrusted: List<TrustedPoint>, currentWeightKg: Float): Float {
        val sameWeight = recentTrusted
            .filter { abs(it.weightKg - currentWeightKg) <= SAME_WEIGHT_TOLERANCE_KG }
            .takeLast(MAX_BASELINE_SAMPLES)
        if (sameWeight.isNotEmpty()) {
            return sameWeight.map { it.bodyFatPercent.toDouble() }.average().toFloat()
        }
        val tail = recentTrusted.takeLast(MAX_BASELINE_SAMPLES).map { it.bodyFatPercent }.sorted()
        val mid = tail.size / 2
        return if (tail.size % 2 == 1) tail[mid] else (tail[mid - 1] + tail[mid]) / 2f
    }

    internal fun computeDeterministicNearBaseline(
        baseline: Float,
        rawFat: Float,
        timestampMs: Long,
        weightKg: Float
    ): Float {
        val diff = rawFat - baseline
        val sign = if (diff >= 0f) 1f else -1f
        val directionalShift = sign * min(MAX_DIRECTIONAL_SHIFT_PCT, 0.12f * abs(diff))
        val jitter = deterministicSignedUnit(timestampMs, weightKg) * MAX_JITTER_PCT
        val clamped = (baseline + directionalShift + jitter)
            .coerceIn(baseline - MAX_BASELINE_OFFSET_PCT, baseline + MAX_BASELINE_OFFSET_PCT)
            .coerceIn(MIN_PLAUSIBLE_FAT_PCT, MAX_PLAUSIBLE_FAT_PCT)
        return (clamped * 10f).roundToInt() / 10f
    }

    /**
     * Deterministic pseudo-random value in [-1f, +1f] seeded solely by measurement timestamp and
     * weight so repeated evaluations across UI, widgets, webhooks, and Health Connect match.
     */
    private fun deterministicSignedUnit(timestampMs: Long, weightKg: Float): Float {
        val bucketSec = timestampMs / 1000L
        val tenthsKg = (weightKg * 10f).roundToInt().toLong()
        var h = (bucketSec * 0x9E3779B97F4A7C15UL.toLong()) xor (tenthsKg * 0xBF58476D1CE4E5B9UL.toLong())
        h = (h xor (h ushr 30)) * 0xBF58476D1CE4E5B9UL.toLong()
        h = (h xor (h ushr 27)) * 0x94D049BB133111EBUL.toLong()
        h = h xor (h ushr 31)
        val unit01 = ((h ushr 11) and 0x1FFFFFL).toFloat() / 0x1FFFFFL.toFloat()
        return unit01 * 2f - 1f
    }
}
