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

import android.content.SharedPreferences
import androidx.core.content.edit
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import nodomain.freeyourgadget.gadgetbridge.GBApplication

/**
 * Persists ordered Devices-page tile selections in device-scoped SharedPreferences so
 * deleting a device automatically cleans up its shortcut configuration.
 */
class VitaBridgeDeviceTileStore @JvmOverloads constructor(
    private val prefsProvider: (String) -> SharedPreferences = { address ->
        GBApplication.getDeviceSpecificSharedPrefs(address)
    },
    private val gson: Gson = Gson(),
) {
    private val listType = object : TypeToken<List<String>>() {}.type

    /**
     * Returns normalized keys in saved order, or null when unset/corrupted so callers fall back
     * to defaults. An explicitly saved empty array returns `emptyList()` (0 tiles).
     */
    fun loadSelection(address: String): List<String>? {
        if (address.isBlank()) return null
        val prefs = prefsProvider(address) ?: return null
        if (!prefs.contains(KEY_TILE_SELECTION)) return null
        val raw = try {
            prefs.getString(KEY_TILE_SELECTION, null)
        } catch (_: ClassCastException) {
            return null
        } ?: return null
        val decoded = try {
            gson.fromJson<List<String>>(raw, listType)
        } catch (_: Exception) {
            return null
        } ?: return null
        val normalized = normalizedKeys(decoded)
        if (normalized.isEmpty() && decoded.isNotEmpty()) return null
        return normalized
    }

    fun saveSelection(address: String, ids: List<DeviceTileId>) {
        if (address.isBlank()) return
        val normalized = ids.distinct().take(VitaBridgeDeviceTileCatalog.MAX_TILES).map { it.key }
        prefsProvider(address).edit { putString(KEY_TILE_SELECTION, gson.toJson(normalized)) }
    }

    fun clearSelection(address: String) {
        if (address.isBlank()) return
        prefsProvider(address).edit { remove(KEY_TILE_SELECTION) }
    }

    private fun normalizedKeys(raw: List<String?>): List<String> {
        val out = ArrayList<String>(VitaBridgeDeviceTileCatalog.MAX_TILES)
        for (entry in raw) {
            val id = DeviceTileId.fromKey(entry) ?: continue
            if (!out.contains(id.key)) {
                out.add(id.key)
                if (out.size >= VitaBridgeDeviceTileCatalog.MAX_TILES) break
            }
        }
        return out
    }

    companion object {
        internal const val KEY_TILE_SELECTION = "vitabridge_device_tiles_v1"
    }
}
