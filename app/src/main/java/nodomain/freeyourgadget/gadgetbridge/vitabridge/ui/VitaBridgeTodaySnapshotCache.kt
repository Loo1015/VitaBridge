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

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import java.time.LocalDate

/**
 * Thread-safe LRU cache with per-day freshness policy and in-flight request deduplication
 * for [TodaySnapshot].
 *
 * - Past days (`day < today`) stay fresh until [invalidateAll] (triggered on new sync/data
 *   update) or [fingerprint] changes (devices or user profile/goals edited).
 * - Today (`day == today`) is considered fresh for [todayFreshMs]; older entries are still
 *   returned via [peek] so the UI can paint immediately and revalidate silently in background.
 * - Concurrent calls (e.g. a user tap hitting a day already being prefetched) share the same
 *   in-flight [Deferred] instead of duplicating database or Health Connect queries.
 */
internal class VitaBridgeTodaySnapshotCache<V>(
    private val maxEntries: Int = 31,
    private val todayFreshMs: Long = 30_000L,
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val todayProvider: () -> LocalDate = { LocalDate.now() },
) {
    data class Entry<V>(
        val value: V,
        val loadedAtMs: Long,
        val isFresh: Boolean,
    )

    private data class CacheKey(
        val day: LocalDate,
        val fingerprint: String,
    )

    private data class Stored<V>(
        val value: V,
        val loadedAtMs: Long,
    )

    private val lock = Any()
    private val lru = object : LinkedHashMap<CacheKey, Stored<V>>(maxEntries + 1, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<CacheKey, Stored<V>>?): Boolean =
            size > maxEntries
    }
    private val inFlight = HashMap<CacheKey, Deferred<V>>()
    private var generation: Long = 0L

    fun peek(day: LocalDate, fingerprint: String): Entry<V>? {
        val key = CacheKey(day, fingerprint)
        val stored = synchronized(lock) { lru[key] } ?: return null
        val fresh = isFresh(day, stored.loadedAtMs)
        return Entry(stored.value, stored.loadedAtMs, fresh)
    }

    fun isFreshCached(day: LocalDate, fingerprint: String): Boolean =
        peek(day, fingerprint)?.isFresh == true

    suspend fun getOrLoad(
        day: LocalDate,
        fingerprint: String,
        scope: CoroutineScope,
        forceRefresh: Boolean = false,
        loader: suspend () -> V,
    ): V {
        val key = CacheKey(day, fingerprint)
        val deferred: Deferred<V> = synchronized(lock) {
            if (!forceRefresh) {
                val cached = lru[key]
                if (cached != null && isFresh(day, cached.loadedAtMs)) {
                    return cached.value
                }
                val running = inFlight[key]
                if (running != null && running.isActive) {
                    running
                } else {
                    launchTrackedLocked(key, scope, loader)
                }
            } else {
                launchTrackedLocked(key, scope, loader)
            }
        }
        return deferred.await()
    }

    fun invalidateAll() {
        synchronized(lock) {
            generation++
            lru.clear()
            inFlight.clear()
        }
    }

    fun invalidateDay(day: LocalDate) {
        synchronized(lock) {
            generation++
            lru.keys.removeAll { it.day == day }
            inFlight.keys.removeAll { it.day == day }
        }
    }

    private fun launchTrackedLocked(
        key: CacheKey,
        scope: CoroutineScope,
        loader: suspend () -> V,
    ): Deferred<V> {
        val startGen = generation
        val created = scope.async {
            val result = loader()
            val finishedAt = nowMs()
            synchronized(lock) {
                if (generation == startGen) {
                    lru[key] = Stored(result, finishedAt)
                }
            }
            result
        }
        inFlight[key] = created
        created.invokeOnCompletion {
            synchronized(lock) {
                if (inFlight[key] === created) {
                    inFlight.remove(key)
                }
            }
        }
        return created
    }

    private fun isFresh(day: LocalDate, loadedAtMs: Long): Boolean {
        val today = todayProvider()
        if (day.isBefore(today)) return true
        return (nowMs() - loadedAtMs) < todayFreshMs
    }
}
