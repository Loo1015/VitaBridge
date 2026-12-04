package nodomain.freeyourgadget.gadgetbridge.vitabridge

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VitaBridgeEnergyPeriodMathTest {
    @Test
    fun calendarPeriodsStartOnMondayOrFirstOfMonthOrYear() {
        val selected = LocalDate.of(2024, 1, 1)
        val sunday = selected.minusDays(1)
        assertEquals(LocalDate.of(2023, 12, 25), VitaBridgeEnergyPeriodMath.start(sunday, MetricDetailRange.WEEK))
        assertEquals(LocalDate.of(2023, 12, 1), VitaBridgeEnergyPeriodMath.start(sunday, MetricDetailRange.MONTH))
        assertEquals(LocalDate.of(2023, 1, 1), VitaBridgeEnergyPeriodMath.start(sunday, MetricDetailRange.YEAR))
        assertEquals(selected, VitaBridgeEnergyPeriodMath.start(selected, MetricDetailRange.WEEK))
    }

    @Test
    fun restingOnlyDaysContributeToEstimatesButNotActivityCoverage() {
        val first = LocalDate.of(2024, 2, 28)
        val resting = VitaBridgeEnergyPeriodMath.Day(first, 1500, 0, 0, BmrMethod.KATCH_MCARDLE, false)
        val active = resting.copy(date = first.plusDays(1), neatKcal = 151, workoutKcal = 200, hasActivitySource = true)
        val summary = requireNotNull(VitaBridgeEnergyPeriodMath.summarize(listOf(resting, active)))
        assertEquals(3351L, summary.totalKcal)
        assertEquals(1676L, summary.averageKcal)
        assertEquals(3000L, summary.restingKcal)
        assertEquals(151L, summary.neatKcal)
        assertEquals(200L, summary.workoutKcal)
        assertEquals(active, summary.highest)
        assertEquals(resting, summary.lowest)
        assertEquals(1, summary.coveredDays)
        assertNull(VitaBridgeEnergyPeriodMath.summarize(emptyList()))
    }
}
