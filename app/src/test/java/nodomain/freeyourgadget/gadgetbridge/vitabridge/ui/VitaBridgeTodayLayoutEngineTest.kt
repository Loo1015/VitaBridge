package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.SavedTodayPlan
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayCardId
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayPreset
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayRow

class VitaBridgeTodayLayoutEngineTest {
    private val E = VitaBridgeTodayLayoutEngine

    @Test
    fun resolvesNewlySavedPlanBySelectionWithFullOrderAndVisibility() {
        val (_, plans) = checkNotNull(E.saveAsNewPlan(emptyList(), "第一条", emptyList(), emptySet()))
        val (selection, updated) = checkNotNull(
            E.saveAsNewPlan(
                plans, "周末", listOf(TodayCardId.HR, TodayCardId.SLEEP, TodayCardId.STEPS),
                setOf(TodayCardId.STEPS, TodayCardId.HR),
            ),
        )

        val layout = E.resolveCardLayout(selection, updated)
        assertEquals(listOf(TodayCardId.HR, TodayCardId.SLEEP, TodayCardId.STEPS), layout.order.take(3))
        assertEquals(TodayCardId.entries.size, layout.order.size)
        assertEquals(listOf(TodayCardId.HR, TodayCardId.STEPS), layout.orderedEnabledIds)
    }

    @Test
    fun legacyCustomMigratesOnceAndRetainsOrderedEnabledCards() {
        val legacy = listOf(TodayCardId.HRV, TodayCardId.SLEEP, TodayCardId.HRV)
        val migrated = E.migrateLegacyCustom("custom", legacy, emptyList())
        val (selection, plans) = migrated
        val plan = plans.single()
        assertEquals("plan:plan_1", selection)
        assertEquals("我的方案", plan.name)
        assertEquals(legacy.distinct(), plan.order.take(2))
        assertEquals(12, plan.order.size)
        assertEquals(TodayCardId.entries.toSet(), plan.order.toSet())
        assertEquals(legacy.toSet(), plan.enabled)
        assertEquals(migrated, E.migrateLegacyCustom(selection, legacy, plans))
    }

    @Test
    fun migrationKeepsExplicitlyAllHiddenAndRecognizesLegacyOrderWithoutCustomFlag() {
        val (hidden, hiddenPlans) = E.migrateLegacyCustom("custom", emptyList(), emptyList())
        assertTrue(hidden.startsWith(E.PLAN_PREFIX))
        assertTrue(hiddenPlans.single().enabled.isEmpty())
        val legacy = listOf(TodayCardId.STRESS)
        val (selection, plans) = E.migrateLegacyCustom("gym", legacy, emptyList())
        assertEquals("plan:plan_1", selection)
        assertEquals(legacy.toSet(), plans.single().enabled)
        assertEquals("" to emptyList<SavedTodayPlan>(), E.migrateLegacyCustom(null, emptyList(), emptyList()))
    }

    @Test
    fun switchingToAnyOfficialTemplateAndBackPreservesTheSavedPlan() {
        val (selection, plans) = E.migrateLegacyCustom("custom", listOf(TodayCardId.HR), emptyList())
        TodayPreset.entries.forEach { preset ->
            val template = E.prefValue(preset)
            assertEquals(template to plans, E.migrateLegacyCustom(template, emptyList(), plans))
            assertEquals(preset.enabled, E.resolveActiveEnabledIds(template, plans, emptyList()))
        }
        assertEquals(listOf(TodayCardId.HR), E.resolveActiveEnabledIds(selection, plans, emptyList()))
    }

    @Test
    fun templateEditsCreateUniquePlansAndActivePlanEditsUpdateInPlace() {
        val (firstSelection, firstPlans) = E.applyUserEdit("gym", emptyList(), listOf(TodayCardId.HR), setOf(TodayCardId.HR))
        val (secondSelection, bothPlans) = E.applyUserEdit("recovery", firstPlans, listOf(TodayCardId.HRV), setOf(TodayCardId.HRV))
        assertEquals("plan:plan_1", firstSelection)
        assertEquals("plan:plan_2", secondSelection)
        assertEquals(listOf("我的方案", "方案二"), bothPlans.map { it.name })
        assertEquals(firstPlans.single(), bothPlans.first())

        val (afterEdit, updated) = E.applyUserEdit(secondSelection, bothPlans, listOf(TodayCardId.STEPS), emptySet())
        assertEquals(secondSelection, afterEdit)
        assertEquals(bothPlans.first(), updated.first())
        assertEquals(bothPlans.last().copy(order = E.normalizeOrder(listOf(TodayCardId.STEPS)), enabled = emptySet()), updated.last())
    }

