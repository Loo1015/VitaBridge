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
import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatEditText
import androidx.core.os.ConfigurationCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AboutUserPreferencesActivity
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.activities.ControlCenterv2
import nodomain.freeyourgadget.gadgetbridge.activities.DataManagementActivity
import nodomain.freeyourgadget.gadgetbridge.activities.NotificationManagementActivity
import nodomain.freeyourgadget.gadgetbridge.activities.SettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.automations.AutomationsSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.notifications.apps.NotificationAppListActivity
import nodomain.freeyourgadget.gadgetbridge.activities.quicksettings.QuickSettingsPreferencesActivity
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScaleWeightSync
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsGroupActivity.Companion.MODE_ADVANCED
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsGroupActivity.Companion.MODE_DIAGNOSTICS
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsGroupActivity.Companion.MODE_SCALE_POWER
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsGroupActivity.Companion.MODE_THIRD_PARTY
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsSearchIndex.Area
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsSearchIndex.Destination
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsSearchIndex.Entry

class VitaBridgeSettingsSearchActivity : AppCompatActivity() {
    private lateinit var query: AppCompatEditText
    private lateinit var page: VitaBridgeSettingsPage
    private lateinit var results: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)
        page = VitaBridgeSettingsPage(this, getString(R.string.vb_settings_search_title), avoidKeyboard = true)
        query = AppCompatEditText(this).apply {
            minHeight = page.dp(48)
            setPadding(page.dp(10), 0, page.dp(16), 0)
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            hint = getString(R.string.vb_settings_search_hint)
            setTextSize(16f)
            setTextColor(page.color(R.color.vb_ink))
            setHintTextColor(page.color(R.color.vb_ink3))
            background = null
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        page.section().addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(page.dp(16), 0, 0, 0)
            addView(ImageView(this@VitaBridgeSettingsSearchActivity).apply {
                layoutParams = LinearLayout.LayoutParams(page.dp(20), page.dp(20))
                setImageResource(R.drawable.ic_vb_search)
                setColorFilter(page.color(R.color.vb_ink3))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
            addView(query)
        })

        results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.content.addView(results)
        query.doAfterTextChanged { renderResults(it.toString()) }
        query.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
            WindowCompat.getInsetsController(window, query).hide(WindowInsetsCompat.Type.ime())
            true
        }
        query.setText(savedInstanceState?.getString(STATE_QUERY).orEmpty())
        if (savedInstanceState == null) {
            query.requestFocus()
            WindowCompat.getInsetsController(window, query).show(WindowInsetsCompat.Type.ime())
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(STATE_QUERY, query.text.toString())
        super.onSaveInstanceState(outState)
    }

    private fun renderResults(input: String) {
        results.removeAllViews()
        val entries = if (input.isBlank()) emptyList() else VitaBridgeSettingsSearchIndex.search(input)
        val rows = VitaBridgeSettingsPage(this, results)
        if (entries.isNotEmpty()) {
            val card = rows.section()
            entries.forEachIndexed { index, entry ->
                if (index > 0) rows.divider(card)
                val title = settingsTitle(entry)
                val area = settingsTitle(entry.area)
                rows.row(card, title, area.takeUnless { it == title }) { openResult(entry) }
            }
        } else if (input.isNotBlank()) {
            results.addView(page.label(getString(R.string.vb_settings_search_empty), 14f, R.color.vb_ink3).apply {
                setPadding(page.dp(4), page.dp(12), page.dp(4), page.dp(8))
            })
        }
        val footer = rows.section(topMarginDp = 12)
        rows.row(footer, getString(R.string.vb_settings_search_upstream)) {
            startActivity(Intent(this, SettingsActivity::class.java).putExtra(VitaBridgeUiMode.EXTRA_OPEN_SEARCH, true))
        }
    }

    private fun openResult(entry: Entry) {
        when (entry.destination) {
            Destination.SETTINGS_ROW -> {
                setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_ENTRY, entry.id))
                finish()
            }
            Destination.ADVANCED_ROW -> startActivity(
                VitaBridgeSettingsGroupActivity.createIntent(this, MODE_ADVANCED).putExtra(EXTRA_ENTRY, entry.id)
            )
            Destination.PAGE -> openPage(this, entry)
        }
    }

    companion object {
        private const val STATE_QUERY = "vb_settings_search_query"
        internal const val EXTRA_ENTRY = "vb_settings_search_entry"

        @JvmStatic
        fun openOriginalNotificationResult(activity: Activity, key: String?): Boolean {
            val entry = when (key) {
                "notification_mode_calls" -> Entry.CALLS
                "notification_support_voip_calls" -> Entry.VOIP
                "notifications_generic_whenscreenon" -> Entry.SCREEN_ON
                "notification_times_enabled", "notification_times_start", "notification_times_end",
                "notification_times_category" -> Entry.PUSH_HOURS
                "pref_key_blacklist" -> {
                    openPage(activity, Entry.FORWARDED_APPS)
                    return true
                }
                else -> return false
            }
            activity.startActivity(Intent(activity, ControlCenterv2::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_ENTRY, entry.id))
            return true
        }

        @JvmStatic
        fun handleControlCenterIntent(activity: ControlCenterv2, intent: Intent) {
            val entry = VitaBridgeSettingsSearchIndex.find(intent.getStringExtra(EXTRA_ENTRY)) ?: return
            if (!VitaBridgeUiMode.isEnabled() || entry.destination != Destination.SETTINGS_ROW) return
            intent.removeExtra(EXTRA_ENTRY)
            activity.navigateToVitaBridgeTab(VitaBridgeUiMode.TAB_SETTINGS)
            activity.supportFragmentManager.setFragmentResult(EXTRA_ENTRY, Bundle().apply {
                putString(EXTRA_ENTRY, entry.id)
            })
        }

        internal fun openPage(context: Context, entry: Entry) {
            val intent = when (entry) {
                Entry.PROFILE -> {
                    VitaBridgeScaleWeightSync.syncLatestScaleWeightToProfile(context)
                    Intent(context, AboutUserPreferencesActivity::class.java)
                }
                Entry.FORWARDED_APPS -> Intent(context, NotificationAppListActivity::class.java)
                Entry.HEALTH_CONNECT -> Intent(context, VitaBridgeHealthConnectActivity::class.java)
                Entry.OUTLETS -> VitaBridgeDataOutletsActivity.createIntent(context)
                Entry.JSONL -> VitaBridgeDataOutletsActivity.createIntent(context, VitaBridgeDataOutletsActivity.SECTION_FILE)
                Entry.WEBHOOK -> VitaBridgeDataOutletsActivity.createIntent(context, VitaBridgeDataOutletsActivity.SECTION_WEBHOOK)
                Entry.BACKUP -> Intent(context, DataManagementActivity::class.java)
                Entry.KEEP_ALIVE -> Intent(context, VitaBridgeKeepAliveActivity::class.java)
                Entry.TODAY_LAYOUT -> {
                    VitaBridgeTodayManagerSheet.show(context)
                    return
                }
                Entry.WATCHFACES -> VitaBridgeWatchfaceActivity.intent(context)
                Entry.SCALE_POWER -> VitaBridgeSettingsGroupActivity.createIntent(context, MODE_SCALE_POWER)
                Entry.ADVANCED -> VitaBridgeSettingsGroupActivity.createIntent(context, MODE_ADVANCED)
                Entry.TILES -> Intent(context, QuickSettingsPreferencesActivity::class.java)
                Entry.NOTIFICATION_RULES -> Intent(context, NotificationManagementActivity::class.java)
                Entry.AUTOMATIONS -> Intent(context, AutomationsSettingsActivity::class.java)
                Entry.INTEGRATIONS -> VitaBridgeSettingsGroupActivity.createIntent(context, MODE_THIRD_PARTY)
                Entry.DIAGNOSTICS -> VitaBridgeSettingsGroupActivity.createIntent(context, MODE_DIAGNOSTICS)
                Entry.ABOUT -> Intent(context, VitaBridgeAboutActivity::class.java)
                Entry.FAQ -> Intent(context, VitaBridgeFaqActivity::class.java)
                Entry.SUPPORTED_DEVICES -> Intent(context, VitaBridgeSupportedDevicesActivity::class.java)
                Entry.CALLS, Entry.VOIP, Entry.SCREEN_ON, Entry.PUSH_HOURS, Entry.BLUETOOTH_RECONNECT,
                Entry.WEATHER_AUTO, Entry.WEATHER_LOCATION, Entry.WEATHER_INTERVAL, Entry.WEATHER_REFRESH,
                Entry.THEME, Entry.ACCENT, Entry.LANGUAGE, Entry.UNITS, Entry.SCREENSHOTS,
                Entry.BOOT, Entry.SYNC_TIME, Entry.AMOLED, Entry.CONTRAST ->
                    error("${entry.id} requires an in-page target")
            }
            context.startActivity(intent)
        }
    }
}

internal fun Context.settingsTitle(entry: Entry): String = entry.title(settingsInChinese())
internal fun Context.settingsTitle(area: Area): String = area.title(settingsInChinese())

private fun Context.settingsInChinese(): Boolean =
    ConfigurationCompat.getLocales(resources.configuration)[0]?.language == "zh"
