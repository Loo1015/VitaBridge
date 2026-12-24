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
import androidx.preference.PreferenceManager
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.test.GBTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = GBTestApplication::class)
class VitaBridgeSettingsGrouperTest {

    @Test
    fun dependentChildStaysInSameBucketAsParentWithParentFirst() {
        val items = listOf(
            VitaBridgeDeviceSpecificSettingsGrouper.BucketItem("spo_low_alert", "spo_automatic_enable", 1),
            VitaBridgeDeviceSpecificSettingsGrouper.BucketItem("trusleep", null, 0),
            VitaBridgeDeviceSpecificSettingsGrouper.BucketItem("spo_automatic_enable", null, 0),
            VitaBridgeDeviceSpecificSettingsGrouper.BucketItem("misc_option", null, 2)
        )

        val buckets = VitaBridgeDeviceSpecificSettingsGrouper.partitionPreservingDependencies(items)
        val healthKeys = buckets[0].orEmpty().map { it.key }
        val otherKeys = buckets[2].orEmpty().map { it.key }

        assertTrue("spo_low_alert should follow parent spo_automatic_enable into bucket 0", "spo_low_alert" in healthKeys)
        assertTrue(
            "parent should appear before dependent child",
            healthKeys.indexOf("spo_automatic_enable") < healthKeys.indexOf("spo_low_alert")
        )
        assertEquals(listOf("misc_option"), otherKeys)
    }

    @Test
    fun allIndependentSiblingsArePreservedWithoutLoss() {
        val items = listOf(
            VitaBridgeDeviceSpecificSettingsGrouper.BucketItem("trusleep", null, 0),
            VitaBridgeDeviceSpecificSettingsGrouper.BucketItem("sleep_breath", "trusleep", 0),
            VitaBridgeDeviceSpecificSettingsGrouper.BucketItem("heartrate_auto", null, 0),
            VitaBridgeDeviceSpecificSettingsGrouper.BucketItem("dnd_alert", null, 1),
            VitaBridgeDeviceSpecificSettingsGrouper.BucketItem("country_code", null, 2)
        )

        val buckets = VitaBridgeDeviceSpecificSettingsGrouper.partitionPreservingDependencies(items)
        val total = buckets.values.sumOf { it.size }
        assertEquals(items.size, total)
        assertEquals(listOf("trusleep", "sleep_breath", "heartrate_auto"), buckets[0].orEmpty().map { it.key })
        assertEquals(listOf("dnd_alert"), buckets[1].orEmpty().map { it.key })
        assertEquals(listOf("country_code"), buckets[2].orEmpty().map { it.key })
    }

    @Test
    fun hidesLegacyDashboardAndFoldsAdvancedScreensWhenRegularSettingsExist() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val context = RuntimeEnvironment.getApplication()
        val manager = PreferenceManager(context)
        val screen = manager.createPreferenceScreen(context)
        listOf(
            "pref_screen_dashboard",
            "pref_heartrate",
            "pref_sleep",
            "pref_misc_display",
            "pref_misc_theme",
            "pref_screen_connection",
            "pref_screen_advanced_settings",
            "pref_screen_developer",
            "pref_screen_authentication",
        ).forEach { key ->
            screen.addPreference(Preference(context).apply { this.key = key; title = key })
        }

        VitaBridgeDeviceSpecificSettingsGrouper.groupIntoThreeCards(
            screen,
            VitaBridgeDeviceSpecificSettingsGrouper.PromotedSettings(),
        )

        assertNull(screen.findPreference<Preference>("pref_screen_dashboard"))
        assertNotNull(screen.findPreference<Preference>("pref_heartrate"))
        val displayCard = screen.findPreference<PreferenceCategory>("vb_dev_settings_display")
        assertNotNull(displayCard)
        assertEquals(context.getString(R.string.vb_r2_dev_settings_group_display), displayCard!!.title)

