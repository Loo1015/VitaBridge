package nodomain.freeyourgadget.gadgetbridge.vitabridge

import java.time.LocalDate
import kotlin.math.roundToLong

internal object VitaBridgeEnergyPeriodMath {
    data class Day(
        val date: LocalDate,
        val restingKcal: Int,
        val neatKcal: Int,
        val workoutKcal: Int,
        val bmrMethod: BmrMethod,
        val hasActivitySource: Boolean,
    ) {
        val totalKcal: Int get() = restingKcal + neatKcal + workoutKcal
    }

    data class Summary(
        val restingKcal: Long,
        val neatKcal: Long,
        val workoutKcal: Long,
        val averageKcal: Long,
        val highest: Day,
        val lowest: Day,
        val coveredDays: Int,
    ) {
        val totalKcal: Long get() = restingKcal + neatKcal + workoutKcal
    }

    fun start(end: LocalDate, range: MetricDetailRange): LocalDate = when (range) {
        MetricDetailRange.WEEK -> end.minusDays(end.dayOfWeek.value - 1L)
        MetricDetailRange.MONTH -> end.withDayOfMonth(1)
        MetricDetailRange.YEAR -> end.withDayOfYear(1)
    }

    fun summarize(days: List<Day>): Summary? {
        val highest = days.maxByOrNull { it.totalKcal } ?: return null
        return Summary(
            restingKcal = days.sumOf { it.restingKcal.toLong() },
            neatKcal = days.sumOf { it.neatKcal.toLong() },
            workoutKcal = days.sumOf { it.workoutKcal.toLong() },
            averageKcal = days.map { it.totalKcal }.average().roundToLong(),
            highest = highest,
            lowest = days.minBy { it.totalKcal },
            coveredDays = days.count { it.hasActivitySource },
        )
    }
}
