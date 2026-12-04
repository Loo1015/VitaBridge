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
import nodomain.freeyourgadget.gadgetbridge.R
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Pure-Kotlin layout engine for the VitaBridge "Today" tab.
 *
 * When `context == null`, formatting helpers return default Chinese strings so ordering,
 * pairing, and numeric-lamp rules remain unit-testable on the JVM without Robolectric.
 */
object VitaBridgeTodayLayoutEngine {
    const val MAX_SAVED_PLANS = 5
    const val PLAN_PREFIX = "plan:"

    private val defaultPlanNames = listOf("我的方案", "方案二", "方案三", "方案四", "方案五")

    private fun defaultPlanNames(context: Context?): List<String> =
        if (context == null) {
            defaultPlanNames
        } else {
            listOf(
                context.getString(R.string.vb_r2_tdy_plan_default_1),
                context.getString(R.string.vb_r2_tdy_plan_default_2),
                context.getString(R.string.vb_r2_tdy_plan_default_3),
                context.getString(R.string.vb_r2_tdy_plan_default_4),
                context.getString(R.string.vb_r2_tdy_plan_default_5),
            )
        }

    data class SavedTodayPlan(
        val id: String,
        val name: String,
        val order: List<TodayCardId>,
        val enabled: Set<TodayCardId>,
    )

    data class CardLayout(val order: List<TodayCardId>, val enabled: Set<TodayCardId>) {
        val orderedEnabledIds: List<TodayCardId> get() = order.filter(enabled::contains)
    }

    fun resolveCardLayout(
        selection: String,
        plans: List<SavedTodayPlan>,
        fallbackPreset: TodayPreset = TodayPreset.WALKER,
    ): CardLayout {
        val plan = activePlan(selection, plans)
        if (plan != null) return CardLayout(normalizeOrder(plan.order), plan.enabled)
        val preset = presetFromPrefValue(selection) ?: fallbackPreset
        return CardLayout(orderedIdsFor(preset), preset.enabled.toSet())
    }

