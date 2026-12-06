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

import android.content.Context
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectClientProvider
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCloudPayloadBuilder.CloudRecord
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCloudPayloadBuilder.UserContext
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodaySnapshotLoader
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * Collects whitelisted, privacy-filtered cloud records for a local calendar window by fusing
 * local Gadgetbridge SQLite DB data (including stress, naps, calibrated BIA body composition,
 * and unified workouts) with optional Health Connect records.
 */
object VitaBridgeCloudCollector {

    private val LOG = LoggerFactory.getLogger(VitaBridgeCloudCollector::class.java)
    private const val MAX_ALL_HISTORY_YEARS = 10L

    fun loadUserContext(context: Context, prefs: VitaBridgePrefs): UserContext {
        val profile = runCatching { VitaBridgeCalorieEstimator.loadUserProfile(context) }.getOrNull()
        val cal = runCatching { VitaBridgeBodyCalibration.load(context) }.getOrNull()
        return UserContext(
            heightCm = profile?.heightCm?.roundToInt() ?: 0,
            ageYears = profile?.ageYears ?: 28,
            calibrationWaistCm = cal?.takeIf { it.hasValidWaist }?.waistCm,
            includeWorkoutNotes = prefs.cloudSyncWorkoutNotes,
        )
    }

    /**
     * Resolves the inclusive start date for a backfill range (`90d` / `1y` / `all`).
     */
    fun resolveStartDate(rangeKey: String, today: LocalDate, zoneId: ZoneId): LocalDate = when (rangeKey) {
        VitaBridgeCloudBackfillWorker.RANGE_90D -> today.minusDays(89)
        VitaBridgeCloudBackfillWorker.RANGE_1Y -> today.minusDays(364)
        VitaBridgeCloudBackfillWorker.RANGE_ALL -> findEarliestLocalDate(today, zoneId)
        else -> today.minusDays(89)
    }

    /**
     * Finds the earliest local date present across local workouts and scale weigh-ins (falling
     * back to 1 year ago when sparse, capped at 10 years).
     */
    fun findEarliestLocalDate(today: LocalDate, zoneId: ZoneId): LocalDate {
        val floor = today.minusYears(MAX_ALL_HISTORY_YEARS)
        val floorMs = floor.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val nowMs = today.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        var earliestMs = Long.MAX_VALUE

        runCatching {
            GBApplication.acquireDbReadOnly().use { db ->
                val summaries = runCatching { db.daoSession.baseActivitySummaryDao.loadAll() }.getOrDefault(emptyList())
                for (s in summaries) {
                    val t = s.startTime?.time ?: continue
                    if (t in floorMs..nowMs && t < earliestMs) earliestMs = t
                }
                for (dev in GBApplication.app().deviceManager.devices) {
                    val kind = runCatching { dev.deviceCoordinator.getDeviceKind(dev) }.getOrNull()
                    if (kind == DeviceCoordinator.DeviceKind.SCALE) {
                        val samples = runCatching {
                            dev.deviceCoordinator.getWeightSampleProvider(dev, db.daoSession)
                                ?.getAllSamples(floorMs, nowMs)
                        }.getOrNull().orEmpty()
                        for (w in samples) {
                            val t = normalizeEpochMs(w.timestamp)
                            if (t in floorMs..nowMs && t < earliestMs) earliestMs = t
                        }
                    }
                    val firstActivitySec = runCatching {
                        dev.deviceCoordinator.getSampleProvider(dev, db.daoSession)
                            ?.getAllActivitySamples((floorMs / 1000L).toInt(), (nowMs / 1000L).toInt())
                            ?.firstOrNull()
                            ?.timestamp
                            ?.toLong()
                    }.getOrNull()
                    if (firstActivitySec != null && firstActivitySec > 0L) {
                        val t = firstActivitySec * 1000L
                        if (t in floorMs..nowMs && t < earliestMs) earliestMs = t
                    }
                }
            }
        }.onFailure { LOG.debug("Earliest local date scan fell back to default", it) }

        return if (earliestMs == Long.MAX_VALUE) {
            today.minusDays(364)
        } else {
            val found = Instant.ofEpochMilli(earliestMs).atZone(zoneId).toLocalDate()
            if (found.isBefore(floor)) floor else if (found.isAfter(today)) today else found
        }
    }

