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
import java.util.Locale

/**
 * Formats upstream Health Connect sync progress and completion strings into concise,
 * user-friendly localized messages without leaking raw Kotlin record class names,
 * uppercase enums, ISO timestamps, or zero-count entries.
 */
object VitaBridgeHcStatusFormatter {

    private data class LocalizedLabel(val zh: String, val en: String) {
        fun pick(isZh: Boolean): String = if (isZh) zh else en
    }

    private val TIME_REGEX = Regex("""\b(\d{1,2}:\d{2})\b""")
    private val PAREN_CONTENT_REGEX = Regex("""[（(]([^()（）]+)[)）]""")
    private val STAT_PAIR_REGEX = Regex("""([A-Za-z0-9_]+)\s*[:：]\s*(\d+)""")
    private val ISO_RANGE_REGEX = Regex("""[:：]?\s*\d{4}-\d{2}-\d{2}T[^\s]*(?:\s*(?:到|to|-)\s*\d{4}-\d{2}-\d{2}T[^\s]*)?""")

    private val DATA_TYPE_LABELS = mapOf(
        "ACTIVITY" to LocalizedLabel("活动", "Activity"),
        "SLEEP" to LocalizedLabel("睡眠", "Sleep"),
        "WORKOUTS" to LocalizedLabel("运动", "Workouts"),
        "WEIGHT" to LocalizedLabel("体重", "Weight"),
        "BODY_COMPOSITION" to LocalizedLabel("体成分", "Body composition"),
        "SPO2" to LocalizedLabel("血氧", "SpO2"),
        "HRV" to LocalizedLabel("心率变异性", "HRV"),
        "RESTING_HEART_RATE" to LocalizedLabel("静息心率", "Resting heart rate"),
        "RESPIRATORY_RATE" to LocalizedLabel("呼吸频率", "Respiratory rate"),
        "VO2MAX" to LocalizedLabel("最大摄氧量", "VO2 max"),
        "TEMPERATURE" to LocalizedLabel("体温", "Temperature"),
        "BASAL_METABOLIC_RATE" to LocalizedLabel("基础代谢", "BMR"),
        "BLOOD_PRESSURE" to LocalizedLabel("血压", "Blood pressure"),
        "BLOOD_GLUCOSE" to LocalizedLabel("血糖", "Blood glucose"),
        "HYDRATION" to LocalizedLabel("饮水", "Hydration"),
    )

    private val RECORD_TYPE_LABELS = mapOf(
        "StepsRecord" to LocalizedLabel("步数", "Steps"),
        "HeartRate" to LocalizedLabel("心率", "Heart rate"),
        "HeartRateRecord" to LocalizedLabel("心率", "Heart rate"),
        "ActiveCaloriesBurnedRecord" to LocalizedLabel("活动热量", "Active calories"),
        "TotalCaloriesBurnedRecord" to LocalizedLabel("总热量", "Total calories"),
        "DistanceRecord" to LocalizedLabel("距离", "Distance"),
        "Sleep" to LocalizedLabel("睡眠", "Sleep"),
        "SleepSessionRecord" to LocalizedLabel("睡眠", "Sleep"),
        "Workout" to LocalizedLabel("运动", "Workouts"),
        "ExerciseSessionRecord" to LocalizedLabel("运动", "Workouts"),
        "WeightRecord" to LocalizedLabel("体重", "Weight"),
        "BodyComposition" to LocalizedLabel("体成分", "Body composition"),
        "BodyFatRecord" to LocalizedLabel("体成分", "Body composition"),
        "LeanBodyMassRecord" to LocalizedLabel("体成分", "Body composition"),
        "BoneMassRecord" to LocalizedLabel("体成分", "Body composition"),
        "BodyWaterMassRecord" to LocalizedLabel("体成分", "Body composition"),
        "OxygenSaturationRecord" to LocalizedLabel("血氧", "SpO2"),
        "HeartRateVariabilityRmssdRecord" to LocalizedLabel("HRV", "HRV"),
        "RestingHeartRateRecord" to LocalizedLabel("静息心率", "Resting heart rate"),
        "RespiratoryRateRecord" to LocalizedLabel("呼吸频率", "Respiratory rate"),
        "Vo2MaxRecord" to LocalizedLabel("最大摄氧量", "VO2 max"),
        "Temperature" to LocalizedLabel("体温", "Temperature"),
        "BodyTemperatureRecord" to LocalizedLabel("体温", "Temperature"),
        "SkinTemperatureRecord" to LocalizedLabel("皮肤温度", "Skin temperature"),
        "BasalMetabolicRateRecord" to LocalizedLabel("基础代谢", "BMR"),
        "BloodPressureRecord" to LocalizedLabel("血压", "Blood pressure"),
        "BloodGlucoseRecord" to LocalizedLabel("血糖", "Blood glucose"),
        "HydrationRecord" to LocalizedLabel("饮水", "Hydration"),
    )

    fun format(
        context: Context,
        rawStatus: String?,
        activeProgress: String? = null,
    ): String = format(rawStatus, activeProgress, resolveLocale(context))

