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

import android.annotation.SuppressLint
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceManager
import androidx.preference.PreferenceScreen
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettings
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsScreen
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.SettingsRenderHost
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.DeviceSetting
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.DeviceSettingRenderer
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.DeviceSettingsRefreshHandle
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.DeviceSettingsSpec
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.FilePickerSetting
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.FolderPickerSetting
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.GroupSetting
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.ScreenSetting
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.XmlScreenSetting
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.Prefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScalePowerManager
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.VitaBridgeDeviceBatteryMapper
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.VitaBridgeDeviceSurfaceTheme
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.VitaBridgeDeviceTileCatalog
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.VitaBridgeDeviceTileManageSheet
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices.VitaBridgeDeviceTileStore
import org.slf4j.LoggerFactory

/**
 * Organizes device-specific settings screens for VitaBridge V3:
 * - Root screen (`rootKey == null`):
 *   1. Hides non-functional upstream screens (`pref_screen_device_card`, `pref_screen_activity_info`).
 *   2. Folds technical/low-frequency screens into a collapsible bottom card ("高级与维护").
 *   3. Regroups flat top-level preferences into 3 semantic cards:
 *      - 健康与监测 (order 100)
 *      - 提醒与交互 (order 200)
 *      - 显示与通用 (order 300)
 * - Sub-screens (`rootKey != null`):
 *   - Wraps long flat uncategorized sub-screens into logical VitaBridge cards so
 *     Huawei/Xiaomi settings sub-screens never render as raw ungrouped walls.
 */
object VitaBridgeDeviceSpecificSettingsGrouper {

    private val LOG = LoggerFactory.getLogger(VitaBridgeDeviceSpecificSettingsGrouper::class.java)
    private const val SEARCH_PREFERENCE_KEY = "searchPreference"
    private const val KEY_DEVELOPER_SCREEN = "pref_screen_developer"
    private const val KEY_DEVELOPER_CARD = "vb_dev_settings_developer_cat"
    private const val KEY_INITIAL_PREFS_CARD = "vb_dev_settings_initial_prefs_cat"
    private const val KEY_TILE_MANAGE_CARD = "vb_dev_settings_tiles_cat"
    private val HIDDEN_ROOT_KEYS = setOf(
        "pref_screen_device_card",
        "pref_screen_activity_info",
        "pref_screen_dashboard",
    )
    internal val FOLDED_ADVANCED_KEYS = setOf(
        KEY_DEVELOPER_SCREEN,
        "pref_screen_advanced_settings",
        "pref_screen_experimental",
        "pref_screen_connection",
        "pref_screen_authentication",
        "pref_screen_internet",
        "pref_screen_battery",
        "pref_screen_location",
        "pref_screen_permissions",
        "pref_device_permissions",
    )
    private val RETAINED_SCREEN_KEYS = HIDDEN_ROOT_KEYS + FOLDED_ADVANCED_KEYS

    private const val MIN_PREFERENCES_TO_GROUP = 4
    private const val MIN_FLAT_TO_GROUP = 3

    class PromotedSettings internal constructor() {
        internal val semanticHints = mutableMapOf<Preference, String>()
        internal val refreshHandles = mutableListOf<DeviceSettingsRefreshHandle>()
        internal val connectedOnly = mutableListOf<Preference>()

        fun refresh() = refreshHandles.forEach { it.run() }

        fun cleanup() = refreshHandles.forEach { it.cleanup() }

        fun updateConnection(connected: Boolean) {
            for (preference in connectedOnly) {
                val parent = preference.parent ?: continue
                // Preserve the leaf's own enabled state, permission gates and explicit dependency.
                preference.onParentChanged(parent, !connected || parent.shouldDisableDependents())
            }
        }
    }

    @JvmStatic
    fun registeredScreenContent(settings: DeviceSpecificSettings, key: String): List<Int> {
        val placeholder = DeviceSpecificSettingsScreen.fromKey(key)?.xml
        return settings.getScreen(key).orEmpty().filter { it != placeholder }
    }

