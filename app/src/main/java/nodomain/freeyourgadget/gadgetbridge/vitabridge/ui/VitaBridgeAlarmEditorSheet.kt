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

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.InputFilter
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.widget.AppCompatEditText
import androidx.core.content.ContextCompat
import androidx.core.view.children
import androidx.fragment.app.FragmentActivity
import com.google.android.flexbox.FlexWrap
import com.google.android.flexbox.FlexboxLayout
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.timepicker.MaterialTimePicker
import com.google.android.material.timepicker.TimeFormat
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AlarmDetails
import nodomain.freeyourgadget.gadgetbridge.activities.AlarmSlots
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.entities.Alarm
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.Alarm as AlarmModel
import nodomain.freeyourgadget.gadgetbridge.model.Alarm.ALARM_LABEL
import nodomain.freeyourgadget.gadgetbridge.model.Alarm.ALARM_SOUND
import nodomain.freeyourgadget.gadgetbridge.util.AlarmUtils
import nodomain.freeyourgadget.gadgetbridge.util.DateTimeUtils
import java.text.DateFormatSymbols
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale

/**
 * Direction A alarm editor bottom sheet. A single-page drawer replacing the older full-screen
 * `AlarmDetails` activity: an inline wheel time picker, one-tap repeat presets, seven circular
 * weekday switches, and a device-capability-driven options card.
 *
 * The sheet is built exclusively from the shared design-system primitives — [VitaBridgeBottomSheet]
 * for the shell, [VitaBridgeSurfaces] for cards/dividers, [VitaBridgeButtons] for actions,
 * [VitaBridgeRows] for switches/choices and [VitaBridgeDialogs] for choices — so it stays inside
 * every architecture guardrail. Save / delete / cancel are explicit: dismissing the sheet never
 * writes to the DB and always invokes [onCancelled] unless a save or delete already happened.
 */
object VitaBridgeAlarmEditorSheet {
    private const val TAG_TIME_PICKER = "VB_ALARM_TIME_PICKER"

    // ---------------------------------------------------------------------------------------
    // Pure, testable helpers
    // ---------------------------------------------------------------------------------------

    /**
     * Minutes until the next occurrence of [hour]:[minute] strictly after [now]. A zero repetition
     * mask means a one-shot alarm (today if still ahead, else tomorrow); a non-zero mask repeats on
     * the matching weekdays within the next 7 days. The result is at least 1 minute.
     */
    internal fun computeNextRingDelayMinutes(
        now: ZonedDateTime,
        hour: Int,
        minute: Int,
        repetitionMask: Int,
    ): Long {
        val truncated = now.withSecond(0).withNano(0)
        val anchor = truncated.toLocalDateTime()
        val targetHour = hour.coerceIn(0, 23)
        val targetMinute = minute.coerceIn(0, 59)
        if (repetitionMask == AlarmModel.ALARM_ONCE.toInt()) {
            val today = truncated.toLocalDate().atTime(targetHour, targetMinute)
            val candidate = if (today.isAfter(anchor)) today else today.plusDays(1)
            return Duration.between(anchor, candidate).toMinutes().coerceAtLeast(1L)
        }
        for (offset in 0..7) {
            val date: LocalDate = truncated.toLocalDate().plusDays(offset.toLong())
            if ((repetitionMask and dayBit(date.dayOfWeek)) == 0) continue
            val candidate = date.atTime(targetHour, targetMinute)
            if (candidate.isAfter(anchor)) {
                return Duration.between(anchor, candidate).toMinutes().coerceAtLeast(1L)
            }
        }
        // A weekday mask always matches at least one day in 0..7; defensive floor only.
        return 7L * 24L * 60L
    }

    /** Calendar bit for a [DayOfWeek], matching [AlarmUtils] repetition masks (Mon..Sun). */
    private fun dayBit(day: DayOfWeek): Int = when (day) {
        DayOfWeek.MONDAY -> AlarmModel.ALARM_MON.toInt()
        DayOfWeek.TUESDAY -> AlarmModel.ALARM_TUE.toInt()
        DayOfWeek.WEDNESDAY -> AlarmModel.ALARM_WED.toInt()
        DayOfWeek.THURSDAY -> AlarmModel.ALARM_THU.toInt()
        DayOfWeek.FRIDAY -> AlarmModel.ALARM_FRI.toInt()
        DayOfWeek.SATURDAY -> AlarmModel.ALARM_SAT.toInt()
        DayOfWeek.SUNDAY -> AlarmModel.ALARM_SUN.toInt()
    }

