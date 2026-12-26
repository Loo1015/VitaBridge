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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.debug

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.widget.Toast
import androidx.core.content.edit
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.activities.BatteryInfoChartFragment
import nodomain.freeyourgadget.gadgetbridge.activities.BatteryMetric
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceManager
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.BatteryState
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.model.SleepStage
import nodomain.freeyourgadget.gadgetbridge.vitabridge.BmrMethod
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ScaleWeighInSnapshot
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeEnergyPeriodMath
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeImportedHistorySync
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeMetricDetailRepository
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScalePowerManager
import nodomain.freeyourgadget.gadgetbridge.vitabridge.WorkoutCategory
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ExportVendor
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ImportedDailyActivityRecord
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ImportedSleepRecord
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ImportedSleepStage
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ImportedVitalDailyRecord
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ImportedVitalMetric
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ImportedVitalPointRecord
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ImportedWeightRecord
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ImportedWorkoutRecord
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.VendorParseReport
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.VitaBridgeImportedHistoryDb
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.TodaySnapshot
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeDevicesFragment
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeEnergyDetailActivity
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.SavedTodayPlan
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayCardId
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodaySnapshotLoader
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Reversible 30-day debug preview data generator for `vitabridgeDebug` builds.
 *
 * - Seeds an isolated batch (`vb_debug_demo_seed_v1`) into [VitaBridgeImportedHistoryDb] so
 *   Today, Calendar dots, Weight detail, and Workouts have realistic data.
 * - Attaches lightweight in-memory hooks for Metric Detail (all 9 cards), Energy Detail, and
 *   Battery Info charts so every screen shows rich curves without polluting GreenDAO.
 * - Never overwrites real hardware data: hooks only fill days/series that are empty.
 */
object VitaBridgeDebugPreviewData {
    private const val PREFS_NAME = "vb_debug_preview_prefs"
    private const val KEY_ENABLED = "vb_debug_demo_data_enabled"
    private const val KEY_USER_SET = "vb_debug_demo_data_user_set"
    private const val DEMO_BATCH_ID = "vb_debug_demo_seed_v1"
    private const val DEMO_BATCH_SHA = "vb_debug_demo_seed_v1_sha256"
    private const val DEMO_PLAN_ID = "debug_all"
    private const val MOCK_BAND_ADDR = "00:DB:00:00:00:10"
    private const val MOCK_EARBUDS_ADDR = "00:DB:00:00:00:22"
    private const val MOCK_WATCH_ADDR = "00:DB:00:00:00:12"
    private const val MOCK_SCALE_ADDR = "00:DB:00:00:00:30"

