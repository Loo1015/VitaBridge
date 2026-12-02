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
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.children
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class)
class VitaBridgeDialogsTest {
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

    private fun themedContext(theme: Int = R.style.GadgetbridgeTheme): Context {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        return ContextThemeWrapper(activity, theme)
    }

    private fun AlertDialog.hasVisibleText(text: String): Boolean =
        window!!.decorView.descendants().filterIsInstance<TextView>().any { it.isShown && it.text.toString() == text }

    private fun View.descendants(): Sequence<View> = sequence {
        yield(this@descendants)
        if (this@descendants is ViewGroup) children.forEach { yieldAll(it.descendants()) }
    }
}
