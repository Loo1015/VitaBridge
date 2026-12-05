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
package nodomain.freeyourgadget.gadgetbridge.vitabridge

import android.content.SharedPreferences
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.ChartPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class VitaBridgeHrDeadbandPrefTest {

    @Test
    fun defaultPresetIsStandard() {
        val prefs = VitaBridgePrefs(InMemorySharedPreferences())
        assertEquals(HrDeadbandPreset.STANDARD, prefs.hrDeadbandPreset)
        assertEquals(3.0, HrDeadbandPreset.STANDARD.bpm, 0.0)
    }

    @Test
    fun presetsRoundTripThroughSharedPreferences() {
        val shared = InMemorySharedPreferences()
        for (preset in HrDeadbandPreset.entries) {
            VitaBridgePrefs(shared).hrDeadbandPreset = preset
            assertEquals(preset, VitaBridgePrefs(shared).hrDeadbandPreset)
        }
    }

    @Test
    fun deadbandWidthsProduceDistinctSmoothingLevels() {
        // Baseline ~70 bpm with ±2 bpm jitter, plus two real events (+15 bpm).
        val points = (0 until 120).map { i ->
            val jitter = when (i % 4) { 0 -> 2.0; 1 -> -1.0; 2 -> 1.0; else -> -2.0 }
            val event = if (i in 30..34 || i in 80..84) 15.0 else 0.0
            ChartPoint(i / 119.0, 70.0 + jitter + event)
        }

        val fine = VitaBridgeHrDownsample.denoise(points, 1.0)
        val smooth = VitaBridgeHrDownsample.denoise(points, 5.0)

        // A wider deadband snaps every point the narrower one snaps, plus more: denoise only
        // replaces a point when |y - baseline| <= deadband, so changed points grow monotonically.
        val fineChanged = fine.zip(points).count { (a, b) -> a.y != b.y }
        val smoothChanged = smooth.zip(points).count { (a, b) -> a.y != b.y }
        assertTrue("fine=$fineChanged smooth=$smoothChanged", smoothChanged >= fineChanged)
        assertTrue("expected measurable smoothing, fine=$fineChanged", fineChanged > 0)
        assertTrue("wider deadband must be strictly smoother, fine=$fineChanged smooth=$smoothChanged", smoothChanged > fineChanged)

        // The results are genuinely different outputs, not just different parameter values.
        assertTrue(fine.zip(smooth).any { (a, b) -> abs(a.y - b.y) > 0.5 })
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = LinkedHashMap<String, Any?>()

        override fun getAll(): MutableMap<String, *> = HashMap(data)
        override fun getString(key: String?, defValue: String?): String? = data[key] as? String ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            data[key] as? MutableSet<String> ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = data[key] as? Boolean ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = LinkedHashMap<String, Any?>()
            private val removed = HashSet<String>()
            private var cleared = false

            override fun putString(key: String?, value: String?) = apply { if (key != null) pending[key] = value }
            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { if (key != null) pending[key] = values }
            override fun putInt(key: String?, value: Int) = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long) = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float) = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean) = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?) = apply { if (key != null) removed.add(key) }
            override fun clear() = apply { cleared = true }
            override fun commit(): Boolean { apply(); return true }
            override fun apply() {
                if (cleared) data.clear()
                removed.forEach { data.remove(it) }
                pending.forEach { (k, v) -> if (v == null) data.remove(k) else data[k] = v }
            }
        }

        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    }
}