    /** Runs during preference creation, before the hierarchy is attached and listeners are wired. */
    @JvmStatic
    fun flattenShallowScreens(
        screen: PreferenceScreen?,
        settings: DeviceSpecificSettings,
        modelSpec: DeviceSettingsSpec?,
        host: SettingsRenderHost,
    ): PromotedSettings {
        val result = PromotedSettings()
        if (!VitaBridgeUiMode.isEnabled() || screen == null) return result

        val connectedKeys = settings.connectedPreferences.toSet()
        val conditionalGroups = modelSpec?.items.orEmpty().asSequence()
            .flatMap(::modelTree)
            .filterIsInstance<GroupSetting>()
            .filter { it.visibleWhen != null || (it is ScreenSetting && it.enabled != null) }
            .map { it.key }.toSet()

        fun flatten(group: PreferenceGroup) {
            val siblings = children(group)
            val reordered = siblings.flatMap { child ->
                when (child) {
                    is PreferenceCategory -> {
                        flatten(child)
                        listOf(child)
                    }
                    is PreferenceScreen -> promoteScreen(
                        screen, group, child, settings, modelSpec, host, connectedKeys, conditionalGroups, result,
                    ) ?: listOf(child)
                    else -> listOf(child)
                }
            }
            if (siblings != reordered) reordered.forEachIndexed { index, preference -> preference.order = index }
        }

        flatten(screen)
        return result
    }

    private fun promoteScreen(
        root: PreferenceScreen,
        parent: PreferenceGroup,
        screen: PreferenceScreen,
        settings: DeviceSpecificSettings,
        modelSpec: DeviceSettingsSpec?,
        host: SettingsRenderHost,
        connectedKeys: Set<String>,
        conditionalGroups: Set<String>,
        result: PromotedSettings,
    ): List<Preference>? {
        val key = screen.key
        if (key in RETAINED_SCREEN_KEYS || !canRemoveWrapper(screen, conditionalGroups) ||
            screen.intent != null || !screen.fragment.isNullOrBlank() || screen.onPreferenceClickListener != null
        ) return null

        val inlineLeaves = leaves(screen, conditionalGroups, connectedKeys) ?: return null
        if (inlineLeaves.count { it.isVisible } > 3) return null
        val modelChildren = key?.let { modelSpec?.findScreen(it)?.children }.orEmpty()
        val missingModelChildren = modelChildren.takeIf { screen.preferenceCount == 0 }.orEmpty()
        // Probe only self-contained rows. Picker launchers are registered on the real host during
        // rendering, so only move those rows when the model has already rendered them inline.
        if (missingModelChildren.asSequence().flatMap(::modelTree).any {
                it is ScreenSetting || it is XmlScreenSetting || it is FilePickerSetting || it is FolderPickerSetting
            }
        ) return null
        val xmlResources = key?.let { registeredScreenContent(settings, it) }.orEmpty()

        val scratch = if (xmlResources.isNotEmpty() || missingModelChildren.isNotEmpty()) {
            try {
                ScratchScreen(root, host, missingModelChildren, xmlResources)
            } catch (exception: RuntimeException) {
                LOG.warn("Could not inspect device settings screen {}", key, exception)
                return null
            }
        } else null
        try {
            val xmlAndModelLeaves = scratch?.let { leaves(it.screen, conditionalGroups, connectedKeys) ?: return null }.orEmpty()
            val promoted = inlineLeaves + xmlAndModelLeaves
            if (promoted.count { it.isVisible } !in 1..3) return null

            val removed = tree(screen).toSet()
            val removedKeys = removed.mapNotNull { it.key }.toSet()
            val outer = tree(root).filterNot { it in removed }.toList()
            val outerKeys = outer.mapNotNull { it.key }.toSet()
            val promotedKeys = promoted.mapNotNull { it.key }
            if (promotedKeys.size != promotedKeys.toSet().size || promotedKeys.any { it in outerKeys }) return null

            val retainedKeys = outerKeys + promotedKeys
            if (promoted.any { !it.dependency.isNullOrEmpty() && it.dependency !in retainedKeys } ||
                outer.any { it.dependency in removedKeys && it.dependency !in promotedKeys }
            ) return null

            // Keep the actual renderer objects and their change/visibility bindings.
            val ordered = partitionPreferences(promoted) { 0 }.getValue(0)
            val hint = "${screen.key.orEmpty()} ${screen.title ?: ""}"
            ordered.asReversed().forEach { it.parent?.removePreference(it) }
            parent.removePreference(screen)
            scratch?.applyDefaults()
            ordered.forEach { preference ->
                parent.addPreference(preference)
                result.semanticHints[preference] = hint
                if (key in connectedKeys && preference.key !in connectedKeys) {
                    result.connectedOnly.add(preference)
                }
            }
            scratch?.takeRefreshHandle()?.let(result.refreshHandles::add)
            return ordered
        } finally {
            scratch?.takeRefreshHandle()?.cleanup()
        }
    }

