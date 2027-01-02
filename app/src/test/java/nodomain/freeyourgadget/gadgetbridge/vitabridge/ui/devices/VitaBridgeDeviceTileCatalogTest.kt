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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices

import android.content.Context
import org.robolectric.RuntimeEnvironment
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSpecificSettingsScreen
import nodomain.freeyourgadget.gadgetbridge.devices.test.TestDeviceConst
import nodomain.freeyourgadget.gadgetbridge.devices.test.TestFeature
import nodomain.freeyourgadget.gadgetbridge.entities.Alarm
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.service.devices.xiaomi.XiaomiPreferences
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.countConfiguredAlarms
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VitaBridgeDeviceTileCatalogTest : TestBase() {

    private fun testDevice(initialized: Boolean = true): GBDevice =
        GBDevice("20:00:00:00:00:01", "Test Band", null, null, DeviceType.TEST).apply {
            if (initialized) setState(GBDevice.State.INITIALIZED)
        }

    private fun probeWith(
        supported: Set<DeviceTileId> = emptySet(),
        unknown: Set<DeviceTileId> = emptySet(),
        throwOn: Set<DeviceTileId> = emptySet(),
    ): (GBDevice, DeviceTileId) -> DeviceTileProbeResult = { _, id ->
        if (id in throwOn) throw IllegalStateException("probe boom")
        when {
            id in supported -> DeviceTileProbeResult.SUPPORTED
            id in unknown -> DeviceTileProbeResult.UNKNOWN
            id == DeviceTileId.DEVICE_DETAILS || id == DeviceTileId.DIAGNOSTICS ->
                DeviceTileProbeResult.SUPPORTED
            else -> DeviceTileProbeResult.UNSUPPORTED
        }
    }

    @Test
    fun definitionsHaveUniqueStableKeysAndValidResources() {
        val defs = VitaBridgeDeviceTileCatalog.allDefinitions()
        assertEquals(DeviceTileId.entries.size, defs.size)
        assertEquals(defs.size, defs.map { it.id }.toSet().size)
        assertEquals(defs.size, defs.map { it.id.key }.toSet().size)
        defs.forEach { def ->
            assertTrue(def.titleRes != 0)
            assertTrue(def.defaultSubtitleRes != 0)
            assertTrue(def.iconRes != 0)
        }
        assertEquals(DeviceTileId.BATTERY, DeviceTileId.fromKey("  BATTERY "))
        assertNull(DeviceTileId.fromKey("nonexistent"))
    }

    @Test
    fun throwingProbeIsolatesToTemporarilyUnavailable() {
        val snapshot = VitaBridgeDeviceTileCatalog.snapshot(
            testDevice(),
            probeWith(
                supported = setOf(DeviceTileId.ALARMS),
                throwOn = setOf(DeviceTileId.FIND_DEVICE),
            ),
        )
        assertEquals(DeviceTileAvailability.AVAILABLE, snapshot.status(DeviceTileId.ALARMS)?.availability)
        assertEquals(DeviceTileAvailability.TEMPORARILY_UNAVAILABLE, snapshot.status(DeviceTileId.FIND_DEVICE)?.availability)
        assertFalse(snapshot.isExecutableNow(DeviceTileId.FIND_DEVICE))
    }

    @Test
    fun categoryAwareDefaultsMatchWearableAudioAndScale() {
        val allSupported = DeviceTileId.entries.toSet()
        val snapshot = VitaBridgeDeviceTileCatalog.snapshot(testDevice(), probeWith(supported = allSupported))

        assertEquals(
            listOf(DeviceTileId.ALARMS, DeviceTileId.WATCHFACES, DeviceTileId.FIND_DEVICE, DeviceTileId.DEVICE_SETTINGS),
            snapshot.defaultSelection(DeviceSurfaceCategory.WEARABLE),
        )
        assertEquals(
            listOf(DeviceTileId.FIND_DEVICE, DeviceTileId.DEVICE_SETTINGS),
            snapshot.defaultSelection(DeviceSurfaceCategory.AUDIO, hasInlineSections = true),
        )
        assertEquals(
            listOf(DeviceTileId.SCALE_POWER, DeviceTileId.DEVICE_SETTINGS),
            snapshot.defaultSelection(DeviceSurfaceCategory.SCALE),
        )
    }

    @Test
    fun unpinnedDrawerTilesDeduplicatesPinnedAndExcludesInfoDiagnostics() {
        val supported = setOf(
            DeviceTileId.ALARMS,
            DeviceTileId.WATCHFACES,
            DeviceTileId.FIND_DEVICE,
            DeviceTileId.DEVICE_SETTINGS,
            DeviceTileId.SYNC_NOW,
            DeviceTileId.BATTERY,
            DeviceTileId.DEVICE_DETAILS,
            DeviceTileId.DIAGNOSTICS,
        )
        val snapshot = VitaBridgeDeviceTileCatalog.snapshot(testDevice(), probeWith(supported = supported))
        val pinned = snapshot.defaultSelection(DeviceSurfaceCategory.WEARABLE).toSet()
        val drawerIds = VitaBridgeDeviceTileCatalog.unpinnedDrawerTiles(snapshot, pinned, isScale = false)
            .map { it.definition.id }

        assertEquals(listOf(DeviceTileId.SYNC_NOW, DeviceTileId.BATTERY), drawerIds)
        assertEquals(DeviceTileCategory.QUICK_ACTIONS, VitaBridgeDeviceTileCatalog.categoryFor(DeviceTileId.ALARMS))
        assertEquals(DeviceTileCategory.SETTINGS_TOOLS, VitaBridgeDeviceTileCatalog.categoryFor(DeviceTileId.SCALE_POWER))
        assertEquals(DeviceTileCategory.INFO_DIAGNOSTICS, VitaBridgeDeviceTileCatalog.categoryFor(DeviceTileId.DIAGNOSTICS))
    }

    @Test
    fun savedSelectionDistinguishesNullEmptyAndUnknownKeys() {
        val snapshot = VitaBridgeDeviceTileCatalog.snapshot(
            testDevice(),
            probeWith(supported = setOf(DeviceTileId.ALARMS, DeviceTileId.WATCHFACES)),
        )
        assertTrue(snapshot.resolveSelection(emptyList()).isEmpty())
        assertEquals(
            listOf(DeviceTileId.WATCHFACES, DeviceTileId.ALARMS),
            snapshot.resolveSelection(listOf("watchfaces", "alarms", "watchfaces")).map { it.definition.id },
        )
        val fallback = snapshot.resolveSelection(listOf("bad_key", " "))
        assertTrue(fallback.isNotEmpty())
    }

    @Test
    fun dynamicAlarmAndBatteryDataProjectsIntoUiModel() {
        val ctx: Context = RuntimeEnvironment.getApplication()
        val device = testDevice()
        val snapshot = VitaBridgeDeviceTileCatalog.snapshot(
            device,
            probeWith(supported = setOf(DeviceTileId.ALARMS, DeviceTileId.BATTERY)),
        )

        val alarmStatus = snapshot.status(DeviceTileId.ALARMS)!!
        val alarmModel = VitaBridgeDeviceTileCatalog.toUiModel(
            ctx,
            device,
            alarmStatus,
            DeviceTileDynamicData(totalAlarms = 7, enabledAlarms = 3),
        )
        assertEquals(ctx.getString(R.string.vb_devices_tiles_alarms_count_active, 7, 3), alarmModel.subtitle)

        val batStatus = snapshot.status(DeviceTileId.BATTERY)!!
        val batSummary = DeviceBatterySummary(primaryPercent = 82, isCharging = false, segments = emptyList(), declaredCount = 1)
        val batModel = VitaBridgeDeviceTileCatalog.toUiModel(
            ctx,
            device,
            batStatus,
            DeviceTileDynamicData(batterySummary = batSummary),
        )
        assertEquals("82%", batModel.trailingValue)
        assertEquals(0.82f, batModel.progressFraction!!, 0.001f)
    }

    @Test
    fun alarmTileFiltersUnusedSlotsAndFormatsAllSubtitleStates() {
        val ctx: Context = RuntimeEnvironment.getApplication()
        val device = testDevice()
        val snapshot = VitaBridgeDeviceTileCatalog.snapshot(
            device,
            probeWith(supported = setOf(DeviceTileId.ALARMS)),
        )
        val alarmStatus = snapshot.status(DeviceTileId.ALARMS)!!

        fun alarm(position: Int, enabled: Boolean, unused: Boolean): Alarm =
            Alarm().apply {
                this.position = position
                this.enabled = enabled
                this.unused = unused
            }

        fun subtitleFor(total: Int?, enabled: Int?): String? =
            VitaBridgeDeviceTileCatalog.toUiModel(
                ctx,
                device,
                alarmStatus,
                DeviceTileDynamicData(totalAlarms = total, enabledAlarms = enabled),
            ).subtitle

        // configured=0 (5 unused slots)
        val emptyList = (0 until 5).map { alarm(it, enabled = false, unused = true) }
        val emptyCounts = countConfiguredAlarms(emptyList)
        assertEquals(0 to 0, emptyCounts)
        assertEquals(
            ctx.getString(R.string.vb_devices_tiles_alarms_empty),
            subtitleFor(emptyCounts.first, emptyCounts.second),
        )

        // configured=2, enabled=0 (plus 3 unused slots)
        val allOffList = listOf(
            alarm(0, enabled = false, unused = false),
            alarm(1, enabled = false, unused = false),
            alarm(2, enabled = false, unused = true),
            alarm(3, enabled = false, unused = true),
            alarm(4, enabled = false, unused = true),
        )
        val allOffCounts = countConfiguredAlarms(allOffList)
        assertEquals(2 to 0, allOffCounts)
        assertEquals(
            ctx.getString(R.string.vb_devices_tiles_alarms_count_all_off, 2),
            subtitleFor(allOffCounts.first, allOffCounts.second),
        )

        // configured=3, enabled=1 (plus 2 unused slots, including a stale enabled=true unused slot)
        val activeList = listOf(
            alarm(0, enabled = true, unused = false),
            alarm(1, enabled = false, unused = false),
            alarm(2, enabled = false, unused = false),
            alarm(3, enabled = true, unused = true),
            alarm(4, enabled = false, unused = true),
        )
        val activeCounts = countConfiguredAlarms(activeList)
        assertEquals(3 to 1, activeCounts)
        assertEquals(
            ctx.getString(R.string.vb_devices_tiles_alarms_count_active, 3, 1),
            subtitleFor(activeCounts.first, activeCounts.second),
        )

        // null -> default subtitle
        assertEquals(
            ctx.getString(R.string.vb_devices_tiles_alarms_sub),
            subtitleFor(null, null),
        )
    }

    @Test
    fun legacyChartsKeyIsIgnoredWithoutBreakingSavedSelection() {
        assertNull(DeviceTileId.fromKey("charts"))
        val snapshot = VitaBridgeDeviceTileCatalog.snapshot(
            testDevice(),
            probeWith(supported = setOf(DeviceTileId.ALARMS, DeviceTileId.FIND_DEVICE)),
        )
        assertEquals(
            listOf(DeviceTileId.ALARMS, DeviceTileId.FIND_DEVICE),
            snapshot.resolveSelection(listOf("alarms", "charts", "find_device")).map { it.definition.id },
        )
        val fallback = snapshot.resolveSelection(listOf("charts"))
        assertTrue(fallback.isNotEmpty())
        assertTrue(fallback.none { it.definition.id.key == "charts" })
    }

    @Test
    fun appsTileRequiresInstalledAppManagementAndNeverAutoPopulatesDefaults() {
        val device = testDevice()
        val prefs = GBApplication.getDeviceSpecificSharedPrefs(device.address)
        try {
            prefs.edit()
                .putStringSet(TestDeviceConst.PREF_TEST_FEATURES, setOf(TestFeature.APPS_MANAGEMENT.name))
                .commit()
            assertEquals(
                DeviceTileProbeResult.UNSUPPORTED,
                VitaBridgeDeviceTileCatalog.definitionFor(DeviceTileId.APPS).probe(device),
            )
            assertEquals(
                DeviceTileAvailability.UNSUPPORTED,
                VitaBridgeDeviceTileCatalog.snapshot(device).status(DeviceTileId.APPS)?.availability,
            )

            prefs.edit()
                .putStringSet(
                    TestDeviceConst.PREF_TEST_FEATURES,
                    setOf(TestFeature.APPS_MANAGEMENT.name, TestFeature.INSTALLED_APP_MANAGEMENT.name),
                )
                .commit()
            assertEquals(
                DeviceTileProbeResult.SUPPORTED,
                VitaBridgeDeviceTileCatalog.definitionFor(DeviceTileId.APPS).probe(device),
            )
            assertEquals(
                DeviceTileAvailability.AVAILABLE,
                VitaBridgeDeviceTileCatalog.snapshot(device).status(DeviceTileId.APPS)?.availability,
            )
        } finally {
            prefs.edit().clear().commit()
        }

        val onlyAppsSnapshot = VitaBridgeDeviceTileCatalog.snapshot(
            testDevice(),
            probeWith(supported = setOf(DeviceTileId.APPS)),
        )
        val defaults = onlyAppsSnapshot.defaultSelection(DeviceSurfaceCategory.WEARABLE)
        assertFalse(DeviceTileId.APPS in defaults)
        assertEquals(listOf(DeviceTileId.DEVICE_DETAILS), defaults)
    }

    @Test
    fun newHardwareSettingShortcutsHaveExpectedCategories() {
        assertEquals(6, VitaBridgeDeviceTileCatalog.MAX_TILES)
        assertEquals(4, VitaBridgeDeviceTileCatalog.DEFAULT_WEARABLE_TILES)
        assertEquals(DeviceTileCategory.QUICK_ACTIONS, VitaBridgeDeviceTileCatalog.categoryFor(DeviceTileId.DEVICE_WIDGETS))
        assertEquals(DeviceTileCategory.QUICK_ACTIONS, VitaBridgeDeviceTileCatalog.categoryFor(DeviceTileId.CALENDAR_SYNC))
        assertEquals(DeviceTileCategory.QUICK_ACTIONS, VitaBridgeDeviceTileCatalog.categoryFor(DeviceTileId.WORLD_CLOCKS))
        assertEquals(DeviceTileCategory.QUICK_ACTIONS, VitaBridgeDeviceTileCatalog.categoryFor(DeviceTileId.CONTACTS))
        assertEquals(DeviceTileCategory.SETTINGS_TOOLS, VitaBridgeDeviceTileCatalog.categoryFor(DeviceTileId.DISPLAY_SETTINGS))
        assertEquals(DeviceTileCategory.SETTINGS_TOOLS, VitaBridgeDeviceTileCatalog.categoryFor(DeviceTileId.HEALTH_SETTINGS))
        assertEquals(DeviceTileCategory.SETTINGS_TOOLS, VitaBridgeDeviceTileCatalog.categoryFor(DeviceTileId.WORKOUT_SETTINGS))
        assertEquals(DeviceTileCategory.SETTINGS_TOOLS, VitaBridgeDeviceTileCatalog.categoryFor(DeviceTileId.AUDIO_SETTINGS))
        assertEquals(DeviceTileCategory.SETTINGS_TOOLS, VitaBridgeDeviceTileCatalog.categoryFor(DeviceTileId.WORKOUT_TEMPLATES))
    }

    @Test
    fun allNewTilesHaveExpectedCategories() {
        assertEquals(DeviceTileCategory.QUICK_ACTIONS, VitaBridgeDeviceTileCatalog.categoryFor(DeviceTileId.DISPLAY_ITEMS))
        assertEquals(DeviceTileCategory.QUICK_ACTIONS, VitaBridgeDeviceTileCatalog.categoryFor(DeviceTileId.DEVICE_NOTIFICATIONS))
        assertEquals(DeviceTileCategory.QUICK_ACTIONS, VitaBridgeDeviceTileCatalog.categoryFor(DeviceTileId.WEATHER_SETTINGS))
        assertEquals(DeviceTileCategory.QUICK_ACTIONS, VitaBridgeDeviceTileCatalog.categoryFor(DeviceTileId.TOUCH_CONTROLS))
        assertEquals(DeviceTileCategory.QUICK_ACTIONS, VitaBridgeDeviceTileCatalog.categoryFor(DeviceTileId.MULTIPOINT))
        assertEquals(DeviceTileCategory.QUICK_ACTIONS, VitaBridgeDeviceTileCatalog.categoryFor(DeviceTileId.MUSIC_MANAGER))
        assertEquals(DeviceTileCategory.QUICK_ACTIONS, VitaBridgeDeviceTileCatalog.categoryFor(DeviceTileId.LOYALTY_CARDS))
        assertEquals(DeviceTileCategory.QUICK_ACTIONS, VitaBridgeDeviceTileCatalog.categoryFor(DeviceTileId.AUDIO_RECORDINGS))
        assertEquals(DeviceTileCategory.SETTINGS_TOOLS, VitaBridgeDeviceTileCatalog.categoryFor(DeviceTileId.HR_ZONES))
        assertEquals(DeviceTileCategory.SETTINGS_TOOLS, VitaBridgeDeviceTileCatalog.categoryFor(DeviceTileId.PER_APP_NOTIFICATIONS))
        assertEquals(DeviceTileCategory.SETTINGS_TOOLS, VitaBridgeDeviceTileCatalog.categoryFor(DeviceTileId.DATE_TIME))
        assertEquals(DeviceTileCategory.SETTINGS_TOOLS, VitaBridgeDeviceTileCatalog.categoryFor(DeviceTileId.FILE_BROWSER))
    }

    @Test
    fun xiaomiBand8ProProbesWidgetsDisplayItemsAndHealthAccurately() {
        val addr = "20:00:00:00:00:88"
        val device = GBDevice(addr, "Xiaomi Smart Band 8 Pro", null, null, DeviceType.MIBAND8PRO).apply {
            state = GBDevice.State.INITIALIZED
        }
        val prefs = GBApplication.getDeviceSpecificSharedPrefs(addr)
        try {
            prefs.edit().clear().putBoolean(XiaomiPreferences.FEAT_WIDGETS, false).commit()
            assertEquals(
                DeviceTileAvailability.UNSUPPORTED,
                VitaBridgeDeviceTileCatalog.snapshot(device).status(DeviceTileId.DEVICE_WIDGETS)?.availability,
            )

            prefs.edit()
                .putBoolean(XiaomiPreferences.FEAT_WIDGETS, true)
                .putBoolean(XiaomiPreferences.FEAT_DISPLAY_ITEMS, true)
                .commit()
            val snapshot = VitaBridgeDeviceTileCatalog.snapshot(device)
            assertEquals(DeviceTileAvailability.AVAILABLE, snapshot.status(DeviceTileId.DEVICE_WIDGETS)?.availability)
            assertEquals(DeviceTileAvailability.AVAILABLE, snapshot.status(DeviceTileId.DISPLAY_ITEMS)?.availability)
            assertEquals(DeviceTileAvailability.AVAILABLE, snapshot.status(DeviceTileId.HEALTH_SETTINGS)?.availability)
            assertEquals(DeviceTileAvailability.AVAILABLE, snapshot.status(DeviceTileId.DEVICE_NOTIFICATIONS)?.availability)
            assertEquals(DeviceTileAvailability.AVAILABLE, snapshot.status(DeviceTileId.CALENDAR_SYNC)?.availability)
            assertEquals(DeviceTileAvailability.AVAILABLE, snapshot.status(DeviceTileId.WEATHER_SETTINGS)?.availability)
            assertEquals(DeviceTileAvailability.AVAILABLE, snapshot.status(DeviceTileId.DATE_TIME)?.availability)
            assertEquals(DeviceTileAvailability.UNSUPPORTED, snapshot.status(DeviceTileId.TOUCH_CONTROLS)?.availability)
            assertEquals(DeviceTileAvailability.UNSUPPORTED, snapshot.status(DeviceTileId.MULTIPOINT)?.availability)
        } finally {
            prefs.edit().clear().commit()
        }
    }

    @Test
    fun soundcoreSportX20ProbesEarbudShortcutsAccurately() {
        val device = GBDevice("20:00:00:00:00:89", "soundcore Sport X20", null, null, DeviceType.SOUNDCORE_SPORT_X20).apply {
            state = GBDevice.State.INITIALIZED
        }
        val snapshot = VitaBridgeDeviceTileCatalog.snapshot(device)
        assertEquals(DeviceTileAvailability.AVAILABLE, snapshot.status(DeviceTileId.TOUCH_CONTROLS)?.availability)
        assertEquals(DeviceTileAvailability.AVAILABLE, snapshot.status(DeviceTileId.MULTIPOINT)?.availability)
        assertEquals(DeviceTileAvailability.AVAILABLE, snapshot.status(DeviceTileId.AUDIO_SETTINGS)?.availability)
        assertEquals(DeviceTileAvailability.AVAILABLE, snapshot.status(DeviceTileId.DEVICE_NOTIFICATIONS)?.availability)
        assertEquals(DeviceTileAvailability.AVAILABLE, snapshot.status(DeviceTileId.FIND_DEVICE)?.availability)
        assertEquals(DeviceTileAvailability.UNSUPPORTED, snapshot.status(DeviceTileId.DISPLAY_ITEMS)?.availability)
        assertEquals(DeviceTileAvailability.UNSUPPORTED, snapshot.status(DeviceTileId.DEVICE_WIDGETS)?.availability)
        assertEquals(DeviceTileAvailability.UNSUPPORTED, snapshot.status(DeviceTileId.HR_ZONES)?.availability)
    }

    @Test
    fun garminFenix7ProbesXmlScreenCalendarAndNotifications() {
        val device = GBDevice("20:00:00:00:00:90", "fenix 7", null, null, DeviceType.GARMIN_FENIX_7).apply {
            state = GBDevice.State.INITIALIZED
        }
        assertTrue(hasDeviceSettingsScreen(device, DeviceSpecificSettingsScreen.CALENDAR))
        val snapshot = VitaBridgeDeviceTileCatalog.snapshot(device)
        assertEquals(DeviceTileAvailability.AVAILABLE, snapshot.status(DeviceTileId.CALENDAR_SYNC)?.availability)
        assertEquals(DeviceTileAvailability.AVAILABLE, snapshot.status(DeviceTileId.DEVICE_NOTIFICATIONS)?.availability)
        assertEquals(DeviceTileAvailability.AVAILABLE, snapshot.status(DeviceTileId.DATE_TIME)?.availability)
    }
}
