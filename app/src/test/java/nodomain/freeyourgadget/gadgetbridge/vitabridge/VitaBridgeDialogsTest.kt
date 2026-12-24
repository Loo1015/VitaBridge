package nodomain.freeyourgadget.gadgetbridge.vitabridge

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.DialogInterface
import android.text.InputType
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.NumberPicker
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.children
import java.time.LocalDate
import java.time.ZoneId
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.util.preferences.MinMaxTextWatcher
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeDialogs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class)
class VitaBridgeDialogsTest {
    @Test
    fun customContentDialogHidesVerticalScrollbar() {
        val ctx = themedContext()
        val dialog = VitaBridgeDialogs.showCustomContent(
            ctx, "Guide", "Intro",
            TextView(ctx).apply { text = "Body" },
            "OK", "Online",
        )
        val scrollView = dialog.window!!.decorView.descendants().filterIsInstance<ScrollView>().firstOrNull()
        assertTrue("Expected a ScrollView inside VitaBridgeDialogs custom content card", scrollView != null)
        assertFalse(scrollView!!.isVerticalScrollBarEnabled)
        assertEquals(0f, dialog.getButton(DialogInterface.BUTTON_NEGATIVE).elevation, 0f)
        dialog.dismiss()
    }

    @Test
    fun numericPreferenceWatcherControlsTheVisibleSaveButton() {
        var clicked: Int? = null
        val dialog = VitaBridgeDialogs.createEditTextPreferenceDialog(
            themedContext(), "Interval", null, "5", "Save", "Cancel", null,
            { edit ->
                edit.inputType = InputType.TYPE_CLASS_NUMBER
                edit.addTextChangedListener(MinMaxTextWatcher(edit, 1, 10))
            },
            { _, which -> clicked = which },
        )
        assertFalse(dialog.isShowing)
        dialog.show()

        val edit = dialog.findViewById<EditText>(android.R.id.edit)!!
        val button = dialog.getButton(DialogInterface.BUTTON_POSITIVE)
        assertSame(button, edit.rootView.findViewById<Button>(android.R.id.button1))
        assertEquals(InputType.TYPE_CLASS_NUMBER, edit.inputType)

        edit.setText("15")
        assertFalse(button.isEnabled)
        assertTrue(dialog.hasVisibleText(edit.context.getString(R.string.max_val, 10)))

        edit.setText("8")
        assertTrue(button.isEnabled)
        button.performClick()
        assertEquals(DialogInterface.BUTTON_POSITIVE, clicked)
        assertFalse(dialog.isShowing)
    }

    @Test
    @Config(qualifiers = "+night")
    @Suppress("DEPRECATION")
    fun multiChoiceExposesCheckedRowsAndCommitsOnlyOnConfirm() {
        var committed: List<Boolean>? = null
        val checked = booleanArrayOf(false, true)
        val dialog = VitaBridgeDialogs.showMultiChoice(
            themedContext(R.style.GadgetbridgeThemeDark),
            "Devices",
            listOf(VitaBridgeDialogs.ChoiceItem("Band", "Bluetooth"), VitaBridgeDialogs.ChoiceItem("Scale")),
            checked,
        ) { committed = it.toList() }
        val band = dialog.window!!.decorView.descendants().first {
            it.isClickable && it.createAccessibilityNodeInfo().text?.toString() == "Band\nBluetooth"
        }
        val options = band.parent as ViewGroup
        assertEquals(3, options.childCount)
        assertSame(band, options.getChildAt(0))
        val divider = options.getChildAt(1)
        val dividerParams = divider.layoutParams as ViewGroup.MarginLayoutParams
        val density = options.resources.displayMetrics.density
        assertEquals(density.toInt(), dividerParams.height)
        assertEquals((14 * density).toInt(), options.paddingStart + dividerParams.marginStart)
        assertEquals(0.36f, dialog.window!!.attributes.dimAmount, 0.001f)
        assertFalse(band.createAccessibilityNodeInfo().isChecked)
        band.performClick()
        assertTrue(band.createAccessibilityNodeInfo().isChecked)
        assertFalse(checked[0])
        assertEquals(null, committed)

        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        assertEquals(listOf(true, true), committed)
    }

    @Test
    fun rejectedInputStaysOpenAndShowsAnInlineError() {
        var submissions = 0
        val context = themedContext()
        val dialog = VitaBridgeDialogs.createTextInputDialog(
            context, "Name",
            VitaBridgeDialogs.InputFieldSpec(initialText = "Old name") { if (it.isBlank()) "Enter a name" else null },
            android.R.id.edit, "Save", "Cancel",
            validateWhileTyping = false, showErrorWhenEmpty = false,
        ) { ++submissions > 1 }
        dialog.show()
        val edit = dialog.findViewById<EditText>(android.R.id.edit)!!
        val save = dialog.getButton(DialogInterface.BUTTON_POSITIVE)

        edit.setText("")
        save.performClick()
        assertEquals(0, submissions)
        assertTrue(dialog.isShowing)
        assertTrue(dialog.hasVisibleText("Enter a name"))

        edit.setText("New name")
        save.performClick()
        assertTrue(dialog.isShowing)
        assertTrue(dialog.hasVisibleText(context.getString(R.string.vb_dialog_action_failed)))

        save.performClick()
        assertFalse(dialog.isShowing)
    }

