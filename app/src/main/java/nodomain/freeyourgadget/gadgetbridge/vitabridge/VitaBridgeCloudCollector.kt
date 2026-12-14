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
import nodomain.freeyourgadget.gadgetbridge.devices.GlucoseSampleProvider
import nodomain.freeyourgadget.gadgetbridge.devices.TimeSampleProvider
import nodomain.freeyourgadget.gadgetbridge.entities.GlucoseSample
import nodomain.freeyourgadget.gadgetbridge.model.TemperatureSample
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectClientProvider
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCloudPayloadBuilder.CloudRecord
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCloudPayloadBuilder.UserContext
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCloudPayloadBuilder.WorkoutSeriesPoint
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.VitaBridgeImportedHistoryArbiter
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.VitaBridgeImportedHistoryDb
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodaySnapshotLoader
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track.TrackLoadResult
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track.VitaBridgeWorkoutTrackLoader
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

/**
 * Collects whitelisted, privacy-filtered cloud records for a local calendar window by fusing
 * local Gadgetbridge SQLite DB data (including stress, naps, sleep stages, single-point vitals,
 * calibrated BIA body composition, unified workouts with splits/opt-in routes, and optional
 * rolling-window high-resolution intraday/workout series) with optional Health Connect records.
 */
object VitaBridgeCloudCollector {

    private val LOG = LoggerFactory.getLogger(VitaBridgeCloudCollector::class.java)
    private const val MAX_ALL_HISTORY_YEARS = 10L
    private const val MAX_RAW_CONTINUOUS_VITALS_PER_DAY = 48

    internal enum class CollectionMode {
        STANDARD, CALIBRATION_LIVE, CALIBRATION_BACKFILL,
    }

    fun loadUserContext(context: Context, prefs: VitaBridgePrefs): UserContext {
        val profile = runCatching { VitaBridgeCalorieEstimator.loadUserProfile(context) }.getOrNull()
        return UserContext(
            heightCm = profile?.heightCm?.roundToInt() ?: 0,
            ageYears = profile?.ageYears ?: 28,
            calibrationWaistCm = null,
            includeWorkoutNotes = prefs.cloudSyncWorkoutNotes,
            includeWorkoutRoutes = prefs.cloudSyncWorkoutRoutes,
            hideRouteEndpoints = prefs.cloudHideRouteEndpoints,
        )
    }

    /**
     * Resolves the inclusive start date for a backfill range (`90d` / `1y` / `all`).
     */
    fun resolveStartDate(
        rangeKey: String,
        today: LocalDate,
        zoneId: ZoneId,
        context: Context? = null,
    ): LocalDate = when (rangeKey) {
        VitaBridgeCloudBackfillWorker.RANGE_90D -> today.minusDays(89)
        VitaBridgeCloudBackfillWorker.RANGE_1Y -> today.minusDays(364)
        VitaBridgeCloudBackfillWorker.RANGE_ALL -> findEarliestLocalDate(today, zoneId, context)
        else -> today.minusDays(89)
    }

    /**
     * Finds the earliest local date present across local workouts, scale weigh-ins, and
     * imported vendor history (falling back to 1 year ago when sparse, capped at 10 years).
     */
    fun findEarliestLocalDate(
        today: LocalDate,
        zoneId: ZoneId,
        context: Context? = null,
    ): LocalDate {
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

        val resolvedCtx = context ?: runCatching { GBApplication.getContext() }.getOrNull()
        if (resolvedCtx != null) {
            runCatching {
                val historyDb = VitaBridgeImportedHistoryDb.getInstance(resolvedCtx)
                if (historyDb.hasAnyData()) {
                    val impMinDate = historyDb.earliestLocalDate(zoneId)
                        ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
                    if (impMinDate != null) {
                        val t = impMinDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
                        when {
                            t in floorMs..nowMs -> if (t < earliestMs) earliestMs = t
                            t < floorMs -> {
                                val floorStr = floor.toString()
                                val hasDataWithinWindow = historyDb.listBatches().any { batch ->
                                    batch.dateMax != null && batch.dateMax >= floorStr
                                }
                                if (hasDataWithinWindow && floorMs < earliestMs) {
                                    earliestMs = floorMs
                                }
                            }
                        }
                    }
                }
            }.onFailure { LOG.debug("Earliest imported history date scan skipped", it) }
        }

        return if (earliestMs == Long.MAX_VALUE) {
            today.minusDays(364)
        } else {
            val found = Instant.ofEpochMilli(earliestMs).atZone(zoneId).toLocalDate()
            if (found.isBefore(floor)) floor else if (found.isAfter(today)) today else found
        }
    }