    @JvmOverloads
    fun format(
        rawStatus: String?,
        activeProgress: String? = null,
        locale: Locale = Locale.SIMPLIFIED_CHINESE,
    ): String {
        val isZh = locale.language.equals("zh", ignoreCase = true)
        if (!activeProgress.isNullOrBlank()) {
            return formatActiveProgress(activeProgress.trim(), isZh)
        }
        val raw = rawStatus?.trim().orEmpty()
        if (raw.isEmpty() || raw.equals("Ready", ignoreCase = true) || raw == "就绪" || raw == "已就绪") {
            return if (isZh) "已就绪" else "Ready"
        }

        val timePrefix = TIME_REGEX.find(raw)?.groupValues?.get(1)?.let { "$it " }.orEmpty()

        val hasError = raw.contains("错误") ||
            raw.contains("失败") ||
            raw.contains("被拒") ||
            raw.contains("error", ignoreCase = true) ||
            raw.contains("failed", ignoreCase = true) ||
            raw.contains("denied", ignoreCase = true) ||
            raw.contains("exception", ignoreCase = true)

        if (hasError) {
            return if (isZh) {
                "${timePrefix}同步遇到问题，请检查权限后重试"
            } else {
                "${timePrefix}Sync issue; check permissions and retry"
            }
        }

        // Parse parenthesized stats like "(StepsRecord: 48, HeartRate: 12, Sleep: 0)"
        val parenMatches = PAREN_CONTENT_REGEX.findAll(raw).toList()
        for (match in parenMatches) {
            val inner = match.groupValues[1]
            val pairs = STAT_PAIR_REGEX.findAll(inner).toList()
            if (pairs.isNotEmpty()) {
                val aggregated = linkedMapOf<String, Int>()
                for (pair in pairs) {
                    val key = pair.groupValues[1]
                    val count = pair.groupValues[2].toIntOrNull() ?: 0
                    if (count > 0) {
                        val label = RECORD_TYPE_LABELS[key]?.pick(isZh)
                            ?: DATA_TYPE_LABELS[key.uppercase()]?.pick(isZh)
                            ?: key
                        aggregated[label] = (aggregated[label] ?: 0) + count
                    }
                }
                return if (aggregated.isEmpty()) {
                    if (isZh) "${timePrefix}已同步 · 暂无新增数据" else "${timePrefix}Synced · No new records"
                } else {
                    val entries = aggregated.entries.toList()
                    if (isZh) {
                        val head = entries.take(4).joinToString("、") { "${it.key} ${it.value}" }
                        val suffix = if (entries.size > 4) " 等" else ""
                        "${timePrefix}已同步 · $head$suffix"
                    } else {
                        val head = entries.take(4).joinToString(", ") { "${it.key} ${it.value}" }
                        val suffix = if (entries.size > 4) ", …" else ""
                        "${timePrefix}Synced · $head$suffix"
                    }
                }
            }
        }

        if (raw.contains("没有可同步的数据") || raw.contains("no data", ignoreCase = true)) {
            return if (isZh) "${timePrefix}已同步 · 暂无新增数据" else "${timePrefix}Synced · No new records"
        }
        if (raw.contains("完成了") || raw.contains("Finished", ignoreCase = true)) {
            return if (isZh) "${timePrefix}已同步" else "${timePrefix}Synced"
        }
        if (raw.contains("正在同步") || raw.contains("Syncing", ignoreCase = true)) {
            return formatActiveProgress(raw, isZh)
        }
        return raw
    }

    private fun formatActiveProgress(progress: String, isZh: Boolean): String {
        if (progress == "正在同步…" || progress == "Syncing…") {
            return if (isZh) "正在同步…" else "Syncing…"
        }
        if (progress == "等待同步" || progress == "Waiting to sync") {
            return if (isZh) "等待同步" else "Waiting to sync"
        }
        var cleaned = ISO_RANGE_REGEX.replace(progress, "").trim()
            .trimEnd(':', '：', '-', ' ')

        var matchedType: String? = null
        for ((enumName, label) in DATA_TYPE_LABELS) {
            val regex = Regex("""\b$enumName\b""")
            if (regex.containsMatchIn(cleaned)) {
                matchedType = label.pick(isZh)
                cleaned = regex.replace(cleaned, "").trim()
                break
            }
        }

        cleaned = cleaned
            .removePrefix("正在同步")
            .removePrefix("Syncing")
            .trim()
            .trimStart(':', '：', ' ')
            .trimEnd(':', '：', '·', '-', ' ')

        return if (isZh) {
            when {
                cleaned.isNotBlank() && matchedType != null -> "正在同步：$cleaned · $matchedType"
                cleaned.isNotBlank() -> "正在同步：$cleaned"
                matchedType != null -> "正在同步：$matchedType"
                else -> "正在同步…"
            }
        } else {
            when {
                cleaned.isNotBlank() && matchedType != null -> "Syncing: $cleaned · $matchedType"
                cleaned.isNotBlank() -> "Syncing: $cleaned"
                matchedType != null -> "Syncing: $matchedType"
                else -> "Syncing…"
            }
        }
    }

    private fun resolveLocale(context: Context): Locale {
        val locales = context.resources.configuration.locales
        return if (!locales.isEmpty) locales[0] else Locale.getDefault()
    }
}
