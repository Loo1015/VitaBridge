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
import android.graphics.Typeface
import android.os.Bundle
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatEditText
import androidx.core.os.ConfigurationCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AboutUserPreferencesActivity
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractSettingsActivityV2
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.activities.ControlCenterv2
import nodomain.freeyourgadget.gadgetbridge.activities.DataManagementActivity
import nodomain.freeyourgadget.gadgetbridge.activities.NotificationManagementActivity
import nodomain.freeyourgadget.gadgetbridge.activities.SettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.SleepAsAndroidPreferencesActivity
import nodomain.freeyourgadget.gadgetbridge.activities.automations.AutomationsSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.charts.ChartsPreferencesActivity
import nodomain.freeyourgadget.gadgetbridge.activities.debug.DebugActivityV2
import nodomain.freeyourgadget.gadgetbridge.activities.discovery.DiscoveryPairingPreferenceActivity
import nodomain.freeyourgadget.gadgetbridge.activities.elevation.ElevationSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.maps.MapsSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.notifications.apps.NotificationAppListActivity
import nodomain.freeyourgadget.gadgetbridge.activities.quicksettings.QuickSettingsPreferencesActivity
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScaleWeightSync
import nodomain.freeyourgadget.gadgetbridge.vitabridge.diagnostics.VitaBridgeDiagnosticsActivity
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsGroupActivity.Companion.MODE_ADVANCED
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsGroupActivity.Companion.MODE_DIAGNOSTICS
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsGroupActivity.Companion.MODE_NOTIFICATIONS
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsGroupActivity.Companion.MODE_SCALE_POWER
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsGroupActivity.Companion.MODE_THIRD_PARTY
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsGroupActivity.Companion.MODE_WEATHER
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsSearchIndex.Area
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsSearchIndex.Destination
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsSearchIndex.Entry
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsSearchIndex.Suggestion

