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

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import android.util.LruCache
import androidx.annotation.MainThread
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectWorkoutSync
import nodomain.freeyourgadget.gadgetbridge.vitabridge.AssembledWorkoutsResult
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWorkoutAssembler
import org.slf4j.LoggerFactory
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/** Process-local workout snapshots. Cache state is confined to the main thread. */
object VitaBridgeWorkoutCache {
    private val log = LoggerFactory.getLogger(VitaBridgeWorkoutCache::class.java)
    private const val LOOKBACK_DAYS = 45
    // Match Today's 30-second revalidation window for changes made outside the app.
    private const val FRESH_MS = 30_000L
    // Each entry can contain 45 days of overlapping workout history and heart-rate samples.
    private const val MAX_WEEKS = 4

    internal data class Key(val monday: LocalDate, val zone: ZoneId, val localeTag: String)

    internal data class Snapshot(
        val result: AssembledWorkoutsResult,
        val loadedAtMs: Long,
        val generation: Long,
    ) {
        val isFresh: Boolean
            @MainThread get() = generation == invalidation.value &&
                SystemClock.elapsedRealtime() - loadedAtMs < FRESH_MS
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val snapshots = LruCache<Key, Snapshot>(MAX_WEEKS)
    private val inFlight = mutableMapOf<Key, Deferred<AssembledWorkoutsResult?>>()
    private val invalidation = MutableStateFlow(0L)
    internal val invalidations = invalidation.asStateFlow()
    private var receiverRegistered = false
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            invalidate()
            VitaBridgeCalendarSheet.invalidateCache()
        }
    }

    @MainThread
    internal fun invalidate() {
        inFlight.values.toList().forEach { it.cancel() }
        inFlight.clear()
        snapshots.evictAll()
        invalidation.value++
    }

    @JvmStatic
    @MainThread
    fun preload(context: Context) {
        val localizedCtx = VitaBridgeTodaySnapshotLoader.localizedAppContext(context)
        scope.launch { load(localizedCtx, LocalDate.now()) }
    }

    @MainThread
    @JvmOverloads
    internal fun peek(week: LocalDate, context: Context? = null): Snapshot? =
        snapshots.get(key(week, context))

    @MainThread
    internal suspend fun load(context: Context, week: LocalDate): AssembledWorkoutsResult? {
        val rawAppContext = context.applicationContext ?: context
        registerReceiver(rawAppContext)
        val localizedCtx = VitaBridgeTodaySnapshotLoader.localizedAppContext(context)
        val key = key(week, context)
        val cached = snapshots.get(key)
        if (cached?.isFresh == true) return cached.result

        val pending = inFlight[key] ?: scope.async {
            try {
                val result = VitaBridgeWorkoutAssembler.loadUnifiedWorkouts(
                    context = localizedCtx,
                    lookbackDays = LOOKBACK_DAYS,
                    zoneId = key.zone,
                    weekReferenceDate = key.monday,
                )
                snapshots.put(key, Snapshot(result, SystemClock.elapsedRealtime(), invalidation.value))
                result
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn("Unable to load the Workouts tab snapshot", e)
                null
            }
        }.also { request ->
            inFlight[key] = request
            request.invokeOnCompletion {
                if (inFlight[key] === request) inFlight.remove(key)
            }
        }
        return pending.await()
    }

    internal fun key(week: LocalDate, context: Context? = null) = Key(
        week.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)),
        ZoneId.systemDefault(),
        VitaBridgeTodaySnapshotLoader.effectiveLocaleTag(context),
    )

    private fun registerReceiver(context: Context) {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(GBApplication.ACTION_NEW_DATA)
            addAction(HealthConnectWorkoutSync.ACTION_STATE_CHANGED)
        }
        LocalBroadcastManager.getInstance(context).registerReceiver(receiver, filter)
        receiverRegistered = true
    }
}
