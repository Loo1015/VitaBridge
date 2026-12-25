package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.content.Context
import android.content.DialogInterface
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.NumberPicker
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.annotation.StringRes
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.widget.AppCompatEditText
import androidx.appcompat.widget.AppCompatImageButton
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.children
import androidx.core.view.isNotEmpty
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.preference.EditTextPreference
import nodomain.freeyourgadget.gadgetbridge.R
import java.text.DateFormatSymbols
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.util.Locale

/** Shared Direction A dialogs for VitaBridge screens and preference fragments. */
object VitaBridgeDialogs {
    data class ChoiceItem @JvmOverloads constructor(val title: CharSequence, val subtitle: CharSequence? = null)

    data class InputFieldSpec(
        val label: CharSequence? = null,
        val hint: CharSequence? = null,
        val initialText: String = "",
        val inputType: Int = InputType.TYPE_CLASS_TEXT,
        val monospace: Boolean = false,
        val selectAllOnFocus: Boolean = false,
        val validator: ((String) -> CharSequence?)? = null,
    )

    @JvmStatic
    fun showSingleChoice(
        context: Context,
        title: CharSequence,
        items: List<ChoiceItem>,
        selectedIndex: Int = -1,
        subtitle: CharSequence? = null,
        cancelLabel: CharSequence? = context.getText(android.R.string.cancel),
        positiveLabel: CharSequence? = null,
        onSelect: (Int) -> Unit,
    ): AlertDialog = createSingleChoiceDialog(
        context, title, items, selectedIndex, subtitle, cancelLabel, null,
        { _, index -> onSelect(index) }, positiveLabel,
    ).also { it.show() }

    @JvmStatic
    fun showActionList(
        context: Context,
        title: CharSequence,
        items: List<ChoiceItem>,
        cancelLabel: CharSequence = context.getText(android.R.string.cancel),
        onSelect: (Int) -> Unit,
    ): AlertDialog {
        val card = Card(context, title)
        card.addChoices(items, ChoiceKind.ACTION, { false }) { index ->
            card.dialog.dismiss()
            onSelect(index)
        }
        card.addActions(cancelLabel, null)
        return card.show()
    }

    internal fun showDetailList(
        context: Context,
        title: CharSequence,
        subtitle: CharSequence,
        items: List<ChoiceItem>,
        closeLabel: CharSequence,
        copyAllLabel: CharSequence,
        onCopyItem: (Int) -> Unit,
        onCopyAll: () -> Unit,
    ): AlertDialog {
        val card = Card(context, title, subtitle)
        card.addChoices(items, ChoiceKind.ACTION, { false }, onSelect = onCopyItem)
        card.addActions(closeLabel, copyAllLabel) {
            onCopyAll()
            false
        }
        return card.show()
    }

    @JvmStatic
    @JvmOverloads
    fun createSingleChoiceDialog(
        context: Context,
        title: CharSequence?,
        items: List<ChoiceItem>,
        selectedIndex: Int,
        subtitle: CharSequence?,
        cancelLabel: CharSequence?,
        icon: Drawable?,
        onSelect: DialogInterface.OnClickListener,
        positiveLabel: CharSequence? = null,
    ): AlertDialog {
        val card = Card(context, title, subtitle, icon)
        var selected = selectedIndex
        var positive: Button? = null
        lateinit var rows: List<OptionRow>
        rows = card.addChoices(items, ChoiceKind.SINGLE, { it == selected }) { index ->
            selected = index
            if (positiveLabel == null) {
                onSelect.onClick(card.dialog, selected)
                card.dialog.dismiss()
            } else {
                rows.forEachIndexed { i, option -> option.checked = i == selected }
                positive?.isEnabled = true
            }
        }
        positive = card.addActions(cancelLabel, positiveLabel) {
            onSelect.onClick(card.dialog, selected)
            true
        }
        positive?.isEnabled = selected in items.indices
        return card.dialog
    }

    @JvmStatic
    fun showMultiChoice(
        context: Context,
        title: CharSequence,
        items: List<ChoiceItem>,
        checked: BooleanArray,
        positiveLabel: CharSequence = context.getText(android.R.string.ok),
        negativeLabel: CharSequence = context.getText(android.R.string.cancel),
        onConfirm: (BooleanArray) -> Unit,
    ): AlertDialog = buildMultiChoice(
        context, title, items, checked, null, positiveLabel, negativeLabel, null,
    ) { _, selection -> onConfirm(selection) }.also { it.show() }

    @JvmStatic
    fun showMultiChoiceWithAuxiliary(
        context: Context,
        title: CharSequence,
        items: List<ChoiceItem>,
        checked: BooleanArray,
        positiveLabel: CharSequence = context.getText(android.R.string.ok),
        negativeLabel: CharSequence = context.getText(android.R.string.cancel),
        auxiliaryLabel: CharSequence,
        onAuxiliary: Runnable,
        onConfirm: (BooleanArray) -> Unit,
    ): AlertDialog = buildMultiChoice(
        context, title, items, checked, null, positiveLabel, negativeLabel, null,
        auxiliaryLabel = auxiliaryLabel,
        onAuxiliary = { onAuxiliary.run() },
    ) { _, selection -> onConfirm(selection) }.also { it.show() }

    @JvmStatic
    fun createMultiChoiceDialog(
        context: Context,
        title: CharSequence?,
        items: List<ChoiceItem>,
        checked: BooleanArray,
        subtitle: CharSequence?,
        positiveLabel: CharSequence?,
        negativeLabel: CharSequence?,
        icon: Drawable?,
        groupTitles: Map<Int, CharSequence>,
        onToggle: DialogInterface.OnMultiChoiceClickListener,
        onConfirm: DialogInterface.OnClickListener,
    ): AlertDialog = buildMultiChoice(
        context, title, items, checked, subtitle, positiveLabel, negativeLabel, icon, groupTitles, onToggle,
    ) { dialog, _ -> onConfirm.onClick(dialog, DialogInterface.BUTTON_POSITIVE) }