    /** The 12 fixed metric cards available on the Today tab. */
    enum class TodayCardId(
        val defaultWide: Boolean,
    ) {
        KCAL(false),
        HR(false),
        SLEEP(true),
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
    fun orderedIdsFor(preset: TodayPreset): List<TodayCardId> = normalizeOrder(preset.enabled)

    fun normalizeOrder(order: List<TodayCardId>): List<TodayCardId> =
        (order + TodayCardId.entries).distinct()

    fun activePlan(activeSelection: String, plans: List<SavedTodayPlan>): SavedTodayPlan? =
        plans.firstOrNull { activeSelection == PLAN_PREFIX + it.id }

    @JvmOverloads
    fun migrateLegacyCustom(
        presetPref: String?,
        legacyCardOrder: List<TodayCardId>,
        existingPlans: List<SavedTodayPlan>,
        context: Context? = null,
    ): Pair<String, List<SavedTodayPlan>> {
        if (presetPref != "custom" && (existingPlans.isNotEmpty() || legacyCardOrder.isEmpty())) {
            return presetPref.orEmpty() to existingPlans
        }
        val migrated = saveAsNewPlan(
            existingPlans,
            defaultPlanNames(context).first(),
            legacyCardOrder,
            legacyCardOrder.toSet(),
        )
            ?: return (PLAN_PREFIX + existingPlans.first().id) to existingPlans
        return migrated.first to (listOf(migrated.second.last()) + existingPlans)
    }

    @JvmOverloads
    fun nextDefaultName(plans: List<SavedTodayPlan>, context: Context? = null): String {
        val names = defaultPlanNames(context)
        return names.drop(plans.size).plus(names.take(plans.size))
            .firstOrNull { name -> plans.none { it.name == name } } ?: names.last()
    }

    @JvmOverloads
    fun applyUserEdit(
        activeSelection: String,
        plans: List<SavedTodayPlan>,
        newOrder: List<TodayCardId>,
        newEnabled: Set<TodayCardId>,
        context: Context? = null,
    ): Pair<String, List<SavedTodayPlan>> {
        val selected = activePlan(activeSelection, plans)
        if (selected == null) {
            saveAsNewPlan(plans, nextDefaultName(plans, context), newOrder, newEnabled)?.let { return it }
        }
        // The manager confirms this replacement when editing a template at the five-plan limit.
        val target = selected ?: plans.last()
        val updated = target.copy(order = normalizeOrder(newOrder), enabled = newEnabled.toSet())
        return (PLAN_PREFIX + target.id) to plans.map { if (it.id == target.id) updated else it }
    }

    fun saveAsNewPlan(
        plans: List<SavedTodayPlan>,
        name: String,
        order: List<TodayCardId>,
        enabled: Set<TodayCardId>,
    ): Pair<String, List<SavedTodayPlan>>? {
        if (plans.size >= MAX_SAVED_PLANS) return null
        val id = (1..MAX_SAVED_PLANS).map { "plan_$it" }.first { id -> plans.none { it.id == id } }
        val plan = SavedTodayPlan(id, name, normalizeOrder(order), enabled.toSet())
        return (PLAN_PREFIX + id) to (plans + plan)
    }

    fun renamePlan(plans: List<SavedTodayPlan>, id: String, newName: String): List<SavedTodayPlan> =
        plans.map { if (it.id == id) it.copy(name = newName) else it }

    fun deletePlan(
        plans: List<SavedTodayPlan>,
        id: String,
        activeSelection: String,
        fallbackPreset: TodayPreset = TodayPreset.WALKER,
    ): Pair<String, List<SavedTodayPlan>> {
        val remaining = plans.filterNot { it.id == id }
        val selection = if (remaining.size != plans.size && activeSelection == PLAN_PREFIX + id) {
            remaining.firstOrNull()?.let { PLAN_PREFIX + it.id } ?: prefValue(fallbackPreset)
        } else {
            activeSelection
        }
        return selection to remaining
    }

    @JvmOverloads
    fun resolveActiveEnabledIds(
        activeSelection: String,
        plans: List<SavedTodayPlan>,
        legacyCardOrder: List<TodayCardId>,
        fallbackPreset: TodayPreset = TodayPreset.WALKER,
        context: Context? = null,
    ): List<TodayCardId> {
        val (selection, migratedPlans) = migrateLegacyCustom(activeSelection, legacyCardOrder, plans, context)
        return resolveCardLayout(selection, migratedPlans, fallbackPreset).orderedEnabledIds
    }

    fun moveCard(order: List<TodayCardId>, fromIndex: Int, toIndex: Int): List<TodayCardId> {
        if (fromIndex !in order.indices || toIndex !in order.indices || fromIndex == toIndex) return order
        return order.toMutableList().apply { add(toIndex, removeAt(fromIndex)) }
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

    /** Lamp text for a kcal card: "活动 570" / "Active 570". */
    fun kcalLamp(activeKcal: Int, context: Context? = null): String {
        val formatted = formatCount(activeKcal)
        return context?.getString(R.string.vb_r2_tdy_lamp_kcal, formatted) ?: "活动 $formatted"
    }

    /** Lamp text for a HR card: "静息 56" / "Rest 56". */
    fun hrLamp(restingBpm: Int, context: Context? = null): String =
        context?.getString(R.string.vb_r2_tdy_lamp_hr, restingBpm) ?: "静息 $restingBpm"

    /** Lamp text for a sleep card: "84 分" / "84 pts". */
    fun sleepLamp(score: Int, context: Context? = null): String =
        context?.getString(R.string.vb_r2_tdy_lamp_sleep, score) ?: "$score 分"

    /** Lamp text for an HRV card: "+3 ms". */
    fun hrvLamp(deltaMs: Int): String = formatSignedInt(deltaMs, " ms")

    /** Lamp text for a steps card: "66%". */
    fun stepsLamp(fraction: Float): String = formatPercentFraction(fraction)

    /** Lamp text for a distance card over goal: "+0.6 km". */
    fun distanceLamp(deltaKm: Float): String = formatSignedDecimal(deltaKm, 1, " km")

    /** Lamp text for a stress card: "均值 36" / "Avg 36". */
    fun stressLamp(average: Int, context: Context? = null): String =
        context?.getString(R.string.vb_r2_tdy_lamp_stress, average) ?: "均值 $average"

    /** Lamp text for a SpO2 card: "最低 95%" / "Min 95%". */
    fun spo2Lamp(lowest: Int, context: Context? = null): String =
        context?.getString(R.string.vb_r2_tdy_lamp_spo2, lowest) ?: "最低 $lowest%"

    /** Lamp text for a weight card: "−0.4 kg". */
    fun weightLamp(deltaKg: Float): String = formatSignedDecimal(deltaKg, 1, " kg")

    /** Lamp text for a goals card: "2/4 项" / "2/4". */
    fun goalsLamp(metCount: Int, totalCount: Int, context: Context? = null): String =
        context?.getString(R.string.vb_r2_tdy_lamp_goals, metCount, totalCount) ?: "$metCount/$totalCount 项"

    /** Lamp text for an active-time card: "55 分" / "55 min". */
    fun activeTimeLamp(minutes: Int, context: Context? = null): String =
        context?.getString(R.string.vb_r2_tdy_lamp_active_time, minutes) ?: "$minutes 分"

    /** Lamp text for a sleep-duration-only card: "7h 48m". */
    fun sleepDurationLamp(totalMinutes: Int): String =
        "${totalMinutes / 60}h ${String.format(Locale.US, "%02d", totalMinutes % 60)}m"

    private val SUBJECTIVE_WORDS = listOf("良好", "优秀", "偏低", "偏高", "正常", "异常", "糟糕", "健康", "一般", "差")

    /** Test helper: true when a lamp text contains only data, never a subjective evaluation. */
    fun isNumericOnlyLamp(text: String): Boolean =
        SUBJECTIVE_WORDS.none { text.contains(it) }
}
