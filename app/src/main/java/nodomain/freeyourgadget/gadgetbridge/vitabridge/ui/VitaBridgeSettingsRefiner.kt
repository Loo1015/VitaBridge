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

import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceScreen
import nodomain.freeyourgadget.gadgetbridge.R

/**
 * Cleans up legacy Gadgetbridge preference screens ("pref_screen_general" & "pref_screen_user_interface")
 * in the VitaBridge flavor without modifying upstream preferences.xml:
 * - Removes confusing legacy main-screen/drawer toggles & raw "Gadgetbridge" explanations from UI settings.
 * - Moves Language & Units to the very top of General Settings and groups startup/Bluetooth switches
 *   neatly at the bottom with plain-language descriptions.
 */
object VitaBridgeSettingsRefiner {

    @JvmStatic
    fun refine(fragment: PreferenceFragmentCompat, rootKey: String?) {
        if (!VitaBridgeUiMode.isEnabled()) return
        when (rootKey) {
            "pref_screen_user_interface" -> refineUserInterface(fragment)
            "pref_screen_general" -> refineGeneral(fragment)
        }
    }

    private fun refineUserInterface(fragment: PreferenceFragmentCompat) {
        val ctx = fragment.context ?: return
        fragment.preferenceScreen ?: return
        fragment.activity?.title = ctx.getString(R.string.vb_r2_hc_pref_ui_title)

        // Hide raw Gadgetbridge dynamic color explanation & legacy main-screen drawer/bottom-nav toggles
        fragment.findPreference<Preference>("pref_theme_dynamic_colors_explanation")?.isVisible = false
        fragment.findPreference<Preference>("pref_key_contrasting_surfaces")?.isVisible = false
        fragment.findPreference<Preference>("pref_screen_main")?.isVisible = false

        // Clean plain-language copy for remaining appearance items
        fragment.findPreference<Preference>("pref_key_theme")?.apply {
            order = 10
            title = ctx.getString(R.string.vb_r2_hc_pref_theme_mode)
        }
        fragment.findPreference<Preference>("pref_key_theme_amoled_black")?.apply {
            order = 20
            title = ctx.getString(R.string.vb_r2_hc_pref_amoled_title)
            summary = ctx.getString(R.string.vb_r2_hc_pref_amoled_summary)
        }
        fragment.findPreference<Preference>("pref_key_accent_color")?.apply {
            order = 30
            title = ctx.getString(R.string.vb_r2_hc_pref_accent_color)
        }
        fragment.findPreference<Preference>("block_screenshots")?.apply {
            order = 40
            title = ctx.getString(R.string.vb_r2_hc_pref_block_screenshots_title)
            summary = ctx.getString(R.string.vb_r2_hc_pref_block_screenshots_summary)
        }
        fragment.findPreference<Preference>("pref_refresh_on_swipe")?.apply {
            order = 50
            title = ctx.getString(R.string.vb_r2_hc_pref_pull_sync_title)
            summary = ctx.getString(R.string.vb_r2_hc_pref_pull_sync_summary)
        }
    }

