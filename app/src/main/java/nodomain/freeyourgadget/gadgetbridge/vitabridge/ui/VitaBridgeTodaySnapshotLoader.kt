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
import android.content.res.Configuration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.HeartRateUtils
import nodomain.freeyourgadget.gadgetbridge.activities.charts.ActivityAnalysis
import nodomain.freeyourgadget.gadgetbridge.activities.charts.StepAnalysis
import nodomain.freeyourgadget.gadgetbridge.activities.charts.StressFragment
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.model.HrvSummarySample
import nodomain.freeyourgadget.gadgetbridge.model.SleepScoreSample
import nodomain.freeyourgadget.gadgetbridge.model.SleepSession
import nodomain.freeyourgadget.gadgetbridge.model.WeightSample
import nodomain.freeyourgadget.gadgetbridge.util.BodyCompositionEstimates
import nodomain.freeyourgadget.gadgetbridge.util.SleepRangeUtils
import nodomain.freeyourgadget.gadgetbridge.vitabridge.CalorieUserProfile
import nodomain.freeyourgadget.gadgetbridge.vitabridge.UnifiedWorkout
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBodyFatFallback
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBodyFatStabilizer
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCalorieEstimator
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeImportedHistorySync
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeMetricDetailRepository
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeMetricDetailRepository.LocalSleepSessions
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeRestingHrEstimator
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSleepDayAttribution
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWorkoutAssembler
import nodomain.freeyourgadget.gadgetbridge.vitabridge.WorkoutCategory
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ImportedDailyActivityRecord
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ImportedSleepRecord
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ImportedSleepStage
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ImportedVitalDailyRecord
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ImportedVitalMetric
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.VitaBridgeImportedHistoryArbiter
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.VitaBridgeImportedHistoryDb
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayCardId
import nodomain.freeyourgadget.gadgetbridge.widgets.TimedValue
import nodomain.freeyourgadget.gadgetbridge.widgets.WidgetHistory
import nodomain.freeyourgadget.gadgetbridge.widgets.impl.StressData
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.GregorianCalendar
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Snapshot of every metric the Today cards can show. Any field whose data source has no reading
 * for [day] is null; [availableIds] is derived from those non-null fields so the engine never
 * renders an empty shell card.
 */
data class TodaySnapshot(
    val day: LocalDate,
    val devices: List<GBDevice>,
    val availableIds: Set<TodayCardId>,
    val kcal: KcalData?,
    val hr: HrData?,
    val sleep: SleepData?,
    val hrv: HrvData?,
    val steps: StepsData?,
    val distance: DistanceData?,
    val activeTime: ActiveTimeData?,
    val stress: StressData?,
    val spo2: Spo2Data?,
    val weight: WeightData?,
    val workout: WorkoutData?,
    val goals: GoalsData?,
    val napCount: Int = 0,
    val napMinutes: Int = 0,
    val naps: List<NapData> = emptyList(),
    val stressMin: Int? = null,
    val stressMax: Int? = null,
) {
    data class NapData(
        val startEpochMs: Long,
        val endEpochMs: Long,
        val durationMinutes: Int,
        val source: String? = null,
        val isLocal: Boolean = true,
    )
    data class SleepStageSegment(
        val stage: String,
        val startEpochMs: Long,
        val endEpochMs: Long,
    )
    data class KcalData(val total: Int, val active: Int, val resting: Int)
    data class HrData(val latest: Int, val resting: Int, val min: Int, val max: Int, val avg: Int)
    data class SleepData(
        val totalMinutes: Int,
        val score: Int,
        val deepMinutes: Int,
        val lightMinutes: Int,
        val remMinutes: Int,
        val awakeMinutes: Int,
        val startEpochMs: Long? = null,
        val endEpochMs: Long? = null,
        val awakeCount: Int = 0,
        val stages: List<SleepStageSegment> = emptyList(),
        val mainTotalMinutes: Int? = null,
        val mainDeepMinutes: Int? = null,
        val mainLightMinutes: Int? = null,
        val mainRemMinutes: Int? = null,
        val mainAwakeMinutes: Int? = null,
        val mainAwakeCount: Int? = null,
        val isNapOnly: Boolean = false,
    )
    data class HrvData(val weeklyAverage: Int, val lastNight: Int)
    data class StepsData(val total: Int, val goal: Int)
    data class DistanceData(val meters: Float, val goalMeters: Int)
    data class ActiveTimeData(val minutes: Int, val goalMinutes: Int)
    data class Spo2Data(val latest: Int, val lowest: Int)
    data class WeightData(
        val weightKg: Float,
        val bodyFatPercent: Float?,
        val muscleMassKg: Float?,
        val timestampMs: Long,
        val delta7dKg: Float?,
        val sparkPoints: List<Float>,
    )
    data class WorkoutData(
        val raw: UnifiedWorkout,
        val title: String,
        val meta: String,
        val calories: Int?,
        val source: String,
        val isStrength: Boolean,
    )
    data class GoalRowItem(
        val label: String,
        val valueText: String,
        val targetText: String,
        val fraction: Float,
        val colorRes: Int,
    )
    data class GoalsData(
        val items: List<GoalRowItem>,
        val progress: List<Float>,
        val metCount: Int,
        val totalCount: Int,
        val streakDays: Int,
    )
}

/**
 * Loads [TodaySnapshot] on [Dispatchers.IO] using a single-pass read-only SQLite session in
 * parallel with a single Health Connect / workout query, backed by an in-memory LRU cache with
 * in-flight deduplication and adjacent-day prefetch support.
 */
object VitaBridgeTodaySnapshotLoader {
    private val LOG = LoggerFactory.getLogger(VitaBridgeTodaySnapshotLoader::class.java)
    private const val STREAK_LOOKBACK_DAYS = 60
    private const val WEIGHT_LOOKBACK_DAYS = 90L
    private const val WEIGHT_HISTORY_DAYS = 30L
    private const val SLEEP_SAMPLE_SECONDS = 60L
    private const val SLEEP_MAX_GAP_SECONDS = 120L
    private const val SLEEP_LANE_AWAKE = 0
    private val DEFAULT_STRESS_RANGES = intArrayOf(0, 40, 60, 80)

    data class CachedSnapshot(
        val snapshot: TodaySnapshot,
        val isFresh: Boolean,
    )

    private val loaderScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val cache = VitaBridgeTodaySnapshotCache<TodaySnapshot>(
        maxEntries = 31,
        todayFreshMs = 30_000L,
    )

    private val profileLock = Any()
    private var profileGeneration = 0L
    private var cachedProfileFingerprint: String? = null
    private var cachedProfile: CalorieUserProfile? = null

    /** Optional debug-only snapshot enhancer; always null in release builds. */
    @Volatile
    internal var debugSnapshotEnhancer: ((LocalDate, TodaySnapshot) -> TodaySnapshot)? = null

    /**
     * Resolves the effective locale from [context] (falling back to [Locale.getDefault]).
     */
    internal fun effectiveLocale(context: Context? = null): Locale =
        runCatching {
            context?.resources?.configuration?.locales?.takeIf { !it.isEmpty }?.get(0)
        }.getOrNull() ?: Locale.getDefault()

    internal fun effectiveLocaleTag(context: Context? = null): String =
        effectiveLocale(context).toLanguageTag()

    /**
     * Returns an application-backed [Context] that preserves [context]'s configuration locale
     * so background loaders never leak an Activity or silently revert to the OS system locale.
     */
    internal fun localizedAppContext(context: Context): Context {
        val base = context.applicationContext ?: context
        val locale = effectiveLocale(context)
        return runCatching {
            val cfg = Configuration(base.resources.configuration)
            cfg.setLocale(locale)
            base.createConfigurationContext(cfg) ?: base
        }.getOrDefault(base)
    }

    /**
     * Synchronous O(1) cache lookup safe to call from the main thread on date selection.
     */
    @JvmOverloads
    fun peekCached(day: LocalDate, context: Context? = null): CachedSnapshot? {
        val devices = GBApplication.app().deviceManager.devices
        val fp = currentFingerprint(context, devices)
        val entry = cache.peek(day, fp) ?: return null
        return CachedSnapshot(entry.value, entry.isFresh)
    }

    /**
     * Clears all cached daily snapshots and derived profile cache. Call whenever new device
     * sync data or health updates arrive.
     */
    fun invalidateCache() {
        synchronized(profileLock) {
            cachedProfileFingerprint = null
            cachedProfile = null
            profileGeneration++
        }
        cache.invalidateAll()
    }

    /**
     * Pre-warms [day] in memory if not already freshly cached. Safe to call speculatively;
     * concurrent foreground requests for the same [day] automatically join this in-flight work.
     */
    suspend fun prefetch(context: Context, day: LocalDate) {
        val appCtx = localizedAppContext(context)
        val devices = GBApplication.app().deviceManager.devices
        val fp = currentFingerprint(context, devices)
        if (cache.isFreshCached(day, fp)) return
        runCatching {
            cache.getOrLoad(day, fp, loaderScope, forceRefresh = false) {
                loadFresh(appCtx, day, devices, fp)
            }
        }
    }

    suspend fun load(
        context: Context,
        day: LocalDate,
        forceRefresh: Boolean = false,
    ): TodaySnapshot {
        val appCtx = localizedAppContext(context)
        val devices = GBApplication.app().deviceManager.devices
        val fp = currentFingerprint(context, devices)
        return cache.getOrLoad(day, fp, loaderScope, forceRefresh = forceRefresh) {
            loadFresh(appCtx, day, devices, fp)
        }
    }

