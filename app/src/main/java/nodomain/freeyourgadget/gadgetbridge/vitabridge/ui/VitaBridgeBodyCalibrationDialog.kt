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

import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.widget.doAfterTextChanged
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBodyCalibration
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBodyCalibrationResync
import java.time.LocalDate
import java.time.ZoneId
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

    internal fun formatCm(value: Float?): String = value?.let {
        if (it % 1f == 0f) it.toInt().toString() else String.format(Locale.US, "%.1f", it)
    }.orEmpty()

    /**
     * Opens a Direction A form dialog to add or edit a dated circumference record (one record per
     * calendar day; saving on a date that already has a record updates it in place).
     */
    fun showRecordEditor(
        context: Context,
        scope: CoroutineScope,
        existingRecord: VitaBridgeBodyCalibration.CircumferenceRecord? = null,
        initialDate: LocalDate = LocalDate.now(),
        onUpdated: (() -> Unit)? = null,
    ) {
        val stored = VitaBridgeBodyCalibration.load(context)
        val user = VitaBridgeBodyCalibration.currentUserMetrics()
        val isFemale = user.gender == ActivityUser.GENDER_FEMALE
        val dp = { v: Int -> VitaBridgeUiMode.dp(context, v) }
        val numType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        val existingDates = stored.records.map { it.localDate }.toSet()
        var selectedDate = initialDate

        val body = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        val dateRowId = View.generateViewId()
        val dateLabelText = context.getString(R.string.vb_body_cal_date_label)
        body.addView(TextView(context).apply {
            text = dateLabelText
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink2))
            labelFor = dateRowId
            setPadding(0, 0, 0, dp(4))
        })

        val dateValueView = TextView(context).apply {
            text = selectedDate.toString()
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val overwriteHintView = TextView(context).apply {
            text = context.getString(R.string.vb_body_cal_same_day_overwrite_hint)
            textSize = 12f
            setTextColor(ContextCompat.getColor(context, R.color.vb_teal_ink))
            setPadding(0, dp(4), 0, 0)
        }

        lateinit var dateRow: LinearLayout
        fun refreshDateUi() {
            val dateStr = selectedDate.toString()
            dateValueView.text = dateStr
            dateRow.contentDescription = "$dateLabelText: $dateStr"
            val willOverwriteOther = dateStr in existingDates && existingRecord?.localDate != dateStr
            overwriteHintView.visibility = if (willOverwriteOther) View.VISIBLE else View.GONE
        }

        dateRow = LinearLayout(context).apply {
            id = dateRowId
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(48)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            setBackgroundResource(R.drawable.vb_bg_input_field)
            VitaBridgeUiMode.applyRippleForeground(this, 12)
            isClickable = true
            isFocusable = true
            addView(dateValueView)
            addView(VitaBridgeRows.chevron(context, tintRes = R.color.vb_ink4))
            setOnClickListener {
                VitaBridgeDialogs.createDatePickerDialog(
                    context = context,
                    title = dateLabelText,
                    year = selectedDate.year,
                    month1Based = selectedDate.monthValue,
                    day = selectedDate.dayOfMonth,
                    maxDateMs = System.currentTimeMillis(),
                ) { year, month1Based, dayOfMonth ->
                    selectedDate = LocalDate.of(year, month1Based, dayOfMonth)
                    refreshDateUi()
                }.show()
            }
        }
        body.addView(dateRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        body.addView(overwriteHintView)
        refreshDateUi()

        fun addField(labelRes: Int, hintRes: Int, initial: String): VitaBridgeDialogs.InputFieldHandle {
            val handle = VitaBridgeDialogs.createInputField(
                context = context,
                spec = VitaBridgeDialogs.InputFieldSpec(
                    label = context.getString(labelRes),
                    hint = context.getString(hintRes),
                    initialText = initial,
                    inputType = numType,
                ),
            )
            body.addView(
                handle.root,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(12)
                },
            )
            return handle
        }

        val waistField = addField(R.string.vb_body_cal_waist_label, R.string.vb_body_cal_waist_hint, formatCm(existingRecord?.waistCm))
        val neckField = addField(R.string.vb_body_cal_neck_label, R.string.vb_body_cal_neck_hint, formatCm(existingRecord?.neckCm))
        val hipField = if (isFemale) {
            addField(R.string.vb_body_cal_hip_label, R.string.vb_body_cal_hip_hint, formatCm(existingRecord?.hipCm))
        } else null
        waistField.edit.doAfterTextChanged { neckField.showError(null) }

        val titleText = context.getString(
            if (existingRecord == null) R.string.vb_body_cal_add_record else R.string.vb_body_cal_edit_record
        )
        VitaBridgeDialogs.showCustomForm(
            context = context,
            title = titleText,
            subtitle = dialogSubtitleForProfile(context, isFemale),
            bodyView = body,
            positiveLabel = context.getString(R.string.vb_body_cal_done),
        ) { dialog, _ ->
            waistField.showError(null)
            neckField.showError(null)
            hipField?.showError(null)

            val waist = waistField.value.trim().toFloatOrNull()
            if (waist == null || !waist.isFinite() || waist !in VitaBridgeBodyCalibration.WAIST_MIN_CM..VitaBridgeBodyCalibration.WAIST_MAX_CM) {
                waistField.showError(context.getString(R.string.vb_body_cal_err_waist))
                waistField.edit.requestFocus()
                return@showCustomForm
            }
            val neckRaw = neckField.value.trim()
            val neck = if (neckRaw.isEmpty()) null else neckRaw.toFloatOrNull()
            if (neckRaw.isNotEmpty() && (neck == null || !neck.isFinite() || neck !in VitaBridgeBodyCalibration.NECK_MIN_CM..VitaBridgeBodyCalibration.NECK_MAX_CM)) {
                neckField.showError(context.getString(R.string.vb_body_cal_err_neck))
                neckField.edit.requestFocus()
                return@showCustomForm
            }
            if (!isFemale && neck != null && waist - neck <= 5f) {
                neckField.showError(context.getString(R.string.vb_body_cal_err_neck_vs_waist))
                neckField.edit.requestFocus()
                return@showCustomForm
            }
            val hipRaw = hipField?.value?.trim().orEmpty()
            val hip = if (hipRaw.isEmpty()) null else hipRaw.toFloatOrNull()
            if (isFemale && hipRaw.isNotEmpty() && (hip == null || !hip.isFinite() || hip !in VitaBridgeBodyCalibration.HIP_MIN_CM..VitaBridgeBodyCalibration.HIP_MAX_CM)) {
                hipField?.showError(context.getString(R.string.vb_body_cal_err_hip))
                hipField?.edit?.requestFocus()
                return@showCustomForm
            }

            val appCtx = context.applicationContext
            val targetDate = selectedDate
            val oldId = existingRecord?.id
            dialog.dismiss()
            scope.launch {
                withContext(NonCancellable) {
                    withContext(Dispatchers.IO) {
                        val centerMs = VitaBridgeBodyCalibration.localDateToEpochMs(targetDate, ZoneId.systemDefault())
                        val weighIns = VitaBridgeBodyCalibration.loadTimestampedImpedanceWeighInsAround(centerMs)
                        VitaBridgeBodyCalibration.upsertRecord(
                            context = appCtx,
                            localDate = targetDate,
                            waistCm = waist,
                            neckCm = neck,
                            hipCm = hip,
                            weighIns = weighIns,
                            user = user,
                            enableIfNeeded = true,
                            replacingRecordId = oldId,
                        )
                    }
                    VitaBridgeBodyCalibrationResync.onCalibrationChanged(appCtx)
                }
                val alive = (context as? Activity)?.let { !it.isFinishing && !it.isDestroyed } ?: true
                if (alive && isActive) {
                    GB.toast(context, context.getString(R.string.vb_body_cal_saved_toast), Toast.LENGTH_SHORT, GB.INFO)
                    onUpdated?.invoke()
                }
            }
        }
    }
}
