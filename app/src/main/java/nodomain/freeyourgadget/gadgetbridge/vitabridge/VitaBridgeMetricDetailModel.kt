package nodomain.freeyourgadget.gadgetbridge.vitabridge

import android.content.Context
import androidx.annotation.ColorRes
import nodomain.freeyourgadget.gadgetbridge.R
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
    fun formatSleepTotalDuration(totalMinutes: Int, context: Context? = null): String {
        val hours = totalMinutes / 60
        val minutes = totalMinutes % 60
        return when {
            hours == 0 -> context?.getString(R.string.vb_r2_dtl_dur_m, minutes) ?: "$minutes 分"
            minutes == 0 -> context?.getString(R.string.vb_r2_dtl_dur_h, hours) ?: "$hours 小时"
            else -> context?.getString(R.string.vb_r2_dtl_dur_hm, hours, minutes) ?: "$hours 小时 $minutes 分"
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

    fun formatDelta(
        cardId: TodayCardId,
        value: Float?,
        previous: Float?,
        context: Context? = null,
    ): Pair<String?, Boolean> {
        if (value == null || previous == null) return null to false
        val difference = value - previous
        val sign = if (difference < 0) "−" else "+"
        val magnitude = when (cardId) {
            TodayCardId.DISTANCE -> formatDecimal(abs(difference))
            else -> formatCount(abs(difference).roundToInt())
        }
        val unit = when (cardId) {
            TodayCardId.DISTANCE -> " km"
            TodayCardId.SLEEP, TodayCardId.ACTIVE_TIME ->
                " " + (context?.getString(R.string.vb_r2_dtl_unit_min) ?: "分钟")
            TodayCardId.HR -> " bpm"
            TodayCardId.SPO2 -> "%"
            else -> ""
        }
        val positive = when (cardId) {
            TodayCardId.HR, TodayCardId.STRESS -> difference <= 0f
            else -> difference >= 0f
        }
        val text = context?.getString(R.string.vb_r2_dtl_vs_yesterday, "$sign$magnitude$unit")
            ?: "较昨日 $sign$magnitude$unit"
        return text to positive
    }

    fun buildPeriodSummary(
        cardId: TodayCardId,
        range: MetricDetailRange,
        values: List<Float>,
        totalDays: Int,
        goalMetDays: Int? = null,
        observedMin: Float? = null,
        observedMax: Float? = null,
        context: Context? = null,
    ): MetricPeriodSummary {
        val (title, span) = when (range) {
            MetricDetailRange.WEEK ->
                (context?.getString(R.string.vb_r2_dtl_summary_week) ?: "本周汇总") to
                    (context?.getString(R.string.vb_r2_dtl_span_7d) ?: "近 7 天")
            MetricDetailRange.MONTH ->
                (context?.getString(R.string.vb_r2_dtl_summary_month) ?: "本月汇总") to
                    (context?.getString(R.string.vb_r2_dtl_span_30d) ?: "近 30 天")
            MetricDetailRange.YEAR ->
                (context?.getString(R.string.vb_r2_dtl_summary_year) ?: "全年汇总") to
                    (context?.getString(R.string.vb_r2_dtl_span_12m) ?: "近 12 个月")
        }
        val average = values.takeIf { it.isNotEmpty() }?.average()?.toFloat()
        fun cell(label: String, value: Float?) =
            MetricKpiCell(label, value?.let { formatMetric(cardId, it) } ?: "--", metricUnit(cardId, context))
        val coverage = goalMetDays ?: values.size
        val coverageLabel = if (goalMetDays == null) {
            context?.getString(R.string.vb_r2_dtl_kpi_recorded) ?: "记录"
        } else {
            context?.getString(R.string.vb_r2_dtl_kpi_goal_met) ?: "达标"
        }
        val coverageCell = MetricKpiCell(
            coverageLabel,
            "$coverage / $totalDays",
            context?.getString(R.string.vb_r2_dtl_unit_days) ?: "天",
        )
        val dailyAvgLabel = context?.getString(R.string.vb_r2_dtl_kpi_daily_avg) ?: "日均"
        val kpis = if (isCumulative(cardId)) {
            val sum = values.takeIf { it.isNotEmpty() }?.sum()
            val totalLabel = context?.getString(R.string.vb_r2_dtl_kpi_total) ?: "合计"
            val total = if (cardId == TodayCardId.SLEEP && sum != null) {
                MetricKpiCell(totalLabel, formatSleepTotalDuration(sum.roundToInt(), context))
            } else {
                cell(totalLabel, sum)
            }
            val maxLabel = if (cardId == TodayCardId.SLEEP) {
                context?.getString(R.string.vb_r2_dtl_kpi_longest_night) ?: "最长一夜"
            } else {
                context?.getString(R.string.vb_r2_dtl_kpi_peak) ?: "峰值"
            }
            listOf(total, cell(dailyAvgLabel, average), cell(maxLabel, values.maxOrNull()), coverageCell)
        } else {
            val lows = if (cardId == TodayCardId.GOALS) values.minOrNull() else observedMin
            val highs = if (cardId == TodayCardId.GOALS) values.maxOrNull() else observedMax
            val highLabel = context?.getString(R.string.vb_r2_dtl_kpi_highest) ?: "最高"
            val lowLabel = context?.getString(R.string.vb_r2_dtl_kpi_lowest) ?: "最低"
            listOf(cell(dailyAvgLabel, average), cell(highLabel, highs), cell(lowLabel, lows), coverageCell)
        }
        val percent = if (totalDays > 0) (100f * coverage / totalDays).roundToInt() else 0
        val verdict = when {
            values.isEmpty() -> Triple("", context?.getString(R.string.vb_r2_dtl_no_data) ?: "暂无记录", "")
            context == null && goalMetDays == null -> Triple("有 ", "$coverage", " 天有记录，占 $percent%。")
            context == null -> Triple("有 ", "$coverage", " 天达到目标，占 $percent%。")
            else -> splitHighlight(
                context.getString(
                    if (goalMetDays == null) R.string.vb_r2_dtl_verdict_recorded else R.string.vb_r2_dtl_verdict_goal_met,
                    VERDICT_SENTINEL,
                    percent,
                ),
                "$coverage",
            )
        }
        return MetricPeriodSummary(title, span, kpis, verdict.first, verdict.second, verdict.third)
    }

    private const val VERDICT_SENTINEL = "\u0000"

    private fun splitHighlight(formatted: String, highlight: String): Triple<String, String, String> {
        val index = formatted.indexOf(VERDICT_SENTINEL)
        return if (index >= 0) {
            Triple(
                formatted.substring(0, index),
                highlight,
                formatted.substring(index + VERDICT_SENTINEL.length),
            )
        } else {
            Triple("", formatted, "")
        }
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

    internal fun metricUnit(cardId: TodayCardId, context: Context? = null): String = when (cardId) {
        TodayCardId.HR -> "bpm"
        TodayCardId.HRV -> "ms"
        TodayCardId.STEPS -> context?.getString(R.string.vb_r2_dtl_unit_steps) ?: "步"
        TodayCardId.DISTANCE -> "km"
        TodayCardId.ACTIVE_TIME -> context?.getString(R.string.vb_r2_dtl_unit_min) ?: "分钟"
        TodayCardId.SPO2, TodayCardId.GOALS -> "%"
        else -> ""
    }
}
