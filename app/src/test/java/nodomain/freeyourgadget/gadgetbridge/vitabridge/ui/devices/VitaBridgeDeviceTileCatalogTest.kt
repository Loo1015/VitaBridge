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
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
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
}
