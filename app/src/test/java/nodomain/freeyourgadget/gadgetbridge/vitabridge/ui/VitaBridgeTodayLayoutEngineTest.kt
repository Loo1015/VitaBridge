package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayCardId
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayPreset
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayRow

class VitaBridgeTodayLayoutEngineTest {
    private val E = VitaBridgeTodayLayoutEngine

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
