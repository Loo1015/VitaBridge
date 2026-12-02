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
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.view.doOnPreDraw
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.preference.PreferenceManager
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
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
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.externalevents.TimeChangeReceiver
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.AccentColor
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.AppTheme
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.ThemeEntryPoint
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.ThemeSettingsDataSource
import nodomain.freeyourgadget.gadgetbridge.util.ui.swatch
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ScalePowerMode
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ScalePowerPolicy
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeNotificationWatchdog
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsSearchIndex.Entry
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScalePowerManager
import java.util.Locale

/**
 * Clean VitaBridge-styled grouped settings hub ensuring every P4 settings entry
 * opens content 100% consistent with its title and plain-language description.
 */
class VitaBridgeSettingsGroupActivity : AppCompatActivity() {

    private lateinit var contentBox: LinearLayout
    private lateinit var page: VitaBridgeSettingsPage
    private var mode: String = MODE_NOTIFICATIONS
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(this)
    private lateinit var weather: VitaBridgeWeatherSettings
    private val anchorRows = mutableMapOf<Entry, View>()
    private var notificationRepair: MaterialCardView? = null
    private var notificationRepairSummary: TextView? = null
    private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        weather.onPermissionResult()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)

        mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_NOTIFICATIONS
        page = VitaBridgeSettingsPage(this, titleForMode(mode))
        contentBox = page.content
        weather = VitaBridgeWeatherSettings(this, page, lifecycleScope) {
            locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }
        if (mode == MODE_NOTIFICATIONS) {
            lifecycleScope.launch {
                repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    VitaBridgeNotificationWatchdog.listenerBinding.collect { updateNotificationRepair() }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        renderMode()
        val entry = VitaBridgeSettingsSearchIndex.find(intent.getStringExtra(VitaBridgeSettingsSearchActivity.EXTRA_ENTRY))
        entry?.let(anchorRows::get)?.let { row ->
            intent.removeExtra(VitaBridgeSettingsSearchActivity.EXTRA_ENTRY)
            contentBox.doOnPreDraw { page.reveal(row) }
        }
    }

    private fun renderMode() {
        contentBox.removeAllViews()
        anchorRows.clear()
        when (mode) {
            MODE_NOTIFICATIONS -> renderNotifications()
            MODE_APPEARANCE -> renderAppearance()
            MODE_THEME -> renderTheme()
            MODE_LANGUAGE_UNITS -> renderLanguageUnits()
            MODE_CONNECTION -> renderConnection()
            MODE_SCALE_POWER -> renderScalePower()
            MODE_DATA_BACKUP -> renderDataBackup()
            MODE_OTHER -> renderOther()
            MODE_DEVELOPER -> renderDiagnostics(includeLegacyWeather = false)
            MODE_ADVANCED -> renderAdvanced()
            MODE_THIRD_PARTY -> renderThirdParty()
            MODE_DIAGNOSTICS -> renderDiagnostics(includeLegacyWeather = true)
        }
        VitaBridgeUiMode.disableClippingRecursively(contentBox)
    }

    private fun renderNotifications() {
        val repairCard = page.section()
        notificationRepair = (repairCard.parent as MaterialCardView).apply {
            setCardBackgroundColor(page.color(R.color.vb_amber_wash))
        }
        notificationRepairSummary = page.actionRow(
            repairCard, getString(R.string.vb_settings_fix_listener), getString(R.string.vb_settings_repair), subtitle = "",
        ) {
            if (VitaBridgeNotificationWatchdog.hasNotificationListenerPermission(this)) {
                VitaBridgeSettingsSearchActivity.openPage(this, Entry.KEEP_ALIVE)
            } else {
                runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                    .onFailure { VitaBridgeSettingsSearchActivity.openPage(this, Entry.KEEP_ALIVE) }
            }
        }
        updateNotificationRepair()

        // Top primary entry: App whitelist / filter list
        val appsCard = page.section(getString(R.string.vb_settings_notification_apps))
        page.row(
            appsCard,
            settingsTitle(Entry.FORWARDED_APPS),
            getString(R.string.vb_settings_notification_apps_hint),
        ) { startActivity(Intent(this, NotificationAppListActivity::class.java)) }

        // High-frequency global rules directly accessible on the same screen
        val pushWhenScreenOn = prefs.getBoolean("notifications_generic_whenscreenon", false)
        val callsEnabled = prefs.getString("notification_mode_calls", "always") != "never"
        val voipCalls = prefs.getBoolean("notification_support_voip_calls", false)
        val notifCard = page.section(getString(R.string.vb_settings_notification_controls))
        val screenOn = page.toggle(
            notifCard, settingsTitle(Entry.SCREEN_ON), !pushWhenScreenOn, getString(R.string.vb_settings_notification_screen_hint),
        ) { checked ->
            prefs.edit { putBoolean("notifications_generic_whenscreenon", !checked) }
        }
        anchorRows[Entry.SCREEN_ON] = screenOn.parent as View
        page.divider(notifCard)
        val calls = page.toggle(
            notifCard, settingsTitle(Entry.CALLS), callsEnabled, getString(R.string.vb_settings_notification_calls_hint),
        ) { checked ->
            prefs.edit { putString("notification_mode_calls", if (checked) "always" else "never") }
        }
        anchorRows[Entry.CALLS] = calls.parent as View
        page.divider(notifCard)
        val voip = page.toggle(
            notifCard, settingsTitle(Entry.VOIP), voipCalls, getString(R.string.vb_settings_notification_voip_hint),
        ) { checked ->
            prefs.edit { putBoolean("notification_support_voip_calls", checked) }
        }
        anchorRows[Entry.VOIP] = voip.parent as View
        page.divider(notifCard)
        anchorRows[Entry.PUSH_HOURS] = page.notificationSchedule(notifCard, prefs)

        val managementCard = page.section(getString(R.string.vb_settings_notification_more))
        page.row(
            managementCard,
            settingsTitle(Entry.NOTIFICATION_RULES),
            getString(R.string.vb_settings_notification_rules_hint),
        ) { startActivity(Intent(this, NotificationManagementActivity::class.java)) }
    }

    private fun updateNotificationRepair() {
        val granted = VitaBridgeNotificationWatchdog.hasNotificationListenerPermission(this)
        notificationRepair?.isVisible = !granted || !VitaBridgeNotificationWatchdog.isListenerConnected()
        notificationRepairSummary?.setText(
            if (granted) R.string.vb_settings_rebind_listener else R.string.vb_settings_grant_listener,
        )
    }

    private fun renderAppearance() {
        val appearance = page.section(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_a1d84edf))
        val (selection, plans) = VitaBridgePrefs(this).readTodayLayout()
        val presetLabel = VitaBridgeTodayManagerSheet.selectionLabel(selection, plans)
        page.choiceRow(appearance, "首页展示方案", presetLabel) {
            VitaBridgeTodayManagerSheet.show(this) { renderMode() }
        }
        page.divider(appearance)
        page.row(appearance, this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_7f3d667a),
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_f77f5850)) {
            startActivity(createIntent(this, MODE_THEME))
        }
        page.divider(appearance)
        page.row(appearance, this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_2e8f1ac5),
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_8572b96f)) {
            startActivity(createIntent(this, MODE_LANGUAGE_UNITS))
        }
    }

    private fun renderTheme() {
        val repository = ThemeEntryPoint.themeRepository(this)
        val selectedTheme = repository.getSelectedTheme()
        val dynamic = repository.areDynamicColorsEnabled()
        val dark = page.isDark

        val modeCard = page.section(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_b8325f05))
        val staticSelection = if (dynamic) AppTheme.SYSTEM else selectedTheme
        val modes = listOf(AppTheme.SYSTEM, AppTheme.LIGHT, AppTheme.DARK)
        val modeLabels = listOf(
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_f4bbd91f),
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_80ec9e2b),
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_30b2c979),
        )
        page.segmentedRow(
            modeCard,
            "主题模式",
            modeLabels,
            selectedIndex = modes.indexOf(staticSelection).coerceAtLeast(0),
            stacked = false,
        ) { idx ->
            val target = modes[idx]
            if (target != staticSelection) repository.setSelectedTheme(target)
        }
        page.divider(modeCard)
        val themePrefs = ThemeSettingsDataSource(prefs)
        val amoledAvailable = dynamic || staticSelection != AppTheme.LIGHT
        page.toggle(
            modeCard,
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_33ff1d3a),
            themePrefs.isAmoledBlack(),
            if (amoledAvailable) this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_e924e312) else this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_7b681e76),
            enabled = amoledAvailable,
        ) {
            prefs.edit { putBoolean(ThemeSettingsDataSource.PREF_AMOLED_BLACK, it) }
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
        if (dynamic) {
            // Dynamic colors own the accent; the row is present but inert (42% via enabled=false).
            page.row(
                colorCard,
                this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_6f67371e),
                this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_624050fd),
                enabled = false,
            )
        } else {
            page.actionRow(
                colorCard,
                this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_6f67371e),
                this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_08c86780),
                subtitle = VitaBridgeAccentColorSheet.labelFor(accent),
            ) {
                VitaBridgeAccentColorSheet.show(this, dark, accent) { repository.setAccentColor(it) }
            }
        }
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

        weather.render(page.section(settingsTitle(VitaBridgeSettingsSearchIndex.Area.WEATHER)))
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
        var valueView: TextView? = null
        valueView = page.choiceRow(card, title, entries.getValue(selected)) {
            MaterialAlertDialogBuilder(this)
                .setTitle(title)
                .setSingleChoiceItems(options.map { it.second }.toTypedArray(), options.indexOfFirst { it.first == selected }) {
                    dialog, index ->
                    dialog.dismiss()
                    val (value, label) = options[index]
                    if (value != selected) {
                        prefs.edit { putString(key, value) }
                        selected = value
                        valueView?.text = label
                        onChange(value)
                    }
                }
                .setNegativeButton(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_4d0b4688), null)
                .show()
        }
    }

    private fun renderConnection() {
        val prefs = PreferenceManager.getDefaultSharedPreferences(this)

        val behaviorCard = page.section(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_46b95e64))
        page.toggle(
            behaviorCard,
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_a0de79d8),
            prefs.getBoolean("general_autostartonboot", true),
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_a470be50),
        ) { prefs.edit { putBoolean("general_autostartonboot", it) } }
        page.divider(behaviorCard)
        page.toggle(
            behaviorCard,
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_fa61b6f6),
            prefs.getBoolean("general_autoconnectonbluetooth", false),
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_bdb2a616),
        ) { prefs.edit { putBoolean("general_autoconnectonbluetooth", it) } }
        page.divider(behaviorCard)
        page.toggle(
            behaviorCard,
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_e622f84e),
            prefs.getBoolean("datetime_synconconnect", true),
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_3f4b182c),
        ) { setSyncTime(it) }

        val scaleCard = page.section(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_83529b5d))
        page.row(scaleCard, getString(R.string.vb_ui_s_cf1bce15)) {
            startActivity(createIntent(this, MODE_SCALE_POWER))
        }
        page.divider(scaleCard)
        page.row(
            scaleCard,
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_5ae09ffd),
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_c62521b5),
        ) { startActivity(Intent(this, VitaBridgeDataOutletsActivity::class.java)) }
    }

    private fun renderScalePower() {
        val address = intent.getStringExtra(EXTRA_DEVICE_ADDRESS)
        val scales = GBApplication.app().deviceManager.devices.filter(VitaBridgeScalePowerManager::isScaleDevice)
        val scale = if (address == null) scales.singleOrNull()
        else scales.firstOrNull { it.address.equals(address.trim(), ignoreCase = true) }
        if (address != null && scale == null) {
            val card = page.section(getString(R.string.vb_ui_s_cf1bce15))
            page.row(card, getString(R.string.vb_device_missing), enabled = false)
            return
        }
        if (address == null && scales.size > 1) {
            val card = page.section(getString(R.string.vb_ui_s_cf1bce15))
            scales.forEachIndexed { index, device ->
                if (index > 0) page.divider(card)
                val policy = VitaBridgeScalePowerManager.loadPolicy(this, device.address)
                val awake = VitaBridgeScalePowerManager.isTemporarilyAwake(device.address)
                page.row(card, device.aliasOrName, VitaBridgeScalePowerManager.formatShortStatus(policy, awake)) {
                    startActivity(createIntent(this, MODE_SCALE_POWER, device.address))
                }
            }
            return
        }
        val policy = VitaBridgeScalePowerManager.loadPolicy(this, scale?.address)
        val anyAwake = scale?.let { VitaBridgeScalePowerManager.isTemporarilyAwake(it.address) } == true
        fun save(updated: ScalePowerPolicy) {
            if (scale == null) VitaBridgeScalePowerManager.savePolicy(this, updated)
            else VitaBridgeScalePowerManager.updateDevicePolicy(this, scale, updated)
            renderMode()
        }

        val statusCard = page.section(scale?.aliasOrName ?: getString(R.string.vb_ui_s_f56b4b2d))
        val modeDesc = VitaBridgeScalePowerManager.formatShortStatus(policy, anyAwake)
        val statusSubtitle = if (policy.sleepAfterWeigh && policy.mode != ScalePowerMode.ALWAYS_LISTEN) {
            "$modeDesc · 称重完成 ${policy.sleepDelaySeconds} 秒后自动断开休眠"
        } else if (policy.mode == ScalePowerMode.ALWAYS_LISTEN) {
            "$modeDesc · ${this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_2fabace1)}"
        } else {
            "$modeDesc · ${this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_e910e7cf)}"
        }
        val wakeLabel = when {
            policy.mode == ScalePowerMode.ALWAYS_LISTEN && anyAwake ->
                this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_c66442a8)
            policy.mode == ScalePowerMode.ALWAYS_LISTEN ->
                this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_2d3cf304)
            anyAwake -> this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_352b1da2)
            else -> this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_5998849a)
        }
        page.actionRow(
            statusCard,
            "当前状态",
            wakeLabel,
            subtitle = statusSubtitle,
            primary = policy.mode != ScalePowerMode.ALWAYS_LISTEN || anyAwake,
        ) {
            if (scale == null) {
                GB.toast(this, this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_15435995), Toast.LENGTH_SHORT, GB.INFO)
                return@actionRow
            }
            VitaBridgeScalePowerManager.triggerTemporaryWake(this, scale)
            GB.toast(
                this,
                if (policy.mode == ScalePowerMode.ALWAYS_LISTEN) this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_668e334a)
                else this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_64415fab),
                Toast.LENGTH_SHORT,
                GB.INFO
            )
            renderMode()
        }

        // Mode radio card: auto-wake is the recommended default; wake-driven modes below are
        // advanced power-saving strategies.
        val modeCard = page.section(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_420db60c))
        addRadioCard(
            box = modeCard,
            options = listOf(
                RadioOption(
                    title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_e05d8289),
                    subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_e25493db),
                    selected = policy.mode == ScalePowerMode.ALWAYS_LISTEN
                ) {
                    save(policy.copy(mode = ScalePowerMode.ALWAYS_LISTEN))
                },
                RadioOption(
                    title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_ff2fb081),
                    subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_ec59aa08),
                    selected = policy.mode == ScalePowerMode.SCHEDULED_WINDOWS
                ) {
                    save(policy.copy(mode = ScalePowerMode.SCHEDULED_WINDOWS))
                },
                RadioOption(
                    title = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_76ca3f60),
                    subtitle = this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_b25c3f3a),
                    selected = policy.mode == ScalePowerMode.MANUAL_WAKE
                ) {
                    save(policy.copy(mode = ScalePowerMode.MANUAL_WAKE))
                }
            )
        )

        // Scheduled window customization (visible when SCHEDULED_WINDOWS selected).
        // One card: enable toggles + right-aligned time range choice rows, hairline separated.
        if (policy.mode == ScalePowerMode.SCHEDULED_WINDOWS) {
            val windowCard = page.section(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_c5fe6dea))
            val morningRange = "${VitaBridgeScalePowerManager.formatMinute(policy.morningStartMinute)} – ${VitaBridgeScalePowerManager.formatMinute(policy.morningEndMinute)}"
            val eveningRange = "${VitaBridgeScalePowerManager.formatMinute(policy.eveningStartMinute)} – ${VitaBridgeScalePowerManager.formatMinute(policy.eveningEndMinute)}"
            page.toggle(
                windowCard,
                "早间称重时段",
                policy.morningEnabled,
                this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_b7a97293),
            ) { checked ->
                save(policy.copy(morningEnabled = checked))
            }
            page.divider(windowCard)
            page.choiceRow(
                windowCard,
                this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_53b5eb5e),
                morningRange,
                enabled = policy.morningEnabled,
            ) {
                pickTimeWindow(policy.morningStartMinute, policy.morningEndMinute) { startMin, endMin ->
                    save(policy.copy(morningStartMinute = startMin, morningEndMinute = endMin))
                }
            }
            page.divider(windowCard)
            page.toggle(
                windowCard,
                "晚间称重时段",
                policy.eveningEnabled,
                this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_996c3293),
            ) { checked ->
                save(policy.copy(eveningEnabled = checked))
            }
            page.divider(windowCard)
            page.choiceRow(
                windowCard,
                this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_8c50e372),
                eveningRange,
                enabled = policy.eveningEnabled,
            ) {
                pickTimeWindow(policy.eveningStartMinute, policy.eveningEndMinute) { startMin, endMin ->
                    save(policy.copy(eveningStartMinute = startMin, eveningEndMinute = endMin))
                }
            }
        }

        // Post-weighing sleep policy: one card, toggle + stacked 4-option delay segmented row.
        if (policy.mode != ScalePowerMode.ALWAYS_LISTEN) {
            val sleepCard = page.section(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_76edd0a4))
            page.toggle(
                sleepCard,
                this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_683317c6),
                policy.sleepAfterWeigh,
                this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_eb88019a),
            ) { checked ->
                save(policy.copy(sleepAfterWeigh = checked))
            }
            if (policy.sleepAfterWeigh) {
                page.divider(sleepCard)
                val delayChoices = listOf(10, 15, 30, 60)
                page.segmentedRow(
                    sleepCard,
                    "称重后等待时长",
                    delayChoices.map { "$it 秒" },
                    selectedIndex = delayChoices.indexOf(policy.sleepDelaySeconds).coerceAtLeast(0),
                    subtitle = "预留体脂测量时间，到点后自动断开休眠",
                    stacked = true,
                ) { idx ->
                    save(policy.copy(sleepDelaySeconds = delayChoices[idx]))
                }
            }
        }

        // Hardware settings shortcut
        if (scale != null && hasDeviceSpecificSettings(scale)) {
            val deviceCard = page.section(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_0f1b84d1))
            page.row(
                deviceCard,
                getString(R.string.vb_devices_hardware_settings),
                getString(R.string.vb_ui_s_962b2191),
            ) { DeviceSettingsActivity.start(this, scale) }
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

    private fun addRadioCard(box: LinearLayout, options: List<RadioOption>) {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        options.forEachIndexed { idx, opt ->
            if (idx > 0) {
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
        }
    }

    private fun renderDataBackup() {
        val backupCard = page.section(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_fdab5c08))
        page.row(
            backupCard,
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_0f08e2a7),
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_8c5d6617),
        ) { startActivity(Intent(this, DataManagementActivity::class.java)) }
        page.divider(backupCard)
        page.row(
            backupCard,
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_5ad2c9cb),
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_9b7b73e0),
        ) { startActivity(Intent(this, AutomationsSettingsActivity::class.java)) }
    }

    private fun renderAdvanced() {
        val basics = page.section(getString(R.string.vb_settings_advanced_basics))
        val repository = ThemeEntryPoint.themeRepository(this)
        val themePrefs = ThemeSettingsDataSource(prefs)
        val boot = page.toggle(
            basics, settingsTitle(Entry.BOOT), prefs.getBoolean("general_autostartonboot", true),
            getString(R.string.vb_ui_s_a470be50),
        ) { prefs.edit { putBoolean("general_autostartonboot", it) } }
        anchorRows[Entry.BOOT] = boot.parent as View
        page.divider(basics)
        val time = page.toggle(
            basics, settingsTitle(Entry.SYNC_TIME), prefs.getBoolean("datetime_synconconnect", true),
            getString(R.string.vb_ui_s_3f4b182c),
        ) { setSyncTime(it) }
        anchorRows[Entry.SYNC_TIME] = time.parent as View
        page.divider(basics)
        val dark = page.isDark
        val amoled = page.toggle(
            basics, settingsTitle(Entry.AMOLED), themePrefs.isAmoledBlack(),
            getString(if (dark) R.string.vb_ui_s_e924e312 else R.string.vb_ui_s_7b681e76),
            enabled = dark,
        ) { prefs.edit { putBoolean(ThemeSettingsDataSource.PREF_AMOLED_BLACK, it) } }
        anchorRows[Entry.AMOLED] = amoled.parent as View
        page.divider(basics)
        val contrast = page.toggle(
            basics, settingsTitle(Entry.CONTRAST), repository.areContrastingSurfacesEnabled(dark),
            getString(R.string.vb_ui_s_54df3576),
        ) { repository.setContrastingSurfacesEnabled(it) }
        anchorRows[Entry.CONTRAST] = contrast.parent as View

        val entries = page.section(topMarginDp = 16)
        listOf(Entry.TILES, Entry.NOTIFICATION_RULES, Entry.AUTOMATIONS, Entry.INTEGRATIONS, Entry.DIAGNOSTICS)
            .forEachIndexed { index, entry ->
                if (index > 0) page.divider(entries)
                page.row(entries, settingsTitle(entry)) { VitaBridgeSettingsSearchActivity.openPage(this, entry) }
            }
    }

    private fun setSyncTime(enabled: Boolean) {
        prefs.edit { putBoolean("datetime_synconconnect", enabled) }
        if (enabled) {
            TimeChangeReceiver.scheduleNextDstChangeOrPeriodicSync(this)
            GBApplication.deviceService().onSetTime()
        }
    }

    private fun renderThirdParty(legacy: Boolean = false) {
        val chartsCard = page.section(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_8bd5dfbc))
        page.row(
            chartsCard,
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_c63ea434),
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_03961319),
        ) { startActivity(Intent(this, ChartsPreferencesActivity::class.java)) }
        page.divider(chartsCard)
        page.row(
            chartsCard,
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_f1b3535d),
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_369f5860),
        ) { startActivity(Intent(this, MapsSettingsActivity::class.java)) }
        page.divider(chartsCard)
        page.row(
            chartsCard,
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_7e66723e),
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_6ccb02fa),
        ) { startActivity(Intent(this, ElevationSettingsActivity::class.java)) }

        val integrationsCard = page.section(getString(R.string.vb_ui_s_0ed5b14d))
        if (legacy) {
            page.row(integrationsCard, getString(R.string.vb_ui_s_76aaed91), getString(R.string.vb_ui_s_2e6ebb58)) {
                openSettingsScreen("pref_screen_external_integrations")
            }
        } else {
            page.row(integrationsCard, getString(R.string.pref_title_nagivation_apps)) {
                openSettingsScreen("navigation_settings")
            }
            page.divider(integrationsCard)
            page.row(integrationsCard, "OpenTracks") {
                openSettingsScreen(
                    "pref_screen_external_integrations",
                    highlight = "opentracks_packagename",
                    openTracksOnly = true,
                )
            }
        }
        page.divider(integrationsCard)
        page.row(integrationsCard, "Sleep as Android", getString(R.string.vb_ui_s_f7a5881b)) {
            startActivity(Intent(this, SleepAsAndroidPreferencesActivity::class.java))
        }
        if (legacy) {
            page.divider(integrationsCard)
            page.row(integrationsCard, settingsTitle(Entry.TILES)) {
                startActivity(Intent(this, QuickSettingsPreferencesActivity::class.java))
            }
        }
    }

    private fun renderOther() {
        renderThirdParty(legacy = true)
        val supportCard = page.section(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_3595f6a7))
        page.row(
            supportCard,
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_8bd5c789),
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_44e3d9c4),
        ) { startActivity(Intent(this, VitaBridgeSupportedDevicesActivity::class.java)) }
        page.divider(supportCard)
        page.row(
            supportCard,
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_45a0172d),
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_577d6ee0),
        ) { startActivity(Intent(this, VitaBridgeFaqActivity::class.java)) }
        page.divider(supportCard)
        page.row(
            supportCard,
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_bfc5a1a0),
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_84af9707),
        ) {
            startActivity(Intent(this, SettingsActivity::class.java).apply {
                putExtra(VitaBridgeUiMode.EXTRA_OPEN_SEARCH, true)
            })
        }
    }

    private fun renderDiagnostics(includeLegacyWeather: Boolean) {
        val devCard = page.section(this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_85888b3b))
        page.row(
            devCard,
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_b7e23ca4),
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_dc1e7013),
        ) { startActivity(Intent(this, DebugActivityV2::class.java)) }
        page.divider(devCard)
        page.row(
            devCard,
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_40d4a5f9),
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_62bbbfac),
        ) { startActivity(Intent(this, DiscoveryPairingPreferenceActivity::class.java)) }
        page.divider(devCard)
        page.row(
            devCard,
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_e719cfb1),
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_5d91a360),
        ) { openSettingsScreen("pref_key_development") }
        if (includeLegacyWeather) {
            page.divider(devCard)
            page.row(
                devCard, getString(R.string.vb_settings_legacy_weather), getString(R.string.vb_settings_legacy_weather_hint),
            ) { openSettingsScreen("pref_screen_weather") }
        }
        page.divider(devCard)
        page.row(
            devCard,
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_e2174995),
            this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_d5553ea4),
        ) { startActivity(Intent(this, SettingsActivity::class.java)) }
    }

    private fun openSettingsScreen(screenKey: String, highlight: String? = null, openTracksOnly: Boolean = false) {
        startActivity(
            Intent(this, SettingsActivity::class.java).apply {
                putExtra(AbstractSettingsActivityV2.EXTRA_PREF_SCREEN, screenKey)
                if (highlight != null) putExtra(AbstractSettingsActivityV2.EXTRA_PREF_HIGHLIGHT, highlight)
                if (openTracksOnly) putExtra(SettingsActivity.EXTRA_OPEN_TRACKS_ONLY, true)
            }
        )
    }

    private fun titleForMode(mode: String): String = when (mode) {
        MODE_NOTIFICATIONS -> settingsTitle(Entry.NOTIFICATIONS)
        MODE_APPEARANCE -> this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_29b208b6)
        MODE_THEME -> this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_ca708436)
        MODE_LANGUAGE_UNITS -> this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_e1fbe90d)
        MODE_CONNECTION -> this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_46b95e64)
        MODE_SCALE_POWER -> this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_cf1bce15)
        MODE_DATA_BACKUP -> this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_9199a160)
        MODE_OTHER -> this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_2d93308f)
        MODE_DEVELOPER -> this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_e3046cc9)
        MODE_ADVANCED -> settingsTitle(Entry.ADVANCED)
        MODE_THIRD_PARTY -> settingsTitle(Entry.INTEGRATIONS)
        MODE_DIAGNOSTICS -> settingsTitle(Entry.DIAGNOSTICS)
        else -> this@VitaBridgeSettingsGroupActivity.getString(R.string.vb_ui_s_7debf9cb)
    }

    private data class RadioOption(
        val title: String,
        val subtitle: String,
        val selected: Boolean,
        val onSelect: () -> Unit
    )

    companion object {
        private const val EXTRA_MODE = "vb_settings_group_mode"
        const val EXTRA_DEVICE_ADDRESS = "vb_settings_group_device_address"
        const val MODE_NOTIFICATIONS = "notifications"
        const val MODE_APPEARANCE = "appearance"
        const val MODE_THEME = "theme"
        const val MODE_LANGUAGE_UNITS = "language_units"
        const val MODE_CONNECTION = "connection"
        const val MODE_SCALE_POWER = "scale_power"
        const val MODE_DATA_BACKUP = "data_backup"
        const val MODE_OTHER = "other"
        const val MODE_DEVELOPER = "developer"
        const val MODE_ADVANCED = "advanced"
        const val MODE_THIRD_PARTY = "third_party"
        const val MODE_DIAGNOSTICS = "diagnostics"

        fun createIntent(context: Context, mode: String, address: String? = null): Intent =
            Intent(context, VitaBridgeSettingsGroupActivity::class.java).apply {
                putExtra(EXTRA_MODE, mode)
                if (address != null) putExtra(EXTRA_DEVICE_ADDRESS, address)
            }
    }
}

