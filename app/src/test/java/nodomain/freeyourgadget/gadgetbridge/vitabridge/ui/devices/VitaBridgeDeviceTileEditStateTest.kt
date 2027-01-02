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
import android.content.SharedPreferences
import org.robolectric.RuntimeEnvironment
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VitaBridgeDeviceTileEditStateTest : TestBase() {

    private fun newStore(): Pair<VitaBridgeDeviceTileStore, SharedPreferences> {
        val ctx: Context = RuntimeEnvironment.getApplication()
        val prefs = ctx.getSharedPreferences("tile_edit_state_test", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        return VitaBridgeDeviceTileStore(prefsProvider = { prefs }) to prefs
    }

    @Test
    fun storeRoundTripsSelectionAndDistinguishesUnsetFromEmpty() {
        val (store, _) = newStore()
        assertNull(store.loadSelection("AA:BB:CC:DD:EE:FF"))

        store.saveSelection("AA:BB:CC:DD:EE:FF", emptyList())
        assertEquals(emptyList<String>(), store.loadSelection("AA:BB:CC:DD:EE:FF"))

        store.saveSelection(
            "AA:BB:CC:DD:EE:FF",
            listOf(DeviceTileId.ALARMS, DeviceTileId.BATTERY, DeviceTileId.ALARMS, DeviceTileId.FIND_DEVICE),
        )
        assertEquals(
            listOf("alarms", "battery", "find_device"),
            store.loadSelection("AA:BB:CC:DD:EE:FF"),
        )

        store.clearSelection("AA:BB:CC:DD:EE:FF")
        assertNull(store.loadSelection("AA:BB:CC:DD:EE:FF"))
    }

    @Test
    fun draftMutationsPersistOnlyOnFinishAndDiscardLeavesStorageUntouched() {
        val (store, _) = newStore()
        val state = VitaBridgeDeviceTileEditState(store)
        val addr = "11:22:33:44:55:66"

        state.start(addr, listOf(DeviceTileId.ALARMS, DeviceTileId.WATCHFACES, DeviceTileId.FIND_DEVICE))
        assertTrue(state.add(addr, DeviceTileId.BATTERY))
        assertTrue(state.add(addr, DeviceTileId.SYNC_NOW))
        assertTrue(state.add(addr, DeviceTileId.HEART_RATE))
        assertFalse(state.add(addr, DeviceTileId.REMINDERS)) // capped at 6
        assertTrue(state.move(addr, 5, 0))
        assertNull(store.loadSelection(addr)) // not persisted until finish

        state.discard(addr)
        assertFalse(state.isEditing(addr))
        assertNull(store.loadSelection(addr))

        state.start(addr, listOf(DeviceTileId.ALARMS, DeviceTileId.BATTERY))
        assertTrue(state.remove(addr, DeviceTileId.ALARMS))
        assertTrue(state.finish(addr))
        assertEquals(listOf("battery"), store.loadSelection(addr))
    }

    @Test
    fun resetClearsStoredOverrideImmediately() {
        val (store, _) = newStore()
        val state = VitaBridgeDeviceTileEditState(store)
        val addr = "AA:11:BB:22:CC:33"
        store.saveSelection(addr, listOf(DeviceTileId.DIAGNOSTICS))

        state.start(addr, listOf(DeviceTileId.DIAGNOSTICS))
        assertTrue(state.reset(addr, listOf(DeviceTileId.ALARMS, DeviceTileId.BATTERY)))
        assertNull(store.loadSelection(addr))
        assertEquals(
            listOf(DeviceTileId.ALARMS, DeviceTileId.BATTERY),
            state.displayIds(addr, emptyList()),
        )
    }

    @Test
    fun storeSilentlyIgnoresLegacyChartsKey() {
        val (store, prefs) = newStore()
        val addr = "AA:BB:CC:11:22:33"

        prefs.edit()
            .putString(VitaBridgeDeviceTileStore.KEY_TILE_SELECTION, """["alarms","charts","find_device"]""")
            .commit()
        assertEquals(listOf("alarms", "find_device"), store.loadSelection(addr))

        prefs.edit()
            .putString(VitaBridgeDeviceTileStore.KEY_TILE_SELECTION, """["charts"]""")
            .commit()
        assertNull(store.loadSelection(addr))
    }
}