    /**
     * Collects deduplicated whitelisted [CloudRecord]s covering `[startDate, endDate]` inclusive.
     *
     * @param includeHighResSeries When `true` (rolling 30-day live hot cache only), also collects
     *   daily 1-minute `intraday_series` arrays and per-workout `workout_series` curves. Keep
     *   `false` for historical `MODE_BACKFILL` slices.
     * @param includeTrackDetails When `false` (e.g. backfill Phase 1 record counting), skips
     *   per-workout GPX/FIT/DB/HC route loading without affecting total record count.
     */
    data class SliceCollection(
        val records: List<CloudRecord>,
        val deletions: List<VitaBridgeCloudPayloadBuilder.CloudDeletion> = emptyList(),
    )

    suspend fun collectSlice(
        context: Context,
        startDate: LocalDate,
        endDate: LocalDate,
        zoneId: ZoneId,
        user: UserContext,
        includeHealthConnect: Boolean = true,
        includeHighResSeries: Boolean = false,
        includeTrackDetails: Boolean = true,
        isCancelled: () -> Boolean = { false },
    ): List<CloudRecord> = collectSliceWithDeletions(
        context = context,
        startDate = startDate,
        endDate = endDate,
        zoneId = zoneId,
        user = user,
        includeHealthConnect = includeHealthConnect,
        includeHighResSeries = includeHighResSeries,
        includeTrackDetails = includeTrackDetails,
        isCancelled = isCancelled,
    ).records

