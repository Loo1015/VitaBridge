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
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceGroup
import androidx.preference.PreferenceManager
import androidx.preference.PreferenceScreen
import androidx.preference.SwitchPreferenceCompat
import com.mobeta.android.dslv.DragSortListPreference
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettings
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsFragment
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsScreen
import nodomain.freeyourgadget.gadgetbridge.devices.huawei.HuaweiDeviceStateManager
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.service.devices.xiaomi.XiaomiPreferences
import nodomain.freeyourgadget.gadgetbridge.test.GBTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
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
            VitaBridgeDeviceSpecificSettingsGrouper.BucketItem("misc_option", null, 2),
        )

        val buckets = VitaBridgeDeviceSpecificSettingsGrouper.partitionPreservingDependencies(items)
        val healthKeys = buckets[0].orEmpty().map { it.key }
        val otherKeys = buckets[2].orEmpty().map { it.key }

        assertTrue("spo_low_alert should follow parent spo_automatic_enable into bucket 0", "spo_low_alert" in healthKeys)
        assertTrue(
            "parent should appear before dependent child",
            healthKeys.indexOf("spo_automatic_enable") < healthKeys.indexOf("spo_low_alert"),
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
            VitaBridgeDeviceSpecificSettingsGrouper.BucketItem("country_code", null, 2),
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
        assertEquals(context.getString(R.string.vb_hw_root_group_display), displayCard!!.title)

        val advancedCard = screen.findPreference<PreferenceCategory>("vb_dev_settings_developer_cat")
        assertNotNull(advancedCard)
        assertEquals(context.getString(R.string.vb_hw_root_advanced_cat), advancedCard!!.title)

        val toggle = screen.findPreference<Preference>("vb_dev_settings_developer_toggle")
        assertNotNull(toggle)
        assertEquals(context.getString(R.string.vb_hw_root_advanced_toggle_collapsed, 4), toggle!!.summary)
        val foldedConn = screen.findPreference<Preference>("pref_screen_connection")
        val foldedAdv = screen.findPreference<Preference>("pref_screen_advanced_settings")
        val foldedDev = screen.findPreference<Preference>("pref_screen_developer")
        val foldedAuth = screen.findPreference<Preference>("pref_screen_authentication")
        assertFalse(foldedConn!!.isVisible)
        assertFalse(foldedAdv!!.isVisible)
        assertFalse(foldedDev!!.isVisible)
        assertFalse(foldedAuth!!.isVisible)

        toggle.onPreferenceClickListener!!.onPreferenceClick(toggle)
        assertEquals(context.getString(R.string.vb_hw_root_advanced_toggle_expanded), toggle.summary)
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

        val setupCard = screen.findPreference<PreferenceCategory>("vb_dev_settings_initial_prefs_cat")
        assertNotNull(setupCard)
        assertEquals(context.getString(R.string.vb_hw_root_setup_cat), setupCard!!.title)

        val initToggle = screen.findPreference<Preference>("vb_dev_settings_initial_prefs_toggle")
        assertNotNull(initToggle)
        assertEquals(context.getString(R.string.vb_hw_root_setup_toggle_collapsed, 3), initToggle!!.summary)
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
    fun noTopTileManageCardInHardwareSettings() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val context = RuntimeEnvironment.getApplication()
        val wearable = GBDevice("AA:BB:CC:DD:EE:01", "HONOR Band 10-001", "Honor Band 10", null, DeviceType.HONORBAND10)
        val scale = GBDevice("AA:BB:CC:DD:EE:02", "MIBCS", "Mi Body Composition Scale", null, DeviceType.MICOMPOSITIONSCALE)

        listOf(wearable, scale).forEach { device ->
            val manager = PreferenceManager(context)
            val screen = manager.createPreferenceScreen(context)
            listOf("pref_heartrate", "pref_notifications", "pref_display", "pref_screen_connection").forEach { key ->
                screen.addPreference(Preference(context).apply { this.key = key; title = key })
            }

            VitaBridgeDeviceSpecificSettingsGrouper.groupIntoThreeCards(
                screen,
                VitaBridgeDeviceSpecificSettingsGrouper.PromotedSettings(),
                device,
            )

            assertNull(screen.findPreference<Preference>("vb_dev_settings_tiles_cat"))
            assertNull(screen.findPreference<Preference>("vb_dev_settings_tiles_manage"))
            assertNull(screen.findPreference<Preference>("vb_dev_settings_scale_power_link"))
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun flatRootSwitchesGetFallbackSummariesAndKeepFindPhonePairAdjacent() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val context = RuntimeEnvironment.getApplication()
        val manager = PreferenceManager(context)
        val screen = manager.createPreferenceScreen(context)
        listOf(
            "disable_find_phone_with_dnd",
            "allow_accept_calls",
            "allow_reject_calls",
            "camera_remote",
            "find_phone",
        ).forEach { key ->
            screen.addPreference(SwitchPreferenceCompat(context).apply { this.key = key; title = key })
        }

        VitaBridgeDeviceSpecificSettingsGrouper.groupIntoThreeCards(
            screen,
            VitaBridgeDeviceSpecificSettingsGrouper.PromotedSettings(),
        )

        val interactionCard = screen.findPreference<PreferenceCategory>("vb_dev_settings_interactions")
        assertNotNull(interactionCard)
        val keys = orderedKeys(interactionCard!!)
        val findIndex = keys.indexOf("find_phone")
        val disableIndex = keys.indexOf("disable_find_phone_with_dnd")
        assertTrue("find_phone should exist in interactions card", findIndex >= 0)
        assertEquals("disable_find_phone_with_dnd must follow find_phone", findIndex + 1, disableIndex)

        listOf(
            "find_phone",
            "disable_find_phone_with_dnd",
            "allow_accept_calls",
            "allow_reject_calls",
            "camera_remote",
        ).forEach { key ->
            val summary = screen.findPreference<Preference>(key)?.summary?.toString().orEmpty()
            assertTrue("Expected non-empty fallback summary for $key", summary.isNotBlank())
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun honorBand10RootScreenGroupsCleanlyWithChineseLabelsAndDynamicSummaries() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val device = configureHonorBand10("CC:DD:EE:FF:00:10", includeCountryRestricted = false)

        withFragment(device, rootKey = null) { fragment ->
            val screen = requireNotNull(fragment.preferenceScreen)
            assertNull(screen.findPreference<Preference>("vb_dev_settings_tiles_cat"))
            assertNull(screen.findPreference<Preference>("vb_dev_settings_tiles_manage"))

            val healthCard = screen.findPreference<PreferenceCategory>("vb_dev_settings_health")
            val interactionsCard = screen.findPreference<PreferenceCategory>("vb_dev_settings_interactions")
            val displayCard = screen.findPreference<PreferenceCategory>("vb_dev_settings_display")
            val setupCard = screen.findPreference<PreferenceCategory>("vb_dev_settings_initial_prefs_cat")
            val advancedCard = screen.findPreference<PreferenceCategory>("vb_dev_settings_developer_cat")

            assertNotNull(healthCard)
            assertNotNull(interactionsCard)
            assertNotNull(displayCard)
            assertNotNull(setupCard)
            assertNotNull(advancedCard)

            assertEquals("健康与运动", healthCard!!.title)
            assertEquals("通知与设备交互", interactionsCard!!.title)
            assertEquals("屏幕与佩戴", displayCard!!.title)
            assertEquals("基础配置与地区", setupCard!!.title)
            assertEquals("连接、权限与高级维护", advancedCard!!.title)

            val healthScreen = healthCard.findPreference<Preference>("pref_screen_health")
            val workoutScreen = healthCard.findPreference<Preference>("pref_screen_workout")
            val notifScreen = interactionsCard.findPreference<Preference>("pref_screen_notifications")
            val displayScreen = displayCard.findPreference<Preference>("pref_screen_display")

            assertNotNull(healthScreen)
            assertEquals("健康监测项", healthScreen!!.title)
            val healthSummary = healthScreen.summary?.toString().orEmpty()
            assertTrue("Expected dynamic health summary, got: $healthSummary", healthSummary.contains("心率"))
            assertTrue("Expected dynamic health summary, got: $healthSummary", healthSummary.contains("血氧"))
            assertTrue("Expected dynamic health summary, got: $healthSummary", healthSummary.contains("睡眠"))
            assertTrue("Expected dynamic health summary, got: $healthSummary", healthSummary.contains("压力"))

            assertNotNull(workoutScreen)
            assertEquals("运动与训练", workoutScreen!!.title)
            assertTrue(workoutScreen.summary?.toString().orEmpty().isNotBlank())

            assertNotNull(notifScreen)
            assertEquals("消息通知与勿扰", notifScreen!!.title)
            assertTrue(notifScreen.summary?.toString().orEmpty().isNotBlank())

            assertNotNull(displayScreen)
            assertEquals("显示与亮屏", displayScreen!!.title)
            assertTrue(displayScreen.summary?.toString().orEmpty().isNotBlank())

            // Setup & regional folded cleanly and hidden until expanded.
            listOf(
                "screen_huawei_features_config",
                "dateformat",
                "timeformat",
                "pref_screen_calendar",
                "pref_contacts",
            ).forEach { key ->
                val pref = setupCard.findPreference<Preference>(key)
                assertNotNull("Expected $key inside setup card", pref)
                assertFalse("Expected $key to start collapsed", pref!!.isVisible)
            }

            val setupToggle = setupCard.findPreference<Preference>("vb_dev_settings_initial_prefs_toggle")!!
            setupToggle.onPreferenceClickListener!!.onPreferenceClick(setupToggle)
            assertTrue(setupCard.findPreference<Preference>("screen_huawei_features_config")!!.isVisible)

            // Redundant device permissions entry is hidden in VitaBridge mode (managed in Settings -> Keep-alive & permissions).
            assertNull(screen.findPreference<Preference>("pref_device_permissions"))

            // Advanced & maintenance folded cleanly.
            listOf(
                "pref_screen_connection",
                "pref_screen_battery",
                "pref_screen_developer",
            ).forEach { key ->
                val pref = advancedCard.findPreference<Preference>(key)
                assertNotNull("Expected $key inside advanced card", pref)
                assertFalse("Expected $key to start collapsed", pref!!.isVisible)
            }

            // disable_find_phone_with_dnd has fallback summary and follows find phone anchor.
            val disableDnd = interactionsCard.findPreference<Preference>("disable_find_phone_with_dnd")
            assertNotNull(disableDnd)
            assertTrue(disableDnd!!.summary?.toString().orEmpty().isNotBlank())
            val interactionKeys = orderedKeys(interactionsCard)
            val findAnchorIdx = interactionKeys.indexOfFirst {
                it in setOf("screen_prefs_find_phone", "prefs_find_phone", "find_phone")
            }
            assertTrue("Expected find-phone entry in interactions card", findAnchorIdx >= 0)
            assertEquals(findAnchorIdx + 1, interactionKeys.indexOf("disable_find_phone_with_dnd"))
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun honorBand10HealthSubScreenSplitsIntoDomainCards() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val standardDevice = configureHonorBand10("CC:DD:EE:FF:00:11", includeCountryRestricted = false)

        withFragment(standardDevice, rootKey = "pref_screen_health") { fragment ->
            val screen = requireNotNull(fragment.preferenceScreen)
            val hrCard = screen.findPreference<PreferenceCategory>("vb_sub_pref_screen_health_hr")
            val spo2TempCard = screen.findPreference<PreferenceCategory>("vb_sub_pref_screen_health_spo2_temp")
            val sleepCard = screen.findPreference<PreferenceCategory>("vb_sub_pref_screen_health_sleep")
            val stressCard = screen.findPreference<PreferenceCategory>("vb_sub_pref_screen_health_stress")
            val activityCard = screen.findPreference<PreferenceCategory>("vb_sub_pref_screen_health_activity")
            val specialtyCard = screen.findPreference<PreferenceCategory>("vb_sub_pref_screen_health_specialty")

            assertNotNull(hrCard)
            assertNotNull(spo2TempCard)
            assertNotNull(sleepCard)
            assertNotNull(stressCard)
            assertNotNull(activityCard)
            assertNull("Empty specialty card should be skipped", specialtyCard)

            assertEquals("心率监测", hrCard!!.title)
            assertEquals("血氧与体温", spo2TempCard!!.title)
            assertEquals("睡眠监测", sleepCard!!.title)
            assertEquals("压力与情绪", stressCard!!.title)
            assertEquals("久坐与活动提醒", activityCard!!.title)

            val hrKeys = orderedKeys(hrCard)
            assertTrue(hrKeys.indexOf("heartrate_automatic_enable") < hrKeys.indexOf("pref_huawei_heart_rate_high_alert"))
            assertTrue(hrKeys.indexOf("heartrate_automatic_enable") < hrKeys.indexOf("pref_huawei_heart_rate_low_alert"))

            val spo2Keys = orderedKeys(spo2TempCard)
            assertTrue(spo2Keys.indexOf("spo_automatic_enable") < spo2Keys.indexOf("pref_huawei_spo_low_alert"))
            assertTrue("continuous_skin_temperature_measurement" in spo2Keys)
            assertNotNull(sleepCard.findPreference("screen_trusleep") ?: sleepCard.findPreference("trusleep"))
            assertNotNull(stressCard.findPreference("pref_huawei_stress_switch"))
            assertNotNull(stressCard.findPreference("pref_huawei_stress_perform_calibrate"))
            assertNotNull(activityCard.findPreference("screen_inactivity"))
            assertNotNull(
                activityCard.findPreference("screen_huawei_activity_reminders")
                    ?: activityCard.findPreference("pref_huawei_activity_reminder_stand"),
            )
        }

        val specialtyDevice = configureHonorBand10("CC:DD:EE:FF:00:12", includeCountryRestricted = true)
        withFragment(specialtyDevice, rootKey = "pref_screen_health") { fragment ->
            val specialtyCard = requireNotNull(fragment.preferenceScreen).findPreference<PreferenceCategory>("vb_sub_pref_screen_health_specialty")
            assertNotNull(specialtyCard)
            assertEquals("专项健康检测", specialtyCard!!.title)
            assertNotNull(specialtyCard.findPreference("screen_huawei_arrhythmia") ?: specialtyCard.findPreference("pref_huawei_arrhythmia_switch"))
            assertNotNull(specialtyCard.findPreference("screen_huawei_ecg") ?: specialtyCard.findPreference("pref_huawei_ecg_switch"))
            assertNotNull(
                specialtyCard.findPreference("screen_huawei_arterial_stiffness_detection")
                    ?: specialtyCard.findPreference("pref_huawei_arterial_stiffness_detection_switch"),
            )
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun honorBand10NotificationsDisplayAndWorkoutSubScreensSplitCleanly() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val device = configureHonorBand10("CC:DD:EE:FF:00:13", includeCountryRestricted = false)

        withFragment(device, rootKey = "pref_screen_notifications") { fragment ->
            val screen = requireNotNull(fragment.preferenceScreen)
            val pushDnd = screen.findPreference<PreferenceCategory>("vb_sub_pref_screen_notifications_push_dnd")
            val callsReplies = screen.findPreference<PreferenceCategory>("vb_sub_pref_screen_notifications_calls_replies")
            val details = screen.findPreference<PreferenceCategory>("vb_sub_pref_screen_notifications_details")
            assertNotNull(pushDnd)
            assertNotNull(callsReplies)
            assertNotNull(details)
            assertEquals("推送与勿扰", pushDnd!!.title)
            assertEquals("来电与快捷回复", callsReplies!!.title)
            assertEquals("通知细节与高级行为", details!!.title)
            assertNotNull(pushDnd.findPreference("notification_enable"))
            assertNotNull(pushDnd.findPreference("screen_do_not_disturb"))
            assertNotNull(callsReplies.findPreference("screen_canned_messages_reply"))
            assertNotNull(details.findPreference("autoremove_notifications"))
        }

        withFragment(device, rootKey = "pref_screen_display") { fragment ->
            val screen = requireNotNull(fragment.preferenceScreen)
            val wake = screen.findPreference<PreferenceCategory>("vb_sub_pref_screen_display_wake")
            val wearing = screen.findPreference<PreferenceCategory>("vb_sub_pref_screen_display_wearing")
            assertNotNull(wake)
            assertNotNull(wearing)
            assertEquals("亮屏与显示", wake!!.title)
            assertEquals("佩戴与常规习惯", wearing!!.title)
            assertNotNull(wake.findPreference("activate_display_on_lift_wrist_noshed"))
            assertNotNull(wake.findPreference("rotate_wrist_to_cycle_info"))
            assertNotNull(wearing.findPreference("wearlocation"))
            assertNotNull(wearing.findPreference("workmode"))
        }

        withFragment(device, rootKey = "pref_screen_workout") { fragment ->
            val screen = requireNotNull(fragment.preferenceScreen)
            val tracking = screen.findPreference<PreferenceCategory>("vb_sub_pref_screen_workout_tracking")
            val gpsAux = screen.findPreference<PreferenceCategory>("vb_sub_pref_screen_workout_gps_aux")
            assertNotNull(tracking)
            assertNotNull(gpsAux)
            assertEquals("运动监测与心率区间", tracking!!.title)
            assertEquals("定位与辅助选项", gpsAux!!.title)
            assertNotNull(tracking.findPreference("pref_perform_heart_rate_settings"))
            assertNotNull(gpsAux.findPreference("workout_send_gps_to_band"))
            assertNotNull(gpsAux.findPreference("pref_huawei_wheelchair_mode"))
        }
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
    @Config(qualifiers = "zh-rCN")
    fun miBand8ProDisplaySubScreenOpensWithoutNpeAndGroupsItems() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val address = "11:22:33:44:55:66"
        val device = GBDevice(address, "Xiaomi Smart Band 8 Pro 1234", "Xiaomi Smart Band 8 Pro", null, DeviceType.MIBAND8PRO)
        GBApplication.getDeviceSpecificSharedPrefs(address).edit()
            .putBoolean(XiaomiPreferences.FEAT_DISPLAY_ITEMS, true)
            .putBoolean(XiaomiPreferences.FEAT_WIDGETS, true)
            .putBoolean(XiaomiPreferences.FEAT_PASSWORD, true)
            .putBoolean(XiaomiPreferences.FEAT_SCREEN_ON_ON_NOTIFICATIONS, true)
            .putInt(XiaomiPreferences.PREF_CANNED_MESSAGES_MAX, 4)
            .putString("display_items_sortable_possible_values", "1,2")
            .putString("display_items_sortable_possible_value_labels", "Status,Heart rate")
            .putString("pref_transliteration_languages_possible_values", "ru,el")
            .putString("pref_transliteration_languages_possible_value_labels", "Russian,Greek")
            .commit()

        withFragment(device, rootKey = "pref_screen_display") { fragment ->
            val screen = requireNotNull(fragment.preferenceScreen)
            val menusCard = screen.findPreference<PreferenceCategory>("vb_sub_pref_screen_display_menus")
            val wearingCard = screen.findPreference<PreferenceCategory>("vb_sub_pref_screen_display_wearing")
            assertNotNull(menusCard)
            assertNotNull(wearingCard)
            assertEquals("表盘与菜单排序", menusCard!!.title)
            assertEquals("佩戴与常规习惯", wearingCard!!.title)
            assertNotNull(menusCard.findPreference<Preference>("display_items_sortable"))
            assertNotNull(menusCard.findPreference<Preference>("pref_widgets"))
            assertNotNull(wearingCard.findPreference<Preference>("pref_password_enabled"))
            assertNotNull(wearingCard.findPreference<Preference>("pref_password"))
            assertNull(screen.findPreference<Preference>("vb_sub_empty_notice"))
        }

        withFragment(device, rootKey = "pref_screen_notifications") { fragment ->
            val screen = requireNotNull(fragment.preferenceScreen)
            assertNotNull(screen.findPreference<PreferenceCategory>("vb_sub_pref_screen_notifications_push_dnd"))
            assertNotNull(screen.findPreference<PreferenceCategory>("vb_sub_pref_screen_notifications_calls_replies"))
            assertNotNull(screen.findPreference<PreferenceCategory>("vb_sub_pref_screen_notifications_details"))
            assertNotNull(screen.findPreference<Preference>("pref_transliteration_languages"))
            assertNotNull(screen.findPreference<Preference>("navigation_symbols"))
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun zeppOsDisplayAndNotificationsSubScreensSplitWithoutDragSortCallbacks() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val context = RuntimeEnvironment.getApplication()
        val address = "22:33:44:55:66:77"
        val device = GBDevice(address, "Amazfit Balance 1234", "Amazfit Balance", null, DeviceType.AMAZFITBALANCE)
        val settings = requireNotNull(device.deviceCoordinator.getDeviceSpecificSettings(device))

        val displayManager = PreferenceManager(context)
        val displayScreen = displayManager.createPreferenceScreen(context).also(displayManager::setPreferences)
        VitaBridgeDeviceSpecificSettingsGrouper.registeredScreenContent(settings, "pref_screen_display").forEach { resId ->
            displayManager.inflateFromResource(context, resId, displayScreen)
        }
        val dragSortPrefs = collectDragSortPrefs(displayScreen)
        assertTrue("Expected ZeppOS display DragSortListPreferences, got ${dragSortPrefs.size}", dragSortPrefs.size >= 3)
        var callbackCount = 0
        dragSortPrefs.forEach { pref ->
            pref.setOnPreferenceChangeListener { _, _ ->
                callbackCount++
                true
            }
        }
        VitaBridgeDeviceSpecificSettingsGrouper.groupSubScreen(
            displayScreen,
            "pref_screen_display",
            VitaBridgeDeviceSpecificSettingsGrouper.PromotedSettings(),
        )
        assertEquals(0, callbackCount)
        assertNotNull(displayScreen.findPreference<PreferenceCategory>("vb_sub_pref_screen_display_wake"))
        assertNotNull(displayScreen.findPreference<PreferenceCategory>("vb_sub_pref_screen_display_menus"))
        assertNotNull(displayScreen.findPreference<PreferenceCategory>("vb_sub_pref_screen_display_wearing"))

        val notifManager = PreferenceManager(context)
        val notifScreen = notifManager.createPreferenceScreen(context).also(notifManager::setPreferences)
        VitaBridgeDeviceSpecificSettingsGrouper.registeredScreenContent(settings, "pref_screen_calls_and_notifications").forEach { resId ->
            notifManager.inflateFromResource(context, resId, notifScreen)
        }
        val notifDragSort = collectDragSortPrefs(notifScreen)
        notifDragSort.forEach { pref ->
            pref.setOnPreferenceChangeListener { _, _ ->
                callbackCount++
                true
            }
        }
        VitaBridgeDeviceSpecificSettingsGrouper.groupSubScreen(
            notifScreen,
            "pref_screen_calls_and_notifications",
            VitaBridgeDeviceSpecificSettingsGrouper.PromotedSettings(),
        )
        assertEquals(0, callbackCount)
        assertNotNull(notifScreen.findPreference<PreferenceCategory>("vb_sub_pref_screen_calls_and_notifications_push_dnd"))
        assertNotNull(notifScreen.findPreference<PreferenceCategory>("vb_sub_pref_screen_calls_and_notifications_calls_replies"))
        assertNotNull(notifScreen.findPreference<PreferenceCategory>("vb_sub_pref_screen_calls_and_notifications_details"))
        assertNotNull(notifScreen.findPreference<Preference>("navigation_symbols"))
    }

    @Test
    fun scaleRootScreenHasNoTileManageCardAndKeepsRemainingSettingsVisible() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val scale = GBDevice("33:44:55:66:77:88", "Xiaomi Scale S400", "Xiaomi Scale S400", null, DeviceType.XIAOMI_SCALE_S400)
        withFragment(scale, rootKey = null) { fragment ->
            val screen = requireNotNull(fragment.preferenceScreen)
            assertNull(screen.findPreference<Preference>("vb_dev_settings_tiles_cat"))
            assertNull(screen.findPreference<Preference>("vb_dev_settings_tiles_manage"))
            assertNull(screen.findPreference<Preference>("vb_dev_settings_scale_power_link"))
            val visibleCount = (0 until screen.preferenceCount).count { screen.getPreference(it).isVisible }
            assertTrue("Scale settings should keep visible items", visibleCount > 0)
        }
    }

    @Test
    fun unseededMiBand8ProOmitsEmptyDisplayRootScreen() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val address = "11:22:33:44:55:99"
        val device = GBDevice(address, "Xiaomi Smart Band 8 Pro 9999", "Xiaomi Smart Band 8 Pro", null, DeviceType.MIBAND8PRO)
        GBApplication.getDeviceSpecificSharedPrefs(address).edit().clear().commit()

        withFragment(device, rootKey = null) { fragment ->
            val screen = requireNotNull(fragment.preferenceScreen)
            assertNull(
                "Unseeded Mi Band 8 Pro should not expose an empty Display root entry",
                screen.findPreference<Preference>(DeviceSpecificSettingsScreen.DISPLAY.key),
            )
        }
    }

    @Test
    fun flattenShallowScreensDropsEmptyPlaceholderButKeepsDynamicScreens() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val device = GBDevice("11:22:33:44:55:AA", "Xiaomi Smart Band 8 Pro AAAA", "Xiaomi Smart Band 8 Pro", null, DeviceType.MIBAND8PRO)
        withFragment(device, rootKey = null) { fragment ->
            val context = fragment.requireContext()
            val manager = PreferenceManager(context)
            val screen = manager.createPreferenceScreen(context)
            screen.addPreference(
                manager.createPreferenceScreen(context).apply {
                    key = DeviceSpecificSettingsScreen.DISPLAY.key
                    title = "Display"
                },
            )
            screen.addPreference(
                manager.createPreferenceScreen(context).apply {
                    key = DeviceSpecificSettingsScreen.BATTERY.key
                    title = "Battery"
                },
            )

            val settings = DeviceSpecificSettings().apply {
                addRootScreen(DeviceSpecificSettingsScreen.DISPLAY)
                addRootScreen(DeviceSpecificSettingsScreen.BATTERY)
            }

            VitaBridgeDeviceSpecificSettingsGrouper.flattenShallowScreens(screen, settings, null, fragment)

            assertNull(screen.findPreference<Preference>(DeviceSpecificSettingsScreen.DISPLAY.key))
            assertNotNull(screen.findPreference<Preference>(DeviceSpecificSettingsScreen.BATTERY.key))
        }
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun subScreenShowsEmptyNoticeAndHidesEmptyCategoryWhenAllPrefsHidden() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val context = RuntimeEnvironment.getApplication()
        val manager = PreferenceManager(context)
        val screen = manager.createPreferenceScreen(context)
        listOf("display_items_sortable", "pref_widgets", "pref_password_enabled").forEach { key ->
            screen.addPreference(
                Preference(context).apply {
                    this.key = key
                    title = key
                    isVisible = false
                },
            )
        }

        VitaBridgeDeviceSpecificSettingsGrouper.groupSubScreen(
            screen,
            DeviceSpecificSettingsScreen.DISPLAY.key,
            VitaBridgeDeviceSpecificSettingsGrouper.PromotedSettings(),
        )

        val menusCard = screen.findPreference<PreferenceCategory>("vb_sub_pref_screen_display_menus")
        val wearingCard = screen.findPreference<PreferenceCategory>("vb_sub_pref_screen_display_wearing")
        if (menusCard != null) assertFalse(menusCard.isVisible)
        if (wearingCard != null) assertFalse(wearingCard.isVisible)

        val notice = screen.findPreference<Preference>("vb_sub_empty_notice")
        assertNotNull(notice)
        assertTrue(notice!!.isVisible)
        assertFalse(notice.isSelectable)
    }

    @Test
    @Config(qualifiers = "zh-rCN")
    fun scaleDeveloperSubScreenGroupsFlatCategoriesWithoutEmptyHeaders() {
        assumeTrue(VitaBridgeUiMode.isEnabled())
        val scaleDevice = GBDevice("AA:BB:CC:DD:EE:99", "MI SCALE2", "Mi Scale 2", null, DeviceType.MICOMPOSITIONSCALE)

        withFragment(scaleDevice, rootKey = DeviceSpecificSettingsScreen.DEVELOPER.key) { fragment ->
            val screen = requireNotNull(fragment.preferenceScreen)
            val categories = (0 until screen.preferenceCount)
                .map(screen::getPreference)
                .filterIsInstance<PreferenceCategory>()

            assertTrue("Expected grouped categories in developer sub-screen", categories.isNotEmpty())
            val emptyCategories = categories.filter { it.preferenceCount == 0 }.map { it.title }
            assertTrue("Found empty dangling category headers: $emptyCategories", emptyCategories.isEmpty())

            assertNotNull(screen.findPreference<Preference>("prefs_device_support_can_reconnect"))
            assertNotNull(screen.findPreference<Preference>("prefs_device_ble_api_characteristic_read_write"))
            assertNotNull(screen.findPreference<Preference>("prefs_device_gatt_synchronous_writes"))
        }
    }

    private fun configureHonorBand10(address: String, includeCountryRestricted: Boolean): GBDevice {
        val device = GBDevice(address, "HONOR Band 10-TEST", "Honor Band 10", null, DeviceType.HONORBAND10)
        val state = HuaweiDeviceStateManager.get(device)
        // Service 0x01: dateformat, lift, dnd, wearlocation, rotate, expand capability
        state.addCommandsForService(0x01, byteArrayOf(0x04, 0x09, 0x0a, 0x1a, 0x1b, 0x37))
        // Service 0x02: notifications
        state.addCommandsForService(0x02, byteArrayOf(0x01, 0x04, 0x06))
        // Service 0x07: inactivity, trusleep, HR, realtime HR, high/low HR alert, SpO2, low SpO2 alert
        state.addCommandsForService(0x07, byteArrayOf(0x06, 0x07, 0x13, 0x16, 0x17, 0x1c, 0x1d, 0x22, 0x24, 0x25))
        // Service 0x0b: disconnect notification
        state.addCommandsForService(0x0b, byteArrayOf(0x03))
        // Service 0x18: send GPS to band
        state.addCommandsForService(0x18, byteArrayOf(0x02))
        // Service 0x20: auto stress
        state.addCommandsForService(0x20, byteArrayOf(0x01, 0x02, 0x09))
        // Service 0x26: auto work mode
        state.addCommandsForService(0x26, byteArrayOf(0x02))
        // Service 0x2d: sleep breath
        state.addCommandsForService(0x2d, byteArrayOf(0x01))
        // Service 0x34: P2P calendar
        state.addCommandsForService(0x34, byteArrayOf(0x01))
        // Enable expand capabilities (temperature, three circle, canned replies, country code, wheelchair, calendar, etc.)
        state.saveExpandCapabilities(ByteArray(36) { 0xFF.toByte() })
        state.saveMaxContactsCount(10)

        GBApplication.getDeviceSpecificSharedPrefs(address).edit()
            .putBoolean("pref_huawei_force_features_settings_switch", includeCountryRestricted)
            .commit()
        return device
    }

    private fun withFragment(device: GBDevice, rootKey: String?, block: (DeviceSpecificSettingsFragment) -> Unit) {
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
            if (rootKey != null) {
                args.putString(PreferenceFragmentCompat.ARG_PREFERENCE_ROOT, rootKey)
            }
            fragment.arguments = args

            activity.supportFragmentManager.beginTransaction()
                .add(android.R.id.content, fragment)
                .commitNow()

            block(fragment)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun orderedKeys(group: PreferenceGroup): List<String> =
        (0 until group.preferenceCount).map(group::getPreference).sorted().map { it.key.orEmpty() }

    private fun collectDragSortPrefs(group: PreferenceGroup): List<DragSortListPreference> = buildList {
        for (i in 0 until group.preferenceCount) {
            val pref = group.getPreference(i)
            if (pref is DragSortListPreference) {
                add(pref)
            } else if (pref is PreferenceGroup) {
                addAll(collectDragSortPrefs(pref))
            }
        }
    }
}