    internal fun currentFingerprint(
        context: Context?,
        devices: List<GBDevice> = GBApplication.app().deviceManager.devices,
        user: ActivityUser = ActivityUser(),
    ): String {
        val resolvedCtx = context ?: runCatching { GBApplication.getContext() }.getOrNull()
        val importedVersion = resolvedCtx?.let {
            runCatching { VitaBridgeImportedHistoryDb.getInstance(it).dataVersion() }.getOrDefault(0L)
        } ?: 0L
        return buildFingerprint(
            deviceAddresses = devices.map { it.address },
            stepsGoal = user.stepsGoal,
            distanceGoalMeters = user.distanceGoalMeters,
            activeTimeGoalMinutes = user.activeTimeGoalMinutes,
            sleepDurationGoal = user.sleepDurationGoal,
            stepLengthCm = user.stepLengthCm,
            heightCm = user.heightCm,
            weightKg = user.weightKg,
            gender = user.gender,
            localeTag = effectiveLocaleTag(context),
            importedHistoryVersion = importedVersion,
        )
    }

    internal fun buildFingerprint(
        devices: List<GBDevice>,
        localeTag: String = Locale.getDefault().toLanguageTag(),
        importedHistoryVersion: Long = 0L,
    ): String {
        val user = ActivityUser()
        return buildFingerprint(
            deviceAddresses = devices.map { it.address },
            stepsGoal = user.stepsGoal,
            distanceGoalMeters = user.distanceGoalMeters,
            activeTimeGoalMinutes = user.activeTimeGoalMinutes,
            sleepDurationGoal = user.sleepDurationGoal,
            stepLengthCm = user.stepLengthCm,
            heightCm = user.heightCm,
            weightKg = user.weightKg,
            gender = user.gender,
            localeTag = localeTag,
            importedHistoryVersion = importedHistoryVersion,
        )
    }

    internal fun buildFingerprint(
        deviceAddresses: List<String>,
        stepsGoal: Int,
        distanceGoalMeters: Int,
        activeTimeGoalMinutes: Int,
        sleepDurationGoal: Int,
        stepLengthCm: Int,
        heightCm: Int,
        weightKg: Int,
        gender: Int,
        localeTag: String = Locale.getDefault().toLanguageTag(),
        importedHistoryVersion: Long = 0L,
    ): String {
        val devKey = deviceAddresses.joinToString(",")
        return "$devKey|$stepsGoal|$distanceGoalMeters|$activeTimeGoalMinutes|" +
            "$sleepDurationGoal|$stepLengthCm|$heightCm|$weightKg|$gender|$localeTag|$importedHistoryVersion"
    }

    internal fun getOrLoadCurrentProfile(fingerprint: String, load: () -> CalorieUserProfile?): CalorieUserProfile? {
        val generation = synchronized(profileLock) {
            if (cachedProfileFingerprint == fingerprint) cachedProfile?.let { return it }
            profileGeneration
        }
        val loaded = load()
        synchronized(profileLock) {
            if (loaded != null && generation == profileGeneration) {
                cachedProfileFingerprint = fingerprint
                cachedProfile = loaded
            }
        }
        return loaded
    }

    private data class CoreHr(val latest: Int, val deviceResting: Int?, val samples: List<Int>)

    private data class ImportedCoreHr(
        val daily: ImportedVitalDailyRecord,
        val restingHr: Int?,
        val pointValues: List<Int>,
    )

    private data class CoreStress(val data: StressData, val min: Int, val max: Int)

    private data class CoreDbBundle(
        val hourlyBand: FloatArray,
        val hr: CoreHr?,
        val importedHr: ImportedCoreHr?,
        val sleep: TodaySnapshot.SleepData?,
        val hrv: TodaySnapshot.HrvData?,
        val steps: TodaySnapshot.StepsData?,
        val distance: TodaySnapshot.DistanceData?,
        val activeTime: TodaySnapshot.ActiveTimeData?,
        val stress: StressData?,
        val stressMin: Int?,
        val stressMax: Int?,
        val spo2: TodaySnapshot.Spo2Data?,
        val weight: TodaySnapshot.WeightData?,
        val goals: TodaySnapshot.GoalsData?,
    )

    private suspend fun loadFresh(
        context: Context,
        day: LocalDate,
        devices: List<GBDevice>,
        fingerprint: String,
    ): TodaySnapshot = withContext(Dispatchers.IO) {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val isToday = day == today
        val dayStartSec = day.atStartOfDay(zone).toEpochSecond()
        val dayEndSec = day.plusDays(1).atStartOfDay(zone).toEpochSecond() - 1L
        val dayStartMs = dayStartSec * 1000L
        val dayEndMs = dayEndSec * 1000L
        val sleepMode = SleepRangeUtils.getMode()
        val sleepRange = SleepRangeUtils.getSleepRange(dayEndSec.toInt(), sleepMode)
        val sleepQueryRange = VitaBridgeSleepDayAttribution.queryWindowForDay(day, sleepMode, zone)
        val localSleep = LocalSleepSessions()

        coroutineScope {
            // 1. Load workouts (local DB + Health Connect) ONCE in parallel with SQLite metrics.
            val workoutsDeferred = async {
                runCatching {
                    VitaBridgeWorkoutAssembler.loadUnifiedWorkouts(
                        context = context,
                        zoneId = zone,
                        weekReferenceDate = day,
                        targetDay = day,
                        includeOverlappingStart = true,
                    ).workouts
                }.getOrDefault(emptyList())
            }

            // 2. Historical snapshots use the weigh-in available at the selected date.
            val profileDeferred = async {
                val loadProfile = {
                    runCatching { VitaBridgeCalorieEstimator.loadUserProfileForDate(context, day, zone) }.getOrNull()
                }
                if (isToday) getOrLoadCurrentProfile("$day|$fingerprint", loadProfile) else loadProfile()
            }

            // 3. Single-pass read-only SQLite session for all daily metrics.
            val coreDeferred = async {
                loadCoreDbBundle(
                    context = context,
                    devices = devices,
                    day = day,
                    isToday = isToday,
                    zone = zone,
                    dayStartSec = dayStartSec,
                    dayEndSec = dayEndSec,
                    dayStartMs = dayStartMs,
                    dayEndMs = dayEndMs,
                    sleepRange = sleepRange,
                    sleepQueryRange = sleepQueryRange,
                    sleepMode = sleepMode,
                    localSleep = localSleep,
                )
            }

            val workouts = workoutsDeferred.await()
            val profile = profileDeferred.await()
            val core = coreDeferred.await()
            val hr = core.hr?.let { local ->
                val resting = VitaBridgeRestingHrEstimator.resolve(local.deviceResting, {
                    VitaBridgeRestingHrEstimator.readHealthConnect(context, dayStartSec, dayEndSec + 1)
                }, local.samples)
                TodaySnapshot.HrData(
                    local.latest, checkNotNull(resting), local.samples.min(), local.samples.max(),
                    local.samples.average().roundToInt(),
                )
            } ?: core.importedHr?.let { imp ->
                val resting = VitaBridgeRestingHrEstimator.resolve(
                    imp.restingHr,
                    { VitaBridgeRestingHrEstimator.readHealthConnect(context, dayStartSec, dayEndSec + 1) },
                    imp.pointValues,
                ) ?: imp.daily.minValue
                TodaySnapshot.HrData(
                    latest = imp.daily.latestValue,
                    resting = resting,
                    min = imp.daily.minValue,
                    max = imp.daily.maxValue,
                    avg = imp.daily.avgValue.roundToInt(),
                )
            }
            val naps = VitaBridgeMetricDetailRepository.loadSleepNaps(
                context = context,
                range = sleepQueryRange,
                local = localSleep,
                day = day,
                mode = sleepMode,
                zone = zone,
            )

            val kcal = if (profile != null) {
                runCatching {
                    val elapsed = if (isToday) {
                        val now = LocalTime.now(zone)
                        now.hour * 60 + now.minute
                    } else {
                        1440
                    }
                    val est = VitaBridgeCalorieEstimator.estimateDailyEnergy(
                        date = day,
                        profile = profile,
                        elapsedMinutesOfDay = elapsed,
                        hourlyBandActiveKcal = core.hourlyBand,
                        dayWorkouts = workouts,
                        zoneId = zone,
                    )
                    TodaySnapshot.KcalData(est.totalKcal, est.totalActiveKcal, est.restingKcal)
                }.getOrNull()
            } else {
                null
            }

            val workout = workouts
                .filter { Instant.ofEpochMilli(it.startTimeMs).atZone(zone).toLocalDate() == day }
                .maxByOrNull { it.startTimeMs }
                ?.let { mapWorkout(context, it) }

            val dayActivity = hasDayActivity(
                isToday = isToday,
                day = day,
                zone = zone,
                hasWorkouts = workouts.isNotEmpty(),
                hasHr = hr != null,
                hasSleep = core.sleep != null || naps.isNotEmpty(),
                hasHrv = core.hrv != null,
                hasSteps = core.steps != null,
                hasDistance = core.distance != null,
                hasActiveTime = core.activeTime != null,
                hasStress = core.stress != null,
                hasSpo2 = core.spo2 != null,
                weightTimestampMs = core.weight?.timestampMs,
            )

            val available = resolveAvailableIds(
                isToday = isToday,
                hasDayActivity = dayActivity,
                hasKcal = kcal != null,
                hasHr = hr != null,
                hasSleep = core.sleep != null || naps.isNotEmpty(),
                hasHrv = core.hrv != null,
                hasSteps = core.steps != null,
                hasDistance = core.distance != null,
                hasActiveTime = core.activeTime != null,
                hasStress = core.stress != null,
                hasSpo2 = core.spo2 != null,
                hasWeight = core.weight != null,
                hasWorkout = workout != null,
                hasGoals = core.goals != null,
            )

            TodaySnapshot(
                day = day,
                devices = devices,
                availableIds = available,
                kcal = kcal,
                hr = hr,
                sleep = core.sleep,
                hrv = core.hrv,
                steps = core.steps,
                distance = core.distance,
                activeTime = core.activeTime,
                stress = core.stress,
                spo2 = core.spo2,
                weight = core.weight,
                workout = workout,
                goals = core.goals,
                napCount = naps.size,
                napMinutes = naps.sumOf { it.durationMinutes },
                naps = run {
                    val localKeys = localSleep.localOnlyNaps()
                        .map { it.startMillis to it.endMillis }
                        .toHashSet()
                    naps.map {
                        TodaySnapshot.NapData(
                            startEpochMs = it.startMillis,
                            endEpochMs = it.endMillis,
                            durationMinutes = it.durationMinutes,
                            source = it.source,
                            isLocal = (it.startMillis to it.endMillis) in localKeys,
                        )
                    }
                },
                stressMin = core.stressMin,
                stressMax = core.stressMax,
            ).let { snapshot ->
                debugSnapshotEnhancer?.invoke(day, snapshot) ?: snapshot
            }
        }
    }

