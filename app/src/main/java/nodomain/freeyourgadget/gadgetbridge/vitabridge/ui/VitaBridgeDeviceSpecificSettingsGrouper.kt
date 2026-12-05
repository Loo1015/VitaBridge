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

import android.content.Context
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceScreen
import nodomain.freeyourgadget.gadgetbridge.R

/**
 * Organizes device-specific settings screens for VitaBridge V3:
 * - Root screen (`rootKey == null`):
 *   1. Hides non-functional upstream screens (`pref_screen_device_card`, `pref_screen_activity_info`).
 *   2. Folds `pref_screen_developer` into a collapsible bottom card ("高级与开发者").
 *   3. Regroups flat top-level preferences into 3 semantic cards:
 *      - 健康与监测 (order 100)
 *      - 提醒与交互 (order 200)
 *      - 显示与连接 (order 300)
 * - Sub-screens (`rootKey != null`):
 *   - Wraps long flat uncategorized sub-screens into logical VitaBridge cards so
 *     Huawei/Xiaomi settings sub-screens never render as raw ungrouped walls.
 */
object VitaBridgeDeviceSpecificSettingsGrouper {

    private const val SEARCH_PREFERENCE_KEY = "searchPreference"
    private const val KEY_DEVELOPER_SCREEN = "pref_screen_developer"
    private val HIDDEN_ROOT_KEYS = setOf(
        "pref_screen_device_card",
        "pref_screen_activity_info",
    )

    private const val MIN_PREFERENCES_TO_GROUP = 5
    private const val MIN_FLAT_TO_GROUP = 4

    @JvmStatic
    @JvmOverloads
    fun groupIntoThreeCards(fragment: PreferenceFragmentCompat, context: Context? = null) {
        if (!VitaBridgeUiMode.isEnabled()) return
        val screen = runCatching { fragment.preferenceScreen }.getOrNull() ?: return
        val ctx = context ?: runCatching { screen.context }.getOrNull()

        // 1) Remove dead upstream screens anywhere in the root tree.
        removeHiddenKeys(screen)

        // 2) Extract pref_screen_developer so it is folded cleanly at the very bottom.
        val developerPref = detachByKey(screen, KEY_DEVELOPER_SCREEN)

        val topLevel = (0 until screen.preferenceCount).map { screen.getPreference(it) }
        val categories = topLevel.filterIsInstance<PreferenceCategory>()
        val nonEmptyCategories = categories.filter { it.preferenceCount > 0 }
        val flatPrefs = topLevel.filter { it !is PreferenceCategory && it.key != SEARCH_PREFERENCE_KEY }

        val shouldRegroup = topLevel.size >= MIN_PREFERENCES_TO_GROUP &&
            !(nonEmptyCategories.size >= 2 && flatPrefs.size <= 1) &&
            flatPrefs.size >= MIN_FLAT_TO_GROUP

        if (shouldRegroup) {
            val pool = mutableListOf<Preference>()
            pool.addAll(flatPrefs)
            for (category in nonEmptyCategories) {
                val children = (0 until category.preferenceCount).map { category.getPreference(it) }
                for (child in children) {
                    category.removePreference(child)
                    pool.add(child)
                }
            }

            val health = mutableListOf<Preference>()
            val interactions = mutableListOf<Preference>()
            val displayConnection = mutableListOf<Preference>()
            for (pref in pool) {
                when {
                    matchesAny(pref, HEALTH_KEYWORDS) -> health.add(pref)
                    matchesAny(pref, INTERACTION_KEYWORDS) -> interactions.add(pref)
                    else -> displayConnection.add(pref)
                }
            }

            for (pref in topLevel) {
                if (pref.key != SEARCH_PREFERENCE_KEY) {
                    screen.removePreference(pref)
                }
            }

            addCard(screen, "vb_dev_settings_health", ctx?.getString(R.string.vb_r2_dev_settings_group_health) ?: "健康与监测", 100, health)
            addCard(screen, "vb_dev_settings_interactions", ctx?.getString(R.string.vb_r2_dev_settings_group_interactions) ?: "提醒与交互", 200, interactions)
            addCard(screen, "vb_dev_settings_display", ctx?.getString(R.string.vb_r2_dev_settings_group_display) ?: "显示与连接", 300, displayConnection)
        }

        // 3) Append collapsible Developer Options card strictly at the bottom (order 9999).
        if (developerPref != null) {
            addCollapsibleDeveloperCard(screen, developerPref, ctx)
        }
    }