    private fun canRemoveWrapper(preference: Preference, conditionalGroups: Set<String>): Boolean =
        preference.isVisible && !preference.shouldDisableDependents() &&
            preference.dependency.isNullOrEmpty() && preference.key !in conditionalGroups

    private fun leaves(
        group: PreferenceGroup,
        conditionalGroups: Set<String>,
        connectedKeys: Set<String>,
    ): List<Preference>? = buildList {
        for (child in children(group)) {
            when {
                child is PreferenceCategory -> {
                    val nested = leaves(child, conditionalGroups, connectedKeys) ?: return null
                    if (nested.isEmpty()) continue
                    // The category would be discarded. Keep its screen when the category is
                    // carrying a policy that cannot be reproduced by moving the leaves alone.
                    if (!canRemoveWrapper(child, conditionalGroups) || child.key in connectedKeys) return null
                    addAll(nested)
                }
                child is PreferenceGroup -> return null
                child.key != SEARCH_PREFERENCE_KEY -> add(child)
            }
        }
    }

    private fun children(group: PreferenceGroup): List<Preference> =
        (0 until group.preferenceCount).map(group::getPreference).sorted()

    private fun tree(preference: Preference): Sequence<Preference> = sequence {
        yield(preference)
        if (preference is PreferenceGroup) children(preference).forEach { yieldAll(tree(it)) }
    }

    private fun modelTree(setting: DeviceSetting): Sequence<DeviceSetting> = sequence {
        yield(setting)
        if (setting is GroupSetting) setting.children.forEach { yieldAll(modelTree(it)) }
    }

    /** Isolates speculative XML and model defaults until the candidate passes validation. */
    @SuppressLint("RestrictedApi")
    private class ScratchScreen(
        root: PreferenceScreen,
        host: SettingsRenderHost,
        modelChildren: List<DeviceSetting>,
        resources: List<Int>,
    ) {
        private val context = root.context
        private val livePrefs = requireNotNull(root.preferenceManager.sharedPreferences)
        private val defaults = livePrefs.edit()
        private val stagedEditor = object : SharedPreferences.Editor {
            override fun putString(key: String?, value: String?) = apply { defaults.putString(key, value) }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { defaults.putStringSet(key, values) }
            override fun putInt(key: String?, value: Int) = apply { defaults.putInt(key, value) }
            override fun putLong(key: String?, value: Long) = apply { defaults.putLong(key, value) }
            override fun putFloat(key: String?, value: Float) = apply { defaults.putFloat(key, value) }
            override fun putBoolean(key: String?, value: Boolean) = apply { defaults.putBoolean(key, value) }
            override fun remove(key: String?) = apply { defaults.remove(key) }
            override fun clear() = apply { defaults.clear() }
            override fun apply() = Unit
            override fun commit() = true
        }
        private val scratchPrefs = object : SharedPreferences by livePrefs {
            override fun edit() = stagedEditor
        }
        private val manager = PreferenceManager(object : ContextWrapper(context) {
            override fun getSharedPreferences(name: String?, mode: Int): SharedPreferences = scratchPrefs
        })
        val screen: PreferenceScreen = manager.createPreferenceScreen(context)
        private var refreshHandle: DeviceSettingsRefreshHandle? = null

        init {
            manager.setPreferences(screen)
            try {
                if (modelChildren.isNotEmpty()) {
                    refreshHandle = DeviceSettingRenderer.render(modelChildren, screen, Prefs(livePrefs), host)
                }
                resources.forEach { manager.inflateFromResource(context, it, screen) }
            } catch (exception: RuntimeException) {
                takeRefreshHandle()?.cleanup()
                throw exception
            }
        }

        fun applyDefaults() = defaults.apply()

        fun takeRefreshHandle(): DeviceSettingsRefreshHandle? = refreshHandle.also { refreshHandle = null }
    }

    @JvmStatic
    fun groupIntoThreeCards(screen: PreferenceScreen?, promoted: PromotedSettings) {
        groupIntoThreeCards(screen, promoted, null)
    }