    @Test
    fun saveAsIsLimitedAndTemplateEditsAtCapacityOnlyReplaceTheLastPlan() {
        val plans = (1..E.MAX_SAVED_PLANS).fold(emptyList<SavedTodayPlan>()) { saved, _ ->
            E.saveAsNewPlan(saved, E.nextDefaultName(saved), listOf(TodayCardId.HR), setOf(TodayCardId.HR))!!.second
        }
        assertEquals(listOf("我的方案", "方案二", "方案三", "方案四", "方案五"), plans.map { it.name })
        assertEquals(5, plans.map { it.id }.distinct().size)
        assertNull(E.saveAsNewPlan(plans, "超出上限", emptyList(), emptySet()))

        val (selection, updated) = E.applyUserEdit("walker", plans, listOf(TodayCardId.GOALS), setOf(TodayCardId.GOALS))
        assertEquals("plan:plan_5", selection)
        assertEquals(plans.dropLast(1), updated.dropLast(1))
        assertEquals(plans.last().id, updated.last().id)
        assertEquals(plans.last().name, updated.last().name)
        assertEquals(TodayCardId.GOALS, updated.last().order.first())
        assertEquals(setOf(TodayCardId.GOALS), updated.last().enabled)
    }

    @Test
    fun namesAndIdsAvoidCollisionsAfterDeletionAndRenamingChangesOnlyTheName() {
        val (first, plans) = E.saveAsNewPlan(emptyList(), "方案二", emptyList(), emptySet())!!
        val (second, bothPlans) = E.applyUserEdit("walker", plans, emptyList(), emptySet())
        assertEquals(listOf("方案二", "方案三"), bothPlans.map { it.name })
        val renamed = E.renamePlan(bothPlans, "plan_2", "夜班")
        assertEquals(listOf(bothPlans[0], bothPlans[1].copy(name = "夜班")), renamed)
        assertEquals(renamed, E.renamePlan(renamed, "missing", "无"))

        val (stillSecond, remaining) = E.deletePlan(renamed, first.removePrefix(E.PLAN_PREFIX), second)
        assertEquals(second, stillSecond)
        assertEquals("夜班", remaining.single().name)
        val (_, replacement) = E.saveAsNewPlan(remaining, "周末", emptyList(), emptySet())!!
        assertEquals(2, replacement.map { it.id }.distinct().size)
    }

    @Test
    fun deletingTheActivePlanFallsBackToTheFirstRemainingPlanOrThePreset() {
        val (first, one) = E.saveAsNewPlan(emptyList(), "第一条", emptyList(), emptySet())!!
        val (second, two) = E.saveAsNewPlan(one, "第二条", emptyList(), emptySet())!!
        assertEquals(first to one, E.deletePlan(two, "plan_2", second))
        assertEquals("walker" to emptyList<SavedTodayPlan>(), E.deletePlan(one, "plan_1", first))
        assertEquals("gym" to emptyList<SavedTodayPlan>(), E.deletePlan(one, "plan_1", first, TodayPreset.GYM))
        assertEquals("recovery" to one, E.deletePlan(two, "plan_2", "recovery"))
    }

    @Test
    fun reorderMovesOneCardWithoutChangingTheOtherEleven() {
        val order = E.normalizeOrder(listOf(TodayCardId.SLEEP, TodayCardId.SLEEP, TodayCardId.HRV))
        assertEquals(12, order.size)
        assertEquals(listOf(TodayCardId.SLEEP, TodayCardId.HRV), order.take(2))
        val moved = E.moveCard(order, 0, order.lastIndex)
        assertEquals(order.drop(1) + order.first(), moved)
        assertEquals(TodayCardId.entries.toSet(), moved.toSet())
        assertEquals(order, E.moveCard(moved, moved.lastIndex, 0))
        assertEquals(order, E.moveCard(order, -1, 0))
        assertEquals(order, E.moveCard(order, 0, order.size))
        assertEquals(order, E.moveCard(order, 4, 4))
    }