private fun VitaBridgeSettingsPage.notificationSchedule(card: LinearLayout, prefs: SharedPreferences): View {
    val ctx = card.context
    val enabledKey = "notification_times_enabled"
    val times = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(dp(16), 0, dp(16), dp(12))
        isVisible = prefs.getBoolean(enabledKey, false)
    }
    val control = toggle(card, ctx.settingsTitle(Entry.PUSH_HOURS), times.isVisible) {
        prefs.edit { putBoolean(enabledKey, it) }
        times.isVisible = it
    }

    fun addTime(key: String, title: Int, dialogTitle: Int, hour: Int, spacing: Int) {
        val fallback = String.format(Locale.ROOT, "%02d:00", hour)
        fun storedTime() = prefs.getString(key, fallback) ?: fallback
        fun buttonLabel(value: String) = ctx.getString(R.string.vb_settings_time_value, ctx.getString(title), value)
        lateinit var button: TextView
        button = pill(buttonLabel(storedTime()), primary = false) {
            val parts = storedTime().split(':')
            val hours = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: hour
            val minutes = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
            TimePickerDialog(ctx, { _, newHour, newMinute ->
                val value = String.format(Locale.ROOT, "%02d:%02d", newHour, newMinute)
                prefs.edit { putString(key, value) }
                button.text = buttonLabel(value)
            }, hours, minutes, true).apply { setTitle(dialogTitle) }.show()
        }
        times.addView(button, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = dp(spacing)
        })
    }

    addTime("notification_times_start", R.string.vb_ui_s_e8868af6, R.string.vb_ui_s_668822a2, 8, 8)
    addTime("notification_times_end", R.string.vb_ui_s_a0bb9f49, R.string.vb_ui_s_6438a97e, 22, 0)
    card.addView(times)
    return control.parent as View
}