    private fun refineGeneral(fragment: PreferenceFragmentCompat) {
        val ctx = fragment.context ?: return
        val screen: PreferenceScreen = fragment.preferenceScreen ?: return
        fragment.activity?.title = ctx.getString(R.string.vb_r2_hc_pref_general_title)

        // 1. Language & Units right at the very top (matching the entry description)
        fragment.findPreference<Preference>("language_category")?.apply {
            order = 10
            title = ctx.getString(R.string.vb_r2_hc_pref_language)
        }
        fragment.findPreference<Preference>("pref_key_units")?.apply {
            order = 20
            title = ctx.getString(R.string.vb_r2_hc_pref_units)
        }
        fragment.findPreference<Preference>("pref_key_datetime")?.apply {
            order = 30
            title = ctx.getString(R.string.vb_r2_hc_pref_datetime)
        }

        // 2. Location category right after datetime
        for (i in 0 until screen.preferenceCount) {
            val child = screen.getPreference(i)
            if (child is PreferenceCategory && child.findPreference<Preference>("location_aquire") != null) {
                child.order = 40
                child.title = ctx.getString(R.string.vb_r2_hc_pref_location_cat_title)
                child.summary = ctx.getString(R.string.vb_r2_hc_pref_location_cat_summary)
                child.findPreference<Preference>("location_aquire")?.apply {
                    title = ctx.getString(R.string.vb_r2_hc_pref_location_acquire_title)
                    summary = ctx.getString(R.string.vb_r2_hc_pref_location_acquire_summary)
                }
                child.findPreference<Preference>("use_updated_location_if_available")?.apply {
                    title = ctx.getString(R.string.vb_r2_hc_pref_location_auto_title)
                    summary = ctx.getString(R.string.vb_r2_hc_pref_location_auto_summary)
                }
                break
            }
        }

        // 3. Move startup & Bluetooth behavior toggles neatly to the bottom with clear explanations
        val autoStart = fragment.findPreference<Preference>("general_autostartonboot")
        val autoConnectBt = fragment.findPreference<Preference>("general_autoconnectonbluetooth")
        val reconnectOnlyConnected = fragment.findPreference<Preference>("general_reconnectonlytoconnected")
        val showChangelog = fragment.findPreference<Preference>("show_changelog")

        val startupCat = fragment.findPreference<PreferenceCategory>("vb_cat_startup_bt")
            ?: PreferenceCategory(ctx).apply {
                key = "vb_cat_startup_bt"
                order = 50
                title = ctx.getString(R.string.vb_r2_hc_pref_startup_bt_cat)
                isIconSpaceReserved = false
                screen.addPreference(this)
            }

        listOfNotNull(autoStart, autoConnectBt).forEach { pref ->
            screen.removePreference(pref)
            startupCat.addPreference(pref)
        }

        autoStart?.apply {
            order = 10
            title = ctx.getString(R.string.vb_r2_hc_pref_autostart_title)
            summary = ctx.getString(R.string.vb_r2_hc_pref_autostart_summary)
        }
        autoConnectBt?.apply {
            order = 20
            title = ctx.getString(R.string.vb_r2_hc_pref_autoconnect_bt_title)
            summary = ctx.getString(R.string.vb_r2_hc_pref_autoconnect_bt_summary)
        }
        reconnectOnlyConnected?.apply {
            title = ctx.getString(R.string.vb_r2_hc_pref_reconnect_only_title)
            summary = ctx.getString(R.string.vb_r2_hc_pref_reconnect_only_summary)
        }
        showChangelog?.apply {
            title = ctx.getString(R.string.vb_r2_hc_pref_changelog_title)
            summary = ctx.getString(R.string.vb_r2_hc_pref_changelog_summary)
        }

        // 4. Fold rarely used legacy options into a collapsed bottom card.
        val rarelyUsed = listOf(
            "pref_screen_rtl",
            "units_nautical",
            "location_latitude",
            "location_longitude",
            "show_changelog",
            "general_reconnectonlytoconnected",
        ).mapNotNull { fragment.findPreference<Preference>(it) }
        if (rarelyUsed.isNotEmpty() && fragment.findPreference<PreferenceCategory>("vb_cat_general_more") == null) {
            val moreCat = PreferenceCategory(ctx).apply {
                key = "vb_cat_general_more"
                order = 900
                title = ctx.getString(R.string.vb_settings_general_more_cat)
                isIconSpaceReserved = false
                screen.addPreference(this)
            }
            val collapsedSummary = ctx.getString(R.string.vb_settings_general_more_collapsed, rarelyUsed.size)
            val expandedSummary = ctx.getString(R.string.vb_settings_general_more_expanded)
            var expanded = false
            val toggleRow = Preference(ctx).apply {
                key = "vb_general_more_toggle"
                title = ctx.getString(R.string.vb_settings_general_more_title)
                summary = collapsedSummary
                order = 0
                isIconSpaceReserved = false
                setOnPreferenceClickListener {
                    expanded = !expanded
                    rarelyUsed.forEach { it.isVisible = expanded }
                    summary = if (expanded) expandedSummary else collapsedSummary
                    true
                }
            }
            moreCat.addPreference(toggleRow)
            rarelyUsed.forEachIndexed { index, pref ->
                pref.parent?.removePreference(pref)
                pref.order = index + 1
                pref.isVisible = false
                moreCat.addPreference(pref)
            }
        }
    }
}
