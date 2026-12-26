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
import org.slf4j.LoggerFactory
import org.xmlpull.v1.XmlPullParser

/**
 * Organizes device-specific settings screens for VitaBridge:
 * - Root screen (`rootKey == null`):
 *   1. Hides non-functional upstream screens (`pref_screen_device_card`, `pref_screen_activity_info`, `pref_screen_dashboard`).
 *   2. Regroups flat top-level preferences into 3 daily semantic cards:
 *      - 健康与运动 (order 100)
 *      - 通知与设备交互 (order 200)
 *      - 屏幕与佩戴 (order 300)
 *   3. Folds setup & regional items into a collapsible bottom card (order 9000).
 *   4. Folds connection, permissions & advanced maintenance into a collapsible bottom card (order 9999).
 *   5. Relabels known root sub-screens and fills dynamic/fallback plain-language summaries safely.
 * - Sub-screens (`rootKey != null`):
 *   - Groups flat items into domain-specific cards based on `rootKey` while preserving dependency chains
 *     and never triggering `DragSortListPreference` callbacks.
 */
object VitaBridgeDeviceSpecificSettingsGrouper {

    private val LOG = LoggerFactory.getLogger(VitaBridgeDeviceSpecificSettingsGrouper::class.java)
    private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    private const val SEARCH_PREFERENCE_KEY = "searchPreference"
    private const val KEY_DEVELOPER_SCREEN = "pref_screen_developer"
    private const val KEY_DEVELOPER_CARD = "vb_dev_settings_developer_cat"
    private const val KEY_INITIAL_PREFS_CARD = "vb_dev_settings_initial_prefs_cat"
    private const val KEY_SUB_SCREEN_EMPTY_NOTICE = "vb_sub_empty_notice"

    private val DYNAMIC_SCREEN_KEYS = setOf(
        DeviceSpecificSettingsScreen.BATTERY.key,
        DeviceSpecificSettingsScreen.DEVELOPER.key,
    )

    private const val KEY_SCREEN_HEALTH = "pref_screen_health"
    private const val KEY_SCREEN_WORKOUT = "pref_screen_workout"
    private const val KEY_SCREEN_NOTIFICATIONS = "pref_screen_notifications"
    private const val KEY_SCREEN_CALLS_AND_NOTIFICATIONS = "pref_screen_calls_and_notifications"
    private const val KEY_SCREEN_DISPLAY = "pref_screen_display"

    private val KNOWN_ROOT_SCREEN_KEYS = setOf(
        KEY_SCREEN_HEALTH,
        KEY_SCREEN_WORKOUT,
        KEY_SCREEN_NOTIFICATIONS,
        KEY_SCREEN_CALLS_AND_NOTIFICATIONS,
        KEY_SCREEN_DISPLAY,
    )

    private val FIND_PHONE_ANCHOR_KEYS = setOf(
        "find_phone",
        "prefs_find_phone",
        "screen_prefs_find_phone",
    )
    private const val KEY_DISABLE_FIND_PHONE_WITH_DND = "disable_find_phone_with_dnd"

    private val HIDDEN_ROOT_KEYS = setOf(
        "pref_screen_device_card",
        "pref_screen_activity_info",
        "pref_screen_dashboard",
        "pref_screen_permissions",
        "pref_device_permissions",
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
    )
    private val RETAINED_SCREEN_KEYS = HIDDEN_ROOT_KEYS + FOLDED_ADVANCED_KEYS

    private const val MIN_PREFERENCES_TO_GROUP = 4
    private const val MIN_FLAT_TO_GROUP = 3
    private const val MAX_SUMMARY_TOKENS = 4