    /**
     * Collects deduplicated whitelisted [CloudRecord]s covering `[startDate, endDate]` inclusive.
     */
    suspend fun collectSlice(
        context: Context,
        startDate: LocalDate,
        endDate: LocalDate,
        zoneId: ZoneId,
        user: UserContext,
        includeHealthConnect: Boolean = true,
        isCancelled: () -> Boolean = { false },
    ): List<CloudRecord> {
        if (startDate.isAfter(endDate) || isCancelled()) return emptyList()

        val byKey = LinkedHashMap<Pair<String, String>, CloudRecord>()
        fun put(rec: CloudRecord) {
            byKey[rec.recordType to rec.recordKey] = rec
        }

        val startInstant = startDate.atStartOfDay(zoneId).toInstant()
        val endInstant = endDate.plusDays(1).atStartOfDay(zoneId).toInstant()

        // 1. Optional Health Connect window records (structured only, no raw arrays or GPS).
        val hcSleepDays = HashSet<String>()
        val hcHydrationByDay = HashMap<String, Double>()
        val hcElevationByDay = HashMap<String, Double>()
        val hcRrByDay = HashMap<String, MutableList<Double>>()
        val hcVo2ByDay = HashMap<String, MutableList<Double>>()
        if (includeHealthConnect && !isCancelled()) {
            val hcRecords = runCatching {
                val client = HealthConnectClientProvider.healthConnectInit(context) ?: return@runCatching null
                VitaBridgeHealthReader(client, zoneId).readWindow(startInstant, endInstant)
            }.onFailure { LOG.debug("HC slice read skipped for {}..{}", startDate, endDate, it) }.getOrNull()

            if (hcRecords != null) {
                for (hy in hcRecords.hydration) {
                    val d = VitaBridgeCloudPayloadBuilder.localDateFromIso(hy.startTime, zoneId)
                    hcHydrationByDay[d] = (hcHydrationByDay[d] ?: 0.0) + hy.volumeLiters
                }
                for (el in hcRecords.elevationGained) {
                    val d = VitaBridgeCloudPayloadBuilder.localDateFromIso(el.startTime, zoneId)
                    hcElevationByDay[d] = (hcElevationByDay[d] ?: 0.0) + el.elevationMeters
                }
                for (rr in hcRecords.respiratoryRate) {
                    val d = VitaBridgeCloudPayloadBuilder.localDateFromIso(rr.time, zoneId)
                    hcRrByDay.getOrPut(d) { mutableListOf() }.add(rr.breathsPerMinute)
                }
                for (vm in hcRecords.vo2Max) {
                    val d = VitaBridgeCloudPayloadBuilder.localDateFromIso(vm.time, zoneId)
                    hcVo2ByDay.getOrPut(d) { mutableListOf() }.add(vm.vo2MlPerMinKg)
                }
                val mapped = VitaBridgeCloudPayloadBuilder.fromSyncRecords(
                    records = hcRecords,
                    zoneId = zoneId,
                    user = user,
                    aggregateDailySummaries = true,
                )
                for (rec in mapped) {
                    put(rec)
                    if (rec.recordType == VitaBridgeCloudPayloadBuilder.TYPE_SLEEP_SESSION) {
                        hcSleepDays.add(rec.localDate)
                    }
                }
            }
        }

        // 2. Local TodaySnapshot per day (enriches stress, naps, active_minutes, resting_kcal, and
        //    covers non-HC devices such as HarmonyOS or offline wearables).
        var day = endDate
        while (!day.isBefore(startDate)) {
            if (isCancelled()) return emptyList()
            val snap = runCatching {
                VitaBridgeTodaySnapshotLoader.load(context, day, forceRefresh = false)
            }.getOrNull()
            if (snap != null) {
                val ds = day.toString()
                val daily = VitaBridgeCloudPayloadBuilder.dailySummaryFromSnapshot(
                    snapshot = snap,
                    zoneId = zoneId,
                    hydrationLiters = hcHydrationByDay[ds],
                    elevationGainedM = hcElevationByDay[ds],
                    respiratoryRateBpm = hcRrByDay[ds]?.takeIf { it.isNotEmpty() }?.average(),
                    vo2Max = hcVo2ByDay[ds]?.takeIf { it.isNotEmpty() }?.average(),
                )
                if (daily != null) put(daily)
                if (ds !in hcSleepDays && snap.sleep != null) {
                    VitaBridgeCloudPayloadBuilder.sleepFromSnapshot(day, snap.sleep, zoneId)?.let(::put)
                }
            }
            day = day.minusDays(1)
        }

        // 3. Local scale calibrated/stabilized weigh-ins (with 14-day causal stabilization warmup).
        if (!isCancelled()) {
            collectLocalBodyComposition(startInstant.toEpochMilli(), endInstant.toEpochMilli(), zoneId, user)
                .forEach(::put)
        }

        // 4. Unified workouts (merges local DB + GPX/FIT imports + HC, attaches HR zones, drops GPS).
        if (!isCancelled()) {
            val workouts = runCatching {
                VitaBridgeWorkoutAssembler.loadUnifiedWorkouts(
                    context = context,
                    zoneId = zoneId,
                    dateRange = startDate..endDate,
                ).workouts
            }.onFailure { LOG.debug("Unified workout slice read failed for {}..{}", startDate, endDate, it) }
                .getOrDefault(emptyList())
            for (wo in workouts) {
                put(VitaBridgeCloudPayloadBuilder.exerciseFromUnifiedWorkout(wo, zoneId, user))
            }
        }

        return byKey.values.toList()
    }