    @JvmStatic
    fun groupIntoThreeCards(
        screen: PreferenceScreen?,
        promoted: PromotedSettings,
        device: GBDevice?,
    ) {
        if (!VitaBridgeUiMode.isEnabled() || screen == null) return
        val ctx = screen.context

        // 0) Top quick-tile management synergy card (when a concrete device with an address is available).
        if (device != null && !device.address.isNullOrBlank() && screen.findPreference<Preference>(KEY_TILE_MANAGE_CARD) == null) {
            addDeviceHeaderCard(screen, device)
        }

        // 1) Remove dead upstream screens anywhere in the root tree.
        removeHiddenKeys(screen)

        // 2) Fold technical/low-frequency screens at the bottom ONLY if normal settings remain visible.
        val reservedCardKeys = setOf(KEY_DEVELOPER_CARD, KEY_INITIAL_PREFS_CARD, KEY_TILE_MANAGE_CARD)
        val alreadyFolded = screen.findPreference<Preference>(KEY_DEVELOPER_CARD) != null
        val foldedPrefs = if (!alreadyFolded) {
            val candidates = findFoldablePreferences(screen)
            val remainingVisible = countVisibleLeavesOutside(screen, candidates.toSet(), reservedCardKeys)
            if (candidates.isNotEmpty() && remainingVisible > 0) {
                candidates.onEach { it.parent?.removePreference(it) }
            } else {
                emptyList()
            }
        } else emptyList()

        // 3) Fold one-time initial/setup preferences cleanly ONLY if regular high-frequency settings remain.
        val alreadyInitialFolded = screen.findPreference<Preference>(KEY_INITIAL_PREFS_CARD) != null
        val initialFoldedPrefs = if (!alreadyInitialFolded) {
            val candidates = findInitialSetupPreferences(screen, promoted, reservedCardKeys)
            val remainingVisible = countVisibleLeavesOutside(screen, candidates.toSet(), reservedCardKeys)
            if (candidates.isNotEmpty() && remainingVisible > 0) {
                candidates.onEach { it.parent?.removePreference(it) }
            } else {
                emptyList()
            }
        } else emptyList()

        val topLevel = children(screen).filter { it.key !in reservedCardKeys }
        val categories = topLevel.filterIsInstance<PreferenceCategory>()
        val nonEmptyCategories = categories.filter { it.preferenceCount > 0 }
        val flatPrefs = topLevel.filter { it !is PreferenceCategory && it.key != SEARCH_PREFERENCE_KEY }

        val shouldRegroup = topLevel.size >= MIN_PREFERENCES_TO_GROUP &&
            !(nonEmptyCategories.size >= 2 && flatPrefs.size <= 1) &&
            flatPrefs.size >= MIN_FLAT_TO_GROUP

        if (shouldRegroup) {
            val pool = flatPrefs + nonEmptyCategories.flatMap(::children)
            val grouped = partitionPreferences(pool) { semanticBucket(it, promoted) }
            grouped.values.forEach { card -> card.asReversed().forEach { it.parent?.removePreference(it) } }

            categories.forEach(screen::removePreference)

            addCard(screen, "vb_dev_settings_health", ctx.getString(R.string.vb_r2_dev_settings_group_health), 100, grouped[0].orEmpty())
            addCard(screen, "vb_dev_settings_interactions", ctx.getString(R.string.vb_r2_dev_settings_group_interactions), 200, grouped[1].orEmpty())
            addCard(screen, "vb_dev_settings_display", ctx.getString(R.string.vb_r2_dev_settings_group_display), 300, grouped[2].orEmpty())
        }

        // 4) Append collapsible Setup & Preferences card (order 9000) above Advanced & Maintenance (order 9999).
        if (initialFoldedPrefs.isNotEmpty()) {
            addCollapsibleCard(
                screen = screen,
                categoryKey = KEY_INITIAL_PREFS_CARD,
                categoryTitle = ctx.getString(R.string.vb_r2_dev_settings_init_cat),
                toggleKey = "vb_dev_settings_initial_prefs_toggle",
                toggleTitle = ctx.getString(R.string.vb_r2_dev_settings_init_toggle_title),
                collapsedSummary = ctx.getString(R.string.vb_r2_dev_settings_init_toggle_collapsed, initialFoldedPrefs.size),
                expandedSummary = ctx.getString(R.string.vb_r2_dev_settings_init_toggle_expanded),
                order = 9000,
                prefs = initialFoldedPrefs,
            )
        }

        // 5) Append collapsible Advanced & Maintenance card strictly at the bottom (order 9999).
        if (foldedPrefs.isNotEmpty()) {
            addCollapsibleAdvancedCard(screen, foldedPrefs, ctx)
        }
    }

