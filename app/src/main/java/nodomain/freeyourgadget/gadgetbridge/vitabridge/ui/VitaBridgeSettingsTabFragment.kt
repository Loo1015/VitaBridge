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
import android.app.Activity
import android.app.TimePickerDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.edit
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import androidx.preference.PreferenceManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.SettingsActivity
import nodomain.freeyourgadget.gadgetbridge.databinding.FragmentVbSettingsBinding
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.AccentColor
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.AppTheme
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.ThemeEntryPoint
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthReader
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeNotificationWatchdog
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeProfileAvatarHelper
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScaleWeightSync
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWeatherWorker
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsSearchIndex.Area
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsSearchIndex.Entry
import java.text.NumberFormat
import java.util.Locale

class VitaBridgeSettingsTabFragment : Fragment(), VitaBridgeScrollableTab {
    private var _binding: FragmentVbSettingsBinding? = null
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(requireContext())
    private var page: VitaBridgeSettingsPage? = null
    private var weather: VitaBridgeWeatherSettings? = null
    private val searchRows = mutableMapOf<Entry, View>()
    private var notificationRepair: View? = null
    private var notificationRepairSummary: TextView? = null
    private var healthLamp: VitaBridgeStatusLampView? = null
    private var outletsLamp: VitaBridgeStatusLampView? = null
    private var outletsSummary: TextView? = null
    private var keepAliveLamp: VitaBridgeStatusLampView? = null
    private var statusJob: Job? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            renderProfile()
            renderOutlets()
            weather?.updateSummaries()
        }
    }

    private val searchLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            VitaBridgeSettingsSearchIndex.find(
                result.data?.getStringExtra(VitaBridgeSettingsSearchActivity.EXTRA_ENTRY)
            )?.let(::revealSearchResult)
        }
    }
    private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        weather?.onPermissionResult()
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        FragmentVbSettingsBinding.inflate(inflater, container, false).also { _binding = it }.root

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val binding = requireNotNull(_binding)
        val ctx = requireContext()
        binding.vbSettingsScroll.background = null
        VitaBridgeUiMode.applySystemTopPadding(binding.vbSettingsContent, extraTopDp = 8)
        binding.vbSettingsSearchPill.setOnClickListener {
            searchLauncher.launch(Intent(ctx, VitaBridgeSettingsSearchActivity::class.java))
        }
        binding.vbSettingsProfileCard.setOnClickListener { openPage(Entry.PROFILE) }
        binding.vbSettingsBrandIconCard.setOnClickListener { openPage(Entry.ABOUT) }

        val settings = VitaBridgeSettingsPage(ctx, binding.vbSettingsSections)
        page = settings
        buildNotifications(settings)
        buildHealth(settings)
        buildConnection(settings)
        weather = VitaBridgeWeatherSettings(ctx, settings, viewLifecycleOwner.lifecycleScope) {
            locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        }.also {
            searchRows.putAll(it.render(settings.section(ctx.settingsTitle(Area.WEATHER))))
        }
        buildPreferences(settings)
        val footer = settings.section(topMarginDp = 16)
        navRow(settings, footer, Entry.ABOUT, getString(R.string.vb_settings_about_hint))
        settings.divider(footer)
        navRow(settings, footer, Entry.ADVANCED)

        val resultKey = VitaBridgeSettingsSearchActivity.EXTRA_ENTRY
        parentFragmentManager.setFragmentResultListener(resultKey, viewLifecycleOwner) { _, result ->
            VitaBridgeSettingsSearchIndex.find(result.getString(resultKey))?.let(::revealSearchResult)
        }
        LocalBroadcastManager.getInstance(ctx).registerReceiver(receiver, IntentFilter(VitaBridgeHealthStore.ACTION_HEALTH_UPDATED))
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                VitaBridgeNotificationWatchdog.listenerBinding.collect {
                    renderNotificationStatus()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        renderProfile()
        renderOutlets()
        renderNotificationStatus()
        weather?.updateSummaries()
        loadPermissionStatus()
    }

    override fun onDestroyView() {
        LocalBroadcastManager.getInstance(requireContext()).unregisterReceiver(receiver)
        searchRows.clear()
        page = null
        weather = null
        notificationRepair = null
        notificationRepairSummary = null
        healthLamp = null
        outletsLamp = null
        outletsSummary = null
        keepAliveLamp = null
        _binding = null
        super.onDestroyView()
    }

    override fun onVitaBridgeTabReselected() {
        _binding?.vbSettingsScroll?.smoothScrollTo(0, 0)
    }

    private fun revealSearchResult(entry: Entry) {
        val target = if (entry == Entry.WEATHER_INTERVAL && !prefs.getBoolean(VitaBridgeWeatherWorker.ENABLED, false)) {
            Toast.makeText(requireContext(), R.string.vb_settings_weather_enable_interval, Toast.LENGTH_SHORT).show()
            Entry.WEATHER_AUTO
        } else entry
        searchRows[target]?.let { page?.reveal(it) }
    }

    private fun openPage(entry: Entry) = VitaBridgeSettingsSearchActivity.openPage(requireContext(), entry)

    private fun navRow(
        page: VitaBridgeSettingsPage,
        card: LinearLayout,
        entry: Entry,
        subtitle: String? = null,
        trailing: View? = null,
    ) = page.row(card, requireContext().settingsTitle(entry), subtitle, trailing = trailing) { openPage(entry) }

    private fun buildNotifications(page: VitaBridgeSettingsPage) {
        val ctx = requireContext()
        val card = page.section(ctx.settingsTitle(Area.NOTIFICATIONS))
        val repair = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(page.color(R.color.vb_amber_wash))
        }
        notificationRepair = repair
        card.addView(repair)
        notificationRepairSummary = page.actionRow(
            repair, getString(R.string.vb_settings_fix_listener), getString(R.string.vb_settings_repair), subtitle = "",
        ) {
            if (VitaBridgeNotificationWatchdog.hasNotificationListenerPermission(ctx)) {
                openPage(Entry.KEEP_ALIVE)
            } else {
                runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                    .onFailure { openPage(Entry.KEEP_ALIVE) }
            }
        }
        navRow(page, card, Entry.FORWARDED_APPS)
        page.divider(card)
        page.toggle(card, ctx.settingsTitle(Entry.CALLS), prefs.getString("notification_mode_calls", "always") != "never") {
            prefs.edit { putString("notification_mode_calls", if (it) "always" else "never") }
        }
        rememberRow(card, Entry.CALLS)
        page.divider(card)
        page.toggle(card, ctx.settingsTitle(Entry.VOIP), prefs.getBoolean("notification_support_voip_calls", false)) {
            prefs.edit { putBoolean("notification_support_voip_calls", it) }
        }
        rememberRow(card, Entry.VOIP)
        page.divider(card)
        page.toggle(card, ctx.settingsTitle(Entry.SCREEN_ON), !prefs.getBoolean("notifications_generic_whenscreenon", false)) {
            prefs.edit { putBoolean("notifications_generic_whenscreenon", !it) }
        }
        rememberRow(card, Entry.SCREEN_ON)
        page.divider(card)
        searchRows[Entry.PUSH_HOURS] = page.notificationSchedule(card, prefs)
        renderNotificationStatus()
    }

    private fun renderNotificationStatus() {
        val ctx = context ?: return
        val granted = VitaBridgeNotificationWatchdog.hasNotificationListenerPermission(ctx)
        notificationRepair?.isVisible = !(granted && VitaBridgeNotificationWatchdog.isListenerConnected())
        notificationRepairSummary?.setText(
            if (granted) R.string.vb_settings_rebind_listener else R.string.vb_settings_grant_listener
        )
    }

    private fun buildHealth(page: VitaBridgeSettingsPage) {
        val ctx = requireContext()
        val card = page.section(ctx.settingsTitle(Area.HEALTH))
        val hcLamp = VitaBridgeStatusLampView(ctx)
        healthLamp = hcLamp
        hcLamp.setLamp(VitaBridgeStatusLampView.Kind.OFF, getString(R.string.vb_settings_hc_pending))
        navRow(page, card, Entry.HEALTH_CONNECT, trailing = hcLamp)
        page.divider(card)
        val outletState = VitaBridgeStatusLampView(ctx)
        outletsLamp = outletState
        outletsSummary = navRow(page, card, Entry.OUTLETS, "", outletState)
        page.divider(card)
        navRow(page, card, Entry.BACKUP, getString(R.string.vb_settings_backup_hint))
    }

    private fun buildConnection(page: VitaBridgeSettingsPage) {
        val ctx = requireContext()
        val card = page.section(ctx.settingsTitle(Area.CONNECTION))
        page.toggle(card, ctx.settingsTitle(Entry.BLUETOOTH_RECONNECT), prefs.getBoolean("general_autoconnectonbluetooth", false)) {
            prefs.edit { putBoolean("general_autoconnectonbluetooth", it) }
        }
        rememberRow(card, Entry.BLUETOOTH_RECONNECT)
        page.divider(card)
        val lamp = VitaBridgeStatusLampView(ctx)
        keepAliveLamp = lamp
        lamp.setLamp(VitaBridgeStatusLampView.Kind.OFF, getString(R.string.vb_settings_hc_pending))
        navRow(page, card, Entry.KEEP_ALIVE, trailing = lamp)
    }

    private fun buildPreferences(page: VitaBridgeSettingsPage) {
        val ctx = requireContext()
        val card = page.section(ctx.settingsTitle(Area.PREFERENCES))
        val repository = ThemeEntryPoint.themeRepository(ctx)
        val themes = listOf(AppTheme.SYSTEM, AppTheme.LIGHT, AppTheme.DARK)
        val labels = listOf(R.string.vb_ui_s_f4bbd91f, R.string.vb_ui_s_80ec9e2b, R.string.vb_ui_s_30b2c979).map(::getString)
        fun themeIndex(): Int = themes.indexOf(repository.getSelectedTheme()).coerceAtLeast(0)
        lateinit var themeValue: TextView
        themeValue = page.choiceRow(card, ctx.settingsTitle(Entry.THEME), labels[themeIndex()]) {
            select(ctx.settingsTitle(Entry.THEME), labels, themeIndex()) {
                if (it != themeIndex()) {
                    repository.setSelectedTheme(themes[it])
                    themeValue.text = labels[it]
                }
            }
        }
        rememberRow(card, Entry.THEME)
        page.divider(card)

        val accentPresets = listOf(AccentColor.BLUE, AccentColor.CYAN, AccentColor.GREEN, AccentColor.AMBER, AccentColor.ORANGE, AccentColor.RED)
        val dynamicSupported = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        val wallpaperLabel = getString(R.string.vb_settings_theme_follow_wallpaper)
        fun accentSummary() = if (repository.areDynamicColorsEnabled()) wallpaperLabel
            else accentLabel(repository.getAccentColor())
        lateinit var accentValue: TextView
        accentValue = page.choiceRow(card, ctx.settingsTitle(Entry.ACCENT), accentSummary()) {
            val choices = if (dynamicSupported) listOf(null) + accentPresets else accentPresets
            val current = repository.getAccentColor().takeUnless { repository.areDynamicColorsEnabled() }
            select(ctx.settingsTitle(Entry.ACCENT), choices.map { it?.let(::accentLabel) ?: wallpaperLabel }, choices.indexOf(current)) { index ->
                val color = choices[index]
                if (color == null) {
                    if (!repository.areDynamicColorsEnabled()) {
                        prefs.edit { putString(PREF_STATIC_THEME, repository.getSelectedTheme().value) }
                        repository.setSelectedTheme(AppTheme.DYNAMIC)
                    }
                } else {
                    repository.setAccentColor(color)
                    if (repository.areDynamicColorsEnabled()) {
                        val prior = AppTheme.fromValue(prefs.getString(PREF_STATIC_THEME, null))
                        repository.setSelectedTheme(prior.takeUnless { it == AppTheme.DYNAMIC } ?: AppTheme.SYSTEM)
                    }
                }
                accentValue.text = accentSummary()
            }
        }
        rememberRow(card, Entry.ACCENT)
        page.divider(card)

        val language = choices(SettingsActivity.PREF_LANGUAGE, "default", R.array.pref_language_options, R.array.pref_language_values)
        page.choiceRow(card, ctx.settingsTitle(Entry.LANGUAGE), language.label) {
            choose(language, ctx.settingsTitle(Entry.LANGUAGE)) {
                GBApplication.setLanguage(it)
                GBApplication.deviceService().onSendConfiguration(SettingsActivity.PREF_LANGUAGE)
                requireActivity().recreate()
            }
        }
        rememberRow(card, Entry.LANGUAGE)
        page.divider(card)

        val units = listOf(
            choices(SettingsActivity.PREF_UNIT_DISTANCE, "metric", R.array.pref_entries_unit_system, R.array.pref_values_unit_system),
            choices(SettingsActivity.PREF_UNIT_WEIGHT, "kilogram", R.array.weight_scale_units, R.array.weight_scale_values),
            choices(SettingsActivity.PREF_UNIT_TEMPERATURE, "celsius", R.array.temperature_scales, R.array.temperature_scales_values),
        )
        lateinit var unitsValue: TextView
        unitsValue = page.choiceRow(card, ctx.settingsTitle(Entry.UNITS), unitsSummary(units)) {
            val labelsByUnit = listOf(getString(R.string.vb_ui_s_c56afacf), getString(R.string.vb_ui_s_38161bc2), getString(R.string.vb_ui_s_1afffb44))
            MaterialAlertDialogBuilder(ctx)
                .setTitle(ctx.settingsTitle(Entry.UNITS))
                .setItems(units.zip(labelsByUnit).map { (unit, label) -> "$label · ${unit.label}" }.toTypedArray()) { _, index ->
                    val unit = units[index]
                    choose(unit, labelsByUnit[index]) {
                        GBApplication.deviceService().onSendConfiguration(unit.key)
                        unitsValue.text = unitsSummary(units)
                    }
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
        }
        rememberRow(card, Entry.UNITS)
        page.divider(card)

        page.toggle(card, ctx.settingsTitle(Entry.SCREENSHOTS), prefs.getBoolean(GBPrefs.BLOCK_SCREENSHOTS, false)) { checked ->
            prefs.edit { putBoolean(GBPrefs.BLOCK_SCREENSHOTS, checked) }
            val window = requireActivity().window
            val flag = WindowManager.LayoutParams.FLAG_SECURE
            if (checked) window.addFlags(flag) else window.clearFlags(flag)
        }
        rememberRow(card, Entry.SCREENSHOTS)
    }

    private fun rememberRow(card: LinearLayout, entry: Entry) {
        searchRows[entry] = card.getChildAt(card.childCount - 1)
    }

    private fun accentLabel(color: AccentColor): String = when (color) {
        AccentColor.BLUE -> getString(R.string.vb_ui_s_465b3847)
        AccentColor.CYAN -> getString(R.string.vb_ui_s_5e56ce56)
        AccentColor.GREEN -> getString(R.string.vb_ui_s_9cef3902)
        AccentColor.AMBER -> getString(R.string.vb_ui_s_42ab490a)
        AccentColor.ORANGE -> getString(R.string.vb_ui_s_0f0db6f7)
        AccentColor.RED -> getString(R.string.vb_ui_s_120f2383)
        else -> VitaBridgeAccentColorSheet.labelFor(color)
    }

    private data class PreferenceChoices(
        val key: String,
        val options: List<Pair<String, String>>,
        var value: String,
    ) {
        val label get() = options.first { it.first == value }.second
    }

    private fun choices(key: String, default: String, labels: Int, values: Int): PreferenceChoices {
        val options = resources.getStringArray(values).zip(resources.getStringArray(labels))
        val stored = prefs.getString(key, default)
        val selected = options.firstOrNull { it.first == stored }?.first ?: default
        return PreferenceChoices(key, options, selected)
    }

    private fun choose(setting: PreferenceChoices, title: String, onChange: (String) -> Unit) {
        select(title, setting.options.map { it.second }, setting.options.indexOfFirst { it.first == setting.value }) { index ->
            val value = setting.options[index].first
            if (value != setting.value) {
                setting.value = value
                prefs.edit { putString(setting.key, value) }
                onChange(value)
            }
        }
    }

    private fun select(title: String, labels: List<String>, selected: Int, onSelect: (Int) -> Unit) {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(title)
            .setSingleChoiceItems(labels.toTypedArray(), selected) { dialog, index ->
                dialog.dismiss()
                onSelect(index)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun unitsSummary(settings: List<PreferenceChoices>): String {
        val (distance, weight, temperature) = settings
        val distanceLabel = getString(
            if (distance.value == "imperial") R.string.vb_settings_unit_imperial_short else R.string.vb_settings_unit_metric_short
        )
        val weightLabel = when (weight.value) {
            "kilogram" -> "kg"
            "pound" -> "lb"
            "stone" -> "st"
            else -> weight.label
        }
        val temperatureLabel = if (temperature.value == "fahrenheit") "℉" else "℃"
        return getString(R.string.vb_settings_theme_static_summary, distanceLabel, weightLabel, temperatureLabel)
    }

    private fun renderProfile() {
        val binding = _binding ?: return
        val ctx = requireContext()
        val scaleWeightKg = VitaBridgeScaleWeightSync.syncLatestScaleWeightToProfile(ctx)
        val avatar = VitaBridgeProfileAvatarHelper.loadCircularDrawable(ctx)
        binding.vbSettingsProfileAvatarImg.setImageDrawable(avatar)
        binding.vbSettingsProfileAvatarImg.isVisible = avatar != null
        binding.vbSettingsProfileAvatarDefault.isVisible = avatar == null
        val user = ActivityUser()
        val weight = if (scaleWeightKg != null && VitaBridgeScaleWeightSync.isWeightSyncedFromScale(ctx)) {
            String.format(Locale.US, getString(R.string.vb_ui_s_d8d589be), scaleWeightKg)
        } else "${user.weightKg} kg"
        val steps = NumberFormat.getIntegerInstance().format(user.stepsGoal)
        binding.vbSettingsProfileSub.text = getString(R.string.vb_settings_profile_summary, user.heightCm, weight, steps)
    }

    private fun renderOutlets() {
        val ctx = context ?: return
        val configuration = VitaBridgePrefs(ctx)
        val store = VitaBridgeHealthStore(ctx)
        val webhook = configuration.webhookEnabled && configuration.webhookUrl.isNotBlank()
        val file = configuration.safEnabled && configuration.safTreeUri.isNotBlank()
        val warning = store.hasAnyActionNeeded(configuration)
        val summary = when {
            webhook && file -> R.string.vb_settings_outlets_both
            webhook -> R.string.vb_settings_outlets_webhook
            file -> R.string.vb_settings_outlets_file
            else -> R.string.vb_settings_outlets_inactive
        }
        outletsSummary?.setText(summary)
        outletsLamp?.isVisible = warning || webhook || file
        outletsLamp?.setLamp(
            if (warning) VitaBridgeStatusLampView.Kind.WARN else VitaBridgeStatusLampView.Kind.OK,
            getString(if (warning) R.string.vb_settings_outlets_warning else R.string.vb_settings_enabled_outlets)
        )
    }

    private fun loadPermissionStatus() {
        val ctx = requireContext()
        statusJob?.cancel()
        statusJob = viewLifecycleOwner.lifecycleScope.launch {
            val count = VitaBridgeHealthConnectUiHelper.readPermissionCount(ctx)
            healthLamp?.setLamp(
                if (count > 0) VitaBridgeStatusLampView.Kind.OK else VitaBridgeStatusLampView.Kind.OFF,
                if (count >= 0) getString(R.string.vb_settings_hc_count, count, VitaBridgeHealthReader.SUPPORTED_RECORD_TYPES.size)
                else getString(R.string.vb_settings_hc_unavailable),
            )
            val pending = VitaBridgeKeepAliveHelper.evaluateFull(ctx).pendingCount
            keepAliveLamp?.setLamp(
                if (pending == 0) VitaBridgeStatusLampView.Kind.OK else VitaBridgeStatusLampView.Kind.WARN,
                if (pending == 0) getString(R.string.vb_settings_checks_ok)
                else getString(R.string.vb_settings_checks_pending, pending),
            )
        }
    }
}

// Wallpaper colors use the system theme. Keep the prior theme for fixed-color presets.
internal const val PREF_STATIC_THEME = "vitabridge_theme_before_dynamic"

/** Shared with the compatibility notification settings page. */
internal fun VitaBridgeSettingsPage.notificationSchedule(card: LinearLayout, prefs: SharedPreferences): View {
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
