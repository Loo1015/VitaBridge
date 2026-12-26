package nodomain.freeyourgadget.gadgetbridge.vitabridge

import android.content.Context
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.HeartRateUtils
import nodomain.freeyourgadget.gadgetbridge.activities.charts.ActivityAnalysis
import nodomain.freeyourgadget.gadgetbridge.activities.charts.StepAnalysis
import nodomain.freeyourgadget.gadgetbridge.activities.charts.StressFragment.StressType
import nodomain.freeyourgadget.gadgetbridge.activities.charts.spec.ChartPoint
import nodomain.freeyourgadget.gadgetbridge.database.DBHandler
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.model.HrvSummarySample
import nodomain.freeyourgadget.gadgetbridge.model.HrvValueSample
import nodomain.freeyourgadget.gadgetbridge.model.SleepSession
import nodomain.freeyourgadget.gadgetbridge.model.SleepStage
import nodomain.freeyourgadget.gadgetbridge.util.SleepRangeUtils
import nodomain.freeyourgadget.gadgetbridge.util.TimeWeightedAverageAccumulator
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectClientProvider
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeMetricDetailAggregator as Aggregate
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ImportedSleepRecord
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ImportedSleepStage
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ImportedVitalMetric
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.VitaBridgeImportedHistoryArbiter
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.VitaBridgeImportedHistoryDb
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeStatusLampView.Kind
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayCardId
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodaySnapshotLoader
import nodomain.freeyourgadget.gadgetbridge.widgets.WidgetHistory
import org.slf4j.LoggerFactory
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.Month
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

object VitaBridgeMetricDetailRepository {
    private const val CACHE_SIZE = 24
    private const val NO_DATA = "暂无记录"
    private const val POINT_LIMIT = 80
    private val log = LoggerFactory.getLogger(VitaBridgeMetricDetailRepository::class.java)
    private val hours = listOf("00", "06", "12", "18", "24")
    private val weekdays = listOf("周一", "周二", "周三", "周四", "周五", "周六", "周日")
    private val goalLabels = listOf("步数", "距离", "活动", "睡眠")
    private val clockFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
    private val defaultStressRanges = intArrayOf(0, 40, 60, 80)

    internal data class CacheKey(
        val card: TodayCardId,
        val day: LocalDate,
        val range: MetricDetailRange,
        val today: LocalDate,
        val localeTag: String,
        val targetsFingerprint: String,
    )
    private val cache = LinkedHashMap<CacheKey, MetricDetailPayload>(CACHE_SIZE, 0.75f, true)
    private var generation = 0L

    /** Optional debug-only preview data injector; always null in release builds. */
    @Volatile
    internal var debugRecordsInjector: ((TodayCardId, Bounds, Targets, Records) -> Unit)? = null

    internal fun buildTargetsFingerprint(
        deviceAddresses: List<String>,
        stepsGoal: Int,
        distanceGoalMeters: Int,
        activeTimeGoalMinutes: Int,
        sleepDurationGoal: Int,
        stepLengthCm: Int,
        importedHistoryVersion: Long = 0L,
    ): String = "${deviceAddresses.joinToString(",")}|$stepsGoal|$distanceGoalMeters|" +
        "$activeTimeGoalMinutes|$sleepDurationGoal|$stepLengthCm|$importedHistoryVersion"

    private fun currentTargetsFingerprint(
        context: Context? = null,
        devices: List<GBDevice> = GBApplication.app().deviceManager.devices,
        user: ActivityUser = ActivityUser(),
    ): String {
        val resolvedCtx = context ?: runCatching { GBApplication.getContext() }.getOrNull()
        val importedVersion = resolvedCtx?.let {
            runCatching { VitaBridgeImportedHistoryDb.getInstance(it).dataVersion() }.getOrDefault(0L)
        } ?: 0L
        return buildTargetsFingerprint(
            deviceAddresses = devices.map { it.address },
            stepsGoal = user.stepsGoal,
            distanceGoalMeters = user.distanceGoalMeters,
            activeTimeGoalMinutes = user.activeTimeGoalMinutes,
            sleepDurationGoal = user.sleepDurationGoal,
            stepLengthCm = user.stepLengthCm,
            importedHistoryVersion = importedVersion,
        )
    }

    internal fun buildCacheKey(
        cardId: TodayCardId,
        selectedDate: LocalDate,
        range: MetricDetailRange,
        today: LocalDate,
        localeTag: String,
        targetsFingerprint: String,
    ): CacheKey = CacheKey(
        card = cardId,
        day = minOf(selectedDate, today),
        range = range,
        today = today,
        localeTag = localeTag,
        targetsFingerprint = targetsFingerprint,
    )

    fun invalidateCache() = synchronized(cache) {
        generation++
        cache.clear()
    }

    @JvmOverloads
    fun peekCached(
        cardId: TodayCardId,
        selectedDate: LocalDate,
        range: MetricDetailRange,
        context: Context? = null,
    ): MetricDetailPayload? {
        val today = LocalDate.now()
        val key = buildCacheKey(
            cardId = cardId,
            selectedDate = selectedDate,
            range = range,
            today = today,
            localeTag = VitaBridgeTodaySnapshotLoader.effectiveLocaleTag(context),
            targetsFingerprint = currentTargetsFingerprint(context = context),
        )
        return synchronized(cache) { cache[key] }
    }

    suspend fun load(
        context: Context,
        cardId: TodayCardId,
        selectedDate: LocalDate,
        range: MetricDetailRange,
        forceRefresh: Boolean = false,
    ): MetricDetailPayload {
        val localizedCtx = VitaBridgeTodaySnapshotLoader.localizedAppContext(context)
        val localeTag = VitaBridgeTodaySnapshotLoader.effectiveLocaleTag(context)
        return withContext(Dispatchers.IO) {
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now(zone)
            val day = minOf(selectedDate, today)
            val devices = GBApplication.app().deviceManager.devices
            val user = ActivityUser()
            val targetsFingerprint = currentTargetsFingerprint(
                context = localizedCtx,
                devices = devices,
                user = user,
            )
            val key = buildCacheKey(cardId, day, range, today, localeTag, targetsFingerprint)
            val loadGeneration = synchronized(cache) {
                if (!forceRefresh) cache[key]?.let { return@withContext it }
                if (forceRefresh) {
                    generation++
                    cache.remove(key)
                }
                generation
            }
            val window = periodWindow(day, today, range)
            val first = minOf(window.start, day.minusDays(if (cardId == TodayCardId.HRV) 6 else 1))
            val bounds = Bounds(first, window.endInclusive, day, zone)
            val targets = Targets(
                steps = user.stepsGoal,
                km = user.distanceGoalMeters / 1000f,
                active = user.activeTimeGoalMinutes,
                sleep = user.sleepDurationGoal,
                stepLengthCm = user.stepLengthCm,
                supportsSteps = devices.any { dev -> dev.deviceCoordinator.supportsStepCounter(dev) },
                supportsSleep = devices.any { dev -> dev.deviceCoordinator.supportsSleepMeasurement(dev) },
            )
            val records = Records()
            if (devices.isNotEmpty() && upstreamRouteFor(cardId) != null) {
                readProvider("detail") {
                    GBApplication.acquireDbReadOnly().use { db ->
                        when (cardId) {
                            TodayCardId.STEPS, TodayCardId.DISTANCE, TodayCardId.ACTIVE_TIME, TodayCardId.GOALS ->
                                loadMovement(db, devices, bounds, targets, records, cardId == TodayCardId.ACTIVE_TIME)
                            TodayCardId.HR -> loadHeartRate(db, devices, bounds, records)
                            TodayCardId.HRV -> loadHrv(db, devices, bounds, records)
                            TodayCardId.STRESS, TodayCardId.SPO2 -> loadVitals(db, devices, bounds, records, cardId)
                            else -> Unit
                        }
                        if (cardId == TodayCardId.SLEEP || cardId == TodayCardId.GOALS) {
                            loadSleep(db, devices, bounds, records, cardId == TodayCardId.SLEEP)
                        }
                    }
                }
            }
            if (upstreamRouteFor(cardId) != null) {
                val historyDb = VitaBridgeImportedHistoryDb.getInstance(localizedCtx)
                if (runCatching { historyDb.hasAnyData() }.getOrDefault(false)) {
                    readProvider("imported_history") {
                        loadImportedFallback(localizedCtx, historyDb, cardId, bounds, targets, records)
                    }
                }
            }
            debugRecordsInjector?.invoke(cardId, bounds, targets, records)
            if (cardId == TodayCardId.HR && (records.dayReadings.isNotEmpty() || records.vitals[bounds.day] != null)) {
                records.resting = VitaBridgeRestingHrEstimator.resolve(
                    records.resting,
                    { VitaBridgeRestingHrEstimator.readHealthConnect(localizedCtx, bounds.dayStart, bounds.dayEnd) },
                    records.dayReadings.map { it.value },
                ) ?: records.vitals[bounds.day]?.min
            }
            val naps = if (cardId == TodayCardId.SLEEP) {
                val mode = SleepRangeUtils.getMode()
                loadSleepNaps(
                    localizedCtx,
                    VitaBridgeSleepDayAttribution.queryWindowForDay(day, mode, bounds.zone),
                    records.localSleep,
                    day,
                    mode,
                    bounds.zone,
                )
            } else emptyList()
            val effectiveTargets = targets.copy(
                supportsSteps = targets.supportsSteps || records.movement.isNotEmpty(),
                supportsSleep = targets.supportsSleep || records.sleep.isNotEmpty(),
            )
            buildPayload(localizedCtx, cardId, range, bounds, window, effectiveTargets, records, naps).also { payload ->
                synchronized(cache) {
                    if (generation == loadGeneration) {
                        cache[key] = payload
                        if (cache.size > CACHE_SIZE) cache.remove(cache.keys.first())
                    }
                }
            }
        }
    }