    private fun buildMultiChoice(
        context: Context,
        title: CharSequence?,
        items: List<ChoiceItem>,
        checked: BooleanArray,
        subtitle: CharSequence?,
        positiveLabel: CharSequence?,
        negativeLabel: CharSequence?,
        icon: Drawable?,
        groupTitles: Map<Int, CharSequence> = emptyMap(),
        onToggle: DialogInterface.OnMultiChoiceClickListener? = null,
        auxiliaryLabel: CharSequence? = null,
        onAuxiliary: (() -> Unit)? = null,
        onConfirm: (AlertDialog, BooleanArray) -> Unit,
    ): AlertDialog {
        require(checked.size == items.size)
        val current = checked.copyOf()
        val card = Card(context, title, subtitle, icon)
        card.addChoices(items, ChoiceKind.MULTI, { current[it] }, groupTitles) { index ->
            current[index] = !current[index]
            onToggle?.onClick(card.dialog, index, current[index])
        }
        if (!auxiliaryLabel.isNullOrEmpty() && onAuxiliary != null) {
            card.addAuxiliaryAction(auxiliaryLabel, onAuxiliary)
        }
        card.addActions(negativeLabel, positiveLabel) {
            onConfirm(card.dialog, current.copyOf())
            true
        }
        return card.dialog
    }

    @JvmStatic
    fun showTextInput(
        context: Context,
        title: CharSequence,
        field: InputFieldSpec,
        subtitle: CharSequence? = null,
        infoText: CharSequence? = null,
        positiveLabel: CharSequence = context.getText(R.string.save),
        negativeLabel: CharSequence = context.getText(android.R.string.cancel),
        onCancel: (() -> Unit)? = null,
        onConfirm: (String) -> Boolean,
    ): AlertDialog = showMultiTextInput(
        context, title, subtitle, infoText, listOf(field), positiveLabel, negativeLabel, onCancel = onCancel,
    ) { onConfirm(it.single()) }

    @JvmStatic
    fun showMultiTextInput(
        context: Context,
        title: CharSequence,
        subtitle: CharSequence? = null,
        infoText: CharSequence? = null,
        fields: List<InputFieldSpec>,
        positiveLabel: CharSequence = context.getText(R.string.save),
        negativeLabel: CharSequence = context.getText(android.R.string.cancel),
        alternateAction: Pair<CharSequence, (List<String>) -> Boolean>? = null,
        onCancel: (() -> Unit)? = null,
        onConfirm: (List<String>) -> Boolean,
    ): AlertDialog {
        val card = Card(context, title, subtitle, hasInput = true)
        if (!infoText.isNullOrEmpty()) card.addInfo(infoText)
        card.addInputs(fields, positiveLabel, negativeLabel, alternateAction = alternateAction, onCancel = onCancel, onConfirm = onConfirm)
        return card.show()
    }

    internal class InputFieldHandle internal constructor(
        val root: View,
        val edit: EditText,
        private val showErrorFn: (CharSequence?) -> Unit,
    ) {
        val value: String get() = edit.text?.toString().orEmpty()
        fun showError(message: CharSequence?) = showErrorFn(message)
    }

    internal fun createInputField(
        context: Context,
        spec: InputFieldSpec,
        id: Int = View.NO_ID,
        allowAutofill: Boolean = false,
        clearErrorOnType: Boolean = true,
    ): InputFieldHandle = Field(context, spec, id, allowAutofill).let { field ->
        InputFieldHandle(field.root, field.edit, field::showError).also { handle ->
            if (clearErrorOnType) {
                handle.edit.doAfterTextChanged { handle.showError(null) }
            }
        }
    }

    internal fun showCustomForm(
        context: Context,
        title: CharSequence,
        subtitle: CharSequence? = null,
        bodyView: View,
        positiveLabel: CharSequence,
        negativeLabel: CharSequence? = context.getText(android.R.string.cancel),
        hasInput: Boolean = true,
        onCancel: (() -> Unit)? = null,
        onPositive: (dialog: AlertDialog, positiveButton: Button) -> Unit,
    ): AlertDialog {
        val card = Card(context, title, subtitle, hasInput = hasInput)
        card.addCustomView(bodyView, topDp = 12)
        var positiveBtn: Button? = null
        positiveBtn = card.addActions(negativeLabel, positiveLabel, onCancel = onCancel) {
            positiveBtn?.let { onPositive(card.dialog, it) }
            false
        }
        return card.show()
    }

    internal fun showCustomContent(
        context: Context,
        title: CharSequence,
        subtitle: CharSequence? = null,
        bodyView: View,
        positiveLabel: CharSequence,
        negativeLabel: CharSequence? = null,
        onCancel: (() -> Unit)? = null,
        onPositive: () -> Unit = {},
    ): AlertDialog {
        val card = Card(context, title, subtitle, hasInput = false)
        card.addCustomView(bodyView, topDp = 12)
        card.addActions(negativeLabel, positiveLabel, onCancel = onCancel) {
            onPositive()
            true
        }
        return card.show()
    }

    @JvmStatic
    fun createTextInputDialog(
        context: Context,
        title: CharSequence?,
        field: InputFieldSpec,
        fieldId: Int,
        positiveLabel: CharSequence,
        negativeLabel: CharSequence,
        validateWhileTyping: Boolean,
        showErrorWhenEmpty: Boolean,
        onConfirm: (String) -> Boolean,
    ): AlertDialog {
        val card = Card(context, title, hasInput = true)
        card.addInputs(
            listOf(field), positiveLabel, negativeLabel, firstFieldId = fieldId,
            validateWhileTyping = validateWhileTyping, showErrorWhenEmpty = showErrorWhenEmpty,
        ) { onConfirm(it.single()) }
        return card.dialog
    }