    @Test
    fun activePlanResolvesInSavedOrderAndIncludesEnabledCardsMissingFromPartialOrder() {
        val plan = SavedTodayPlan(
            "p", "自定义名称", listOf(TodayCardId.DISTANCE, TodayCardId.SLEEP, TodayCardId.SLEEP),
            setOf(TodayCardId.HR, TodayCardId.SLEEP, TodayCardId.KCAL),
        )
        assertEquals(
            listOf(TodayCardId.SLEEP, TodayCardId.KCAL, TodayCardId.HR),
            E.resolveActiveEnabledIds("plan:p", listOf(plan), emptyList()),
        )
        assertEquals(emptyList<TodayCardId>(),
            E.resolveActiveEnabledIds("plan:p", listOf(plan.copy(enabled = emptySet())), emptyList()))
    }

    @Test
    fun enabledResolutionHandlesLegacyAndFallsBackWhenSelectionIsMissingOrUnknown() {
        val legacy = listOf(TodayCardId.STEPS, TodayCardId.HR, TodayCardId.STEPS)
        assertEquals(legacy.distinct(), E.resolveActiveEnabledIds("custom", emptyList(), legacy))
        assertEquals(emptyList<TodayCardId>(), E.resolveActiveEnabledIds("custom", emptyList(), emptyList()))
        assertEquals(legacy.distinct(), E.resolveActiveEnabledIds("", emptyList(), legacy))
        assertEquals(TodayPreset.WALKER.enabled, E.resolveActiveEnabledIds("", emptyList(), emptyList()))
        assertEquals(TodayPreset.RECOVERY.enabled,
            E.resolveActiveEnabledIds("plan:missing", emptyList(), emptyList(), TodayPreset.RECOVERY))
        assertEquals(TodayPreset.GYM.enabled, E.resolveActiveEnabledIds("unknown", emptyList(), emptyList(), TodayPreset.GYM))
    }

    @Test
    fun gymPresetKeepsSixCardsAndClosesStepsAndGoals() {
        val preset = TodayPreset.GYM
        assertEquals(
            listOf(TodayCardId.KCAL, TodayCardId.HR, TodayCardId.SLEEP, TodayCardId.HRV, TodayCardId.WEIGHT, TodayCardId.WORKOUT),
            preset.enabled,
        )
        assertFalse(TodayCardId.STEPS in preset.enabled)
        assertFalse(TodayCardId.GOALS in preset.enabled)
    }

    @Test
    fun walkerPresetPutsGoalsAtTopAndClosesWeight() {
        val preset = TodayPreset.WALKER
        assertEquals(TodayCardId.GOALS, preset.enabled.first())
        assertEquals(
            listOf(TodayCardId.GOALS, TodayCardId.STEPS, TodayCardId.DISTANCE, TodayCardId.SLEEP, TodayCardId.HR, TodayCardId.WORKOUT),
            preset.enabled,
        )
        assertFalse(TodayCardId.WEIGHT in preset.enabled)
    }

    @Test
    fun recoveryPresetIsSleepAndRecoveryFocused() {
        assertEquals(
            listOf(TodayCardId.SLEEP, TodayCardId.HRV, TodayCardId.HR, TodayCardId.STRESS, TodayCardId.WEIGHT),
            TodayPreset.RECOVERY.enabled,
        )
    }

    @Test
    fun wideCardsOccupyWholeRowsAndCompactCardsPairInOrder() {
        val result = E.buildRows(
            listOf(TodayCardId.KCAL, TodayCardId.HR, TodayCardId.STEPS, TodayCardId.HRV),
            setOf(TodayCardId.KCAL, TodayCardId.HR, TodayCardId.STEPS, TodayCardId.HRV),
        )
        assertEquals(
            listOf(TodayRow.Pair(TodayCardId.KCAL, TodayCardId.HR), TodayRow.Pair(TodayCardId.STEPS, TodayCardId.HRV)),
            result,
        )
    }

    @Test
    fun sleepIsAlwaysFullWidthWideCard() {
        val result = E.buildRows(
            listOf(TodayCardId.KCAL, TodayCardId.HR, TodayCardId.SLEEP, TodayCardId.HRV),
            setOf(TodayCardId.KCAL, TodayCardId.HR, TodayCardId.SLEEP, TodayCardId.HRV),
        )
        assertEquals(
            listOf(
                TodayRow.Pair(TodayCardId.KCAL, TodayCardId.HR),
                TodayRow.Wide(TodayCardId.SLEEP),
                TodayRow.Wide(TodayCardId.HRV),
            ),
            result,
        )
    }