    private fun loadCoreDbBundle(
        context: Context,
        devices: List<GBDevice>,
        day: LocalDate,
        isToday: Boolean,
        zone: ZoneId,
        dayStartSec: Long,
        dayEndSec: Long,
        dayStartMs: Long,
        dayEndMs: Long,
        sleepRange: IntArray,
        sleepQueryRange: IntArray,
        sleepMode: SleepRangeUtils.SleepRangeMode,
        localSleep: LocalSleepSessions,
    ): CoreDbBundle {
        val emptyHourly = FloatArray(WidgetHistory.HOURS_PER_DAY)
        val historyDb = VitaBridgeImportedHistoryDb.getInstance(context)
        val hasImported = runCatching { historyDb.hasAnyData() }.getOrDefault(false)
        if (devices.isEmpty() && !hasImported) {
            return CoreDbBundle(emptyHourly, null, null, null, null, null, null, null, null, null, null, null, null, null)
        }

        val user = ActivityUser()
        val dayEndMsInclusive = dayEndSec * 1000L + 999L
        val hoursStarted = if (isToday) {
            WidgetHistory.hoursStarted(dayStartSec, System.currentTimeMillis() / 1000L)
        } else {
            WidgetHistory.HOURS_PER_DAY
        }

        fun loadWithOptionalDb(db: DBHandler?): CoreDbBundle {
            var steps: TodaySnapshot.StepsData? = null
            var distance: TodaySnapshot.DistanceData? = null
            var activeTime: TodaySnapshot.ActiveTimeData? = null
            val hourlyBand = FloatArray(WidgetHistory.HOURS_PER_DAY)
            var hr: CoreHr? = null
            var importedHr: ImportedCoreHr? = null
            var sleep: TodaySnapshot.SleepData? = null
            var hrv: TodaySnapshot.HrvData? = null
            var stress: StressData? = null
            var stressMin: Int? = null
            var stressMax: Int? = null
            var spo2: TodaySnapshot.Spo2Data? = null

            if (db != null && devices.isNotEmpty()) {
                val dao = db.daoSession
                val startTsInt = dayStartSec.toInt()
                val endTsInt = dayEndSec.toInt()

                // --- 1. Read each device's activity samples ONCE ---
                val samplesByDevice = HashMap<GBDevice, List<ActivitySample>>(devices.size)
                for (dev in devices) {
                    val coord = dev.deviceCoordinator
                    val needsSamples = coord.supportsStepCounter(dev) ||
                        coord.supportsHeartRateMeasurement(dev) ||
                        coord.supportsActiveCalories(dev)
                    if (!needsSamples) continue
                    val list = runCatching {
                        coord.getSampleProvider(dev, dao)?.getAllActivitySamples(startTsInt, endTsInt)
                    }.getOrNull().orEmpty()
                    samplesByDevice[dev] = list
                }

                // --- 2. Steps, Distance, Active Time, Hourly Active Kcal from single sample pass ---
                val stepDevices = devices.filter { it.deviceCoordinator.supportsStepCounter(it) }
                val stepLengthCm = user.stepLengthCm
                var totalSteps = 0L
                var totalDistanceCm = 0L
                var totalActiveMinutes = 0L
                val activityAnalysis = ActivityAnalysis()
                val stepAnalysis = StepAnalysis()

                for (dev in stepDevices) {
                    val samples = samplesByDevice[dev].orEmpty()
                    if (samples.isEmpty()) continue
                    runCatching {
                        val amounts = activityAnalysis.calculateActivityAmounts(samples)
                        var devSteps = 0L
                        var devDistance = 0L
                        for (amount in amounts.amounts) {
                            devSteps += amount.totalSteps
                            devDistance += amount.totalDistance
                        }
                        totalSteps += devSteps
                        totalDistanceCm += if (devSteps > 0L && devDistance > 0L) {
                            devDistance
                        } else {
                            devSteps * stepLengthCm
                        }
                    }
                    runCatching {
                        val sessions = stepAnalysis.calculateStepSessions(samples, emptyList())
                        val summary = stepAnalysis.calculateSummary(sessions, sessions.isEmpty())
                        totalActiveMinutes += (summary.endTime.time - summary.startTime.time) / 1000L / 60L
                    }
                }

                steps = if (stepDevices.isNotEmpty() && totalSteps > 0L) {
                    TodaySnapshot.StepsData(totalSteps.toInt(), user.stepsGoal)
                } else {
                    null
                }
                val distanceMeters = totalDistanceCm * 0.01f
                distance = if (stepDevices.isNotEmpty() && distanceMeters > 0f) {
                    TodaySnapshot.DistanceData(distanceMeters, user.distanceGoalMeters)
                } else {
                    null
                }
                activeTime = if (stepDevices.isNotEmpty() && totalActiveMinutes > 0L) {
                    TodaySnapshot.ActiveTimeData(totalActiveMinutes.toInt(), user.activeTimeGoalMinutes)
                } else {
                    null
                }

                for (dev in devices) {
                    if (!dev.deviceCoordinator.supportsActiveCalories(dev)) continue
                    val samples = samplesByDevice[dev].orEmpty()
                    for (sample in samples) {
                        val second = WidgetHistory.secondOfDay(sample.timestamp.toLong(), day)
                        if (second < 0) continue
                        val hour = second / 3600
                        if (hour in hourlyBand.indices) {
                            hourlyBand[hour] += (sample.activeCalories / 1000f).coerceAtLeast(0f)
                        }
                    }
                }

                // --- 3. Heart Rate from the SAME samples + resting HR sample query ---
                hr = runCatching {
                    computeHrFromSamples(devices, samplesByDevice, db, dayStartMs, dayEndMsInclusive)
                }.getOrNull()

                // --- 4. Sleep: single SleepSessionProvider read for stages + bedtime/wake + awake count ---
                sleep = runCatching {
                    computeSleep(devices, db, sleepRange, sleepQueryRange, day, sleepMode, zone, localSleep, dayStartMs, dayEndMs)
                }.getOrNull()

                // --- 5. HRV (today's summary + raw value fallback; inclusive end-of-day ms) ---
                hrv = runCatching {
                    computeHrv(devices, db, dayStartMs, dayEndMsInclusive)
                }.getOrNull()

                // --- 6. Stress (single pass inside the same DB session) ---
                val coreStress = runCatching {
                    computeStressInDb(devices, db, dayStartMs, dayEndMs, hoursStarted)
                }.getOrNull()
                stress = coreStress?.data
                stressMin = coreStress?.min
                stressMax = coreStress?.max

                // --- 7. SpO2 (single pass inside the same DB session) ---
                spo2 = runCatching {
                    computeSpo2(devices, db, dayStartMs, dayEndMs)
                }.getOrNull()
            }

            // --- Hardware-first imported history fallbacks (only when historyDb has data) ---
            if (hasImported) {
                val dayStr = day.toString()

                // Daily activity fallback (only when hardware steps are absent)
                if (steps == null) {
                    val rec = runCatching {
                        VitaBridgeImportedHistoryArbiter.selectDailyActivityFallback(
                            emptySet(),
                            historyDb.queryDailyActivity(dayStr, dayStr),
                        )[dayStr]
                    }.getOrNull()
                    if (rec != null && rec.steps > 0) {
                        steps = TodaySnapshot.StepsData(rec.steps, user.stepsGoal)
                        if (distance == null) {
                            val distM = rec.distanceMeters?.takeIf { it > 0 }?.toFloat()
                                ?: (rec.steps * user.stepLengthCm * 0.01f)
                            if (distM > 0f) {
                                distance = TodaySnapshot.DistanceData(distM, user.distanceGoalMeters)
                            }
                        }
                        if (activeTime == null) {
                            rec.activeMinutes?.takeIf { it > 0 }?.let { mins ->
                                activeTime = TodaySnapshot.ActiveTimeData(mins, user.activeTimeGoalMinutes)
                            }
                        }
                        if (hourlyBand.sum() <= 0f && rec.activeKcal != null && rec.activeKcal > 0) {
                            val perHour = rec.activeKcal.toFloat() / WidgetHistory.HOURS_PER_DAY
                            for (h in hourlyBand.indices) {
                                hourlyBand[h] = perHour
                            }
                        }
                    }
                }

                // Single batch query for HR / RESTING_HR / STRESS / SPO2 daily summaries
                if (hr == null || stress == null || spo2 == null) {
                    val dailyVitals = runCatching {
                        VitaBridgeImportedHistoryArbiter.selectVitalDailyFallback(
                            emptySet(),
                            historyDb.queryVitalDaily(dayStr, dayStr, metric = null),
                        )
                    }.getOrDefault(emptyMap())

                    if (hr == null) {
                        val hrDaily = dailyVitals[dayStr to ImportedVitalMetric.HEART_RATE]
                        if (hrDaily != null) {
                            val impResting = dailyVitals[dayStr to ImportedVitalMetric.RESTING_HR]
                                ?.latestValue
                                ?.takeIf { VitaBridgeRestingHrEstimator.isValid(it) }
                            val impPoints = if (impResting == null) {
                                runCatching {
                                    VitaBridgeImportedHistoryArbiter.selectVitalPointsForDay(
                                        hardwareHasAnyPoint = false,
                                        importedPointsForDay = historyDb.queryVitalPoints(ImportedVitalMetric.HEART_RATE, dayStr),
                                    ).map { it.value }
                                }.getOrDefault(emptyList())
                            } else {
                                emptyList()
                            }
                            importedHr = ImportedCoreHr(
                                daily = hrDaily,
                                restingHr = impResting,
                                pointValues = impPoints,
                            )
                        }
                    }

                    if (stress == null) {
                        val stressDaily = dailyVitals[dayStr to ImportedVitalMetric.STRESS]
                        if (stressDaily != null) {
                            val avgStress = stressDaily.avgValue.roundToInt()
                            if (avgStress > 0) {
                                stress = StressData(
                                    value = avgStress,
                                    ranges = DEFAULT_STRESS_RANGES,
                                    totalTime = IntArray(StressFragment.StressType.entries.size),
                                    hourly = null,
                                    hoursStarted = hoursStarted,
                                    quarters = null,
                                    latestSeconds = null,
                                )
                                stressMin = stressDaily.minValue
                                stressMax = stressDaily.maxValue
                            }
                        }
                    }

                    if (spo2 == null) {
                        val spo2Daily = dailyVitals[dayStr to ImportedVitalMetric.SPO2]
                        if (spo2Daily != null && spo2Daily.latestValue > 0) {
                            spo2 = TodaySnapshot.Spo2Data(
                                latest = spo2Daily.latestValue,
                                lowest = spo2Daily.minValue,
                            )
                        }
                    }
                }

                // Imported sleep + naps fallback (only when hardware sleep is absent)
                if (sleep == null) {
                    val daySessions = runCatching {
                        VitaBridgeImportedHistoryArbiter.selectSleepFallbackByDate(
                            emptySet(),
                            historyDb.querySleep(dayStr, dayStr),
                        )[dayStr].orEmpty()
                    }.getOrDefault(emptyList())
                    if (daySessions.isNotEmpty()) {
                        sleep = buildImportedSleepData(context, daySessions, localSleep)
                    }
                }
            }

            // --- 8. Weight (hardware stabilizer strictly isolated from imported weigh-ins) ---
            val weight = runCatching {
                computeWeight(context, devices, db, historyDb, hasImported, day, zone, dayStartSec, dayEndMsInclusive)
            }.getOrNull()

            // --- 9. Goals (built directly from already-computed values; streak preloads imported once) ---
            val goals = runCatching {
                computeGoals(
                    context = context,
                    devices = devices,
                    db = db,
                    historyDb = historyDb,
                    hasImported = hasImported,
                    user = user,
                    steps = steps,
                    distance = distance,
                    activeTime = activeTime,
                    sleep = sleep,
                    day = day,
                    zone = zone,
                )
            }.getOrNull()

            return CoreDbBundle(
                hourlyBand = hourlyBand,
                hr = hr,
                importedHr = importedHr,
                sleep = sleep,
                hrv = hrv,
                steps = steps,
                distance = distance,
                activeTime = activeTime,
                stress = stress,
                stressMin = stressMin,
                stressMax = stressMax,
                spo2 = spo2,
                weight = weight,
                goals = goals,
            )
        }

        return runCatching {
            if (devices.isNotEmpty()) {
                GBApplication.acquireDbReadOnly().use { db -> loadWithOptionalDb(db) }
            } else {
                loadWithOptionalDb(null)
            }
        }.getOrElse { e ->
            LOG.warn("Failed loading core Today snapshot for $day", e)
            CoreDbBundle(emptyHourly, null, null, null, null, null, null, null, null, null, null, null, null, null)
        }
    }

