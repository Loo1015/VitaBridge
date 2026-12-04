package nodomain.freeyourgadget.gadgetbridge.vitabridge

import androidx.annotation.ColorRes
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeStatusLampView
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayCardId
import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

enum class MetricDetailRange { WEEK, MONTH, YEAR }

enum class RowGoalState { OK, WARN, NONE }

sealed class MetricMiniChart {
    data class SmoothLine(
        val points: List<Pair<Float, Float>>,
        val xLabels: List<String>,
        @ColorRes val colorRes: Int,
        val minY: Float,
        val maxY: Float,
        val unit: String = "",
        val startEpochSec: Long? = null,
        val endEpochSec: Long? = null,
        val showPeakLabels: Boolean = false,
    ) : MetricMiniChart()

    data class SleepBlock(
        val startFraction: Float,
        val endFraction: Float,
        val lane: Int,
        val startEpochSec: Long? = null,
        val endEpochSec: Long? = null,
    )

    data class SleepHypnogram(
        val segments: List<SleepBlock>,
        val xLabels: List<String>,
        val startEpochSec: Long? = null,
        val endEpochSec: Long? = null,
    ) : MetricMiniChart()

    data class RoundedBars(
        val values: List<Float>,
        val xLabels: List<String>,
        @ColorRes val colorRes: Int,
        val maxY: Float,
        val unit: String = "",
        val slotLabels: List<String> = emptyList(),
    ) : MetricMiniChart()

    data class Empty(val message: String) : MetricMiniChart()
}

data class MetricStatCell(val value: String, val label: String)

data class MetricKpiCell(val label: String, val value: String, val unit: String = "")

data class MetricDailyRow(
    val date: LocalDate,
    val datePrimary: String,
    val dateSecondary: String,
    val valueText: String,
    val unitText: String,
    val barFraction: Float,
    val goalState: RowGoalState,
    @ColorRes val accentColorRes: Int,
    val hasData: Boolean = true,
)

data class MetricDayDetail(
    val day: LocalDate,
    val metricLabel: String,
    val heroValue: String,
    val heroUnit: String,
    val deltaText: String?,
    val deltaPositive: Boolean,
    val lampKind: VitaBridgeStatusLampView.Kind,
    val lampText: String,
    val miniChart: MetricMiniChart,
    val stats: List<MetricStatCell>,
    val hasData: Boolean,
)

data class MetricPeriodSummary(
    val sectionTitle: String,
    val spanLabel: String,
    val kpis: List<MetricKpiCell>,
    val verdictPrefix: String,
    val verdictHighlight: String,
    val verdictSuffix: String,
)

data class MetricSleepNap(
    val startMillis: Long,
    val endMillis: Long,
    val durationMinutes: Int,
    val source: String?,
)

data class MetricDetailPayload(
    val cardId: TodayCardId,
    val pageTitle: String,
    val selectedDate: LocalDate,
    val range: MetricDetailRange,
    val dayDetail: MetricDayDetail,
    val periodSummary: MetricPeriodSummary,
    val rowsSectionTitle: String,
    val rows: List<MetricDailyRow>,
    val upstreamChartTab: String?,
    val upstreamTitleRes: Int,
    val sleepNaps: List<MetricSleepNap> = emptyList(),
)

object VitaBridgeMetricDetailAggregator {
    fun formatSleepTotalDuration(totalMinutes: Int): String {
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60
        return when {
            hours == 0 -> "$minutes 分"
            minutes == 0 -> "$hours 小时"
            else -> "$hours 小时 $minutes 分"
        }
    }

    fun formatSleepSingle(minutes: Int): String =
        String.format(Locale.US, "%d:%02d", minutes / 60, minutes % 60)

    fun formatCount(value: Int): String = String.format(Locale.US, "%,d", value)

    fun formatDecimal(value: Float, decimals: Int = 1): String =
        String.format(Locale.US, "%.${decimals}f", value)

    // Zero-based charts pass minVal = 0. A positive bar has a 6% visual minimum per detail_final.html.
    fun computeBarFraction(value: Float, minVal: Float, maxVal: Float): Float = when {
        !value.isFinite() || value <= 0f -> 0f
        maxVal <= minVal -> 0.5f
        else -> ((value - minVal) / (maxVal - minVal)).coerceIn(0.06f, 1f)
    }