    @JvmStatic
    @JvmOverloads
    fun groupSubScreen(fragment: PreferenceFragmentCompat, rootKey: String?, context: Context? = null) {
        if (!VitaBridgeUiMode.isEnabled() || rootKey.isNullOrBlank()) return
        val screen = runCatching { fragment.preferenceScreen }.getOrNull() ?: return
        val ctx = context ?: runCatching { screen.context }.getOrNull()

        val topLevel = (0 until screen.preferenceCount).map { screen.getPreference(it) }
        val existingCategories = topLevel.filterIsInstance<PreferenceCategory>().filter { it.preferenceCount > 0 }
        val flatPrefs = topLevel.filter { it !is PreferenceCategory && it.key != SEARCH_PREFERENCE_KEY }

        // Skip if already categorized cleanly or too short.
        if (existingCategories.isNotEmpty() || flatPrefs.size < MIN_FLAT_TO_GROUP) return

        // Idempotency guard: if already grouped by VitaBridge, do not re-parent again.
        if (topLevel.any { it.key?.startsWith("vb_sub_${rootKey}_") == true }) return

        // For long flat sub-screens (>= 8 items), split semantically while keeping dependency
        // chains (parent switch + dependent children) strictly inside the same card.
        if (flatPrefs.size >= 8) {
            val prefByKey = flatPrefs.mapNotNull { p -> p.key?.let { it to p } }.toMap()
            val bucketItems = flatPrefs.mapIndexed { idx, pref ->
                val rawBucket = when {
                    matchesAny(pref, HEALTH_KEYWORDS) -> 0
                    matchesAny(pref, INTERACTION_KEYWORDS) -> 1
                    else -> 2
                }
                BucketItem(pref.key ?: "vb_anon_$idx", pref.dependency, rawBucket)
            }
            val grouped = partitionPreservingDependencies(bucketItems)
            val health = grouped[0].orEmpty().mapNotNull { item ->
                prefByKey[item.key] ?: flatPrefs.getOrNull(item.key.removePrefix("vb_anon_").toIntOrNull() ?: -1)
            }
            val interactions = grouped[1].orEmpty().mapNotNull { item ->
                prefByKey[item.key] ?: flatPrefs.getOrNull(item.key.removePrefix("vb_anon_").toIntOrNull() ?: -1)
            }
            val other = grouped[2].orEmpty().mapNotNull { item ->
                prefByKey[item.key] ?: flatPrefs.getOrNull(item.key.removePrefix("vb_anon_").toIntOrNull() ?: -1)
            }
            val nonEmptyBuckets = listOf(health, interactions, other).count { it.isNotEmpty() }
            if (nonEmptyBuckets >= 2) {
                for (pref in flatPrefs) screen.removePreference(pref)
                addCard(screen, "vb_sub_${rootKey}_health", ctx?.getString(R.string.vb_r2_dev_settings_sub_health) ?: "监测与采集", 100, health)
                addCard(screen, "vb_sub_${rootKey}_interactions", ctx?.getString(R.string.vb_r2_dev_settings_sub_interactions) ?: "提醒与控制", 200, interactions)
                addCard(screen, "vb_sub_${rootKey}_other", ctx?.getString(R.string.vb_r2_dev_settings_sub_other) ?: "其他选项", 300, other)
                return
            }
        }

        val cardTitle = screen.title?.toString()?.takeIf { it.isNotBlank() }
            ?: ctx?.getString(R.string.vb_r2_dev_settings_sub_default_title)
            ?: "参数设置"
        for (pref in flatPrefs) screen.removePreference(pref)
        addCard(screen, "vb_sub_${rootKey}_all", cardTitle, 100, flatPrefs)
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

    private fun detachByKey(group: PreferenceGroup, targetKey: String): Preference? {
        val children = (0 until group.preferenceCount).map { group.getPreference(it) }
        for (child in children) {
            if (child.key == targetKey) {
                group.removePreference(child)
                return child
            }
            if (child is PreferenceGroup && child !is PreferenceScreen) {
                val found = detachByKey(child, targetKey)
                if (found != null) return found
            }
        }
        return null
    }

    private fun addCollapsibleDeveloperCard(screen: PreferenceScreen, developerPref: Preference, context: Context? = null) {
        val ctx = context ?: screen.context
        val collapsedSummary = ctx.getString(R.string.vb_r2_dev_settings_dev_toggle_collapsed)
        val expandedSummary = ctx.getString(R.string.vb_r2_dev_settings_dev_toggle_expanded)
        val devCategory = PreferenceCategory(ctx).apply {
            key = "vb_dev_settings_developer_cat"
            title = ctx.getString(R.string.vb_r2_dev_settings_dev_cat)
            order = 9999
            isIconSpaceReserved = false
        }
        var expanded = false
        developerPref.isVisible = false
        developerPref.order = 2

        val toggleRow = Preference(ctx).apply {
            key = "vb_dev_settings_developer_toggle"
            title = ctx.getString(R.string.vb_r2_dev_settings_dev_toggle_title)
            summary = collapsedSummary
            order = 1
            isIconSpaceReserved = false
            setOnPreferenceClickListener {
                expanded = !expanded
                developerPref.isVisible = expanded
                summary = if (expanded) expandedSummary else collapsedSummary
                true
            }
        }

        screen.addPreference(devCategory)
        devCategory.addPreference(toggleRow)
        devCategory.addPreference(developerPref)
    }

    data class BucketItem(
        val key: String,
        val dependency: String?,
        val preferredBucket: Int
    )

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
        for (pref in prefs) {
            category.addPreference(pref)
        }
    }

    private fun matchesAny(pref: Preference, keywords: Array<String>): Boolean {
        val key = pref.key?.lowercase() ?: ""
        val title = pref.title?.toString()?.lowercase() ?: ""
        for (kw in keywords) {
            if (key.contains(kw) || title.contains(kw)) return true
        }
        return false
    }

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