    private fun buildImportedSleepData(
        context: Context,
        daySessions: List<ImportedSleepRecord>,
        localSleep: LocalSleepSessions,
    ): TodaySnapshot.SleepData? {
        val validSessions = daySessions.filter {
            maxOf(it.deepMinutes + it.lightMinutes + it.remMinutes, it.totalMinutes) > 0
        }
        if (validSessions.isEmpty()) return null

        val vendor = validSessions.first().sourceVendor
        localSleep.addImportedSessions(validSessions, VitaBridgeImportedHistorySync.importedSourceLabel(context, vendor))

        fun ImportedSleepRecord.effectiveAwakeCount(): Int =
            awakeCount ?: stages.count { it.stage == ImportedSleepStage.STAGE_AWAKE }

        val isNapOnly = validSessions.all { it.isNap }
        val mainSession = validSessions.filterNot { it.isNap }.maxByOrNull { it.totalMinutes }
            ?: validSessions.maxByOrNull { it.totalMinutes }

        val totalMin = validSessions.sumOf { maxOf(it.deepMinutes + it.lightMinutes + it.remMinutes, it.totalMinutes) }
        val deepMin = validSessions.sumOf { it.deepMinutes }
        val lightMin = validSessions.sumOf { it.lightMinutes }
        val remMin = validSessions.sumOf { it.remMinutes }
        val awakeMin = validSessions.sumOf { it.awakeMinutes }
        val awakeCount = validSessions.sumOf { it.effectiveAwakeCount() }

        val score = mainSession?.score?.takeIf { it > 0 } ?: -1
        val startMs = mainSession?.startMs?.takeIf { it > 0L }
        val endMs = mainSession?.endMs?.takeIf { it > 0L }

        val mainTotal = mainSession?.let {
            maxOf(it.deepMinutes + it.lightMinutes + it.remMinutes, it.totalMinutes)
        }?.takeIf { it > 0 }
        val mainDeep = if (mainTotal != null) mainSession.deepMinutes else null
        val mainLight = if (mainTotal != null) mainSession.lightMinutes else null
        val mainRem = if (mainTotal != null) mainSession.remMinutes else null
        val mainAwake = if (mainTotal != null) mainSession.awakeMinutes else null
        val mainAwakeCount = if (mainTotal != null) mainSession.effectiveAwakeCount() else null
        val stages = mainSession?.stages.orEmpty().mapNotNull { st ->
            if (st.endMs <= st.startMs) return@mapNotNull null
            TodaySnapshot.SleepStageSegment(
                stage = st.stage,
                startEpochMs = st.startMs,
                endEpochMs = st.endMs,
            )
        }

        return TodaySnapshot.SleepData(
            totalMinutes = totalMin,
            score = score,
            deepMinutes = deepMin,
            lightMinutes = lightMin,
            remMinutes = remMin,
            awakeMinutes = awakeMin,
            startEpochMs = startMs,
            endEpochMs = endMs,
            awakeCount = awakeCount,
            stages = stages,
            mainTotalMinutes = mainTotal,
            mainDeepMinutes = mainDeep,
            mainLightMinutes = mainLight,
            mainRemMinutes = mainRem,
            mainAwakeMinutes = mainAwake,
            mainAwakeCount = mainAwakeCount,
            isNapOnly = isNapOnly,
        )
    }

    private fun computeHrFromSamples(
        devices: List<GBDevice>,
        samplesByDevice: Map<GBDevice, List<ActivitySample>>,
        db: DBHandler,
        dayStartMs: Long,
        dayEndMs: Long,
    ): CoreHr? {
        val hrDevices = devices.filter { it.deviceCoordinator.supportsHeartRateMeasurement(it) }
        if (hrDevices.isEmpty()) return null

        val utils = HeartRateUtils.getInstance()
        var latestHr = 0
        var latestTs = 0
        val points = mutableListOf<Int>()

        for (dev in hrDevices) {
            val samples = samplesByDevice[dev].orEmpty()
            for (sample in samples) {
                if (!utils.isValidHeartRateValue(sample.heartRate) || !VitaBridgeRestingHrEstimator.isValid(sample.heartRate)) continue
                if (sample.timestamp > latestTs) {
                    latestTs = sample.timestamp
                    latestHr = sample.heartRate
                }
                points += sample.heartRate
            }
        }
        if (latestHr <= 0) return null

        val restingFromDevice = hrDevices
            .filter { it.deviceCoordinator.supportsHeartRateRestingMeasurement(it) }
            .flatMap { dev ->
                runCatching {
                    dev.deviceCoordinator.getHeartRateRestingSampleProvider(dev, db.daoSession)
                        ?.getAllSamples(dayStartMs, dayEndMs)
                        .orEmpty()
                }.getOrDefault(emptyList())
            }
            .filter { VitaBridgeRestingHrEstimator.isValid(it.heartRate) }
            .maxByOrNull { it.timestamp }
            ?.heartRate

        return CoreHr(latestHr, restingFromDevice, points)
    }