    internal suspend fun collectSliceWithDeletions(
        context: Context,
        startDate: LocalDate,
        endDate: LocalDate,
        zoneId: ZoneId,
        user: UserContext,
        includeHealthConnect: Boolean = true,
        includeHighResSeries: Boolean = false,
        includeTrackDetails: Boolean = true,
        isCancelled: () -> Boolean = { false },
        mode: CollectionMode = CollectionMode.STANDARD,
    ): SliceCollection {
        if (startDate.isAfter(endDate) || isCancelled()) return SliceCollection(emptyList())
        val calibration = mode != CollectionMode.STANDARD
        val onlyCalibrationRecords = mode == CollectionMode.CALIBRATION_BACKFILL

        val hcMapped = mutableListOf<CloudRecord>()
        val localRecords = mutableListOf<CloudRecord>()
        val supersededDeletions = LinkedHashMap<Pair<String?, String>, VitaBridgeCloudPayloadBuilder.CloudDeletion>()

        val startInstant = startDate.atStartOfDay(zoneId).toInstant()
        val endInstant = endDate.plusDays(1).atStartOfDay(zoneId).toInstant()

        // 1. Optional Health Connect window records.
        if (includeHealthConnect && !isCancelled()) {
            val hcRecords = runCatching {
                val client = HealthConnectClientProvider.healthConnectInit(context) ?: return@runCatching null
                VitaBridgeHealthReader(client, zoneId).readWindow(startInstant, endInstant)
            }.onFailure { LOG.debug("HC slice read skipped for {}..{}", startDate, endDate, it) }.getOrNull()

            if (hcRecords != null) {
                hcMapped.addAll(
                    VitaBridgeCloudPayloadBuilder.fromSyncRecords(
                        records = hcRecords,
                        zoneId = zoneId,
                        user = user,
                        aggregateDailySummaries = true,
                        includeHighResSeries = includeHighResSeries,
                    ).filter { !onlyCalibrationRecords || it.recordType == VitaBridgeCloudPayloadBuilder.TYPE_DAILY_SUMMARY ||
                        it.recordType == VitaBridgeCloudPayloadBuilder.TYPE_BODY_COMPOSITION },
                )
            }
        }

        // 2. Local TodaySnapshot per day (enriches stress, naps, sleep stages, active_minutes,
        //    resting_kcal, HRV, goals, and covers non-HC devices such as HarmonyOS or offline wearables).
        var day = endDate
        while (!day.isBefore(startDate)) {
            if (isCancelled()) return SliceCollection(emptyList())
            val snapshotResult = runCatching {
                VitaBridgeTodaySnapshotLoader.load(context, day, forceRefresh = false)
            }
            val snap = if (calibration) snapshotResult.getOrThrow().also { checkNotNull(it.kcal) } else snapshotResult.getOrNull()
            if (snap != null) {
                VitaBridgeCloudPayloadBuilder.dailySummaryFromSnapshot(
                    snapshot = snap,
                    zoneId = zoneId,
                )?.let(localRecords::add)
                if (!onlyCalibrationRecords && snap.sleep != null) {
                    VitaBridgeCloudPayloadBuilder.sleepFromSnapshot(day, snap.sleep, zoneId)
                        ?.let(localRecords::add)
                }
                if (!onlyCalibrationRecords && snap.naps.isNotEmpty()) {
                    localRecords.addAll(
                        VitaBridgeCloudPayloadBuilder.napsFromSnapshot(day, snap.naps, zoneId),
                    )
                }
            }
            day = day.minusDays(1)
        }

        // 3. Local scale calibrated/stabilized weigh-ins (with 14-day causal stabilization warmup)
        //    + hardware-first deduplicated imported vendor weigh-ins (skipped during calibration-only backfill).
        if (!isCancelled()) {
            localRecords.addAll(
                collectLocalBodyComposition(
                    context = context,
                    startMs = startInstant.toEpochMilli(),
                    endMs = endInstant.toEpochMilli(),
                    zoneId = zoneId,
                    user = user,
                    strict = calibration,
                    includeImported = !onlyCalibrationRecords,
                ),
            )
        }

        // 4. Local wearable single-point vitals (brand-neutral across all sample providers).
        if (!onlyCalibrationRecords && !isCancelled()) {
            val (vitalRecs, vitalDels) = collectLocalVitalPointsWithDeletions(
                startInstant.toEpochMilli(),
                endInstant.toEpochMilli(),
                zoneId,
            )
            localRecords.addAll(vitalRecs)
            for (d in vitalDels) supersededDeletions[d.recordType to d.recordKey] = d
        }

        // 5. Unified workouts (with coordinate-free km_splits, opt-in route_points, and optional workout_series).
        if (!onlyCalibrationRecords && !isCancelled()) {
            val workouts = runCatching {
                VitaBridgeWorkoutAssembler.loadUnifiedWorkouts(
                    context = context,
                    zoneId = zoneId,
                    dateRange = startDate..endDate,
                ).workouts
            }.onFailure { LOG.debug("Unified workout slice read failed for {}..{}", startDate, endDate, it) }
                .getOrDefault(emptyList())
            for (wo in workouts) {
                if (isCancelled()) return SliceCollection(emptyList())
                val shouldLoadTrack = includeTrackDetails && (
                    !wo.importedTrackPath.isNullOrBlank() ||
                        (wo.isLocalDb && wo.localSummaryId != null) ||
                        (!wo.hcRecordId.isNullOrBlank() && includeHealthConnect)
                    )
                val trackSummary = if (shouldLoadTrack) {
                    val loaded = runCatching {
                        VitaBridgeWorkoutTrackLoader.loadTrack(context, wo)
                    }.getOrNull()
                    (loaded as? TrackLoadResult.Loaded)?.summary
                } else {
                    null
                }
                localRecords.add(
                    VitaBridgeCloudPayloadBuilder.exerciseFromUnifiedWorkout(wo, zoneId, user, trackSummary),
                )
                // Clean up any legacy/pre-merge `hc:<id>` cloud record (both exercise_session and
                // workout_series) once a workout is anchored under stable `local:summary:<id>`.
                if (wo.localSummaryId != null && !wo.hcRecordId.isNullOrBlank()) {
                    val oldHcKey = "hc:${wo.hcRecordId}"
                    supersededDeletions[null to oldHcKey] =
                        VitaBridgeCloudPayloadBuilder.CloudDeletion(recordKey = oldHcKey)
                }
                if (includeHighResSeries && wo.startTimeMs > 0L && wo.endTimeMs > wo.startTimeMs) {
                    collectLocalWorkoutSeries(context, wo, trackSummary, zoneId)?.let(localRecords::add)
                }
            }
        }

        // 6. Rolling hot-window daily 1-minute compact intraday arrays (`hr`, `steps`, `stress`, `spo2`).
        if (!onlyCalibrationRecords && includeHighResSeries && !isCancelled()) {
            localRecords.addAll(
                collectLocalIntradaySeries(startDate, endDate, zoneId, isCancelled),
            )
        }

        val merged = VitaBridgeCloudPayloadBuilder.mergeAndDeduplicateWithSuperseded(
            hcRecords = hcMapped,
            localRecords = localRecords,
            selfPackageName = context.packageName,
            keepLocalEnergy = calibration,
        )
        for (deletion in merged.supersededDeletions) {
            if (deletion.recordKey.startsWith("hc:")) {
                supersededDeletions[deletion.recordType to deletion.recordKey] = deletion
            }
        }
        return SliceCollection(
            records = merged.records,
            deletions = removeConflictingDeletions(merged.records, supersededDeletions.values),
        )
    }

