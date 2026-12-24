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
import android.content.Intent
import android.content.res.XmlResourceParser
import androidx.annotation.XmlRes
import androidx.core.os.ConfigurationCompat
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AboutUserPreferencesActivity
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractSettingsActivityV2
import nodomain.freeyourgadget.gadgetbridge.activities.NotificationManagementActivity
import nodomain.freeyourgadget.gadgetbridge.activities.SettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.SleepAsAndroidPreferencesActivity
import nodomain.freeyourgadget.gadgetbridge.activities.automations.AutomationsSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.charts.ChartsPreferencesActivity
import nodomain.freeyourgadget.gadgetbridge.activities.discovery.DiscoveryPairingPreferenceActivity
import nodomain.freeyourgadget.gadgetbridge.activities.elevation.ElevationSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.maps.MapsSettingsActivity
import org.xmlpull.v1.XmlPullParser
import java.util.Locale

/**
 * Unified native preference XML index so users can find deep native settings directly inside
 * [VitaBridgeSettingsSearchActivity] without exposing a separate "Search full settings list" button.
 */
internal object VitaBridgeNativeSettingsSearchIndex {
    private const val ANDROID_NS = "http://schemas.android.com/apk/res/android"
    private const val APP_NS = "http://schemas.android.com/apk/res-auto"
    private const val MAX_RESULTS = 15

    data class NativeSearchItem(
        val key: String,
        val title: String,
        val summary: String,
        val breadcrumb: String,
        @XmlRes val xmlResId: Int,
        val screenKey: String?,
        val targetActivity: Class<out AbstractSettingsActivityV2>,
    )

    private data class XmlSource(
        @XmlRes val xmlResId: Int,
        val targetActivity: Class<out AbstractSettingsActivityV2>,
        val rootBreadcrumbRes: Int,
    )

    private data class ScreenFrame(
        val key: String?,
        val title: String,
        val skipped: Boolean,
    )

    private val SOURCES = listOf(
        XmlSource(R.xml.preferences, SettingsActivity::class.java, R.string.vb_settings_search_native_section),
        XmlSource(R.xml.about_user, AboutUserPreferencesActivity::class.java, R.string.activity_prefs_about_you),
        XmlSource(R.xml.charts_preferences, ChartsPreferencesActivity::class.java, R.string.activity_prefs_charts),
        XmlSource(R.xml.sleepasandroid_preferences, SleepAsAndroidPreferencesActivity::class.java, R.string.sleepasandroid_settings),
        XmlSource(R.xml.discovery_pairing_preferences, DiscoveryPairingPreferenceActivity::class.java, R.string.activity_prefs_discovery_pairing),
        XmlSource(R.xml.notifications_preferences, NotificationManagementActivity::class.java, R.string.pref_header_notifications),
        XmlSource(R.xml.map_settings, MapsSettingsActivity::class.java, R.string.maps_settings),
        XmlSource(R.xml.elevation_settings, ElevationSettingsActivity::class.java, R.string.elevation_correction),
        XmlSource(R.xml.automations_settings, AutomationsSettingsActivity::class.java, R.string.pref_header_automations),
    )

    /** Subtrees excluded completely (e.g., legacy weather preserves the built-in weather search invariant). */
    private val SKIPPED_SUBTREES = setOf(
        "pref_screen_weather",
        "pref_screen_main",
    )

    /** Keys already represented 1-to-1 by curated entries in [VitaBridgeSettingsSearchIndex]. */
    private val CURATED_DUPLICATE_KEYS = setOf(
        "searchPreference",
        "general_autostartonboot",
        "general_autoconnectonbluetooth",
        "datetime_synconconnect",
        "pref_key_theme",
        "pref_key_theme_amoled_black",
        "pref_key_contrasting_surfaces",
        "block_screenshots",
        "pref_key_accent_color",
        "pref_theme_dynamic_colors_explanation",
        "language",
        "unit_distance",
        "unit_weight",
        "unit_temperature",
        "notification_mode_calls",
        "notification_support_voip_calls",
        "notifications_generic_whenscreenon",
        "notification_filter",
        "notification_times_enabled",
        "notification_times_start",
        "notification_times_end",
        "pref_key_blacklist",
        "pref_category_dashboard",
        "pref_category_healthconnect",
        "pref_category_vitabridge_webhook",
        "pref_category_activity_personal",
        "pref_category_notifications",
        "pref_charts",
        "pref_category_maps",
        "pref_category_elevation_correction",
        "pref_screen_automations",
        "pref_screen_quick_settings",
        "pref_category_sleepasandroid",
        "pref_discovery_pairing",
        "opentracks_packagename",
        "navigation_settings",
        "pref_category_internethelper",
    )

    private val separators = Regex("[^\\p{L}\\p{N}]+")

    @Volatile
    private var cachedLocaleTag: String? = null

    @Volatile
    private var cachedItems: List<NativeSearchItem> = emptyList()

    fun search(context: Context, rawQuery: String): List<NativeSearchItem> {
        val query = normalize(rawQuery)
        if (query.isEmpty()) return emptyList()
        val terms = query.split(' ').filter { it.isNotEmpty() }
        if (terms.isEmpty()) return emptyList()

        return items(context).mapNotNull { item ->
            val score = scoreOf(item, query, terms) ?: return@mapNotNull null
            item to score
        }.sortedWith(compareBy({ it.second }, { it.first.title.length }, { it.first.title }))
            .take(MAX_RESULTS)
            .map { it.first }
    }