    private val DEFAULT_STRESS_RANGES = intArrayOf(0, 40, 60, 80)
    private val ALL_12_CARDS = listOf(
        TodayCardId.KCAL,
        TodayCardId.STEPS,
        TodayCardId.DISTANCE,
        TodayCardId.HR,
        TodayCardId.SLEEP,
        TodayCardId.HRV,
        TodayCardId.STRESS,
        TodayCardId.SPO2,
        TodayCardId.ACTIVE_TIME,
        TodayCardId.WEIGHT,
        TodayCardId.WORKOUT,
        TodayCardId.GOALS,
    )
    private val seedExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "vb-debug-preview-seed").apply { isDaemon = true }
    }

    @Volatile
    private var virtualDevices: List<GBDevice>? = null

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    /**
     * Called reflectively from `GBApplication.onCreate()` in `vitabridgeDebug` builds so users
     * immediately land in a realistic full-ecosystem session without manual setup.
     */
    @JvmStatic
    fun bootstrapOnAppStart(context: Context) {
        if (android.os.Build.FINGERPRINT.equals("robolectric", ignoreCase = true)) return
        val appCtx = context.applicationContext ?: context
        val p = prefs(appCtx)
        val userSet = p.getBoolean(KEY_USER_SET, false)
        val pairedCount = runCatching {
            GBApplication.app().deviceManager.devices.count {
                it.address?.startsWith("00:DB:", ignoreCase = true) != true
            }
        }.getOrDefault(0)
        val shouldEnable = if (!userSet) pairedCount == 0 else p.getBoolean(KEY_ENABLED, false)
        if (!shouldEnable) return
        if (!userSet) {
            p.edit { putBoolean(KEY_ENABLED, true) }
        }
        ensureAllCardsPlanIfUnset(appCtx)
        attachMemoryHooks()
        seedExecutor.execute {
            ensureImportedBatchPresent(appCtx)
            seedScaleWeighIn(appCtx)
        }
    }

    /**
     * Auto-enables demo data on first visit to Debug UI Lab when no real hardware is paired,
     * and always re-attaches in-memory hooks after process restarts if already enabled.
     */
    fun ensureEnabledForLab(context: Context) {
        val appCtx = context.applicationContext ?: context
        val p = prefs(appCtx)
        val userSet = p.getBoolean(KEY_USER_SET, false)
        val pairedCount = runCatching {
            GBApplication.app().deviceManager.devices.count {
                it.address?.startsWith("00:DB:", ignoreCase = true) != true
            }
        }.getOrDefault(0)
        if (!userSet && pairedCount == 0) {
            enable(appCtx, markUserSet = false)
        } else if (p.getBoolean(KEY_ENABLED, false)) {
            ensureAllCardsPlanIfUnset(appCtx)
            attachMemoryHooks()
            ensureImportedBatchPresent(appCtx)
            seedScaleWeighIn(appCtx)
        }
    }

    fun enable(context: Context, markUserSet: Boolean = true) {
        val appCtx = context.applicationContext ?: context
        prefs(appCtx).edit {
            putBoolean(KEY_ENABLED, true)
            if (markUserSet) putBoolean(KEY_USER_SET, true)
        }
        ensureAllCardsPlanIfUnset(appCtx)
        attachMemoryHooks()
        seedImportedBatch(appCtx)
        seedScaleWeighIn(appCtx)
        VitaBridgeImportedHistorySync.invalidateAllCaches(appCtx)
    }

    fun disable(context: Context) {
        val appCtx = context.applicationContext ?: context
        prefs(appCtx).edit {
            putBoolean(KEY_ENABLED, false)
            putBoolean(KEY_USER_SET, true)
        }
        detachMemoryHooks()
        virtualDevices = null
        runCatching {
            VitaBridgeImportedHistoryDb.getInstance(appCtx).deleteBatch(DEMO_BATCH_ID)
        }
        VitaBridgeImportedHistorySync.invalidateAllCaches(appCtx)
    }

    fun toggle(context: Context): Boolean = if (isEnabled(context)) {
        disable(context)
        false
    } else {
        enable(context)
        true
    }

    /** Attaches all in-memory preview hooks (safe to call from main thread). */
    fun attachMemoryHooks() {
        ensureVirtualDevices()
        DeviceManager.debugVirtualDevicesProvider = java.util.function.Supplier { ensureVirtualDevices() }
        VitaBridgeDevicesFragment.debugActionHandler = ::handleVirtualDeviceAction
        VitaBridgeTodaySnapshotLoader.debugSnapshotEnhancer = ::enhanceTodaySnapshot
        VitaBridgeMetricDetailRepository.debugRecordsInjector = ::injectMetricRecords
        VitaBridgeEnergyDetailActivity.debugPreviewDaysLoader = ::loadEnergyPreviewDays
        BatteryInfoChartFragment.debugPreviewProvider = BatteryInfoChartFragment.DebugPreviewProvider { _, batteryIndex, tsFrom, tsTo ->
            buildBatteryPreview(batteryIndex, tsFrom, tsTo)
        }
    }

    fun detachMemoryHooks() {
        DeviceManager.debugVirtualDevicesProvider = null
        VitaBridgeDevicesFragment.debugActionHandler = null
        VitaBridgeTodaySnapshotLoader.debugSnapshotEnhancer = null
        VitaBridgeMetricDetailRepository.debugRecordsInjector = null
        VitaBridgeEnergyDetailActivity.debugPreviewDaysLoader = null
        BatteryInfoChartFragment.debugPreviewProvider = null
    }

    private fun ensureVirtualDevices(): List<GBDevice> {
        virtualDevices?.let { return it }
        val band = GBDevice(
            MOCK_BAND_ADDR,
            "HONOR Band 10",
            "HONOR Band 10",
            null,
            DeviceType.HONORBAND10,
        ).apply {
            state = GBDevice.State.INITIALIZED
            firmwareVersion = "19.0.0.96"
            model = "Venice-B39S"
            setBatteryLevel(82, 0)
            setBatteryVoltage(4.02f, 0)
            setBatteryState(BatteryState.BATTERY_NORMAL, 0)
        }
        val earbuds = GBDevice(
            MOCK_EARBUDS_ADDR,
            "Galaxy Buds Pro",
            "Galaxy Buds Pro",
            null,
            DeviceType.GALAXY_BUDS_PRO,
        ).apply {
            state = GBDevice.State.INITIALIZED
            firmwareVersion = "R190XXU0AWA5"
            model = "SM-R190"
            setBatteryLevel(82, 0)
            setBatteryVoltage(4.10f, 0)
            setBatteryState(BatteryState.BATTERY_NORMAL, 0)
            setBatteryLevel(90, 1)
            setBatteryVoltage(4.15f, 1)
            setBatteryState(BatteryState.BATTERY_NORMAL, 1)
            setBatteryLevel(96, 2)
            setBatteryVoltage(4.18f, 2)
            setBatteryState(BatteryState.BATTERY_NORMAL, 2)
        }
        val watch = GBDevice(
            MOCK_WATCH_ADDR,
            "Amazfit Balance",
            "Amazfit Balance",
            null,
            DeviceType.AMAZFITBALANCE,
        ).apply {
            state = GBDevice.State.NOT_CONNECTED
            firmwareVersion = "3.25.5.1"
            model = "A2287"
        }
        val scale = GBDevice(
            MOCK_SCALE_ADDR,
            "MI SCALE2",
            "MI SCALE2",
            null,
            DeviceType.MICOMPOSITIONSCALE,
        ).apply {
            state = GBDevice.State.NOT_CONNECTED
            firmwareVersion = "1.0.2"
            model = "XMTZC04HM"
        }
        return listOf(band, earbuds, watch, scale).also { virtualDevices = it }
    }

    private fun handleVirtualDeviceAction(ctx: Context, device: GBDevice, action: String): Boolean {
        val virt = ensureVirtualDevices()
        val match = virt.firstOrNull { it.address.equals(device.address, ignoreCase = true) } ?: return false
        var devicesChanged = false
        when (action) {
            "connect" -> {
                match.state = GBDevice.State.INITIALIZED
                when (match.address) {
                    MOCK_BAND_ADDR -> {
                        match.setBatteryLevel(82, 0)
                        match.setBatteryVoltage(4.02f, 0)
                        match.setBatteryState(BatteryState.BATTERY_NORMAL, 0)
                    }
                    MOCK_EARBUDS_ADDR -> {
                        match.setBatteryLevel(82, 0)
                        match.setBatteryVoltage(4.10f, 0)
                        match.setBatteryState(BatteryState.BATTERY_NORMAL, 0)
                        match.setBatteryLevel(90, 1)
                        match.setBatteryVoltage(4.15f, 1)
                        match.setBatteryState(BatteryState.BATTERY_NORMAL, 1)
                        match.setBatteryLevel(96, 2)
                        match.setBatteryVoltage(4.18f, 2)
                        match.setBatteryState(BatteryState.BATTERY_NORMAL, 2)
                    }
                    else -> {
                        match.setBatteryLevel(74, 0)
                        match.setBatteryVoltage(3.96f, 0)
                        match.setBatteryState(BatteryState.BATTERY_NORMAL, 0)
                    }
                }
                Toast.makeText(ctx, "${match.aliasOrName} 已连接（模拟）", Toast.LENGTH_SHORT).show()
                devicesChanged = true
            }
            "disconnect" -> {
                match.state = GBDevice.State.NOT_CONNECTED
                Toast.makeText(ctx, "${match.aliasOrName} 已断开（模拟）", Toast.LENGTH_SHORT).show()
                devicesChanged = true
            }
            "sync", "tile:sync_now" -> {
                VitaBridgePrefs(ctx).recordDeviceSync(match.address, System.currentTimeMillis())
                Toast.makeText(ctx, "${match.aliasOrName} 已同步（模拟数据）", Toast.LENGTH_SHORT).show()
            }
            "wake", "tile:wake_scale" -> {
                VitaBridgeScalePowerManager.triggerTemporaryWake(ctx, match)
                Toast.makeText(ctx, "${match.aliasOrName} 已唤醒（模拟 5 分钟）", Toast.LENGTH_SHORT).show()
                devicesChanged = true
            }
            "tile:find_device" -> {
                Toast.makeText(ctx, "${match.aliasOrName} 正在振铃查找（模拟）", Toast.LENGTH_SHORT).show()
            }
            "tile:heart_rate" -> {
                Toast.makeText(ctx, "${match.aliasOrName} 实时心率：72 bpm（模拟）", Toast.LENGTH_SHORT).show()
            }
            else -> return false
        }
        if (devicesChanged) {
            LocalBroadcastManager.getInstance(ctx.applicationContext)
                .sendBroadcast(Intent(DeviceManager.ACTION_DEVICES_CHANGED))
        }
        return true
    }

    private fun enhanceTodaySnapshot(day: LocalDate, snapshot: TodaySnapshot): TodaySnapshot {
        val seed = seedFor(day)
        val devices = if (snapshot.devices.isNotEmpty()) snapshot.devices else ensureVirtualDevices()
        val hrv = snapshot.hrv ?: TodaySnapshot.HrvData(
            weeklyAverage = 56,
            lastNight = 48 + (seed % 18),
        )
        val kcal = snapshot.kcal?.takeIf { it.active > 0 } ?: run {
            val isToday = day == LocalDate.now()
            val progress = if (isToday) 0.78f else 1f
            val resting = (1_590 * progress).roundToInt()
            val neat = ((300 + (seed % 260)) * progress).roundToInt()
            val workout = if (seed % 2 == 0) 260 + (seed % 220) else 0
            val active = neat + workout
            TodaySnapshot.KcalData(total = resting + active, active = active, resting = resting)
        }
        val available = buildSet {
            addAll(snapshot.availableIds)
            add(TodayCardId.HRV)
            add(TodayCardId.KCAL)
        }
        return snapshot.copy(
            devices = devices,
            hrv = hrv,
            kcal = kcal,
            availableIds = available,
        )
    }

    private fun ensureAllCardsPlanIfUnset(context: Context) {
        val prefs = VitaBridgePrefs(context)
        if (prefs.todayPreset.isBlank()) {
            val plan = SavedTodayPlan(
                id = DEMO_PLAN_ID,
                name = "全指标验收",
                order = ALL_12_CARDS,
                enabled = ALL_12_CARDS.toSet(),
            )
            prefs.saveTodayLayout("plan:$DEMO_PLAN_ID", listOf(plan), clearLegacy = false)
        }
    }

    private fun seedScaleWeighIn(context: Context) {
        runCatching {
            val prefs = VitaBridgePrefs(context)
            if (prefs.lastDeviceSyncMs(MOCK_BAND_ADDR) <= 0L) {
                prefs.recordDeviceSync(MOCK_BAND_ADDR, System.currentTimeMillis() - 12 * 60_000L)
            }
            val store = VitaBridgeHealthStore(context)
            if (store.getScaleWeighIn(MOCK_SCALE_ADDR) == null) {
                val tsMs = LocalDate.now().atTime(7, 35).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                store.recordScaleWeighIn(
                    ScaleWeighInSnapshot(
                        deviceAddress = MOCK_SCALE_ADDR,
                        deviceName = "MI SCALE2",
                        timestampMs = tsMs,
                        weightKg = 69.8f,
                        fieldsWritten = 5,
                    ),
                )
            }
        }
    }

    private fun ensureImportedBatchPresent(context: Context) {
        val hasBatch = runCatching {
            VitaBridgeImportedHistoryDb.getInstance(context).listBatches().any { it.batchId == DEMO_BATCH_ID }
        }.getOrDefault(false)
        if (!hasBatch) {
            seedImportedBatch(context)
            VitaBridgeImportedHistorySync.invalidateAllCaches(context)
        }
    }

    private fun seedImportedBatch(context: Context) {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val nowMs = System.currentTimeMillis()
        val db = VitaBridgeImportedHistoryDb.getInstance(context)
        runCatching {
            db.commitImport(
                batchId = DEMO_BATCH_ID,
                vendor = ExportVendor.MI_FITNESS,
                fileName = "vitabridge-debug-preview.json",
                fileSha256 = DEMO_BATCH_SHA,
                importedAtMs = nowMs,
                zoneId = zone,
                replaceBatchId = DEMO_BATCH_ID,
            ) { sink ->
                // 30 days of activity + weights
                for (daysAgo in 0 until 30) {
                    val date = today.minusDays(daysAgo.toLong())
                    val dateStr = date.toString()
                    val seed = seedFor(date)
                    val steps = 5_200 + (seed % 6_800)
                    val distM = (steps * 0.74f).roundToInt()
                    val activeMin = (steps / 135).coerceIn(28, 98)
                    val activeKcal = (steps * 0.042f).roundToInt() + if (daysAgo % 3 == 0) 240 else 0

                    sink.onDailyActivity(
                        ImportedDailyActivityRecord(
                            localDate = dateStr,
                            steps = steps,
                            distanceMeters = distM,
                            activeKcal = activeKcal,
                            activeMinutes = activeMin,
                            sourceVendor = ExportVendor.MI_FITNESS,
                        ),
                    )

                    if (daysAgo % 2 == 0 || daysAgo == 0) {
                        val tsMs = date.atTime(7, 35).atZone(zone).toInstant().toEpochMilli()
                        val weight = 70.6f - (29 - daysAgo) * 0.04f + ((seed % 7) - 3) * 0.08f
                        val measuredFat = daysAgo % 4 == 0
                        val fat = if (measuredFat) 19.2f - (29 - daysAgo) * 0.02f + ((seed % 5) - 2) * 0.1f else null
                        sink.onWeight(
                            ImportedWeightRecord(
                                timestampMs = tsMs,
                                weightKg = ((weight * 10f).roundToInt() / 10f),
                                bodyFatPct = fat?.let { (it * 10f).roundToInt() / 10f },
                                muscleMassKg = if (measuredFat) 53.6f else null,
                                waterPct = if (measuredFat) 58.2f else null,
                                boneMassKg = if (measuredFat) 3.1f else null,
                                bmrKcal = if (measuredFat) 1_610 else null,
                                bmi = ((weight / (1.76f * 1.76f)) * 10f).roundToInt() / 10f,
                                sourceVendor = ExportVendor.MI_FITNESS,
                            ),
                        )
                    }
                }

                // 14 days of sleep (with stages + occasional nap) and vitals (HR, RHR, Stress, SpO2)
                for (daysAgo in 0 until 14) {
                    val date = today.minusDays(daysAgo.toLong())
                    val dateStr = date.toString()
                    val seed = seedFor(date)

                    val sleepStartMs = date.minusDays(1).atTime(23, 25 + (seed % 25)).atZone(zone).toInstant().toEpochMilli()
                    val deepMin = 82 + (seed % 34)
                    val remMin = 92 + ((seed / 3) % 28)
                    val lightMin = 215 + ((seed / 7) % 45)
                    val awakeMin = 12 + (seed % 14)
                    val totalMin = deepMin + remMin + lightMin
                    val sleepEndMs = sleepStartMs + (totalMin + awakeMin) * 60_000L
                    val stages = buildImportedSleepStages(sleepStartMs, deepMin, remMin, lightMin, awakeMin)
                    sink.onSleep(
                        ImportedSleepRecord(
                            localDate = dateStr,
                            startMs = sleepStartMs,
                            endMs = sleepEndMs,
                            isNap = false,
                            totalMinutes = totalMin,
                            deepMinutes = deepMin,
                            lightMinutes = lightMin,
                            remMinutes = remMin,
                            awakeMinutes = awakeMin,
                            awakeCount = 2,
                            score = 76 + (seed % 18),
                            stages = stages,
                            sourceVendor = ExportVendor.MI_FITNESS,
                        ),
                    )
                    if (daysAgo % 4 == 1) {
                        val napStart = date.atTime(13, 15).atZone(zone).toInstant().toEpochMilli()
                        sink.onSleep(
                            ImportedSleepRecord(
                                localDate = dateStr,
                                startMs = napStart,
                                endMs = napStart + 28 * 60_000L,
                                isNap = true,
                                totalMinutes = 28,
                                deepMinutes = 6,
                                lightMinutes = 22,
                                remMinutes = 0,
                                awakeMinutes = 0,
                                sourceVendor = ExportVendor.MI_FITNESS,
                            ),
                        )
                    }

                    // Daily vitals
                    val rhr = 55 + (seed % 7)
                    val avgHr = 68 + (seed % 9)
                    val minHr = rhr - 3
                    val maxHr = 128 + (seed % 36)
                    val latestTs = date.atTime(20, 0).atZone(zone).toInstant().toEpochMilli()
                    sink.onVitalDaily(
                        ImportedVitalDailyRecord(
                            localDate = dateStr,
                            metric = ImportedVitalMetric.HEART_RATE,
                            avgValue = avgHr.toFloat(),
                            minValue = minHr,
                            maxValue = maxHr,
                            latestValue = 72 + (seed % 10),
                            latestTimestampMs = latestTs,
                            sampleCount = 48,
                            sourceVendor = ExportVendor.MI_FITNESS,
                        ),
                    )
                    sink.onVitalDaily(
                        ImportedVitalDailyRecord(
                            localDate = dateStr,
                            metric = ImportedVitalMetric.RESTING_HR,
                            avgValue = rhr.toFloat(),
                            minValue = rhr,
                            maxValue = rhr,
                            latestValue = rhr,
                            latestTimestampMs = latestTs,
                            sampleCount = 1,
                            sourceVendor = ExportVendor.MI_FITNESS,
                        ),
                    )
                    val avgStress = 31 + (seed % 20)
                    sink.onVitalDaily(
                        ImportedVitalDailyRecord(
                            localDate = dateStr,
                            metric = ImportedVitalMetric.STRESS,
                            avgValue = avgStress.toFloat(),
                            minValue = 18 + (seed % 8),
                            maxValue = 62 + (seed % 22),
                            latestValue = avgStress + 3,
                            latestTimestampMs = latestTs,
                            sampleCount = 24,
                            sourceVendor = ExportVendor.MI_FITNESS,
                        ),
                    )
                    val avgSpo2 = 96.5f + (seed % 3) * 0.4f
                    sink.onVitalDaily(
                        ImportedVitalDailyRecord(
                            localDate = dateStr,
                            metric = ImportedVitalMetric.SPO2,
                            avgValue = avgSpo2,
                            minValue = 94 + (seed % 2),
                            maxValue = 99,
                            latestValue = 97 + (seed % 2),
                            latestTimestampMs = latestTs,
                            sampleCount = 24,
                            sourceVendor = ExportVendor.MI_FITNESS,
                        ),
                    )

                    // Intraday points for the latest 3 days
                    if (daysAgo < 3) {
                        val dayStartMs = date.atStartOfDay(zone).toInstant().toEpochMilli()
                        for (h in 0 until 24) {
                            val tMs = dayStartMs + h * 3_600_000L + 1_800_000L
                            val hrVal = (avgHr - 8 + sin(h / 24.0 * Math.PI * 2.0 - 1.2) * 14 + (seed % 5)).roundToInt().coerceIn(50, 165)
                            sink.onVitalPoint(
                                ImportedVitalPointRecord(
                                    localDate = dateStr,
                                    metric = ImportedVitalMetric.HEART_RATE,
                                    timestampMs = tMs,
                                    value = hrVal,
                                    sourceVendor = ExportVendor.MI_FITNESS,
                                ),
                            )
                            val stressVal = (avgStress + sin((h - 8) / 14.0 * Math.PI) * 18 + ((seed + h) % 7 - 3)).roundToInt().coerceIn(14, 88)
                            sink.onVitalPoint(
                                ImportedVitalPointRecord(
                                    localDate = dateStr,
                                    metric = ImportedVitalMetric.STRESS,
                                    timestampMs = tMs,
                                    value = stressVal,
                                    sourceVendor = ExportVendor.MI_FITNESS,
                                ),
                            )
                            val spo2Val = (97 + sin(h / 12.0 * Math.PI) * 1.4).roundToInt().coerceIn(94, 99)
                            sink.onVitalPoint(
                                ImportedVitalPointRecord(
                                    localDate = dateStr,
                                    metric = ImportedVitalMetric.SPO2,
                                    timestampMs = tMs,
                                    value = spo2Val,
                                    sourceVendor = ExportVendor.MI_FITNESS,
                                ),
                            )
                        }
                    }
                }

                // 6 workouts over the past 14 days
                val workoutOffsets = listOf(0, 2, 4, 7, 10, 13)
                workoutOffsets.forEachIndexed { idx, daysAgo ->
                    val date = today.minusDays(daysAgo.toLong())
                    val startMs = date.atTime(18, 30).atZone(zone).toInstant().toEpochMilli()
                    val durationSec = 2_100 + (idx % 3) * 600
                    val category = when (idx % 3) {
                        0 -> WorkoutCategory.RUNNING
                        1 -> WorkoutCategory.CYCLING
                        else -> WorkoutCategory.STRENGTH
                    }
                    sink.onWorkout(
                        ImportedWorkoutRecord(
                            localDate = date.toString(),
                            startMs = startMs,
                            endMs = startMs + durationSec * 1_000L,
                            durationSec = durationSec,
                            category = category,
                            sportTypeKey = category.name.lowercase(),
                            distanceMeters = when (category) {
                                WorkoutCategory.RUNNING -> 5_200.0 + idx * 450.0
                                WorkoutCategory.CYCLING -> 16_800.0 + idx * 1_200.0
                                else -> null
                            },
                            activeKcal = 280 + idx * 45,
                            avgHeartRate = 136 + (idx % 3) * 9,
                            maxHeartRate = 166 + (idx % 3) * 7,
                            avgSpeedMps = if (category == WorkoutCategory.RUNNING) 2.85 else null,
                            elevationGainMeters = if (category == WorkoutCategory.RUNNING) 42.0 else null,
                            avgCadenceSpm = if (category == WorkoutCategory.RUNNING) 172 else null,
                            sourceVendor = ExportVendor.MI_FITNESS,
                        ),
                    )
                }

                VendorParseReport(
                    vendor = ExportVendor.MI_FITNESS,
                    detectedFiles = listOf("vitabridge-debug-preview.json"),
                )
            }
        }
    }

    private fun injectMetricRecords(
        cardId: TodayCardId,
        bounds: VitaBridgeMetricDetailRepository.Bounds,
        targets: VitaBridgeMetricDetailRepository.Targets,
        records: VitaBridgeMetricDetailRepository.Records,
    ) {
        val stepLenCm = targets.stepLengthCm.coerceAtLeast(60)
        var d = bounds.first
        while (!d.isAfter(bounds.last)) {
            val seed = seedFor(d)
            if (cardId in setOf(TodayCardId.STEPS, TodayCardId.DISTANCE, TodayCardId.ACTIVE_TIME, TodayCardId.GOALS)) {
                if (d !in records.movement) {
                    val steps = (5_200 + (seed % 6_800)).toLong()
                    val km = steps * stepLenCm / 100_000f
                    val activeSec = ((steps / 135L).coerceIn(28L, 98L)) * 60L
                    records.movement[d] = VitaBridgeMetricDetailRepository.Movement(
                        steps = steps,
                        km = km,
                        activeSeconds = activeSec,
                    )
                }
            }
            if (cardId == TodayCardId.SLEEP || cardId == TodayCardId.GOALS) {
                if (d !in records.sleep) {
                    val deepMin = 82 + (seed % 34)
                    val remMin = 92 + ((seed / 3) % 28)
                    val lightMin = 215 + ((seed / 7) % 45)
                    val awakeMin = 12 + (seed % 14)
                    val totalMin = deepMin + remMin + lightMin
                    val mainStages = if (d == bounds.day) {
                        val sleepStartMs = d.minusDays(1).atTime(23, 25).atZone(bounds.zone).toInstant().toEpochMilli()
                        buildSleepStages(sleepStartMs, deepMin, remMin, lightMin, awakeMin)
                    } else {
                        emptyList()
                    }
                    records.sleep[d] = VitaBridgeMetricDetailRepository.Night(
                        total = totalMin,
                        stages = listOf(awakeMin, remMin, lightMin, deepMin),
                        mainStages = mainStages,
                        awakeCount = 2,
                    )
                    if (d == bounds.day && records.sleepScore == null) {
                        records.sleepScore = 84
                    }
                }
            }
            when (cardId) {
                TodayCardId.HR -> {
                    if (d !in records.vitals) {
                        val rhr = 55 + (seed % 7)
                        val avg = 68 + (seed % 9)
                        val min = rhr - 3
                        val max = 132 + (seed % 32)
                        records.vitals[d] = VitaBridgeMetricDetailRepository.Vitals(
                            latest = 72 + (seed % 10),
                            mean = avg.toFloat(),
                            min = min,
                            max = max,
                            count = 48,
                        )
                        records.recordExtrema(d, min, max)
                    }
                }
                TodayCardId.STRESS -> {
                    if (d !in records.vitals) {
                        val avg = 31 + (seed % 20)
                        val min = 18 + (seed % 8)
                        val max = 64 + (seed % 22)
                        records.vitals[d] = VitaBridgeMetricDetailRepository.Vitals(
                            latest = avg + 3,
                            mean = avg.toFloat(),
                            min = min,
                            max = max,
                            count = 24,
                        )
                        records.recordExtrema(d, min, max)
                    }
                }
                TodayCardId.SPO2 -> {
                    if (d !in records.vitals) {
                        val avg = 96.6f + (seed % 3) * 0.4f
                        val min = 94 + (seed % 2)
                        val max = 99
                        records.vitals[d] = VitaBridgeMetricDetailRepository.Vitals(
                            latest = 97 + (seed % 2),
                            mean = avg,
                            min = min,
                            max = max,
                            count = 24,
                        )
                        records.recordExtrema(d, min, max)
                    }
                }
                TodayCardId.HRV -> {
                    if (d !in records.hrvValueDailyMean) {
                        val hrvMs = 46 + (seed % 24)
                        records.hrvValueDailyMean[d] = hrvMs
                        records.hrvValueLatest[d] = bounds.startOf(d) + 7 * 3_600L to (hrvMs + (seed % 5) - 2)
                    }
                }
                else -> Unit
            }
            d = d.plusDays(1)
        }

        val daySeed = seedFor(bounds.day)
        when (cardId) {
            TodayCardId.STEPS, TodayCardId.DISTANCE, TodayCardId.ACTIVE_TIME -> {
                if (records.hourlySteps.all { it <= 0f }) {
                    val weights = floatArrayOf(
                        0f, 0f, 0f, 0f, 0f, 0f, 0.2f, 0.6f, 1.3f, 0.9f, 0.5f, 1.1f,
                        1.4f, 0.7f, 0.6f, 0.8f, 1.0f, 1.5f, 1.8f, 1.1f, 0.7f, 0.4f, 0.2f, 0f,
                    )
                    val movement = records.movement[bounds.day]
                    val totalSteps = (movement?.steps ?: 8_400L).toFloat()
                    val sumW = weights.sum().coerceAtLeast(1f)
                    for (h in 0 until 24) {
                        val s = totalSteps * (weights[h] / sumW)
                        records.hourlySteps[h] = s
                        records.hourlyKm[h] = s * stepLenCm / 100_000f
                        records.hourlyActive[h] = if (s > 180f) (s / 130f).coerceAtMost(20f) else 0f
                    }
                }
            }
            TodayCardId.HR -> {
                if (records.dayReadings.isEmpty()) {
                    for (i in 0 until 48) {
                        val sec = bounds.dayStart + i * 1_800L + 900L
                        val hour = i / 2.0
                        val workoutBump = if (hour in 18.0..19.5) 48.0 else 0.0
                        val bpm = (64 + sin((hour - 6.0) / 18.0 * Math.PI * 2.0) * 12 + workoutBump + ((daySeed + i * 7) % 9 - 4))
                            .roundToInt()
                            .coerceIn(50, 172)
                        records.dayReadings.add(VitaBridgeMetricDetailRepository.Reading(sec, bpm))
                    }
                }
                if (records.resting == null) {
                    records.resting = 55 + (daySeed % 7)
                }
            }
            TodayCardId.STRESS -> {
                if (records.dayReadings.isEmpty()) {
                    for (i in 0 until 32) {
                        val sec = bounds.dayStart + i * 2_700L + 900L
                        val hour = i * 0.75
                        val stress = (34 + sin((hour - 9.0) / 14.0 * Math.PI) * 20 + ((daySeed + i * 5) % 11 - 5))
                            .roundToInt()
                            .coerceIn(14, 86)
                        records.dayReadings.add(VitaBridgeMetricDetailRepository.Reading(sec, stress))
                    }
                }
                if (records.stressRanges == null) {
                    records.stressRanges = DEFAULT_STRESS_RANGES
                }
            }
            TodayCardId.SPO2 -> {
                if (records.dayReadings.isEmpty()) {
                    for (i in 0 until 24) {
                        val sec = bounds.dayStart + i * 3_600L + 1_800L
                        val spo2 = (97 + sin((i - 4.0) / 12.0 * Math.PI) * 1.4 + ((daySeed + i) % 3 - 1) * 0.5)
                            .roundToInt()
                            .coerceIn(94, 99)
                        records.dayReadings.add(VitaBridgeMetricDetailRepository.Reading(sec, spo2))
                    }
                }
            }
            TodayCardId.HRV -> {
                if (records.dayReadings.isEmpty()) {
                    for (i in 0 until 20) {
                        val sec = bounds.dayStart + (i * 1_800L) + 2_000L
                        val hrv = (52 + sin(i / 6.0) * 11 + ((daySeed + i * 3) % 9 - 4)).roundToInt().coerceIn(32, 88)
                        records.dayReadings.add(VitaBridgeMetricDetailRepository.Reading(sec, hrv))
                    }
                }
            }
            else -> Unit
        }
    }

    private fun loadEnergyPreviewDays(dates: List<LocalDate>, @Suppress("UNUSED_PARAMETER") zone: ZoneId): List<VitaBridgeEnergyPeriodMath.Day> {
        val today = LocalDate.now()
        return dates.map { date ->
            val seed = seedFor(date)
            val progress = if (date == today) 0.78f else 1f
            val resting = (1_590 * progress).roundToInt()
            val neat = ((300 + (seed % 260)) * progress).roundToInt()
            val workout = if (seed % 2 == 0) 260 + (seed % 220) else 0
            VitaBridgeEnergyPeriodMath.Day(
                date = date,
                restingKcal = resting,
                neatKcal = neat,
                workoutKcal = workout,
                bmrMethod = BmrMethod.MIFFLIN_ST_JEOR,
                hasActivitySource = true,
            )
        }
    }

    private fun buildBatteryPreview(
        batteryIndex: Int,
        tsFrom: Int,
        tsTo: Int,
    ): Map<BatteryMetric, List<BatteryMetric.Sample>> {
        val start = minOf(tsFrom, tsTo - 3_600)
        val span = (tsTo - start).coerceAtLeast(3_600)
        val count = 28
        val baseOffset = (batteryIndex * 9).coerceAtMost(24)
        val levelSamples = ArrayList<BatteryMetric.Sample>(count)
        val voltageSamples = ArrayList<BatteryMetric.Sample>(count)
        for (i in 0 until count) {
            val t = start + ((span.toLong() * i) / (count - 1)).toInt()
            val frac = i.toFloat() / (count - 1)
            val pct = when {
                frac < 0.55f -> (98f - frac * 112f - baseOffset * 0.4f)
                frac < 0.65f -> (36f + (frac - 0.55f) * 620f)
                else -> (98f - (frac - 0.65f) * 62f - baseOffset * 0.25f)
            }.coerceIn(18f, 100f)
            val volt = 3.55f + (pct / 100f) * 0.65f
            levelSamples.add(BatteryMetric.Sample(t, pct.roundToInt().toFloat()))
            voltageSamples.add(BatteryMetric.Sample(t, (volt * 100f).roundToInt() / 100f))
        }
        return mapOf(
            BatteryMetric.LEVEL to levelSamples,
            BatteryMetric.VOLTAGE to voltageSamples,
        )
    }

    private fun buildImportedSleepStages(
        startMs: Long,
        deepMin: Int,
        remMin: Int,
        lightMin: Int,
        awakeMin: Int,
    ): List<ImportedSleepStage> {
        val stages = mutableListOf<ImportedSleepStage>()
        var cursor = startMs
        fun push(stage: String, minutes: Int) {
            if (minutes <= 0) return
            val end = cursor + minutes * 60_000L
            stages.add(ImportedSleepStage(stage, cursor, end))
            cursor = end
        }
        push(ImportedSleepStage.STAGE_LIGHT, lightMin / 5)
        push(ImportedSleepStage.STAGE_DEEP, deepMin / 2)
        push(ImportedSleepStage.STAGE_REM, remMin / 3)
        push(ImportedSleepStage.STAGE_LIGHT, lightMin / 4)
        push(ImportedSleepStage.STAGE_AWAKE, awakeMin / 2)
        push(ImportedSleepStage.STAGE_DEEP, deepMin - deepMin / 2)
        push(ImportedSleepStage.STAGE_LIGHT, lightMin / 4)
        push(ImportedSleepStage.STAGE_REM, remMin / 3)
        push(ImportedSleepStage.STAGE_AWAKE, awakeMin - awakeMin / 2)
        push(ImportedSleepStage.STAGE_LIGHT, lightMin - (lightMin / 5 + lightMin / 4 + lightMin / 4))
        push(ImportedSleepStage.STAGE_REM, remMin - (remMin / 3 + remMin / 3))
        return stages
    }

    private fun buildSleepStages(
        startMs: Long,
        deepMin: Int,
        remMin: Int,
        lightMin: Int,
        awakeMin: Int,
    ): List<SleepStage> = buildImportedSleepStages(startMs, deepMin, remMin, lightMin, awakeMin).map {
        val kind = when (it.stage) {
            ImportedSleepStage.STAGE_DEEP -> ActivityKind.DEEP_SLEEP
            ImportedSleepStage.STAGE_REM -> ActivityKind.REM_SLEEP
            ImportedSleepStage.STAGE_AWAKE -> ActivityKind.AWAKE_SLEEP
            else -> ActivityKind.LIGHT_SLEEP
        }
        SleepStage(kind, it.startMs, it.endMs)
    }

    private fun seedFor(date: LocalDate): Int = abs(date.toEpochDay().toInt() * 31 + 17)
}
