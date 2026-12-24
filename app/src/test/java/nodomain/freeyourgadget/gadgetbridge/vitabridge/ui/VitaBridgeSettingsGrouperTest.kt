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

import android.os.Bundle
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceManager
import com.mobeta.android.dslv.DragSortListPreference
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsFragment
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.service.devices.xiaomi.XiaomiPreferences
import nodomain.freeyourgadget.gadgetbridge.test.GBTestApplication
import org.robolectric.Robolectric
import androidx.appcompat.app.AppCompatActivity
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

    @Test
    fun reparentingDragSortListPreferenceDoesNotFireChangeListener() {
        val context = RuntimeEnvironment.getApplication()
        val manager = PreferenceManager(context)
        val screen = manager.createPreferenceScreen(context)
        val sortable = DragSortListPreference(context, null).apply {
            key = "display_items_sortable"
            entries = arrayOf("A", "B")
            entryValues = arrayOf("a", "b")
            setDefaultValue(arrayOf<CharSequence>("a"))
        }
        screen.addPreference(sortable)

        var listenerCalls = 0
        sortable.setOnPreferenceChangeListener { _, _ ->
            listenerCalls++
            true
        }

        // Simulate groupSubScreen() removing and re-adding into a new PreferenceCategory.
        screen.removePreference(sortable)
        val category = PreferenceCategory(context).apply { key = "vb_sub_test" }
        screen.addPreference(category)
        category.addPreference(sortable)

        assertEquals(0, listenerCalls)
    }

    @Test
    fun miBand8ProDisplaySubScreenOpensWithoutNpeAndGroupsItems() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val address = "11:22:33:44:55:66"
        val device = GBDevice(address, "Xiaomi Smart Band 8 Pro 1234", "Xiaomi Smart Band 8 Pro", null, DeviceType.MIBAND8PRO)
        GBApplication.getDeviceSpecificSharedPrefs(address).edit()
            .putBoolean(XiaomiPreferences.FEAT_DISPLAY_ITEMS, true)
            .putBoolean(XiaomiPreferences.FEAT_WIDGETS, true)
            .putBoolean(XiaomiPreferences.FEAT_PASSWORD, true)
            .putString("display_items_sortable_possible_values", "1,2")
            .putString("display_items_sortable_possible_value_labels", "Status,Heart rate")
            .commit()

        val controller = Robolectric.buildActivity(AppCompatActivity::class.java).setup()
        try {
            val activity = controller.get()
            activity.setTheme(R.style.GadgetbridgeTheme)
            val method = DeviceSpecificSettingsFragment::class.java.getDeclaredMethod(
                "newInstance",
                GBDevice::class.java,
                DeviceSettingsActivity.MENU_ENTRY_POINTS::class.java,
            )
            method.isAccessible = true
            val fragment = method.invoke(
                null,
                device,
                DeviceSettingsActivity.MENU_ENTRY_POINTS.DEVICE_SETTINGS,
            ) as DeviceSpecificSettingsFragment
            val args = fragment.arguments ?: Bundle()
            args.putString(PreferenceFragmentCompat.ARG_PREFERENCE_ROOT, "pref_screen_display")
            fragment.arguments = args

            activity.supportFragmentManager.beginTransaction()
                .add(android.R.id.content, fragment)
                .commitNow()

            assertNotNull(fragment.findPreference<Preference>("display_items_sortable"))
            assertNotNull(fragment.findPreference<Preference>("pref_widgets"))
            assertNotNull(fragment.findPreference<Preference>("pref_password_enabled"))
            assertNotNull(fragment.findPreference<Preference>("pref_password"))
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
