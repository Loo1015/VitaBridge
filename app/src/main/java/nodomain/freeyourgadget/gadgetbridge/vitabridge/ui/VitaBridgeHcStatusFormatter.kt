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

/**
 * Formats upstream Health Connect sync progress and completion strings into concise,
 * user-friendly Chinese without leaking raw Kotlin record class names, uppercase enums,
 * ISO timestamps, or zero-count entries.
 */
object VitaBridgeHcStatusFormatter {

    private val TIME_REGEX = Regex("""\b(\d{1,2}:\d{2})\b""")
    private val PAREN_CONTENT_REGEX = Regex("""[（(]([^()（）]+)[)）]""")
    private val STAT_PAIR_REGEX = Regex("""([A-Za-z0-9_]+)\s*[:：]\s*(\d+)""")
    private val ISO_RANGE_REGEX = Regex("""[:：]?\s*\d{4}-\d{2}-\d{2}T[^\s]*(?:\s*(?:到|to|-)\s*\d{4}-\d{2}-\d{2}T[^\s]*)?""")

    private val DATA_TYPE_LABELS = mapOf(
        "ACTIVITY" to "活动",
        "SLEEP" to "睡眠",
        "WORKOUTS" to "运动",
        "WEIGHT" to "体重",
        "BODY_COMPOSITION" to "体成分",
        "SPO2" to "血氧",
        "HRV" to "心率变异性",
        "RESTING_HEART_RATE" to "静息心率",
        "RESPIRATORY_RATE" to "呼吸频率",
        "VO2MAX" to "最大摄氧量",
        "TEMPERATURE" to "体温",
        "BASAL_METABOLIC_RATE" to "基础代谢",
        "BLOOD_PRESSURE" to "血压",
        "BLOOD_GLUCOSE" to "血糖",
        "HYDRATION" to "饮水",
    )

    private val RECORD_TYPE_LABELS = mapOf(
        "StepsRecord" to "步数",
        "HeartRate" to "心率",
        "HeartRateRecord" to "心率",
        "ActiveCaloriesBurnedRecord" to "活动热量",
        "TotalCaloriesBurnedRecord" to "总热量",
        "DistanceRecord" to "距离",
        "Sleep" to "睡眠",
        "SleepSessionRecord" to "睡眠",
        "Workout" to "运动",
        "ExerciseSessionRecord" to "运动",
        "WeightRecord" to "体重",
        "BodyComposition" to "体成分",
        "BodyFatRecord" to "体成分",
        "LeanBodyMassRecord" to "体成分",
        "BoneMassRecord" to "体成分",
        "BodyWaterMassRecord" to "体成分",
        "OxygenSaturationRecord" to "血氧",
        "HeartRateVariabilityRmssdRecord" to "HRV",
        "RestingHeartRateRecord" to "静息心率",
        "RespiratoryRateRecord" to "呼吸频率",
        "Vo2MaxRecord" to "最大摄氧量",
        "Temperature" to "体温",
        "BodyTemperatureRecord" to "体温",
        "SkinTemperatureRecord" to "皮肤温度",
        "BasalMetabolicRateRecord" to "基础代谢",
        "BloodPressureRecord" to "血压",
        "BloodGlucoseRecord" to "血糖",
        "HydrationRecord" to "饮水",
    )

    fun format(rawStatus: String?, activeProgress: String? = null): String {
        if (!activeProgress.isNullOrBlank()) {
            return formatActiveProgress(activeProgress.trim())
        }
        val raw = rawStatus?.trim().orEmpty()
        if (raw.isEmpty() || raw.equals("Ready", ignoreCase = true) || raw == "就绪" || raw == "已就绪") {
            return "已就绪"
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
            return "${timePrefix}同步遇到问题，请检查权限后重试"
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
                        val label = RECORD_TYPE_LABELS[key]
                            ?: DATA_TYPE_LABELS[key.uppercase()]
                            ?: key
                        aggregated[label] = (aggregated[label] ?: 0) + count
                    }
                }
                return if (aggregated.isEmpty()) {
                    "${timePrefix}已同步 · 暂无新增数据"
                } else {
                    val entries = aggregated.entries.toList()
                    val head = entries.take(4).joinToString("、") { "${it.key} ${it.value}" }
                    val suffix = if (entries.size > 4) " 等" else ""
                    "${timePrefix}已同步 · $head$suffix"
                }
            }
        }

        if (raw.contains("没有可同步的数据") || raw.contains("no data", ignoreCase = true)) {
            return "${timePrefix}已同步 · 暂无新增数据"
        }
        if (raw.contains("完成了") || raw.contains("Finished", ignoreCase = true)) {
            return "${timePrefix}已同步"
        }
        if (raw.contains("正在同步") || raw.contains("Syncing", ignoreCase = true)) {
            return formatActiveProgress(raw)
        }
        return raw
    }

    private fun formatActiveProgress(progress: String): String {
        if (progress == "正在同步…" || progress == "等待同步") return progress
        var cleaned = ISO_RANGE_REGEX.replace(progress, "").trim()
            .trimEnd(':', '：', '-', ' ')

        var matchedType: String? = null
        for ((enumName, zh) in DATA_TYPE_LABELS) {
            val regex = Regex("""\b$enumName\b""")
            if (regex.containsMatchIn(cleaned)) {
                matchedType = zh
                cleaned = regex.replace(cleaned, "").trim()
                break
            }
        }

        cleaned = cleaned
            .removePrefix("正在同步")
            .removePrefix("Syncing")
            .trim()
            .trimStart(':', '：', ' ')
            .trimEnd(':', '：', ' ')

        return when {
            cleaned.isNotBlank() && matchedType != null -> "正在同步：$cleaned · $matchedType"
            cleaned.isNotBlank() -> "正在同步：$cleaned"
            matchedType != null -> "正在同步：$matchedType"
            else -> "正在同步…"
        }
    }
}