    fun pageTitleFor(cardId: TodayCardId, context: Context? = null): String {
        val metric = label(cardId, context)
        return context?.getString(R.string.vb_r2_dtl_page_title_fmt, metric) ?: "${metric}详情"
    }

    fun upstreamRouteFor(cardId: TodayCardId): Pair<String, Int>? = when (cardId) {
        TodayCardId.HR -> "heartrate" to R.string.menuitem_hr
        TodayCardId.SLEEP -> "sleep" to R.string.menuitem_sleep
        TodayCardId.HRV -> "hrvstatus" to R.string.hrv
        TodayCardId.STEPS, TodayCardId.DISTANCE -> "stepsweek" to R.string.steps
        TodayCardId.ACTIVE_TIME -> "activity" to R.string.activity_list_summary_active_time
        TodayCardId.STRESS -> "stress" to R.string.menuitem_stress
        TodayCardId.SPO2 -> "spo2" to R.string.pref_header_spo2
        TodayCardId.GOALS -> "activity" to R.string.widget_goals_title
        else -> null
    }

    private fun label(cardId: TodayCardId, context: Context? = null): String = when (cardId) {
        TodayCardId.HR -> context?.getString(R.string.vb_r2_dtl_metric_hr) ?: "心率"
        TodayCardId.SLEEP -> context?.getString(R.string.vb_r2_dtl_metric_sleep) ?: "睡眠"
        TodayCardId.HRV -> "HRV"
        TodayCardId.STEPS -> context?.getString(R.string.vb_r2_dtl_metric_steps) ?: "步数"
        TodayCardId.DISTANCE -> context?.getString(R.string.vb_r2_dtl_metric_distance) ?: "距离"
        TodayCardId.ACTIVE_TIME -> context?.getString(R.string.vb_r2_dtl_metric_active_time) ?: "活动时间"
        TodayCardId.STRESS -> context?.getString(R.string.vb_r2_dtl_metric_stress) ?: "压力"
        TodayCardId.SPO2 -> context?.getString(R.string.vb_r2_dtl_metric_spo2) ?: "血氧"
        TodayCardId.GOALS -> context?.getString(R.string.vb_r2_dtl_metric_goals) ?: "目标"
        else -> context?.getString(R.string.vb_r2_dtl_metric_other) ?: "指标"
    }

    private fun noDataText(context: Context?): String =
        context?.getString(R.string.vb_r2_dtl_no_data) ?: NO_DATA

    private fun weekdayLabels(context: Context?): List<String> {
        val locale = context?.resources?.configuration?.locales?.get(0)
        if (locale == null || locale.language == "zh") return weekdays
        return DayOfWeek.entries.map { it.getDisplayName(TextStyle.SHORT, locale) }
    }

    private fun goalLabels(context: Context?): List<String> = if (context == null) {
        goalLabels
    } else {
        listOf(
            context.getString(R.string.vb_r2_dtl_metric_steps),
            context.getString(R.string.vb_r2_dtl_metric_distance),
            context.getString(R.string.vb_r2_dtl_goal_active),
            context.getString(R.string.vb_r2_dtl_metric_sleep),
        )
    }

    private fun monthLabel(context: Context, monthValue: Int): String {
        val locale = context.resources.configuration.locales[0]
        return if (locale.language == "zh") {
            "${monthValue}月"
        } else {
            Month.of(monthValue).getDisplayName(TextStyle.SHORT, locale)
        }
    }

    private fun color(cardId: TodayCardId): Int = when (cardId) {
        TodayCardId.HR -> R.color.vb_coral
        TodayCardId.SLEEP, TodayCardId.SPO2 -> R.color.vb_sky
        TodayCardId.HRV, TodayCardId.STRESS -> R.color.vb_leaf
        TodayCardId.DISTANCE -> R.color.vb_distance
        TodayCardId.ACTIVE_TIME -> R.color.vb_violet
        else -> R.color.vb_teal
    }

    internal fun periodWindow(day: LocalDate, today: LocalDate, range: MetricDetailRange): ClosedRange<LocalDate> {
        val selection = minOf(day, today)
        return when (range) {
            MetricDetailRange.WEEK, MetricDetailRange.MONTH -> {
                val daysBack = if (range == MetricDetailRange.WEEK) 6L else 29L
                val end = if (selection >= today.minusDays(daysBack)) today else selection
                end.minusDays(daysBack)..end
            }
            MetricDetailRange.YEAR -> {
                val currentMonth = YearMonth.from(today)
                val month = if (YearMonth.from(selection) >= currentMonth.minusMonths(11)) currentMonth else YearMonth.from(selection)
                month.minusMonths(11).atDay(1)..minOf(today, month.atEndOfMonth())
            }
        }
    }

    internal data class Bounds(val first: LocalDate, val last: LocalDate, val day: LocalDate, val zone: ZoneId) {
        val start = startOf(first)
        val end = startOf(last.plusDays(1)) - 1
        val dayStart = startOf(day)
        val dayEnd = startOf(day.plusDays(1))
        fun startOf(date: LocalDate) = date.atStartOfDay(zone).toEpochSecond()
        fun time(seconds: Long) = Instant.ofEpochSecond(seconds).atZone(zone)
        fun date(seconds: Long): LocalDate = time(seconds).toLocalDate()
    }

    internal data class Targets(
        val steps: Int,
        val km: Float,
        val active: Int,
        val sleep: Int,
        val stepLengthCm: Int,
        val supportsSteps: Boolean = true,
        val supportsSleep: Boolean = true,
    ) {
        fun forCard(cardId: TodayCardId): Float? = when (cardId) {
            TodayCardId.STEPS -> steps.toFloat()
            TodayCardId.DISTANCE -> km
            TodayCardId.ACTIVE_TIME -> active.toFloat()
            TodayCardId.SLEEP -> sleep.toFloat()
            TodayCardId.GOALS -> 100f
            else -> null
        }?.takeIf { it > 0f }
    }

    internal data class Movement(var steps: Long = 0, var km: Float = 0f, var activeSeconds: Long = 0) {
        val active: Int get() = (activeSeconds / 60).toInt()
    }

    internal data class Reading(val second: Long, val value: Int)
    internal data class Vitals(val latest: Int, val mean: Float, val min: Int, val max: Int, val count: Int)
    internal data class Night(val total: Int, val stages: List<Int>, val mainStages: List<SleepStage>, val awakeCount: Int)
    internal data class GoalProgress(val fractions: List<Float?>) {
        val total = fractions.count { it != null }
        val met = fractions.count { it != null && it >= 1f }
        val percent: Float? get() = if (total == 0) null else 100f * met / total
    }

    internal class Records {
        val movement = mutableMapOf<LocalDate, Movement>()
        val sleep = mutableMapOf<LocalDate, Night>()
        val localSleep = LocalSleepSessions()
        val vitals = mutableMapOf<LocalDate, Vitals>()
        val hrv = mutableMapOf<LocalDate, HrvSummarySample>()
        val hrvValueDailyMean = mutableMapOf<LocalDate, Int>()
        val hrvValueLatest = mutableMapOf<LocalDate, Pair<Long, Int>>()
        val observedExtrema = mutableMapOf<LocalDate, IntRange>()
        val dayReadings = mutableListOf<Reading>()
        val hourlySteps = FloatArray(24)
        val hourlyKm = FloatArray(24)
        val hourlyActive = FloatArray(24)
        var resting: Int? = null
        var sleepScore: Int? = null
        var stressRanges: IntArray? = null

        fun recordExtrema(date: LocalDate, min: Int, max: Int) {
            val existing = observedExtrema[date]
            observedExtrema[date] = if (existing == null) min..max
                else minOf(existing.first, min)..maxOf(existing.last, max)
        }
    }

