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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.content.Context
import android.text.InputType
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBodyCalibration
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthConnectMaintenance
import java.util.Locale

/**
 * Minimal Direction A "Body calibration" (体型校准) input sheet.
 *
 * Intentionally keeps the surface uncluttered: asks only for waist & neck (plus optional hip for
 * female profiles) and a single "Done" button, without exposing intermediate body-fat previews or
 * anchor coefficients `k`. Detailed methodology lives in [VitaBridgeDataMethodologyActivity].
 */
object VitaBridgeBodyCalibrationDialog {

    fun subtitleForProfile(context: Context): String {
        val isFemale = runCatching { ActivityUser().gender == ActivityUser.GENDER_FEMALE }.getOrDefault(false)
        return subtitleForProfile(context, isFemale)
    }

    internal fun subtitleForProfile(context: Context, isFemale: Boolean): String =
        context.getString(
            if (isFemale) R.string.vb_body_cal_subtitle_female else R.string.vb_body_cal_subtitle
        )

    fun dialogSubtitleForProfile(context: Context): String {
        val isFemale = runCatching { ActivityUser().gender == ActivityUser.GENDER_FEMALE }.getOrDefault(false)
        return dialogSubtitleForProfile(context, isFemale)
    }

    internal fun dialogSubtitleForProfile(context: Context, isFemale: Boolean): String =
        context.getString(
            if (isFemale) R.string.vb_body_cal_dialog_subtitle_female else R.string.vb_body_cal_dialog_subtitle
        )

    fun show(
        context: Context,
        scope: CoroutineScope,
        onUpdated: (() -> Unit)? = null,
    ) {
        val stored = VitaBridgeBodyCalibration.load(context)
        val user = VitaBridgeBodyCalibration.currentUserMetrics()
        val isFemale = user.gender == ActivityUser.GENDER_FEMALE
        val numType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL

        fun fmt(value: Float?): String = value?.let {
            if (it % 1f == 0f) it.toInt().toString() else String.format(Locale.US, "%.1f", it)
        }.orEmpty()

        val fields = buildList {
            add(
                VitaBridgeDialogs.InputFieldSpec(
                    label = context.getString(R.string.vb_body_cal_waist_label),
                    hint = context.getString(R.string.vb_body_cal_waist_hint),
                    initialText = fmt(stored.waistCm),
                    inputType = numType,
                    validator = { raw ->
                        val parsed = raw.trim().toFloatOrNull()
                        if (parsed == null || parsed !in VitaBridgeBodyCalibration.WAIST_MIN_CM..VitaBridgeBodyCalibration.WAIST_MAX_CM) {
                            context.getString(R.string.vb_body_cal_err_waist)
                        } else null
                    },
                )
            )
            add(
                VitaBridgeDialogs.InputFieldSpec(
                    label = context.getString(R.string.vb_body_cal_neck_label),
                    hint = context.getString(R.string.vb_body_cal_neck_hint),
                    initialText = fmt(stored.neckCm),
                    inputType = numType,
                    validator = { raw ->
                        val t = raw.trim()
                        if (t.isEmpty()) return@InputFieldSpec null
                        val parsed = t.toFloatOrNull()
                        if (parsed == null || parsed !in VitaBridgeBodyCalibration.NECK_MIN_CM..VitaBridgeBodyCalibration.NECK_MAX_CM) {
                            context.getString(R.string.vb_body_cal_err_neck)
                        } else null
                    },
                )
            )
            if (isFemale) {
                add(
                    VitaBridgeDialogs.InputFieldSpec(
                        label = context.getString(R.string.vb_body_cal_hip_label),
                        hint = context.getString(R.string.vb_body_cal_hip_hint),
                        initialText = fmt(stored.hipCm),
                        inputType = numType,
                        validator = { raw ->
                            val t = raw.trim()
                            if (t.isEmpty()) return@InputFieldSpec null
                            val parsed = t.toFloatOrNull()
                            if (parsed == null || parsed !in VitaBridgeBodyCalibration.HIP_MIN_CM..VitaBridgeBodyCalibration.HIP_MAX_CM) {
                                context.getString(R.string.vb_body_cal_err_hip)
                            } else null
                        },
                    )
                )
            }
        }

        val resetAction: Pair<CharSequence, (List<String>) -> Boolean>? = if (stored.enabled) {
            context.getString(R.string.vb_body_cal_reset) to {
                VitaBridgeBodyCalibration.reset(context)
                VitaBridgeTodaySnapshotLoader.invalidateCache()
                runCatching { VitaBridgeHealthConnectMaintenance.enqueueBodyCompositionResync(context.applicationContext) }
                GB.toast(context, context.getString(R.string.vb_body_cal_reset_toast), Toast.LENGTH_SHORT, GB.INFO)
                onUpdated?.invoke()
                true
            }
        } else {
            null
        }

        VitaBridgeDialogs.showMultiTextInput(
            context = context,
            title = context.getString(R.string.vb_body_cal_title),
            subtitle = dialogSubtitleForProfile(context, isFemale),
            fields = fields,
            positiveLabel = context.getString(R.string.vb_body_cal_done),
            alternateAction = resetAction,
        ) { values ->
            val waist = values.getOrNull(0)?.trim()?.toFloatOrNull() ?: return@showMultiTextInput false
            val neck = values.getOrNull(1)?.trim()?.takeIf { it.isNotEmpty() }?.toFloatOrNull()
            val hip = if (isFemale) values.getOrNull(2)?.trim()?.takeIf { it.isNotEmpty() }?.toFloatOrNull() else null
            val appCtx = context.applicationContext
            scope.launch {
                withContext(Dispatchers.IO) {
                    val recent = VitaBridgeBodyCalibration.loadRecentImpedanceWeighIns()
                    VitaBridgeBodyCalibration.saveAndAnchor(appCtx, waist, neck, hip, recent, user)
                }
                VitaBridgeTodaySnapshotLoader.invalidateCache()
                runCatching { VitaBridgeHealthConnectMaintenance.enqueueBodyCompositionResync(appCtx) }
                GB.toast(context, context.getString(R.string.vb_body_cal_saved_toast), Toast.LENGTH_SHORT, GB.INFO)
                onUpdated?.invoke()
            }
            true
        }
    }
}