    internal fun computeSleep(
        devices: List<GBDevice>,
        db: DBHandler,
        range: IntArray,
        queryRange: IntArray = range,
        day: LocalDate? = null,
        sleepMode: SleepRangeUtils.SleepRangeMode = SleepRangeUtils.getMode(),
        zone: ZoneId = ZoneId.systemDefault(),
        localSleep: LocalSleepSessions,
        dayStartMs: Long,
        dayEndMs: Long,
    ): TodaySnapshot.SleepData? {
        val sleepDevices = devices.filter { it.deviceCoordinator.supportsSleepMeasurement(it) }
        if (sleepDevices.isEmpty()) return null

        val deviceStageArrays = mutableListOf<LongArray>()
        var totalMinutesAcrossDevices = 0L
        var bestSessions: List<SleepSession> = emptyList()
        var bestSessionTotalSec = 0L

        for (dev in sleepDevices) {
            val rawSessions = runCatching {
                dev.deviceCoordinator.getSleepSessionProvider(dev, db.daoSession)
                    .getSleepSessionsEndingIn(queryRange[0], queryRange[1])
            }.getOrDefault(emptyList())
            val sessions = if (day != null) {
                rawSessions.filter { VitaBridgeSleepDayAttribution.attributedDate(it, sleepMode, zone) == day }
            } else {
                rawSessions
            }
            if (sessions.isEmpty()) continue
            localSleep.addDeviceSessions(sessions, dev.aliasOrName, zone)

            var lightSec = 0L
            var deepSec = 0L
            var remSec = 0L
            var awakeSec = 0L
            var sessionSumSec = 0L
            for (session in sessions) {
                lightSec += session.lightSleepDuration
                deepSec += session.deepSleepDuration
                remSec += session.remSleepDuration
                awakeSec += session.awakeSleepDuration
                sessionSumSec += session.totalSleepDuration
            }
            val lightMin = lightSec / 60L
            val deepMin = deepSec / 60L
            val remMin = remSec / 60L
            val awakeMin = awakeSec / 60L
            val totalSleepMin = sessionSumSec / 60L
            if (totalSleepMin > 0L) {
                deviceStageArrays += longArrayOf(lightMin, deepMin, remMin, awakeMin)
                totalMinutesAcrossDevices += maxOf(lightMin + deepMin + remMin, totalSleepMin)
            }
            if (sessionSumSec > bestSessionTotalSec) {
                bestSessionTotalSec = sessionSumSec
                bestSessions = sessions
            }
        }

        if (deviceStageArrays.isEmpty()) return null

        // Match WidgetDataScope: average stage minutes across devices that recorded sleep.
        val avgStages = LongArray(4) { idx ->
            deviceStageArrays.map { it[idx] }.average().roundToInt().toLong()
        }
        val totalMin = (totalMinutesAcrossDevices.toDouble() / deviceStageArrays.size).roundToInt()

        var score = -1
        var latestScoreSample: SleepScoreSample? = null
        for (dev in sleepDevices) {
            if (!dev.deviceCoordinator.supportsSleepScore(dev)) continue
            val sample = runCatching {
                dev.deviceCoordinator.getSleepScoreProvider(dev, db.daoSession)?.getLatestSample(dayEndMs)
            }.getOrNull()?.takeIf { it.timestamp >= dayStartMs }
            if (sample != null && (latestScoreSample == null || sample.timestamp > latestScoreSample.timestamp)) {
                latestScoreSample = sample
            }
        }
        if (latestScoreSample != null) {
            score = latestScoreSample.sleepScore
        }

        var startMs: Long? = null
        var endMs: Long? = null
        var awakeCount = 0
        var mainTotalMin: Int? = null
        var mainDeepMin: Int? = null
        var mainLightMin: Int? = null
        var mainRemMin: Int? = null
        var mainAwakeMin: Int? = null
        var mainAwakeCount: Int? = null
        var stageSegments: List<TodaySnapshot.SleepStageSegment> = emptyList()

        val isNapOnly = bestSessions.isNotEmpty() && bestSessions.all {
            it.isNap || VitaBridgeSleepDayAttribution.isEveningNapForLocalDay(it, zone)
        }
        val mainSession = bestSessions.filterNot {
            it.isNap || VitaBridgeSleepDayAttribution.isEveningNapForLocalDay(it, zone)
        }.maxByOrNull { it.totalSleepDuration }
            ?: bestSessions.maxByOrNull { it.totalSleepDuration }
        if (mainSession != null) {
            startMs = mainSession.startTime
            endMs = mainSession.endTime
            awakeCount = bestSessions.sumOf { session ->
                session.stages.count { st -> st.kind == ActivityKind.AWAKE_SLEEP && st.duration > 0L }
            }
            val mDeep = (mainSession.deepSleepDuration / 60L).toInt()
            val mLight = (mainSession.lightSleepDuration / 60L).toInt()
            val mRem = (mainSession.remSleepDuration / 60L).toInt()
            val mAwake = (mainSession.awakeSleepDuration / 60L).toInt()
            val stageSum = mDeep + mLight + mRem
            val mTotal = maxOf(stageSum, (mainSession.totalSleepDuration / 60L).toInt())
            if (mTotal > 0) {
                mainTotalMin = mTotal
                mainDeepMin = mDeep
                mainLightMin = mLight
                mainRemMin = mRem
                mainAwakeMin = mAwake
                mainAwakeCount = mainSession.stages.count { st ->
                    st.kind == ActivityKind.AWAKE_SLEEP && st.duration > 0L
                }
            }
            stageSegments = mainSession.stages.mapNotNull { st ->
                val canonical = canonicalSleepStage(st.kind) ?: return@mapNotNull null
                if (st.endTime <= st.startTime) return@mapNotNull null
                TodaySnapshot.SleepStageSegment(
                    stage = canonical,
                    startEpochMs = st.startTime,
                    endEpochMs = st.endTime,
                )
            }
        }

        // Fallback to hypnogram stretches for activity-sample-only devices.
        if (startMs == null || endMs == null) {
            runCatching {
                val from = range[0]
                val to = range[1] - 1
                val nights = sleepDevices.map { dev ->
                    val provider = dev.deviceCoordinator.getSampleProvider(dev, db.daoSession)
                    provider?.getAllActivitySamples(from, to).orEmpty().mapNotNull { sample ->
                        sleepLane(sample.kind)?.let { sample.timestamp.toLong() to it }
                    }
                }
                val night = nights.maxByOrNull { it.size }.orEmpty()
                val asleep = night.filter { it.second != SLEEP_LANE_AWAKE }
                if (asleep.isNotEmpty()) {
                    val first = asleep.minOf { it.first }
                    val last = asleep.maxOf { it.first }
                    val stretches = WidgetHistory.laneStretches(
                        night.filter { it.first in first..last },
                        SLEEP_SAMPLE_SECONDS,
                        SLEEP_MAX_GAP_SECONDS,
                    )
                    if (stretches.isNotEmpty()) {
                        startMs = stretches.first().start * 1000L
                        endMs = stretches.last().end * 1000L
                        if (awakeCount == 0) {
                            awakeCount = stretches.count { it.lane == SLEEP_LANE_AWAKE }
                        }
                        if (stageSegments.isEmpty()) {
                            stageSegments = stretches.mapNotNull { stretch ->
                                val stStart = stretch.start * 1000L
                                val stEnd = stretch.end * 1000L
                                if (stEnd <= stStart) return@mapNotNull null
                                val label = when (stretch.lane) {
                                    SLEEP_LANE_AWAKE -> "awake"
                                    1 -> "rem"
                                    2 -> "light"
                                    3 -> "deep"
                                    else -> return@mapNotNull null
                                }
                                TodaySnapshot.SleepStageSegment(label, stStart, stEnd)
                            }
                        }
                    }
                }
            }
        }

        return TodaySnapshot.SleepData(
            totalMinutes = totalMin,
            score = score,
            deepMinutes = avgStages[1].toInt(),
            lightMinutes = avgStages[0].toInt(),
            remMinutes = avgStages[2].toInt(),
            awakeMinutes = avgStages[3].toInt(),
            startEpochMs = startMs,
            endEpochMs = endMs,
            awakeCount = awakeCount,
            stages = stageSegments,
            mainTotalMinutes = mainTotalMin,
            mainDeepMinutes = mainDeepMin,
            mainLightMinutes = mainLightMin,
            mainRemMinutes = mainRemMin,
            mainAwakeMinutes = mainAwakeMin,
            mainAwakeCount = mainAwakeCount,
            isNapOnly = isNapOnly,
        )
    }

    private fun canonicalSleepStage(kind: ActivityKind): String? = when (kind) {
        ActivityKind.DEEP_SLEEP -> "deep"
        ActivityKind.LIGHT_SLEEP -> "light"
        ActivityKind.REM_SLEEP -> "rem"
        ActivityKind.AWAKE_SLEEP -> "awake"
        ActivityKind.SLEEP_ANY -> "sleeping"
        else -> null
    }

    private fun sleepLane(kind: ActivityKind): Int? = when (kind) {
        ActivityKind.AWAKE_SLEEP -> SLEEP_LANE_AWAKE
        ActivityKind.REM_SLEEP -> 1
        ActivityKind.LIGHT_SLEEP, ActivityKind.SLEEP_ANY -> 2
        ActivityKind.DEEP_SLEEP -> 3
        else -> null
    }