    /** Localized, human-friendly countdown for the sheet subtitle. */
    internal fun formatNextRingCountdown(context: Context, delayMinutes: Long): String {
        if (delayMinutes < 1L) return context.getString(R.string.vb_alarms_countdown_soon)
        if (delayMinutes < 60L) {
            return context.getString(R.string.vb_alarms_countdown_minutes, delayMinutes)
        }
        if (delayMinutes < 24L * 60L) {
            val hours = delayMinutes / 60L
            val minutes = delayMinutes % 60L
            return if (minutes == 0L) {
                context.getString(R.string.vb_alarms_countdown_hours, hours)
            } else {
                context.getString(R.string.vb_alarms_countdown_hours_minutes, hours, minutes)
            }
        }
        val days = delayMinutes / (24L * 60L)
        val hours = (delayMinutes % (24L * 60L)) / 60L
        return context.getString(R.string.vb_alarms_countdown_days_hours, days, hours)
    }

    internal fun wakeWindow(context: Context, hour: Int, minute: Int, advance: Int): String {
        val start = hour * 60 + minute - advance
        val clock = Math.floorMod(start, 24 * 60)
        return context.getString(
            if (start < 0) R.string.vb_alarm_window_previous_day else R.string.vb_alarm_window,
            DateTimeUtils.formatTime(clock / 60, clock % 60),
            DateTimeUtils.formatTime(hour, minute),
        )
    }