    /**
     * Collects deduplicated [CloudRecord]s and superseded-key [CloudDeletion]s for an explicit
     * set of calendar dates, grouping contiguous dates into minimal full-day windows.
     */
    internal suspend fun collectForDatesWithDeletions(
        context: Context,
        dates: Set<LocalDate>,
        zoneId: ZoneId,
        user: UserContext,
        includeHealthConnect: Boolean = true,
        includeHighResSeries: Boolean = false,
        isCancelled: () -> Boolean = { false },
        mode: CollectionMode = CollectionMode.STANDARD,
    ): SliceCollection {
        if (dates.isEmpty() || isCancelled()) return SliceCollection(emptyList())
        val sorted = dates.sorted()
        val byKey = LinkedHashMap<Pair<String, String>, CloudRecord>()
        val delsByKey = LinkedHashMap<Pair<String?, String>, VitaBridgeCloudPayloadBuilder.CloudDeletion>()
        fun addSlice(slice: SliceCollection) {
            for (r in slice.records) byKey[r.recordType to r.recordKey] = r
            for (d in slice.deletions) delsByKey[d.recordType to d.recordKey] = d
        }
        var rangeStart = sorted.first()
        var rangeEnd = rangeStart
        for (i in 1 until sorted.size) {
            val d = sorted[i]
            if (d == rangeEnd.plusDays(1)) {
                rangeEnd = d
            } else {
                addSlice(
                    collectSliceWithDeletions(
                        context = context,
                        startDate = rangeStart,
                        endDate = rangeEnd,
                        zoneId = zoneId,
                        user = user,
                        includeHealthConnect = includeHealthConnect,
                        includeHighResSeries = includeHighResSeries,
                        isCancelled = isCancelled,
                        mode = mode,
                    ),
                )
                rangeStart = d
                rangeEnd = d
            }
        }
        addSlice(
            collectSliceWithDeletions(
                context = context,
                startDate = rangeStart,
                endDate = rangeEnd,
                zoneId = zoneId,
                user = user,
                includeHealthConnect = includeHealthConnect,
                includeHighResSeries = includeHighResSeries,
                isCancelled = isCancelled,
                mode = mode,
            ),
        )
        val records = byKey.values.toList()
        return SliceCollection(
            records = records,
            deletions = removeConflictingDeletions(records, delsByKey.values),
        )
    }

    private fun removeConflictingDeletions(
        records: List<CloudRecord>,
        deletions: Collection<VitaBridgeCloudPayloadBuilder.CloudDeletion>,
    ): List<VitaBridgeCloudPayloadBuilder.CloudDeletion> {
        val keys = records.mapTo(HashSet()) { it.recordKey }
        val typedKeys = records.mapTo(HashSet()) { it.recordType to it.recordKey }
        return deletions.filter { d ->
            if (d.recordType == null) d.recordKey !in keys else (d.recordType to d.recordKey) !in typedKeys
        }
    }

    /**
     * Collects deduplicated [CloudRecord]s for an explicit set of calendar dates (grouping
     * contiguous dates into minimal full-day windows so incremental HC delta sync merges complete
     * calendar-day Health Connect windows rather than overwriting full days with partial deltas).
     */
    suspend fun collectForDates(
        context: Context,
        dates: Set<LocalDate>,
        zoneId: ZoneId,
        user: UserContext,
        includeHealthConnect: Boolean = true,
        includeHighResSeries: Boolean = false,
        isCancelled: () -> Boolean = { false },
    ): List<CloudRecord> = collectForDatesWithDeletions(
        context = context,
        dates = dates,
        zoneId = zoneId,
        user = user,
        includeHealthConnect = includeHealthConnect,
        includeHighResSeries = includeHighResSeries,
        isCancelled = isCancelled,
    ).records

    /** Convenience wrapper retaining local-only collection for callers without Health Connect. */
    suspend fun collectLocalForDates(
        context: Context,
        dates: Set<LocalDate>,
        zoneId: ZoneId,
        user: UserContext,
        includeHighResSeries: Boolean = false,
        isCancelled: () -> Boolean = { false },
    ): List<CloudRecord> = collectForDates(
        context = context,
        dates = dates,
        zoneId = zoneId,
        user = user,
        includeHealthConnect = false,
        includeHighResSeries = includeHighResSeries,
        isCancelled = isCancelled,
    )

