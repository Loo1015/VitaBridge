package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Activity
import android.content.Context
import androidx.core.content.edit
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceManager
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.SettingsActivity
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import java.util.Locale

internal object VitaBridgeLanguageOptions {
    enum class Option(val code: String, val label: String) {
        ENGLISH("en", "English"),
        SIMPLIFIED_CHINESE("zh_CN", "简体中文"),
    }

    fun resolve(stored: String?, locale: Locale = Locale.getDefault()): Option =
        Option.entries.firstOrNull { it.code == stored }
            ?: if (locale.language == "zh") Option.SIMPLIFIED_CHINESE else Option.ENGLISH

    fun selectedLabel(context: Context): String = resolve(storedLanguage(context)).label

    fun applyLanguage(activity: Activity, option: Option) {
        val key = SettingsActivity.PREF_LANGUAGE
        PreferenceManager.getDefaultSharedPreferences(activity).edit { putString(key, option.code) }
        GBApplication.setLanguage(option.code)
        AndroidUtils.setLanguage(activity, GBApplication.getLanguage())
        GBApplication.deviceService().onSendConfiguration(key)
        activity.recreate()
    }

    fun showPicker(activity: Activity, title: CharSequence) {
        VitaBridgeDialogs.showSingleChoice(
            activity,
            title,
            Option.entries.map { VitaBridgeDialogs.ChoiceItem(it.label) },
            selectedIndex = resolve(storedLanguage(activity)).ordinal,
        ) { index ->
            applyLanguage(activity, Option.entries[index])
        }
    }

    val displayOrder: List<Option> = listOf(Option.SIMPLIFIED_CHINESE, Option.ENGLISH)

    fun storedOption(context: Context): Option = resolve(storedLanguage(context))

    @JvmStatic
    fun configurePreference(activity: Activity, preference: ListPreference) {
        preference.entries = Option.entries.map { it.label }.toTypedArray()
        preference.entryValues = Option.entries.map { it.code }.toTypedArray()
        preference.summaryProvider = Preference.SummaryProvider<Preference> { selectedLabel(it.context) }
        preference.setOnPreferenceClickListener {
            showPicker(activity, it.title ?: activity.getText(R.string.pref_title_language))
            true
        }
    }

    private fun storedLanguage(context: Context): String? =
        PreferenceManager.getDefaultSharedPreferences(context).getString(SettingsActivity.PREF_LANGUAGE, null)
}
