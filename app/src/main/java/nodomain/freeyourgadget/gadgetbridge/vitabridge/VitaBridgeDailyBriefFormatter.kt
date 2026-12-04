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

import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayCardId
import java.text.NumberFormat
import java.time.LocalDate
import java.util.Locale

/** Data available for a brand-neutral daily health brief. */
data class DailyBriefInput(
    val date: LocalDate,
    val steps: Int? = null,
    val sleepText: String? = null,
    val restingHr: Int? = null,
    val spo2Percent: Int? = null,
    val stressScore: Int? = null,
    val activeKcal: Int? = null,
    val workoutSummary: String? = null,
    val averageHr: Int? = null,
    val maxHr: Int? = null,
    val minHr: Int? = null,
    val totalKcal: Int? = null,
    val restingKcal: Int? = null,
)

/** Pure-Kotlin formatter for a concise, brand-neutral Chinese daily health brief. */
object VitaBridgeDailyBriefFormatter {

    private val defaultOrder = listOf(
        TodayCardId.STEPS, TodayCardId.SLEEP, TodayCardId.HR, TodayCardId.SPO2,
        TodayCardId.STRESS, TodayCardId.KCAL, TodayCardId.WORKOUT,
    )

    fun format(input: DailyBriefInput): String = format(input, defaultOrder, defaultOrder.toSet())

    fun format(input: DailyBriefInput, order: List<TodayCardId>, enabled: Set<TodayCardId>): String = buildList {
        add("VitaBridge 健康简报 · ${input.date}")
        for (id in order) {
            if (id !in enabled) continue
            val line = when (id) {
                TodayCardId.STEPS -> input.steps?.let { "步数：$it" }
                TodayCardId.SLEEP -> input.sleepText?.takeIf { it.isNotBlank() }?.let { "睡眠：$it" }
                TodayCardId.HR -> heartRate(input)
                TodayCardId.SPO2 -> input.spo2Percent?.let { "血氧：$it%" }
                TodayCardId.STRESS -> input.stressScore?.let { "压力：$it" }
                TodayCardId.KCAL -> calories(input)
                TodayCardId.WORKOUT -> input.workoutSummary?.takeIf { it.isNotBlank() }?.let { "运动：$it" }
                else -> null
            }
            if (line != null) add(line)
        }
        if (size == 1) add("今日暂无同步数据")
    }.joinToString("\n")

    private fun heartRate(input: DailyBriefInput): String? {
        val stats = listOfNotNull(
            input.averageHr?.let { "平均 $it" },
            input.maxHr?.let { "最高 $it" },
            input.minHr?.let { "最低 $it" },
        )
        val parts = listOfNotNull(
            input.restingHr?.let { "静息 $it bpm" },
            stats.takeIf { it.isNotEmpty() }?.joinToString(" / ", postfix = " bpm"),
        )
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ", prefix = "心率：")
    }

    private fun calories(input: DailyBriefInput): String? {
        val active = input.activeKcal
        val resting = input.restingKcal
        val total = input.totalKcal ?: if (active != null && resting != null) active + resting else null
        val number = NumberFormat.getIntegerInstance(Locale.CHINA)
        if (total == null) return active?.let { "活动消耗：${number.format(it)} kcal" }

        val breakdown = if (active != null && resting != null) {
            "（活动 ${number.format(active)} + 静息 ${number.format(resting)}）"
        } else ""
        return "综合热量：${number.format(total)} kcal$breakdown"
    }
}