    internal fun collectLocalBodyComposition(
        context: Context,
        startMs: Long,
        endMs: Long,
        zoneId: ZoneId,
        user: UserContext,
        strict: Boolean,
        includeImported: Boolean = true,
    ): List<CloudRecord> {
        val out = mutableListOf<CloudRecord>()
        val dedupMarginMs = VitaBridgeImportedHistoryArbiter.WEIGHT_DEDUP_WINDOW_MS
        val hwDedupTimestamps = mutableListOf<Long>()
        val read = runCatching {
            val warmupStartMs = (startMs - VitaBridgeBodyFatStabilizer.LOOKBACK_WINDOW_MS).coerceAtLeast(0L)
            val hwQueryEndMs = if (endMs <= Long.MAX_VALUE - dedupMarginMs) endMs + dedupMarginMs else Long.MAX_VALUE
            val dedupWindowStartMs = (startMs - dedupMarginMs).coerceAtLeast(0L)
            val dedupWindowEndMs = hwQueryEndMs
            GBApplication.acquireDbReadOnly().use { db ->
                for (dev in GBApplication.app().deviceManager.devices) {
                    val provider = runCatching {
                        dev.deviceCoordinator.getWeightSampleProvider(dev, db.daoSession)
                    }.let { if (strict) it.getOrThrow() else it.getOrNull() } ?: continue
                    val raw = runCatching { provider.getAllSamples(warmupStartMs, hwQueryEndMs) }
                        .let { if (strict) it.getOrThrow() else it.getOrNull().orEmpty() }
                    if (raw.isEmpty()) continue
                    val stabilized = VitaBridgeBodyFatStabilizer.stabilizeSamples(db.daoSession, raw)
                    val source = dev.aliasOrName?.takeIf { it.isNotBlank() } ?: "local_scale"
                    for (item in stabilized) {
                        val ts = normalizeEpochMs(item.timestampMs)
                        if (ts in dedupWindowStartMs..dedupWindowEndMs) {
                            hwDedupTimestamps.add(ts)
                        }
                        if (ts in startMs until endMs) {
                            out.add(
                                VitaBridgeCloudPayloadBuilder.bodyCompositionFromStabilized(
                                    sample = item.copy(timestampMs = ts),
                                    zoneId = zoneId,
                                    user = user,
                                    source = source,
                                    calibrationWaistCm = item.calibratedWaistCm,
                                ),
                            )
                        }
                    }
                }
            }
        }.onFailure { LOG.debug("Local scale body composition read failed", it) }
        if (strict) read.getOrThrow()

        if (includeImported && endMs > startMs) {
            runCatching {
                val historyDb = VitaBridgeImportedHistoryDb.getInstance(context)
                if (historyDb.hasAnyData()) {
                    val imported = historyDb.queryWeights(startMs, endMs - 1L).filter { rec ->
                        rec.weightKg.isFinite() &&
                            rec.weightKg > 0f &&
                            !VitaBridgeBodyFatFallback.isDeleted(context, rec.timestampMs, rec.weightKg)
                    }
                    val surviving = VitaBridgeImportedHistoryArbiter.arbitrateImportedWeights(
                        hardwareTimestampsMs = hwDedupTimestamps,
                        importedRecords = imported,
                    )
                    for (rec in surviving) {
                        out.add(VitaBridgeCloudPayloadBuilder.bodyCompositionFromImported(rec, zoneId, user))
                    }
                }
            }.onFailure { LOG.debug("Imported body composition read failed", it) }
        }
        return out
    }

