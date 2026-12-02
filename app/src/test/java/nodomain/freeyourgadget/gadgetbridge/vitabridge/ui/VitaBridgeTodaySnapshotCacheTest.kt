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

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger

class VitaBridgeTodaySnapshotCacheTest {

    @Test
    fun pastDayStaysFreshUntilInvalidated() = runBlocking {
        var now = 1_000L
        val today = LocalDate.of(2026, 4, 20)
        val yesterday = today.minusDays(1)
        val cache = VitaBridgeTodaySnapshotCache<String>(
            todayFreshMs = 30_000L,
            nowMs = { now },
            todayProvider = { today },
        )
        val loads = AtomicInteger(0)

        val first = cache.getOrLoad(yesterday, "fp1", this) { "v${loads.incrementAndGet()}" }
        assertEquals("v1", first)

        // Advance well beyond todayFreshMs; past day stays fresh
        now += 3_600_000L
        val peeked = cache.peek(yesterday, "fp1")
        assertNotNull(peeked)
        assertTrue(peeked!!.isFresh)

        val second = cache.getOrLoad(yesterday, "fp1", this) { "v${loads.incrementAndGet()}" }
        assertEquals("v1", second)
        assertEquals(1, loads.get())

        cache.invalidateAll()
        assertNull(cache.peek(yesterday, "fp1"))
        val third = cache.getOrLoad(yesterday, "fp1", this) { "v${loads.incrementAndGet()}" }
        assertEquals("v2", third)
        assertEquals(2, loads.get())
    }

    @Test
    fun todayExpiresAfterTtlButPeekStillReturnsStaleForInstantUi() = runBlocking {
        var now = 10_000L
        val today = LocalDate.of(2026, 4, 20)
        val cache = VitaBridgeTodaySnapshotCache<String>(
            todayFreshMs = 30_000L,
            nowMs = { now },
            todayProvider = { today },
        )
        val loads = AtomicInteger(0)

        assertEquals("v1", cache.getOrLoad(today, "fp1", this) { "v${loads.incrementAndGet()}" })
        now += 10_000L
        assertTrue(cache.peek(today, "fp1")!!.isFresh)
        assertEquals("v1", cache.getOrLoad(today, "fp1", this) { "v${loads.incrementAndGet()}" })
        assertEquals(1, loads.get())

        now += 25_000L // total 35s >= 30s
        val stale = cache.peek(today, "fp1")
        assertNotNull(stale)
        assertEquals("v1", stale!!.value)
        assertFalse(stale.isFresh)

        assertEquals("v2", cache.getOrLoad(today, "fp1", this) { "v${loads.incrementAndGet()}" })
        assertEquals(2, loads.get())
    }

    @Test
    fun concurrentCallersShareSingleInFlightLoad() = runBlocking {
        val today = LocalDate.of(2026, 4, 20)
        val day = today.minusDays(2)
        val cache = VitaBridgeTodaySnapshotCache<String>(todayProvider = { today })
        val loads = AtomicInteger(0)
        val gate = CompletableDeferred<Unit>()

        val a = async {
            cache.getOrLoad(day, "fp1", this@runBlocking) {
                loads.incrementAndGet()
                gate.await()
                "shared"
            }
        }
        val b = async {
            cache.getOrLoad(day, "fp1", this@runBlocking) {
                loads.incrementAndGet()
                gate.await()
                "duplicate"
            }
        }

        gate.complete(Unit)
        assertEquals("shared", a.await())
        assertEquals("shared", b.await())
        assertEquals(1, loads.get())
    }

    @Test
    fun invalidateDuringInFlightPreventsStaleWriteBack() = runBlocking {
        val today = LocalDate.of(2026, 4, 20)
        val cache = VitaBridgeTodaySnapshotCache<String>(todayProvider = { today })
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()

        val slowLoad = async {
            cache.getOrLoad(today, "fp1", this@runBlocking) {
                started.complete(Unit)
                gate.await()
                "stale_val"
            }
        }
        started.await()
        cache.invalidateAll()
        gate.complete(Unit)

        assertEquals("stale_val", slowLoad.await())
        // Must NOT have been cached after invalidation
        assertNull(cache.peek(today, "fp1"))
    }

    @Test
    fun fingerprintChangeAndLruEviction() = runBlocking {
        val today = LocalDate.of(2026, 4, 20)
        val cache = VitaBridgeTodaySnapshotCache<String>(
            maxEntries = 2,
            todayProvider = { today },
        )

        cache.getOrLoad(today.minusDays(1), "fp1", this) { "d1" }
        cache.getOrLoad(today.minusDays(2), "fp1", this) { "d2" }
        // Fingerprint change misses
        assertNull(cache.peek(today.minusDays(1), "fp2"))
        // Touch d1 so d2 becomes least-recently-used
        assertEquals("d1", cache.peek(today.minusDays(1), "fp1")?.value)
        // Adding d3 evicts d2
        cache.getOrLoad(today.minusDays(3), "fp1", this) { "d3" }

        assertNotNull(cache.peek(today.minusDays(1), "fp1"))
        assertNull(cache.peek(today.minusDays(2), "fp1"))
        assertNotNull(cache.peek(today.minusDays(3), "fp1"))
    }
}
