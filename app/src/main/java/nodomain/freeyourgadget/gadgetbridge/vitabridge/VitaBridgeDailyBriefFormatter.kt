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

import java.time.LocalDate

/** Data available for a brand-neutral daily health brief. */
data class DailyBriefInput(
    val date: LocalDate,
    val steps: Int? = null,
    val sleepText: String? = null,
    val restingHr: Int? = null,
    val spo2Percent: Int? = null,
    val stressScore: Int? = null,
    val activeKcal: Int? = null,
    val workoutSummary: String? = null
)

/** Pure-Kotlin formatter for a concise, brand-neutral Chinese daily health brief. */
object VitaBridgeDailyBriefFormatter {

    /** Formats a daily brief; all-null metrics produce a single "no data" line. */
    fun format(input: DailyBriefInput): String = buildList {
        add("VitaBridge 健康简报 · ${input.date}")
        input.steps?.let { add("步数：$it") }
        input.sleepText?.takeIf { it.isNotBlank() }?.let { add("睡眠：$it") }
        input.restingHr?.let { add("静息心率：$it bpm") }
        input.spo2Percent?.let { add("血氧：$it%") }
        input.stressScore?.let { add("压力：$it") }
        input.activeKcal?.let { add("活动消耗：$it kcal") }
        input.workoutSummary?.takeIf { it.isNotBlank() }?.let { add("运动：$it") }
        if (size == 1) add("今日暂无同步数据")
    }.joinToString("\n")
}