    @JvmStatic
    fun createEditTextPreferenceDialog(
        context: Context,
        title: CharSequence?,
        message: CharSequence?,
        initialText: CharSequence?,
        positiveLabel: CharSequence?,
        negativeLabel: CharSequence?,
        icon: Drawable?,
        bindEditText: EditTextPreference.OnBindEditTextListener,
        onConfirm: DialogInterface.OnClickListener,
    ): AlertDialog = createEditTextDialog(
        context, title, message, initialText, positiveLabel, negativeLabel, icon, bindEditText, onConfirm,
    )

    /** Keep the platform view IDs that preference binders use for validation and state restoration. */
    @JvmStatic
    fun createEditTextDialog(
        context: Context,
        title: CharSequence?,
        message: CharSequence?,
        initialText: CharSequence?,
        positiveLabel: CharSequence?,
        negativeLabel: CharSequence?,
        icon: Drawable?,
        bindEditText: EditTextPreference.OnBindEditTextListener,
        onConfirm: DialogInterface.OnClickListener,
    ): AlertDialog {
        val card = Card(context, title, message, icon, hasInput = true)
        val field = card.addField(
            InputFieldSpec(initialText = initialText?.toString().orEmpty()),
            android.R.id.edit,
            allowAutofill = true,
        )
        val positive = card.addActions(negativeLabel, positiveLabel) {
            onConfirm.onClick(card.dialog, DialogInterface.BUTTON_POSITIVE)
            true
        }
        bindEditText.onBindEditText(field.edit)
        field.edit.requestFocus()
        field.edit.doAfterTextChanged {
            // The preference listener can disable the positive button and report a range error.
            field.showError(field.edit.error ?: if (positive?.isEnabled == false) {
                context.getText(R.string.vb_dialog_invalid_value)
            } else null)
        }
        return card.dialog
    }

    @JvmStatic
    @JvmOverloads
    fun showNotice(
        context: Context,
        title: CharSequence?,
        message: CharSequence?,
        positiveLabel: CharSequence = context.getText(android.R.string.ok),
        onDismiss: Runnable? = null,
    ): AlertDialog = showConfirm(
        context = context,
        title = title,
        message = message,
        positiveLabel = positiveLabel,
        negativeLabel = null,
        destructive = false,
        onConfirm = {},
    ).also { dialog ->
        if (onDismiss != null) {
            dialog.setOnDismissListener { onDismiss.run() }
        }
    }

    @JvmStatic
    @JvmOverloads
    fun createCustomViewDialog(
        context: Context,
        title: CharSequence,
        subtitle: CharSequence? = null,
        bodyView: View,
        positiveLabel: CharSequence? = context.getText(android.R.string.ok),
        negativeLabel: CharSequence? = null,
        hasInput: Boolean = false,
        onCancel: Runnable? = null,
        onPositive: Runnable? = null,
        scrollableBody: Boolean = true,
    ): AlertDialog {
        val card = Card(context, title, subtitle, hasInput = hasInput)
        if (scrollableBody) {
            card.addCustomView(bodyView, topDp = 12)
        } else {
            card.addNonScrollableCustomView(bodyView, topDp = 12)
        }
        card.addActions(
            negativeLabel = negativeLabel,
            positiveLabel = positiveLabel,
            onCancel = onCancel?.let { cb -> { cb.run() } },
        ) {
            onPositive?.run()
            true
        }
        return card.dialog.also { dialog ->
            if (onCancel != null) {
                dialog.setOnCancelListener { onCancel.run() }
            }
        }
    }

    @JvmStatic
    @JvmOverloads
    fun showCustomViewDialog(
        context: Context,
        title: CharSequence,
        subtitle: CharSequence? = null,
        bodyView: View,
        positiveLabel: CharSequence? = context.getText(android.R.string.ok),
        negativeLabel: CharSequence? = null,
        hasInput: Boolean = false,
        onCancel: Runnable? = null,
        onPositive: Runnable? = null,
        scrollableBody: Boolean = true,
    ): AlertDialog = createCustomViewDialog(
        context = context,
        title = title,
        subtitle = subtitle,
        bodyView = bodyView,
        positiveLabel = positiveLabel,
        negativeLabel = negativeLabel,
        hasInput = hasInput,
        onCancel = onCancel,
        onPositive = onPositive,
        scrollableBody = scrollableBody,
    ).also { it.show() }

    @JvmStatic
    @JvmOverloads
    fun showConfirmAction(
        context: Context,
        title: CharSequence?,
        message: CharSequence? = null,
        positiveLabel: CharSequence,
        destructive: Boolean = false,
        onConfirm: Runnable,
    ): AlertDialog = showConfirm(
        context = context,
        title = title,
        message = message,
        positiveLabel = positiveLabel,
        destructive = destructive,
        onConfirm = { onConfirm.run() },
    )

    @JvmStatic
    @JvmOverloads
    fun showTextInputAction(
        context: Context,
        title: CharSequence,
        initialText: String = "",
        hint: CharSequence? = null,
        positiveLabel: CharSequence = context.getText(R.string.save),
        allowEmpty: Boolean = false,
        onConfirm: java.util.function.Consumer<String>,
    ): AlertDialog = showTextInput(
        context = context,
        title = title,
        field = InputFieldSpec(
            hint = hint,
            initialText = initialText,
            selectAllOnFocus = initialText.isNotEmpty(),
            validator = if (allowEmpty) null else { value ->
                if (value.isBlank()) context.getText(R.string.vb_dialog_invalid_value) else null
            },
        ),
        positiveLabel = positiveLabel,
        onConfirm = { value ->
            onConfirm.accept(value)
            true
        },
    )