    private fun collectLocalVitalPointsWithDeletions(
        startMs: Long,
        endMs: Long,
        zoneId: ZoneId,
    ): Pair<List<CloudRecord>, List<VitaBridgeCloudPayloadBuilder.CloudDeletion>> {
        val out = mutableListOf<CloudRecord>()
        val dels = mutableListOf<VitaBridgeCloudPayloadBuilder.CloudDeletion>()
        fun emitReplaced(vitalType: String, replacedTs: List<Long>) {
            for (ts in replacedTs) {
                dels.add(
                    VitaBridgeCloudPayloadBuilder.CloudDeletion(
                        recordKey = "local:vital:$vitalType:$ts",
                        recordType = VitaBridgeCloudPayloadBuilder.TYPE_VITAL_POINT,
                    ),
                )
            }
        }
        runCatching {
            GBApplication.acquireDbReadOnly().use { db ->
                val dao = db.daoSession
                for (dev in GBApplication.app().deviceManager.devices) {
                    val coord = dev.deviceCoordinator
                    val source = dev.aliasOrName?.takeIf { it.isNotBlank() } ?: "local_db"

                    // Body & skin temperature
                    runCatching {
                        val samples = coord.getTemperatureSampleProvider(dev, dao)
                            ?.getAllSamples(startMs, endMs).orEmpty()
                        val bodyRaw = mutableListOf<Pair<Long, Double>>()
                        val skinRaw = mutableListOf<Pair<Long, Double>>()
                        for (s in samples) {
                            val ts = normalizeEpochMs(s.timestamp)
                            if (ts !in startMs until endMs) continue
                            val tempC = s.temperature.toDouble()
                            when (s.temperatureType) {
                                TemperatureSample.TYPE_BODY ->
                                    if (tempC.isFinite() && tempC in 25.0..45.0) bodyRaw.add(ts to tempC)
                                TemperatureSample.TYPE_SKIN ->
                                    if (tempC.isFinite() && tempC in 15.0..45.0) skinRaw.add(ts to tempC)
                            }
                        }
                        val (bodyPts, bodyReplaced) = downsampleDenseDailyPointsWithReplaced(bodyRaw, zoneId)
                        for ((ts, avgTemp) in bodyPts) {
                            VitaBridgeCloudPayloadBuilder.localBodyTemperatureVital(ts, avgTemp, zoneId, source)
                                ?.let(out::add)
                        }
                        emitReplaced("body_temperature", bodyReplaced)
                        val (skinPts, skinReplaced) = downsampleDenseDailyPointsWithReplaced(skinRaw, zoneId)
                        for ((ts, avgTemp) in skinPts) {
                            VitaBridgeCloudPayloadBuilder.localSkinTemperatureVital(ts, avgTemp, zoneId, source)
                                ?.let(out::add)
                        }
                        emitReplaced("skin_temperature", skinReplaced)
                    }.onFailure { LOG.debug("Local temperature vital read failed for {}", source, it) }

                    // Respiratory rate
                    runCatching {
                        val samples = coord.getRespiratoryRateSampleProvider(dev, dao)
                            ?.getAllSamples(startMs, endMs).orEmpty()
                        val rrRaw = samples.mapNotNull { s ->
                            val ts = normalizeEpochMs(s.timestamp)
                            val rate = s.respiratoryRate.toDouble()
                            if (ts in startMs until endMs && rate.isFinite() && rate > 0.0 && rate <= 120.0) {
                                ts to rate
                            } else {
                                null
                            }
                        }
                        val (rrPts, rrReplaced) = downsampleDenseDailyPointsWithReplaced(rrRaw, zoneId)
                        for ((ts, rate) in rrPts) {
                            VitaBridgeCloudPayloadBuilder.localRespiratoryRateVital(ts, rate, zoneId, source)
                                ?.let(out::add)
                        }
                        emitReplaced("respiratory_rate", rrReplaced)
                    }.onFailure { LOG.debug("Local respiratory rate vital read failed for {}", source, it) }

                    // Blood pressure
                    runCatching {
                        val samples = coord.getBloodPressureSampleProvider(dev, dao)
                            ?.getAllSamples(startMs, endMs).orEmpty()
                        for (s in samples) {
                            val ts = normalizeEpochMs(s.timestamp)
                            if (ts !in startMs until endMs) continue
                            VitaBridgeCloudPayloadBuilder.localBloodPressureVital(
                                timestampMs = ts,
                                systolicMmHg = s.bpSystolic.toDouble(),
                                diastolicMmHg = s.bpDiastolic.toDouble(),
                                zoneId = zoneId,
                                source = source,
                            )?.let(out::add)
                        }
                    }.onFailure { LOG.debug("Local blood pressure vital read failed for {}", source, it) }

                    // Blood glucose (uses shared GlucoseSampleProvider pattern matching BloodGlucoseSyncer;
                    // collapses ultra-dense CGM streams >96 pts/day to local hourly averages)
                    runCatching {
                        @Suppress("UNCHECKED_CAST")
                        val provider = GlucoseSampleProvider(dev, dao) as TimeSampleProvider<out GlucoseSample>
                        val samples = provider.getAllSamples(startMs, endMs)
                        val bgRaw = samples.mapNotNull { s ->
                            val ts = normalizeEpochMs(s.timestamp)
                            val mg = s.valueMgDl
                            if (ts in startMs until endMs && mg.isFinite() && mg > 0.0 && mg <= 900.91) {
                                ts to mg
                            } else {
                                null
                            }
                        }
                        val (bgPts, bgReplaced) = downsampleDenseDailyPointsWithReplaced(bgRaw, zoneId, maxRawPerDay = 96)
                        for ((ts, mg) in bgPts) {
                            VitaBridgeCloudPayloadBuilder.localBloodGlucoseVital(ts, mg, zoneId, source)
                                ?.let(out::add)
                        }
                        emitReplaced("blood_glucose", bgReplaced)
                    }.onFailure { LOG.debug("Local blood glucose vital read failed for {}", source, it) }

                    // VO2 Max
                    runCatching {
                        val samples = coord.getVo2MaxSampleProvider(dev, dao)
                            ?.getAllSamples(startMs, endMs).orEmpty()
                        for (s in samples) {
                            val ts = normalizeEpochMs(s.timestamp)
                            if (ts !in startMs until endMs) continue
                            VitaBridgeCloudPayloadBuilder.localVo2MaxVital(ts, s.value.toDouble(), zoneId, source)
                                ?.let(out::add)
                        }
                    }.onFailure { LOG.debug("Local VO2 max vital read failed for {}", source, it) }
                }
            }
        }.onFailure { LOG.debug("Local wearable vital points read failed", it) }
        return out to dels
    }

    /**
     * Preserves every reading for sparse single-point vitals (`<= maxRawPerDay` on a calendar day)
     * while collapsing continuous dense streams into **local-hour** averages (`hourStartMs`) so
     * half-hour timezones & DST never split into 25 skewed UTC buckets.
     */
    internal fun downsampleDenseDailyPoints(
        points: List<Pair<Long, Double>>,
        zoneId: ZoneId,
        maxRawPerDay: Int = MAX_RAW_CONTINUOUS_VITALS_PER_DAY,
    ): List<Pair<Long, Double>> =
        downsampleDenseDailyPointsWithReplaced(points, zoneId, maxRawPerDay).first