        val toggle = screen.findPreference<Preference>("vb_dev_settings_developer_toggle")
        assertNotNull(toggle)
        assertEquals(context.getString(R.string.vb_r2_dev_settings_dev_toggle_collapsed, 4), toggle!!.summary)
        val foldedConn = screen.findPreference<Preference>("pref_screen_connection")
        val foldedAdv = screen.findPreference<Preference>("pref_screen_advanced_settings")
        val foldedDev = screen.findPreference<Preference>("pref_screen_developer")
        val foldedAuth = screen.findPreference<Preference>("pref_screen_authentication")
        assertFalse(foldedConn!!.isVisible)
        assertFalse(foldedAdv!!.isVisible)
        assertFalse(foldedDev!!.isVisible)
        assertFalse(foldedAuth!!.isVisible)

        toggle.onPreferenceClickListener!!.onPreferenceClick(toggle)
        assertEquals(context.getString(R.string.vb_r2_dev_settings_dev_toggle_expanded), toggle.summary)
        assertTrue(foldedConn.isVisible)
        assertTrue(foldedAdv.isVisible)
        assertTrue(foldedDev.isVisible)
        assertTrue(foldedAuth.isVisible)
    }

    @Test
    fun keepsAuthScreenVisibleWhenItIsTheOnlySettingOnDevice() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val context = RuntimeEnvironment.getApplication()
        val manager = PreferenceManager(context)
        val screen = manager.createPreferenceScreen(context)
        screen.addPreference(Preference(context).apply { key = "pref_screen_authentication"; title = "Auth" })

        VitaBridgeDeviceSpecificSettingsGrouper.groupIntoThreeCards(
            screen,
            VitaBridgeDeviceSpecificSettingsGrouper.PromotedSettings(),
        )

        assertNull(screen.findPreference<Preference>("vb_dev_settings_developer_toggle"))
        val auth = screen.findPreference<Preference>("pref_screen_authentication")
        assertNotNull(auth)
        assertTrue(auth!!.isVisible)
    }

    @Test
    fun foldsInitialSetupPreferencesWhileProtectingHighFrequencyItems() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val context = RuntimeEnvironment.getApplication()
        val manager = PreferenceManager(context)
        val screen = manager.createPreferenceScreen(context)
        listOf(
            "pref_heartrate",
            "pref_lift_wrist",
            "pref_screen_brightness",
            "pref_wearlocation",
            "pref_dateformat",
            "pref_screen_calendar",
        ).forEach { key ->
            screen.addPreference(Preference(context).apply { this.key = key; title = key })
        }

        VitaBridgeDeviceSpecificSettingsGrouper.groupIntoThreeCards(
            screen,
            VitaBridgeDeviceSpecificSettingsGrouper.PromotedSettings(),
        )

        val initToggle = screen.findPreference<Preference>("vb_dev_settings_initial_prefs_toggle")
        assertNotNull(initToggle)
        assertEquals(context.getString(R.string.vb_r2_dev_settings_init_toggle_collapsed, 3), initToggle!!.summary)
        assertFalse(screen.findPreference<Preference>("pref_wearlocation")!!.isVisible)
        assertFalse(screen.findPreference<Preference>("pref_dateformat")!!.isVisible)
        assertFalse(screen.findPreference<Preference>("pref_screen_calendar")!!.isVisible)
        assertTrue(screen.findPreference<Preference>("pref_lift_wrist")!!.isVisible)
        assertTrue(screen.findPreference<Preference>("pref_heartrate")!!.isVisible)

        initToggle.onPreferenceClickListener!!.onPreferenceClick(initToggle)
        assertTrue(screen.findPreference<Preference>("pref_wearlocation")!!.isVisible)
        assertTrue(screen.findPreference<Preference>("pref_dateformat")!!.isVisible)
        assertTrue(screen.findPreference<Preference>("pref_screen_calendar")!!.isVisible)
    }

    @Test
    fun keepsInitialSetupPreferencesVisibleWhenTheyAreTheOnlySettings() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val context = RuntimeEnvironment.getApplication()
        val manager = PreferenceManager(context)
        val screen = manager.createPreferenceScreen(context)
        screen.addPreference(Preference(context).apply { key = "pref_wearlocation"; title = "Wear" })

        VitaBridgeDeviceSpecificSettingsGrouper.groupIntoThreeCards(
            screen,
            VitaBridgeDeviceSpecificSettingsGrouper.PromotedSettings(),
        )

        assertNull(screen.findPreference<Preference>("vb_dev_settings_initial_prefs_toggle"))
        assertTrue(screen.findPreference<Preference>("pref_wearlocation")!!.isVisible)
    }
}