    @JvmStatic
    @JvmOverloads
    fun showConfirm(
        context: Context,
        title: CharSequence?,
        message: CharSequence? = null,
        positiveLabel: CharSequence,
        negativeLabel: CharSequence? = context.getText(android.R.string.cancel),
        destructive: Boolean = false,
        badgeIcon: Int? = if (destructive) R.drawable.ic_vb_trash else null,
        onCancel: (() -> Unit)? = null,
        auxiliaryLabel: CharSequence? = null,
        onAuxiliary: (() -> Unit)? = null,
        auxiliaryActions: List<Pair<CharSequence, () -> Unit>> = emptyList(),
        onConfirm: () -> Unit,
    ): AlertDialog {
        val card = Card(
            context, title, message,
            icon = badgeIcon?.let { ContextCompat.getDrawable(context, it) },
            danger = destructive,
        )
        if (!auxiliaryLabel.isNullOrEmpty() && onAuxiliary != null) {
            card.addAuxiliaryAction(auxiliaryLabel, onAuxiliary)
        }
        auxiliaryActions.forEach { (label, action) -> card.addAuxiliaryAction(label, action) }
        card.addActions(negativeLabel, positiveLabel, onCancel = onCancel) {
            onConfirm()
            true
        }
        return card.show()
    }

    @JvmStatic
    fun createDatePickerDialog(
        context: Context,
        title: CharSequence?,
        year: Int,
        month1Based: Int,
        day: Int,
        minDateMs: Long = 0L,
        maxDateMs: Long = 0L,
        positiveLabel: CharSequence = context.getText(android.R.string.ok),
        negativeLabel: CharSequence = context.getText(android.R.string.cancel),
        onConfirm: (Int, Int, Int) -> Unit,
    ): AlertDialog {
        val zone = ZoneId.systemDefault()
        val minDate = minDateMs.takeUnless { it == 0L }?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        val maxDate = maxDateMs.takeUnless { it == 0L }?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }
        val initial = clampDateToBounds(year, month1Based, day, minDate, maxDate)
        // Phase 3 date-picker spec preserves the platform DatePicker's 1900–2100 default span
        // and keeps already stored dates and explicit bounds available outside it.
        val first = minDate ?: LocalDate.of(minOf(1900, initial.year), 1, 1)
        val last = maxDate ?: LocalDate.of(maxOf(2100, initial.year), 12, 31)
        val card = Card(context, title)
        val preview = context.pickerPreview()
        val yearWheel = context.wheel(R.string.vb_dialog_year, padded = false)
        val monthWheel = context.wheel(R.string.vb_dialog_month)
        val dayWheel = context.wheel(R.string.vb_dialog_day)
        val row = context.wheelRow().apply {
            addWheel(yearWheel)
            addWheel(monthWheel)
            addWheel(dayWheel)
        }
        card.addPicker(preview, row)

        fun update(date: LocalDate) {
            val y = date.year
            val m = date.monthValue
            yearWheel.setRange(first.year, last.year, y)
            monthWheel.setRange(
                if (y == first.year) first.monthValue else 1,
                if (y == last.year) last.monthValue else 12,
                m,
            )
            dayWheel.setRange(
                if (y == first.year && m == first.monthValue) first.dayOfMonth else 1,
                if (y == last.year && m == last.monthValue) last.dayOfMonth else daysInMonth(y, m),
                date.dayOfMonth,
            )
            preview.text = String.format(Locale.ROOT, "%04d-%02d-%02d", y, m, date.dayOfMonth)
        }