    fun open(context: Context, item: NativeSearchItem) {
        val intent = Intent(context, item.targetActivity).apply {
            if (!item.screenKey.isNullOrBlank()) {
                putExtra(AbstractSettingsActivityV2.EXTRA_PREF_SCREEN, item.screenKey)
            }
            putExtra(AbstractSettingsActivityV2.EXTRA_PREF_HIGHLIGHT, item.key)
        }
        context.startActivity(intent)
    }

    internal fun items(context: Context): List<NativeSearchItem> {
        val localeTag = (ConfigurationCompat.getLocales(context.resources.configuration)[0] ?: Locale.getDefault()).toLanguageTag()
        val existing = cachedItems
        if (cachedLocaleTag == localeTag && existing.isNotEmpty()) {
            return existing
        }
        return synchronized(this) {
            if (cachedLocaleTag == localeTag && cachedItems.isNotEmpty()) {
                cachedItems
            } else {
                val parsed = SOURCES.flatMap { parseSource(context, it) }
                cachedLocaleTag = localeTag
                cachedItems = parsed
                parsed
            }
        }
    }

    private fun parseSource(context: Context, source: XmlSource): List<NativeSearchItem> {
        val results = mutableListOf<NativeSearchItem>()
        val rootBreadcrumb = runCatching { context.getString(source.rootBreadcrumbRes) }.getOrDefault("")
        val parser = try {
            context.resources.getXml(source.xmlResId)
        } catch (_: Exception) {
            return emptyList()
        }
        val stack = ArrayDeque<ScreenFrame>()
        val seenKeys = mutableSetOf<String>()
        parser.use { xml ->
            var event = xml.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        val tag = xml.name.orEmpty()
                        val key = resolveStringAttr(context, xml, ANDROID_NS, "key")
                        val title = resolveStringAttr(context, xml, ANDROID_NS, "title")
                        val summary = resolveStringAttr(context, xml, ANDROID_NS, "summary")
                        val visible = xml.getAttributeBooleanValue(APP_NS, "isPreferenceVisible", true)
                        val parentSkipped = stack.lastOrNull()?.skipped == true

                        if (tag == "PreferenceScreen" || tag == "PreferenceCategory") {
                            val skipThis = parentSkipped || !visible || key in SKIPPED_SUBTREES
                            val parentScreenKey = stack.lastOrNull()?.key
                            if (tag == "PreferenceScreen" && !skipThis && stack.isNotEmpty() && key.isNotBlank() && title.isNotBlank() && key !in CURATED_DUPLICATE_KEYS) {
                                if (seenKeys.add(key)) {
                                    results.add(
                                        NativeSearchItem(
                                            key = key,
                                            title = title,
                                            summary = summary,
                                            breadcrumb = breadcrumbFor(rootBreadcrumb, stack),
                                            xmlResId = source.xmlResId,
                                            screenKey = parentScreenKey,
                                            targetActivity = source.targetActivity,
                                        ),
                                    )
                                }
                            }
                            stack.addLast(ScreenFrame(key = if (tag == "PreferenceScreen") key.takeIf { it.isNotBlank() } else parentScreenKey, title = title, skipped = skipThis))
                        } else if (!parentSkipped && visible && isIndexableLeaf(tag)) {
                            if (key.isNotBlank() && title.isNotBlank() && key !in CURATED_DUPLICATE_KEYS && seenKeys.add(key)) {
                                results.add(
                                    NativeSearchItem(
                                        key = key,
                                        title = title,
                                        summary = summary,
                                        breadcrumb = breadcrumbFor(rootBreadcrumb, stack),
                                        xmlResId = source.xmlResId,
                                        screenKey = stack.lastOrNull()?.key,
                                        targetActivity = source.targetActivity,
                                    ),
                                )
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        if ((xml.name == "PreferenceScreen" || xml.name == "PreferenceCategory") && stack.isNotEmpty()) {
                            stack.removeLast()
                        }
                    }
                }
                event = xml.next()
            }
        }
        return results
    }

    private fun isIndexableLeaf(tag: String): Boolean {
        if (tag == "PreferenceCategory" || tag.endsWith("SearchPreference")) return false
        return tag.endsWith("Preference") || tag.endsWith("SwitchPreferenceCompat") || tag == "Preference"
    }

    private fun breadcrumbFor(root: String, stack: ArrayDeque<ScreenFrame>): String {
        val titles = stack.mapNotNull { it.title.takeIf(String::isNotBlank) }
        return if (titles.isNotEmpty()) titles.joinToString(" · ") else root
    }

    private fun resolveStringAttr(context: Context, xml: XmlResourceParser, ns: String, name: String): String {
        val resId = xml.getAttributeResourceValue(ns, name, 0)
        if (resId != 0) {
            return runCatching { context.getString(resId) }.getOrDefault("")
        }
        return xml.getAttributeValue(ns, name).orEmpty().trim()
    }

    private fun scoreOf(item: NativeSearchItem, query: String, terms: List<String>): Int? {
        val normTitle = normalize(item.title)
        if (normTitle == query) return 0
        if (normTitle.startsWith(query)) return 1
        if (query in normTitle) return 2
        val haystack = normalize("${item.title} ${item.summary} ${item.breadcrumb}")
        return if (terms.all { it in haystack }) 3 else null
    }

    private fun normalize(text: String) = text.lowercase(Locale.ROOT).replace(separators, " ").trim()
}
