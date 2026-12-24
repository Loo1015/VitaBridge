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

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

/**
 * Persists recent settings search queries (case-insensitive dedup, newest first, max 8 items).
 */
internal class VitaBridgeSettingsSearchHistory(
    private val prefs: SharedPreferences,
    private val gson: Gson = Gson(),
) {
    constructor(context: Context) : this(PreferenceManager.getDefaultSharedPreferences(context.applicationContext))

    private val listType = object : TypeToken<List<String>>() {}.type

    fun load(): List<String> {
        val raw = try {
            prefs.getString(KEY_HISTORY, null)
        } catch (_: ClassCastException) {
            return emptyList()
        } ?: return emptyList()
        val decoded = try {
            gson.fromJson<List<String>>(raw, listType)
        } catch (_: Exception) {
            return emptyList()
        } ?: return emptyList()
        return normalizeList(decoded)
    }

    fun record(rawQuery: String): List<String> {
        val trimmed = rawQuery.trim()
        if (trimmed.isEmpty() || trimmed.length > MAX_QUERY_LENGTH) return load()
        val updated = buildList {
            add(trimmed)
            load().forEach { existing ->
                if (!existing.equals(trimmed, ignoreCase = true) && size < MAX_ITEMS) {
                    add(existing)
                }
            }
        }
        prefs.edit { putString(KEY_HISTORY, gson.toJson(updated)) }
        return updated
    }

    fun clear() {
        prefs.edit { remove(KEY_HISTORY) }
    }

    private fun normalizeList(raw: List<String?>): List<String> {
        val out = ArrayList<String>(MAX_ITEMS)
        for (item in raw) {
            val trimmed = item?.trim().orEmpty()
            if (trimmed.isEmpty() || trimmed.length > MAX_QUERY_LENGTH) continue
            if (out.any { it.equals(trimmed, ignoreCase = true) }) continue
            out.add(trimmed)
            if (out.size >= MAX_ITEMS) break
        }
        return out
    }

    companion object {
        internal const val KEY_HISTORY = "vb_settings_search_history_v1"
        const val MAX_ITEMS = 8
        const val MAX_QUERY_LENGTH = 40
    }
}