    private fun computeHrv(
        devices: List<GBDevice>,
        db: DBHandler,
        dayStartMs: Long,
        dayEndMs: Long,
    ): TodaySnapshot.HrvData? {
        var latest: HrvSummarySample? = null
        var latestDevice: GBDevice? = null
        val readingsByDevice = LinkedHashMap<GBDevice, Pair<Long, MutableList<Double>>>()
        for (dev in devices) {
            val coordinator = dev.deviceCoordinator
            if (coordinator.supportsHrvMeasurement(dev)) {
                val summaryProvider = runCatching {
                    coordinator.getHrvSummarySampleProvider(dev, db.daoSession)
                }.getOrNull()
                val summaries = runCatching {
                    summaryProvider?.getAllSamples(dayStartMs, dayEndMs)
                }.getOrNull().orEmpty()
                for (candidate in summaries) {
                    val w = candidate.weeklyAverage ?: 0
                    val ln = candidate.lastNightAverage ?: 0
                    if (w !in 1..200 && ln !in 1..200) continue
                    if (latest == null || candidate.timestamp >= latest.timestamp) {
                        latest = candidate
                        latestDevice = dev
                    }
                }
            }
            val valueProvider = runCatching {
                coordinator.getHrvValueSampleProvider(dev, db.daoSession)
            }.getOrNull()
            val readings = runCatching {
                valueProvider?.getAllSamples(dayStartMs, dayEndMs)
            }.getOrNull().orEmpty()
            var maxTs = Long.MIN_VALUE
            val valid = mutableListOf<Double>()
            for (sample in readings) {
                val v = sample.value.toDouble()
                // Match HrvSyncer (1..200 ms) so firmware sentinel values cannot skew the mean.
                if (v.isFinite() && v in 1.0..200.0) {
                    valid.add(v)
                    if (sample.timestamp > maxTs) maxTs = sample.timestamp
                }
            }
            if (valid.isNotEmpty()) {
                readingsByDevice[dev] = maxTs to valid
            }
        }
        val weekly = latest?.weeklyAverage?.takeIf { it in 1..200 } ?: 0
        val summaryLastNight = latest?.lastNightAverage?.takeIf { it in 1..200 } ?: 0
        val preferredReadings = latestDevice?.let { readingsByDevice[it]?.second }
            ?: readingsByDevice.values.maxByOrNull { it.first }?.second
            ?: emptyList()
        val lastNight = when {
            summaryLastNight > 0 -> summaryLastNight
            preferredReadings.isNotEmpty() -> preferredReadings.average().roundToInt()
            else -> 0
        }
        if (weekly <= 0 && lastNight <= 0) return null
        return TodaySnapshot.HrvData(
            weeklyAverage = weekly,
            lastNight = lastNight,
        )
    }

    private fun computeStressInDb(
        devices: List<GBDevice>,
        db: DBHandler,
        dayStartMs: Long,
        dayEndMs: Long,
        hoursStarted: Int,
    ): CoreStress? {
        val stressDevices = devices.filter { it.deviceCoordinator.supportsStressMeasurement(it) }
        if (stressDevices.isEmpty()) return null

        var stressDevice: GBDevice? = null
        var averageStress = -1.0
        var minStress = Int.MAX_VALUE
        var maxStress = 0
        val totalTime = IntArray(StressFragment.StressType.entries.size)

        for (dev in stressDevices) {
            val samples = runCatching {
                dev.deviceCoordinator.getStressSampleProvider(dev, db.daoSession)
                    ?.getAllSamples(dayStartMs, dayEndMs)
            }.getOrNull()
            if (samples.isNullOrEmpty()) continue
            val valid = samples.filter { it.stress > 0 }
            if (valid.isEmpty()) continue

            stressDevice = dev
            val stressRanges = dev.deviceCoordinator.stressRanges
            for (sample in samples) {
                val stressType = StressFragment.StressType.fromStress(sample.stress, stressRanges)
                if (stressType != StressFragment.StressType.UNKNOWN) {
                    totalTime[stressType.ordinal - 1] += 60
                }
            }
            averageStress = valid.sumOf { it.stress }.toDouble() / valid.size
            minStress = valid.minOf { it.stress }
            maxStress = valid.maxOf { it.stress }
        }

        val device = stressDevice ?: return null
        val data = StressData(
            value = averageStress.roundToInt(),
            ranges = device.deviceCoordinator.stressRanges,
            totalTime = totalTime,
            hourly = null,
            hoursStarted = hoursStarted,
            quarters = null,
            latestSeconds = null,
        )
        return CoreStress(
            data = data,
            min = if (minStress == Int.MAX_VALUE) data.value else minStress,
            max = if (maxStress <= 0) data.value else maxStress,
        )
    }

    private fun computeSpo2(
        devices: List<GBDevice>,
        db: DBHandler,
        dayStartMs: Long,
        dayEndMs: Long,
    ): TodaySnapshot.Spo2Data? {
        val spo2Devices = devices.filter { it.deviceCoordinator.supportsSpo2(it) }
        if (spo2Devices.isEmpty()) return null

        var latestSpo2 = 0
        var latestTs = 0L
        var lowest = Int.MAX_VALUE

        for (dev in spo2Devices) {
            val provider = dev.deviceCoordinator.getSpo2SampleProvider(dev, db.daoSession) ?: continue
            val samples = runCatching { provider.getAllSamples(dayStartMs, dayEndMs) }.getOrNull().orEmpty()
            for (sample in samples) {
                val v = sample.spo2
                if (v <= 0) continue
                if (v < lowest) lowest = v
                if (sample.timestamp >= latestTs) {
                    latestTs = sample.timestamp
                    latestSpo2 = v
                }
            }
        }
        if (latestSpo2 <= 0) return null
        return TodaySnapshot.Spo2Data(
            latest = latestSpo2,
            lowest = if (lowest == Int.MAX_VALUE) 0 else lowest,
        )
    }

    /**
     * Loads weight in a single query window covering 90d latest + 14d stabilizer lookback + 30d sparkline.
     */
    private fun computeWeight(
        context: Context,
        devices: List<GBDevice>,
        db: DBHandler?,
        historyDb: VitaBridgeImportedHistoryDb,
        hasImported: Boolean,
        day: LocalDate,
        zone: ZoneId,
        dayStartSec: Long,
        dayEndMs: Long,
    ): TodaySnapshot.WeightData? {
        val weightDevices = devices.filter { dev ->
            runCatching {
                dev.deviceCoordinator.supportsWeightMeasurement(dev) ||
                    dev.deviceCoordinator.getDeviceKind(dev) == DeviceCoordinator.DeviceKind.SCALE
            }.getOrDefault(false)
        }
        val hasHardwareDevices = db != null && weightDevices.isNotEmpty()
        if (!hasHardwareDevices && !hasImported) return null

        val lookbackDays = WEIGHT_LOOKBACK_DAYS + 14L
        val fromAllMs = day.minusDays(lookbackDays).atStartOfDay(zone).toEpochSecond() * 1000L
        val latestCutoffMs = day.minusDays(WEIGHT_LOOKBACK_DAYS).atStartOfDay(zone).toEpochSecond() * 1000L
        val historyFromMs = day.minusDays(WEIGHT_HISTORY_DAYS - 1L).atStartOfDay(zone).toEpochSecond() * 1000L
        val recent7dFromMs = (dayStartSec - 7L * 86_400L) * 1000L

        val hwSamples = mutableListOf<WeightSample>()
        if (db != null && weightDevices.isNotEmpty()) {
            for (dev in weightDevices) {
                val provider = dev.deviceCoordinator.getWeightSampleProvider(dev, db.daoSession) ?: continue
                val list = runCatching { provider.getAllSamples(fromAllMs, dayEndMs) }.getOrNull().orEmpty()
                for (s in list) {
                    if (s.weightKg > 0f && !VitaBridgeBodyFatFallback.isDeleted(context, s.timestamp, s.weightKg)) {
                        hwSamples += s
                    }
                }
            }
            hwSamples.sortBy { it.timestamp }
        }

        val importedWeights = if (hasImported) {
            runCatching { historyDb.queryWeights(fromAllMs, dayEndMs) }.getOrDefault(emptyList())
                .filter { it.weightKg > 0f && !VitaBridgeBodyFatFallback.isDeleted(context, it.timestampMs, it.weightKg) }
        } else {
            emptyList()
        }

        val merged = VitaBridgeImportedHistoryArbiter.mergeWeights(
            hardwareWeights = hwSamples,
            hardwareTimestampOf = { it.timestamp },
            importedRecords = importedWeights,
        )
        if (merged.isEmpty()) return null

        fun weightKgOf(item: VitaBridgeImportedHistoryArbiter.ArbitratedWeight<WeightSample>): Float = when (item) {
            is VitaBridgeImportedHistoryArbiter.ArbitratedWeight.Hardware -> item.value.weightKg
            is VitaBridgeImportedHistoryArbiter.ArbitratedWeight.Imported -> item.record.weightKg
        }

        val latest = merged.lastOrNull { it.timestampMs >= latestCutoffMs } ?: return null
        val kg = weightKgOf(latest).takeIf { it in 30f..250f } ?: return null

        val history30d = merged.filter { it.timestampMs >= historyFromMs }
        val sparkPoints = history30d.map(::weightKgOf)
        val recent7d = history30d.filter { it.timestampMs >= recent7dFromMs }.map(::weightKgOf)
        val delta7d = if (recent7d.size >= 2) recent7d.last() - recent7d.first() else null

        var bodyFat: Float? = null
        var muscle: Float? = null
        when (latest) {
            is VitaBridgeImportedHistoryArbiter.ArbitratedWeight.Hardware -> {
                if (db != null) {
                    runCatching {
                        val session = db.daoSession
                        val hwLatest = latest.value
                        val stabFromMs = hwLatest.timestamp - VitaBridgeBodyFatStabilizer.LOOKBACK_WINDOW_MS
                        // Stabilizer strictly sees ONLY local hardware samples (never imported records).
                        val contextSamples = hwSamples.filter { it.timestamp in stabFromMs..hwLatest.timestamp }
                        val stabilized = VitaBridgeBodyFatStabilizer.stabilizeSamples(session, contextSamples)
                        val effective = stabilized.lastOrNull { it.timestampMs == hwLatest.timestamp }?.effectiveComposition
                        bodyFat = effective?.bodyFatPercent?.takeIf { it in 4f..60f }
                        muscle = effective?.muscleMassKg?.takeIf { it > 0f }
                        if (bodyFat == null) {
                            val comp = BodyCompositionEstimates.composition(session, hwLatest)
                            bodyFat = comp?.bodyFatPercent?.takeIf { it in 4f..60f }
                            muscle = comp?.muscleMassKg?.takeIf { it > 0f }
                        }
                    }
                }
            }
            is VitaBridgeImportedHistoryArbiter.ArbitratedWeight.Imported -> {
                bodyFat = latest.record.bodyFatPct?.takeIf { it in 4f..60f }
                muscle = latest.record.muscleMassKg?.takeIf { it > 0f }
            }
        }

        return TodaySnapshot.WeightData(
            weightKg = kg,
            bodyFatPercent = bodyFat,
            muscleMassKg = muscle,
            timestampMs = latest.timestampMs,
            delta7dKg = delta7d,
            sparkPoints = sparkPoints,
        )
    }