    private fun <T> readProvider(metric: String, read: () -> T): T? = try {
        read()
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Exception) {
        log.warn("Unable to load metric detail provider for {}", metric, e)
        null
    }

    private fun loadMovement(
        db: DBHandler, devices: List<GBDevice>, bounds: Bounds, targets: Targets, records: Records, chartActive: Boolean,
    ) {
        for (device in devices) {
            val coordinator = device.deviceCoordinator
            if (!coordinator.supportsStepCounter(device)) continue
            val samples = readProvider("activity") {
                coordinator.getSampleProvider(device, db.daoSession)
                    ?.getAllActivitySamples(bounds.start.toInt(), bounds.end.toInt())
            }.orEmpty()
            for ((date, daySamples) in samples.groupBy { bounds.date(it.timestamp.toLong()) }) {
                val movement = records.movement.getOrPut(date) { Movement() }
                val amounts = ActivityAnalysis().calculateActivityAmounts(daySamples).amounts
                val steps = amounts.sumOf { it.totalSteps }
                val cm = amounts.sumOf { it.totalDistance }
                val useDistance = steps > 0 && cm > 0
                movement.steps += steps
                movement.km += (if (useDistance) cm else steps * targets.stepLengthCm) / 100_000f

                val analysis = StepAnalysis()
                val sessions = analysis.calculateStepSessions(daySamples, emptyList())
                val summary = analysis.calculateSummary(sessions, sessions.isEmpty())
                movement.activeSeconds += (summary.endTime.time - summary.startTime.time) / 1000
                if (date != bounds.day) continue
                for (sample in daySamples) {
                    val hour = bounds.time(sample.timestamp.toLong()).hour
                    val sampleSteps = sample.steps.coerceAtLeast(0)
                    records.hourlySteps[hour] += sampleSteps.toFloat()
                    val distance = if (useDistance) sample.distanceCm.coerceAtLeast(0) else sampleSteps * targets.stepLengthCm
                    records.hourlyKm[hour] += distance / 100_000f
                }
                if (chartActive) {
                    for (session in sessions) {
                        var from = maxOf(bounds.dayStart, session.startTime.time / 1000)
                        val to = minOf(bounds.dayEnd, session.endTime.time / 1000)
                        while (from < to) {
                            val time = bounds.time(from)
                            val nextHour = time.withMinute(0).withSecond(0).plusHours(1).toEpochSecond()
                            val end = minOf(to, nextHour)
                            records.hourlyActive[time.hour] += (end - from) / 60f
                            from = end
                        }
                    }
                }
            }
        }
    }

    private fun loadHeartRate(db: DBHandler, devices: List<GBDevice>, bounds: Bounds, records: Records) {
        val days = mutableMapOf<LocalDate, MutableList<Reading>>()
        val hrUtils = HeartRateUtils.getInstance()
        var restingTime = Long.MIN_VALUE
        var maxGap = 1
        for (device in devices) {
            val coordinator = device.deviceCoordinator
            if (!coordinator.supportsHeartRateMeasurement(device)) continue
            maxGap = maxOf(maxGap, coordinator.getMaxHeartRateMeasurementsGapMinutes(device))
            val samples = readProvider("heart rate") {
                coordinator.getSampleProvider(device, db.daoSession)
                    ?.getAllActivitySamples(bounds.start.toInt(), bounds.end.toInt())
            }.orEmpty()
            for (sample in samples) {
                if (!hrUtils.isValidHeartRateValue(sample.heartRate) || !VitaBridgeRestingHrEstimator.isValid(sample.heartRate)) continue
                val second = sample.timestamp.toLong()
                days.getOrPut(bounds.date(second)) { mutableListOf() }.add(Reading(second, sample.heartRate))
            }
            if (!coordinator.supportsHeartRateRestingMeasurement(device)) continue
            val resting = readProvider("resting heart rate") {
                coordinator.getHeartRateRestingSampleProvider(device, db.daoSession)
                    ?.getAllSamples(bounds.dayStart * 1000, bounds.dayEnd * 1000 - 1)
            }.orEmpty().filter { VitaBridgeRestingHrEstimator.isValid(it.heartRate) }.maxByOrNull { it.timestamp }
            if (resting != null && resting.timestamp >= restingTime) {
                restingTime = resting.timestamp
                records.resting = resting.heartRate
            }
        }
        for ((day, points) in days) {
            points.sortBy { it.second }
            val accumulator = TimeWeightedAverageAccumulator(60L * maxGap, 60)
            points.forEach { accumulator.add(it.second, it.value.toDouble()) }
            records.vitals[day] = stats(points, accumulator.average.toFloat())
            records.recordExtrema(day, points.minOf { it.value }, points.maxOf { it.value })
            if (day == bounds.day) records.dayReadings.addAll(points)
        }
    }

    internal fun aggregateHrvValues(
        perDeviceReadings: List<List<HrvValueSample>>,
        bounds: Bounds,
        records: Records,
    ) {
        val valuesByDay = mutableMapOf<LocalDate, MutableList<Int>>()
        val latestByDay = mutableMapOf<LocalDate, Pair<Long, Int>>()
        for (readings in perDeviceReadings) {
            for (sample in readings) {
                val v = sample.value
                if (v !in 1..200) continue
                val date = bounds.date(sample.timestamp / 1000)
                records.recordExtrema(date, v, v)
                valuesByDay.getOrPut(date) { mutableListOf() }.add(v)
                val existingLatest = latestByDay[date]
                if (existingLatest == null || sample.timestamp >= existingLatest.first) {
                    latestByDay[date] = sample.timestamp to v
                }
            }
        }
        for ((date, values) in valuesByDay) {
            if (values.isNotEmpty()) {
                records.hrvValueDailyMean[date] = values.average().roundToInt()
            }
        }
        for ((date, latest) in latestByDay) {
            records.hrvValueLatest[date] = latest
        }
    }

    private fun loadHrv(db: DBHandler, devices: List<GBDevice>, bounds: Bounds, records: Records) {
        val perDeviceReadings = mutableListOf<List<HrvValueSample>>()
        for (device in devices) {
            val coordinator = device.deviceCoordinator
            val readings = readProvider("HRV readings") {
                coordinator.getHrvValueSampleProvider(device, db.daoSession)
                    ?.getAllSamples(bounds.start * 1000, (bounds.end + 1) * 1000 - 1)
            }.orEmpty()
            perDeviceReadings.add(readings)
            if (!coordinator.supportsHrvMeasurement(device)) continue
            val samples = readProvider("HRV") {
                coordinator.getHrvSummarySampleProvider(device, db.daoSession)
                    ?.getAllSamples(bounds.start * 1000, (bounds.end + 1) * 1000 - 1)
            }.orEmpty()
            for (sample in samples) {
                val w = sample.weeklyAverage ?: 0
                val ln = sample.lastNightAverage ?: 0
                if (w !in 1..200 && ln !in 1..200) continue
                val date = bounds.date(sample.timestamp / 1000)
                if (sample.timestamp >= (records.hrv[date]?.timestamp ?: Long.MIN_VALUE)) {
                    records.hrv[date] = sample
                }
            }
        }
        aggregateHrvValues(perDeviceReadings, bounds, records)
    }

    private fun loadVitals(db: DBHandler, devices: List<GBDevice>, bounds: Bounds, records: Records, card: TodayCardId) {
        val days = mutableMapOf<LocalDate, MutableList<Reading>>()
        val from = bounds.start * 1000
        val to = (bounds.end + 1) * 1000 - 1
        for (device in devices) {
            val coordinator = device.deviceCoordinator
            val points = when {
                card == TodayCardId.STRESS && coordinator.supportsStressMeasurement(device) ->
                    readProvider("stress") {
                        coordinator.getStressSampleProvider(device, db.daoSession)?.getAllSamples(from, to)
                    }.orEmpty().filter { it.stress > 0 }.map { Reading(it.timestamp / 1000, it.stress) }
                card == TodayCardId.SPO2 && coordinator.supportsSpo2(device) ->
                    readProvider("SpO2") {
                        coordinator.getSpo2SampleProvider(device, db.daoSession)?.getAllSamples(from, to)
                    }.orEmpty().filter { it.spo2 > 0 }.map { Reading(it.timestamp / 1000, it.spo2) }
                else -> continue
            }
            if (card == TodayCardId.STRESS) {
                // Today displays the last device that has stress readings for the day.
                for ((date, readings) in points.groupBy { bounds.date(it.second) }) {
                    days[date] = readings.toMutableList()
                    records.recordExtrema(date, readings.minOf { it.value }, readings.maxOf { it.value })
                    if (date == bounds.day) records.stressRanges = coordinator.stressRanges
                }
            } else {
                points.forEach { days.getOrPut(bounds.date(it.second)) { mutableListOf() }.add(it) }
            }
        }
        for ((day, points) in days) {
            points.sortBy { it.second }
            records.vitals[day] = stats(points, points.map { it.value }.average().toFloat())
            if (card == TodayCardId.SPO2) records.recordExtrema(day, points.minOf { it.value }, points.maxOf { it.value })
            if (day == bounds.day) records.dayReadings.addAll(points)
        }
    }

