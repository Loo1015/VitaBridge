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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.util.BodyCompositionEstimates
import nodomain.freeyourgadget.gadgetbridge.util.Prefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.UnifiedWorkout
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBodyFatStabilizer
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCalorieEstimator
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWorkoutAssembler
import nodomain.freeyourgadget.gadgetbridge.vitabridge.WorkoutCategory
import nodomain.freeyourgadget.gadgetbridge.widgets.DashboardQuery
import nodomain.freeyourgadget.gadgetbridge.widgets.EmptySharedPreferences
import nodomain.freeyourgadget.gadgetbridge.widgets.WidgetConfig
import nodomain.freeyourgadget.gadgetbridge.widgets.WidgetDataScope
import nodomain.freeyourgadget.gadgetbridge.widgets.WidgetInstance
import nodomain.freeyourgadget.gadgetbridge.widgets.WidgetVariant
import nodomain.freeyourgadget.gadgetbridge.widgets.impl.ActiveTimeWidget
import nodomain.freeyourgadget.gadgetbridge.widgets.impl.CaloriesWidget
import nodomain.freeyourgadget.gadgetbridge.widgets.impl.DistanceWidget
import nodomain.freeyourgadget.gadgetbridge.widgets.impl.GoalsWidget
import nodomain.freeyourgadget.gadgetbridge.widgets.impl.HeartRateWidget
import nodomain.freeyourgadget.gadgetbridge.widgets.impl.HrvWidget
import nodomain.freeyourgadget.gadgetbridge.widgets.impl.SleepScoreWidget
import nodomain.freeyourgadget.gadgetbridge.widgets.impl.SleepWidget
import nodomain.freeyourgadget.gadgetbridge.widgets.impl.Spo2Widget
import nodomain.freeyourgadget.gadgetbridge.widgets.impl.StepsWidget
import nodomain.freeyourgadget.gadgetbridge.widgets.impl.StressData
import nodomain.freeyourgadget.gadgetbridge.widgets.impl.WeightWidget
import nodomain.freeyourgadget.gadgetbridge.widgets.impl.computeStress
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayCardId
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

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
) {
    data class KcalData(val total: Int, val active: Int, val resting: Int)
    data class HrData(val latest: Int, val resting: Int, val min: Int, val max: Int)
    data class SleepData(
        val totalMinutes: Int,
        val score: Int,
        val deepMinutes: Int,
        val lightMinutes: Int,
        val remMinutes: Int,
        val awakeMinutes: Int,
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
 * Loads [TodaySnapshot] on [Dispatchers.IO] from the project's real widget / store data sources.
 * All lookups are individually guarded: one failing source must not hide the other cards.
 */
object VitaBridgeTodaySnapshotLoader {
    private val LOG = LoggerFactory.getLogger(VitaBridgeTodaySnapshotLoader::class.java)
    private const val STREAK_LOOKBACK_DAYS = 60

    suspend fun load(context: Context, day: LocalDate): TodaySnapshot = withContext(Dispatchers.IO) {
        val query = DashboardQuery.forDay(day)
        val zone = ZoneId.systemDefault()
        val devices = GBApplication.app().deviceManager.devices
        val scope = WidgetDataScope(query, devices)
        val config = summaryConfig()

        val kcal = runCatching { loadKcal(context, scope, config, day, zone) }.getOrNull()
        val hr = runCatching { loadHr(scope, config) }.getOrNull()
        val sleep = runCatching { loadSleep(scope, config) }.getOrNull()
        val hrv = runCatching { loadHrv(scope, config) }.getOrNull()
        val steps = runCatching { loadSteps(scope, config) }.getOrNull()
        val distance = runCatching { loadDistance(scope, config) }.getOrNull()
        val activeTime = runCatching { loadActiveTime(scope, config) }.getOrNull()
        val stress = runCatching { computeStress(scope) }.getOrNull()
        val spo2 = runCatching { loadSpo2(scope, config) }.getOrNull()
        val weight = runCatching { loadWeight(scope) }.getOrNull()
        val workouts = runCatching {
            VitaBridgeWorkoutAssembler.loadUnifiedWorkouts(
                context = context,
                zoneId = zone,
                weekReferenceDate = day,
                targetDay = day,
            ).workouts
        }.getOrDefault(emptyList())
        val workout = workouts.maxByOrNull { it.startTimeMs }?.let(::mapWorkout)
        val goals = runCatching { loadGoals(steps, distance, activeTime, sleep, scope, day, zone) }.getOrNull()

        val available = buildSet {
            if (kcal != null) add(TodayCardId.KCAL)
            if (hr != null) add(TodayCardId.HR)
            if (sleep != null) add(TodayCardId.SLEEP)
            if (hrv != null) add(TodayCardId.HRV)
            if (steps != null) add(TodayCardId.STEPS)
            if (distance != null) add(TodayCardId.DISTANCE)
            if (activeTime != null) add(TodayCardId.ACTIVE_TIME)
            if (stress != null) add(TodayCardId.STRESS)
            if (spo2 != null) add(TodayCardId.SPO2)
            if (weight != null) add(TodayCardId.WEIGHT)
            if (workout != null) add(TodayCardId.WORKOUT)
            if (goals != null) add(TodayCardId.GOALS)
        }

        TodaySnapshot(
            day = day,
            devices = devices,
            availableIds = available,
            kcal = kcal,
            hr = hr,
            sleep = sleep,
            hrv = hrv,
            steps = steps,
            distance = distance,
            activeTime = activeTime,
            stress = stress,
            spo2 = spo2,
            weight = weight,
            workout = workout,
            goals = goals,
        )
    }

    private fun summaryConfig(): WidgetConfig {
        val instance = WidgetInstance("vb_today_summary", "vb_today_summary")
        // NUMBER enables history for the widgets that gate detail fields on config.needsHistory.
        return WidgetConfig(
            instance,
            Prefs(EmptySharedPreferences),
            false,
            emptySet(),
            WidgetVariant.NUMBER,
        )
    }

    private suspend fun loadKcal(
        context: Context,
        scope: WidgetDataScope,
        config: WidgetConfig,
        day: LocalDate,
        zone: ZoneId,
    ): TodaySnapshot.KcalData? {
        val profile = runCatching { VitaBridgeCalorieEstimator.loadUserProfile(context) }.getOrNull() ?: return null
        val hourlyBand = runCatching {
            CaloriesWidget.hourlyKcal(scope)
        }.getOrElse { FloatArray(24) }
        val dayWorkouts = runCatching {
            VitaBridgeWorkoutAssembler.loadUnifiedWorkouts(
                context = context, zoneId = zone, weekReferenceDate = day, targetDay = day
            ).workouts
        }.getOrDefault(emptyList())
        val elapsed = if (scope.isToday) {
            val now = LocalTime.now(zone)
            now.hour * 60 + now.minute
        } else {
            1440
        }
        val est = VitaBridgeCalorieEstimator.estimateDailyEnergy(
            date = day,
            profile = profile,
            elapsedMinutesOfDay = elapsed,
            hourlyBandActiveKcal = hourlyBand,
            dayWorkouts = dayWorkouts,
            zoneId = zone,
        )
        return TodaySnapshot.KcalData(est.totalKcal, est.totalActiveKcal, est.restingKcal)
    }

    private suspend fun loadHr(scope: WidgetDataScope, config: WidgetConfig): TodaySnapshot.HrData? {
        if (scope.devices.none { it.deviceCoordinator.supportsHeartRateMeasurement(it) }) return null
        val data = HeartRateWidget.loadData(scope, config)
        if (data.heartRate <= 0) return null
        return TodaySnapshot.HrData(
            latest = data.heartRate,
            resting = data.resting.takeIf { it > 0 } ?: data.average,
            min = data.minimum,
            max = data.maximum,
        )
    }

    private suspend fun loadSleep(scope: WidgetDataScope, config: WidgetConfig): TodaySnapshot.SleepData? {
        if (scope.devices.none { it.deviceCoordinator.supportsSleepMeasurement(it) }) return null
        val data = SleepWidget.loadData(scope, config)
        if (data.total <= 0L) return null
        val stages = data.stages ?: LongArray(4)
        val score = if (data.score > 0) data.score else runCatching { SleepScoreWidget.latestScore(scope) }.getOrDefault(-1)
        return TodaySnapshot.SleepData(
            totalMinutes = data.total.toInt(),
            score = score,
            deepMinutes = stages.getOrElse(3) { 0L }.toInt(),
            lightMinutes = stages.getOrElse(2) { 0L }.toInt(),
            remMinutes = stages.getOrElse(1) { 0L }.toInt(),
            awakeMinutes = stages.getOrElse(0) { 0L }.toInt(),
        )
    }

    private suspend fun loadHrv(scope: WidgetDataScope, config: WidgetConfig): TodaySnapshot.HrvData? {
        if (scope.devices.none { it.deviceCoordinator.supportsHrvMeasurement(it) }) return null
        val data = HrvWidget.loadData(scope, config) ?: return null
        if (data.weeklyAverage <= 0) return null
        return TodaySnapshot.HrvData(data.weeklyAverage, data.lastNight)
    }

    private suspend fun loadSteps(scope: WidgetDataScope, config: WidgetConfig): TodaySnapshot.StepsData? {
        if (scope.devices.none { it.deviceCoordinator.supportsStepCounter(it) }) return null
        val data = StepsWidget.loadData(scope, config)
        if (data.total <= 0) return null
        return TodaySnapshot.StepsData(data.total, data.goal)
    }

    private suspend fun loadDistance(scope: WidgetDataScope, config: WidgetConfig): TodaySnapshot.DistanceData? {
        if (scope.devices.none { it.deviceCoordinator.supportsStepCounter(it) }) return null
        val data = DistanceWidget.loadData(scope, config)
        if (data.total <= 0f) return null
        return TodaySnapshot.DistanceData(data.total, data.goalMeters)
    }

    private suspend fun loadActiveTime(scope: WidgetDataScope, config: WidgetConfig): TodaySnapshot.ActiveTimeData? {
        if (scope.devices.none { it.deviceCoordinator.supportsStepCounter(it) }) return null
        val data = ActiveTimeWidget.loadData(scope, config)
        if (data.total <= 0L) return null
        return TodaySnapshot.ActiveTimeData(data.total.toInt(), data.goalMinutes.toInt())
    }

    private suspend fun loadSpo2(scope: WidgetDataScope, config: WidgetConfig): TodaySnapshot.Spo2Data? {
        if (scope.devices.none { it.deviceCoordinator.supportsSpo2(it) }) return null
        val data = Spo2Widget.loadData(scope, config)
        if (data.spo2 <= 0) return null
        return TodaySnapshot.Spo2Data(data.spo2, data.lowest)
    }

    /** Weight is a last-known measurement within 90 days, matching WeightWidget.latestWeightSample. */
    private suspend fun loadWeight(scope: WidgetDataScope): TodaySnapshot.WeightData? {
        val latest = WeightWidget.latestWeightSample(scope) ?: return null
        val kg = latest.weightKg.takeIf { it in 30f..250f } ?: return null
        val weightHistory = runCatching {
            WeightWidget.history(scope) { _, sample -> sample.weightKg.takeIf { it > 0f } }
        }.getOrDefault(emptyList())
        val sparkPoints = weightHistory.map { it.value }
        val recent = weightHistory.filter { it.seconds >= scope.dayStart - 7L * 86400L }.map { it.value }
        val delta7d = if (recent.size >= 2) recent.last() - recent.first() else null

        var bodyFat: Float? = null
        var muscle: Float? = null
        runCatching {
            scope.db { db ->
                val session = db.daoSession
                val contextSamples = scope.devices.flatMap { dev ->
                    dev.deviceCoordinator.getWeightSampleProvider(dev, session)
                        ?.getAllSamples(latest.timestamp - VitaBridgeBodyFatStabilizer.LOOKBACK_WINDOW_MS, latest.timestamp)
                        .orEmpty()
                }
                val stabilized = VitaBridgeBodyFatStabilizer.stabilizeSamples(session, contextSamples)
                val effective = stabilized.lastOrNull { it.timestampMs == latest.timestamp }?.effectiveComposition
                bodyFat = effective?.bodyFatPercent?.takeIf { it in 4f..60f }
                muscle = effective?.muscleMassKg?.takeIf { it > 0f }
                if (bodyFat == null) {
                    val comp = BodyCompositionEstimates.composition(session, latest)
                    bodyFat = comp?.bodyFatPercent?.takeIf { it in 4f..60f }
                    muscle = comp?.muscleMassKg?.takeIf { it > 0f }
                }
            }
        }
        return TodaySnapshot.WeightData(
            weightKg = kg,
            bodyFatPercent = bodyFat,
            muscleMassKg = muscle,
            timestampMs = latest.timestamp,
            delta7dKg = delta7d,
            sparkPoints = sparkPoints,
        )
    }

    private fun mapWorkout(w: UnifiedWorkout): TodaySnapshot.WorkoutData {
        val start = Instant.ofEpochMilli(w.startTimeMs).atZone(ZoneId.systemDefault())
        val time = String.format(java.util.Locale.US, "%02d:%02d", start.hour, start.minute)
        val parts = mutableListOf(time, "${w.durationMinutes} 分")
        w.avgHeartRate?.takeIf { it > 0 }?.let { parts.add("均心率 $it") }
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

    /** Consecutive days up to and including [day] where all available goals were met. */
    private suspend fun loadGoals(
        steps: TodaySnapshot.StepsData?,
        distance: TodaySnapshot.DistanceData?,
        activeTime: TodaySnapshot.ActiveTimeData?,
        sleep: TodaySnapshot.SleepData?,
        scope: WidgetDataScope,
        day: LocalDate,
        zone: ZoneId,
    ): TodaySnapshot.GoalsData? {
        val goals = GoalsWidget.loadData(scope, summaryConfig()).goals
        if (goals.isEmpty()) return null
        val progress = goals.map { it.fraction }
        val metCount = goals.count { it.fraction >= 1f }
        val user = ActivityUser()
        val sleepGoalMinutes = user.sleepDurationGoal
        var streak = 0
        var cursor = day
        for (i in 0 until STREAK_LOOKBACK_DAYS) {
            val ds = WidgetDataScope(DashboardQuery.forDay(cursor), scope.devices)
            val s = if (cursor == day) steps else runCatching { stepsForDay(ds) }.getOrDefault(null)
            val d = if (cursor == day) distance else runCatching { distanceForDay(ds) }.getOrDefault(null)
            val a = if (cursor == day) activeTime else runCatching { activeForDay(ds) }.getOrDefault(null)
            val sl = if (cursor == day) sleep else runCatching { sleepForDay(ds) }.getOrDefault(null)
            val checks = listOfNotNull(
                s?.let { it.total >= it.goal && it.goal > 0 },
                d?.let { it.meters >= it.goalMeters && it.goalMeters > 0 },
                a?.let { it.minutes >= it.goalMinutes && it.goalMinutes > 0 },
                sl?.let { it.totalMinutes >= sleepGoalMinutes && sleepGoalMinutes > 0 },
            )
            if (checks.isEmpty() || checks.any { !it }) break
            streak++
            cursor = cursor.minusDays(1)
        }
        val E = VitaBridgeTodayLayoutEngine
        val goalItems = buildList {
            steps?.takeIf { it.goal > 0 }?.let {
                add(
                    TodaySnapshot.GoalRowItem(
                        label = "步数",
                        valueText = E.formatCount(it.total),
                        targetText = "/${E.formatCount(it.goal)}",
                        fraction = (it.total.toFloat() / it.goal.toFloat()).coerceIn(0f, 1.5f),
                        colorRes = nodomain.freeyourgadget.gadgetbridge.R.color.vb_leaf,
                    )
                )
            }
            distance?.takeIf { it.goalMeters > 0 }?.let {
                add(
                    TodaySnapshot.GoalRowItem(
                        label = "距离",
                        valueText = E.formatDecimal(it.meters / 1000f),
                        targetText = "/${E.formatDecimal(it.goalMeters / 1000f)} km",
                        fraction = (it.meters / it.goalMeters.toFloat()).coerceIn(0f, 1.5f),
                        colorRes = nodomain.freeyourgadget.gadgetbridge.R.color.vb_distance,
                    )
                )
            }
            activeTime?.takeIf { it.goalMinutes > 0 }?.let {
                add(
                    TodaySnapshot.GoalRowItem(
                        label = "活动",
                        valueText = "${it.minutes}",
                        targetText = "/${it.goalMinutes} 分",
                        fraction = (it.minutes.toFloat() / it.goalMinutes.toFloat()).coerceIn(0f, 1.5f),
                        colorRes = nodomain.freeyourgadget.gadgetbridge.R.color.vb_violet,
                    )
                )
            }
            sleep?.takeIf { sleepGoalMinutes > 0 }?.let {
                val curH = it.totalMinutes / 60
                val curM = it.totalMinutes % 60
                val goalH = sleepGoalMinutes / 60
                val goalM = sleepGoalMinutes % 60
                add(
                    TodaySnapshot.GoalRowItem(
                        label = "睡眠",
                        valueText = String.format(java.util.Locale.US, "%d:%02d", curH, curM),
                        targetText = String.format(java.util.Locale.US, "/%d:%02d", goalH, goalM),
                        fraction = (it.totalMinutes.toFloat() / sleepGoalMinutes.toFloat()).coerceIn(0f, 1.5f),
                        colorRes = nodomain.freeyourgadget.gadgetbridge.R.color.vb_sky,
                    )
                )
            }
        }
        val finalItems = if (goalItems.isNotEmpty()) {
            goalItems
        } else {
            val fallbackColors = intArrayOf(
                nodomain.freeyourgadget.gadgetbridge.R.color.vb_leaf,
                nodomain.freeyourgadget.gadgetbridge.R.color.vb_distance,
                nodomain.freeyourgadget.gadgetbridge.R.color.vb_violet,
                nodomain.freeyourgadget.gadgetbridge.R.color.vb_sky,
            )
            val fallbackLabels = listOf("步数", "距离", "活动", "睡眠")
            goals.take(4).mapIndexed { idx, g ->
                TodaySnapshot.GoalRowItem(
                    label = fallbackLabels.getOrElse(idx) { "目标" },
                    valueText = E.formatPercentFraction(g.fraction),
                    targetText = "",
                    fraction = g.fraction,
                    colorRes = fallbackColors[idx % fallbackColors.size],
                )
            }
        }
        val effectiveMet = finalItems.count { it.fraction >= 1f }
        return TodaySnapshot.GoalsData(
            items = finalItems,
            progress = finalItems.map { it.fraction },
            metCount = effectiveMet,
            totalCount = finalItems.size,
            streakDays = streak,
        )
    }

    private suspend fun stepsForDay(s: WidgetDataScope): TodaySnapshot.StepsData? {
        val total = s.stepsTotal()
        return if (total <= 0) null else TodaySnapshot.StepsData(total, ActivityUser().stepsGoal)
    }

    private suspend fun distanceForDay(s: WidgetDataScope): TodaySnapshot.DistanceData? {
        val total = s.distanceTotal()
        return if (total <= 0f) null else TodaySnapshot.DistanceData(total, ActivityUser().distanceGoalMeters)
    }

    private suspend fun activeForDay(s: WidgetDataScope): TodaySnapshot.ActiveTimeData? {
        val total = s.activeMinutesTotal()
        return if (total <= 0L) null else TodaySnapshot.ActiveTimeData(total.toInt(), ActivityUser().activeTimeGoalMinutes)
    }

    private suspend fun sleepForDay(s: WidgetDataScope): TodaySnapshot.SleepData? {
        val total = s.sleepMinutesTotal()
        return if (total <= 0L) null else TodaySnapshot.SleepData(total.toInt(), -1, 0, 0, 0, 0)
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
        ).workouts.any { it.category == WorkoutCategory.STRENGTH && it.startTimeMs >= today.minusDays(10).atStartOfDay(zone).toInstant().toEpochMilli() }
    }.getOrDefault(false)
}