    private fun mapWorkout(context: Context, w: UnifiedWorkout): TodaySnapshot.WorkoutData {
        val start = Instant.ofEpochMilli(w.startTimeMs).atZone(ZoneId.systemDefault())
        val time = String.format(java.util.Locale.US, "%02d:%02d", start.hour, start.minute)
        val parts = mutableListOf(time, context.getString(R.string.vb_r2_tdy_unit_min_value, w.durationMinutes))
        w.avgHeartRate?.takeIf { it > 0 }?.let { parts.add(context.getString(R.string.vb_r2_tdy_workout_avg_hr, it)) }
        w.distanceMeters?.takeIf { it > 0.0 }?.let { parts.add(String.format(java.util.Locale.US, "%.1f km", it / 1000.0)) }
        return TodaySnapshot.WorkoutData(
            raw = w,
            title = w.title,
            meta = parts.joinToString(" · "),
            calories = w.activeCaloriesKcal?.takeIf { it > 0 },
            source = w.sourceLabel,
            isStrength = w.category == WorkoutCategory.STRENGTH,
        )
    }

    internal fun hasDayActivity(
        isToday: Boolean,
        day: LocalDate,
        zone: ZoneId,
        hasWorkouts: Boolean,
        hasHr: Boolean,
        hasSleep: Boolean,
        hasHrv: Boolean,
        hasSteps: Boolean,
        hasDistance: Boolean,
        hasActiveTime: Boolean,
        hasStress: Boolean,
        hasSpo2: Boolean,
        weightTimestampMs: Long?,
    ): Boolean = isToday ||
        hasWorkouts ||
        hasHr ||
        hasSleep ||
        hasHrv ||
        hasSteps ||
        hasDistance ||
        hasActiveTime ||
        hasStress ||
        hasSpo2 ||
        (weightTimestampMs != null && Instant.ofEpochMilli(weightTimestampMs).atZone(zone).toLocalDate() == day)

    internal fun resolveAvailableIds(
        isToday: Boolean,
        hasDayActivity: Boolean,
        hasKcal: Boolean,
        hasHr: Boolean,
        hasSleep: Boolean,
        hasHrv: Boolean,
        hasSteps: Boolean,
        hasDistance: Boolean,
        hasActiveTime: Boolean,
        hasStress: Boolean,
        hasSpo2: Boolean,
        hasWeight: Boolean,
        hasWorkout: Boolean,
        hasGoals: Boolean,
    ): Set<TodayCardId> = buildSet {
        if (hasKcal && hasDayActivity) add(TodayCardId.KCAL)
        if (hasHr) add(TodayCardId.HR)
        if (hasSleep) add(TodayCardId.SLEEP)
        if (hasHrv) add(TodayCardId.HRV)
        if (hasSteps) add(TodayCardId.STEPS)
        if (hasDistance) add(TodayCardId.DISTANCE)
        if (hasActiveTime) add(TodayCardId.ACTIVE_TIME)
        if (hasStress) add(TodayCardId.STRESS)
        if (hasSpo2) add(TodayCardId.SPO2)
        if (hasWeight && (isToday || hasDayActivity)) add(TodayCardId.WEIGHT)
        if (hasWorkout) add(TodayCardId.WORKOUT)
        if (hasGoals) add(TodayCardId.GOALS)
    }

    /**
     * Builds GoalsData directly from already-computed daily metrics (no duplicate DB queries).
     * Only inspects prior days inside the same DB session when [day] itself met all goals.
     */
    private fun computeGoals(
        context: Context,
        devices: List<GBDevice>,
        db: DBHandler?,
        historyDb: VitaBridgeImportedHistoryDb,
        hasImported: Boolean,
        user: ActivityUser,
        steps: TodaySnapshot.StepsData?,
        distance: TodaySnapshot.DistanceData?,
        activeTime: TodaySnapshot.ActiveTimeData?,
        sleep: TodaySnapshot.SleepData?,
        day: LocalDate,
        zone: ZoneId,
    ): TodaySnapshot.GoalsData? {
        val supportsSteps = devices.any { it.deviceCoordinator.supportsStepCounter(it) }
        val supportsSleep = devices.any { it.deviceCoordinator.supportsSleepMeasurement(it) }
        val effectiveSupportsSteps = supportsSteps || steps != null || distance != null || activeTime != null
        val effectiveSupportsSleep = supportsSleep || sleep != null
        return buildGoalsData(
            supportsSteps = effectiveSupportsSteps,
            supportsSleep = effectiveSupportsSleep,
            stepsGoal = user.stepsGoal,
            distanceGoalMeters = user.distanceGoalMeters,
            activeTimeGoalMinutes = user.activeTimeGoalMinutes,
            sleepGoalMinutes = user.sleepDurationGoal,
            steps = steps,
            distance = distance,
            activeTime = activeTime,
            sleep = sleep,
            context = context,
            computeStreak = {
                var streak = 1
                val stepDevices = devices.filter { it.deviceCoordinator.supportsStepCounter(it) }
                val sleepDevices = devices.filter { it.deviceCoordinator.supportsSleepMeasurement(it) }
                val activityAnalysis = ActivityAnalysis()
                val stepAnalysis = StepAnalysis()
                val importedActivities: Map<String, ImportedDailyActivityRecord>
                val importedSleeps: Map<String, List<ImportedSleepRecord>>
                if (hasImported) {
                    val lookbackFrom = day.minusDays(STREAK_LOOKBACK_DAYS - 1L).toString()
                    val lookbackTo = day.minusDays(1L).toString()
                    importedActivities = VitaBridgeImportedHistoryArbiter.selectDailyActivityFallback(
                        emptySet(),
                        runCatching { historyDb.queryDailyActivity(lookbackFrom, lookbackTo) }.getOrDefault(emptyList()),
                    )
                    importedSleeps = VitaBridgeImportedHistoryArbiter.selectSleepFallbackByDate(
                        emptySet(),
                        runCatching { historyDb.querySleep(lookbackFrom, lookbackTo) }.getOrDefault(emptyList()),
                    )
                } else {
                    importedActivities = emptyMap()
                    importedSleeps = emptyMap()
                }
                var cursor = day.minusDays(1)
                for (i in 1 until STREAK_LOOKBACK_DAYS) {
                    val met = didDayMeetAllGoalsInDb(
                        db = db,
                        day = cursor,
                        zone = zone,
                        user = user,
                        stepDevices = stepDevices,
                        sleepDevices = sleepDevices,
                        effectiveSupportsSteps = effectiveSupportsSteps,
                        effectiveSupportsSleep = effectiveSupportsSleep,
                        importedActivities = importedActivities,
                        importedSleeps = importedSleeps,
                        activityAnalysis = activityAnalysis,
                        stepAnalysis = stepAnalysis,
                    )
                    if (!met) break
                    streak++
                    cursor = cursor.minusDays(1)
                }
                streak
            },
        )
    }