    @JvmStatic
    fun show(
        activity: FragmentActivity,
        device: GBDevice,
        alarm: Alarm,
        isNew: Boolean,
        onSaved: Runnable,
        onDeleted: Runnable,
        onCancelled: Runnable,
        slots: List<Alarm> = listOf(alarm),
    ): BottomSheetDialog {
        val coordinator = device.getDeviceCoordinator()
        val choices = AlarmSlots(device, alarm, slots)
        val titleLimit = coordinator.getAlarmTitleLimit(device)
        val supportsPresets = coordinator.supportsAlarmTitlePresets(device)
        val supportsTitle = coordinator.supportsAlarmTitle(device) ||
            GBApplication.getDeviceSpecificSharedPrefs(device.address)
                .getBoolean("third_party_apps_set_alarms", false)
        val supportsSmartInterval = choices.smart?.let {
            coordinator.supportsSmartWakeupInterval(device, it.position)
        } == true
        val supportsSounds = coordinator.supportsAlarmSounds(device)
        val supportsSnooze = coordinator.supportsAlarmSnoozing(device)
        val supportsBacklight = coordinator.supportsAlarmBacklight(device)
        val supportsDescription = coordinator.supportsAlarmDescription(device)

        // In-memory editing state; the alarm object is only mutated on an explicit save/delete.
        var editHour = alarm.hour.coerceIn(0, 23)
        var editMinute = alarm.minute.coerceIn(0, 59)
        var editMask = alarm.repetition
        var editTitle = alarm.title.orEmpty()
        var editDescription = alarm.description.orEmpty()
        var editSound = alarm.soundCode
        var editSmart = choices.currentForced || (choices.smart === alarm && alarm.smartWakeup)
        var editSmartInterval = if (supportsSmartInterval) {
            coordinator.resolveSmartWakeupInterval(device, if (editSmart) alarm.smartWakeupInterval else null)
        } else null
        fun dedicatedSmart() = editSmart && choices.hasDedicated &&
            choices.smart?.let { coordinator.forcedSmartWakeup(device, it.position) } == true
        var editSnooze = alarm.snooze
        var editBacklight = alarm.backlight
        var handled = false

        val is24Hour = android.text.format.DateFormat.is24HourFormat(activity)
        var periodIndex = if (editHour >= 12) 1 else 0
        if (!is24Hour) {
            val hour12 = editHour % 12
            editHour = if (hour12 == 0) 12 else hour12
        }

        fun currentHour24(): Int = editHour24(is24Hour, editHour, periodIndex)

        val initialDelay = computeNextRingDelayMinutes(
            ZonedDateTime.now(), currentHour24(), editMinute, editMask,
        )
        val titleRes = if (isNew) R.string.vb_alarms_sheet_new_title else R.string.vb_alarms_sheet_edit_title
        // The save pill's click is wired once the sheet and commitSave() exist (see below).
        val savePill = VitaBridgeButtons.rowCapsule(
            context = activity,
            text = activity.getString(R.string.vb_alarms_save),
            tone = VitaBridgeButtons.Tone.SECONDARY,
            leadingIconRes = R.drawable.ic_vb_check,
        )
        val sheet = VitaBridgeBottomSheet.create(
            context = activity,
            title = activity.getString(titleRes),
            subtitle = formatNextRingCountdown(activity, initialDelay),
            headerTrailing = savePill,
            scrollable = true,
        )

        fun refreshCountdown() {
            val advance = if (editSmart && supportsSmartInterval) {
                coordinator.resolveSmartWakeupInterval(device, editSmartInterval)
            } else null
            if (advance != null && advance > 0) {
                sheet.subtitleView?.text = wakeWindow(activity, currentHour24(), editMinute, advance)
                return
            }
            sheet.subtitleView?.text = formatNextRingCountdown(
                activity, computeNextRingDelayMinutes(ZonedDateTime.now(), currentHour24(), editMinute, editMask),
            )
        }

        fun commitSave() {
            if (handled) return
            val destination = requireNotNull(if (editSmart) choices.smart else choices.regular)
            val target = if (destination === alarm) alarm else Alarm().apply {
                deviceId = alarm.deviceId
                userId = alarm.userId
                position = destination.position
                enabled = alarm.enabled
            }
            target.hour = currentHour24()
            target.minute = editMinute
            target.repetition = editMask
            target.smartWakeup = editSmart
            target.smartWakeupInterval = if (supportsSmartInterval && editSmart) {
                coordinator.resolveSmartWakeupInterval(device, editSmartInterval)
            } else null
            target.snooze = supportsSnooze && editSnooze
            target.backlight = supportsBacklight && editBacklight
            target.soundCode = if (supportsSounds) editSound else ALARM_SOUND.UNSET.ordinal
            target.description = if (supportsDescription) editDescription else ""
            target.title = if (supportsPresets) {
                editTitle
            } else {
                AlarmDetails.resolveTitleForSave(
                    editTitle,
                    supportsTitle,
                    dedicatedSmart(),
                    activity.getString(R.string.menuitem_alarm),
                    activity.getString(R.string.alarm_smart_wakeup),
                    titleLimit,
                )
            }
            target.unused = false
            if (isNew) target.enabled = true
            if (target === alarm) {
                DBHelper.store(target)
            } else if (!AlarmSlots.move(alarm, target)) {
                Toast.makeText(activity, R.string.vb_alarm_slots_changed, Toast.LENGTH_LONG).show()
                return
            }
            handled = true
            sheet.dialog.dismiss()
            onSaved.run()
        }

        fun commitDelete() {
            if (handled) return
            alarm.unused = true
            alarm.enabled = false
            DBHelper.store(alarm)
            handled = true
            sheet.dialog.dismiss()
            onDeleted.run()
        }

        savePill.setOnClickListener { commitSave() }
        savePill.id = R.id.vb_alarm_save

        // -------------------------------------------------------------------------------
        // Card 1: hero inline time wheel
        // -------------------------------------------------------------------------------
        val timeCard = VitaBridgeSurfaces.card(activity, VitaBridgeSurfaces.Level.NESTED, bottomMarginDp = 12)
        val timeInner = LinearLayout(activity).apply {
            clipChildren = false
            clipToPadding = false
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 16), dp(activity, 14), dp(activity, 16), dp(activity, 14))
        }
        val timeHeader = LinearLayout(activity).apply {
            clipChildren = false
            clipToPadding = false
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        timeHeader.addView(
            TextView(activity).apply {
                text = activity.getString(R.string.vb_alarms_sheet_time_label)
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(color(activity, R.color.vb_ink2))
                layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
            },
        )
        // The wheel views are declared before the "Type" button so its callback can sync them.
        // NumberPicker copies the input's typeface into its wheel paint at construction.
        // Changing just the child afterwards leaves the adjacent numbers in another font.
        val wheelContext = ContextThemeWrapper(activity, R.style.ThemeOverlay_VitaBridge_AlarmWheel)
        val hourWheel = NumberPicker(wheelContext)
        val minuteWheel = NumberPicker(wheelContext)
        val periodWheel: NumberPicker? = if (!is24Hour) NumberPicker(wheelContext) else null

        timeHeader.addView(
            VitaBridgeButtons.rowCapsule(
                activity,
                activity.getString(R.string.vb_alarms_sheet_type_time),
                VitaBridgeButtons.Tone.SECONDARY,
                onClick = {
                    showKeyboardTimePicker(activity, is24Hour, currentHour24(), editMinute) { h, m ->
                        if (is24Hour) {
                            editHour = h
                        } else {
                            periodIndex = if (h >= 12) 1 else 0
                            val h12 = h % 12
                            editHour = if (h12 == 0) 12 else h12
                        }
                        editMinute = m
                        hourWheel.value = editHour
                        minuteWheel.value = editMinute
                        periodWheel?.value = periodIndex
                        refreshCountdown()
                    }
                },
            ),
        )
        timeInner.addView(timeHeader, MATCH_PARENT, WRAP_CONTENT)

        val wheelStage = FrameLayout(activity).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(activity, 156)).apply {
                topMargin = dp(activity, 4)
            }
            addView(
                View(activity).apply {
                    layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, dp(activity, 48), Gravity.CENTER)
                    background = GradientDrawable().apply {
                        cornerRadius = dp(activity, 14).toFloat()
                        setColor(color(activity, R.color.vb_sunk))
                    }
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
            )
        }
        val wheelRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            layoutParams = FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.CENTER)
            clipChildren = true
            clipToPadding = true
        }

        fun configureWheel(
            picker: NumberPicker, min: Int, max: Int, displayed: Array<String>,
            description: String, wrap: Boolean,
        ) {
            picker.minValue = min
            picker.maxValue = max
            picker.displayedValues = displayed
            picker.wrapSelectorWheel = wrap
            picker.contentDescription = description
            picker.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            picker.isVerticalScrollBarEnabled = false
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                // Public API since API 29 — no reflection (non-SDK restrictions would keep the
                // stock green divider lines visible on Android 10+).
                picker.selectionDividerHeight = 0
                picker.textColor = color(activity, R.color.vb_ink)
                picker.textSize = dp(activity, 28).toFloat()
            }
            for (i in 0 until picker.childCount) {
                val child = picker.getChildAt(i)
                if (child is EditText) {
                    child.setTextColor(color(activity, R.color.vb_ink))
                    child.isFocusable = false
                    child.isClickable = false
                }
            }
            installWheelTouchGuard(picker)
        }

        val onWheelChanged = NumberPicker.OnValueChangeListener { _, _, _ ->
            editHour = hourWheel.value
            editMinute = minuteWheel.value
            periodWheel?.let { periodIndex = it.value }
            refreshCountdown()
        }
        if (is24Hour) {
            configureWheel(
                hourWheel, 0, 23,
                Array(24) { String.format(Locale.getDefault(), "%02d", it) },
                activity.getString(R.string.vb_dialog_hour), true,
            )
            hourWheel.value = editHour.coerceIn(0, 23)
        } else {
            configureWheel(
                hourWheel, 1, 12,
                Array(12) { String.format(Locale.getDefault(), "%d", it + 1) },
                activity.getString(R.string.vb_dialog_hour), true,
            )
            hourWheel.value = editHour
        }
        configureWheel(
            minuteWheel, 0, 59,
            Array(60) { String.format(Locale.getDefault(), "%02d", it) },
            activity.getString(R.string.vb_dialog_minute), true,
        )
        minuteWheel.value = editMinute
        periodWheel?.let { pw ->
            val amPm = DateFormatSymbols.getInstance(Locale.getDefault()).amPmStrings
            configureWheel(
                pw, 0, 1, amPm.copyOfRange(0, 2),
                activity.getString(R.string.vb_dialog_day_period), false,
            )
            pw.value = periodIndex
        }
        hourWheel.setOnValueChangedListener(onWheelChanged)
        minuteWheel.setOnValueChangedListener(onWheelChanged)
        periodWheel?.setOnValueChangedListener(onWheelChanged)

        wheelRow.addView(hourWheel, LinearLayout.LayoutParams(dp(activity, 84), WRAP_CONTENT))
        wheelRow.addView(
            TextView(activity).apply {
                text = ":"
                textSize = 30f
                typeface = hourWheel.children.filterIsInstance<EditText>().firstOrNull()?.typeface ?: Typeface.DEFAULT
                setTextColor(color(activity, R.color.vb_teal))
                setPadding(dp(activity, 10), 0, dp(activity, 10), 0)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },
        )
        wheelRow.addView(minuteWheel, LinearLayout.LayoutParams(dp(activity, 84), WRAP_CONTENT))
        // 12h mode: AM/PM wheel follows the minute wheel, matching VitaBridgeDialogs.
        periodWheel?.let { wheelRow.addView(it, LinearLayout.LayoutParams(dp(activity, 72), WRAP_CONTENT)) }
        wheelStage.addView(wheelRow)
        timeInner.addView(wheelStage)
        timeCard.addView(timeInner)
        sheet.body.addView(timeCard)

        // -------------------------------------------------------------------------------
        // Card 2: repeat selector
        // -------------------------------------------------------------------------------
        val repeatCard = VitaBridgeSurfaces.card(activity, VitaBridgeSurfaces.Level.NESTED, bottomMarginDp = 12)
        val repeatInner = LinearLayout(activity).apply {
            clipChildren = false
            clipToPadding = false
            orientation = LinearLayout.VERTICAL
            setPadding(dp(activity, 16), dp(activity, 14), dp(activity, 16), dp(activity, 16))
        }
        val repeatHeader = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        repeatHeader.addView(
            TextView(activity).apply {
                text = activity.getString(R.string.reminder_repeat)
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(color(activity, R.color.vb_ink2))
                layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
            },
        )
        val summaryView = TextView(activity).apply {
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(color(activity, R.color.vb_teal_ink))
            gravity = Gravity.END
        }
        summaryView.id = R.id.vb_alarm_repeat_summary
        repeatHeader.addView(summaryView)
        repeatInner.addView(repeatHeader, MATCH_PARENT, WRAP_CONTENT)

        val dayOrder = AlarmUtils.orderByFirstDayOfWeek(
            listOf(
                DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY,
                DayOfWeek.FRIDAY, DayOfWeek.SATURDAY, DayOfWeek.SUNDAY,
            ),
        )
        val weekdayViews = mutableListOf<TextView>()
        val presetPills = mutableListOf<FrameLayout>()
        val weekdaysMask = AlarmModel.ALARM_MON.toInt() or AlarmModel.ALARM_TUE.toInt() or
            AlarmModel.ALARM_WED.toInt() or AlarmModel.ALARM_THU.toInt() or AlarmModel.ALARM_FRI.toInt()

        fun refreshRepeat() {
            summaryView.text = AlarmDetails.formatRepeatSummary(activity, editMask)
            refreshCountdown()
            presetPills.forEachIndexed { i, pill ->
                val mask = when (i) {
                    0 -> AlarmModel.ALARM_ONCE.toInt()
                    1 -> weekdaysMask
                    else -> AlarmModel.ALARM_DAILY.toInt()
                }
                val active = editMask == mask
                pill.isSelected = active
                VitaBridgeButtons.applyTone(
                    VitaBridgeButtons.pillOf(pill),
                    if (active) VitaBridgeButtons.Tone.SELECTED else VitaBridgeButtons.Tone.SECONDARY,
                )
            }
            weekdayViews.forEachIndexed { i, circle ->
                val day = dayOrder[i]
                val checked = (editMask and dayBit(day)) != 0
                // The square layout turns the shared full-radius pill into a circle.
                VitaBridgeButtons.applyTone(circle, if (checked) VitaBridgeButtons.Tone.SELECTED else VitaBridgeButtons.Tone.SECONDARY)
                circle.setTypeface(null, Typeface.BOLD)
                circle.isSelected = checked
                val fullName = day.getDisplayName(TextStyle.FULL_STANDALONE, Locale.getDefault())
                circle.contentDescription = "$fullName, ${activity.getString(if (checked) R.string.on else R.string.off)}"
            }
        }

        // Keep shadows inside the card gutters and let longer translations flow to a new row.
        val presetRow = FlexboxLayout(activity).apply {
            id = R.id.vb_alarm_presets
            flexWrap = FlexWrap.WRAP
            clipChildren = false
            clipToPadding = false
            setPadding(0, dp(activity, 2), 0, 0)
        }
        listOf(
            R.string.vb_alarms_repeat_once to AlarmModel.ALARM_ONCE.toInt(),
            R.string.vb_alarms_repeat_weekdays to weekdaysMask,
            R.string.vb_alarms_repeat_daily to AlarmModel.ALARM_DAILY.toInt(),
        ).forEach { (label, mask) ->
            val pill = VitaBridgeButtons.rowCapsule(
                activity, activity.getString(label), VitaBridgeButtons.Tone.SECONDARY,
                horizontalPaddingDp = 10,
                onClick = {
                    editMask = mask
                    presetRow.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    refreshRepeat()
                },
            )
            presetPills += pill
            presetRow.addView(pill, FlexboxLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginEnd = dp(activity, 8)
                flexShrink = 0f
            })
        }
        repeatInner.addView(presetRow, MATCH_PARENT, WRAP_CONTENT)

        val dowRow = LinearLayout(activity).apply {
            clipChildren = false
            clipToPadding = false
            id = R.id.vb_alarm_weekdays
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        dayOrder.forEach { day ->
            val circleSize = dp(activity, 36)
            val circle = TextView(activity).apply {
                text = DateTimeUtils.getNarrowDayOfWeekLabel(day, Locale.getDefault())
                textSize = 13.5f
                includeFontPadding = false
                maxLines = 1
                gravity = Gravity.CENTER
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    val bit = dayBit(day)
                    editMask = if ((editMask and bit) != 0) editMask and bit.inv() else editMask or bit
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    refreshRepeat()
                }
            }
            weekdayViews += circle
            dowRow.addView(
                FrameLayout(activity).apply {
                    clipChildren = false
                    layoutParams = LinearLayout.LayoutParams(0, dp(activity, VitaBridgeButtons.TOUCH_TARGET_DP), 1f)
                    setOnClickListener { circle.performClick() }
                    addView(circle, FrameLayout.LayoutParams(circleSize, circleSize, Gravity.CENTER))
                },
            )
        }
        repeatInner.addView(dowRow, MATCH_PARENT, WRAP_CONTENT)
        repeatCard.addView(repeatInner)
        sheet.body.addView(repeatCard)
        refreshRepeat()

        // -------------------------------------------------------------------------------
        // Card 3: capability-driven device options
        // -------------------------------------------------------------------------------
        val (optionsCard, optionsRows) = VitaBridgeSurfaces.cardContainer(
            activity, VitaBridgeSurfaces.Level.NESTED, bottomMarginDp = 12,
        )
        var optionCount = 0

        fun addOptionRow(view: View) {
            if (optionCount > 0) VitaBridgeSurfaces.addDivider(optionsRows)
            optionsRows.addView(view)
            optionCount++
        }

        var updateLabelHint: (() -> Unit)? = null
        if (supportsPresets) {
            val presets = coordinator.getAlarmTitlePresets(device)
            fun selectedPresetIndex(): Int = presets.indexOfFirst { it.name == editTitle }.let { if (it < 0) 0 else it }
            lateinit var presetHandle: VitaBridgeRows.RowHandle
            presetHandle = VitaBridgeRows.choiceRow(
                context = activity,
                title = activity.getString(R.string.vb_alarms_sheet_label_title),
                value = presetLabel(activity, editTitle),
                onClick = {
                    VitaBridgeDialogs.showSingleChoice(
                        context = activity,
                        title = activity.getString(R.string.vb_alarms_sheet_label_title),
                        items = presets.map { VitaBridgeDialogs.ChoiceItem(activity.getString(it.label)) },
                        selectedIndex = selectedPresetIndex(),
                    ) { index ->
                        editTitle = presets[index].name
                        presetHandle.valueView?.text = presetLabel(activity, editTitle)
                    }
                },
            )
            addOptionRow(presetHandle.root)
        } else if (supportsTitle) {
            // Treat the generated title as a placeholder. A blank save resolves it again
            // through AlarmDetails; focusing a custom title never changes its text.
            fun defaultTitle() = AlarmDetails.resolveDefaultTitle(
                dedicatedSmart(),
                activity.getString(R.string.menuitem_alarm),
                activity.getString(R.string.alarm_smart_wakeup),
                titleLimit,
            )
            if (editTitle == defaultTitle() || (choices.currentForced && editTitle == "Smart alarm")) editTitle = ""
            val edit = inlineEdit(activity, editTitle, titleLimit, Gravity.END) { editTitle = it }
            edit.id = R.id.vb_alarm_label
            updateLabelHint = { if (!edit.hasFocus()) edit.hint = defaultTitle() }
            addOptionRow(
                labeledInlineRow(activity, activity.getString(R.string.vb_alarms_sheet_label_title), edit, ::defaultTitle),
            )
        }

        if (supportsDescription) {
            val edit = inlineEdit(activity, editDescription, 256, Gravity.END) { editDescription = it }
            addOptionRow(labeledInlineRow(activity, activity.getString(R.string.description), edit))
        }

        if (supportsSounds) {
            val soundItems = ALARM_SOUND.entries.drop(1)
            fun selectedSoundIndex(): Int = soundItems.indexOfFirst { it.ordinal == editSound }.let { if (it < 0) 0 else it }
            lateinit var soundHandle: VitaBridgeRows.RowHandle
            soundHandle = VitaBridgeRows.choiceRow(
                context = activity,
                title = activity.getString(R.string.pref_header_sound_vibration),
                value = activity.getString(soundItems[selectedSoundIndex()].label),
                onClick = {
                    VitaBridgeDialogs.showSingleChoice(
                        context = activity,
                        title = activity.getString(R.string.pref_header_sound),
                        items = soundItems.map { VitaBridgeDialogs.ChoiceItem(activity.getString(it.label)) },
                        selectedIndex = selectedSoundIndex(),
                    ) { index ->
                        editSound = soundItems[index].ordinal
                        soundHandle.valueView?.text = activity.getString(soundItems[index].label)
                    }
                },
            )
            addOptionRow(soundHandle.root)
        }

        if (supportsSnooze) {
            addOptionRow(
                VitaBridgeRows.switchRow(
                    context = activity,
                    title = activity.getString(R.string.alarm_snooze),
                    checked = editSnooze,
                    onChanged = { editSnooze = it },
                ).root,
            )
        }

        if (supportsBacklight) {
            addOptionRow(
                VitaBridgeRows.switchRow(
                    context = activity,
                    title = activity.getString(R.string.watchface_setting_button_toggle_backlight),
                    checked = editBacklight,
                    onChanged = { editBacklight = it },
                ).root,
            )
        }

        if (choices.smart != null || choices.hasDedicated) {
            val detail = when {
                choices.smart == null -> R.string.vb_alarm_smart_full
                !choices.hasRegular -> R.string.vb_alarm_smart_only
                choices.regular == null -> R.string.vb_alarm_regular_full
                choices.hasDedicated -> R.string.vb_alarm_smart_dedicated
                else -> R.string.vb_alarm_smart_hint
            }
            val advanceRows = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            fun refreshSmart() {
                advanceRows.visibility = if (editSmart) View.VISIBLE else View.GONE
                updateLabelHint?.invoke()
                refreshCountdown()
            }
            val smartHandle = VitaBridgeRows.switchRow(
                context = activity,
                title = activity.getString(R.string.alarm_smart_wakeup),
                checked = editSmart,
                subtitle = activity.getString(detail),
                enabled = choices.regular != null && choices.smart != null,
                onChanged = { value ->
                    editSmart = value
                    refreshSmart()
                },
            )
            smartHandle.root.id = R.id.vb_alarm_smart
            addOptionRow(smartHandle.root)

            if (supportsSmartInterval) {
                val max = coordinator.getSmartWakeupMaxInterval(device)
                val title = activity.getString(R.string.vb_alarm_advance)
                fun minutes(n: Int) = activity.getString(R.string.vb_alarm_minutes, n)
                fun value() = editSmartInterval?.let(::minutes) ?: activity.getString(R.string.pref_default)
                lateinit var advance: VitaBridgeRows.RowHandle
                fun select(n: Int) {
                    editSmartInterval = coordinator.resolveSmartWakeupInterval(device, n)
                    advance.valueView?.text = value()
                    refreshCountdown()
                }
                advance = VitaBridgeRows.choiceRow(activity, title, value()) {
                    val presets = listOf(5, 10, 15, 20, 30).filter { it <= max }
                    val items = presets.map { VitaBridgeDialogs.ChoiceItem(minutes(it)) } +
                        VitaBridgeDialogs.ChoiceItem(activity.getString(R.string.custom))
                    VitaBridgeDialogs.showSingleChoice(
                        activity, title, items,
                        presets.indexOfFirst { it == editSmartInterval }.let { if (it < 0) presets.size else it },
                    ) { index ->
                        if (index < presets.size) {
                            select(presets[index])
                        } else {
                            val min = if (coordinator.resolveSmartWakeupInterval(device, 0) == 0) 0 else 1
                            val range = activity.getString(R.string.vb_alarm_minutes_range, min, max)
                            VitaBridgeDialogs.showTextInput(
                                activity, title,
                                VitaBridgeDialogs.InputFieldSpec(
                                    label = range,
                                    initialText = editSmartInterval?.toString().orEmpty(),
                                    inputType = InputType.TYPE_CLASS_NUMBER,
                                    selectAllOnFocus = true,
                                    validator = { if ((it.toIntOrNull() ?: -1) in min..max) null else range },
                                ),
                            ) { select(it.toInt()); true }
                        }
                    }
                }
                advance.root.id = R.id.vb_alarm_advance
                VitaBridgeSurfaces.addDivider(advanceRows)
                advanceRows.addView(advance.root)
                optionsRows.addView(advanceRows)
            }
            refreshSmart()
        }

        if (optionCount > 0) sheet.body.addView(optionsCard)

        if (!isNew) {
            val delete = VitaBridgeButtons.full(
                activity,
                activity.getString(R.string.vb_alarms_sheet_delete),
                VitaBridgeButtons.Tone.DANGER_TONAL,
                onClick = { commitDelete() },
            )
            delete.id = R.id.vb_alarm_delete
            sheet.body.addView(delete)
        }

        sheet.dialog.setOnDismissListener {
            if (!handled) {
                handled = true
                onCancelled.run()
            }
        }
        sheet.dialog.show()
        return sheet.dialog
    }

    // ---------------------------------------------------------------------------------------
    // Small builders (design-system tokens only)
    // ---------------------------------------------------------------------------------------

    private fun editHour24(is24Hour: Boolean, hour: Int, periodIndex: Int): Int = if (is24Hour) {
        hour
    } else {
        (hour % 12) + periodIndex * 12
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun installWheelTouchGuard(picker: NumberPicker) {
        picker.setOnTouchListener { v, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                    v.parent?.requestDisallowInterceptTouchEvent(true)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    v.parent?.requestDisallowInterceptTouchEvent(false)
            }
            false
        }
    }

    private fun showKeyboardTimePicker(
        activity: FragmentActivity,
        is24Hour: Boolean,
        hour: Int,
        minute: Int,
        onConfirm: (Int, Int) -> Unit,
    ) {
        val picker = MaterialTimePicker.Builder()
            .setTimeFormat(if (is24Hour) TimeFormat.CLOCK_24H else TimeFormat.CLOCK_12H)
            .setInputMode(MaterialTimePicker.INPUT_MODE_KEYBOARD)
            .setHour(hour)
            .setMinute(minute)
            .build()
        picker.addOnPositiveButtonClickListener { onConfirm(picker.hour, picker.minute) }
        picker.show(activity.supportFragmentManager, TAG_TIME_PICKER)
    }

    private fun labeledInlineRow(
        context: Context, label: CharSequence, edit: EditText, placeholder: (() -> String)? = null,
    ): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(context, 52)
            setPadding(dp(context, 16), dp(context, 8), dp(context, 16), dp(context, 8))
            fun openKeyboard() {
                // Wait until the dialog's input connection has moved to this field.
                edit.post {
                    if (edit.isAttachedToWindow && edit.hasFocus() && edit.isEnabled) {
                        context.getSystemService(InputMethodManager::class.java)
                            ?.showSoftInput(edit, InputMethodManager.SHOW_IMPLICIT)
                    }
                }
            }
            edit.hint = placeholder?.invoke()
            edit.setOnFocusChangeListener { _, focused ->
                edit.hint = if (focused) null else placeholder?.invoke()
                if (focused) openKeyboard()
            }
            setOnClickListener {
                if (edit.isEnabled) {
                    if (edit.hasFocus()) openKeyboard() else edit.requestFocus()
                    edit.setSelection(edit.length())
                }
            }
            addView(
                TextView(context).apply {
                    text = label
                    textSize = 15f
                    setTextColor(color(context, R.color.vb_ink))
                },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
            )
            addView(
                edit,
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                    marginStart = dp(context, 12)
                },
            )
        }

    private fun inlineEdit(
        context: Context,
        initial: String,
        maxLength: Int,
        gravity: Int,
        onChanged: (String) -> Unit,
    ): EditText = AppCompatEditText(context).apply {
        setText(initial)
        textSize = 14.5f
        setTextColor(color(context, R.color.vb_ink))
        setHintTextColor(color(context, R.color.vb_ink3))
        supportBackgroundTintList = null
        setBackgroundResource(R.drawable.vb_bg_alarm_input)
        minHeight = dp(context, 40)
        minWidth = dp(context, 132)
        maxWidth = dp(context, 196)
        setPadding(dp(context, 12), dp(context, 6), dp(context, 12), dp(context, 6))
        setGravity(gravity or Gravity.CENTER_VERTICAL)
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT
        if (maxLength > 0) filters = arrayOf(InputFilter.LengthFilter(maxLength))
        addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) = onChanged(s?.toString().orEmpty())
        })
    }

    private fun presetLabel(context: Context, name: String): String {
        if (name.isEmpty()) return ""
        return runCatching { ALARM_LABEL.valueOf(name) }
            .getOrNull()
            ?.let { context.getString(it.label) }
            ?: name
    }

    private fun color(context: Context, res: Int): Int = ContextCompat.getColor(context, res)

    private fun dp(context: Context, value: Int): Int = VitaBridgeUiMode.dp(context, value)
}
