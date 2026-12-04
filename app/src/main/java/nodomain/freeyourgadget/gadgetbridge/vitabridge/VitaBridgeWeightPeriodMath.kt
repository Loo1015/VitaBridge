package nodomain.freeyourgadget.gadgetbridge.vitabridge

import java.time.LocalDate
import java.time.ZoneId

internal object VitaBridgeWeightPeriodMath {
    data class Summary(
        val deltaKg: Float?,
        val averageKg: Double,
        val minKg: Float,
        val maxKg: Float,
        val averageFat: Double?,
        val minFat: Float?,
        val maxFat: Float?,
    )

    fun window(end: LocalDate, zone: ZoneId, range: MetricDetailRange): LongRange {
        val days = when (range) {
            MetricDetailRange.WEEK -> 7L
            MetricDetailRange.MONTH -> 30L
            MetricDetailRange.YEAR -> 365L
        }
        return end.minusDays(days - 1).atStartOfDay(zone).toInstant().toEpochMilli() until
            end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    }

    fun summarize(readings: List<VitaBridgeWeightTrendMath.Reading>): Summary? {
        if (readings.isEmpty()) return null
        val weights = readings.map { it.weight }
        val measuredFat = readings.mapNotNull { reading ->
            reading.bodyFat?.takeIf { it.isMeasured }?.point?.value
        }
        return Summary(
            deltaKg = if (weights.size < 2) null else weights.last().value - weights.first().value,
            averageKg = weights.map { it.value }.average(),
            minKg = weights.minOf { it.value },
            maxKg = weights.maxOf { it.value },
            averageFat = measuredFat.takeIf { it.isNotEmpty() }?.average(),
            minFat = measuredFat.minOrNull(),
            maxFat = measuredFat.maxOrNull(),
        )
    }
}