    private fun addDeviceHeaderCard(screen: PreferenceScreen, device: GBDevice) {
        val ctx = screen.context
        val address = device.address.orEmpty()
        val isScale = runCatching { VitaBridgeScalePowerManager.isScaleDevice(device) }.getOrDefault(false)
        val kind = runCatching { device.deviceCoordinator.getDeviceKind(device) }.getOrNull()
        val category = VitaBridgeDeviceSurfaceTheme.categoryFor(kind, isScale)
        val hasInlineSections = !isScale && (
            runCatching { VitaBridgeDeviceBatteryMapper.summarize(device).isMultiBattery }.getOrDefault(false) ||
                runCatching { device.isInitialized && device.deviceCoordinator.getQuickControls(device).isNotEmpty() }.getOrDefault(false)
            )
        val tileStore = VitaBridgeDeviceTileStore()

        fun tilesSummary(): String {
            val snapshot = VitaBridgeDeviceTileCatalog.snapshot(device)
            val resolved = snapshot.resolveSelection(tileStore.loadSelection(address), category, hasInlineSections)
            return if (resolved.isEmpty()) {
                ctx.getString(R.string.vb_devices_tiles_manage_empty)
            } else {
                resolved.joinToString(" · ") { status ->
                    runCatching { status.definition.titleProvider(ctx, device) }
                        .getOrElse { ctx.getString(status.definition.titleRes) }
                }
            }
        }

        val headerCat = PreferenceCategory(ctx).apply {
            key = KEY_TILE_MANAGE_CARD
            title = ctx.getString(R.string.vb_devices_tiles_manage_title)
            order = 10
            isIconSpaceReserved = false
        }
        screen.addPreference(headerCat)

        val managePref = Preference(ctx).apply {
            key = "vb_dev_settings_tiles_manage"
            title = ctx.getString(R.string.vb_devices_tiles_manage_title)
            summary = tilesSummary()
            order = 1
            isIconSpaceReserved = false
            setOnPreferenceClickListener {
                VitaBridgeDeviceTileManageSheet.show(ctx, device) {
                    summary = tilesSummary()
                }
                true
            }
        }
        headerCat.addPreference(managePref)

        if (isScale) {
            val scalePolicyPref = Preference(ctx).apply {
                key = "vb_dev_settings_scale_power_link"
                title = ctx.getString(R.string.vb_devices_tiles_scale_power)
                summary = runCatching {
                    val policy = VitaBridgeScalePowerManager.loadPolicy(ctx, address)
                    val awake = VitaBridgeScalePowerManager.isTemporarilyAwake(address)
                    VitaBridgeScalePowerManager.formatShortStatus(policy, awake, ctx)
                }.getOrElse { ctx.getString(R.string.vb_devices_tiles_scale_power_sub) }
                order = 2
                isIconSpaceReserved = false
                setOnPreferenceClickListener {
                    ctx.startActivity(
                        VitaBridgeSettingsGroupActivity.createIntent(
                            ctx,
                            VitaBridgeSettingsGroupActivity.MODE_SCALE_POWER,
                            address,
                        ),
                    )
                    true
                }
            }
            headerCat.addPreference(scalePolicyPref)
        }
    }

