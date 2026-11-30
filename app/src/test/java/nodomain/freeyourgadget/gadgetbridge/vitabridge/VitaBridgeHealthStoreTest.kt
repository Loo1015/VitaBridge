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
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VitaBridgeHealthStoreTest {

    @Test
    fun `morning wakeup retains the original envelope and only unfinished sinks until completion`() {
        val sharedPrefs = InMemorySharedPreferences()
        val prefs = VitaBridgePrefs(sharedPrefs)
        val pending = VitaBridgePrefs.PendingMorningWakeup(
            date = "2026-12-01",
            envelopeJson = """{"delivery_id":"wake-1","event":{"type":"morning_wakeup"}}""",
            sinks = setOf(VitaBridgePrefs.SINK_WEBHOOK, VitaBridgePrefs.SINK_SAF)
        )
        prefs.saveMorningWakeup(pending)
        assertEquals(pending, VitaBridgePrefs(sharedPrefs).pendingMorningWakeup)
        assertEquals("", prefs.lastMorningWakeupDate)

        val retry = pending.copy(sinks = setOf(VitaBridgePrefs.SINK_WEBHOOK))
        prefs.saveMorningWakeup(retry)
        assertEquals(retry, VitaBridgePrefs(sharedPrefs).pendingMorningWakeup)
        assertEquals("", prefs.lastMorningWakeupDate)

        prefs.saveMorningWakeup(retry.copy(sinks = emptySet()))
        assertNull(prefs.pendingMorningWakeup)
        assertEquals(pending.date, prefs.lastMorningWakeupDate)
    }

    @Test
    fun `failure preserves lastSuccessMs and tracks consecutiveFailures and HTTP 401 auth error`() {
        val prefs = InMemorySharedPreferences()
        val store = VitaBridgeHealthStore(prefs)
        val vbPrefs = VitaBridgePrefs(prefs).apply {
            webhookEnabled = true
            webhookUrl = "https://example.com/hook"
        }

        val ok = store.recordDelivery(
            sinkId = VitaBridgePrefs.SINK_WEBHOOK,
            timestampMs = 1_000_000L,
            kind = "sync",
            eventType = null,
            recordCount = 38,
            outcome = DeliveryOutcome.Success("HTTP 200", httpCode = 200)
        )
        assertEquals(1_000_000L, ok.lastSuccessMs)
        assertEquals(38, ok.lastRecordCount)
        assertFalse(ok.needsAttention)
        assertFalse(store.hasAnyActionNeeded(vbPrefs))

        val failed = store.recordDelivery(
            sinkId = VitaBridgePrefs.SINK_WEBHOOK,
            timestampMs = 2_000_000L,
            kind = "sync",
            eventType = null,
            recordCount = 46,
            outcome = DeliveryOutcome.PermanentFailure("HTTP 401 Unauthorized", httpCode = 401, errorKind = SinkErrorKind.AUTH)
        )
        assertEquals(1_000_000L, failed.lastSuccessMs)
        assertEquals(2_000_000L, failed.lastAttemptMs)
        assertEquals(1, failed.consecutiveFailures)
        assertEquals(46, failed.pendingCount)
        assertEquals(401, failed.httpCode)
        assertEquals(SinkErrorKind.AUTH, failed.errorKind)
        assertTrue(failed.needsAttention)
        assertTrue(store.hasAnyActionNeeded(vbPrefs))

        // Recovery clears failures and errorKind
        val recovered = store.recordDelivery(
            sinkId = VitaBridgePrefs.SINK_WEBHOOK,
            timestampMs = 3_000_000L,
            kind = "sync",
            eventType = null,
            recordCount = 46,
            outcome = DeliveryOutcome.Success("HTTP 200", httpCode = 200)
        )
        assertEquals(3_000_000L, recovered.lastSuccessMs)
        assertEquals(0, recovered.consecutiveFailures)
        assertEquals(0, recovered.pendingCount)
        assertEquals(SinkErrorKind.NONE, recovered.errorKind)
        assertFalse(store.hasAnyActionNeeded(vbPrefs))
    }

    @Test
    fun `delivery log retains latest 50 entries in reverse chronological order`() {
        val prefs = InMemorySharedPreferences()
        val store = VitaBridgeHealthStore(prefs)

        for (i in 1..60) {
            store.recordDelivery(
                sinkId = VitaBridgePrefs.SINK_WEBHOOK,
                timestampMs = i * 1_000L,
                kind = "event",
                eventType = "test_ping",
                recordCount = 1,
                outcome = DeliveryOutcome.Success("HTTP 200 #$i", httpCode = 200)
            )
        }

        val log = store.getDeliveryLog()
        assertEquals(VitaBridgeHealthStore.MAX_LOG_ENTRIES, log.size)
        assertEquals(60_000L, log.first().timestampMs)
        assertEquals(11_000L, log.last().timestampMs)
    }

    @Test
    fun `scale weigh-in snapshot persists by device address and latest`() {
        val prefs = InMemorySharedPreferences()
        val store = VitaBridgeHealthStore(prefs)

        store.recordScaleWeighIn(
            ScaleWeighInSnapshot(
                deviceAddress = "AA:BB:CC:DD:EE:FF",
                deviceName = "小米体脂秤",
                timestampMs = 1_764_372_060_000L,
                weightKg = 72.4f,
                fieldsWritten = 6
            )
        )

        val snap = store.getScaleWeighIn("AA:BB:CC:DD:EE:FF")
        assertNotNull(snap)
        assertEquals(72.4f, snap!!.weightKg, 0.01f)
        assertEquals(6, snap.fieldsWritten)
        assertEquals("小米体脂秤", store.getLatestScaleWeighIn()?.deviceName)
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
            override fun commit(): Boolean {
                apply()
                return true
            }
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