class VitaBridgeSettingsSearchActivity : AppCompatActivity() {
    private lateinit var query: AppCompatEditText
    private lateinit var page: VitaBridgeSettingsPage
    private lateinit var results: LinearLayout
    private lateinit var history: VitaBridgeSettingsSearchHistory

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)
        page = VitaBridgeSettingsPage(this, getString(R.string.vb_settings_search_title), avoidKeyboard = true)
        history = VitaBridgeSettingsSearchHistory(this)
        val search = VitaBridgeSearchBar.create(this, getText(R.string.vb_settings_search_hint), bottomMarginDp = 4)
        query = search.input
        page.content.addView(search.card)

        results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.content.addView(results)
        search.onQueryChanged(::renderResults)
        query.setOnEditorActionListener { _, action, _ ->
            if (action != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
            history.record(query.text?.toString().orEmpty())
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
        if (input.isBlank()) {
            addHistorySection()
            addSuggestions()
            return
        }
        val entries = VitaBridgeSettingsSearchIndex.search(input)
        val nativeItems = VitaBridgeNativeSettingsSearchIndex.search(this, input)
        if (VitaBridgeSettingsSearchIndex.isNoResult(input, entries) && nativeItems.isEmpty()) {
            addNoResultCard()
            return
        }
        val rows = VitaBridgeSettingsPage(this, results)
        if (entries.isNotEmpty()) {
            val card = rows.section()
            entries.forEachIndexed { index, entry ->
                if (index > 0) rows.divider(card)
                val title = settingsTitle(entry)
                val area = settingsTitle(entry.area)
                rows.row(card, title, area.takeUnless { it == title }) { openResult(entry) }
            }
        }
        if (nativeItems.isNotEmpty()) {
            val nativeCard = rows.section(getString(R.string.vb_settings_search_native_section))
            nativeItems.forEachIndexed { index, item ->
                if (index > 0) rows.divider(nativeCard)
                val sub = item.breadcrumb.takeIf { it.isNotBlank() && it != item.title }
                    ?: item.summary.takeIf { it.isNotBlank() }
                rows.row(nativeCard, item.title, sub) {
                    history.record(query.text?.toString().orEmpty())
                    VitaBridgeNativeSettingsSearchIndex.open(this, item)
                }
            }
        }
    }

    private fun addHistorySection() {
        val items = history.load()
        if (items.isEmpty()) return
        val dp = { value: Int -> VitaBridgeUiMode.dp(this, value) }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(10)
                bottomMargin = dp(2)
            }
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), dp(4))
        }
        header.addView(TextView(this).apply {
            text = getString(R.string.vb_settings_search_history_title)
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink3))
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        header.addView(VitaBridgeButtons.inline(
            this,
            getString(R.string.vb_settings_search_history_clear),
            tone = VitaBridgeButtons.Tone.SECONDARY,
        ) {
            history.clear()
            renderResults(query.text?.toString().orEmpty())
        })
        container.addView(header)

        val chips = VitaBridgeFilterChips.build(
            this,
            items,
            selectedIndex = -1,
            spacingDp = 0,
        ) { index ->
            val picked = items[index]
            query.setText(picked)
            query.setSelection(picked.length)
        }
        val chipViews = (0 until chips.root.childCount).map { chips.root.getChildAt(it) }
        chips.root.removeAllViews()
        val flow = SuggestionFlowLayout(this, horizontalGapPx = dp(8), verticalGapPx = 0).apply {
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        chipViews.forEach { chip ->
            flow.addView(chip, ViewGroup.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        container.addView(flow)
        results.addView(container)
    }

    /** Blank-query quick suggestions: plain label + standalone wrapped pills directly on the canvas. */
    private fun addSuggestions() {
        val dp = { value: Int -> VitaBridgeUiMode.dp(this, value) }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(10)
                bottomMargin = dp(4)
            }
        }
        container.addView(TextView(this).apply {
            text = getString(R.string.vb_settings_search_suggestions)
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink3))
            includeFontPadding = false
            setPadding(dp(4), 0, dp(4), dp(4))
        })
        // Standalone neutral-outline pills arranged in a wrapped flow directly beneath the search bar.
        val suggestions = VitaBridgeSettingsSearchIndex.blankQuerySuggestions()
        val chips = VitaBridgeFilterChips.build(
            this,
            suggestions.map(::suggestionLabel),
            selectedIndex = -1,
            spacingDp = 0,
        ) { index ->
            applySuggestion(suggestions[index])
        }
        val chipViews = (0 until chips.root.childCount).map { chips.root.getChildAt(it) }
        chips.root.removeAllViews()
        val flow = SuggestionFlowLayout(this, horizontalGapPx = dp(8), verticalGapPx = 0).apply {
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
        }
        chipViews.forEach { chip ->
            flow.addView(
                chip,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
        container.addView(flow)
        results.addView(container)
    }

    private class SuggestionFlowLayout(
        context: Context,
        private val horizontalGapPx: Int,
        private val verticalGapPx: Int,
    ) : ViewGroup(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val maxWidth = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(0)
            val widthMode = MeasureSpec.getMode(widthMeasureSpec)
            val childWidthSpec = if (widthMode == MeasureSpec.UNSPECIFIED) {
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            } else {
                MeasureSpec.makeMeasureSpec(maxWidth, MeasureSpec.AT_MOST)
            }
            val childHeightSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)

            var lineWidth = 0
            var lineHeight = 0
            var totalHeight = paddingTop + paddingBottom
            var maxLineWidth = 0

            for (i in 0 until childCount) {
                val child = getChildAt(i)
                if (child.visibility == GONE) continue
                child.measure(childWidthSpec, childHeightSpec)
                val cw = child.measuredWidth
                val ch = child.measuredHeight
                val nextWidth = if (lineWidth == 0) cw else lineWidth + horizontalGapPx + cw
                if (widthMode != MeasureSpec.UNSPECIFIED && lineWidth > 0 && nextWidth > maxWidth) {
                    totalHeight += lineHeight + verticalGapPx
                    maxLineWidth = maxOf(maxLineWidth, lineWidth)
                    lineWidth = cw
                    lineHeight = ch
                } else {
                    lineWidth = nextWidth
                    lineHeight = maxOf(lineHeight, ch)
                }
            }
            if (lineHeight > 0) {
                totalHeight += lineHeight
                maxLineWidth = maxOf(maxLineWidth, lineWidth)
            }
            val finalWidth = resolveSize(maxLineWidth + paddingLeft + paddingRight, widthMeasureSpec)
            val finalHeight = resolveSize(totalHeight, heightMeasureSpec)
            setMeasuredDimension(finalWidth, finalHeight)
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val maxRight = (r - l) - paddingRight
            var x = paddingLeft
            var y = paddingTop
            var lineHeight = 0
            for (i in 0 until childCount) {
                val child = getChildAt(i)
                if (child.visibility == GONE) continue
                val cw = child.measuredWidth
                val ch = child.measuredHeight
                if (x > paddingLeft && x + cw > maxRight) {
                    x = paddingLeft
                    y += lineHeight + verticalGapPx
                    lineHeight = 0
                }
                child.layout(x, y, x + cw, y + ch)
                x += cw + horizontalGapPx
                lineHeight = maxOf(lineHeight, ch)
            }
        }
    }

    /** Direction A no-result card: title, short explanation and one clear-search verb capsule. */
    private fun addNoResultCard() {
        val dp = { value: Int -> VitaBridgeUiMode.dp(this, value) }
        val (card, body) = VitaBridgeSurfaces.cardContainer(this, VitaBridgeSurfaces.Level.SURFACE)
        body.setPadding(dp(16), dp(16), dp(16), dp(12))
        body.addView(TextView(this).apply {
            text = getString(R.string.vb_settings_search_empty)
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
            includeFontPadding = false
        })
        body.addView(TextView(this).apply {
            text = getString(R.string.vb_settings_search_empty_subtitle)
            textSize = 12.5f
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink2))
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(6) }
        })
        body.addView(VitaBridgeButtons.inline(
            this,
            getString(R.string.vb_dialog_clear_input),
            tone = VitaBridgeButtons.Tone.TONAL,
        ) {
            query.text?.clear()
            query.requestFocus()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(12) }
        })
        results.addView(card)
    }

    /** Fills the box with the canonical (case-normalized) suggestion query and re-runs search. */
    private fun applySuggestion(suggestion: Suggestion) {
        query.setText(suggestion.query)
        query.setSelection(suggestion.query.length)
    }

    private fun suggestionLabel(suggestion: Suggestion): String = getString(
        when (suggestion) {
            Suggestion.KEEP_ALIVE -> R.string.vb_settings_search_suggest_keep_alive
            Suggestion.HEALTH_CONNECT -> R.string.vb_settings_search_suggest_health_connect
            Suggestion.WATCHFACES -> R.string.vb_settings_search_suggest_watchfaces
            Suggestion.HEART_RATE -> R.string.vb_settings_search_suggest_heart_rate
            Suggestion.PRIVACY -> R.string.vb_settings_search_suggest_privacy
        },
    )

    private fun openResult(entry: Entry) {
        history.record(query.text?.toString().orEmpty())
        when (entry.destination) {
            Destination.SETTINGS_ROW -> {
                setResult(Activity.RESULT_OK, Intent().putExtra(EXTRA_ENTRY, entry.id))
                finish()
            }
            Destination.ADVANCED_ROW -> startActivity(
                VitaBridgeSettingsGroupActivity.createIntent(this, MODE_ADVANCED).putExtra(EXTRA_ENTRY, entry.id)
            )
            Destination.WEATHER_ROW -> startActivity(
                VitaBridgeSettingsGroupActivity.createIntent(this, MODE_WEATHER).putExtra(EXTRA_ENTRY, entry.id)
            )
            Destination.NOTIFICATION_ROW, Destination.PAGE -> openPage(this, entry)
        }
    }

    companion object {
        private const val STATE_QUERY = "vb_settings_search_query"
        internal const val EXTRA_ENTRY = "vb_settings_search_entry"

        @JvmStatic
        fun openOriginalNotificationResult(activity: Activity, key: String?): Boolean {
            val entry = VitaBridgeSettingsSearchIndex.originalNotificationEntry(key) ?: return false
            openPage(activity, entry)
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
                Entry.NOTIFICATIONS -> VitaBridgeSettingsGroupActivity.createIntent(context, MODE_NOTIFICATIONS)
                Entry.FORWARDED_APPS -> Intent(context, NotificationAppListActivity::class.java)
                Entry.CALLS, Entry.VOIP, Entry.SCREEN_ON, Entry.PHONE_DND, Entry.PUSH_HOURS ->
                    VitaBridgeSettingsGroupActivity.createIntent(context, MODE_NOTIFICATIONS).putExtra(EXTRA_ENTRY, entry.id)
                Entry.HEALTH_CONNECT -> Intent(context, VitaBridgeHealthConnectActivity::class.java)
                Entry.OUTLETS -> VitaBridgeDataOutletsActivity.createIntent(context)
                Entry.JSONL -> VitaBridgeDataOutletsActivity.createIntent(context, VitaBridgeDataOutletsActivity.SECTION_FILE)
                Entry.WEBHOOK -> VitaBridgeDataOutletsActivity.createIntent(context, VitaBridgeDataOutletsActivity.SECTION_WEBHOOK)
                Entry.BACKUP -> Intent(context, DataManagementActivity::class.java)
                Entry.VENDOR_MIGRATION -> VitaBridgeVendorMigrationActivity.createIntent(context)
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
                Entry.NAVIGATION_APPS -> Intent(context, SettingsActivity::class.java).apply {
                    putExtra(AbstractSettingsActivityV2.EXTRA_PREF_SCREEN, "navigation_settings")
                }
                Entry.OPENTRACKS -> Intent(context, SettingsActivity::class.java).apply {
                    putExtra(AbstractSettingsActivityV2.EXTRA_PREF_SCREEN, "pref_screen_external_integrations")
                    putExtra(AbstractSettingsActivityV2.EXTRA_PREF_HIGHLIGHT, "opentracks_packagename")
                    putExtra(SettingsActivity.EXTRA_OPEN_TRACKS_ONLY, true)
                }
                Entry.SLEEP_AS_ANDROID -> Intent(context, SleepAsAndroidPreferencesActivity::class.java)
                Entry.CHARTS_SETTINGS -> Intent(context, ChartsPreferencesActivity::class.java)
                Entry.MAPS_SETTINGS -> Intent(context, MapsSettingsActivity::class.java)
                Entry.ELEVATION_SETTINGS -> Intent(context, ElevationSettingsActivity::class.java)
                Entry.DIAGNOSTICS -> VitaBridgeSettingsGroupActivity.createIntent(context, MODE_DIAGNOSTICS)
                Entry.DIAGNOSTICS_FEEDBACK -> {
                    VitaBridgeDiagnosticsActivity.open(context, false, null, null, null)
                    return
                }
                Entry.DEBUG_CONSOLE -> Intent(context, DebugActivityV2::class.java)
                Entry.DISCOVERY_PAIRING -> Intent(context, DiscoveryPairingPreferenceActivity::class.java)
                Entry.DEVELOPER_OPTIONS -> Intent(context, SettingsActivity::class.java).apply {
                    putExtra(AbstractSettingsActivityV2.EXTRA_PREF_SCREEN, "pref_key_development")
                }
                Entry.ABOUT -> Intent(context, VitaBridgeAboutActivity::class.java)
                Entry.FAQ -> Intent(context, VitaBridgeFaqActivity::class.java)
                Entry.SUPPORTED_DEVICES -> Intent(context, VitaBridgeSupportedDevicesActivity::class.java)
                Entry.BLUETOOTH_RECONNECT,
                Entry.WEATHER_AUTO, Entry.WEATHER_LOCATION, Entry.WEATHER_INTERVAL, Entry.WEATHER_REFRESH,
                Entry.THEME, Entry.LANGUAGE, Entry.UNITS, Entry.SCREENSHOTS,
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