    internal fun downsampleDenseDailyPointsWithReplaced(
        points: List<Pair<Long, Double>>,
        zoneId: ZoneId,
        maxRawPerDay: Int = MAX_RAW_CONTINUOUS_VITALS_PER_DAY,
    ): Pair<List<Pair<Long, Double>>, List<Long>> {
        if (points.size <= maxRawPerDay) return points to emptyList()
        val byDay = points.groupBy { (ts, _) ->
            Instant.ofEpochMilli(ts).atZone(zoneId).toLocalDate()
        }
        val out = ArrayList<Pair<Long, Double>>(points.size.coerceAtMost(byDay.size * maxRawPerDay))
        val replaced = mutableListOf<Long>()
        for ((_, dayPts) in byDay.toSortedMap()) {
            if (dayPts.size <= maxRawPerDay) {
                out.addAll(dayPts)
            } else {
                val sortedDay = dayPts.sortedBy { it.first }
                val byHour = sortedDay.groupBy { (ts, _) ->
                    Instant.ofEpochMilli(ts)
                        .atZone(zoneId)
                        .truncatedTo(java.time.temporal.ChronoUnit.HOURS)
                        .toInstant()
                        .toEpochMilli()
                }
                val emittedHourStarts = HashSet<Long>(byHour.size)
                for ((hourStartMs, hourPts) in byHour.toSortedMap()) {
                    emittedHourStarts.add(hourStartMs)
                    val avg = hourPts.map { it.second }.average()
                    out.add(hourStartMs to avg)
                }
                // Only the earliest `<= maxRawPerDay` samples could previously have been uploaded
                // as individual raw keys before crossing the threshold; bound deletion size.
                for ((rawTs, _) in sortedDay.take(maxRawPerDay)) {
                    if (rawTs !in emittedHourStarts) replaced.add(rawTs)
                }
            }
        }
        return out to replaced
    }

    private suspend fun collectLocalWorkoutSeries(
        context: Context,
        workout: UnifiedWorkout,
        trackSummary: nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track.TrackSummary?,
        zoneId: ZoneId,
    ): CloudRecord? {
        val points: List<WorkoutSeriesPoint> = when {
            trackSummary != null && trackSummary.validPoints.isNotEmpty() ->
                VitaBridgeCloudPayloadBuilder.extractWorkoutSeriesPointsFromTrack(trackSummary.validPoints)
            workout.isLocalDb && workout.localSummaryId != null -> {
                val rawTrack = VitaBridgeWorkoutTrackLoader.loadRawLocalActivitySeries(context, workout)
                if (rawTrack.size >= 2) {
                    rawTrack.map { pt ->
                        WorkoutSeriesPoint(
                            timeMs = pt.timestampMs,
                            hrBpm = pt.heartRateBpm,
                            paceSecPerKm = pt.speedMps?.takeIf { it >= 0.28f }?.let { spd ->
                                (1000.0 / spd.toDouble()).roundToInt().takeIf { it in 60..3600 }
                            },
                            altitudeM = pt.elevationMeters,
                            cadenceSpm = pt.cadenceSpm,
                        )
                    }
                } else {
                    VitaBridgeWorkoutTrackLoader
                        .readLocalBandHeartRates(workout.startTimeMs..workout.endTimeMs)
                        .map { (ts, bpm) -> WorkoutSeriesPoint(timeMs = ts, hrBpm = bpm) }
                }
            }
            else -> {
                VitaBridgeWorkoutTrackLoader
                    .readLocalBandHeartRates(workout.startTimeMs..workout.endTimeMs)
                    .map { (ts, bpm) -> WorkoutSeriesPoint(timeMs = ts, hrBpm = bpm) }
            }
        }
        return VitaBridgeCloudPayloadBuilder.buildWorkoutSeriesRecord(
            workoutRecordKey = VitaBridgeCloudPayloadBuilder.workoutRecordKey(workout),
            startTimeMs = workout.startTimeMs,
            endTimeMs = workout.endTimeMs,
            points = points,
            zoneId = zoneId,
        )
    }