    fun formatDelta(cardId: TodayCardId, value: Float?, previous: Float?): Pair<String?, Boolean> {
        if (value == null || previous == null) return null to false
        val difference = value - previous
        val sign = if (difference < 0) "−" else "+"
        val magnitude = when (cardId) {
            TodayCardId.DISTANCE -> formatDecimal(abs(difference))
            else -> formatCount(abs(difference).roundToInt())
        }
        val unit = when (cardId) {
            TodayCardId.DISTANCE -> " km"
            TodayCardId.SLEEP, TodayCardId.ACTIVE_TIME -> " 分钟"
            TodayCardId.HR -> " bpm"
            TodayCardId.SPO2 -> "%"
            else -> ""
        }
        val positive = when (cardId) {
            TodayCardId.HR, TodayCardId.STRESS -> difference <= 0f
            else -> difference >= 0f
        }
        return "较昨日 $sign$magnitude$unit" to positive
    }

    fun buildPeriodSummary(
        cardId: TodayCardId,
        range: MetricDetailRange,
        values: List<Float>,
        totalDays: Int,
        goalMetDays: Int? = null,
        observedMin: Float? = null,
        observedMax: Float? = null,
    ): MetricPeriodSummary {
        val (title, span) = when (range) {
            MetricDetailRange.WEEK -> "本周汇总" to "近 7 天"
            MetricDetailRange.MONTH -> "本月汇总" to "近 30 天"
            MetricDetailRange.YEAR -> "全年汇总" to "近 12 个月"
        }
        val average = values.takeIf { it.isNotEmpty() }?.average()?.toFloat()
        fun cell(label: String, value: Float?) =
            MetricKpiCell(label, value?.let { formatMetric(cardId, it) } ?: "--", metricUnit(cardId))
        val coverage = goalMetDays ?: values.size
        val coverageCell = MetricKpiCell(
            if (goalMetDays == null) "记录" else "达标",
            "$coverage / $totalDays",
            "天",
        )
        val kpis = if (isCumulative(cardId)) {
            val sum = values.takeIf { it.isNotEmpty() }?.sum()
            val total = if (cardId == TodayCardId.SLEEP && sum != null) {
                MetricKpiCell("合计", formatSleepTotalDuration(sum.roundToInt()))
            } else {
                cell("合计", sum)
            }
            listOf(total, cell("日均", average), cell(if (cardId == TodayCardId.SLEEP) "最长一夜" else "峰值", values.maxOrNull()), coverageCell)
        } else {
            val lows = if (cardId == TodayCardId.GOALS) values.minOrNull() else observedMin
            val highs = if (cardId == TodayCardId.GOALS) values.maxOrNull() else observedMax
            listOf(cell("日均", average), cell("最高", highs), cell("最低", lows), coverageCell)
        }
        val percent = if (totalDays > 0) (100f * coverage / totalDays).roundToInt() else 0
        val verdict = when {
            values.isEmpty() -> Triple("", "暂无记录", "")
            goalMetDays == null -> Triple("有 ", "$coverage", " 天有记录，占 $percent%。")
            else -> Triple("有 ", "$coverage", " 天达到目标，占 $percent%。")
        }
        return MetricPeriodSummary(title, span, kpis, verdict.first, verdict.second, verdict.third)
    }

    internal fun isCumulative(cardId: TodayCardId): Boolean = when (cardId) {
        TodayCardId.STEPS, TodayCardId.DISTANCE, TodayCardId.ACTIVE_TIME, TodayCardId.SLEEP -> true
        else -> false
    }

    internal fun formatMetric(cardId: TodayCardId, value: Float): String = when (cardId) {
        TodayCardId.SLEEP -> formatSleepSingle(value.roundToInt())
        TodayCardId.DISTANCE -> formatDecimal(value)
        else -> formatCount(value.roundToInt())
    }

    internal fun metricUnit(cardId: TodayCardId): String = when (cardId) {
        TodayCardId.HR -> "bpm"
        TodayCardId.HRV -> "ms"
        TodayCardId.STEPS -> "步"
        TodayCardId.DISTANCE -> "km"
        TodayCardId.ACTIVE_TIME -> "分钟"
        TodayCardId.SPO2, TodayCardId.GOALS -> "%"
        else -> ""
    }
}
