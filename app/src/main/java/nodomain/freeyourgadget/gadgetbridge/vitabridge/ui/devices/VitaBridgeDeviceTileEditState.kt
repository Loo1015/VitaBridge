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

/**
 * Pure per-device tile editor draft state machine.
 *
 * Drafts survive unrelated device broadcasts and view recreation, remain isolated per device
 * address, and only persist on [finish]. [reset] clears the stored override immediately.
 */
class VitaBridgeDeviceTileEditState @JvmOverloads constructor(
    private val store: VitaBridgeDeviceTileStore = VitaBridgeDeviceTileStore(),
) {
    data class Draft(
        val address: String,
        val ids: List<DeviceTileId>,
        val usesDefaults: Boolean,
        val dirty: Boolean,
    )

    private val drafts = LinkedHashMap<String, Draft>()

    fun start(address: String, currentIds: List<DeviceTileId>): Draft? {
        if (address.isBlank()) return null
        drafts[address]?.let { return it }
        return Draft(
            address = address,
            ids = normalize(currentIds),
            usesDefaults = false,
            dirty = false,
        ).also { drafts[address] = it }
    }

    fun draft(address: String): Draft? = drafts[address]

    fun allDrafts(): List<Draft> = drafts.values.toList()

    fun restoreDrafts(saved: List<Draft>) {
        drafts.clear()
        for (draft in saved) {
            if (draft.address.isBlank()) continue
            drafts[draft.address] = draft.copy(ids = normalize(draft.ids))
        }
    }

    fun isEditing(address: String): Boolean = drafts.containsKey(address)

    fun displayIds(address: String, fallback: List<DeviceTileId>): List<DeviceTileId> =
        drafts[address]?.ids ?: fallback

    fun add(address: String, id: DeviceTileId): Boolean {
        val draft = drafts[address] ?: return false
        if (draft.ids.contains(id) || draft.ids.size >= VitaBridgeDeviceTileCatalog.MAX_TILES) return false
        drafts[address] = draft.copy(ids = draft.ids + id, usesDefaults = false, dirty = true)
        return true
    }

    fun remove(address: String, id: DeviceTileId): Boolean {
        val draft = drafts[address] ?: return false
        if (!draft.ids.contains(id)) return false
        drafts[address] = draft.copy(ids = draft.ids - id, usesDefaults = false, dirty = true)
        return true
    }

    fun move(address: String, fromIndex: Int, toIndex: Int): Boolean {
        val draft = drafts[address] ?: return false
        if (fromIndex !in draft.ids.indices) return false
        val target = toIndex.coerceIn(0, draft.ids.lastIndex)
        if (fromIndex == target) return false
        val mutable = draft.ids.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(target, moved)
        drafts[address] = draft.copy(ids = mutable, usesDefaults = false, dirty = true)
        return true
    }

    fun reset(address: String, defaultIds: List<DeviceTileId>): Boolean {
        val draft = drafts[address] ?: return false
        store.clearSelection(address)
        drafts[address] = draft.copy(
            ids = normalize(defaultIds),
            usesDefaults = true,
            dirty = false,
        )
        return true
    }

    fun finish(address: String): Boolean {
        val draft = drafts.remove(address) ?: return false
        if (draft.usesDefaults) {
            store.clearSelection(address)
        } else if (draft.dirty) {
            store.saveSelection(address, draft.ids)
        }
        return true
    }

    fun discard(address: String): Boolean = drafts.remove(address) != null

    fun discardAll() {
        drafts.clear()
    }

    private fun normalize(ids: List<DeviceTileId>): List<DeviceTileId> =
        ids.distinct().take(VitaBridgeDeviceTileCatalog.MAX_TILES)
}
