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

import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.view.ContextThemeWrapper
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceManager
import androidx.preference.PreferenceScreen
import androidx.preference.SwitchPreferenceCompat
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettings
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsFragment
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsScreen
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.SettingsRenderHost
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.DeviceSettingRenderer
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.DeviceSettingsSpec
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.ScreenSetting
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.dsl.SwitchSetting
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.MockCoordinatorDependencies
import nodomain.freeyourgadget.gadgetbridge.devices.viatom.F8ScaleCoordinator
import nodomain.freeyourgadget.gadgetbridge.externalevents.gps.GBLocationService
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.util.Prefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class)
class VitaBridgeDeviceSettingsFlatteningTest {
    @get:Rule
    val coordinatorDependencies = MockCoordinatorDependencies()

    class TestSettingsActivity : AppCompatActivity() {
        override fun onCreate(savedInstanceState: Bundle?) {
            setTheme(R.style.GadgetbridgeTheme)
            super.onCreate(savedInstanceState)
        }
    }

    private val context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.GadgetbridgeTheme)
    private val manager = PreferenceManager(context).apply { sharedPreferencesName = "flatten-settings-test" }
    private val root = manager.createPreferenceScreen(context).also(manager::setPreferences)
    private val host = Mockito.mock(SettingsRenderHost::class.java).also {
        Mockito.`when`(it.context).thenReturn(context)
    }

    @Test
    fun promotesOneTwoAndThreeInlineLeavesAndKeepsTheirPositionAndIdentity() {
        val preceding = root.addRow("preceding")
        for (size in 1..3) {
            val child = addScreen(root, "leaf_page_$size")
            val category = PreferenceCategory(context).also(child::addPreference)
            repeat(size) { category.addRow("choice_${size}_$it") }
            PreferenceCategory(context).also(child::addPreference)
            child.addRow("searchPreference").isVisible = false
        }
        val following = root.addRow("following")
        val firstChoice = root.findPreference<Preference>("choice_1_0")

        flatten()

        assertSame(firstChoice, root.findPreference<Preference>("choice_1_0"))
        assertEquals(
            listOf(preceding.key, "choice_1_0", "choice_2_0", "choice_2_1", "choice_3_0", "choice_3_1", "choice_3_2", following.key),
            keys(root),
        )
    }

    @Test
    fun promotesRealXmlPlaceholdersAcrossDeviceFamiliesAndKeepsDirectScreenDefinitions() {
        val dateTime = DeviceSpecificSettingsScreen.DATE_TIME // Huawei/Honor
        val workout = DeviceSpecificSettingsScreen.WORKOUT // GPS-only fixture
        val internet = DeviceSpecificSettingsScreen.INTERNET // Garmin
        val settings = DeviceSpecificSettings().apply {
            addRootScreen(dateTime, R.xml.devicesettings_dateformat, R.xml.devicesettings_timeformat)
            addRootScreen(workout, R.xml.devicesettings_workout_send_gps_to_band)
            addRootScreen(internet, R.xml.devicesettings_device_internet_access,
                R.xml.devicesettings_device_internet_firewall, R.xml.devicesettings_device_internet_firewall_blacklisted_domains)
        }
        settings.rootScreens.forEach { manager.inflateFromResource(context, it, root) }

        flatten(settings)

        assertEquals(
            listOf("dateformat", "timeformat", "workout_send_gps_to_band", "device_internet_access",
                "pref_key_internet_firewall", "pref_key_internet_firewall_blacklisted_domains_warning"),
            keys(root),
        )
        assertEquals(dateTime.key, settings.getRootScreenForSubScreen(R.xml.devicesettings_dateformat))
        assertTrue(manager.sharedPreferences!!.contains("workout_send_gps_to_band"))
        val direct = manager.inflateFromResource(context, dateTime.xml, null).findPreference<PreferenceScreen>(dateTime.key)!!
        settings.getScreen(dateTime.key)!!.drop(1).forEach { manager.inflateFromResource(context, it, direct) }
        assertEquals(listOf("dateformat", "timeformat"), keys(direct))
    }

    @Test
    fun promotesXiaomiDateAndTimeWithWorldClocks() {
        val settings = DeviceSpecificSettings().apply {
            addRootScreen(DeviceSpecificSettingsScreen.DATE_TIME, R.xml.devicesettings_timeformat, R.xml.devicesettings_world_clocks)
        }
        settings.rootScreens.forEach { manager.inflateFromResource(context, it, root) }

        flatten(settings)

        assertEquals(listOf("timeformat", "pref_world_clocks"), keys(root))
    }

    @Test
    fun promotesZeppOsDateAndTimeWithOptionalWorldClocks() {
        val settings = DeviceSpecificSettings().apply {
            addRootScreen(DeviceSpecificSettingsScreen.DATE_TIME, R.xml.devicesettings_dateformat_2,
                R.xml.devicesettings_world_clocks, R.xml.devicesettings_zeppos_sun_moon_utc)
        }
        settings.rootScreens.forEach { manager.inflateFromResource(context, it, root) }

        flatten(settings)

        assertEquals(listOf("dateformat", "pref_world_clocks", "zeppos_sun_moon_utc"), keys(root))
    }

    @Test
    fun rejectedXmlProbeLeavesDefaultsAndLargeCalendarScreenAlone() {
        val settings = DeviceSpecificSettings().apply {
            addRootScreen(DeviceSpecificSettingsScreen.CALENDAR, R.xml.devicesettings_sync_calendar)
        }
        settings.rootScreens.forEach { manager.inflateFromResource(context, it, root) }
        val original = root.getPreference(0)

        flatten(settings)

        assertSame(original, root.getPreference(0))
        assertFalse(manager.sharedPreferences!!.contains("sync_calendar"))
    }

    @Test
    fun keepsProtectedOrCustomScreensNested() {
        val protected = listOf(DeviceSpecificSettingsScreen.DEVELOPER, DeviceSpecificSettingsScreen.BATTERY,
            DeviceSpecificSettingsScreen.DEVICE_CARD, DeviceSpecificSettingsScreen.ACTIVITY_INFO)
        protected.forEach { addScreen(root, it.key).addRow("option_${it.key}") }
        addScreen(root, "too_large").apply { repeat(4) { addRow("large_$it") } }
        addScreen(root, "nested").apply {
            addRow("inline")
            addScreen(this, "grandchild").addRow("nested_choice")
        }
        addScreen(root, "opens_activity").apply {
            intent = Intent("custom.activity")
            addRow("act")
        }
        addScreen(root, "opens_fragment").apply {
            fragment = "custom.Fragment"
            addRow("frag")
        }
        addScreen(root, "custom_click").apply {
            setOnPreferenceClickListener { true }
            addRow("click")
        }
        addScreen(root, "invisible_only").addRow("invisible").isVisible = false
        root.addRow("collision")
        addScreen(root, "duplicates_parent_key").addRow("collision")
        val original = keys(root)

        flatten()

        assertEquals(original, keys(root))
    }

    @Test
    fun fragmentWiresPromotedPreferencesAndStillOpensTheOriginalRootKey() {
        val workout = DeviceSpecificSettingsScreen.WORKOUT
        val gpsKey = "workout_send_gps_to_band"
        val settings = DeviceSpecificSettings().apply {
            addRootScreen(workout, R.xml.devicesettings_workout_send_gps_to_band, R.xml.devicesettings_language_generic)
            addConnectedPreferences(gpsKey)
        }
        val device = Mockito.mock(GBDevice::class.java)
        val coordinator = Mockito.mock(DeviceCoordinator::class.java)
        Mockito.`when`(device.deviceCoordinator).thenReturn(coordinator)
        Mockito.`when`(coordinator.getSupportedLanguageSettings(device)).thenReturn(arrayOf("auto"))
        val activity = Robolectric.buildActivity(TestSettingsActivity::class.java).create().get()

        fun attach(rootKey: String?): DeviceSpecificSettingsFragment {
            val fragment = DeviceSpecificSettingsFragment().apply {
                arguments = Bundle().apply {
                    putParcelable("device", device)
                    putParcelable("deviceSpecificSettings", settings)
                    putString("settingsFileSuffix", "fragment-flatten-test")
                    putString(PreferenceFragmentCompat.ARG_PREFERENCE_ROOT, rootKey)
                }
            }
            activity.supportFragmentManager.beginTransaction()
                .add(fragment, rootKey ?: "root")
                .setMaxLifecycle(fragment, Lifecycle.State.CREATED)
                .commitNow()
            return fragment
        }

        Mockito.mockStatic(GBLocationService::class.java).use { location ->
            location.`when`<Boolean> { GBLocationService.isGpsSupportedAndEnabled() }.thenReturn(true)
            val top = attach(null)
            val promoted = top.findPreference<Preference>(gpsKey)!!
            val language = top.findPreference<ListPreference>("language")!!
            assertSame(top.preferenceScreen, promoted.parent)
            assertNotNull(language.onPreferenceChangeListener)
            assertEquals(listOf("auto"), language.entryValues.toList())
            assertFalse(promoted.isEnabled)
            assertNotNull(top.findPreference<Preference>("${gpsKey}_permission_hint"))
            assertNull(top.findPreference<Preference>(workout.key))

            val direct = attach(workout.key)
            assertEquals(workout.key, direct.preferenceScreen?.key)
            assertNotNull(direct.findPreference<Preference>(gpsKey))
        }
    }

    @Test
    fun keepsLargeScaleUserScreenAndMiScaleTopLevelOption() {
        val model = F8ScaleCoordinator().getDeviceSettings(Mockito.mock(GBDevice::class.java))
        val refresh = DeviceSettingRenderer.render(model.items, root, Prefs(manager.sharedPreferences!!), host)
        try {
            manager.inflateFromResource(context, R.xml.devicesettings_mismartscale, root)
            val users = root.findPreference<PreferenceScreen>("pref_screen_users")!!
            assertTrue(users.preferenceCount > 3)

            flatten(model = model)

            assertSame(users, root.findPreference<Preference>(users.key))
            assertSame(root, root.findPreference<Preference>("pref_miscale_small_objects")!!.parent)
        } finally {
            refresh.cleanup()
        }
    }

    @Test
    fun retainsScreenLevelPredicatesAndInheritsConnectionGateWithoutEnablingReadOnlyRows() {
        val gated = addScreen(root, "connected_only")
        val editable = gated.addRow("choice")
        val readOnly = gated.addRow("read_only").apply { isEnabled = false }
        val model = DeviceSettingsSpec(listOf(
            ScreenSetting("conditional", R.string.ok, visibleWhen = { true }),
        ))
        val conditional = addScreen(root, "conditional").apply { addRow("kept") }
        val settings = DeviceSpecificSettings().apply { addConnectedPreferences(gated.key) }

        val promoted = flatten(settings, model)
        assertSame(conditional, root.findPreference<Preference>(conditional.key))
        promoted.updateConnection(false)
        assertFalse(editable.isEnabled)
        promoted.updateConnection(true)
        assertTrue(editable.isEnabled)
        assertFalse(readOnly.isEnabled)
    }

    @Test
    fun rootGroupingUsesScreenHintAndPreservesDependencyAndDeveloperCard() {
        val workout = addScreen(root, "misc", "Workout")
        val attrs = Robolectric.buildAttributeSet()
            .addAttribute(androidx.preference.R.attr.dependency, "option")
            .build()
        val dependent = Preference(context, attrs).apply { key = "alert_threshold" }
        workout.addPreference(dependent)
        val toggle = SwitchPreferenceCompat(context).apply { key = "option" }
        workout.addPreference(toggle)
        root.addRow("wifi")
        root.addRow("alert")
        root.addRow("country")
        addScreen(root, DeviceSpecificSettingsScreen.DEVELOPER.key)
        val promoted = flatten()

        VitaBridgeDeviceSpecificSettingsGrouper.groupIntoThreeCards(root, promoted)
        VitaBridgeDeviceSpecificSettingsGrouper.groupIntoThreeCards(root, flatten())
        root.onAttached()

        val health = root.findPreference<PreferenceCategory>("vb_dev_settings_health")!!
        assertEquals(listOf("option", "alert_threshold"), keys(health))
        assertEquals(1, keys(root).count { it == "vb_dev_settings_developer_cat" })
        assertFalse(dependent.isEnabled)
        toggle.isChecked = true
        assertTrue(dependent.isEnabled)
        root.onDetached()
    }

    @Test
    fun flattensThirdLevelInsideACategoryOnACurrentSubPage() {
        root.key = "second_level"
        val category = PreferenceCategory(context).apply { key = "category" }.also(root::addPreference)
        val grandchild = addScreen(category, "third_level")
        val leaf = grandchild.addRow("choice")

        repeat(2) {
            VitaBridgeDeviceSpecificSettingsGrouper.groupSubScreen(root, root.key, flatten())
        }

        assertEquals(listOf("choice"), keys(category))
        assertSame(leaf, category.getPreference(0))
        assertNull(root.findPreference<Preference>("third_level"))
    }

    @Test
    fun renderedModelLeavesKeepVisibilityCallbacksAndIncludeLegacySupplement() {
        val model = modelDateTime()
        val settings = DeviceSpecificSettings().apply {
            addRootScreen(DeviceSpecificSettingsScreen.DATE_TIME, R.xml.devicesettings_dateformat)
        }
        val prefs = manager.sharedPreferences!!
        val refresh = DeviceSettingRenderer.render(model.items, root, Prefs(prefs), host)
        try {
            val leaf = root.findPreference<SwitchPreferenceCompat>("model_switch")!!
            val hidden = root.findPreference<Preference>("when_enabled")!!
            flatten(settings, model)
            assertSame(leaf, root.findPreference<Preference>(leaf.key))
            assertFalse(hidden.isVisible)
            assertEquals(listOf("model_switch", "when_enabled", "dateformat"), keys(root))

            assertTrue(leaf.onPreferenceChangeListener!!.onPreferenceChange(leaf, true))
            Mockito.verify(host).notifyPreferenceChanged(leaf.key)
            prefs.edit().putBoolean(leaf.key, true).apply()
            refresh.run()
            assertTrue(hidden.isVisible)
        } finally {
            refresh.cleanup()
        }
    }

    @Test
    fun missingInlineModelChildrenAreRenderedAndTheirVisibilityHandleIsRetained() {
        val model = modelDateTime()
        val key = DeviceSpecificSettingsScreen.DATE_TIME.key
        addScreen(root, key)
        val promoted = flatten(model = model)
        try {
            assertEquals(listOf("model_switch", "when_enabled"), keys(root))
            val hidden = root.findPreference<Preference>("when_enabled")!!
            assertFalse(hidden.isVisible)
            manager.sharedPreferences!!.edit().putBoolean("model_switch", true).apply()
            promoted.refreshHandles.single().run()
            assertTrue(hidden.isVisible)
        } finally {
            promoted.refreshHandles.forEach { it.cleanup() }
        }
    }

    @Test
    fun upstreamModeLeavesScreenHierarchyUntouched() {
        addScreen(root, "shallow").addRow("choice")
        repeat(5) { root.addRow("option_$it") }
        val original = keys(root)
        Mockito.mockStatic(VitaBridgeUiMode::class.java).use { mode ->
            mode.`when`<Boolean> { VitaBridgeUiMode.isEnabled() }.thenReturn(false)
            val promoted = flatten()
            VitaBridgeDeviceSpecificSettingsGrouper.groupIntoThreeCards(root, promoted)
            VitaBridgeDeviceSpecificSettingsGrouper.groupSubScreen(root, "sub_page", promoted)
        }

        assertEquals(original, keys(root))
        assertEquals(listOf("choice"), keys(root.findPreference<PreferenceScreen>("shallow")!!))
    }

    private fun flatten(settings: DeviceSpecificSettings = DeviceSpecificSettings(), model: DeviceSettingsSpec? = null) =
        VitaBridgeDeviceSpecificSettingsGrouper.flattenShallowScreens(root, settings, model, host)

    private fun addScreen(parent: PreferenceGroup, key: String, title: String? = null): PreferenceScreen =
        manager.createPreferenceScreen(context).apply {
            this.key = key
            this.title = title
        }.also(parent::addPreference)

    private fun PreferenceGroup.addRow(key: String) = Preference(context).apply { this.key = key }.also(::addPreference)

    private fun keys(group: PreferenceGroup) = (0 until group.preferenceCount).map(group::getPreference).sorted().map { it.key }

    private fun modelDateTime() = DeviceSettingsSpec(listOf(
        ScreenSetting(DeviceSpecificSettingsScreen.DATE_TIME.key, R.string.dateformat_date_time, children = listOf(
            SwitchSetting("model_switch", R.string.ok),
            SwitchSetting("when_enabled", R.string.cancel, visibleWhen = { it.getBoolean("model_switch", false) }),
        )),
    ))
}