    @Test
    fun dateClampingUsesGregorianLeapYearsAndNormalizesSavedValues() {
        assertEquals(28, VitaBridgeDialogs.daysInMonth(1900, 2))
        assertEquals(29, VitaBridgeDialogs.daysInMonth(2000, 2))
        assertEquals(30, VitaBridgeDialogs.daysInMonth(2024, 4))
        assertEquals(31, VitaBridgeDialogs.daysInMonth(2024, 12))
        assertEquals(LocalDate.of(2023, 2, 28), VitaBridgeDialogs.clampDateToBounds(2023, 2, 29))
        assertEquals(LocalDate.of(2024, 12, 1), VitaBridgeDialogs.clampDateToBounds(2024, 13, 0))
    }

    @Test
    fun dateWheelsEnforceBothBoundsAndUpdateDaysAfterChangingYear() {
        val context = themedContext()
        val min = LocalDate.of(2023, 2, 5)
        val max = LocalDate.of(2024, 3, 2)
        val selections = mutableListOf<LocalDate>()
        val dialog = VitaBridgeDialogs.createDatePickerDialog(
            context, "Birthday", 2022, 1, 1, min.localMidnightMillis(), max.localMidnightMillis(),
        ) { year, month, day -> selections += LocalDate.of(year, month, day) }
        dialog.show()
        val (year, month, day) = dialog.wheels()
        assertTrue(dialog.hasVisibleText("2023-02-05"))
        assertEquals(2, month.minValue)
        assertEquals(5, day.minValue)
        assertEquals(28, day.maxValue)

        year.select(2024)
        assertEquals(3, month.maxValue)
        assertEquals(29, day.maxValue)
        day.select(29)
        assertTrue(dialog.hasVisibleText("2024-02-29"))
        year.select(2023)
        assertTrue(dialog.hasVisibleText("2023-02-28"))

        year.select(2024)
        month.select(3)
        assertEquals(2, day.maxValue)
        assertTrue(dialog.hasVisibleText("2024-03-02"))
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        assertEquals(listOf(max), selections)
    }

    @Test
    fun timeWheelsClampAndKeepSelectionWhenDialogStateIsRestored() {
        val context = themedContext()
        val selections = mutableListOf<Pair<Int, Int>>()
        fun createDialog() = VitaBridgeDialogs.createTimePickerDialog(context, "Quiet hours", -1, 77) { hour, minute ->
            selections += hour to minute
        }

        val dialog = createDialog().also { it.show() }
        val (hour, minute) = dialog.wheels()
        assertTrue(dialog.hasVisibleText("00:59"))
        assertEquals(23, hour.maxValue)
        assertEquals(59, minute.maxValue)
        assertEquals("23:00", VitaBridgeDialogs.formatTime24Hour(24, -5))
        assertEquals("02:05", VitaBridgeDialogs.formatTime24Hour(2, 5))
        hour.select(9)
        minute.select(7)
        val state = dialog.onSaveInstanceState()
        dialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick()
        assertTrue(selections.isEmpty())

        val restored = createDialog().also { it.onRestoreInstanceState(state) }
        assertTrue(restored.hasVisibleText("09:07"))
        restored.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        assertEquals(listOf(9 to 7), selections)
    }

    @Test
    @Config(qualifiers = "en-rUS")
    fun twelveHourPickerPreservesMidnightAndNoonAs24HourValues() {
        val context = themedContext()
        val selections = mutableListOf<Int>()
        fun createDialog() = VitaBridgeDialogs.createTimePickerDialog(context, "Alarm", 0, 5, is24Hour = false) { hour, _ ->
            selections += hour
        }.also { it.show() }

        val midnight = createDialog()
        assertTrue(midnight.hasVisibleText("12:05 AM"))
        midnight.getButton(DialogInterface.BUTTON_POSITIVE).performClick()

        val noon = createDialog()
        noon.wheels()[2].select(1)
        assertTrue(noon.hasVisibleText("12:05 PM"))
        noon.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        assertEquals(listOf(0, 12), selections)
    }

    private fun themedContext(theme: Int = R.style.GadgetbridgeTheme): Context {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        return ContextThemeWrapper(activity, theme)
    }

    private fun AlertDialog.hasVisibleText(text: String): Boolean =
        window!!.decorView.descendants().filterIsInstance<TextView>().any { it.isShown && it.text.toString() == text }

    private fun LocalDate.localMidnightMillis(): Long = atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun AlertDialog.wheels(): List<NumberPicker> =
        window!!.decorView.descendants().filterIsInstance<NumberPicker>().toList()

    // NumberPicker.value updates silently. Invoke the platform path that also notifies the dialog listener.
    private fun NumberPicker.select(value: Int) {
        ReflectionHelpers.callInstanceMethod<Unit>(
            this, "setValueInternal",
            ReflectionHelpers.ClassParameter.from(Int::class.javaPrimitiveType!!, value),
            ReflectionHelpers.ClassParameter.from(Boolean::class.javaPrimitiveType!!, true),
        )
    }

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) children.forEach { yieldAll(it.descendants()) }
    }
}
