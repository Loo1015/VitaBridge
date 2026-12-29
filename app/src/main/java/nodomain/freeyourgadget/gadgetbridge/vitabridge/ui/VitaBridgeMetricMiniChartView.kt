package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricMiniChart
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeChartScrubMath.ScrubHit
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

class VitaBridgeMetricMiniChartView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val labels = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = runCatching { ResourcesCompat.getFont(context, R.font.vb_num) }.getOrNull() ?: Typeface.DEFAULT
        color = color(R.color.vb_ink4)
        textSize = sp(12f)
    }
    private val emptyLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = color(R.color.vb_ink3)
        textSize = sp(12f)
        textAlign = Paint.Align.CENTER
    }
    private val hair = color(R.color.vb_hair)
    private val stages = intArrayOf(
        color(R.color.vb_stage_awake), color(R.color.vb_stage_rem),
        color(R.color.vb_stage_light), color(R.color.vb_stage_deep),
    )
    private val plot = RectF()
    private var chart: MetricMiniChart? = null

    /** Active scrub target; exposed for tests and the overlay renderer. */
    internal var activeHit: ScrubHit? = null
        private set

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var downX = 0f
    private var downY = 0f
    private var horizontalScrubLocked = false
    private var verticalScrollRejected = false

    private val readout = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = runCatching { ResourcesCompat.getFont(context, R.font.vb_num) }.getOrNull() ?: Typeface.DEFAULT
        color = color(R.color.vb_ink)
        textSize = sp(12f)
    }
    private val pillBackground = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = color(R.color.vb_sheet)
    }
    private val peakLabel = Paint(readout).apply {
        textAlign = Paint.Align.CENTER
        textSize = sp(12f)
    }
    private val pillStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = color(R.color.vb_hair)
    }
    private val crosshair = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeWidth = dp(1f)
        color = color(R.color.vb_ink4)
        alpha = 128
    }
    private val dotRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = color(R.color.vb_sheet)
    }
    private val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.US)

    fun setChart(chart: MetricMiniChart) {
        this.chart = chart
        activeHit = null
        contentDescription = buildContentDescription(chart)
        invalidate()
    }

    private fun buildContentDescription(chart: MetricMiniChart): String = when (chart) {
        is MetricMiniChart.Empty -> chart.message
        is MetricMiniChart.SmoothLine -> {
            val valid = chart.points.filter { (x, y) -> x.isFinite() && y.isFinite() }
            if (valid.isEmpty()) {
                context.getString(R.string.vb_r2_dtl_chart_line_desc_empty)
            } else {
                val minText = valueText(valid.minOf { it.second }) + chart.unit
                val maxText = valueText(valid.maxOf { it.second }) + chart.unit
                context.getString(R.string.vb_r2_dtl_chart_line_desc, valid.size, minText, maxText)
            }
        }
        is MetricMiniChart.RoundedBars -> {
            val active = chart.values.filter { it.isFinite() && it > 0f }
            if (active.isEmpty()) {
                context.getString(R.string.vb_r2_dtl_chart_bars_desc_empty)
            } else {
                val maxText = valueText(active.max()) + chart.unit
                context.getString(R.string.vb_r2_dtl_chart_bars_desc, active.size, maxText)
            }
        }
        is MetricMiniChart.SleepHypnogram -> {
            val start = chart.xLabels.firstOrNull().orEmpty()
            val end = chart.xLabels.lastOrNull().orEmpty()
            if (start.isNotEmpty() && end.isNotEmpty()) {
                context.getString(R.string.vb_r2_dtl_chart_sleep_desc, start, end, chart.segments.size)
            } else {
                context.getString(R.string.vb_r2_dtl_chart_sleep_desc_no_window, chart.segments.size)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val model = chart ?: return false
        updatePlot()
        if (model is MetricMiniChart.Empty || plot.width() <= 0f) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                horizontalScrubLocked = false
                verticalScrollRejected = false
                val hit = resolveHit(model, event.x) ?: return false
                if (activeHit?.index != hit.index) {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    activeHit = hit
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (verticalScrollRejected) return false
                if (!horizontalScrubLocked) {
                    val dx = abs(event.x - downX)
                    val dy = abs(event.y - downY)
                    if (dy > touchSlop && dy > dx) {
                        verticalScrollRejected = true
                        parent?.requestDisallowInterceptTouchEvent(false)
                        if (activeHit != null) {
                            activeHit = null
                            invalidate()
                        }
                        return false
                    }
                    if (dx > touchSlop && dx >= dy) {
                        horizontalScrubLocked = true
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                }
                val hit = resolveHit(model, event.x) ?: return false
                if (activeHit?.index != hit.index) {
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    activeHit = hit
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                horizontalScrubLocked = false
                verticalScrollRejected = false
                parent?.requestDisallowInterceptTouchEvent(false)
                if (activeHit != null) {
                    activeHit = null
                    invalidate()
                }
                return true
            }
        }
        return false
    }

    private fun resolveHit(model: MetricMiniChart, x: Float): ScrubHit? {
        val fractionX = ((x - plot.left) / plot.width()).coerceIn(0f, 1f)
        return when (model) {
            is MetricMiniChart.SmoothLine -> VitaBridgeChartScrubMath.hitSmoothLine(model.points, fractionX)
            is MetricMiniChart.RoundedBars -> VitaBridgeChartScrubMath.hitRoundedBars(model.values, fractionX)
            is MetricMiniChart.SleepHypnogram -> VitaBridgeChartScrubMath.hitSleepHypnogram(model.segments, fractionX)
            else -> null
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            getDefaultSize(suggestedMinimumWidth, widthMeasureSpec),
            resolveSize(dp(96f).toInt(), heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val model = chart ?: return
        updatePlot()
        if (plot.width() <= 0f || plot.height() <= 0f) return

        paint.color = hair
        paint.strokeWidth = dp(1f)
        canvas.drawLine(plot.left, plot.bottom, plot.right, plot.bottom, paint)
        val ticks = when (model) {
            is MetricMiniChart.SmoothLine -> {
                drawSmoothLine(canvas, model)
                model.xLabels
            }
            is MetricMiniChart.SleepHypnogram -> {
                drawSleep(canvas, model)
                model.xLabels
            }
            is MetricMiniChart.RoundedBars -> {
                drawBars(canvas, model)
                model.xLabels
            }
            is MetricMiniChart.Empty -> {
                val baseline = plot.centerY() - (emptyLabel.ascent() + emptyLabel.descent()) / 2f
                canvas.drawText(model.message, plot.centerX(), baseline, emptyLabel)
                emptyList()
            }
        }
        ticks.forEachIndexed { index, label ->
            val fraction = if (ticks.size == 1) 0.5f else index.toFloat() / ticks.lastIndex
            labels.textAlign = when {
                fraction == 0f -> Paint.Align.LEFT
                fraction == 1f -> Paint.Align.RIGHT
                else -> Paint.Align.CENTER
            }
            canvas.drawText(label, x(fraction), plot.bottom + dp(6f) - labels.ascent(), labels)
        }
        activeHit?.let { drawScrubOverlay(canvas, model, it) }
    }

    private fun drawScrubOverlay(canvas: Canvas, model: MetricMiniChart, hit: ScrubHit) {
        val anchorX = x(hit.fractionX)
        canvas.drawLine(anchorX, plot.top, anchorX, plot.bottom, crosshair)
        val dotY = if (model is MetricMiniChart.SmoothLine && hit.value != null) {
            val span = model.maxY - model.minY
            val fraction = if (span > 0f) ((hit.value - model.minY) / span).coerceIn(0f, 1f) else 0.5f
            plot.bottom - plot.height() * fraction
        } else {
            plot.centerY()
        }
        val radius = dp(4f)
        canvas.drawCircle(anchorX, dotY, radius + dp(2f), dotRing)
        paint.color = when (model) {
            is MetricMiniChart.SmoothLine -> color(model.colorRes)
            is MetricMiniChart.RoundedBars -> color(model.colorRes)
            is MetricMiniChart.SleepHypnogram -> stages.getOrNull((hit.lane ?: 0).coerceIn(0, stages.lastIndex)) ?: color(R.color.vb_ink)
            else -> color(R.color.vb_ink)
        }
        paint.style = Paint.Style.FILL
        canvas.drawCircle(anchorX, dotY, radius, paint)

        val text = scrubReadout(model, hit)
        val pillWidth = readout.measureText(text) + dp(20f)
        val pillHeight = dp(28f)
        val left = VitaBridgeChartScrubMath.clampTooltipLeft(anchorX, pillWidth, plot.left, plot.right)
        val top = plot.top + dp(2f)
        canvas.drawRoundRect(left, top, left + pillWidth, top + pillHeight, dp(99f), dp(99f), pillBackground)
        canvas.drawRoundRect(left, top, left + pillWidth, top + pillHeight, dp(99f), dp(99f), pillStroke)
        val baseline = top + pillHeight / 2f - (readout.ascent() + readout.descent()) / 2f
        canvas.drawText(text, left + dp(10f), baseline, readout)
    }

    private fun scrubReadout(model: MetricMiniChart, hit: ScrubHit): String = when (model) {
        is MetricMiniChart.SmoothLine -> {
            val value = hit.value?.let { valueText(it) } ?: "--"
            val time = if (model.startEpochSec != null && model.endEpochSec != null) {
                val seconds = model.startEpochSec +
                    ((model.endEpochSec - model.startEpochSec) * hit.fractionX.toDouble()).roundToLong()
                Instant.ofEpochSecond(seconds).atZone(ZoneId.systemDefault()).format(clock)
            } else {
                ""
            }
            listOfNotNull(value + model.unit, time.takeIf { it.isNotEmpty() }).joinToString(" · ")
        }
        is MetricMiniChart.RoundedBars -> {
            val label = model.slotLabels.getOrNull(hit.index).orEmpty()
            val value = hit.value?.let(::valueText).orEmpty()
            listOfNotNull(label.takeIf { it.isNotEmpty() }, value + model.unit).joinToString(" · ")
        }
        is MetricMiniChart.SleepHypnogram -> {
            val stage = stageNames.getOrNull((hit.lane ?: 0).coerceIn(0, stageNames.lastIndex)).orEmpty()
            val block = model.segments.getOrNull(hit.index)
            val startSec = block?.startEpochSec ?: model.startEpochSec
            val endSec = block?.endEpochSec ?: model.endEpochSec
            val range = if (startSec != null && endSec != null) {
                "${Instant.ofEpochSecond(startSec).atZone(ZoneId.systemDefault()).format(clock)}–" +
                    Instant.ofEpochSecond(endSec).atZone(ZoneId.systemDefault()).format(clock)
            } else {
                ""
            }
            listOfNotNull(stage.takeIf { it.isNotEmpty() }, range.takeIf { it.isNotEmpty() }).joinToString(" · ")
        }
        else -> ""
    }

    private fun valueText(value: Float): String = when {
        value >= 100f -> value.toInt().toString()
        value >= 10f -> String.format(Locale.US, "%.0f", value)
        else -> String.format(Locale.US, "%.1f", value)
    }

    private val stageNames = listOf(
        context.getString(R.string.vb_r2_dtl_sleep_stage_awake),
        context.getString(R.string.vb_r2_dtl_sleep_stage_rem),
        context.getString(R.string.vb_r2_dtl_sleep_stage_light),
        context.getString(R.string.vb_r2_dtl_sleep_stage_deep),
    )

    private fun drawSmoothLine(canvas: Canvas, chart: MetricMiniChart.SmoothLine) {
        val readings = chart.points.filter { (x, y) -> x.isFinite() && y.isFinite() }
        fun position(fractionX: Float, y: Float): PointF {
            val span = chart.maxY - chart.minY
            val fraction = if (span > 0f) ((y - chart.minY) / span).coerceIn(0f, 1f) else 0.5f
            return PointF(x(fractionX), plot.bottom - plot.height() * fraction)
        }
        val points = readings.map { (fractionX, y) -> position(fractionX, y) }
        if (points.isEmpty()) return
        val accent = color(chart.colorRes)
        paint.color = accent
        val first = points.first()
        if (points.size == 1) {
            val radius = minOf(dp(2f), plot.width() / 2f)
            val cx = first.x.coerceIn(plot.left + radius, plot.right - radius)
            canvas.drawCircle(cx, first.y, radius, paint)
            if (chart.showPeakLabels) drawPeakLabels(canvas, readings, ::position)
            return
        }

        val curve = Path().apply { moveTo(first.x, first.y) }
        for (i in 0 until points.lastIndex) {
            val a = points[(i - 1).coerceAtLeast(0)]
            val b = points[i]
            val c = points[i + 1]
            val d = points[(i + 2).coerceAtMost(points.lastIndex)]
            curve.cubicTo(
                b.x + (c.x - a.x) / 6f, b.y + (c.y - a.y) / 6f,
                c.x - (d.x - b.x) / 6f, c.y - (d.y - b.y) / 6f,
                c.x, c.y,
            )
        }

        val fill = Path(curve).apply {
            lineTo(points.last().x, plot.bottom)
            lineTo(first.x, plot.bottom)
            close()
        }
        val rgb = accent and 0x00FFFFFF
        val saveCount = canvas.save()
        canvas.clipRect(plot.left, plot.top - dp(2f), plot.right, plot.bottom + dp(2f))
        paint.shader = LinearGradient(0f, plot.top, 0f, plot.bottom, rgb or 0x1A000000, rgb, Shader.TileMode.CLAMP)
        canvas.drawPath(fill, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(2.2f)
        canvas.drawPath(curve, paint)
        paint.style = Paint.Style.FILL
        canvas.restoreToCount(saveCount)
        if (chart.showPeakLabels) drawPeakLabels(canvas, readings, ::position)
    }

    private fun drawPeakLabels(
        canvas: Canvas,
        readings: List<Pair<Float, Float>>,
        position: (Float, Float) -> PointF,
    ) {
        val occupied = mutableListOf<ClosedFloatingPointRange<Float>>()
        val radius = minOf(dp(2.5f), plot.width() / 2f)
        for ((x, value) in VitaBridgeChartPeakMath.candidates(readings)) {
            if (occupied.size == 3) break
            val text = value.roundToInt().toString()
            val halfWidth = peakLabel.measureText(text) / 2f
            if (halfWidth * 2f > plot.width()) continue
            val point = position(x, value)
            val center = point.x.coerceIn(plot.left + halfWidth, plot.right - halfWidth)
            val left = center - halfWidth
            val right = center + halfWidth
            if (!VitaBridgeChartPeakMath.canPlace(left, right, occupied, dp(8f))) continue

            val dotX = point.x.coerceIn(plot.left + radius, plot.right - radius)
            canvas.drawCircle(dotX, point.y, radius, paint)
            val baseline = point.y - radius - dp(3f) - peakLabel.descent()
            canvas.drawText(text, center, baseline, peakLabel)
            occupied += left..right
        }
    }

    private fun drawSleep(canvas: Canvas, chart: MetricMiniChart.SleepHypnogram) {
        val laneHeight = plot.height() / stages.size
        chart.segments.forEach { segment ->
            val stageColor = stages.getOrNull(segment.lane) ?: return@forEach
            val left = x(segment.startFraction)
            val right = x(segment.endFraction)
            if (!(right > left)) return@forEach
            val top = plot.top + laneHeight * segment.lane
            paint.color = stageColor
            canvas.drawRoundRect(left, top, right, top + laneHeight * 0.8f, dp(2f), dp(2f), paint)
        }
    }

    private fun drawBars(canvas: Canvas, chart: MetricMiniChart.RoundedBars) {
        if (chart.values.isEmpty() || chart.maxY <= 0f) return
        val slot = plot.width() / chart.values.size
        val barWidth = minOf(dp(24f), (slot - dp(2f)).coerceAtLeast(minOf(slot, dp(1.5f))))
        val bar = Path()
        val accent = color(chart.colorRes)
        paint.color = (accent and 0x00FFFFFF) or 0xE0000000.toInt()
        chart.values.forEachIndexed { index, value ->
            if (!value.isFinite() || value <= 0f) return@forEachIndexed
            val center = plot.left + (index + 0.5f) * slot
            val height = plot.height() * (value / chart.maxY).coerceAtMost(1f)
            val radius = minOf(dp(4f), height, barWidth / 2f)
            bar.rewind()
            bar.addRoundRect(
                center - barWidth / 2f, plot.bottom - height, center + barWidth / 2f, plot.bottom,
                floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f), Path.Direction.CW,
            )
            canvas.drawPath(bar, paint)
        }
    }

    private fun updatePlot() {
        val topInset = if ((chart as? MetricMiniChart.SmoothLine)?.showPeakLabels == true) {
            peakLabel.descent() - peakLabel.ascent() + dp(6f)
        } else {
            dp(3f)
        }
        plot.set(
            paddingLeft.toFloat(), paddingTop + topInset,
            (width - paddingRight).toFloat(),
            height - paddingBottom - (labels.descent() - labels.ascent()) - dp(6f),
        )
    }

    private fun x(fraction: Float) = plot.left + plot.width() * fraction.coerceIn(0f, 1f)
    private fun dp(value: Float) = value * resources.displayMetrics.density
    private fun sp(value: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics)
    private fun color(res: Int) = ContextCompat.getColor(context, res)
}
