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

import java.util.Locale
import kotlin.math.roundToInt

/**
 * Pure-Kotlin layout engine for the VitaBridge "Today" tab.
 *
 * No Android references here on purpose: the ordering / pairing rules and the numeric lamp
 * formatters are unit-testable on the JVM without Robolectric.
 */
object VitaBridgeTodayLayoutEngine {

    /** The 12 fixed metric cards available on the Today tab. */
    enum class TodayCardId(
        val defaultWide: Boolean,
    ) {
        KCAL(false),
        HR(false),
        SLEEP(false),
        HRV(false),
        STEPS(false),
        DISTANCE(false),
        ACTIVE_TIME(false),
        STRESS(false),
        SPO2(false),
        GOALS(true),
        WEIGHT(true),
        WORKOUT(true),
    }

    /** A row in the rendered card container. Wide rows hold exactly one card. */
    sealed class TodayRow {
        data class Pair(val left: TodayCardId, val right: TodayCardId) : TodayRow()
        data class Wide(val id: TodayCardId) : TodayRow()
    }

    /** The three audience presets. [enabled] keeps the exact display order. */
    enum class TodayPreset(
        val enabled: List<TodayCardId>,
    ) {
        GYM(
            listOf(
                TodayCardId.KCAL, TodayCardId.HR, TodayCardId.SLEEP, TodayCardId.HRV,
                TodayCardId.WEIGHT, TodayCardId.WORKOUT,
            )
        ),
        WALKER(
            listOf(
                TodayCardId.GOALS, TodayCardId.STEPS, TodayCardId.DISTANCE, TodayCardId.SLEEP,
                TodayCardId.HR, TodayCardId.WORKOUT,
            )
        ),
        RECOVERY(
            listOf(
                TodayCardId.SLEEP, TodayCardId.HRV, TodayCardId.HR, TodayCardId.STRESS,
                TodayCardId.WEIGHT,
            )
        ),
    }

    /** Persisted preset identifier understood by VitaBridgePrefs.todayPreset. */
    fun prefValue(preset: TodayPreset): String = when (preset) {
        TodayPreset.GYM -> "gym"
        TodayPreset.WALKER -> "walker"
        TodayPreset.RECOVERY -> "recovery"
    }

    fun presetFromPrefValue(value: String?): TodayPreset? = when (value) {
        "gym" -> TodayPreset.GYM
        "walker" -> TodayPreset.WALKER
        "recovery" -> TodayPreset.RECOVERY
        else -> null
    }

    /** Smart default: a scale or a recent strength session points at the gym preset. */
    fun resolveInitialPreset(
        hasScaleDevice: Boolean,
        hasRecentStrengthWorkout: Boolean,
    ): TodayPreset =
        if (hasScaleDevice || hasRecentStrengthWorkout) TodayPreset.GYM else TodayPreset.WALKER

    /**
     * Lays out [orderedEnabledIds] after dropping ids without data. Wide cards break the run and
     * occupy a whole row; an odd trailing compact card is promoted to [TodayRow.Wide] so there is
     * never a half-empty row.
     */
    fun buildRows(
        orderedEnabledIds: List<TodayCardId>,
        availableIds: Set<TodayCardId>,
    ): List<TodayRow> {
        val rows = mutableListOf<TodayRow>()
        var pending: TodayCardId? = null
        fun flush() {
            pending?.let { rows.add(TodayRow.Wide(it)) }
            pending = null
        }
        for (id in orderedEnabledIds) {
            if (id !in availableIds) continue
            if (id.defaultWide) {
                flush()
                rows.add(TodayRow.Wide(id))
            } else if (pending == null) {
                pending = id
            } else {
                rows.add(TodayRow.Pair(pending!!, id))
                pending = null
            }
        }
        flush()
        return rows
    }

    /** Flattens rows back to a single ordered id list (used after reordering in the sheet). */
    fun flattenRows(rows: List<TodayRow>): List<TodayCardId> = rows.flatMap { row ->
        when (row) {
            is TodayRow.Pair -> listOf(row.left, row.right)
            is TodayRow.Wide -> listOf(row.id)
        }
    }

    /** Default full order for each preset, disabled cards appended so the sheet can toggle them. */
    fun orderedIdsFor(preset: TodayPreset): List<TodayCardId> {
        val rest = TodayCardId.entries.filterNot { it in preset.enabled }
        return preset.enabled + rest
    }

    // ---------- Numeric lamp formatters (no subjective wording) ----------

    fun formatCount(value: Int): String = String.format(Locale.US, "%,d", value)

    fun formatDecimal(value: Float, digits: Int = 1): String =
        String.format(Locale.US, "%.${digits}f", value)

    fun formatSignedInt(value: Int, unit: String = ""): String =
        (if (value > 0) "+" else if (value < 0) "−" else "") + Math.abs(value) + unit

    fun formatSignedDecimal(value: Float, digits: Int = 1, unit: String = ""): String {
        val sign = if (value > 0f) "+" else if (value < 0f) "−" else ""
        return sign + String.format(Locale.US, "%.${digits}f", kotlin.math.abs(value)) + unit
    }

    /** Lamp text for a progress fraction, e.g. 66%. */
    fun formatPercentFraction(fraction: Float): String = "${(fraction * 100f).roundToInt()}%"

    /** Lamp text for a kcal card: "活动 570". */
    fun kcalLamp(activeKcal: Int): String = "活动 ${formatCount(activeKcal)}"

    /** Lamp text for a HR card: "静息 56". */
    fun hrLamp(restingBpm: Int): String = "静息 $restingBpm"

    /** Lamp text for a sleep card: "84 分". */
    fun sleepLamp(score: Int): String = "$score 分"

    /** Lamp text for an HRV card: "+3 ms". */
    fun hrvLamp(deltaMs: Int): String = formatSignedInt(deltaMs, " ms")

    /** Lamp text for a steps card: "66%". */
    fun stepsLamp(fraction: Float): String = formatPercentFraction(fraction)

    /** Lamp text for a distance card over goal: "+0.6 km". */
    fun distanceLamp(deltaKm: Float): String = formatSignedDecimal(deltaKm, 1, " km")

    /** Lamp text for a stress card: "均值 36". */
    fun stressLamp(average: Int): String = "均值 $average"

    /** Lamp text for a SpO2 card: "最低 95%". */
    fun spo2Lamp(lowest: Int): String = "最低 $lowest%"

    /** Lamp text for a weight card: "−0.4 kg". */
    fun weightLamp(deltaKg: Float): String = formatSignedDecimal(deltaKg, 1, " kg")

    /** Lamp text for a goals card: "2/4 项". */
    fun goalsLamp(metCount: Int, totalCount: Int): String = "$metCount/$totalCount 项"

    /** Lamp text for an active-time card: "55 分". */
    fun activeTimeLamp(minutes: Int): String = "$minutes 分"

    /** Lamp text for a sleep-duration-only card: "7h 48m". */
    fun sleepDurationLamp(totalMinutes: Int): String =
        "${totalMinutes / 60}h ${String.format(Locale.US, "%02d", totalMinutes % 60)}m"

    private val SUBJECTIVE_WORDS = listOf("良好", "优秀", "偏低", "偏高", "正常", "异常", "糟糕", "健康", "一般", "差")

    /** Test helper: true when a lamp text contains only data, never a subjective evaluation. */
    fun isNumericOnlyLamp(text: String): Boolean =
        SUBJECTIVE_WORDS.none { text.contains(it) }
}