    @JvmStatic
    fun groupSubScreen(screen: PreferenceScreen?, rootKey: String?, promoted: PromotedSettings) {
        if (!VitaBridgeUiMode.isEnabled() || screen == null || rootKey.isNullOrBlank()) return
        val ctx = screen.context

        val topLevel = children(screen)
        val existingCategories = topLevel.filterIsInstance<PreferenceCategory>().filter { it.preferenceCount > 0 }
        val flatPrefs = topLevel.filter { it !is PreferenceCategory && it.key != SEARCH_PREFERENCE_KEY }

        // Skip if already categorized cleanly or too short.
        if (existingCategories.isNotEmpty() || flatPrefs.size < MIN_FLAT_TO_GROUP) return

        // Idempotency guard: if already grouped by VitaBridge, do not re-parent again.
        if (topLevel.any { it.key?.startsWith("vb_sub_${rootKey}_") == true }) return

        // For long flat sub-screens (>= 8 items), split semantically while keeping dependency
        // chains (parent switch + dependent children) strictly inside the same card.
        val grouped = partitionPreferences(flatPrefs) { if (flatPrefs.size >= 8) semanticBucket(it, promoted) else 0 }
        grouped.values.forEach { card -> card.asReversed().forEach(screen::removePreference) }
        if (grouped.size >= 2) {
            addCard(screen, "vb_sub_${rootKey}_health", ctx.getString(R.string.vb_r2_dev_settings_sub_health), 100, grouped[0].orEmpty())
            addCard(screen, "vb_sub_${rootKey}_interactions", ctx.getString(R.string.vb_r2_dev_settings_sub_interactions), 200, grouped[1].orEmpty())
            addCard(screen, "vb_sub_${rootKey}_other", ctx.getString(R.string.vb_r2_dev_settings_sub_other), 300, grouped[2].orEmpty())
            return
        }

        val cardTitle = screen.title?.toString()?.takeIf { it.isNotBlank() }
            ?: ctx.getString(R.string.vb_r2_dev_settings_sub_default_title)
        addCard(screen, "vb_sub_${rootKey}_all", cardTitle, 100, grouped.values.single())
    }

    private fun removeHiddenKeys(group: PreferenceGroup) {
        val children = (0 until group.preferenceCount).map { group.getPreference(it) }
        for (child in children) {
            if (child.key in HIDDEN_ROOT_KEYS) {
                group.removePreference(child)
            } else if (child is PreferenceGroup && child !is PreferenceScreen) {
                removeHiddenKeys(child)
            }
        }
    }

    private fun findFoldablePreferences(group: PreferenceGroup): List<Preference> = buildList {
        val list = (0 until group.preferenceCount).map { group.getPreference(it) }
        for (child in list) {
            if (child.key in FOLDED_ADVANCED_KEYS) {
                add(child)
            } else if (child is PreferenceCategory) {
                addAll(findFoldablePreferences(child))
            }
        }
    }

    private fun findInitialSetupPreferences(
        screen: PreferenceScreen,
        promoted: PromotedSettings,
        reservedCardKeys: Set<String>,
    ): List<Preference> {
        val allVisible = mutableListOf<Preference>()
        fun collect(group: PreferenceGroup) {
            for (i in 0 until group.preferenceCount) {
                val child = group.getPreference(i)
                if (child.key in reservedCardKeys || child.key == SEARCH_PREFERENCE_KEY) continue
                if (child is PreferenceCategory) {
                    collect(child)
                } else {
                    allVisible.add(child)
                }
            }
        }
        collect(screen)

        val candidates = allVisible.filter { isInitialSetupCandidate(it, promoted) }.toMutableList()
        if (candidates.isEmpty()) return emptyList()

        // Drop any candidate whose dependency chain crosses between folded and unfolded groups.
        var changed = true
        while (changed) {
            changed = false
            val candidateKeys = candidates.mapNotNull { it.key }.toSet()
            val outsideKeys = allVisible.filterNot { it in candidates }.mapNotNull { it.key }.toSet()
            val toRemove = candidates.filter { pref ->
                val dep = pref.dependency
                val dependsOnOutside = !dep.isNullOrEmpty() && dep in outsideKeys
                val outsideDependsOnMe = pref.key != null && allVisible.any {
                    it !in candidates && it.dependency == pref.key
                }
                dependsOnOutside || outsideDependsOnMe
            }
            if (toRemove.isNotEmpty()) {
                candidates.removeAll(toRemove.toSet())
                changed = true
            }
        }
        return candidates
    }

    private fun isInitialSetupCandidate(pref: Preference, promoted: PromotedSettings): Boolean {
        val key = pref.key.orEmpty().lowercase()
        if (key in FOLDED_ADVANCED_KEYS || key in HIDDEN_ROOT_KEYS) return false
        val hint = promoted.semanticHints[pref].orEmpty().lowercase()
        val fullKey = "$key $hint"

        // Hard guard: never fold high-frequency everyday settings.
        if (INITIAL_SETUP_PROTECTED_KEYWORDS.any { it in fullKey }) return false

        if (key in INITIAL_SETUP_EXACT_KEYS) return true
        return INITIAL_SETUP_MATCH_KEYWORDS.any { it in key }
    }