    private fun collectLocalIntradaySeries(
        startDate: LocalDate,
        endDate: LocalDate,
        zoneId: ZoneId,
        isCancelled: () -> Boolean,
    ): List<CloudRecord> {
        val out = mutableListOf<CloudRecord>()
        val startMs = startDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val endMs = endDate.plusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()
        val fromSec = (startMs / 1000L).toInt()
        val toSec = ((endMs - 1L) / 1000L).toInt()

        val hrByDay = HashMap<LocalDate, MutableList<Pair<Long, Int>>>()
        val stressByDay = HashMap<LocalDate, MutableList<Pair<Long, Int>>>()
        val spo2ByDay = HashMap<LocalDate, MutableList<Pair<Long, Int>>>()
        // Max across devices per (day, epochMinute) while summing sub-minute samples within a device.
        val stepsMaxByDayMinute = HashMap<LocalDate, HashMap<Long, Int>>()

        runCatching {
            GBApplication.acquireDbReadOnly().use { db ->
                val dao = db.daoSession
                for (dev in GBApplication.app().deviceManager.devices) {
                    if (isCancelled()) return emptyList()
                    val coord = dev.deviceCoordinator

                    val wantHr = runCatching { coord.supportsHeartRateMeasurement(dev) }.getOrDefault(false)
                    val wantSteps = runCatching { coord.supportsStepCounter(dev) }.getOrDefault(false)
                    if (wantHr || wantSteps) {
                        runCatching {
                            val samples = coord.getSampleProvider(dev, dao)
                                ?.getAllActivitySamples(fromSec, toSec).orEmpty()
                            val devStepsByDayMin = if (wantSteps) HashMap<LocalDate, HashMap<Long, Int>>() else null
                            for (s in samples) {
                                val tsMs = s.timestamp.toLong() * 1000L
                                if (tsMs !in startMs until endMs) continue
                                val localDay = Instant.ofEpochMilli(tsMs).atZone(zoneId).toLocalDate()
                                if (wantHr && s.heartRate in 30..240) {
                                    hrByDay.getOrPut(localDay) { ArrayList() }.add(tsMs to s.heartRate)
                                }
                                if (devStepsByDayMin != null && s.steps > 0) {
                                    val minKey = tsMs / 60_000L
                                    val dayMap = devStepsByDayMin.getOrPut(localDay) { HashMap() }
                                    dayMap[minKey] = (dayMap[minKey] ?: 0) + s.steps
                                }
                            }
                            if (devStepsByDayMin != null) {
                                for ((d, dayMap) in devStepsByDayMin) {
                                    val target = stepsMaxByDayMinute.getOrPut(d) { HashMap() }
                                    for ((minKey, count) in dayMap) {
                                        val prev = target[minKey] ?: 0
                                        if (count > prev) target[minKey] = count
                                    }
                                }
                            }
                        }.onFailure { LOG.debug("Intraday activity read failed", it) }
                    }

                    if (runCatching { coord.supportsStressMeasurement(dev) }.getOrDefault(false)) {
                        runCatching {
                            val samples = coord.getStressSampleProvider(dev, dao)
                                ?.getAllSamples(startMs, endMs).orEmpty()
                            for (s in samples) {
                                val tsMs = normalizeEpochMs(s.timestamp)
                                if (tsMs !in startMs until endMs || s.stress !in 1..100) continue
                                val localDay = Instant.ofEpochMilli(tsMs).atZone(zoneId).toLocalDate()
                                stressByDay.getOrPut(localDay) { ArrayList() }.add(tsMs to s.stress)
                            }
                        }.onFailure { LOG.debug("Intraday stress read failed", it) }
                    }

                    if (runCatching { coord.supportsSpo2(dev) }.getOrDefault(false)) {
                        runCatching {
                            val samples = coord.getSpo2SampleProvider(dev, dao)
                                ?.getAllSamples(startMs, endMs).orEmpty()
                            for (s in samples) {
                                val tsMs = normalizeEpochMs(s.timestamp)
                                if (tsMs !in startMs until endMs || s.spo2 !in 70..100) continue
                                val localDay = Instant.ofEpochMilli(tsMs).atZone(zoneId).toLocalDate()
                                spo2ByDay.getOrPut(localDay) { ArrayList() }.add(tsMs to s.spo2)
                            }
                        }.onFailure { LOG.debug("Intraday SpO2 read failed", it) }
                    }
                }
            }
        }.onFailure { LOG.debug("Local intraday series read failed", it) }

        var d = startDate
        while (!d.isAfter(endDate)) {
            if (isCancelled()) return emptyList()
            hrByDay[d]?.let { pts ->
                VitaBridgeCloudPayloadBuilder.buildIntradaySeriesRecord(d, "hr", pts, zoneId)?.let(out::add)
            }
            stepsMaxByDayMinute[d]?.let { map ->
                val pts = map.entries.map { (minKey, count) -> (minKey * 60_000L) to count }
                VitaBridgeCloudPayloadBuilder.buildIntradaySeriesRecord(d, "steps", pts, zoneId)?.let(out::add)
            }
            stressByDay[d]?.let { pts ->
                VitaBridgeCloudPayloadBuilder.buildIntradaySeriesRecord(d, "stress", pts, zoneId)?.let(out::add)
            }
            spo2ByDay[d]?.let { pts ->
                VitaBridgeCloudPayloadBuilder.buildIntradaySeriesRecord(d, "spo2", pts, zoneId)?.let(out::add)
            }
            d = d.plusDays(1)
        }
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
