package nodomain.freeyourgadget.gadgetbridge.activities.notifications.apps

import android.app.Dialog
import android.os.Bundle
import android.text.InputType
import androidx.fragment.app.DialogFragment
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationAppFilterSyntax
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationAppRules
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeDialogs

class NotificationAppFilterEntryDialog : DialogFragment() {
    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        val arguments = requireArguments()
        val packageName = requireNotNull(arguments.getString(KEY_PACKAGE_NAME))
        val syntax = NotificationAppFilterSyntax.valueOf(requireNotNull(arguments.getString(KEY_SYNTAX)))
        val index = arguments.getInt(KEY_INDEX, NEW)
        val regex = syntax == NotificationAppFilterSyntax.REGEX
        val field = VitaBridgeDialogs.InputFieldSpec(
            hint = getText(syntax.entryHint),
            initialText = arguments.getString(KEY_ENTRY).orEmpty(),
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS,
            monospace = regex,
        ) { text ->
            when {
                text.isBlank() -> getText(R.string.subtitle_list_custom_value_required)
                regex -> NotificationAppRules.regexError(text)
                else -> null
            }
        }
        return VitaBridgeDialogs.createTextInputDialog(
            requireContext(), getText(syntax.entriesTitle), field, android.R.id.edit,
            getText(R.string.save), getText(R.string.cancel),
            validateWhileTyping = true, showErrorWhenEmpty = false,
        ) { text ->
            // Spaces inside a regex are significant.
            val entry = if (regex) text else text.trim()
            NotificationAppEditor.update(packageName) { config ->
                val entries = config.filter.entries
                val edited = if (index == NEW || index !in entries.indices) {
                    entries + entry
                } else {
                    entries.mapIndexed { i, e -> if (i == index) entry else e }
                }
                config.copy(filter = config.filter.copy(entries = edited))
            }
            true
        }
    }

    companion object {
        const val TAG = "NotificationAppFilterEntryDialog"

        /**
         * The index for a new entry.
         */
        const val NEW = -1

        private const val KEY_PACKAGE_NAME = "packageName"
        private const val KEY_SYNTAX = "syntax"
        private const val KEY_INDEX = "index"
        private const val KEY_ENTRY = "entry"

        fun newInstance(
            packageName: String,
            syntax: NotificationAppFilterSyntax,
            index: Int,
            entry: String
        ): NotificationAppFilterEntryDialog {
            val dialog = NotificationAppFilterEntryDialog()
            dialog.arguments = Bundle().apply {
                putString(KEY_PACKAGE_NAME, packageName)
                putString(KEY_SYNTAX, syntax.name)
                putInt(KEY_INDEX, index)
                putString(KEY_ENTRY, entry)
            }
            return dialog
        }
    }
}