    private fun stats(points: List<Reading>, mean: Float) =
        Vitals(points.last().value, mean, points.minOf { it.value }, points.maxOf { it.value }, points.size)

    private fun sleepRange(bounds: Bounds, date: LocalDate, mode: SleepRangeUtils.SleepRangeMode) =
        SleepRangeUtils.getSleepRange((bounds.startOf(date.plusDays(1)) - 1).toInt(), mode)

    private fun loadSleep(db: DBHandler, devices: List<GBDevice>, bounds: Bounds, records: Records, fullDetail: Boolean) {
        val mode = SleepRangeUtils.getMode()
        val windows = generateSequence(bounds.first) { it.plusDays(1) }.takeWhile { it <= bounds.last }
            .associateWith { sleepRange(bounds, it, mode) }
        val first = windows.getValue(bounds.first)[0]
        val last = maxOf(
            windows.getValue(bounds.last)[1],
            VitaBridgeSleepDayAttribution.queryWindowForDay(bounds.last, mode, bounds.zone)[1],
        )
        val dayRange = windows.getValue(bounds.day)
        val totals = mutableMapOf<LocalDate, MutableList<Night>>()
        var scoreTime = Long.MIN_VALUE
        for (device in devices) {
            val coordinator = device.deviceCoordinator
            if (!coordinator.supportsSleepMeasurement(device)) continue
            val sessions = readProvider("sleep sessions") {
                coordinator.getSleepSessionProvider(device, db.daoSession).getSleepSessionsEndingIn(first, last)
            }.orEmpty()
                .groupBy { session -> VitaBridgeSleepDayAttribution.attributedDate(session, mode, bounds.zone) }
                .filterKeys { it in bounds.first..bounds.last }
            for ((date, within) in sessions) {
                if (fullDetail && date == bounds.day) {
                    records.localSleep.addDeviceSessions(within, device.aliasOrName, bounds.zone)
                }
                val stages = listOf(
                    within.sumOf { it.awakeSleepDuration },
                    within.sumOf { it.remSleepDuration },
                    within.sumOf { it.lightSleepDuration + it.getDuration(ActivityKind.SLEEP_ANY) },
                    within.sumOf { it.deepSleepDuration },
                ).map { (it / 60).toInt() }
                val total = (within.sumOf { it.totalSleepDuration } / 60).toInt()
                if (total == 0) continue
                val mainStages = if (fullDetail && date == bounds.day) {
                    (mainSleepSession(within, bounds.zone) ?: within.maxByOrNull { it.totalSleepDuration })?.stages.orEmpty()
                } else emptyList()
                val awakeCount = within.sumOf { night -> night.stages.count { it.kind == ActivityKind.AWAKE_SLEEP && it.duration > 0 } }
                totals.getOrPut(date) { mutableListOf() }.add(Night(total, stages, mainStages, awakeCount))
            }
            if (!fullDetail) continue
            if (coordinator.supportsSleepScore(device)) {
                val score = readProvider("sleep score") {
                    coordinator.getSleepScoreProvider(device, db.daoSession)?.getLatestSample(bounds.dayEnd * 1000 - 1)
                }
                if (score != null && score.timestamp >= bounds.dayStart * 1000 && score.timestamp >= scoreTime && score.sleepScore > 0) {
                    scoreTime = score.timestamp
                    records.sleepScore = score.sleepScore
                }
            }
        }
        for ((date, nights) in totals) {
            val main = nights.maxByOrNull { it.total } ?: continue
            records.sleep[date] = main.copy(
                total = nights.map { it.total }.average().roundToInt(),
                stages = List(4) { lane -> nights.map { it.stages[lane] }.average().roundToInt() },
            )
        }
        if (fullDetail && records.sleep[bounds.day]?.mainStages.orEmpty().none { sleepLane(it.kind) != null }) {
            val fallback = fallbackSleepStages(db, devices, dayRange)
            if (fallback.isNotEmpty()) {
                val previous = records.sleep[bounds.day]
                val stages = List(4) { lane -> (fallback.filter { sleepLane(it.kind) == lane }.sumOf { it.duration } / 60).toInt() }
                val fallbackTotal = stages.drop(1).sum()
                if (fallbackTotal > 0 || previous != null) {
                    records.sleep[bounds.day] = Night(previous?.total ?: fallbackTotal, previous?.stages ?: stages, fallback,
                        fallback.count { it.kind == ActivityKind.AWAKE_SLEEP })
                }
            }
        }
    }

    private fun mainSleepSession(sessions: List<SleepSession>, zone: ZoneId = ZoneId.systemDefault()) =
        sessions.filterNot {
            it.isNap || VitaBridgeSleepDayAttribution.isEveningNapForLocalDay(it, zone)
        }.maxByOrNull { it.totalSleepDuration }

    internal class LocalSleepSessions {
        private val main = mutableListOf<MetricSleepNap>()
        private val naps = mutableListOf<MetricSleepNap>()

        fun addDeviceSessions(
            sessions: List<SleepSession>,
            source: String?,
            zone: ZoneId = ZoneId.systemDefault(),
        ) {
            val mainSession = mainSleepSession(sessions, zone)
            for (session in sessions) {
                if (session.totalSleepDuration <= 0 || session.endTime <= session.startTime) continue
                val entry = MetricSleepNap(
                    session.startTime, session.endTime, (session.totalSleepDuration / 60).toInt(),
                    source?.takeIf { it.isNotBlank() },
                )
                if (session === mainSession) main.add(entry) else naps.add(entry)
            }
        }

        fun addImportedSessions(sessions: List<ImportedSleepRecord>, source: String?) {
            fun effectiveMinutes(session: ImportedSleepRecord): Int =
                maxOf(session.deepMinutes + session.lightMinutes + session.remMinutes, session.totalMinutes)
            val valid = sessions.filter { effectiveMinutes(it) > 0 && it.endMs > it.startMs }
            val mainSession = valid.filterNot { it.isNap }.maxByOrNull { effectiveMinutes(it) }
            val cleanSource = source?.takeIf { it.isNotBlank() }
            for (session in valid) {
                val entry = MetricSleepNap(
                    startMillis = session.startMs,
                    endMillis = session.endMs,
                    durationMinutes = effectiveMinutes(session),
                    source = cleanSource,
                )
                if (session === mainSession) main.add(entry) else naps.add(entry)
            }
        }

        fun localOnlyNaps(): List<MetricSleepNap> =
            naps.distinctBy { it.startMillis to it.endMillis }.sortedBy { it.startMillis }

        fun mergedNaps(healthConnect: List<MetricSleepNap>): List<MetricSleepNap> =
            (naps + healthConnectNaps(main, naps, healthConnect))
                .distinctBy { it.startMillis to it.endMillis }.sortedBy { it.startMillis }
    }

