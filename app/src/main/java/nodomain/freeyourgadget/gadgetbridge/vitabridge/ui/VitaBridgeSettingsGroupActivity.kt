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

import android.Manifest
import android.app.TimePickerDialog
import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.location.Location
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractSettingsActivityV2
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.activities.DataManagementActivity
import nodomain.freeyourgadget.gadgetbridge.activities.NotificationManagementActivity
import nodomain.freeyourgadget.gadgetbridge.activities.SettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.SleepAsAndroidPreferencesActivity
import nodomain.freeyourgadget.gadgetbridge.activities.automations.AutomationsSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.charts.ChartsPreferencesActivity
import nodomain.freeyourgadget.gadgetbridge.activities.debug.DebugActivityV2
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.discovery.DiscoveryPairingPreferenceActivity
import nodomain.freeyourgadget.gadgetbridge.activities.elevation.ElevationSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.maps.MapsSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.notifications.apps.NotificationAppListActivity
import nodomain.freeyourgadget.gadgetbridge.activities.quicksettings.QuickSettingsPreferencesActivity
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.AccentColor
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.AppTheme
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.ThemeEntryPoint
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.ThemeSettingsDataSource
import nodomain.freeyourgadget.gadgetbridge.util.ui.swatch
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ScalePowerMode
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeLocationHelper
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWeatherPolicy
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWeatherWorker
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScalePowerManager

/**
 * Clean VitaBridge-styled grouped settings hub ensuring every P4 settings entry
 * opens content 100% consistent with its title and plain-language description.
 */
class VitaBridgeSettingsGroupActivity : AppCompatActivity() {