    private fun collectLocalBodyComposition(
        startMs: Long,
        endMs: Long,
        zoneId: ZoneId,
        user: UserContext,
    ): List<CloudRecord> {
        val out = mutableListOf<CloudRecord>()
        runCatching {
            val warmupStartMs = (startMs - VitaBridgeBodyFatStabilizer.LOOKBACK_WINDOW_MS).coerceAtLeast(0L)
            GBApplication.acquireDbReadOnly().use { db ->
                for (dev in GBApplication.app().deviceManager.devices) {
                    val provider = runCatching {
                        dev.deviceCoordinator.getWeightSampleProvider(dev, db.daoSession)
                    }.getOrNull() ?: continue
                    val raw = runCatching { provider.getAllSamples(warmupStartMs, endMs) }.getOrNull().orEmpty()
                    if (raw.isEmpty()) continue
                    val stabilized = VitaBridgeBodyFatStabilizer.stabilizeSamples(db.daoSession, raw)
                    val source = dev.aliasOrName?.takeIf { it.isNotBlank() } ?: "local_scale"
                    for (item in stabilized) {
                        val ts = normalizeEpochMs(item.timestampMs)
                        if (ts in startMs until endMs) {
                            out.add(
                                VitaBridgeCloudPayloadBuilder.bodyCompositionFromStabilized(
                                    sample = item.copy(timestampMs = ts),
                                    zoneId = zoneId,
                                    user = user,
                                    source = source,
                                ),
                            )
                        }
                    }
                }
            }
        }.onFailure { LOG.debug("Local scale body composition read failed", it) }
        return out
    }

    private fun normalizeEpochMs(ts: Long): Long =
        if (ts in 1L..9_999_999_999L) ts * 1000L else ts

    /**
     * Generates reverse-chronological (newest -> oldest) date slices of at most [sliceDays] days.
     */
    fun reverseDateSlices(
        startDate: LocalDate,
        endDate: LocalDate,
        sliceDays: Int = 30,
    ): List<Pair<LocalDate, LocalDate>> {
        if (startDate.isAfter(endDate)) return emptyList()
        val step = sliceDays.coerceAtLeast(1).toLong()
        val out = mutableListOf<Pair<LocalDate, LocalDate>>()
        var sliceEnd = endDate
        while (!sliceEnd.isBefore(startDate)) {
            val candidateStart = sliceEnd.minusDays(step - 1L)
            val sliceStart = if (candidateStart.isBefore(startDate)) startDate else candidateStart
            out.add(sliceStart to sliceEnd)
            sliceEnd = sliceStart.minusDays(1L)
        }
        return out
    }
}
