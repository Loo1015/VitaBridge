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
import nodomain.freeyourgadget.gadgetbridge.R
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

/** Formatter for a concise, brand-neutral daily health brief (defaults to Chinese when context is null). */
object VitaBridgeDailyBriefFormatter {

    private val defaultOrder = listOf(
        TodayCardId.STEPS, TodayCardId.SLEEP, TodayCardId.HR, TodayCardId.SPO2,
        TodayCardId.STRESS, TodayCardId.KCAL, TodayCardId.WORKOUT,
    )

    fun format(input: DailyBriefInput, context: Context? = null): String =
        format(input, defaultOrder, defaultOrder.toSet(), context)

    fun format(
        input: DailyBriefInput,
        order: List<TodayCardId>,
        enabled: Set<TodayCardId>,
        context: Context? = null,
    ): String = buildList {
        add(
            context?.getString(R.string.vb_r2_tdy_brief_header, input.date.toString())
                ?: "VitaBridge 健康简报 · ${input.date}"
        )
        for (id in order) {
            if (id !in enabled) continue
            val line = when (id) {
                TodayCardId.STEPS -> input.steps?.let {
                    context?.getString(R.string.vb_r2_tdy_brief_steps, it) ?: "步数：$it"
                }
                TodayCardId.SLEEP -> input.sleepText?.takeIf { it.isNotBlank() }?.let {
                    context?.getString(R.string.vb_r2_tdy_brief_sleep, it) ?: "睡眠：$it"
                }
                TodayCardId.HR -> heartRate(input, context)
                TodayCardId.SPO2 -> input.spo2Percent?.let {
                    context?.getString(R.string.vb_r2_tdy_brief_spo2, it) ?: "血氧：$it%"
                }
                TodayCardId.STRESS -> input.stressScore?.let {
                    context?.getString(R.string.vb_r2_tdy_brief_stress, it) ?: "压力：$it"
                }
                TodayCardId.KCAL -> calories(input, context)
                TodayCardId.WORKOUT -> input.workoutSummary?.takeIf { it.isNotBlank() }?.let {
                    context?.getString(R.string.vb_r2_tdy_brief_workout, it) ?: "运动：$it"
                }
                else -> null
            }
            if (line != null) add(line)
        }
        if (size == 1) {
            add(context?.getString(R.string.vb_r2_tdy_brief_empty) ?: "今日暂无同步数据")
        }
    }.joinToString("\n")

    private fun heartRate(input: DailyBriefInput, context: Context?): String? {
        val stats = listOfNotNull(
            input.averageHr?.let { context?.getString(R.string.vb_r2_tdy_brief_hr_avg, it) ?: "平均 $it" },
            input.maxHr?.let { context?.getString(R.string.vb_r2_tdy_brief_hr_max, it) ?: "最高 $it" },
            input.minHr?.let { context?.getString(R.string.vb_r2_tdy_brief_hr_min, it) ?: "最低 $it" },
        )
        val parts = listOfNotNull(
            input.restingHr?.let { context?.getString(R.string.vb_r2_tdy_brief_hr_rest, it) ?: "静息 $it bpm" },
            stats.takeIf { it.isNotEmpty() }?.joinToString(" / ", postfix = " bpm"),
        )
        val summary = parts.takeIf { it.isNotEmpty() }?.joinToString(" · ") ?: return null
        return context?.getString(R.string.vb_r2_tdy_brief_hr_line, summary) ?: "心率：$summary"
    }

    private fun calories(input: DailyBriefInput, context: Context?): String? {
        val active = input.activeKcal
        val resting = input.restingKcal
        val total = input.totalKcal ?: if (active != null && resting != null) active + resting else null
        val locale = context?.resources?.configuration?.locales?.get(0) ?: Locale.CHINA
        val number = NumberFormat.getIntegerInstance(locale)
        if (total == null) {
            return active?.let {
                val formatted = number.format(it)
                context?.getString(R.string.vb_r2_tdy_brief_kcal_active_only, formatted)
                    ?: "活动消耗：$formatted kcal"
            }
        }

        val totalFormatted = number.format(total)
        if (active != null && resting != null) {
            val activeFormatted = number.format(active)
            val restingFormatted = number.format(resting)
            return context?.getString(
                R.string.vb_r2_tdy_brief_kcal_total_breakdown,
                totalFormatted,
                activeFormatted,
                restingFormatted,
            ) ?: "综合热量：$totalFormatted kcal（活动 $activeFormatted + 静息 $restingFormatted）"
        }
        return context?.getString(R.string.vb_r2_tdy_brief_kcal_total, totalFormatted)
            ?: "综合热量：$totalFormatted kcal"
    }
}