    private lateinit var contentBox: LinearLayout
    private lateinit var page: VitaBridgeSettingsPage
    private var mode: String = MODE_NOTIFICATIONS
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(this)
    private var locating = false
    private var refreshWeatherAfterLocation = false
    private var coordinatesStatus: TextView? = null
    private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (VitaBridgeLocationHelper.hasLocationPermission(this)) fetchCoordinates()
        else {
            if (refreshWeatherAfterLocation) {
                refreshWeatherAfterLocation = false
                refreshWeather()
            } else {
                Toast.makeText(this, getString(R.string.vb_ui_s_4c9ddd58), Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)

        mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_NOTIFICATIONS
        page = VitaBridgeSettingsPage(this, titleForMode(mode))
        contentBox = page.content
    }

    override fun onResume() {
        super.onResume()
        renderMode()
    }

    private fun renderMode() {
        contentBox.removeAllViews()
        when (mode) {
            MODE_NOTIFICATIONS -> renderNotifications()
            MODE_APPEARANCE -> renderAppearance()
            MODE_THEME -> renderTheme()
            MODE_LANGUAGE_UNITS -> renderLanguageUnits()
            MODE_CONNECTION -> renderConnection()
            MODE_SCALE_POWER -> renderScalePower()
            MODE_DATA_BACKUP -> renderDataBackup()
            MODE_OTHER -> renderOther()
            MODE_DEVELOPER -> renderDeveloper()
        }
        VitaBridgeUiMode.disableClippingRecursively(contentBox)
    }

    private fun renderNotifications() {
        val prefs = PreferenceManager.getDefaultSharedPreferences(this)

        // Top primary entry: App whitelist / filter list
        addSectionTitle(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_6bb9e247))
        addActionCard(
            listOf(
                ActionRow(
                    title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_13a89c62),
                    subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_6899410e)
                ) { startActivity(Intent(this, NotificationAppListActivity::class.java)) }
            )
        )

        // High-frequency global rules directly accessible on the same screen
        val pushWhenScreenOn = prefs.getBoolean("notifications_generic_whenscreenon", false)
        val callsEnabled = prefs.getString("notification_mode_calls", "always") != "never"
        val voipCalls = prefs.getBoolean("notification_support_voip_calls", false)
        val quietHoursEnabled = prefs.getBoolean("notification_times_enabled", false)
        val startStr = prefs.getString("notification_times_start", "08:00") ?: "08:00"
        val endStr = prefs.getString("notification_times_end", "22:00") ?: "22:00"

        val notifCard = page.section(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_8af2f308))
        page.toggle(notifCard, this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_f280e8be), !pushWhenScreenOn, this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_5c4bc9b8)) { checked ->
            prefs.edit { putBoolean("notifications_generic_whenscreenon", !checked) }
        }
        page.divider(notifCard)
        page.toggle(notifCard, this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_60e09e76), callsEnabled, this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_2eec5887)) { checked ->
            prefs.edit { putString("notification_mode_calls", if (checked) "always" else "never") }
        }
        page.divider(notifCard)
        page.toggle(notifCard, this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_3cfaf2d1), voipCalls, this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_0e4bbfd7)) { checked ->
            prefs.edit { putBoolean("notification_support_voip_calls", checked) }
        }
        page.divider(notifCard)
        page.toggle(notifCard, this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_2e59b525), quietHoursEnabled, this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_35a3129f)) { checked ->
            prefs.edit { putBoolean("notification_times_enabled", checked) }
            renderMode()
        }
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val timeBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            alpha = if (quietHoursEnabled) 1f else 0.45f
            setPadding(dp(16), dp(2), dp(16), dp(14))
        }
        fun parseHHmm(raw: String, defH: Int, defM: Int): Pair<Int, Int> {
            val parts = raw.split(":")
            val h = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: defH
            val m = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: defM
            return h to m
        }
        fun timePill(label: String, value: String, onClick: () -> Unit): TextView = TextView(this).apply {
            text = "$label  $value"
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_ink))
            setBackgroundResource(R.drawable.vb_bg_pill_sunk)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            isClickable = true
            isFocusable = true
            VitaBridgeUiMode.applyRippleForeground(this, 18)
            setOnClickListener { onClick() }
        }
        val startPill = timePill(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_e8868af6), startStr) {
            val (h, m) = parseHHmm(startStr, 8, 0)
            TimePickerDialog(this, { _, nh, nm ->
                val formatted = String.format(java.util.Locale.US, "%02d:%02d", nh, nm)
                prefs.edit {
                    putBoolean("notification_times_enabled", true)
                    putString("notification_times_start", formatted)
                }
                renderMode()
            }, h, m, true).apply { setTitle(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_668822a2)) }.show()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            }
        }
        val endPill = timePill(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_a0bb9f49), endStr) {
            val (h, m) = parseHHmm(endStr, 22, 0)
            TimePickerDialog(this, { _, nh, nm ->
                val formatted = String.format(java.util.Locale.US, "%02d:%02d", nh, nm)
                prefs.edit {
                    putBoolean("notification_times_enabled", true)
                    putString("notification_times_end", formatted)
                }
                renderMode()
            }, h, m, true).apply { setTitle(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_6438a97e)) }.show()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        timeBar.addView(startPill)
        timeBar.addView(endPill)
        notifCard.addView(timeBar)

        addSectionTitle(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_ce31fffc))
        addActionCard(
            listOf(
                ActionRow(
                    title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_4e556071),
                    subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_da19fd90)
                ) { startActivity(Intent(this, NotificationManagementActivity::class.java)) }
            )
        )
    }

    private fun renderAppearance() {
        addSectionTitle(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_a1d84edf))
        addActionCard(
            listOf(
                ActionRow(
                    title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_7f3d667a),
                    subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_f77f5850)
                ) { startActivity(createIntent(this, MODE_THEME)) },
                ActionRow(
                    title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_2e8f1ac5),
                    subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_8572b96f)
                ) { startActivity(createIntent(this, MODE_LANGUAGE_UNITS)) }
            )
        )
    }

    private fun renderTheme() {
        val repository = ThemeEntryPoint.themeRepository(this)
        val selectedTheme = repository.getSelectedTheme()
        val dynamic = repository.areDynamicColorsEnabled()
        val dark = page.isDark

        val modeCard = page.section(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_b8325f05))
        val segments = LinearLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(page.dp(16), page.dp(14), page.dp(16), page.dp(12)) }
            setBackgroundResource(R.drawable.vb_bg_pill_sunk)
            setPadding(page.dp(3), page.dp(3), page.dp(3), page.dp(3))
        }
        val staticSelection = if (dynamic) AppTheme.SYSTEM else selectedTheme
        val modes = listOf(AppTheme.SYSTEM to this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_f4bbd91f), AppTheme.LIGHT to this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_80ec9e2b), AppTheme.DARK to this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_30b2c979))
        modes.forEach { (theme, name) ->
            val selected = staticSelection == theme
            segments.addView(page.pill(name, primary = false) {
                if (!selected) repository.setSelectedTheme(theme)
            }.apply {
                isSelected = selected
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setPadding(page.dp(4), 0, page.dp(4), 0)
                if (selected) setBackgroundResource(R.drawable.vb_bg_pill_teal_tint)
            })
        }
        modeCard.addView(segments)
        page.divider(modeCard)
        val themePrefs = ThemeSettingsDataSource(prefs)
        val amoledAvailable = dynamic || staticSelection != AppTheme.LIGHT
        val amoledSwitch = page.toggle(
            modeCard,
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_33ff1d3a),
            themePrefs.isAmoledBlack(),
            if (amoledAvailable) this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_e924e312) else this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_7b681e76)
        ) {
            prefs.edit { putBoolean(ThemeSettingsDataSource.PREF_AMOLED_BLACK, it) }
        }
        if (!amoledAvailable) {
            amoledSwitch.isEnabled = false
            (amoledSwitch.parent as? View)?.alpha = 0.45f
        }

        val colorCard = page.section(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_362ec039))
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            page.toggle(colorCard, this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_50acdb55), dynamic, this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_bacbbddd)) { enabled ->
                if (enabled) {
                    prefs.edit { putString(PREF_STATIC_THEME, staticSelection.value) }
                    repository.setSelectedTheme(AppTheme.DYNAMIC)
                } else {
                    val staticTheme = AppTheme.fromValue(prefs.getString(PREF_STATIC_THEME, null))
                    repository.setSelectedTheme(if (staticTheme == AppTheme.DYNAMIC) AppTheme.SYSTEM else staticTheme)
                }
            }
            page.divider(colorCard)
        }
        val accent = repository.getAccentColor()
        val allColors = page.pill(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_08c86780), primary = false) {
            VitaBridgeAccentColorSheet.show(this, dark, accent) { repository.setAccentColor(it) }
        }.apply {
            isEnabled = !dynamic
            alpha = if (dynamic) 0.45f else 1f
        }
        val accentSummary = if (dynamic) this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_624050fd) else VitaBridgeAccentColorSheet.labelFor(accent)
        page.row(colorCard, this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_6f67371e), accentSummary, allColors)
        addAccentSwatches(colorCard, accent, dark, dynamic) { repository.setAccentColor(it) }

        val displayCard = page.section(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_735a46c3))
        page.toggle(displayCard, this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_dac7ef91), repository.areContrastingSurfacesEnabled(dark), this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_54df3576)) {
            repository.setContrastingSurfacesEnabled(it)
        }
        page.divider(displayCard)
        page.toggle(displayCard, this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_94f1af04), prefs.getBoolean(GBPrefs.BLOCK_SCREENSHOTS, false), this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_bf33bd3f)) {
            prefs.edit { putBoolean(GBPrefs.BLOCK_SCREENSHOTS, it) }
            val flag = WindowManager.LayoutParams.FLAG_SECURE
            if (it) window.addFlags(flag) else window.clearFlags(flag)
        }
    }

    private fun addAccentSwatches(
        card: LinearLayout,
        selected: AccentColor,
        dark: Boolean,
        disabled: Boolean,
        onSelect: (AccentColor) -> Unit
    ) {
        val colors = listOf(
            AccentColor.BLUE to this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_465b3847), AccentColor.CYAN to this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_5e56ce56), AccentColor.GREEN to this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_9cef3902),
            AccentColor.AMBER to this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_42ab490a), AccentColor.ORANGE to this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_0f0db6f7), AccentColor.RED to this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_120f2383)
        )
        val strip = LinearLayout(this).apply { gravity = Gravity.CENTER }
        colors.forEach { (accent, label) ->
            val visibleColor = if (accent == AccentColor.BLUE) page.color(R.color.vb_teal) else accent.swatch(dark)
            strip.addView(FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(page.dp(48), page.dp(48))
                contentDescription = label
                setOnClickListener { onSelect(accent) }
                isEnabled = !disabled
                isFocusable = !disabled
                isSelected = accent == selected
                alpha = if (disabled) 0.45f else 1f
                addView(View(this@VitaBridgeSettingsGroupActivity).apply {
                    layoutParams = FrameLayout.LayoutParams(page.dp(34), page.dp(34), Gravity.CENTER)
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        if (accent == selected) {
                            setColor(page.color(R.color.vb_sheet))
                            setStroke(page.dp(2), page.color(R.color.vb_ink))
                        } else {
                            setColor(visibleColor)
                        }
                    }
                })
                if (accent == selected) addView(View(this@VitaBridgeSettingsGroupActivity).apply {
                    layoutParams = FrameLayout.LayoutParams(page.dp(26), page.dp(26), Gravity.CENTER)
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(visibleColor)
                    }
                })
            })
        }
        card.addView(HorizontalScrollView(this).apply {
            isFillViewport = true
            isHorizontalScrollBarEnabled = false
            setPadding(page.dp(12), 0, page.dp(12), page.dp(8))
            addView(strip)
        })
    }

    private fun renderLanguageUnits() {
        val languages = page.section(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_cd99b225))
        addChoice(languages, this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_00550213), SettingsActivity.PREF_LANGUAGE, "default",
            R.array.pref_language_options, R.array.pref_language_values) { language ->
            GBApplication.setLanguage(language)
            AndroidUtils.setLanguage(this, GBApplication.getLanguage())
            GBApplication.deviceService().onSendConfiguration(SettingsActivity.PREF_LANGUAGE)
            recreate()
        }

        val units = page.section(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_b310a970))
        addUnit(units, this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_c56afacf), SettingsActivity.PREF_UNIT_DISTANCE, "metric",
            R.array.pref_entries_unit_system, R.array.pref_values_unit_system)
        page.divider(units)
        addUnit(units, this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_38161bc2), SettingsActivity.PREF_UNIT_WEIGHT, "kilogram",
            R.array.weight_scale_units, R.array.weight_scale_values, setOf("kilogram", "pound"))
        page.divider(units)
        addUnit(units, this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_1afffb44), SettingsActivity.PREF_UNIT_TEMPERATURE, "celsius",
            R.array.temperature_scales, R.array.temperature_scales_values)

        val location = page.section(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_914c8971))
        page.toggle(location, this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_44ea2ece), prefs.getBoolean(PREF_AUTO_LOCATION, false), this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_215f712a)) {
            prefs.edit { putBoolean(PREF_AUTO_LOCATION, it) }
            if (it) requestCoordinates()
        }
        page.divider(location)
        coordinatesStatus = page.row(location, this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_fd1b64db), coordinateSummary()) { chooseCoordinates() }

        val weather = page.section("天气")
        page.toggle(weather, "内置天气自动推送", prefs.getBoolean(VitaBridgeWeatherWorker.ENABLED, false),
            "向 Open-Meteo 请求当前位置的天气，23:00–06:30 暂停自动推送") {
            prefs.edit { putBoolean(VitaBridgeWeatherWorker.ENABLED, it) }
            VitaBridgeWeatherWorker.schedule(this)
        }
        page.divider(weather)
        page.row(weather, "推送间隔", "${VitaBridgeWeatherPolicy.getIntervalMinutes(this) / 60} 小时") {
            val choices = intArrayOf(60, 120, 240)
            MaterialAlertDialogBuilder(this)
                .setTitle("推送间隔")
                .setSingleChoiceItems(arrayOf("1 小时", "2 小时", "4 小时"),
                    choices.indexOf(VitaBridgeWeatherPolicy.getIntervalMinutes(this))) { dialog, index ->
                    prefs.edit { putInt(VitaBridgeWeatherPolicy.PREF_WEATHER_INTERVAL_MIN, choices[index]) }
                    VitaBridgeWeatherWorker.schedule(this)
                    dialog.dismiss()
                    renderMode()
                }.show()
        }
        page.divider(weather)
        val (lastPush, city) = VitaBridgeWeatherPolicy.getLastPushSummary(this)
        val last = if (lastPush > 0) {
            "${city.orEmpty()} · ${android.text.format.DateFormat.getDateFormat(this).format(java.util.Date(lastPush))} " +
                android.text.format.DateFormat.getTimeFormat(this).format(java.util.Date(lastPush))
        } else "尚未更新天气"
        page.row(weather, "立即刷新天气", last) {
            if (!locating) {
                refreshWeatherAfterLocation = true
                requestCoordinates()
            }
        }
    }

    private fun refreshWeather() {
        lifecycleScope.launch {
            val success = VitaBridgeWeatherWorker.refresh(applicationContext, VitaBridgeWeatherPolicy.Trigger.MANUAL_REFRESH)
            Toast.makeText(this@VitaBridgeSettingsGroupActivity,
                if (success) "天气已更新" else "无法更新天气，请检查网络和位置设置", Toast.LENGTH_SHORT).show()
            renderMode()
        }
    }

    private fun addUnit(
        card: LinearLayout, title: String, key: String, default: String, labels: Int, values: Int,
        visibleValues: Set<String>? = null
    ) {
        addChoice(card, title, key, default, labels, values, visibleValues) {
            GBApplication.deviceService().onSendConfiguration(key)
        }
    }

    private fun addChoice(
        card: LinearLayout, title: String, key: String, default: String, labels: Int, values: Int,
        visibleValues: Set<String>? = null, onChange: (String) -> Unit
    ) {
        val entries = resources.getStringArray(values).zip(resources.getStringArray(labels)).toMap()
        val options = entries.filterKeys { visibleValues == null || it in visibleValues }.toList()
        var selected = prefs.getString(key, default)?.takeIf(entries::containsKey) ?: default
        var subtitle: TextView? = null
        subtitle = page.row(card, title, entries.getValue(selected)) {
            MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setSingleChoiceItems(options.map { it.second }.toTypedArray(), options.indexOfFirst { it.first == selected }) {
                    dialog, index ->
                    dialog.dismiss()
                    val (value, label) = options[index]
                    if (value != selected) {
                        prefs.edit { putString(key, value) }
                        selected = value
                        subtitle?.text = label
                        onChange(value)
                    }
                }
                .setNegativeButton(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_4d0b4688), null)
                .show()
        }
    }

    private fun coordinateSummary(): String {
        if (locating) return this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_1d6a3bfa)
        val latitude = prefs.getString(PREF_LATITUDE, null)
        val longitude = prefs.getString(PREF_LONGITUDE, null)
        return if (latitude.isNullOrBlank() || longitude.isNullOrBlank() || (latitude == "0" && longitude == "0")) {
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_dca61f3c)
        } else {
            "$latitude, $longitude"
        }
    }

    private fun chooseCoordinates() {
        if (locating) return
        MaterialAlertDialogBuilder(this)
            .setTitle(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_fd1b64db))
            .setItems(arrayOf(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_c51e7413), this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_b3421759))) { _, index ->
                if (index == 0) requestCoordinates() else editCoordinates()
            }
            .setNegativeButton(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_4d0b4688), null)
            .show()
    }

    private fun requestCoordinates() {
        if (VitaBridgeLocationHelper.hasLocationPermission(this)) fetchCoordinates()
        else locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
    }

    private fun fetchCoordinates() {
        if (locating) return
        locating = true
        coordinatesStatus?.text = coordinateSummary()
        VitaBridgeLocationHelper.requestFreshLocation(applicationContext, object : VitaBridgeLocationHelper.Callback {
            override fun onLocationAcquired(location: Location) {
                if (isFinishing || isDestroyed) return
                VitaBridgeLocationHelper.persistCoordinates(location)
                locating = false
                coordinatesStatus?.text = coordinateSummary()
                if (refreshWeatherAfterLocation) {
                    refreshWeatherAfterLocation = false
                    refreshWeather()
                } else {
                    VitaBridgeWeatherWorker.enqueue(this@VitaBridgeSettingsGroupActivity, VitaBridgeWeatherPolicy.Trigger.SCHEDULED_POLL)
                }
            }

            override fun onLocationFailed(reason: String) {
                if (isFinishing || isDestroyed) return
                locating = false
                coordinatesStatus?.text = coordinateSummary()
                if (refreshWeatherAfterLocation) {
                    refreshWeatherAfterLocation = false
                    refreshWeather()
                } else {
                    Toast.makeText(this@VitaBridgeSettingsGroupActivity, reason, Toast.LENGTH_SHORT).show()
                }
            }
        })
    }

    private fun editCoordinates() {
        val inputs = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(page.dp(24), 0, page.dp(24), 0)
        }
        fun field(label: String, key: String) = EditText(this).apply {
            hint = label
            contentDescription = label
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL or InputType.TYPE_NUMBER_FLAG_SIGNED
            setText(prefs.getString(key, null))
            inputs.addView(this)
        }
        val latitude = field(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_7e9f7787), PREF_LATITUDE)
        val longitude = field(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_7cfa2fed), PREF_LONGITUDE)
        val dialog = MaterialAlertDialogBuilder(this).setTitle(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_b3421759)).setView(inputs)
            .setNegativeButton(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_4d0b4688), null).setPositiveButton(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_fadf24db), null).show()
        dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val lat = latitude.text.toString().trim().replace(',', '.').toDoubleOrNull()
            val lon = longitude.text.toString().trim().replace(',', '.').toDoubleOrNull()
            if (lat == null || lat !in -90.0..90.0) {
                latitude.error = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_1dbc7aa2)
            } else if (lon == null || lon !in -180.0..180.0) {
                longitude.error = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_c2d5df8c)
            } else {
                prefs.edit {
                    putString(PREF_LATITUDE, lat.toString())
                    putString(PREF_LONGITUDE, lon.toString())
                    putLong(VitaBridgeWeatherPolicy.PREF_LAST_LOC_MS, System.currentTimeMillis())
                }
                coordinatesStatus?.text = coordinateSummary()
                VitaBridgeWeatherWorker.enqueue(this, VitaBridgeWeatherPolicy.Trigger.CITY_CHANGED)
                dialog.dismiss()
            }
        }
    }

    private fun renderConnection() {
        val prefs = PreferenceManager.getDefaultSharedPreferences(this)

        addSectionTitle(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_46b95e64))
        addSwitchCard(
            listOf(
                SwitchRow(
                    title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_a0de79d8),
                    subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_a470be50),
                    checked = prefs.getBoolean("general_autostartonboot", true)
                ) { checked ->
                    prefs.edit { putBoolean("general_autostartonboot", checked) }
                },
                SwitchRow(
                    title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_fa61b6f6),
                    subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_bdb2a616),
                    checked = prefs.getBoolean("general_autoconnectonbluetooth", false)
                ) { checked ->
                    prefs.edit { putBoolean("general_autoconnectonbluetooth", checked) }
                },
                SwitchRow(
                    title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_e622f84e),
                    subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_3f4b182c),
                    checked = prefs.getBoolean("datetime_synconconnect", true)
                ) { checked ->
                    prefs.edit { putBoolean("datetime_synconconnect", checked) }
                }
            )
        )

        // Core selling point: Scale power-saving & reconnect strategy
        addSectionTitle(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_83529b5d))
        val policy = VitaBridgeScalePowerManager.loadPolicy(this)
        val scales = GBApplication.app().deviceManager.devices.filter { dev ->
            runCatching { dev.deviceCoordinator.getDeviceKind(dev) }.getOrNull() == DeviceCoordinator.DeviceKind.SCALE
        }
        val scaleTitle = if (scales.size == 1) {
            "${scales[0].aliasOrName} · 省电与唤醒策略"
        } else {
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_cf1bce15)
        }
        val scaleStatus = VitaBridgeScalePowerManager.formatShortStatus(
            policy,
            scales.any { VitaBridgeScalePowerManager.isTemporarilyAwake(it.address.orEmpty()) }
        )
        val sleepDesc = when {
            policy.mode == ScalePowerMode.ALWAYS_LISTEN -> this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_98f4a064)
            policy.sleepAfterWeigh -> "称重 ${policy.sleepDelaySeconds} 秒后自动休眠"
            else -> this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_f25b9a5f)
        }
        addActionCard(
            listOf(
                ActionRow(
                    title = scaleTitle,
                    subtitle = "$scaleStatus · $sleepDesc"
                ) {
                    startActivity(createIntent(this, MODE_SCALE_POWER))
                },
                ActionRow(
                    title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_5ae09ffd),
                    subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_c62521b5)
                ) { startActivity(Intent(this, VitaBridgeDataOutletsActivity::class.java)) }
            )
        )
    }

    private fun renderScalePower() {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val policy = VitaBridgeScalePowerManager.loadPolicy(this)
        val scales = GBApplication.app().deviceManager.devices.filter { dev ->
            runCatching { dev.deviceCoordinator.getDeviceKind(dev) }.getOrNull() == DeviceCoordinator.DeviceKind.SCALE
        }
        val anyAwake = scales.any { VitaBridgeScalePowerManager.isTemporarilyAwake(it.address.orEmpty()) }

        // Top summary & instant wake card
        val heroCard = MaterialCardView(this).apply {
            radius = dp(20).toFloat()
            cardElevation = dp(2).toFloat()
            setCardBackgroundColor(ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_sheet))
            strokeWidth = 0
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        val heroInner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
        }
        heroInner.addView(
            TextView(this).apply {
                text = if (scales.isEmpty()) this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_f56b4b2d) else scales.joinToString(" / ") { it.aliasOrName }
                textSize = 17f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_ink))
            }
        )
        heroInner.addView(
            TextView(this).apply {
                val modeDesc = VitaBridgeScalePowerManager.formatShortStatus(policy, anyAwake)
                val sleepDesc = if (policy.sleepAfterWeigh && policy.mode != ScalePowerMode.ALWAYS_LISTEN) {
                    "称重完成 ${policy.sleepDelaySeconds} 秒后自动断开休眠"
                } else if (policy.mode == ScalePowerMode.ALWAYS_LISTEN) {
                    this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_2fabace1)
                } else {
                    this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_e910e7cf)
                }
                text = "当前生效：$modeDesc\n$sleepDesc"
                textSize = 12.5f
                setTextColor(ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_ink2))
                setPadding(0, dp(5), 0, dp(14))
            }
        )
        val wakeBtn = TextView(this).apply {
            text = if (policy.mode == ScalePowerMode.ALWAYS_LISTEN) {
                if (anyAwake) this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_c66442a8) else this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_2d3cf304)
            } else if (anyAwake) {
                this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_352b1da2)
            } else {
                this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_5998849a)
            }
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            val isOutlined = policy.mode == ScalePowerMode.ALWAYS_LISTEN && !anyAwake
            setTextColor(
                if (isOutlined) ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_ink)
                else android.graphics.Color.rgb(15, 34, 48)
            )
            gravity = Gravity.CENTER
            setBackgroundResource(
                if (isOutlined) R.drawable.vb_bg_pill_sunk_outline else R.drawable.vb_bg_pill_teal_solid
            )
            setPadding(dp(16), dp(10), dp(16), dp(10))
            isClickable = true
            isFocusable = true
            VitaBridgeUiMode.applyRippleForeground(this, 20)
            setOnClickListener {
                if (scales.isEmpty()) {
                    GB.toast(this@VitaBridgeSettingsGroupActivity, this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_15435995), Toast.LENGTH_SHORT, GB.INFO)
                    return@setOnClickListener
                }
                scales.forEach { scale ->
                    VitaBridgeScalePowerManager.triggerTemporaryWake(this@VitaBridgeSettingsGroupActivity, scale)
                }
                GB.toast(
                    this@VitaBridgeSettingsGroupActivity,
                    if (policy.mode == ScalePowerMode.ALWAYS_LISTEN) this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_668e334a) else this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_64415fab),
                    Toast.LENGTH_SHORT,
                    GB.INFO
                )
                renderMode()
            }
        }
        heroInner.addView(wakeBtn)
        heroCard.addView(heroInner)
        contentBox.addView(heroCard)

        // Mode radio card: auto-wake is the recommended default; wake-driven modes below are
        // advanced power-saving strategies.
        addSectionTitle(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_420db60c))
        addRadioCard(
            options = listOf(
                RadioOption(
                    title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_e05d8289),
                    subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_e25493db),
                    selected = policy.mode == ScalePowerMode.ALWAYS_LISTEN
                ) {
                    VitaBridgeScalePowerManager.savePolicy(this, policy.copy(mode = ScalePowerMode.ALWAYS_LISTEN))
                    scales.forEach { runCatching { GBApplication.deviceService(it).connect() } }
                    renderMode()
                },
                RadioOption(
                    title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_ff2fb081),
                    subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_ec59aa08),
                    selected = policy.mode == ScalePowerMode.SCHEDULED_WINDOWS
                ) {
                    VitaBridgeScalePowerManager.savePolicy(this, policy.copy(mode = ScalePowerMode.SCHEDULED_WINDOWS))
                    renderMode()
                },
                RadioOption(
                    title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_76ca3f60),
                    subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_b25c3f3a),
                    selected = policy.mode == ScalePowerMode.MANUAL_WAKE
                ) {
                    VitaBridgeScalePowerManager.savePolicy(this, policy.copy(mode = ScalePowerMode.MANUAL_WAKE))
                    scales.forEach { runCatching { GBApplication.deviceService(it).disconnect() } }
                    renderMode()
                }
            )
        )

        // Scheduled window customization (visible when SCHEDULED_WINDOWS selected)
        if (policy.mode == ScalePowerMode.SCHEDULED_WINDOWS) {
            addSectionTitle(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_c5fe6dea))
            val morningRange = "${VitaBridgeScalePowerManager.formatMinute(policy.morningStartMinute)} – ${VitaBridgeScalePowerManager.formatMinute(policy.morningEndMinute)}"
            val eveningRange = "${VitaBridgeScalePowerManager.formatMinute(policy.eveningStartMinute)} – ${VitaBridgeScalePowerManager.formatMinute(policy.eveningEndMinute)}"
            addSwitchCard(
                listOf(
                    SwitchRow(
                        title = "早间称重时段（$morningRange）",
                        subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_b7a97293),
                        checked = policy.morningEnabled
                    ) { checked ->
                        VitaBridgeScalePowerManager.savePolicy(this, policy.copy(morningEnabled = checked))
                        renderMode()
                    },
                    SwitchRow(
                        title = "晚间称重时段（$eveningRange）",
                        subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_996c3293),
                        checked = policy.eveningEnabled
                    ) { checked ->
                        VitaBridgeScalePowerManager.savePolicy(this, policy.copy(eveningEnabled = checked))
                        renderMode()
                    }
                )
            )
            addActionCard(
                listOf(
                    ActionRow(
                        title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_53b5eb5e),
                        subtitle = "当前：$morningRange（依次选择开始与结束时间）"
                    ) {
                        pickTimeWindow(policy.morningStartMinute, policy.morningEndMinute) { startMin, endMin ->
                            VitaBridgeScalePowerManager.savePolicy(
                                this,
                                policy.copy(morningStartMinute = startMin, morningEndMinute = endMin)
                            )
                            renderMode()
                        }
                    },
                    ActionRow(
                        title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_8c50e372),
                        subtitle = "当前：$eveningRange（依次选择开始与结束时间）"
                    ) {
                        pickTimeWindow(policy.eveningStartMinute, policy.eveningEndMinute) { startMin, endMin ->
                            VitaBridgeScalePowerManager.savePolicy(
                                this,
                                policy.copy(eveningStartMinute = startMin, eveningEndMinute = endMin)
                            )
                            renderMode()
                        }
                    }
                )
            )
        }

        // Post-weighing sleep policy
        if (policy.mode != ScalePowerMode.ALWAYS_LISTEN) {
            addSectionTitle(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_76edd0a4))
            addSwitchCard(
                listOf(
                    SwitchRow(
                        title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_683317c6),
                        subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_eb88019a),
                        checked = policy.sleepAfterWeigh
                    ) { checked ->
                        VitaBridgeScalePowerManager.savePolicy(this, policy.copy(sleepAfterWeigh = checked))
                        renderMode()
                    }
                )
            )
            if (policy.sleepAfterWeigh) {
                val delayChoices = listOf(10, 15, 30, 60)
                addActionCard(
                    listOf(
                        ActionRow(
                            title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_228d4591),
                            subtitle = "当前：${policy.sleepDelaySeconds} 秒（预留体脂测量时间，点击切换）"
                        ) {
                            val nextIdx = (delayChoices.indexOf(policy.sleepDelaySeconds) + 1) % delayChoices.size
                            VitaBridgeScalePowerManager.savePolicy(
                                this,
                                policy.copy(sleepDelaySeconds = delayChoices[nextIdx])
                            )
                            renderMode()
                        }
                    )
                )
            }
        }

        // Hardware settings shortcut
        if (scales.isNotEmpty()) {
            addSectionTitle(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_0f1b84d1))
            addActionCard(
                scales.map { scale ->
                    ActionRow(
                        title = "${scale.aliasOrName} · 设备专属选项",
                        subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_962b2191)
                    ) { DeviceSettingsActivity.start(this, scale) }
                }
            )
        }
    }

    private fun pickTimeWindow(
        initialStartMin: Int,
        initialEndMin: Int,
        onPicked: (Int, Int) -> Unit
    ) {
        TimePickerDialog(
            this,
            { _, startH, startM ->
                val newStart = startH * 60 + startM
                TimePickerDialog(
                    this,
                    { _, endH, endM ->
                        val newEnd = endH * 60 + endM
                        onPicked(newStart, newEnd)
                    },
                    initialEndMin / 60,
                    initialEndMin % 60,
                    true
                ).apply { setTitle(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_6438a97e)) }.show()
            },
            initialStartMin / 60,
            initialStartMin % 60,
            true
        ).apply { setTitle(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_668822a2)) }.show()
    }

    private fun addRadioCard(options: List<RadioOption>) {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val card = MaterialCardView(this).apply {
            radius = dp(20).toFloat()
            cardElevation = dp(2).toFloat()
            setCardBackgroundColor(ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_sheet))
            strokeWidth = 0
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        options.forEachIndexed { idx, opt ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                VitaBridgeUiMode.applyRippleForeground(this)
                setPadding(dp(16), dp(14), dp(16), dp(14))
                setOnClickListener { opt.onSelect() }
            }
            val dotOuter = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(12) }
                setBackgroundResource(
                    if (opt.selected) R.drawable.vb_bg_pill_teal_solid else R.drawable.vb_bg_pill_sunk_outline
                )
                if (opt.selected) {
                    addView(
                        View(this@VitaBridgeSettingsGroupActivity).apply {
                            layoutParams = FrameLayout.LayoutParams(dp(8), dp(8), Gravity.CENTER)
                            setBackgroundResource(R.drawable.vb_bg_dot)
                            background?.mutate()?.setTint(android.graphics.Color.WHITE)
                        }
                    )
                }
            }
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(
                TextView(this).apply {
                    text = opt.title
                    textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(
                        ContextCompat.getColor(
                            this@VitaBridgeSettingsGroupActivity,
                            if (opt.selected) R.color.vb_teal_ink else R.color.vb_ink
                        )
                    )
                }
            )
            col.addView(
                TextView(this).apply {
                    text = opt.subtitle
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_ink3))
                    setPadding(0, dp(2), 0, 0)
                }
            )
            item.addView(dotOuter)
            item.addView(col)
            box.addView(item)
            if (idx < options.lastIndex) {
                box.addView(
                    View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                            marginStart = dp(48)
                            marginEnd = dp(16)
                        }
                        setBackgroundColor(ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_hair))
                    }
                )
            }
        }
        card.addView(box)
        contentBox.addView(card)
    }

    private fun renderDataBackup() {
        addSectionTitle(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_fdab5c08))
        addActionCard(
            listOf(
                ActionRow(
                    title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_0f08e2a7),
                    subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_8c5d6617)
                ) { startActivity(Intent(this, DataManagementActivity::class.java)) },
                ActionRow(
                    title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_5ad2c9cb),
                    subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_9b7b73e0)
                ) { startActivity(Intent(this, AutomationsSettingsActivity::class.java)) }
            )
        )
    }

    private fun renderOther() {
        addSectionTitle(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_8bd5dfbc))
        addActionCard(
            listOf(
                ActionRow(
                    title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_c63ea434),
                    subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_03961319)
                ) { startActivity(Intent(this, ChartsPreferencesActivity::class.java)) },
                ActionRow(
                    title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_f1b3535d),
                    subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_369f5860)
                ) { startActivity(Intent(this, MapsSettingsActivity::class.java)) },
                ActionRow(
                    title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_7e66723e),
                    subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_6ccb02fa)
                ) { startActivity(Intent(this, ElevationSettingsActivity::class.java)) }
            )
        )

        addSectionTitle(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_0ed5b14d))
        addActionCard(
            listOf(
                ActionRow(
                    title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_76aaed91),
                    subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_2e6ebb58)
                ) { openSettingsScreen("pref_screen_external_integrations") },
                ActionRow(
                    title = "Sleep as Android",
                    subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_f7a5881b)
                ) { startActivity(Intent(this, SleepAsAndroidPreferencesActivity::class.java)) },
                ActionRow(
                    title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_76881e45),
                    subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_467171fe)
                ) { startActivity(Intent(this, QuickSettingsPreferencesActivity::class.java)) }
            )
        )

        addSectionTitle(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_3595f6a7))
        addActionCard(
            listOf(
                ActionRow(
                    title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_8bd5c789),
                    subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_44e3d9c4)
                ) { startActivity(Intent(this, VitaBridgeSupportedDevicesActivity::class.java)) },
                ActionRow(
                    title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_45a0172d),
                    subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_577d6ee0)
                ) { startActivity(Intent(this, VitaBridgeFaqActivity::class.java)) },
                ActionRow(
                    title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_bfc5a1a0),
                    subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_84af9707)
                ) {
                    val intent = Intent(this, SettingsActivity::class.java).apply {
                        putExtra(VitaBridgeUiMode.EXTRA_OPEN_SEARCH, true)
                    }
                    startActivity(intent)
                }
            )
        )
    }

    private fun renderDeveloper() {
        addSectionTitle(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_85888b3b))
        addActionCard(
            listOf(
                ActionRow(
                    title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_b7e23ca4),
                    subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_dc1e7013)
                ) { startActivity(Intent(this, DebugActivityV2::class.java)) },
                ActionRow(
                    title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_40d4a5f9),
                    subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_62bbbfac)
                ) { startActivity(Intent(this, DiscoveryPairingPreferenceActivity::class.java)) },
                ActionRow(
                    title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_e719cfb1),
                    subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_5d91a360)
                ) { openSettingsScreen("pref_key_development") },
                ActionRow(
                    title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_e2174995),
                    subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_d5553ea4)
                ) { startActivity(Intent(this, SettingsActivity::class.java)) }
            )
        )
    }

    private fun openSettingsScreen(screenKey: String) {
        startActivity(
            Intent(this, SettingsActivity::class.java).apply {
                putExtra(AbstractSettingsActivityV2.EXTRA_PREF_SCREEN, screenKey)
            }
        )
    }

    private fun addSectionTitle(title: String) {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        contentBox.addView(
            TextView(this).apply {
                text = title
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_ink2))
                setPadding(dp(2), dp(14), 0, dp(8))
            }
        )
    }

    private fun addActionCard(rows: List<ActionRow>) {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val card = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
            radius = dp(20).toFloat()
            cardElevation = dp(2).toFloat()
            setCardBackgroundColor(ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_sheet))
            strokeWidth = 0
        }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        rows.forEachIndexed { idx, row ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                VitaBridgeUiMode.applyRippleForeground(this)
                setPadding(dp(16), dp(14), dp(14), dp(14))
                setOnClickListener { row.onClick() }
            }
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(10)
                }
            }
            col.addView(
                TextView(this).apply {
                    text = row.title
                    textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_ink))
                }
            )
            col.addView(
                TextView(this).apply {
                    text = row.subtitle
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_ink3))
                    setPadding(0, dp(3), 0, 0)
                }
            )
            item.addView(col)
            item.addView(
                ImageView(this).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(16), dp(16))
                    setImageResource(R.drawable.ic_vb_chev)
                    setColorFilter(ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_ink4))
                }
            )
            box.addView(item)
            if (idx < rows.lastIndex) {
                box.addView(
                    View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                            marginStart = dp(16)
                            marginEnd = dp(16)
                        }
                        setBackgroundColor(ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_hair))
                    }
                )
            }
        }
        card.addView(box)
        contentBox.addView(card)
    }

    private fun addSwitchCard(rows: List<SwitchRow>) {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val card = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(4) }
            radius = dp(20).toFloat()
            cardElevation = dp(2).toFloat()
            setCardBackgroundColor(ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_sheet))
            strokeWidth = 0
        }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        rows.forEachIndexed { idx, row ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16), dp(12), dp(14), dp(12))
            }
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(12)
                }
            }
            col.addView(
                TextView(this).apply {
                    text = row.title
                    textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_ink))
                }
            )
            col.addView(
                TextView(this).apply {
                    text = row.subtitle
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_ink3))
                    setPadding(0, dp(2), 0, 0)
                }
            )
            val sw = MaterialSwitch(this).apply {
                isChecked = row.checked
                setOnCheckedChangeListener { _, isChecked -> row.onToggle(isChecked) }
            }
            item.addView(col)
            item.addView(sw)
            box.addView(item)
            if (idx < rows.lastIndex) {
                box.addView(
                    View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                            marginStart = dp(16)
                            marginEnd = dp(16)
                        }
                        setBackgroundColor(ContextCompat.getColor(this@VitaBridgeSettingsGroupActivity, R.color.vb_hair))
                    }
                )
            }
        }
        card.addView(box)
        contentBox.addView(card)
    }

    private fun titleForMode(mode: String): String = when (mode) {
        MODE_NOTIFICATIONS -> this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_aab63612)
        MODE_APPEARANCE -> this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_29b208b6)
        MODE_THEME -> this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_ca708436)
        MODE_LANGUAGE_UNITS -> this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_e1fbe90d)
        MODE_CONNECTION -> this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_46b95e64)
        MODE_SCALE_POWER -> this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_cf1bce15)
        MODE_DATA_BACKUP -> this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_9199a160)
        MODE_OTHER -> this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_2d93308f)
        MODE_DEVELOPER -> this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_e3046cc9)
        else -> this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_7debf9cb)
    }

    private data class ActionRow(
        val title: String,
        val subtitle: String,
        val onClick: () -> Unit
    )

    private data class SwitchRow(
        val title: String,
        val subtitle: String,
        val checked: Boolean,
        val onToggle: (Boolean) -> Unit
    )

    private data class RadioOption(
        val title: String,
        val subtitle: String,
        val selected: Boolean,
        val onSelect: () -> Unit
    )

    companion object {
        private const val EXTRA_MODE = "vb_settings_group_mode"
        // The theme repository stores dynamic colors as a separate mode. Remember the mode to restore.
        private const val PREF_STATIC_THEME = "vitabridge_theme_before_dynamic"
        private const val PREF_AUTO_LOCATION = "use_updated_location_if_available"
        private const val PREF_LATITUDE = "location_latitude"
        private const val PREF_LONGITUDE = "location_longitude"
        const val MODE_NOTIFICATIONS = "notifications"
        const val MODE_APPEARANCE = "appearance"
        const val MODE_THEME = "theme"
        const val MODE_LANGUAGE_UNITS = "language_units"
        const val MODE_CONNECTION = "connection"
        const val MODE_SCALE_POWER = "scale_power"
        const val MODE_DATA_BACKUP = "data_backup"
        const val MODE_OTHER = "other"
        const val MODE_DEVELOPER = "developer"

        fun createIntent(context: Context, mode: String): Intent =
            Intent(context, VitaBridgeSettingsGroupActivity::class.java).apply {
                putExtra(EXTRA_MODE, mode)
            }
    }
}
