package nodomain.freeyourgadget.gadgetbridge.vitabridge

import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.model.SleepStage
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricMiniChart
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeMetricDetailAggregator as Aggregate
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayCardId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class VitaBridgeMetricDetailAggregatorTest {
    @Test
    fun totalSleepUsesDurationWords() {
        assertEquals("220 小时 32 分", Aggregate.formatSleepTotalDuration(13_232))
        assertEquals("8 小时", Aggregate.formatSleepTotalDuration(480))
        assertEquals("32 分", Aggregate.formatSleepTotalDuration(32))
        assertEquals("0 分", Aggregate.formatSleepTotalDuration(0))
    }

    @Test
    fun singleSleepUsesClockFormat() {
        assertEquals("7:32", Aggregate.formatSleepSingle(452))
        assertEquals("8:00", Aggregate.formatSleepSingle(480))
        assertEquals("0:05", Aggregate.formatSleepSingle(5))
    }

    @Test
    fun countsAndDecimalsUseStablePunctuation() {
        assertEquals("12,800", Aggregate.formatCount(12_800))
        assertEquals("4.8", Aggregate.formatDecimal(4.84f))
        assertEquals("4.84", Aggregate.formatDecimal(4.84f, 2))
    }

    @Test
    fun deltaUsesPreviousDayAndMetricDirection() {
        assertEquals("较昨日 +320" to true, Aggregate.formatDelta(TodayCardId.STEPS, 6_400f, 6_080f))
        assertEquals("较昨日 −5" to true, Aggregate.formatDelta(TodayCardId.STRESS, 30f, 35f))
        assertEquals("较昨日 −32 分钟" to false, Aggregate.formatDelta(TodayCardId.SLEEP, 420f, 452f))
        assertEquals("较昨日 +6 分钟" to true, Aggregate.formatDelta(TodayCardId.ACTIVE_TIME, 36f, 30f))
        assertEquals("较昨日 −5 bpm" to true, Aggregate.formatDelta(TodayCardId.HR, 65f, 70f))
        assertEquals("分钟", Aggregate.metricUnit(TodayCardId.ACTIVE_TIME))
        assertEquals("较昨日 +0.5 km" to true, Aggregate.formatDelta(TodayCardId.DISTANCE, 4.5f, 4f))
        assertEquals("较昨日 +0" to true, Aggregate.formatDelta(TodayCardId.HRV, 60f, 60f))
        assertEquals(null to false, Aggregate.formatDelta(TodayCardId.SPO2, 98f, null))
    }

    @Test
    fun positiveBarsHaveVisibleMinimumAndClampBothEnds() {
        assertEquals(0f, Aggregate.computeBarFraction(0f, 0f, 0f), 0f)
        assertEquals(0f, Aggregate.computeBarFraction(-1f, 0f, 10f), 0f)
        assertEquals(0.5f, Aggregate.computeBarFraction(3f, 3f, 3f), 0f)
        assertEquals(0.5f, Aggregate.computeBarFraction(3f, 4f, 2f), 0f)
        assertEquals(0.06f, Aggregate.computeBarFraction(80f, 80f, 100f), 0f)
        assertEquals(0.06f, Aggregate.computeBarFraction(1f, 0f, 100f), 0f)
        assertEquals(0.25f, Aggregate.computeBarFraction(25f, 0f, 100f), 0f)
        assertEquals(0.5f, Aggregate.computeBarFraction(90f, 80f, 100f), 0f)
        assertEquals(1f, Aggregate.computeBarFraction(110f, 80f, 100f), 0f)
    }

    @Test
    fun stepsKpisUseRecordedAverageAndCalendarDayGoalDenominator() {
        val summary = Aggregate.buildPeriodSummary(TodayCardId.STEPS, MetricDetailRange.WEEK, listOf(6_400f, 8_000f), 7, 1)
        assertEquals("本周汇总", summary.sectionTitle)
        assertEquals("近 7 天", summary.spanLabel)
        assertEquals(listOf(
            MetricKpiCell("合计", "14,400", "步"),
            MetricKpiCell("日均", "7,200", "步"),
            MetricKpiCell("峰值", "8,000", "步"),
            MetricKpiCell("达标", "1 / 7", "天"),
        ), summary.kpis)
        assertEquals("有 1 天达到目标，占 14%。", summary.verdictPrefix + summary.verdictHighlight + summary.verdictSuffix)
    }

    @Test
    fun sleepKpisUseDifferentFormatsForTotalsAndNightlyValues() {
        val summary = Aggregate.buildPeriodSummary(TodayCardId.SLEEP, MetricDetailRange.MONTH, listOf(452f, 486f), 30, 2)
        assertEquals("近 30 天", summary.spanLabel)
        assertEquals(listOf(
            MetricKpiCell("合计", "15 小时 38 分"),
            MetricKpiCell("日均", "7:49"),
            MetricKpiCell("最长一夜", "8:06"),
            MetricKpiCell("达标", "2 / 30", "天"),
        ), summary.kpis)
    }

    @Test
    fun heartRateOxygenStressAndHrvKpisReportAveragesAndExtremes() {
        val cases = listOf(
            Triple(TodayCardId.HR, "bpm", listOf(60f, 80f)),
            Triple(TodayCardId.SPO2, "%", listOf(96f, 98f)),
            Triple(TodayCardId.STRESS, "", listOf(20f, 40f)),
            Triple(TodayCardId.HRV, "ms", listOf(30f, 50f)),
        )
        val expected = listOf(listOf("70", "168", "51"), listOf("97", "100", "89"), listOf("30", "79", "10"), listOf("40", "95", "17"))
        cases.zip(expected).forEach { (case, readings) ->
            val (card, unit, values) = case
            val summary = Aggregate.buildPeriodSummary(card, MetricDetailRange.YEAR, values, 365,
                observedMin = readings[2].toFloat(), observedMax = readings[1].toFloat())
            assertEquals("近 12 个月", summary.spanLabel)
            assertEquals(listOf(
                MetricKpiCell("日均", readings[0], unit),
                MetricKpiCell("最高", readings[1], unit),
                MetricKpiCell("最低", readings[2], unit),
                MetricKpiCell("记录", "2 / 365", "天"),
            ), summary.kpis)
        }
    }

    @Test
    fun hrvSummaryWithoutRawReadingsDoesNotUseDailyMeansAsExtrema() {
        val summary = Aggregate.buildPeriodSummary(TodayCardId.HRV, MetricDetailRange.WEEK, listOf(50f), 7)
        assertEquals(listOf("50", "--", "--", "1 / 7"), summary.kpis.map { it.value })
    }

    @Test
    fun goalsKpisPreserveARecordedZeroPercent() {
        val summary = Aggregate.buildPeriodSummary(TodayCardId.GOALS, MetricDetailRange.WEEK, listOf(0f, 50f, 100f), 7, 1)
        assertEquals(listOf(
            MetricKpiCell("日均", "50", "%"),
            MetricKpiCell("最高", "100", "%"),
            MetricKpiCell("最低", "0", "%"),
            MetricKpiCell("达标", "1 / 7", "天"),
        ), summary.kpis)
    }

    @Test
    fun emptyValuesRetainFourKpisAndAvoidInventedReadings() {
        for (card in listOf(TodayCardId.SLEEP, TodayCardId.HRV, TodayCardId.GOALS)) {
            val summary = Aggregate.buildPeriodSummary(card, MetricDetailRange.WEEK, emptyList(), 0)
            assertEquals(listOf("--", "--", "--", "0 / 0"), summary.kpis.map { it.value })
            assertEquals("暂无记录", summary.verdictHighlight)
        }
    }

    @Test
    fun recentRowSelectionKeepsItsPeriodWindow() {
        val today = LocalDate.of(2026, 12, 3)
        val repository = VitaBridgeMetricDetailRepository
        assertEquals(today.minusDays(6)..today, repository.periodWindow(today.minusDays(6), today, MetricDetailRange.WEEK))
        assertEquals(today.minusDays(29)..today, repository.periodWindow(today.minusDays(29), today, MetricDetailRange.MONTH))
        assertEquals(today.minusDays(59)..today.minusDays(30),
            repository.periodWindow(today.minusDays(30), today, MetricDetailRange.MONTH))
        assertEquals(LocalDate.of(2026, 1, 1)..today,
            repository.periodWindow(LocalDate.of(2026, 1, 15), today, MetricDetailRange.YEAR))
        assertEquals(LocalDate.of(2025, 1, 1)..LocalDate.of(2025, 12, 31),
            repository.periodWindow(LocalDate.of(2025, 12, 15), today, MetricDetailRange.YEAR))
    }

    @Test
    fun smoothLineCarriesUnitAndDayEpochBounds() {
        val day = LocalDate.of(2026, 12, 3)
        val zone = ZoneId.of("UTC")
        val bounds = VitaBridgeMetricDetailRepository.Bounds(day, day, day, zone)
        val readings = listOf(
            VitaBridgeMetricDetailRepository.Reading(bounds.dayStart + 3_600L, 72),
            VitaBridgeMetricDetailRepository.Reading(bounds.dayStart + 7_200L, 80),
        )
        val chart = VitaBridgeMetricDetailRepository.lineChart(bounds, readings, 0, unit = "bpm")
        assertTrue(chart is MetricMiniChart.SmoothLine)
        val line = chart as MetricMiniChart.SmoothLine
        assertEquals("bpm", line.unit)
        assertEquals(bounds.dayStart, line.startEpochSec)
        assertEquals(bounds.dayEnd, line.endEpochSec)
        assertEquals(2, line.points.size)
    }

    @Test
    fun labelledHeartRateLinePreservesActualMaximumThroughDenoisingAndDownsampling() {
        val day = LocalDate.of(2026, 12, 3)
        val bounds = VitaBridgeMetricDetailRepository.Bounds(day, day, day, ZoneId.of("UTC"))
        val readings = List(300) { index ->
            VitaBridgeMetricDetailRepository.Reading(bounds.dayStart + index * 60L, if (index == 144) 72 else 70)
        }
        val line = VitaBridgeMetricDetailRepository.lineChart(
            bounds, readings, 0, denoise = true, unit = "bpm", showPeakLabels = true,
        ) as MetricMiniChart.SmoothLine
        assertTrue(line.showPeakLabels)
        assertEquals(72f, line.points.maxOf { it.second }, 0f)
    }

    @Test
    fun sleepHypnogramCarriesNightAndPerBlockEpochBounds() {
        val day = LocalDate.of(2026, 12, 3)
        val zone = ZoneId.of("UTC")
        val bounds = VitaBridgeMetricDetailRepository.Bounds(day, day, day, zone)
        val startMs = bounds.dayStart * 1000L + 22 * 3_600_000L
        val stages = listOf(
            SleepStage(ActivityKind.LIGHT_SLEEP, startMs, startMs + 3_600_000L),
            SleepStage(ActivityKind.DEEP_SLEEP, startMs + 3_600_000L, startMs + 7_200_000L),
        )
        val chart = VitaBridgeMetricDetailRepository.sleepChart(bounds, stages)
        assertTrue(chart is MetricMiniChart.SleepHypnogram)
        val hypnogram = chart as MetricMiniChart.SleepHypnogram
        assertEquals(startMs / 1000L, hypnogram.startEpochSec)
        assertEquals((startMs + 7_200_000L) / 1000L, hypnogram.endEpochSec)
        assertEquals(2, hypnogram.segments.size)
        assertEquals(startMs / 1000L, hypnogram.segments[0].startEpochSec)
        assertEquals((startMs + 3_600_000L) / 1000L, hypnogram.segments[0].endEpochSec)
        assertEquals((startMs + 3_600_000L) / 1000L, hypnogram.segments[1].startEpochSec)
        assertEquals((startMs + 7_200_000L) / 1000L, hypnogram.segments[1].endEpochSec)
    }

    @Test
    fun roundedBarsCarryUnitAndPerSlotLabels() {
        val chart = VitaBridgeMetricDetailRepository.bars(
            listOf(100f, 200f, 300f), listOf("00", "12", "24"), 0, unit = "步",
            slotLabels = listOf("00:00", "12:00", "23:00"),
        )
        assertTrue(chart is MetricMiniChart.RoundedBars)
        val rounded = chart as MetricMiniChart.RoundedBars
        assertEquals("步", rounded.unit)
        assertEquals(listOf("00:00", "12:00", "23:00"), rounded.slotLabels)
        assertEquals(3, rounded.slotLabels.size)
        assertEquals(rounded.values.size, rounded.slotLabels.size)
    }

    @Test
    fun chartMetadataDefaultsAreBackwardsCompatible() {
        val line = MetricMiniChart.SmoothLine(listOf(0f to 1f), listOf("00"), 0, 0f, 2f)
        assertEquals("", line.unit)
        assertEquals(null, line.startEpochSec)
        assertEquals(null, line.endEpochSec)
        val block = MetricMiniChart.SleepBlock(0f, 1f, 2)
        assertEquals(null, block.startEpochSec)
        assertEquals(null, block.endEpochSec)
        val bars = MetricMiniChart.RoundedBars(listOf(1f), listOf("00"), 0, 1f)
        assertEquals("", bars.unit)
        assertEquals(emptyList<String>(), bars.slotLabels)
    }
}