    internal fun buildGoalsData(
        supportsSteps: Boolean,
        supportsSleep: Boolean,
        stepsGoal: Int,
        distanceGoalMeters: Int,
        activeTimeGoalMinutes: Int,
        sleepGoalMinutes: Int,
        steps: TodaySnapshot.StepsData?,
        distance: TodaySnapshot.DistanceData?,
        activeTime: TodaySnapshot.ActiveTimeData?,
        sleep: TodaySnapshot.SleepData?,
        context: Context? = null,
        computeStreak: () -> Int = { 0 },
    ): TodaySnapshot.GoalsData? {
        if (!supportsSteps && !supportsSleep) return null
        if (steps == null && distance == null && activeTime == null && sleep == null) return null

        val E = VitaBridgeTodayLayoutEngine
        val todayChecks = mutableListOf<Boolean>()
        val goalItems = buildList {
            if (supportsSteps && stepsGoal > 0) {
                val total = steps?.total ?: 0
                add(
                    TodaySnapshot.GoalRowItem(
                        label = context?.getString(R.string.vb_r2_tdy_goal_steps) ?: "步数",
                        valueText = E.formatCount(total),
                        targetText = "/${E.formatCount(stepsGoal)}",
                        fraction = (total.toFloat() / stepsGoal.toFloat()).coerceIn(0f, 1.5f),
                        colorRes = R.color.vb_leaf,
                    )
                )
                todayChecks += total >= stepsGoal
            }
            if (supportsSteps && distanceGoalMeters > 0) {
                val meters = distance?.meters ?: 0f
                add(
                    TodaySnapshot.GoalRowItem(
                        label = context?.getString(R.string.vb_r2_tdy_goal_distance) ?: "距离",
                        valueText = E.formatDecimal(meters / 1000f),
                        targetText = "/${E.formatDecimal(distanceGoalMeters / 1000f)} km",
                        fraction = (meters / distanceGoalMeters.toFloat()).coerceIn(0f, 1.5f),
                        colorRes = R.color.vb_distance,
                    )
                )
                todayChecks += meters >= distanceGoalMeters
            }
            if (supportsSteps && activeTimeGoalMinutes > 0) {
                val minutes = activeTime?.minutes ?: 0
                add(
                    TodaySnapshot.GoalRowItem(
                        label = context?.getString(R.string.vb_r2_tdy_goal_active) ?: "活动",
                        valueText = "$minutes",
                        targetText = context?.getString(R.string.vb_r2_tdy_goal_active_target, activeTimeGoalMinutes)
                            ?: "/$activeTimeGoalMinutes 分",
                        fraction = (minutes.toFloat() / activeTimeGoalMinutes.toFloat()).coerceIn(0f, 1.5f),
                        colorRes = R.color.vb_violet,
                    )
                )
                todayChecks += minutes >= activeTimeGoalMinutes
            }
            if (supportsSleep && sleepGoalMinutes > 0) {
                val totalMinutes = sleep?.totalMinutes ?: 0
                val curH = totalMinutes / 60
                val curM = totalMinutes % 60
                val goalH = sleepGoalMinutes / 60
                val goalM = sleepGoalMinutes % 60
                add(
                    TodaySnapshot.GoalRowItem(
                        label = context?.getString(R.string.vb_r2_tdy_goal_sleep) ?: "睡眠",
                        valueText = String.format(java.util.Locale.US, "%d:%02d", curH, curM),
                        targetText = String.format(java.util.Locale.US, "/%d:%02d", goalH, goalM),
                        fraction = (totalMinutes.toFloat() / sleepGoalMinutes.toFloat()).coerceIn(0f, 1.5f),
                        colorRes = R.color.vb_sky,
                    )
                )
                todayChecks += totalMinutes >= sleepGoalMinutes
            }
        }
        if (goalItems.isEmpty()) return null

        val streak = if (todayChecks.isNotEmpty() && todayChecks.all { it }) computeStreak() else 0
        val effectiveMet = goalItems.count { it.fraction >= 1f }
        return TodaySnapshot.GoalsData(
            items = goalItems,
            progress = goalItems.map { it.fraction },
            metCount = effectiveMet,
            totalCount = goalItems.size,
            streakDays = streak,
        )
    }

    internal fun didDayMeetAllGoals(
        hasStepDevice: Boolean,
        hasSleepDevice: Boolean,
        stepsGoal: Int,
        distanceGoalMeters: Int,
        activeTimeGoalMinutes: Int,
        sleepDurationGoal: Int,
        totalSteps: Long,
        totalDistanceCm: Long,
        totalActiveMin: Long,
        sleepMin: Int,
    ): Boolean {
        val checks = buildList {
            if (hasStepDevice) {
                if (stepsGoal > 0) add(totalSteps >= stepsGoal)
                val distM = totalDistanceCm * 0.01f
                if (distanceGoalMeters > 0) add(distM >= distanceGoalMeters)
                if (activeTimeGoalMinutes > 0) add(totalActiveMin >= activeTimeGoalMinutes)
            }
            if (hasSleepDevice && sleepDurationGoal > 0) add(sleepMin >= sleepDurationGoal)
        }
        return checks.isNotEmpty() && checks.all { it }
    }

    private fun didDayMeetAllGoalsInDb(
        db: DBHandler?,
        day: LocalDate,
        zone: ZoneId,
        user: ActivityUser,
        stepDevices: List<GBDevice>,
        sleepDevices: List<GBDevice>,
        effectiveSupportsSteps: Boolean,
        effectiveSupportsSleep: Boolean,
        importedActivities: Map<String, ImportedDailyActivityRecord>,
        importedSleeps: Map<String, List<ImportedSleepRecord>>,
        activityAnalysis: ActivityAnalysis,
        stepAnalysis: StepAnalysis,
    ): Boolean {
        val startSec = day.atStartOfDay(zone).toEpochSecond().toInt()
        val endSec = (day.plusDays(1).atStartOfDay(zone).toEpochSecond() - 1L).toInt()
        val dayStr = day.toString()

        var totalSteps = 0L
        var totalDistanceCm = 0L
        var totalActiveMin = 0L
        val stepLengthCm = user.stepLengthCm

        if (db != null) {
            val dao = db.daoSession
            for (dev in stepDevices) {
                val samples = runCatching {
                    dev.deviceCoordinator.getSampleProvider(dev, dao)?.getAllActivitySamples(startSec, endSec)
                }.getOrNull().orEmpty()
                if (samples.isEmpty()) continue
                runCatching {
                    val amounts = activityAnalysis.calculateActivityAmounts(samples)
                    var ds = 0L
                    var dd = 0L
                    for (a in amounts.amounts) {
                        ds += a.totalSteps
                        dd += a.totalDistance
                    }
                    totalSteps += ds
                    totalDistanceCm += if (ds > 0L && dd > 0L) dd else ds * stepLengthCm
                }
                runCatching {
                    val sessions = stepAnalysis.calculateStepSessions(samples, emptyList())
                    val summary = stepAnalysis.calculateSummary(sessions, sessions.isEmpty())
                    totalActiveMin += (summary.endTime.time - summary.startTime.time) / 1000L / 60L
                }
            }
        }

        if (totalSteps <= 0L) {
            val impAct = importedActivities[dayStr]
            if (impAct != null && impAct.steps > 0) {
                totalSteps = impAct.steps.toLong()
                totalDistanceCm = impAct.distanceMeters?.takeIf { it > 0 }?.let { it * 100L }
                    ?: (totalSteps * stepLengthCm)
                totalActiveMin = (impAct.activeMinutes?.takeIf { it > 0 } ?: 0).toLong()
            }
        }

        var sleepMin = 0
        if (db != null && sleepDevices.isNotEmpty()) {
            val dao = db.daoSession
            val cal = GregorianCalendar.getInstance()
            cal.timeInMillis = day.atTime(LocalTime.MAX).atZone(zone).toInstant().toEpochMilli()
            val range = SleepRangeUtils.getSleepRange(cal)
            val totals = sleepDevices.mapNotNull { dev ->
                val sessions = runCatching {
                    dev.deviceCoordinator.getSleepSessionProvider(dev, dao)
                        .getSleepSessionsEndingIn(range[0], range[1])
                }.getOrDefault(emptyList())
                val stageMin = sessions.sumOf { (it.lightSleepDuration + it.deepSleepDuration + it.remSleepDuration) / 60L }
                val totalMin = sessions.sumOf { it.totalSleepDuration } / 60L
                val min = maxOf(stageMin, totalMin)
                min.takeIf { it > 0L }
            }
            if (totals.isNotEmpty()) {
                sleepMin = totals.average().roundToInt()
            }
        }

        if (sleepMin <= 0) {
            val impSleep = importedSleeps[dayStr].orEmpty()
            if (impSleep.isNotEmpty()) {
                sleepMin = impSleep.sumOf { maxOf(it.deepMinutes + it.lightMinutes + it.remMinutes, it.totalMinutes) }
            }
        }

        return didDayMeetAllGoals(
            hasStepDevice = effectiveSupportsSteps,
            hasSleepDevice = effectiveSupportsSleep,
            stepsGoal = user.stepsGoal,
            distanceGoalMeters = user.distanceGoalMeters,
            activeTimeGoalMinutes = user.activeTimeGoalMinutes,
            sleepDurationGoal = user.sleepDurationGoal,
            totalSteps = totalSteps,
            totalDistanceCm = totalDistanceCm,
            totalActiveMin = totalActiveMin,
            sleepMin = sleepMin,
        )
    }
}

/** True when at least one paired device can weigh the user (scale kind or weight provider). */
fun hasScaleDevice(): Boolean = GBApplication.app().deviceManager.devices.any { dev ->
    runCatching {
        dev.deviceCoordinator.getDeviceKind(dev) == DeviceCoordinator.DeviceKind.SCALE ||
            dev.deviceCoordinator.supportsWeightMeasurement(dev)
    }.getOrDefault(false)
}

/** True when a strength session was recorded in the recent past (10 days). */
suspend fun hasRecentStrengthWorkout(context: Context): Boolean = withContext(Dispatchers.IO) {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    runCatching {
        VitaBridgeWorkoutAssembler.loadUnifiedWorkouts(
            context = context,
            zoneId = zone,
            weekReferenceDate = today,
        ).workouts.any {
            it.category == WorkoutCategory.STRENGTH &&
                it.startTimeMs >= today.minusDays(10).atStartOfDay(zone).toInstant().toEpochMilli()
        }
    }.getOrDefault(false)
}