        fun selection() = clampDateToBounds(yearWheel.value, monthWheel.value, dayWheel.value, first, last)
        update(initial)
        listOf(yearWheel, monthWheel, dayWheel).forEach { wheel ->
            wheel.setOnValueChangedListener { _, _, _ -> update(selection()) }
        }
        card.savePickerSelection(
            { intArrayOf(yearWheel.value, monthWheel.value, dayWheel.value) },
            { update(clampDateToBounds(it[0], it[1], it[2], first, last)) },
        )
        card.addActions(negativeLabel, positiveLabel) {
            val date = selection()
            onConfirm(date.year, date.monthValue, date.dayOfMonth)
            true
        }
        return card.dialog
    }

    @JvmStatic
    fun createTimePickerDialog(
        context: Context,
        title: CharSequence?,
        hour: Int,
        minute: Int,
        is24Hour: Boolean = true,
        positiveLabel: CharSequence = context.getText(android.R.string.ok),
        negativeLabel: CharSequence = context.getText(android.R.string.cancel),
        onConfirm: (Int, Int) -> Unit,
    ): AlertDialog {
        val card = Card(context, title)
        val preview = context.pickerPreview()
        val hourWheel = context.wheel(R.string.vb_dialog_hour, padded = is24Hour)
        val minuteWheel = context.wheel(R.string.vb_dialog_minute)
        val periods = DateFormatSymbols.getInstance(context.resources.configuration.locales[0]).amPmStrings
        val periodWheel = if (is24Hour) null else context.wheel(R.string.vb_dialog_day_period, padded = false).apply {
            setRange(0, 1, 0)
            displayedValues = periods
        }
        val row = context.wheelRow().apply {
            addWheel(hourWheel)
            addView(context.label(":", 18f, R.color.vb_ink, bold = true).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
            addWheel(minuteWheel)
            periodWheel?.let { addWheel(it) }
        }
        card.addPicker(preview, row)

        fun selectedHour() = if (periodWheel == null) hourWheel.value else hourWheel.value % 12 + periodWheel.value * 12

        fun refreshPreview() {
            preview.text = if (periodWheel == null) formatTime24Hour(selectedHour(), minuteWheel.value)
                else String.format(Locale.ROOT, "%d:%02d %s", hourWheel.value, minuteWheel.value, periods[periodWheel.value])
        }

        fun update(h: Int, m: Int) {
            val hour24 = h.coerceIn(0, 23)
            if (periodWheel == null) {
                hourWheel.setRange(0, 23, hour24)
            } else {
                hourWheel.setRange(1, 12, (hour24 + 11) % 12 + 1)
                periodWheel.value = hour24 / 12
            }
            minuteWheel.setRange(0, 59, m.coerceIn(0, 59))
            refreshPreview()
        }
        update(hour, minute)
        listOfNotNull(hourWheel, minuteWheel, periodWheel).forEach { wheel ->
            wheel.setOnValueChangedListener { _, _, _ -> refreshPreview() }
        }
        card.savePickerSelection({ intArrayOf(selectedHour(), minuteWheel.value) }, { update(it[0], it[1]) })
        card.addActions(negativeLabel, positiveLabel) {
            onConfirm(selectedHour(), minuteWheel.value)
            true
        }
        return card.dialog
    }

    fun showTimePicker(
        context: Context,
        title: CharSequence,
        hour: Int,
        minute: Int,
        is24Hour: Boolean = true,
        positiveLabel: CharSequence = context.getText(android.R.string.ok),
        negativeLabel: CharSequence = context.getText(android.R.string.cancel),
        onConfirm: (Int, Int) -> Unit,
    ): AlertDialog = createTimePickerDialog(
        context, title, hour, minute, is24Hour, positiveLabel, negativeLabel, onConfirm,
    ).also { it.show() }

    internal fun daysInMonth(year: Int, month: Int): Int = YearMonth.of(year, month).lengthOfMonth()

    internal fun clampDateToBounds(
        year: Int,
        month: Int,
        day: Int,
        minDate: LocalDate? = null,
        maxDate: LocalDate? = null,
    ): LocalDate {
        require(minDate == null || maxDate == null || minDate <= maxDate)
        val validYear = year.coerceIn(1, LocalDate.MAX.year)
        val validMonth = month.coerceIn(1, 12)
        val date = LocalDate.of(validYear, validMonth, day.coerceIn(1, daysInMonth(validYear, validMonth)))
        return when {
            minDate != null && date < minDate -> minDate
            maxDate != null && date > maxDate -> maxDate
            else -> date
        }
    }

    internal fun formatTime24Hour(hour: Int, minute: Int): String =
        String.format(Locale.ROOT, "%02d:%02d", hour.coerceIn(0, 23), minute.coerceIn(0, 59))

    private fun Context.pickerPreview() = label("", 16f, R.color.vb_teal_ink, bold = true).apply {
        setBackgroundResource(R.drawable.vb_bg_pill_teal_tint)
        setPadding(dp(14), dp(6), dp(14), dp(6))
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }

    private fun Context.wheelRow() = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        // Date previews use year-month-day and time previews use hour-minute in every locale.
        layoutDirection = View.LAYOUT_DIRECTION_LTR
        background = shape(16, R.color.vb_sunk)
        setPadding(dp(6), 0, dp(6), 0)
    }

    private fun Context.wheel(@StringRes label: Int, padded: Boolean = true) =
        NumberPicker(ContextThemeWrapper(this, R.style.ThemeOverlay_VitaBridge_DialogWheel)).apply {
            val wheelLabel = this@wheel.getText(label)
            contentDescription = wheelLabel
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            isVerticalScrollBarEnabled = false
            isSaveFromParentEnabled = false
            if (padded) setFormatter { String.format(Locale.ROOT, "%02d", it) }
            // The platform wheel exposes a virtual input node that copies the EditText's accessibility info.
            children.filterIsInstance<EditText>().firstOrNull()?.let { input ->
                ViewCompat.setAccessibilityDelegate(input, object : AccessibilityDelegateCompat() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.contentDescription = "$wheelLabel, ${info.text}"
                    }
                })
            }
        }

    private fun LinearLayout.addWheel(wheel: NumberPicker) {
        addView(wheel, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
            marginStart = context.dp(4)
            marginEnd = context.dp(4)
        })
    }

    private fun NumberPicker.setRange(low: Int, high: Int, selected: Int) {
        if (low > maxValue) maxValue = high
        minValue = low
        maxValue = high
        wrapSelectorWheel = false
        value = selected
    }

    private enum class ChoiceKind { SINGLE, MULTI, ACTION }

    private class Card(
        private val context: Context,
        title: CharSequence?,
        subtitle: CharSequence? = null,
        icon: Drawable? = null,
        private val danger: Boolean = false,
        hasInput: Boolean = false,
    ) {
        private val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        private val scroll = CappedScrollView(context).apply {
            addView(content, MATCH_PARENT, WRAP_CONTENT)
        }
        private val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.vb_bg_dialog_card)
            elevation = context.dp(4).toFloat()
            setPadding(context.dp(24), context.dp(22), context.dp(24), context.dp(18))
            addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1f))
            ViewCompat.setAccessibilityPaneTitle(this, title)
        }
        private val directionDialog = DirectionDialog(context, root, hasInput)
        val dialog: AlertDialog get() = directionDialog

        init {
            if (!title.isNullOrEmpty() || icon != null) {
                val header = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
                if (icon != null) {
                    header.addView(ImageView(context).apply {
                        setImageDrawable(icon)
                        if (danger) {
                            setBackgroundResource(R.drawable.vb_bg_pill_coral_tint)
                            setColorFilter(context.color(R.color.vb_coral))
                        }
                        val padding = context.dp(9)
                        setPadding(padding, padding, padding, padding)
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, LinearLayout.LayoutParams(context.dp(38), context.dp(38)).apply {
                        marginEnd = context.dp(12)
                    })
                }
                if (!title.isNullOrEmpty()) {
                    header.addView(context.label(title, 18f, R.color.vb_ink, bold = true).apply {
                        ViewCompat.setAccessibilityHeading(this, true)
                    }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                }
                addContent(header)
            }
            if (!subtitle.isNullOrEmpty()) {
                addContent(context.label(subtitle, 14f, R.color.vb_ink2), 6)
            }
        }

        fun show(): AlertDialog = dialog.also { it.show() }

        private fun addContent(view: View, top: Int = 0) {
            content.addView(view, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                if (content.isNotEmpty()) topMargin = context.dp(top)
            })
        }

        fun addInfo(text: CharSequence) {
            addContent(context.label(text, 13f, R.color.vb_ink2).apply {
                background = context.shape(14, R.color.vb_sunk)
                setPadding(context.dp(14), context.dp(10), context.dp(14), context.dp(10))
                setLineSpacing(context.dp(2).toFloat(), 1f)
            }, 14)
        }

        fun addPicker(preview: TextView, row: LinearLayout) {
            addContent(LinearLayout(context).apply { addView(preview) }, 10)
            addContent(row, 12)
        }

        fun savePickerSelection(save: () -> IntArray, restore: (IntArray) -> Unit) {
            directionDialog.savePicker = save
            directionDialog.restorePicker = restore
        }

        fun addChoices(
            items: List<ChoiceItem>,
            kind: ChoiceKind,
            isChecked: (Int) -> Boolean,
            groupTitles: Map<Int, CharSequence> = emptyMap(),
            onSelect: (Int) -> Unit,
        ): List<OptionRow> {
            scroll.screenFraction = 0.52f
            var group: LinearLayout? = null
            return items.mapIndexed { index, item ->
                val groupTitle = groupTitles[index]
                if (!groupTitle.isNullOrEmpty()) {
                    addContent(context.label(groupTitle, 13f, R.color.vb_ink2, bold = true).apply {
                        ViewCompat.setAccessibilityHeading(this, true)
                        setPaddingRelative(context.dp(12), 0, 0, 0)
                    }, 12)
                    group = null
                }
                val options = group ?: LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    setBackgroundResource(R.drawable.vb_bg_dialog_options)
                    clipToOutline = true
                    val border = context.dp(1)
                    setPadding(border, border, border, border)
                    addContent(this, if (groupTitle.isNullOrEmpty()) 12 else 4)
                    group = this
                }
                if (options.isNotEmpty()) {
                    options.addView(View(context).apply {
                        setBackgroundColor(context.color(R.color.vb_hair))
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, LinearLayout.LayoutParams(MATCH_PARENT, context.dp(1)).apply {
                        marginStart = context.dp(14) - options.paddingStart
                        marginEnd = context.dp(14) - options.paddingEnd
                    })
                }
                OptionRow(context, item, kind).apply {
                    checked = isChecked(index)
                    options.addView(this, MATCH_PARENT, WRAP_CONTENT)
                    setOnClickListener {
                        onSelect(index)
                        checked = isChecked(index)
                    }
                }
            }
        }

        fun addField(spec: InputFieldSpec, id: Int = View.NO_ID, allowAutofill: Boolean = false): Field =
            Field(context, spec, id, allowAutofill).also { addContent(it.root, 14) }

        fun addCustomView(view: View, topDp: Int = 12) {
            addContent(view, topDp)
        }

        fun addNonScrollableCustomView(view: View, topDp: Int = 12) {
            (scroll.layoutParams as? LinearLayout.LayoutParams)?.weight = 0f
            val container = CappedFrameLayout(context).apply {
                addView(view, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
            root.addView(container, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, 1f).apply {
                if (content.isNotEmpty()) topMargin = context.dp(topDp)
            })
        }

        fun addInputs(
            specs: List<InputFieldSpec>,
            positiveLabel: CharSequence,
            negativeLabel: CharSequence,
            firstFieldId: Int = View.NO_ID,
            validateWhileTyping: Boolean = false,
            showErrorWhenEmpty: Boolean = false,
            alternateAction: Pair<CharSequence, (List<String>) -> Boolean>? = null,
            onCancel: (() -> Unit)? = null,
            onConfirm: (List<String>) -> Boolean,
        ) {
            require(specs.isNotEmpty())
            val fields = specs.mapIndexed { index, spec ->
                addField(spec, if (index == 0) firstFieldId else View.NO_ID)
            }
            fun submit(confirm: (List<String>) -> Boolean): Boolean {
                val errors = fields.map { it.validationError() }
                fields.zip(errors).forEach { (field, error) -> field.showError(error) }
                val invalid = fields.getOrNull(errors.indexOfFirst { it != null })
                if (invalid != null) {
                    invalid.edit.requestFocus()
                    return false
                }
                if (confirm(fields.map { it.value })) return true
                fields.first().apply {
                    showError(context.getText(R.string.vb_dialog_action_failed))
                    edit.requestFocus()
                }
                return false
            }
            alternateAction?.let { (label, confirm) ->
                addContent(actionButton(label, primary = false).apply {
                    setOnClickListener { if (submit(confirm)) dialog.dismiss() }
                }, 12)
            }
            val positive = addActions(negativeLabel, positiveLabel, onCancel = onCancel) { submit(onConfirm) }
            fun refreshValidity() {
                val errors = fields.map { it.validationError() }
                positive?.isEnabled = errors.all { it == null }
                fields.zip(errors).forEach { (field, error) ->
                    field.showError(error.takeIf { showErrorWhenEmpty || field.value.isNotBlank() })
                }
            }
            fields.forEach { field ->
                field.edit.doAfterTextChanged {
                    if (validateWhileTyping) refreshValidity() else field.showError(null)
                }
            }
            if (validateWhileTyping) refreshValidity()
            fields.first().edit.requestFocus()
        }

        fun addAuxiliaryAction(label: CharSequence, onClick: () -> Unit) {
            addContent(actionButton(label, primary = false).apply {
                setOnClickListener {
                    onClick()
                    dialog.dismiss()
                }
            }, 12)
        }

        fun addActions(
            negativeLabel: CharSequence?,
            positiveLabel: CharSequence?,
            onCancel: (() -> Unit)? = null,
            onConfirm: () -> Boolean = { true },
        ): Button? {
            if (negativeLabel.isNullOrEmpty() && positiveLabel.isNullOrEmpty()) return null
            val vertical = context.resources.configuration.fontScale >= 1.5f
            val actions = LinearLayout(context).apply {
                orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            }
            fun addButton(button: Button) {
                val params = if (vertical) LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
                    else LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
                if (actions.isNotEmpty()) {
                    if (vertical) params.topMargin = context.dp(4) else params.marginStart = context.dp(10)
                }
                actions.addView(button, params)
            }
            root.addView(actions, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                if (content.isNotEmpty()) topMargin = context.dp(12)
            })
            if (!negativeLabel.isNullOrEmpty()) {
                addButton(actionButton(negativeLabel, primary = false).apply {
                    id = android.R.id.button2
                    setOnClickListener {
                        onCancel?.invoke()
                        dialog.dismiss()
                    }
                })
            }
            return positiveLabel?.takeUnless { it.isEmpty() }?.let { label ->
                actionButton(label, primary = true).apply {
                    id = android.R.id.button1
                    setOnClickListener { if (onConfirm()) dialog.dismiss() }
                    addButton(this)
                }
            }
        }

        private fun actionButton(label: CharSequence, primary: Boolean) =
            VitaBridgeButtons.full(
                context,
                label,
                tone = when {
                    !primary -> VitaBridgeButtons.Tone.SECONDARY
                    danger -> VitaBridgeButtons.Tone.DANGER_SOLID
                    else -> VitaBridgeButtons.Tone.PRIMARY
                },
                horizontalPaddingDp = 10,
            )
    }

    private class DirectionDialog(context: Context, private val card: View, private val hasInput: Boolean) : AlertDialog(context) {
        var savePicker: (() -> IntArray)? = null
        var restorePicker: ((IntArray) -> Unit)? = null

        init {
            setCanceledOnTouchOutside(true)
        }

        override fun onCreate(savedInstanceState: Bundle?) {
            super.onCreate(savedInstanceState)
            // Replace the stock panel so its hidden buttons cannot shadow android.R.id.button1.
            setContentView(FrameLayout(context).apply {
                val shadowSpace = context.dp(8)
                setPadding(shadowSpace, shadowSpace, shadowSpace, shadowSpace)
                clipToPadding = false
                addView(card, MATCH_PARENT, WRAP_CONTENT)
            })
        }

        override fun onSaveInstanceState(): Bundle = super.onSaveInstanceState().apply {
            savePicker?.let { putIntArray("vbPickerSelection", it()) }
        }

        override fun onRestoreInstanceState(savedInstanceState: Bundle) {
            super.onRestoreInstanceState(savedInstanceState)
            savedInstanceState.getIntArray("vbPickerSelection")?.let { restorePicker?.invoke(it) }
        }

        override fun getButton(whichButton: Int): Button? = when (whichButton) {
            DialogInterface.BUTTON_POSITIVE -> card.findViewById(android.R.id.button1)
            DialogInterface.BUTTON_NEGATIVE -> card.findViewById(android.R.id.button2)
            else -> null
        }

        @Suppress("DEPRECATION") // Keep the dialog resizable above the IME on pre-insets Android versions.
        override fun onStart() {
            super.onStart()
            val availableWidth = context.resources.configuration.screenWidthDp
            window?.apply {
                setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
                addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                setDimAmount(0.36f)
                setWindowAnimations(R.style.Animation_VitaBridge_Dialog)
                setLayout(context.dp((availableWidth - 48).coerceIn(1, 400) + 16), WRAP_CONTENT)
                if (hasInput) {
                    clearFlags(WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
                    setSoftInputMode(
                        WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE,
                    )
                }
            }
        }
    }

    private class CappedScrollView(context: Context) : ScrollView(context) {
        var screenFraction: Float = 0.8f

        init {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val screenCap = (context.dp(resources.configuration.screenHeightDp) * screenFraction).toInt()
            val cap = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) screenCap
                else minOf(screenCap, MeasureSpec.getSize(heightMeasureSpec))
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST))
        }
    }

    private class CappedFrameLayout(context: Context) : FrameLayout(context) {
        var screenFraction: Float = 0.65f

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val screenCap = (context.dp(resources.configuration.screenHeightDp) * screenFraction).toInt()
            val cap = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) screenCap
                else minOf(screenCap, MeasureSpec.getSize(heightMeasureSpec))
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST))
        }
    }

    private class OptionRow(
        context: Context,
        item: ChoiceItem,
        private val kind: ChoiceKind,
    ) : LinearLayout(context) {
        private val title = context.label(item.title, 15f, R.color.vb_ink)
        private val subtitle = item.subtitle?.takeUnless { it.isEmpty() }?.let {
            context.label(it, 12f, R.color.vb_ink3)
        }
        private val indicator = ImageView(context)
        var checked = false
            set(value) {
                val changed = field != value
                field = value
                title.setTextColor(context.color(if (value) R.color.vb_teal_ink else R.color.vb_ink))
                subtitle?.setTextColor(context.color(if (value) R.color.vb_teal_ink else R.color.vb_ink3))
                title.setTypeface(null, if (value) Typeface.BOLD else Typeface.NORMAL)
                setBackgroundColor(if (value) context.color(R.color.vb_teal_tint) else Color.TRANSPARENT)
                if (kind != ChoiceKind.ACTION) {
                    indicator.background = context.shape(
                        if (kind == ChoiceKind.MULTI) 5 else 10,
                        if (value) R.color.vb_teal else null,
                        if (value) null else R.color.vb_hair,
                    )
                    indicator.setImageResource(if (value) R.drawable.ic_vb_check else 0)
                    indicator.setColorFilter(ContextCompat.getColor(context, R.color.vb_on_accent))
                }
                if (changed && isAttachedToWindow) sendAccessibilityEvent(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
            }

        init {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(48)
            setPadding(context.dp(12), context.dp(8), context.dp(12), context.dp(8))
            isFocusable = true
            val labels = LinearLayout(context).apply {
                orientation = VERTICAL
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                addView(title)
                subtitle?.let { addView(it) }
            }
            addView(labels, LayoutParams(0, WRAP_CONTENT, 1f))
            if (kind != ChoiceKind.ACTION) {
                indicator.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                val padding = context.dp(3)
                indicator.setPadding(padding, padding, padding, padding)
                addView(indicator, LayoutParams(context.dp(20), context.dp(20)).apply {
                    marginStart = context.dp(12)
                })
            }
            VitaBridgeUiMode.applyRippleForeground(this)
            ViewCompat.setAccessibilityDelegate(this, object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.text = listOfNotNull(item.title, item.subtitle).filter { it.isNotEmpty() }.joinToString("\n")
                    info.className = when (kind) {
                        ChoiceKind.SINGLE -> RadioButton::class.java.name
                        ChoiceKind.MULTI -> CheckBox::class.java.name
                        ChoiceKind.ACTION -> android.widget.Button::class.java.name
                    }
                    info.isCheckable = kind != ChoiceKind.ACTION
                    if (kind != ChoiceKind.ACTION) {
                        info.setChecked(
                            if (checked) AccessibilityNodeInfoCompat.CHECKED_STATE_TRUE
                            else AccessibilityNodeInfoCompat.CHECKED_STATE_FALSE,
                        )
                    }
                }
            })
        }
    }

    private class Field(context: Context, private val spec: InputFieldSpec, id: Int, allowAutofill: Boolean) {
        private val entry = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            setAddStatesFromChildren(true)
            setBackgroundResource(R.drawable.vb_bg_input_field)
        }
        val edit: EditText = AppCompatEditText(context).apply {
            this.id = if (id == View.NO_ID && !spec.label.isNullOrEmpty()) View.generateViewId() else id
            isSaveEnabled = id != View.NO_ID
            hint = spec.hint
            if (!allowAutofill && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            }
            setSingleLine(spec.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE == 0)
            inputType = spec.inputType
            if (spec.monospace) typeface = Typeface.MONOSPACE
            setTextColor(context.color(R.color.vb_ink))
            setHintTextColor(context.color(R.color.vb_ink3))
            background = null
            textSize = 15f
            minimumHeight = context.dp(48)
            setPadding(context.dp(12), context.dp(8), 0, context.dp(8))
            setText(spec.initialText)
            setSelection(text?.length ?: 0)
            setSelectAllOnFocus(spec.selectAllOnFocus)
        }
        private val error = context.label("", 12f, R.color.vb_coral).apply {
            isVisible = false
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            if (!spec.label.isNullOrEmpty()) {
                addView(context.label(spec.label, 13f, R.color.vb_ink2, bold = true).apply {
                    labelFor = edit.id
                }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = context.dp(4) })
            }
            addView(entry, MATCH_PARENT, WRAP_CONTENT)
            addView(error, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                marginStart = context.dp(2)
                topMargin = context.dp(4)
            })
        }

        init {
            entry.addView(edit, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            val clear = AppCompatImageButton(context).apply {
                contentDescription = context.getText(R.string.vb_dialog_clear_input)
                setImageResource(R.drawable.ic_close)
                setColorFilter(context.color(R.color.vb_ink2))
                background = null
                scaleType = ImageView.ScaleType.FIT_CENTER
                val padding = context.dp(15)
                setPadding(padding, padding, padding, padding)
                setOnClickListener {
                    edit.requestFocus()
                    edit.text?.clear()
                }
                VitaBridgeUiMode.applyRippleForeground(this, 22)
            }
            entry.addView(clear, LinearLayout.LayoutParams(context.dp(48), context.dp(48)))
            clear.visibility = if (value.isEmpty()) View.INVISIBLE else View.VISIBLE
            edit.doAfterTextChanged {
                clear.visibility = if (it.isNullOrEmpty()) View.INVISIBLE else View.VISIBLE
            }
        }

        val value: String get() = edit.text?.toString().orEmpty()

        fun validationError(): CharSequence? = spec.validator?.invoke(value)

        fun showError(message: CharSequence?) {
            if (error.isVisible == (message != null) && (message == null || error.text == message)) return
            error.text = message
            error.isVisible = message != null
            entry.setBackgroundResource(
                if (message == null) R.drawable.vb_bg_input_field else R.drawable.vb_bg_input_field_error,
            )
        }
    }

    private fun Context.dp(value: Int) = VitaBridgeUiMode.dp(this, value)

    private fun Context.color(@ColorRes resource: Int) = ContextCompat.getColor(this, resource)

    private fun Context.label(text: CharSequence, size: Float, @ColorRes color: Int, bold: Boolean = false) =
        TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(this@label.color(color))
            if (bold) setTypeface(null, Typeface.BOLD)
        }

    private fun Context.shape(radius: Int, @ColorRes fill: Int?, @ColorRes stroke: Int? = null) =
        GradientDrawable().apply {
            cornerRadius = dp(radius).toFloat()
            setColor(fill?.let { color(it) } ?: Color.TRANSPARENT)
            if (stroke != null) setStroke((resources.displayMetrics.density * 1.5f).toInt().coerceAtLeast(1), color(stroke))
        }
}