    class PromotedSettings internal constructor() {
        internal val semanticHints = mutableMapOf<Preference, String>()
        internal val refreshHandles = mutableListOf<DeviceSettingsRefreshHandle>()
        internal val connectedOnly = mutableListOf<Preference>()
        internal val screenChildKeys = mutableMapOf<String, Set<String>>()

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
                    is PreferenceScreen -> {
                        val promoted = promoteScreen(
                            screen, group, child, settings, modelSpec, host, connectedKeys, conditionalGroups, result,
                        )
                        if (promoted != null) {
                            promoted
                        } else if (isEmptyPlaceholderScreen(child, settings, modelSpec)) {
                            group.removePreference(child)
                            emptyList()
                        } else {
                            val childKey = child.key
                            if (!childKey.isNullOrBlank()) {
                                result.screenChildKeys[childKey] = inspectScreenChildKeys(
                                    screen.context,
                                    child,
                                    settings,
                                    modelSpec,
                                )
                            }
                            listOf(child)
                        }
                    }
                    else -> listOf(child)
                }
            }
            if (siblings != reordered) reordered.forEachIndexed { index, preference -> preference.order = index }
        }

        flatten(screen)
        return result
    }

    private fun isEmptyPlaceholderScreen(
        prefScreen: PreferenceScreen,
        settings: DeviceSpecificSettings,
        modelSpec: DeviceSettingsSpec?,
    ): Boolean {
        val childKey = prefScreen.key
        if (childKey.isNullOrBlank() || childKey in DYNAMIC_SCREEN_KEYS) return false
        if (DeviceSpecificSettingsScreen.fromKey(childKey) == null) return false
        if (prefScreen.preferenceCount > 0) return false
        if (prefScreen.intent != null || !prefScreen.fragment.isNullOrBlank() || prefScreen.onPreferenceClickListener != null) {
            return false
        }
        return registeredScreenContent(settings, childKey).isEmpty() &&
            modelSpec?.findScreen(childKey)?.children.orEmpty().isEmpty()
    }

    private fun inspectScreenChildKeys(
        context: Context,
        prefScreen: PreferenceScreen,
        settings: DeviceSpecificSettings,
        modelSpec: DeviceSettingsSpec?,
    ): Set<String> {
        val keys = linkedSetOf<String>()
        tree(prefScreen).drop(1)
            .filter { it.isVisible && it.key != SEARCH_PREFERENCE_KEY }
            .mapNotNullTo(keys) { it.key?.takeIf(String::isNotBlank) }

        val screenKey = prefScreen.key
        if (!screenKey.isNullOrBlank()) {
            modelSpec?.findScreen(screenKey)?.children
                ?.asSequence()
                ?.flatMap(::modelTree)
                ?.mapNotNullTo(keys) { it.key.takeIf(String::isNotBlank) }

            for (resId in registeredScreenContent(settings, screenKey)) {
                collectXmlKeys(context, resId, keys)
            }
        }
        return keys
    }

    private fun collectXmlKeys(context: Context, resId: Int, out: MutableSet<String>) {
        runCatching {
            val parser = context.resources.getXml(resId)
            try {
                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT) {
                    if (event == XmlPullParser.START_TAG) {
                        val key = parser.getAttributeValue(ANDROID_NS, "key")
                        if (!key.isNullOrBlank() && key != SEARCH_PREFERENCE_KEY) {
                            out.add(key)
                        }
                    }
                    event = parser.next()
                }
            } finally {
                parser.close()
            }
        }.onFailure { err ->
            LOG.debug("Could not inspect XML resource {} for dynamic summary", resId, err)
        }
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
        @Suppress("UNUSED_PARAMETER") device: GBDevice?,
    ) {
        if (!VitaBridgeUiMode.isEnabled() || screen == null) return
        val ctx = screen.context

        // 1) Remove dead upstream screens anywhere in the root tree.
        removeHiddenKeys(screen)

        val reservedCardKeys = setOf(KEY_DEVELOPER_CARD, KEY_INITIAL_PREFS_CARD)

        // 2) Fold technical/low-frequency screens at the bottom ONLY if normal settings remain visible.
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

        // 3) Fold one-time setup & regional preferences cleanly ONLY if regular high-frequency settings remain.
        val alreadyInitialFolded = screen.findPreference<Preference>(KEY_INITIAL_PREFS_CARD) != null
        val initialFoldedPrefs = if (!alreadyInitialFolded) {
            val candidates = findInitialSetupPreferences(screen, promoted, reservedCardKeys)
            val remainingVisible = countVisibleLeavesOutside(screen, candidates.toSet(), reservedCardKeys)
            if (candidates.isNotEmpty() && remainingVisible > 0) {
                val ordered = partitionPreferences(candidates) { 0 }.getValue(0)
                ordered.asReversed().forEach { it.parent?.removePreference(it) }
                ordered
            } else {
                emptyList()
            }
        } else emptyList()

        // 4) Relabel known root screens and fill dynamic/fallback plain-language summaries safely
        // before regrouping so routing remains purely key/semantic-driven.
        polishRootPreferences(screen, promoted, reservedCardKeys)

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

            addCard(
                screen,
                "vb_dev_settings_health",
                ctx.getString(R.string.vb_hw_root_group_health),
                100,
                orderCardPreferences(grouped[0].orEmpty()),
            )
            addCard(
                screen,
                "vb_dev_settings_interactions",
                ctx.getString(R.string.vb_hw_root_group_interactions),
                200,
                orderCardPreferences(grouped[1].orEmpty()),
            )
            addCard(
                screen,
                "vb_dev_settings_display",
                ctx.getString(R.string.vb_hw_root_group_display),
                300,
                orderCardPreferences(grouped[2].orEmpty()),
            )
        } else if (flatPrefs.isNotEmpty()) {
            val orderedFlat = orderCardPreferences(flatPrefs)
            if (orderedFlat != flatPrefs) {
                orderedFlat.forEachIndexed { index, pref -> pref.order = index }
            }
        }

        // 5) Append collapsible Setup & Regional card (order 9000) above Advanced & Maintenance (order 9999).
        if (initialFoldedPrefs.isNotEmpty()) {
            addCollapsibleCard(
                screen = screen,
                categoryKey = KEY_INITIAL_PREFS_CARD,
                categoryTitle = ctx.getString(R.string.vb_hw_root_setup_cat),
                toggleKey = "vb_dev_settings_initial_prefs_toggle",
                toggleTitle = ctx.getString(R.string.vb_hw_root_setup_toggle_title),
                collapsedSummary = ctx.getString(R.string.vb_hw_root_setup_toggle_collapsed, initialFoldedPrefs.size),
                expandedSummary = ctx.getString(R.string.vb_hw_root_setup_toggle_expanded),
                order = 9000,
                prefs = initialFoldedPrefs,
            )
        }

        // 6) Append collapsible Connection, Permissions & Maintenance card strictly at the bottom (order 9999).
        if (foldedPrefs.isNotEmpty()) {
            addCollapsibleAdvancedCard(screen, foldedPrefs, ctx)
        }
    }

    private fun polishRootPreferences(
        screen: PreferenceScreen,
        promoted: PromotedSettings,
        reservedCardKeys: Set<String>,
    ) {
        val ctx = screen.context
        fun visit(group: PreferenceGroup) {
            for (i in 0 until group.preferenceCount) {
                val child = group.getPreference(i)
                val key = child.key.orEmpty()
                if (key in reservedCardKeys || key == SEARCH_PREFERENCE_KEY) continue
                if (child is PreferenceCategory) {
                    visit(child)
                    continue
                }
                when (key) {
                    KEY_SCREEN_HEALTH -> {
                        child.title = ctx.getString(R.string.vb_hw_screen_health_title)
                        setSummaryIfBlank(child) {
                            buildDynamicScreenSummary(
                                ctx,
                                child,
                                promoted,
                                HEALTH_SUMMARY_TOKENS,
                                R.string.vb_hw_screen_health_summary_fallback,
                            )
                        }
                    }
                    KEY_SCREEN_WORKOUT -> {
                        child.title = ctx.getString(R.string.vb_hw_screen_workout_title)
                        setSummaryIfBlank(child) {
                            buildDynamicScreenSummary(
                                ctx,
                                child,
                                promoted,
                                WORKOUT_SUMMARY_TOKENS,
                                R.string.vb_hw_screen_workout_summary_fallback,
                            )
                        }
                    }
                    KEY_SCREEN_NOTIFICATIONS, KEY_SCREEN_CALLS_AND_NOTIFICATIONS -> {
                        child.title = ctx.getString(R.string.vb_hw_screen_notifications_title)
                        setSummaryIfBlank(child) {
                            buildDynamicScreenSummary(
                                ctx,
                                child,
                                promoted,
                                NOTIFICATION_SUMMARY_TOKENS,
                                R.string.vb_hw_screen_notifications_summary_fallback,
                            )
                        }
                    }
                    KEY_SCREEN_DISPLAY -> {
                        child.title = ctx.getString(R.string.vb_hw_screen_display_title)
                        setSummaryIfBlank(child) {
                            buildDynamicScreenSummary(
                                ctx,
                                child,
                                promoted,
                                DISPLAY_SUMMARY_TOKENS,
                                R.string.vb_hw_screen_display_summary_fallback,
                            )
                        }
                    }
                    else -> {
                        val fallbackRes = ROOT_FALLBACK_SUMMARIES[key]
                        if (fallbackRes != null) {
                            setSummaryIfBlank(child) { ctx.getString(fallbackRes) }
                        }
                    }
                }
            }
        }
        visit(screen)
    }

    private fun setSummaryIfBlank(pref: Preference, provider: () -> CharSequence) {
        if (pref.summaryProvider == null && pref.summary.isNullOrBlank()) {
            pref.summary = provider()
        }
    }

    private fun buildDynamicScreenSummary(
        ctx: Context,
        pref: Preference,
        promoted: PromotedSettings,
        tokens: List<SummaryToken>,
        fallbackRes: Int,
    ): String {
        val childKeys = buildSet {
            pref.key?.let { promoted.screenChildKeys[it]?.let(::addAll) }
            tree(pref).drop(1)
                .filter { it.isVisible && it.key != SEARCH_PREFERENCE_KEY }
                .mapNotNullTo(this) { it.key?.takeIf(String::isNotBlank) }
        }
        val lowered = childKeys.map { it.lowercase() }
        val labels = mutableListOf<String>()
        for (token in tokens) {
            if (lowered.any { key -> token.keywords.any(key::contains) }) {
                labels.add(ctx.getString(token.labelRes))
                if (labels.size >= MAX_SUMMARY_TOKENS) break
            }
        }
        return if (labels.isNotEmpty()) labels.joinToString(" · ") else ctx.getString(fallbackRes)
    }

    private fun orderCardPreferences(prefs: List<Preference>): List<Preference> {
        if (prefs.size < 2) return prefs
        val anchorIndex = prefs.indexOfFirst { it.key in FIND_PHONE_ANCHOR_KEYS }
        val disableIndex = prefs.indexOfFirst { it.key == KEY_DISABLE_FIND_PHONE_WITH_DND }
        if (anchorIndex < 0 || disableIndex < 0 || disableIndex == anchorIndex + 1) return prefs

        val disablePref = prefs[disableIndex]
        val depKey = disablePref.dependency
        if (!depKey.isNullOrEmpty() && depKey !in FIND_PHONE_ANCHOR_KEYS) {
            val depIndex = prefs.indexOfFirst { it.key == depKey }
            if (depIndex > anchorIndex) return prefs
        }
        val anchorTarget = if (disableIndex < anchorIndex) anchorIndex else anchorIndex + 1
        if (prefs.withIndex().any { (idx, p) -> p.dependency == KEY_DISABLE_FIND_PHONE_WITH_DND && idx <= anchorTarget }) {
            return prefs
        }

        val mutable = prefs.toMutableList()
        mutable.removeAt(disableIndex)
        val insertAt = if (disableIndex < anchorIndex) anchorIndex else anchorIndex + 1
        mutable.add(insertAt, disablePref)
        return mutable
    }

    @JvmStatic
    fun groupSubScreen(screen: PreferenceScreen?, rootKey: String?, promoted: PromotedSettings) {
        if (!VitaBridgeUiMode.isEnabled() || screen == null || rootKey.isNullOrBlank()) return
        groupSubScreenItems(screen, rootKey, promoted)
        removeEmptyCategories(screen)
        ensureSubScreenNotEmpty(screen)
    }

    /**
     * Upstream device-settings XML files frequently declare self-closing `<PreferenceCategory ... />`
     * tags followed by sibling preferences. Move those siblings into their preceding empty category
     * so PreferenceStyler renders real grouped cards instead of dangling empty headers.
     */
    private fun normalizeFlatCategories(screen: PreferenceScreen) {
        val ordered = children(screen)
        if (ordered.none { it is PreferenceCategory && it.preferenceCount == 0 }) return

        val moves = mutableListOf<Pair<PreferenceCategory, Preference>>()
        var activeEmptyCategory: PreferenceCategory? = null
        for (child in ordered) {
            when {
                child is PreferenceCategory -> {
                    activeEmptyCategory = if (child.preferenceCount == 0) child else null
                }
                activeEmptyCategory != null && child.key != SEARCH_PREFERENCE_KEY -> {
                    moves.add(activeEmptyCategory to child)
                }
            }
        }
        for ((category, pref) in moves) {
            screen.removePreference(pref)
            category.isIconSpaceReserved = false
            category.addPreference(pref)
        }
        ordered.forEachIndexed { index, pref ->
            if (pref.parent === screen) {
                pref.order = index
            }
        }
        for (child in ordered) {
            if (child is PreferenceCategory && child.parent === screen) {
                if (child.preferenceCount == 0) {
                    screen.removePreference(child)
                } else {
                    child.isVisible = (0 until child.preferenceCount).any { child.getPreference(it).isVisible }
                }
            }
        }
    }

    private fun removeEmptyCategories(screen: PreferenceScreen) {
        val topLevel = (0 until screen.preferenceCount).map(screen::getPreference)
        for (child in topLevel) {
            if (child is PreferenceCategory && child.preferenceCount == 0) {
                screen.removePreference(child)
            }
        }
    }

    private fun groupSubScreenItems(screen: PreferenceScreen, rootKey: String, promoted: PromotedSettings) {
        val ctx = screen.context

        val topLevel = children(screen)
        // Idempotency guard: if already grouped by VitaBridge, do not re-parent again.
        if (topLevel.any { it.key?.startsWith("vb_sub_${rootKey}_") == true }) return

        val domainSpec = DOMAIN_SUB_SCREEN_SPECS[rootKey]
        if (domainSpec == null && topLevel.any { it is PreferenceCategory && it.preferenceCount == 0 }) {
            normalizeFlatCategories(screen)
            return
        }

        val existingCategories = topLevel.filterIsInstance<PreferenceCategory>().filter { it.preferenceCount > 0 }
        val flatPrefs = topLevel.filter { it !is PreferenceCategory && it.key != SEARCH_PREFERENCE_KEY }

        if (flatPrefs.size < MIN_FLAT_TO_GROUP) return

        if (domainSpec != null) {
            if (existingCategories.size >= 2 && flatPrefs.size <= 1) return

            val grouped = partitionPreferences(flatPrefs) { domainSpec.classifier(it, promoted) }
            grouped.values.forEach { card -> card.asReversed().forEach(screen::removePreference) }

            if (existingCategories.isNotEmpty()) {
                existingCategories.forEachIndexed { index, cat -> cat.order = 800 + index }
            }

            if (grouped.size >= 2) {
                for (bucket in domainSpec.buckets) {
                    val items = grouped[bucket.bucketIndex].orEmpty()
                    if (items.isNotEmpty()) {
                        addCard(
                            screen,
                            "vb_sub_${rootKey}_${bucket.id}",
                            ctx.getString(bucket.titleRes),
                            bucket.order,
                            items,
                        )
                    }
                }
                return
            }

            val onlyBucketId = grouped.keys.single()
            if (existingCategories.isEmpty()) {
                val cardTitle = screen.title?.toString()?.takeIf { it.isNotBlank() }
                    ?: ctx.getString(R.string.vb_r2_dev_settings_sub_default_title)
                addCard(screen, "vb_sub_${rootKey}_all", cardTitle, 100, grouped.getValue(onlyBucketId))
            } else {
                val bucket = domainSpec.buckets.firstOrNull { it.bucketIndex == onlyBucketId }
                val cardTitle = bucket?.let { ctx.getString(it.titleRes) }
                    ?: screen.title?.toString()?.takeIf { it.isNotBlank() }
                    ?: ctx.getString(R.string.vb_r2_dev_settings_sub_default_title)
                addCard(
                    screen,
                    "vb_sub_${rootKey}_${bucket?.id ?: "all"}",
                    cardTitle,
                    bucket?.order ?: 100,
                    grouped.getValue(onlyBucketId),
                )
            }
            return
        }

        // Non-domain sub-screens: skip if already categorized cleanly.
        if (existingCategories.isNotEmpty()) return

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
        if (key in FOLDED_ADVANCED_KEYS || key in HIDDEN_ROOT_KEYS || key in KNOWN_ROOT_SCREEN_KEYS) return false
        if (key in INITIAL_SETUP_EXACT_KEYS) return true

        val hint = promoted.semanticHints[pref].orEmpty().lowercase()
        val fullKey = "$key $hint"

        // Hard guard: never fold high-frequency everyday settings.
        if (INITIAL_SETUP_PROTECTED_KEYWORDS.any { it in fullKey }) return false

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
            categoryTitle = ctx.getString(R.string.vb_hw_root_advanced_cat),
            toggleKey = "vb_dev_settings_developer_toggle",
            toggleTitle = ctx.getString(R.string.vb_hw_root_advanced_toggle_title),
            collapsedSummary = ctx.getString(R.string.vb_hw_root_advanced_toggle_collapsed, advancedPrefs.size),
            expandedSummary = ctx.getString(R.string.vb_hw_root_advanced_toggle_expanded),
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

    private fun countVisibleLeaves(group: PreferenceGroup): Int {
        var count = 0
        for (i in 0 until group.preferenceCount) {
            val child = group.getPreference(i)
            if (!child.isVisible || child.key == SEARCH_PREFERENCE_KEY) continue
            if (child is PreferenceCategory) {
                count += countVisibleLeaves(child)
            } else {
                count++
            }
        }
        return count
    }

    private fun ensureSubScreenNotEmpty(screen: PreferenceScreen) {
        if (countVisibleLeaves(screen) > 0) return
        if (screen.findPreference<Preference>(KEY_SUB_SCREEN_EMPTY_NOTICE) != null) return
        val ctx = screen.context
        screen.addPreference(
            Preference(ctx).apply {
                key = KEY_SUB_SCREEN_EMPTY_NOTICE
                setIcon(R.drawable.ic_vb_info)
                title = ctx.getString(R.string.vb_hw_sub_empty_title)
                summary = ctx.getString(R.string.vb_hw_sub_empty_summary)
                isSelectable = false
                isPersistent = false
                order = 0
            },
        )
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
        category.isVisible = prefs.any { it.isVisible }
        screen.addPreference(category)
        prefs.forEachIndexed { index, pref ->
            pref.order = index
            category.addPreference(pref)
        }
    }

    private fun semanticBucket(pref: Preference, promoted: PromotedSettings): Int {
        when (pref.key) {
            KEY_SCREEN_HEALTH, KEY_SCREEN_WORKOUT -> return 0
            KEY_SCREEN_NOTIFICATIONS, KEY_SCREEN_CALLS_AND_NOTIFICATIONS -> return 1
            KEY_SCREEN_DISPLAY -> return 2
        }

        fun classify(text: String): Int? {
            val normalized = text.lowercase()
            val isDnd = "do_not_disturb" in normalized || "dnd" in normalized
            return when {
                HEALTH_KEYWORDS.any(normalized::contains) -> 0
                !isDnd && DISPLAY_ROOT_KEYWORDS.any(normalized::contains) -> 2
                INTERACTION_KEYWORDS.any(normalized::contains) -> 1
                else -> null
            }
        }
        val ownText = "${pref.key.orEmpty()} ${pref.title ?: ""} ${pref.summary ?: ""}"
        return classify(ownText) ?: promoted.semanticHints[pref]?.let(::classify) ?: 2
    }

    private fun prefText(pref: Preference, promoted: PromotedSettings): String =
        "${pref.key.orEmpty()} ${pref.title ?: ""} ${promoted.semanticHints[pref].orEmpty()}".lowercase()

    private fun classifyHealthSubScreen(pref: Preference, promoted: PromotedSettings): Int {
        val text = prefText(pref, promoted)
        return when {
            HEALTH_SPECIALTY_KEYWORDS.any(text::contains) -> 5
            HEALTH_SPO2_TEMP_KEYWORDS.any(text::contains) -> 1
            HEALTH_SLEEP_KEYWORDS.any(text::contains) -> 2
            HEALTH_STRESS_KEYWORDS.any(text::contains) -> 3
            HEALTH_ACTIVITY_KEYWORDS.any(text::contains) -> 4
            HEALTH_HR_KEYWORDS.any(text::contains) -> 0
            else -> 5
        }
    }

    private fun classifyNotificationsSubScreen(pref: Preference, promoted: PromotedSettings): Int {
        val text = prefText(pref, promoted)
        return when {
            NOTIF_CALLS_REPLIES_KEYWORDS.any(text::contains) -> 1
            NOTIF_DETAILS_KEYWORDS.any(text::contains) -> 2
            NOTIF_PUSH_DND_KEYWORDS.any(text::contains) -> 0
            else -> 2
        }
    }

    private fun classifyDisplaySubScreen(pref: Preference, promoted: PromotedSettings): Int {
        val text = prefText(pref, promoted)
        return when {
            DISPLAY_MENUS_KEYWORDS.any(text::contains) -> 1
            DISPLAY_WEARING_KEYWORDS.any(text::contains) -> 2
            DISPLAY_WAKE_KEYWORDS.any(text::contains) -> 0
            else -> 2
        }
    }

    private fun classifyWorkoutSubScreen(pref: Preference, promoted: PromotedSettings): Int {
        val text = prefText(pref, promoted)
        return when {
            WORKOUT_GPS_AUX_KEYWORDS.any(text::contains) -> 1
            WORKOUT_TRACKING_KEYWORDS.any(text::contains) -> 0
            else -> 1
        }
    }

    private data class SummaryToken(val labelRes: Int, val keywords: Array<String>)

    private data class DomainBucket(val bucketIndex: Int, val id: String, val titleRes: Int, val order: Int)

    private data class DomainSubScreenSpec(
        val buckets: List<DomainBucket>,
        val classifier: (Preference, PromotedSettings) -> Int,
    )

    private val HEALTH_SUMMARY_TOKENS = listOf(
        SummaryToken(R.string.vb_hw_sum_token_hr, arrayOf("heartrate", "heart_rate", "hr_")),
        SummaryToken(R.string.vb_hw_sum_token_spo2, arrayOf("spo2", "spo_", "oxygen")),
        SummaryToken(R.string.vb_hw_sum_token_sleep, arrayOf("sleep", "trusleep")),
        SummaryToken(R.string.vb_hw_sum_token_stress, arrayOf("stress", "emotion")),
        SummaryToken(R.string.vb_hw_sum_token_temp, arrayOf("temperature", "temp")),
        SummaryToken(R.string.vb_hw_sum_token_activity, arrayOf("inactivity", "activity_reminder", "sedentary")),
        SummaryToken(R.string.vb_hw_sum_token_specialty, arrayOf("arrhythmia", "ecg", "arterial", "blood_pressure")),
    )

    private val WORKOUT_SUMMARY_TOKENS = listOf(
        SummaryToken(R.string.vb_hw_sum_token_hr_zones, arrayOf("heart_rate_settings", "heart_rate_zone", "heartrate_zone")),
        SummaryToken(R.string.vb_hw_sum_token_gps, arrayOf("gps", "agps")),
        SummaryToken(R.string.vb_hw_sum_token_workout_ctrl, arrayOf("workout_detection", "workout_template", "workout_start")),
        SummaryToken(R.string.vb_hw_sum_token_workout_aux, arrayOf("elevation", "wheelchair", "keep_screen_on")),
    )

    private val NOTIFICATION_SUMMARY_TOKENS = listOf(
        SummaryToken(R.string.vb_hw_sum_token_push, arrayOf("notification_enable", "send_app_notifications")),
        SummaryToken(R.string.vb_hw_sum_token_dnd, arrayOf("do_not_disturb", "dnd")),
        SummaryToken(R.string.vb_hw_sum_token_calls, arrayOf("call", "caller")),
        SummaryToken(R.string.vb_hw_sum_token_replies, arrayOf("canned_reply", "canned_dismisscall", "canned_messages")),
        SummaryToken(R.string.vb_hw_sum_token_vibration, arrayOf("vibration", "sound_and_vibration")),
        SummaryToken(R.string.vb_hw_sum_token_disconnect, arrayOf("disconnect")),
    )

    private val DISPLAY_SUMMARY_TOKENS = listOf(
        SummaryToken(R.string.vb_hw_sum_token_lift_wake, arrayOf("lift_wrist", "liftwrist", "activate_display")),
        SummaryToken(R.string.vb_hw_sum_token_brightness, arrayOf("brightness", "screen_timeout", "always_on")),
        SummaryToken(R.string.vb_hw_sum_token_display_items, arrayOf("display_items", "watchface", "widgets", "shortcuts")),
        SummaryToken(R.string.vb_hw_sum_token_lock, arrayOf("password")),
        SummaryToken(R.string.vb_hw_sum_token_wearing, arrayOf("wearlocation", "workmode", "weardirection")),
    )

    private val ROOT_FALLBACK_SUMMARIES = mapOf(
        "find_phone" to R.string.vb_hw_fallback_summary_find_phone,
        "prefs_find_phone" to R.string.vb_hw_fallback_summary_find_phone,
        "screen_prefs_find_phone" to R.string.vb_hw_fallback_summary_find_phone,
        "prefs_find_phone_duration" to R.string.vb_hw_fallback_summary_find_phone_duration,
        KEY_DISABLE_FIND_PHONE_WITH_DND to R.string.vb_hw_fallback_summary_disable_find_phone_with_dnd,
        "allow_accept_calls" to R.string.vb_hw_fallback_summary_allow_accept_calls,
        "enable_call_accept" to R.string.vb_hw_fallback_summary_allow_accept_calls,
        "allow_reject_calls" to R.string.vb_hw_fallback_summary_allow_reject_calls,
        "enable_call_reject" to R.string.vb_hw_fallback_summary_allow_reject_calls,
        "camera_remote" to R.string.vb_hw_fallback_summary_camera_remote,
        "activate_display_on_lift_wrist_noshed" to R.string.vb_hw_fallback_summary_lift_wrist,
        "activate_display_on_lift_wrist" to R.string.vb_hw_fallback_summary_lift_wrist,
        "rotate_wrist_to_cycle_info" to R.string.vb_hw_fallback_summary_rotate_wrist,
        "heartrate_automatic_enable" to R.string.vb_hw_fallback_summary_hr_auto,
        "spo_automatic_enable" to R.string.vb_hw_fallback_summary_spo2_auto,
        "continuous_skin_temperature_measurement" to R.string.vb_hw_fallback_summary_temp_auto,
    )

    private val HEALTH_SUB_SCREEN_SPEC = DomainSubScreenSpec(
        buckets = listOf(
            DomainBucket(0, "hr", R.string.vb_hw_sub_health_hr, 100),
            DomainBucket(1, "spo2_temp", R.string.vb_hw_sub_health_spo2_temp, 200),
            DomainBucket(2, "sleep", R.string.vb_hw_sub_health_sleep, 300),
            DomainBucket(3, "stress", R.string.vb_hw_sub_health_stress, 400),
            DomainBucket(4, "activity", R.string.vb_hw_sub_health_activity, 500),
            DomainBucket(5, "specialty", R.string.vb_hw_sub_health_specialty, 600),
        ),
        classifier = ::classifyHealthSubScreen,
    )

    private val NOTIFICATIONS_SUB_SCREEN_SPEC = DomainSubScreenSpec(
        buckets = listOf(
            DomainBucket(0, "push_dnd", R.string.vb_hw_sub_notif_push_dnd, 100),
            DomainBucket(1, "calls_replies", R.string.vb_hw_sub_notif_calls_replies, 200),
            DomainBucket(2, "details", R.string.vb_hw_sub_notif_details, 300),
        ),
        classifier = ::classifyNotificationsSubScreen,
    )

    private val DISPLAY_SUB_SCREEN_SPEC = DomainSubScreenSpec(
        buckets = listOf(
            DomainBucket(0, "wake", R.string.vb_hw_sub_display_wake, 100),
            DomainBucket(1, "menus", R.string.vb_hw_sub_display_menus, 200),
            DomainBucket(2, "wearing", R.string.vb_hw_sub_display_wearing, 300),
        ),
        classifier = ::classifyDisplaySubScreen,
    )

    private val WORKOUT_SUB_SCREEN_SPEC = DomainSubScreenSpec(
        buckets = listOf(
            DomainBucket(0, "tracking", R.string.vb_hw_sub_workout_tracking, 100),
            DomainBucket(1, "gps_aux", R.string.vb_hw_sub_workout_gps_aux, 200),
        ),
        classifier = ::classifyWorkoutSubScreen,
    )

    private val DOMAIN_SUB_SCREEN_SPECS = mapOf(
        KEY_SCREEN_HEALTH to HEALTH_SUB_SCREEN_SPEC,
        KEY_SCREEN_NOTIFICATIONS to NOTIFICATIONS_SUB_SCREEN_SPEC,
        KEY_SCREEN_CALLS_AND_NOTIFICATIONS to NOTIFICATIONS_SUB_SCREEN_SPEC,
        KEY_SCREEN_DISPLAY to DISPLAY_SUB_SCREEN_SPEC,
        KEY_SCREEN_WORKOUT to WORKOUT_SUB_SCREEN_SPEC,
    )

    private val INITIAL_SETUP_EXACT_KEYS = setOf(
        "pref_screen_date_time",
        "pref_screen_calendar",
        "language",
        "pref_language",
        "screen_huawei_features_config",
        "pref_huawei_country_code_enable",
        "pref_huawei_country_code",
        "pref_huawei_force_features_settings_switch",
        "pref_contacts",
        "pref_music_management",
        "pref_world_clocks",
        "zeppos_sun_moon_utc",
        "use_custom_font",
        "banglejs_text_bitmap",
        "banglejs_txt_bitmap_size",
    )

    private val INITIAL_SETUP_MATCH_KEYWORDS = arrayOf(
        "country_code", "huawei_features", "force_features",
        "wearlocation", "wear_location", "weardirection", "wear_direction", "wearmode",
        "screenorientation", "screen_orientation",
        "dateformat", "date_format", "timeformat", "time_format", "world_clocks", "time_sync", "sun_moon_utc",
        "transliterat", "emoji_font", "text_bitmap", "text_bitmaps",
        "sync_calendar", "reserve_alarms_calendar", "reserve_reminders_calendar",
        "contacts", "music_management", "musicmanagement",
        "canned_reply", "canned_dismisscall", "canned_messages", "sms_quick_reply",
    )

    private val INITIAL_SETUP_PROTECTED_KEYWORDS = arrayOf(
        "lift_wrist", "liftwrist", "rotate_wrist", "activate_display",
        "dnd", "do_not_disturb", "night_mode",
        "heart", "hr_", "sleep", "spo2", "oxygen", "stress",
        "notif", "alarm", "brightness", "always_on", "aod", "screen_timeout",
        "vibrat", "find", "camera", "weather",
        "workout", "sport", "sedentary", "inactivity",
    )

    private val HEALTH_KEYWORDS = arrayOf(
        "heart", "hr_", "bpm", "sleep", "spo2", "oxygen", "stress", "step",
        "activity", "workout", "sport", "weight", "scale", "body", "bmi",
        "impedance", "calorie", "goal", "breath", "temperature", "temp",
        "ecg", "bp", "pressure", "health", "sync", "fetch",
        "inactivity", "sedentary", "vitality", "pai", "elevation", "wheelchair",
        "hydration", "menstrual", "arrhythmia",
        "心率", "睡眠", "血氧", "压力", "步数", "运动", "锻炼", "体重", "体脂",
        "健康", "监测", "采集", "同步", "目标", "久坐",
    )

    private val DISPLAY_ROOT_KEYWORDS = arrayOf(
        "lift_wrist", "liftwrist", "activate_display", "rotate_wrist",
        "brightness", "always_on", "aod", "screen_timeout",
        "watchface", "wearlocation", "workmode", "display_items",
        "抬腕", "亮屏", "亮度", "表盘", "佩戴",
    )

    private val INTERACTION_KEYWORDS = arrayOf(
        "notif", "alert", "call", "sms", "alarm", "remind", "vibrat", "dnd",
        "do_not_disturb", "night", "music", "media", "camera", "find", "weather",
        "calendar", "canned", "reply", "contact", "gesture", "tap",
        "button", "shortcut",
        "通知", "提醒", "来电", "闹钟", "震动", "勿扰", "夜间", "音乐", "拍照",
        "天气", "日历", "手势", "按键", "查找", "快捷",
    )

    private val HEALTH_HR_KEYWORDS = arrayOf(
        "heartrate", "heart_rate", "hr_", "bpm", "pulse_alert",
    )

    private val HEALTH_SPO2_TEMP_KEYWORDS = arrayOf(
        "spo2", "spo_", "oxygen", "temperature", "skin_temp", "temp",
    )

    private val HEALTH_SLEEP_KEYWORDS = arrayOf(
        "sleep", "trusleep", "breath", "apnea", "bedtime",
    )

    private val HEALTH_STRESS_KEYWORDS = arrayOf(
        "stress", "emotion", "mood", "relaxation", "hrv",
    )

    private val HEALTH_ACTIVITY_KEYWORDS = arrayOf(
        "inactivity", "sedentary", "activity_reminder", "three_circle", "goal_notification",
        "vitality", "hydration", "stand",
    )

    private val HEALTH_SPECIALTY_KEYWORDS = arrayOf(
        "arrhythmia", "ecg", "arterial", "stiffness", "blood_pressure", "bp_", "menstrual",
    )

    private val NOTIF_CALLS_REPLIES_KEYWORDS = arrayOf(
        "call", "caller", "canned", "reply", "dismisscall", "sms_quick",
    )

    private val NOTIF_DETAILS_KEYWORDS = arrayOf(
        "autoremove", "pictures", "icon", "upload_notifications", "disconnect",
        "screen_on_on_notifications", "transliterat", "vibration", "sound_and_vibration",
        "navigation", "privacy", "prefix_notification", "preview_message", "wake_on_open",
    )

    private val NOTIF_PUSH_DND_KEYWORDS = arrayOf(
        "notification_enable", "send_app_notifications", "do_not_disturb", "dnd",
        "per_app_notification",
    )

    private val DISPLAY_MENUS_KEYWORDS = arrayOf(
        "watchface", "display_items", "shortcuts", "shortcut_cards",
        "control_center", "widgets", "sortable",
    )

    private val DISPLAY_WEARING_KEYWORDS = arrayOf(
        "wearlocation", "workmode", "weardirection", "wearmode",
        "screenorientation", "orientation", "password", "swipeunlock", "swipe_unlock",
        "sleep_mode",
    )

    private val DISPLAY_WAKE_KEYWORDS = arrayOf(
        "lift_wrist", "liftwrist", "activate_display", "rotate_wrist",
        "brightness", "always_on", "aod", "screen_timeout", "night_mode", "nightmode",
    )

    private val WORKOUT_GPS_AUX_KEYWORDS = arrayOf(
        "gps", "agps", "elevation", "wheelchair", "keep_screen_on",
    )

    private val WORKOUT_TRACKING_KEYWORDS = arrayOf(
        "heart_rate", "heartrate", "workout_detection", "workout_template",
        "workout_start", "activity_types", "pace",
    )
}