    internal suspend fun loadSleepNaps(
        context: Context,
        range: IntArray,
        local: LocalSleepSessions,
        day: LocalDate? = null,
        mode: SleepRangeUtils.SleepRangeMode = SleepRangeUtils.getMode(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<MetricSleepNap> {
        val healthConnect = try {
            readHealthConnectSleep(context, range, day, mode, zone)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            log.warn("Unable to load Health Connect sleep sessions", e)
            emptyList()
        }
        return local.mergedNaps(healthConnect)
    }

    private suspend fun readHealthConnectSleep(
        context: Context,
        range: IntArray,
        day: LocalDate? = null,
        mode: SleepRangeUtils.SleepRangeMode = SleepRangeUtils.getMode(),
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<MetricSleepNap> {
        val client = HealthConnectClientProvider.healthConnectInit(context) ?: return emptyList()
        if (HealthPermission.getReadPermission(SleepSessionRecord::class) !in
            client.permissionController.getGrantedPermissions()
        ) return emptyList()
        val (from, to) = range
        // Match the local provider's 24-hour lookback for sessions that began before the window.
        val filter = TimeRangeFilter.between(Instant.ofEpochSecond(from - 86_400L), Instant.ofEpochSecond(to + 1L))
        val healthConnect = mutableListOf<MetricSleepNap>()
        var pageToken: String? = null
        do {
            val page = client.readRecords(ReadRecordsRequest(SleepSessionRecord::class, filter, pageToken = pageToken))
            for (session in page.records) {
                if (session.endTime.epochSecond !in (from + 1L)..to.toLong() || session.startTime >= session.endTime) continue
                val start = session.startTime.toEpochMilli()
                val end = session.endTime.toEpochMilli()
                if (day != null &&
                    VitaBridgeSleepDayAttribution.attributedDate(
                        startMs = start,
                        endMs = end,
                        totalSleepSec = (end - start) / 1000L,
                        isNap = false,
                        mode = mode,
                        zone = zone,
                    ) != day
                ) continue
                val model = session.metadata.device?.model?.takeIf { it.isNotBlank() }
                val origin = session.metadata.dataOrigin.packageName.takeIf { it.isNotBlank() }
                healthConnect.add(MetricSleepNap(start, end, ((end - start) / 60_000).toInt(), model ?: origin))
            }
            pageToken = page.pageToken?.takeIf { it.isNotBlank() }
        } while (pageToken != null)
        return healthConnect
    }

    internal fun healthConnectNaps(
        localMain: List<MetricSleepNap>,
        localNaps: List<MetricSleepNap>,
        healthConnect: List<MetricSleepNap>,
    ): List<MetricSleepNap> {
        fun span(session: MetricSleepNap) = session.endMillis - session.startMillis
        fun mostlyOverlaps(a: MetricSleepNap, b: MetricSleepNap): Boolean {
            val overlap = minOf(a.endMillis, b.endMillis) - maxOf(a.startMillis, b.startMillis)
            // A shared majority of the shorter interval covers copies with slightly different endpoints.
            return overlap > minOf(span(a), span(b)) / 2
        }
        val main = (localMain + healthConnect).maxByOrNull(::span)
        val existing = (localMain + localNaps + listOfNotNull(main)).toMutableList()
        val naps = mutableListOf<MetricSleepNap>()
        for (session in healthConnect.sortedByDescending(::span)) {
            if (existing.any { mostlyOverlaps(it, session) }) continue
            naps.add(session)
            existing.add(session)
        }
        return naps
    }

    private fun fallbackSleepStages(db: DBHandler, devices: List<GBDevice>, range: IntArray): List<SleepStage> {
        val kinds = listOf(ActivityKind.AWAKE_SLEEP, ActivityKind.REM_SLEEP, ActivityKind.LIGHT_SLEEP, ActivityKind.DEEP_SLEEP)
        val night = devices.filter { it.deviceCoordinator.supportsSleepMeasurement(it) }.map { device ->
            readProvider("sleep activity samples") {
                device.deviceCoordinator.getSampleProvider(device, db.daoSession)
                    ?.getAllActivitySamples(range[0], range[1] - 1)
            }.orEmpty().mapNotNull { sample -> sleepLane(sample.kind)?.let { sample.timestamp.toLong() to it } }
        }.maxByOrNull { samples -> samples.count { it.second != 0 } }.orEmpty()
        val asleep = night.filter { it.second != 0 }
        val start = asleep.minOfOrNull { it.first } ?: return emptyList()
        val end = asleep.maxOf { it.first }
        // Same one-minute sampling and gap tolerance as the Today sleep fallback.
        return WidgetHistory.laneStretches(night.filter { it.first in start..end }, 60, 120).map {
            SleepStage(kinds[it.lane], it.start * 1000, it.end * 1000)
        }
    }

    private fun loadImportedFallback(
        context: Context,
        historyDb: VitaBridgeImportedHistoryDb,
        cardId: TodayCardId,
        bounds: Bounds,
        targets: Targets,
        records: Records,
    ) {
        val firstStr = bounds.first.toString()
        val lastStr = bounds.last.toString()
        val dayStr = bounds.day.toString()

        when (cardId) {
            TodayCardId.STEPS, TodayCardId.DISTANCE, TodayCardId.ACTIVE_TIME, TodayCardId.GOALS -> {
                val hwMovementDates = records.movement.entries
                    .filter { (_, m) -> m.steps > 0 || m.km > 0f || m.activeSeconds > 0 }
                    .mapTo(HashSet()) { it.key.toString() }
                val fallback = VitaBridgeImportedHistoryArbiter.selectDailyActivityFallback(
                    hwMovementDates,
                    historyDb.queryDailyActivity(firstStr, lastStr),
                )
                for ((dateStr, rec) in fallback) {
                    if (rec.steps <= 0 && (rec.distanceMeters ?: 0) <= 0 && (rec.activeMinutes ?: 0) <= 0) continue
                    val date = runCatching { LocalDate.parse(dateStr) }.getOrNull() ?: continue
                    val km = rec.distanceMeters?.takeIf { it > 0 }?.let { it / 1000f }
                        ?: (rec.steps * targets.stepLengthCm / 100_000f)
                    val activeSec = (rec.activeMinutes?.takeIf { it > 0 } ?: 0) * 60L
                    records.movement[date] = Movement(
                        steps = rec.steps.toLong(),
                        km = km,
                        activeSeconds = activeSec,
                    )
                }
            }
            TodayCardId.HR -> {
                val hwDates = records.vitals.keys.mapTo(HashSet()) { it.toString() }
                val fallback = VitaBridgeImportedHistoryArbiter.selectVitalDailyFallbackForMetric(
                    hwDates,
                    historyDb.queryVitalDaily(firstStr, lastStr, ImportedVitalMetric.HEART_RATE),
                )
                for ((dateStr, rec) in fallback) {
                    val date = runCatching { LocalDate.parse(dateStr) }.getOrNull() ?: continue
                    records.vitals[date] = Vitals(
                        latest = rec.latestValue,
                        mean = rec.avgValue,
                        min = rec.minValue,
                        max = rec.maxValue,
                        count = rec.sampleCount.coerceAtLeast(1),
                    )
                    records.recordExtrema(date, rec.minValue, rec.maxValue)
                }
                if (records.dayReadings.isEmpty() && dayStr !in hwDates) {
                    val pts = VitaBridgeImportedHistoryArbiter.selectVitalPointsForDay(
                        hardwareHasAnyPoint = false,
                        importedPointsForDay = historyDb.queryVitalPoints(ImportedVitalMetric.HEART_RATE, dayStr),
                    )
                    for (pt in pts) {
                        records.dayReadings.add(Reading(pt.timestampMs / 1000L, pt.value))
                    }
                }
                if (records.resting == null) {
                    val rhr = VitaBridgeImportedHistoryArbiter.selectVitalDailyFallbackForMetric(
                        emptySet(),
                        historyDb.queryVitalDaily(dayStr, dayStr, ImportedVitalMetric.RESTING_HR),
                    )[dayStr]
                    rhr?.latestValue?.takeIf { VitaBridgeRestingHrEstimator.isValid(it) }?.let {
                        records.resting = it
                    }
                }
            }
            TodayCardId.STRESS, TodayCardId.SPO2 -> {
                val metric = if (cardId == TodayCardId.STRESS) ImportedVitalMetric.STRESS else ImportedVitalMetric.SPO2
                val hwDates = records.vitals.keys.mapTo(HashSet()) { it.toString() }
                val fallback = VitaBridgeImportedHistoryArbiter.selectVitalDailyFallbackForMetric(
                    hwDates,
                    historyDb.queryVitalDaily(firstStr, lastStr, metric),
                )
                for ((dateStr, rec) in fallback) {
                    val date = runCatching { LocalDate.parse(dateStr) }.getOrNull() ?: continue
                    records.vitals[date] = Vitals(
                        latest = rec.latestValue,
                        mean = rec.avgValue,
                        min = rec.minValue,
                        max = rec.maxValue,
                        count = rec.sampleCount.coerceAtLeast(1),
                    )
                    records.recordExtrema(date, rec.minValue, rec.maxValue)
                }
                if (records.dayReadings.isEmpty() && dayStr !in hwDates) {
                    val pts = VitaBridgeImportedHistoryArbiter.selectVitalPointsForDay(
                        hardwareHasAnyPoint = false,
                        importedPointsForDay = historyDb.queryVitalPoints(metric, dayStr),
                    )
                    for (pt in pts) {
                        records.dayReadings.add(Reading(pt.timestampMs / 1000L, pt.value))
                    }
                }
                if (cardId == TodayCardId.STRESS && records.stressRanges == null && (fallback.isNotEmpty() || records.dayReadings.isNotEmpty())) {
                    records.stressRanges = defaultStressRanges
                }
            }
            else -> Unit
        }

        if (cardId == TodayCardId.SLEEP || cardId == TodayCardId.GOALS) {
            val fullDetail = cardId == TodayCardId.SLEEP
            val hwSleepDates = records.sleep.keys.mapTo(HashSet()) { it.toString() }
            val fallback = VitaBridgeImportedHistoryArbiter.selectSleepFallbackByDate(
                hwSleepDates,
                historyDb.querySleep(firstStr, lastStr),
            )
            for ((dateStr, daySessions) in fallback) {
                if (daySessions.isEmpty()) continue
                val date = runCatching { LocalDate.parse(dateStr) }.getOrNull() ?: continue
                val total = daySessions.sumOf { maxOf(it.deepMinutes + it.lightMinutes + it.remMinutes, it.totalMinutes) }
                if (total <= 0) continue
                // Night.stages strictly follows [0]=awake, [1]=rem, [2]=light, [3]=deep.
                val stages = listOf(
                    daySessions.sumOf { it.awakeMinutes },
                    daySessions.sumOf { it.remMinutes },
                    daySessions.sumOf { it.lightMinutes },
                    daySessions.sumOf { it.deepMinutes },
                )
                val awakeCount = daySessions.sumOf { rec ->
                    rec.awakeCount ?: rec.stages.count { it.stage == ImportedSleepStage.STAGE_AWAKE }
                }
                val mainSession = daySessions.filterNot { it.isNap }.maxByOrNull { it.totalMinutes }
                    ?: daySessions.maxByOrNull { it.totalMinutes }
                val mainStages = if (fullDetail && date == bounds.day) {
                    mainSession?.stages.orEmpty().mapNotNull { st ->
                        if (st.endMs <= st.startMs) return@mapNotNull null
                        val kind = importedStageToActivityKind(st.stage) ?: return@mapNotNull null
                        SleepStage(kind, st.startMs, st.endMs)
                    }
                } else {
                    emptyList()
                }
                if (fullDetail && date == bounds.day) {
                    records.localSleep.addImportedSessions(
                        daySessions,
                        VitaBridgeImportedHistorySync.importedSourceLabel(context, daySessions.first().sourceVendor),
                    )
                    if (records.sleepScore == null) {
                        mainSession?.score?.takeIf { it > 0 }?.let { records.sleepScore = it }
                    }
                }
                records.sleep[date] = Night(
                    total = total,
                    stages = stages,
                    mainStages = mainStages,
                    awakeCount = awakeCount,
                )
            }
        }
    }

    private fun importedStageToActivityKind(stage: String): ActivityKind? = when (stage) {
        ImportedSleepStage.STAGE_AWAKE -> ActivityKind.AWAKE_SLEEP
        ImportedSleepStage.STAGE_REM -> ActivityKind.REM_SLEEP
        ImportedSleepStage.STAGE_LIGHT -> ActivityKind.LIGHT_SLEEP
        ImportedSleepStage.STAGE_DEEP -> ActivityKind.DEEP_SLEEP
        else -> null
    }

    private fun sleepLane(kind: ActivityKind): Int? = when (kind) {
        ActivityKind.AWAKE_SLEEP -> 0
        ActivityKind.REM_SLEEP -> 1
        ActivityKind.LIGHT_SLEEP, ActivityKind.SLEEP_ANY -> 2
        ActivityKind.DEEP_SLEEP -> 3
        else -> null
    }

    internal fun goalProgress(date: LocalDate, targets: Targets, records: Records): GoalProgress {
        val movement = records.movement[date]
        val sleep = records.sleep[date]
        val hasAnyDayData = (movement != null && (movement.steps > 0 || movement.km > 0f || movement.active > 0)) ||
            sleep != null
        if (!hasAnyDayData) return GoalProgress(listOf(null, null, null, null))
        fun ratio(supported: Boolean, value: Float, target: Float): Float? =
            if (supported && target > 0f) value / target else null
        return GoalProgress(listOf(
            ratio(targets.supportsSteps, movement?.steps?.toFloat() ?: 0f, targets.steps.toFloat()),
            ratio(targets.supportsSteps, movement?.km ?: 0f, targets.km),
            ratio(targets.supportsSteps, movement?.active?.toFloat() ?: 0f, targets.active.toFloat()),
            ratio(targets.supportsSleep, sleep?.total?.toFloat() ?: 0f, targets.sleep.toFloat()),
        ))
    }

    private fun value(date: LocalDate, cardId: TodayCardId, targets: Targets, records: Records): Float? {
        val movement = records.movement[date]
        return when (cardId) {
            TodayCardId.STEPS -> movement?.steps?.toFloat()?.takeIf { it > 0 }
            TodayCardId.DISTANCE -> movement?.km?.takeIf { it > 0 }
            TodayCardId.ACTIVE_TIME -> movement?.active?.toFloat()?.takeIf { it > 0 }
            TodayCardId.SLEEP -> records.sleep[date]?.total?.toFloat()
            TodayCardId.HR, TodayCardId.STRESS, TodayCardId.SPO2 -> records.vitals[date]?.mean
            TodayCardId.HRV -> (records.hrv[date]?.lastNightAverage?.takeIf { it in 1..200 }
                ?: records.hrvValueDailyMean[date]?.takeIf { it in 1..200 })?.toFloat()
            TodayCardId.GOALS -> goalProgress(date, targets, records).percent
            else -> null
        }
    }

    private data class RowValue(val date: LocalDate, val value: Float?, val state: RowGoalState)

    private fun buildPayload(
        context: Context,
        cardId: TodayCardId,
        range: MetricDetailRange,
        bounds: Bounds,
        window: ClosedRange<LocalDate>,
        targets: Targets,
        records: Records,
        naps: List<MetricSleepNap>,
    ): MetricDetailPayload {
        val dates = generateSequence(window.endInclusive) { it.minusDays(1) }.takeWhile { it >= window.start }
        val target = targets.forCard(cardId)
        val days = dates.map { date ->
            val reading = value(date, cardId, targets, records)
            val state = when {
                target == null || reading == null -> RowGoalState.NONE
                reading >= target -> RowGoalState.OK
                else -> RowGoalState.WARN
            }
            RowValue(date, reading, state)
        }.toList()
        val values = days.mapNotNull { it.value }
        val goalMetDays = target?.let { days.count { row -> row.state == RowGoalState.OK } }
        val extrema = days.mapNotNull { records.observedExtrema[it.date] }
        val summary = Aggregate.buildPeriodSummary(
            cardId, range, values, days.size, goalMetDays,
            observedMin = extrema.minOfOrNull { it.first }?.toFloat(),
            observedMax = extrema.maxOfOrNull { it.last }?.toFloat(),
            context = context,
        )
        val monthly = range == MetricDetailRange.YEAR
        val rowValues = if (monthly) {
            days.groupBy { YearMonth.from(it.date) }.values.map { month ->
                val observed = month.filter { it.value != null }
                val monthlyValues = observed.mapNotNull { it.value }
                val amount = when {
                    monthlyValues.isEmpty() -> null
                    Aggregate.isCumulative(cardId) -> monthlyValues.sum()
                    else -> monthlyValues.average().toFloat()
                }
                val state = when {
                    target == null || observed.isEmpty() -> RowGoalState.NONE
                    observed.all { it.state == RowGoalState.OK } -> RowGoalState.OK
                    else -> RowGoalState.WARN
                }
                RowValue(observed.firstOrNull()?.date ?: month.first().date, amount, state)
            }
        } else {
            days
        }
        val chartValues = rowValues.mapNotNull { it.value }
        val minVal = if (Aggregate.isCumulative(cardId) || cardId == TodayCardId.GOALS) 0f else chartValues.minOrNull() ?: 0f
        val maxVal = if (cardId == TodayCardId.GOALS) 100f else chartValues.maxOrNull() ?: 0f
        val unit = Aggregate.metricUnit(cardId, context)
        val dayNames = weekdayLabels(context)
        val rows = rowValues.map { row ->
            val date = row.date
            val formatted = when {
                row.value == null -> "--"
                monthly && cardId == TodayCardId.SLEEP -> Aggregate.formatSleepTotalDuration(row.value.roundToInt(), context)
                else -> Aggregate.formatMetric(cardId, row.value)
            }
            MetricDailyRow(
                date = date,
                datePrimary = if (monthly) monthLabel(context, date.monthValue) else "${date.monthValue}/${date.dayOfMonth}",
                dateSecondary = if (monthly) date.year.toString() else dayNames[date.dayOfWeek.value - 1],
                valueText = formatted,
                unitText = unit.takeIf { row.value != null }.orEmpty(),
                barFraction = Aggregate.computeBarFraction(row.value ?: 0f, minVal, maxVal),
                goalState = row.state,
                accentColorRes = color(cardId),
                hasData = row.value != null,
            )
        }
        val upstream = upstreamRouteFor(cardId)
        val average = values.takeIf { it.isNotEmpty() }?.average()?.toFloat()
        val breakdownTitle = context.getString(
            if (monthly) R.string.vb_r2_dtl_monthly_breakdown else R.string.vb_r2_dtl_daily_breakdown,
        )
        return MetricDetailPayload(
            cardId, pageTitleFor(cardId, context), bounds.day, range,
            buildDay(cardId, bounds, records, targets, average, context),
            summary, breakdownTitle, rows, upstream?.first, upstream?.second ?: 0,
            sleepNaps = naps,
        )
    }

    internal fun buildDay(
        cardId: TodayCardId,
        bounds: Bounds,
        records: Records,
        targets: Targets,
        periodAverage: Float?,
        context: Context? = null,
    ): MetricDayDetail {
        val day = bounds.day
        val current = value(day, cardId, targets, records)
        val previous = value(day.minusDays(1), cardId, targets, records)
        val (delta, deltaPositive) = Aggregate.formatDelta(cardId, current, previous, context)
        val unit = Aggregate.metricUnit(cardId, context)
        val metric = label(cardId, context)
        val vital = records.vitals[day]
        val hrv = records.hrv[day]
        val movement = records.movement[day]
        val sleep = records.sleep[day]
        val color = color(cardId)
        val noData = noDataText(context)

        fun str(resId: Int, fallback: String): String = context?.getString(resId) ?: fallback

        fun detail(
            hero: String, lamp: String, chart: MetricMiniChart, cells: List<MetricStatCell>,
            kind: Kind = Kind.OK, heroUnit: String = unit,
        ) = MetricDayDetail(day, metric, hero, heroUnit, delta, deltaPositive, kind, lamp, chart, cells, true)

        if (current == null && (cardId != TodayCardId.HRV || (hrv == null && records.hrvValueDailyMean[day] == null))) {
            return MetricDayDetail(day, metric, "--", unit, null, false, Kind.IDLE, noData,
                MetricMiniChart.Empty(noData), emptyList(), false)
        }
        val formatted = current?.let { Aggregate.formatMetric(cardId, it) } ?: "--"
        return when (cardId) {
            TodayCardId.HR -> {
                checkNotNull(vital)
                val resting = records.resting ?: vital.min
                val restingLamp = context?.getString(R.string.vb_r2_dtl_hr_resting_lamp, resting) ?: "$resting bpm · 静息"
                detail(
                    vital.latest.toString(),
                    restingLamp,
                    lineChart(bounds, records.dayReadings, color, denoise = true, unit = "bpm",
                        hrDeadbandBpm = HrDeadbandPreset.FINE.bpm, showPeakLabels = true, noDataText = noData),
                    cells(
                        str(R.string.vb_r2_dtl_kpi_highest, "最高") to vital.max,
                        str(R.string.vb_r2_dtl_kpi_lowest, "最低") to vital.min,
                        str(R.string.vb_r2_dtl_kpi_daily_avg, "日均") to vital.mean.roundToInt(),
                    ),
                )
            }
            TodayCardId.SLEEP -> {
                checkNotNull(sleep)
                val chart = sleepChart(bounds, sleep.mainStages, noDataText = noData)
                val time = (chart as? MetricMiniChart.SleepHypnogram)?.xLabels?.let { "${it.first()}–${it.last()}" }
                val score = records.sleepScore
                val status = if (score != null) {
                    context?.getString(R.string.vb_r2_dtl_sleep_score, score) ?: "$score 分"
                } else {
                    time ?: formatted
                }
                val lamp = context?.getString(R.string.vb_r2_dtl_sleep_lamp, status, sleep.awakeCount)
                    ?: "$status · 清醒 ${sleep.awakeCount} 次"
                detail(
                    formatted,
                    lamp,
                    chart,
                    listOf(
                        3 to str(R.string.vb_r2_dtl_sleep_stage_deep, "深睡"),
                        2 to str(R.string.vb_r2_dtl_sleep_stage_light, "浅睡"),
                        1 to str(R.string.vb_r2_dtl_sleep_stage_rem, "REM"),
                        0 to str(R.string.vb_r2_dtl_sleep_stage_awake, "清醒"),
                    ).map { (lane, title) ->
                        MetricStatCell(Aggregate.formatSleepSingle(sleep.stages[lane]), title)
                    },
                )
            }
            TodayCardId.HRV -> {
                val barValues = (6L downTo 0L).map {
                    val d = day.minusDays(it)
                    records.hrv[d]?.lastNightAverage?.takeIf { v -> v in 1..200 }
                        ?: records.hrvValueDailyMean[d]?.takeIf { v -> v in 1..200 }
                        ?: 0
                }
                val valid = barValues.filter { it > 0 }
                val lastNight = hrv?.lastNightAverage?.takeIf { it in 1..200 }
                val dailyMean = records.hrvValueDailyMean[day]?.takeIf { it in 1..200 }
                val highLabel = str(R.string.vb_r2_dtl_hrv_7d_high, "7日最高")
                val lowLabel = str(R.string.vb_r2_dtl_hrv_7d_low, "7日最低")
                if (lastNight != null) {
                    val weekMean = hrv.weeklyAverage?.takeIf { it in 1..200 }
                        ?: valid.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
                    val lastNightLabel = str(R.string.vb_r2_dtl_last_night, "昨夜")
                    val status = context?.getString(R.string.vb_r2_dtl_hrv_last_night_lamp, lastNight)
                        ?: "$lastNight ms · 昨夜"
                    fun daysAgo(n: Int): String = if (n == 0) lastNightLabel else {
                        context?.getString(R.string.vb_r2_dtl_days_ago, n) ?: "$n 日前"
                    }
                    detail(
                        weekMean?.toString() ?: "--",
                        status,
                        bars(
                            barValues.map(Int::toFloat),
                            listOf(daysAgo(6), daysAgo(3), lastNightLabel),
                            color,
                            unit = unit,
                            slotLabels = (6 downTo 0).map(::daysAgo),
                            noDataText = noData,
                        ),
                        cells(
                            lastNightLabel to lastNight,
                            highLabel to valid.maxOrNull(),
                            lowLabel to valid.minOrNull(),
                        ),
                    )
                } else if (dailyMean != null) {
                    val latestSpot = records.hrvValueLatest[day]?.second?.takeIf { it in 1..200 } ?: dailyMean
                    val todayLabel = str(R.string.vb_r2_dtl_today, "今天")
                    val status = context?.getString(R.string.vb_r2_dtl_hrv_spot_lamp, latestSpot)
                        ?: "$latestSpot ms · 快测"
                    fun daysAgo(n: Int): String = if (n == 0) todayLabel else {
                        context?.getString(R.string.vb_r2_dtl_days_ago, n) ?: "$n 日前"
                    }
                    detail(
                        latestSpot.toString(),
                        status,
                        bars(
                            barValues.map(Int::toFloat),
                            listOf(daysAgo(6), daysAgo(3), todayLabel),
                            color,
                            unit = unit,
                            slotLabels = (6 downTo 0).map(::daysAgo),
                            noDataText = noData,
                        ),
                        cells(
                            str(R.string.vb_r2_dtl_hrv_today_avg, "今日均值") to dailyMean,
                            highLabel to valid.maxOrNull(),
                            lowLabel to valid.minOrNull(),
                        ),
                    )
                } else {
                    checkNotNull(hrv)
                    val weekMean = hrv.weeklyAverage?.takeIf { it in 1..200 }
                        ?: valid.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
                    val lastNightLabel = str(R.string.vb_r2_dtl_last_night, "昨夜")
                    val status = context?.getString(R.string.vb_r2_dtl_hrv_nights_recorded, valid.size)
                        ?: "${valid.size} 晚 · 有记录"
                    fun daysAgo(n: Int): String = if (n == 0) lastNightLabel else {
                        context?.getString(R.string.vb_r2_dtl_days_ago, n) ?: "$n 日前"
                    }
                    detail(
                        weekMean?.toString() ?: "--",
                        status,
                        bars(
                            barValues.map(Int::toFloat),
                            listOf(daysAgo(6), daysAgo(3), lastNightLabel),
                            color,
                            unit = unit,
                            slotLabels = (6 downTo 0).map(::daysAgo),
                            noDataText = noData,
                        ),
                        cells(
                            lastNightLabel to null,
                            highLabel to valid.maxOrNull(),
                            lowLabel to valid.minOrNull(),
                        ),
                    )
                }
            }
            TodayCardId.STEPS, TodayCardId.DISTANCE, TodayCardId.ACTIVE_TIME -> {
                checkNotNull(current)
                checkNotNull(movement)
                val target = targets.forCard(cardId)
                val met = target != null && current >= target
                val status = when {
                    target == null -> "$formatted $unit"
                    cardId == TodayCardId.STEPS -> {
                        val goal = Aggregate.formatCount(target.roundToInt())
                        val remaining = Aggregate.formatCount((target - current).roundToInt())
                        if (met) {
                            context?.getString(R.string.vb_r2_dtl_goal_reached, goal) ?: "目标 $goal · 已达标"
                        } else {
                            context?.getString(R.string.vb_r2_dtl_goal_remaining, goal, remaining) ?: "目标 $goal · 还差 $remaining"
                        }
                    }
                    else -> {
                        val goalStr = Aggregate.formatMetric(cardId, target)
                        val pctStr = percent(current / target)
                        context?.getString(R.string.vb_r2_dtl_goal_percent, goalStr, unit, pctStr)
                            ?: "目标 $goalStr $unit · $pctStr"
                    }
                }
                val steps = MetricStatCell(
                    Aggregate.formatCount(movement.steps.toInt()),
                    str(R.string.vb_r2_dtl_metric_steps, "步数"),
                )
                val distance = MetricStatCell(
                    Aggregate.formatDecimal(movement.km),
                    str(R.string.vb_r2_dtl_unit_km, "公里"),
                )
                // The prototype's 活动分钟 cell displays the measured active minutes.
                val active = MetricStatCell(
                    Aggregate.formatCount(movement.active),
                    str(R.string.vb_r2_dtl_active_minutes, "活动分钟"),
                )
                val (values, stats) = when (cardId) {
                    TodayCardId.STEPS -> records.hourlySteps to listOf(distance, active)
                    TodayCardId.DISTANCE -> records.hourlyKm to listOf(steps, active)
                    else -> records.hourlyActive to listOf(steps, distance)
                }
                val period = periodAverage?.let { Aggregate.formatMetric(cardId, it) } ?: "--"
                val hourlyLabels = (0..23).map { String.format(Locale.US, "%02d:00", it) }
                detail(
                    formatted,
                    status,
                    bars(values.toList(), hours, color, unit = unit, slotLabels = hourlyLabels, noDataText = noData),
                    stats + MetricStatCell(period, str(R.string.vb_r2_dtl_period_daily_avg, "周期日均")),
                    if (met) Kind.OK else Kind.ACTIVE,
                )
            }
            TodayCardId.STRESS -> {
                checkNotNull(vital)
                val ranges = records.stressRanges?.takeIf { it.size >= 4 }
                val level = ranges?.let { StressType.fromStress(vital.mean.roundToInt(), it) }
                val status = context?.getString(R.string.vb_r2_dtl_readings_range_lamp, vital.min, vital.max, vital.count)
                    ?: "${vital.min}–${vital.max} · 监测 ${vital.count} 次"
                val relaxedPctText = if (ranges != null && records.dayReadings.isNotEmpty()) {
                    val relaxedCount = records.dayReadings.count { reading ->
                        StressType.fromStress(reading.value, ranges) == StressType.RELAXED
                    }
                    percent(relaxedCount.toFloat() / records.dayReadings.size.toFloat())
                } else {
                    null
                }
                detail(
                    formatted,
                    status,
                    lineChart(bounds, records.dayReadings, color, unit = unit, noDataText = noData),
                    cells(
                        str(R.string.vb_r2_dtl_kpi_lowest, "最低") to vital.min,
                        str(R.string.vb_r2_dtl_kpi_highest, "最高") to vital.max,
                    ) + MetricStatCell(
                        relaxedPctText ?: "--",
                        str(R.string.vb_r2_dtl_stress_relaxed_pct, "放松占比"),
                    ),
                    if (level == StressType.HIGH) Kind.WARN else Kind.OK,
                )
            }
            TodayCardId.SPO2 -> {
                checkNotNull(vital)
                val lamp = context?.getString(R.string.vb_r2_dtl_spo2_lowest_lamp, vital.min, vital.count)
                    ?: "最低 ${vital.min}% · 监测 ${vital.count} 次"
                detail(
                    vital.latest.toString(),
                    lamp,
                    lineChart(bounds, records.dayReadings, color, unit = unit, noDataText = noData),
                    cells(
                        str(R.string.vb_r2_dtl_kpi_highest, "最高") to vital.max,
                        str(R.string.vb_r2_dtl_kpi_lowest, "最低") to vital.min,
                        str(R.string.vb_r2_dtl_kpi_daily_avg, "日均") to vital.mean.roundToInt(),
                    ),
                )
            }
            TodayCardId.GOALS -> {
                val goals = goalProgress(day, targets, records)
                val complete = goals.met == goals.total
                val stats = goalLabels(context).zip(goals.fractions).map { (name, fraction) ->
                    MetricStatCell(fraction?.let(::percent) ?: "--", name)
                }
                val lamp = context?.getString(R.string.vb_r2_dtl_goals_met_lamp, goals.met, goals.total)
                    ?: "${goals.met}/${goals.total} 项达标"
                detail(
                    "${goals.met}/${goals.total}",
                    lamp,
                    bars(
                        goals.fractions.map { (it ?: 0f).coerceAtMost(1f) * 100f },
                        goalLabels(context),
                        color,
                        100f,
                        unit = "%",
                        slotLabels = goalLabels(context),
                        noDataText = noData,
                    ),
                    stats,
                    if (complete) Kind.OK else Kind.ACTIVE,
                    heroUnit = "",
                )
            }
            else -> error("No detail for $cardId")
        }
    }

    private fun cells(vararg values: Pair<String, Int?>): List<MetricStatCell> =
        values.map { (label, value) -> MetricStatCell(value?.let(Aggregate::formatCount) ?: "--", label) }

    private fun percent(fraction: Float) = "${(fraction * 100).roundToInt()}%"

    internal fun bars(
        values: List<Float>,
        labels: List<String>,
        color: Int,
        max: Float? = null,
        unit: String = "",
        slotLabels: List<String> = emptyList(),
        noDataText: String = NO_DATA,
    ): MetricMiniChart {
        val highest = values.maxOrNull() ?: 0f
        if (highest <= 0f && max == null) return MetricMiniChart.Empty(noDataText)
        return MetricMiniChart.RoundedBars(values, labels, color, max ?: highest, unit, slotLabels)
    }

    internal fun lineChart(
        bounds: Bounds,
        readings: List<Reading>,
        color: Int,
        denoise: Boolean = false,
        unit: String = "",
        hrDeadbandBpm: Double = VitaBridgeHrDownsample.DEFAULT_DEADBAND_BPM,
        showPeakLabels: Boolean = false,
        noDataText: String = NO_DATA,
    ): MetricMiniChart {
        if (readings.isEmpty()) return MetricMiniChart.Empty(noDataText)
        val length = (bounds.dayEnd - bounds.dayStart).toDouble()
        val raw = readings.map { ChartPoint(((it.second - bounds.dayStart) / length).coerceIn(0.0, 1.0), it.value.toDouble()) }
        val filtered = if (denoise) VitaBridgeHrDownsample.denoise(raw, hrDeadbandBpm) else raw
        val peakIndex = if (showPeakLabels) raw.indices.maxByOrNull { raw[it].y } else null
        val withPeak = if (peakIndex == null) filtered else filtered.toMutableList().apply {
            this[peakIndex] = raw[peakIndex]
        }
        val reduced = VitaBridgeHrDownsample.lttb(withPeak, POINT_LIMIT)
        val rawPeak = peakIndex?.let { raw[it] }
        val points = if (rawPeak != null && rawPeak !in reduced) {
            (reduced + rawPeak).sortedBy { it.x }
        } else {
            reduced
        }
        val min = points.minOf { it.y }.toFloat()
        val max = points.maxOf { it.y }.toFloat()
        return MetricMiniChart.SmoothLine(
            points.map { it.x.toFloat() to it.y.toFloat() }, hours, color, min - 1f, max + 1f,
            unit = unit, startEpochSec = bounds.dayStart, endEpochSec = bounds.dayEnd, showPeakLabels = showPeakLabels,
        )
    }

    internal fun sleepChart(bounds: Bounds, stages: List<SleepStage>, noDataText: String = NO_DATA): MetricMiniChart {
        val ordered = stages.filter { it.endTime > it.startTime && sleepLane(it.kind) != null }.sortedBy { it.startTime }
        val start = ordered.firstOrNull()?.startTime ?: return MetricMiniChart.Empty(noDataText)
        val end = ordered.maxOf { it.endTime }
        val length = (end - start).toFloat()
        val segments = ordered.mapNotNull { stage ->
            val lane = sleepLane(stage.kind) ?: return@mapNotNull null
            MetricMiniChart.SleepBlock(
                (stage.startTime - start) / length, (stage.endTime - start) / length, lane,
                startEpochSec = stage.startTime / 1000L, endEpochSec = stage.endTime / 1000L,
            )
        }
        val labels = listOf(start, start + (end - start) / 2, end).map {
            Instant.ofEpochMilli(it).atZone(bounds.zone).format(clockFormat)
        }
        return MetricMiniChart.SleepHypnogram(
            segments, labels, startEpochSec = start / 1000L, endEpochSec = end / 1000L,
        )
    }
}