    private fun countVisibleLeavesOutside(
        group: PreferenceGroup,
        excluded: Set<Preference>,
        excludedCardKeys: Set<String> = emptySet(),
    ): Int {
        var count = 0
        for (i in 0 until group.preferenceCount) {
            val child = group.getPreference(i)
            if (child in excluded || child.key in excludedCardKeys || !child.isVisible || child.key == SEARCH_PREFERENCE_KEY) continue
            if (child is PreferenceCategory) {
                count += countVisibleLeavesOutside(child, excluded, excludedCardKeys)
            } else {
                count++
            }
        }
        return count
    }

    private fun addCollapsibleAdvancedCard(
        screen: PreferenceScreen,
        advancedPrefs: List<Preference>,
        context: Context? = null,
    ) {
        val ctx = context ?: screen.context
        addCollapsibleCard(
            screen = screen,
            categoryKey = KEY_DEVELOPER_CARD,
            categoryTitle = ctx.getString(R.string.vb_r2_dev_settings_dev_cat),
            toggleKey = "vb_dev_settings_developer_toggle",
            toggleTitle = ctx.getString(R.string.vb_r2_dev_settings_dev_toggle_title),
            collapsedSummary = ctx.getString(R.string.vb_r2_dev_settings_dev_toggle_collapsed, advancedPrefs.size),
            expandedSummary = ctx.getString(R.string.vb_r2_dev_settings_dev_toggle_expanded),
            order = 9999,
            prefs = advancedPrefs,
        )
    }

    private fun addCollapsibleCard(
        screen: PreferenceScreen,
        categoryKey: String,
        categoryTitle: String,
        toggleKey: String,
        toggleTitle: String,
        collapsedSummary: String,
        expandedSummary: String,
        order: Int,
        prefs: List<Preference>,
    ) {
        val ctx = screen.context
        val category = PreferenceCategory(ctx).apply {
            key = categoryKey
            title = categoryTitle
            this.order = order
            isIconSpaceReserved = false
        }
        var expanded = false
        prefs.forEachIndexed { index, pref ->
            pref.isVisible = false
            pref.order = index + 2
        }

        val toggleRow = Preference(ctx).apply {
            key = toggleKey
            title = toggleTitle
            summary = collapsedSummary
            this.order = 1
            isIconSpaceReserved = false
            setOnPreferenceClickListener {
                expanded = !expanded
                prefs.forEach { it.isVisible = expanded }
                summary = if (expanded) expandedSummary else collapsedSummary
                true
            }
        }

        screen.addPreference(category)
        category.addPreference(toggleRow)
        prefs.forEach(category::addPreference)
    }

    data class BucketItem(
        val key: String,
        val dependency: String?,
        val preferredBucket: Int
    )

    private fun partitionPreferences(
        preferences: List<Preference>,
        bucket: (Preference) -> Int,
    ): Map<Int, List<Preference>> {
        val indexByKey = mutableMapOf<String, String>()
        preferences.forEachIndexed { index, pref -> pref.key?.let { indexByKey.putIfAbsent(it, index.toString()) } }
        val items = preferences.mapIndexed { index, pref ->
            BucketItem(index.toString(), indexByKey[pref.dependency], bucket(pref))
        }
        return partitionPreservingDependencies(items).mapValues { (_, group) -> group.map { preferences[it.key.toInt()] } }
    }