    @Test
    fun missingDataIdsAreSkippedWithoutHoles() {
        val result = E.buildRows(
            listOf(TodayCardId.KCAL, TodayCardId.HR, TodayCardId.STEPS, TodayCardId.HRV),
            setOf(TodayCardId.KCAL, TodayCardId.STEPS),
        )
        assertEquals(listOf(TodayRow.Pair(TodayCardId.KCAL, TodayCardId.STEPS)), result)
        assertEquals(listOf(TodayCardId.KCAL, TodayCardId.STEPS), E.flattenRows(result))
    }

    @Test
    fun oddTrailingCompactCardIsPromotedToWide() {
        val result = E.buildRows(
            listOf(TodayCardId.KCAL, TodayCardId.HR, TodayCardId.HRV),
            setOf(TodayCardId.KCAL, TodayCardId.HR, TodayCardId.HRV),
        )
        assertEquals(listOf(TodayRow.Pair(TodayCardId.KCAL, TodayCardId.HR), TodayRow.Wide(TodayCardId.HRV)), result)
    }

    @Test
    fun fullWidthCardInTheMiddleBreaksAndRepairsPairing() {
        val result = E.buildRows(
            listOf(TodayCardId.KCAL, TodayCardId.WEIGHT, TodayCardId.HR, TodayCardId.HRV),
            setOf(TodayCardId.KCAL, TodayCardId.WEIGHT, TodayCardId.HR, TodayCardId.HRV),
        )
        assertEquals(
            listOf(TodayRow.Wide(TodayCardId.KCAL), TodayRow.Wide(TodayCardId.WEIGHT), TodayRow.Pair(TodayCardId.HR, TodayCardId.HRV)),
            result,
        )
    }

    @Test
    fun goalsWideCardAtTopIsPreserved() {
        val result = E.buildRows(
            TodayPreset.WALKER.enabled,
            TodayPreset.WALKER.enabled.toSet(),
        )
        assertEquals(TodayRow.Wide(TodayCardId.GOALS), result.first())
        assertEquals(TodayRow.Pair(TodayCardId.STEPS, TodayCardId.DISTANCE), result[1])
        assertEquals(TodayRow.Wide(TodayCardId.WORKOUT), result.last())
    }

    @Test
    fun initialPresetHonoursScaleAndStrengthHistory() {
        assertEquals(TodayPreset.GYM, E.resolveInitialPreset(true, false))
        assertEquals(TodayPreset.GYM, E.resolveInitialPreset(false, true))
        assertEquals(TodayPreset.WALKER, E.resolveInitialPreset(false, false))
    }

    @Test
    fun presetPrefValuesRoundTrip() {
        assertEquals("gym", E.prefValue(TodayPreset.GYM))
        assertEquals("walker", E.prefValue(TodayPreset.WALKER))
        assertEquals("recovery", E.prefValue(TodayPreset.RECOVERY))
        assertEquals(TodayPreset.GYM, E.presetFromPrefValue("gym"))
        assertEquals(null, E.presetFromPrefValue("custom"))
    }

    @Test
    fun lampFormattersAreNumericAndNeverSubjective() {
        val lamps = listOf(
            E.kcalLamp(570),
            E.hrLamp(56),
            E.sleepLamp(84),
            E.hrvLamp(3),
            E.stepsLamp(0.66f),
            E.distanceLamp(0.6f),
            E.stressLamp(36),
            E.spo2Lamp(95),
            E.weightLamp(-0.4f),
            E.goalsLamp(2, 4),
            E.activeTimeLamp(55),
        )
        lamps.forEach { assertTrue(E.isNumericOnlyLamp(it)) }
        assertEquals("活动 570", lamps[0])
        assertEquals("静息 56", lamps[1])
        assertEquals("84 分", lamps[2])
        assertEquals("+3 ms", lamps[3])
        assertEquals("66%", lamps[4])
        assertEquals("+0.6 km", lamps[5])
        assertEquals("均值 36", lamps[6])
        assertEquals("最低 95%", lamps[7])
        assertEquals("−0.4 kg", lamps[8])
        assertEquals("2/4 项", lamps[9])
        assertFalse(E.isNumericOnlyLamp("状态良好"))
    }
}
