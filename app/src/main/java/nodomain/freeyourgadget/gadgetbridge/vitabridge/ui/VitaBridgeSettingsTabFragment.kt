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
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.SettingsActivity
import nodomain.freeyourgadget.gadgetbridge.databinding.FragmentVbSettingsBinding
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.AppTheme
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.ThemeEntryPoint
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.ThemeSettingsDataSource
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeAppUpdater
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthReader
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeNotificationWatchdog
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeProfileAvatarHelper
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScaleWeightSync
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWeatherPolicy
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWeatherWorker
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsSearchIndex.Area
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsSearchIndex.Entry
import java.text.NumberFormat
import java.util.Locale

class VitaBridgeSettingsTabFragment : Fragment(), VitaBridgeScrollableTab {
    private var _binding: FragmentVbSettingsBinding? = null
    private val prefs get() = PreferenceManager.getDefaultSharedPreferences(requireContext())
    private var page: VitaBridgeSettingsPage? = null
    private val searchRows = mutableMapOf<Entry, View>()
    private var notificationLamp: VitaBridgeStatusLampView? = null
    private var notificationSummary: TextView? = null
    private var healthLamp: VitaBridgeStatusLampView? = null
    private var outletsLamp: VitaBridgeStatusLampView? = null
    private var outletsSummary: TextView? = null
    private var weatherSummary: TextView? = null
    private var todayLayoutValue: TextView? = null
    private var moreDisplayGroup: LinearLayout? = null
    private var moreDisplayArrow: android.widget.ImageView? = null
    private var moreDisplayExpanded = false
    private var aboutSummary: TextView? = null
    private var keepAliveLamp: VitaBridgeStatusLampView? = null
    private var statusJob: Job? = null

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            renderProfile()
            renderOutlets()
            renderWeatherSummary()
        }
    }

    private val searchLauncher = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            VitaBridgeSettingsSearchIndex.find(
                result.data?.getStringExtra(VitaBridgeSettingsSearchActivity.EXTRA_ENTRY)
            )?.let(::revealSearchResult)
        }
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
        binding.vbSettingsBrandIconCard.apply {
            clipToOutline = true
            setOnClickListener { openPage(Entry.ABOUT) }
        }

        val settings = VitaBridgeSettingsPage(ctx, binding.vbSettingsSections)
        page = settings
        buildDailyServices(settings)
        buildHealth(settings)
        buildPreferences(settings)
        val footer = settings.section(topMarginDp = 16)
        aboutSummary = navRow(settings, footer, Entry.ABOUT, getString(R.string.vb_settings_about_hint))
        settings.divider(footer)
        navRow(settings, footer, Entry.ADVANCED, getString(R.string.vb_settings_advanced_hint))
        if (BuildConfig.DEBUG && VitaBridgeUiMode.isEnabled()) {
            invokeSettingsDebugHook(ctx, settings, footer)
        }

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
        applyContrastingCardStrokes(view)
    }

    override fun onResume() {
        super.onResume()
        _binding?.root?.let(::applyContrastingCardStrokes)
        renderProfile()
        renderOutlets()
        renderNotificationStatus()
        renderWeatherSummary()
        renderTodayLayout()
        renderAboutUpdateHint()
        loadPermissionStatus()
    }

    override fun onDestroyView() {
        LocalBroadcastManager.getInstance(requireContext()).unregisterReceiver(receiver)
        searchRows.clear()
        page = null
        notificationLamp = null
        notificationSummary = null
        healthLamp = null
        outletsLamp = null
        outletsSummary = null
        weatherSummary = null
        todayLayoutValue = null
        moreDisplayGroup = null
        moreDisplayArrow = null
        aboutSummary = null
        keepAliveLamp = null
        _binding = null
        super.onDestroyView()
    }

    override fun onVitaBridgeTabReselected() {
        _binding?.vbSettingsScroll?.smoothScrollTo(0, 0)
    }

    private fun revealSearchResult(entry: Entry) {
        if (entry == Entry.AMOLED || entry == Entry.CONTRAST) {
            setMoreDisplayExpanded(true)
        }
        searchRows[entry]?.let { page?.reveal(it) }
    }

    private fun setMoreDisplayExpanded(expanded: Boolean) {
        moreDisplayExpanded = expanded
        moreDisplayGroup?.isVisible = expanded
        moreDisplayArrow?.rotation = if (expanded) 270f else 90f
    }

    private fun openPage(entry: Entry) = VitaBridgeSettingsSearchActivity.openPage(requireContext(), entry)

    private fun navRow(
        page: VitaBridgeSettingsPage,
        card: LinearLayout,
        entry: Entry,
        subtitle: String? = null,
        trailing: View? = null,
    ) = page.row(card, requireContext().settingsTitle(entry), subtitle, trailing = trailing) { openPage(entry) }

    private fun buildDailyServices(page: VitaBridgeSettingsPage) {
        val ctx = requireContext()
        val card = page.section(getString(R.string.vb_settings_area_daily_services), topMarginDp = 0)
        val lamp = VitaBridgeStatusLampView(ctx)
        notificationLamp = lamp
        notificationSummary = navRow(
            page, card, Entry.NOTIFICATIONS, getString(R.string.vb_settings_notifications_hint), lamp,
        )
        renderNotificationStatus()
        page.divider(card)
        val keepAlive = VitaBridgeStatusLampView(ctx)
        keepAliveLamp = keepAlive
        keepAlive.bindChecking()
        navRow(page, card, Entry.KEEP_ALIVE, getString(R.string.vb_settings_keep_alive_hint), keepAlive)
        page.divider(card)
        weatherSummary = page.row(card, ctx.settingsTitle(Area.WEATHER), "") {
            startActivity(VitaBridgeSettingsGroupActivity.createIntent(ctx, VitaBridgeSettingsGroupActivity.MODE_WEATHER))
        }
        renderWeatherSummary()
    }

    private fun renderNotificationStatus() {
        val ctx = context ?: return
        val granted = VitaBridgeNotificationWatchdog.hasNotificationListenerPermission(ctx)
        val bound = granted && VitaBridgeNotificationWatchdog.isListenerConnected()
        val hasPairedWearables = GBApplication.app().deviceManager.devices.isNotEmpty()
        val decision = VitaBridgeStatusLampRules.resolveNotificationForward(
            listenerGranted = granted,
            listenerBound = bound,
            hasPairedWearables = hasPairedWearables,
        )
        notificationLamp?.bind(decision)
        val ready = decision.state == LampState.OK
        notificationSummary?.apply {
            setText(if (ready) R.string.vb_settings_notifications_hint else R.string.vb_settings_notifications_repair_hint)
            setTextColor(page?.color(if (ready) R.color.vb_ink3 else R.color.vb_amber_ink) ?: return@apply)
        }
    }

    private fun buildHealth(page: VitaBridgeSettingsPage) {
        val ctx = requireContext()
        val card = page.section(ctx.settingsTitle(Area.HEALTH))
        val hcLamp = VitaBridgeStatusLampView(ctx)
        healthLamp = hcLamp
        hcLamp.bindChecking()
        navRow(page, card, Entry.HEALTH_CONNECT, getString(R.string.vb_settings_hc_hint), hcLamp)
        page.divider(card)
        val outletState = VitaBridgeStatusLampView(ctx)
        outletsLamp = outletState
        outletsSummary = navRow(page, card, Entry.OUTLETS, "", outletState)
        page.divider(card)
        navRow(page, card, Entry.BACKUP, getString(R.string.vb_settings_backup_hint))
    }

    private fun buildPreferences(page: VitaBridgeSettingsPage) {
        val ctx = requireContext()
        val card = page.section(getString(R.string.vb_settings_area_appearance_habits))

        // 1. Today layout (restored to top-level settings)
        val (selection, plans) = VitaBridgePrefs(ctx).readTodayLayout()
        todayLayoutValue = page.choiceRow(
            card,
            ctx.settingsTitle(Entry.TODAY_LAYOUT),
            VitaBridgeTodayManagerSheet.selectionLabel(selection, plans, ctx),
        ) {
            VitaBridgeTodayManagerSheet.show(ctx) { renderTodayLayout() }
        }
        rememberRow(card, Entry.TODAY_LAYOUT)
        page.divider(card)

        // 2. Theme mode (inline 3-segment sliding switch)
        val repository = ThemeEntryPoint.themeRepository(ctx)
        val themePrefs = ThemeSettingsDataSource(prefs)
        val themes = listOf(AppTheme.SYSTEM, AppTheme.LIGHT, AppTheme.DARK)
        val labels = listOf(R.string.vb_ui_s_f4bbd91f, R.string.vb_ui_s_80ec9e2b, R.string.vb_ui_s_30b2c979).map(::getString)
        fun themeIndex(): Int = themes.indexOf(repository.getSelectedTheme()).coerceAtLeast(0)
        var amoledSwitch: androidx.appcompat.widget.SwitchCompat? = null
        var amoledSub: TextView? = null
        page.segmentedRow(
            card,
            ctx.settingsTitle(Entry.THEME),
            labels,
            selectedIndex = themeIndex(),
            stacked = true,
            slideSelection = true,
        ) { index ->
            val target = themes[index]
            if (target != repository.getSelectedTheme()) {
                repository.setSelectedTheme(target)
                val darkEnabled = target != AppTheme.LIGHT
                amoledSwitch?.isEnabled = darkEnabled
                amoledSub?.setText(if (darkEnabled) R.string.vb_ui_s_e924e312 else R.string.vb_ui_s_7b681e76)
            }
        }
        rememberRow(card, Entry.THEME)
        page.divider(card)

        // 3. App language (inline 2-segment sliding switch)
        val languageTitle = ctx.settingsTitle(Entry.LANGUAGE)
        val langOptions = VitaBridgeLanguageOptions.displayOrder
        val currentLangIdx = langOptions.indexOf(VitaBridgeLanguageOptions.storedOption(ctx)).coerceAtLeast(0)
        page.segmentedRow(
            card,
            languageTitle,
            langOptions.map { it.label },
            selectedIndex = currentLangIdx,
            stacked = false,
            slideSelection = true,
        ) { index ->
            val picked = langOptions[index]
            if (picked != VitaBridgeLanguageOptions.storedOption(ctx)) {
                VitaBridgeLanguageOptions.applyLanguage(requireActivity(), picked)
            }
        }
        rememberRow(card, Entry.LANGUAGE)
        page.divider(card)

        // 4. Measurement units (single-layer bottom sheet with 3 inline sliding controls)
        val units = listOf(
            choices(SettingsActivity.PREF_UNIT_DISTANCE, "metric", R.array.pref_entries_unit_system, R.array.pref_values_unit_system),
            choices(SettingsActivity.PREF_UNIT_WEIGHT, "kilogram", R.array.weight_scale_units, R.array.weight_scale_values),
            choices(SettingsActivity.PREF_UNIT_TEMPERATURE, "celsius", R.array.temperature_scales, R.array.temperature_scales_values),
        )
        lateinit var unitsValue: TextView
        unitsValue = page.choiceRow(
            card, ctx.settingsTitle(Entry.UNITS), unitsSummary(units), getString(R.string.vb_settings_units_hint),
        ) {
            showUnitsSheet(ctx, units) {
                unitsValue.text = unitsSummary(units)
            }
        }
        rememberRow(card, Entry.UNITS)
        page.divider(card)

        // 5. Collapsed "More display options" (AMOLED pure black + card contrast)
        val group = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            isVisible = moreDisplayExpanded
        }
        moreDisplayGroup = group
        moreDisplayArrow = page.disclosureRow(
            card,
            getString(R.string.vb_settings_more_display_title),
            getString(R.string.vb_settings_more_display_collapsed),
            expanded = moreDisplayExpanded,
        ) { expanded ->
            moreDisplayExpanded = expanded
            group.isVisible = expanded
        }
        page.divider(group)
        val dark = page.isDark
        val amoledAvailable = dark || repository.getSelectedTheme() != AppTheme.LIGHT
        val amoled = page.toggle(
            group,
            ctx.settingsTitle(Entry.AMOLED),
            themePrefs.isAmoledBlack(),
            getString(if (amoledAvailable) R.string.vb_ui_s_e924e312 else R.string.vb_ui_s_7b681e76),
            enabled = amoledAvailable,
        ) {
            prefs.edit { putBoolean(ThemeSettingsDataSource.PREF_AMOLED_BLACK, it) }
        }
        amoledSwitch = amoled
        val amoledRow = amoled.parent as View
        amoledSub = (amoledRow as? ViewGroup)?.findViewWithTag<TextView>("vb_row_subtitle")
        searchRows[Entry.AMOLED] = amoledRow
        page.divider(group)
        val contrast = page.toggle(
            group,
            ctx.settingsTitle(Entry.CONTRAST),
            repository.areContrastingSurfacesEnabled(dark),
            getString(R.string.vb_ui_s_54df3576),
        ) {
            repository.setContrastingSurfacesEnabled(it)
        }
        searchRows[Entry.CONTRAST] = contrast.parent as View
        card.addView(group)
    }

    private fun showUnitsSheet(
        ctx: Context,
        units: List<PreferenceChoices>,
        onUpdated: () -> Unit,
    ) {
        val sheet = VitaBridgeBottomSheet.create(
            context = ctx,
            title = ctx.settingsTitle(Entry.UNITS),
            subtitle = getString(R.string.vb_settings_units_sheet_subtitle),
            scrollable = true,
        )
        val (card, rows) = VitaBridgeSurfaces.cardContainer(ctx, VitaBridgeSurfaces.Level.NESTED)
        val sheetPage = VitaBridgeSettingsPage(ctx, rows)
        val titles = listOf(
            getString(R.string.vb_ui_s_c56afacf),
            getString(R.string.vb_ui_s_38161bc2),
            getString(R.string.vb_ui_s_1afffb44),
        )
        units.forEachIndexed { idx, unit ->
            if (idx > 0) sheetPage.divider(rows)
            val labels = unit.options.map { it.second }
            val selectedIdx = unit.options.indexOfFirst { it.first == unit.value }.coerceAtLeast(0)
            sheetPage.segmentedRow(
                rows,
                titles[idx],
                labels,
                selectedIndex = selectedIdx,
                stacked = labels.size >= 3,
                slideSelection = true,
            ) { picked ->
                val value = unit.options[picked].first
                if (value != unit.value) {
                    unit.value = value
                    prefs.edit { putString(unit.key, value) }
                    GBApplication.deviceService().onSendConfiguration(unit.key)
                    onUpdated()
                }
            }
        }
        sheet.body.addView(card)
        sheet.show()
    }

    private fun renderTodayLayout() {
        val ctx = context ?: return
        val valueView = todayLayoutValue ?: return
        val (selection, plans) = VitaBridgePrefs(ctx).readTodayLayout()
        valueView.text = VitaBridgeTodayManagerSheet.selectionLabel(selection, plans, ctx)
    }

    private fun renderWeatherSummary() {
        val ctx = context ?: return
        val sub = weatherSummary ?: return
        val enabled = prefs.getBoolean(VitaBridgeWeatherWorker.ENABLED, false)
        sub.text = if (enabled) {
            val hours = (VitaBridgeWeatherPolicy.getIntervalMinutes(ctx) / 60).coerceAtLeast(1)
            getString(R.string.vb_settings_weather_summary_on, hours)
        } else {
            getString(R.string.vb_settings_weather_summary_off)
        }
    }

    private fun rememberRow(card: LinearLayout, entry: Entry) {
        searchRows[entry] = card.getChildAt(card.childCount - 1)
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
        VitaBridgeDialogs.showSingleChoice(
            requireContext(), title, labels.map { VitaBridgeDialogs.ChoiceItem(it) }, selected, onSelect = onSelect,
        )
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
        val webhookConfigured = configuration.webhookUrl.isNotBlank()
        val safConfigured = configuration.safTreeUri.isNotBlank()
        val webhook = configuration.webhookEnabled && webhookConfigured
        val file = configuration.safEnabled && safConfigured
        val actionNeeded = store.countActionNeededSinks(configuration)
        val summary = when {
            webhook && file -> R.string.vb_settings_outlets_both
            webhook -> R.string.vb_settings_outlets_webhook
            file -> R.string.vb_settings_outlets_file
            else -> R.string.vb_settings_outlets_inactive
        }
        outletsSummary?.setText(summary)
        // The lamp stays visible while disabled: it must read a calm grey "未开启", never green.
        val decision = VitaBridgeStatusLampRules.resolveOutletsSummary(
            webhookEnabled = configuration.webhookEnabled,
            webhookConfigured = webhookConfigured,
            safEnabled = configuration.safEnabled,
            safConfigured = safConfigured,
            actionNeededCount = actionNeeded,
        )
        outletsLamp?.isVisible = true
        outletsLamp?.bind(decision)
    }

    private fun renderAboutUpdateHint() {
        val ctx = context ?: return
        val sub = aboutSummary ?: return
        val newerTag = VitaBridgeAppUpdater.hasCachedNewerUpdate(ctx)
        if (newerTag != null) {
            sub.text = getString(R.string.vb_update_settings_hint, newerTag)
            sub.setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.vb_teal_ink))
        } else {
            sub.text = getString(R.string.vb_settings_about_hint)
            sub.setTextColor(androidx.core.content.ContextCompat.getColor(ctx, R.color.vb_ink3))
        }
    }

    private fun loadPermissionStatus() {
        val ctx = requireContext()
        statusJob?.cancel()
        statusJob = viewLifecycleOwner.lifecycleScope.launch {
            val count = VitaBridgeHealthConnectUiHelper.readPermissionCount(ctx)
            healthLamp?.bind(
                VitaBridgeStatusLampRules.resolveHealthConnect(
                    grantedCount = count,
                    totalCount = VitaBridgeHealthReader.SUPPORTED_RECORD_TYPES.size,
                )
            )
            keepAliveLamp?.bind(VitaBridgeKeepAliveHelper.evaluateSummary(ctx).decision)
        }
    }

    private fun invokeSettingsDebugHook(ctx: Context, settings: VitaBridgeSettingsPage, footer: LinearLayout) {
        runCatching {
            val clazz = Class.forName(DEBUG_SETTINGS_ENTRY_CLASS)
            clazz.getMethod(
                "appendDebugCard",
                Context::class.java,
                Any::class.java,
                LinearLayout::class.java,
            ).invoke(null, ctx, settings, footer)
        }
    }

    companion object {
        private const val DEBUG_SETTINGS_ENTRY_CLASS =
            "nodomain.freeyourgadget.gadgetbridge.vitabridge.debug.VitaBridgeSettingsDebugEntry"
    }
}