    @JvmStatic
    fun partitionPreservingDependencies(items: List<BucketItem>): Map<Int, List<BucketItem>> {
        val byKey = items.associateBy { it.key }
        val resolvedBucket = mutableMapOf<String, Int>()

        fun bucketOf(item: BucketItem, visited: MutableSet<String>): Int {
            resolvedBucket[item.key]?.let { return it }
            val depKey = item.dependency
            val b = if (depKey != null && depKey in byKey && visited.add(item.key)) {
                bucketOf(byKey.getValue(depKey), visited)
            } else {
                item.preferredBucket
            }
            resolvedBucket[item.key] = b
            return b
        }

        for (item in items) {
            bucketOf(item, mutableSetOf())
        }

        val result = linkedMapOf<Int, MutableList<BucketItem>>()
        val byBucket = items.groupBy { resolvedBucket.getValue(it.key) }
        for ((bucketId, bucketList) in byBucket) {
            val ordered = mutableListOf<BucketItem>()
            val added = mutableSetOf<String>()
            val inBucket = bucketList.associateBy { it.key }

            fun emitWithParentFirst(item: BucketItem, stack: MutableSet<String>) {
                if (item.key in added) return
                val depKey = item.dependency
                if (depKey != null && depKey in inBucket && stack.add(item.key)) {
                    emitWithParentFirst(inBucket.getValue(depKey), stack)
                }
                if (added.add(item.key)) {
                    ordered.add(item)
                }
            }

            for (item in bucketList) {
                emitWithParentFirst(item, mutableSetOf())
            }
            result[bucketId] = ordered
        }
        return result
    }

    private fun addCard(
        screen: PreferenceScreen,
        key: String,
        title: String,
        order: Int,
        prefs: List<Preference>
    ) {
        if (prefs.isEmpty()) return
        val ctx = screen.context
        val category = PreferenceCategory(ctx)
        category.key = key
        category.title = title
        category.order = order
        category.isIconSpaceReserved = false
        screen.addPreference(category)
        prefs.forEachIndexed { index, pref ->
            pref.order = index
            category.addPreference(pref)
        }
    }

    private fun semanticBucket(pref: Preference, promoted: PromotedSettings): Int {
        fun classify(text: String): Int? {
            val normalized = text.lowercase()
            return when {
                HEALTH_KEYWORDS.any(normalized::contains) -> 0
                INTERACTION_KEYWORDS.any(normalized::contains) -> 1
                else -> null
            }
        }
        val ownText = "${pref.key.orEmpty()} ${pref.title ?: ""} ${pref.summary ?: ""}"
        return classify(ownText) ?: promoted.semanticHints[pref]?.let(::classify) ?: 2
    }

    private val INITIAL_SETUP_EXACT_KEYS = setOf(
        "pref_screen_date_time",
        "pref_screen_calendar",
        "language",
        "pref_language",
    )

    private val INITIAL_SETUP_MATCH_KEYWORDS = arrayOf(
        "wearlocation", "wear_location", "weardirection", "wear_direction", "wearmode",
        "screenorientation", "screen_orientation",
        "dateformat", "date_format", "timeformat", "time_format", "world_clocks", "time_sync",
        "transliterat", "emoji_font", "text_bitmaps",
        "sync_calendar", "reserve_alarms_calendar", "reserve_reminders_calendar",
        "contacts", "canned_reply", "canned_dismisscall", "sms_quick_reply",
    )

    private val INITIAL_SETUP_PROTECTED_KEYWORDS = arrayOf(
        "lift_wrist", "liftwrist", "rotate_wrist", "activate_display",
        "dnd", "do_not_disturb", "night_mode",
        "heart", "hr_", "sleep", "spo2", "oxygen", "stress",
        "notif", "alarm", "brightness", "always_on", "aod", "screen_timeout",
        "vibrat", "find", "music", "camera", "weather",
        "workout", "sport", "sedentary", "inactivity",
    )

    private val HEALTH_KEYWORDS = arrayOf(
        "heart", "hr_", "bpm", "sleep", "spo2", "oxygen", "stress", "step",
        "activity", "workout", "sport", "weight", "scale", "body", "bmi",
        "impedance", "calorie", "goal", "breath", "temperature", "temp",
        "ecg", "bp", "pressure", "health", "sync", "fetch",
        "心率", "睡眠", "血氧", "压力", "步数", "运动", "锻炼", "体重", "体脂",
        "健康", "监测", "采集", "同步", "目标", "久坐"
    )

    private val INTERACTION_KEYWORDS = arrayOf(
        "notif", "alert", "call", "sms", "alarm", "remind", "vibrat", "dnd",
        "do_not_disturb", "night", "music", "media", "camera", "find", "weather",
        "calendar", "canned", "reply", "contact", "gesture", "wrist", "tap",
        "button", "shortcut", "inactivity", "sedentary",
        "通知", "提醒", "来电", "闹钟", "震动", "勿扰", "夜间", "音乐", "拍照",
        "天气", "日历", "抬腕", "手势", "按键", "查找", "快捷"
    )
}
