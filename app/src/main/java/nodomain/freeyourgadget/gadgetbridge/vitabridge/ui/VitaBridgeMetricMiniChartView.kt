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
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricMiniChart

class VitaBridgeMetricMiniChartView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val labels = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = runCatching { ResourcesCompat.getFont(context, R.font.vb_num) }.getOrNull() ?: Typeface.DEFAULT
        color = color(R.color.vb_ink4)
        textSize = sp(11f)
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

    fun setChart(chart: MetricMiniChart) {
        this.chart = chart
        contentDescription = (chart as? MetricMiniChart.Empty)?.message
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            getDefaultSize(suggestedMinimumWidth, widthMeasureSpec),
            resolveSize(dp(140f).toInt(), heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val model = chart ?: return
        plot.set(
            paddingLeft.toFloat(), paddingTop + dp(3f),
            (width - paddingRight).toFloat(),
            height - paddingBottom - (labels.descent() - labels.ascent()) - dp(6f),
        )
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
    }

    private fun drawSmoothLine(canvas: Canvas, chart: MetricMiniChart.SmoothLine) {
        val points = chart.points.filter { (x, y) -> x.isFinite() && y.isFinite() }.map { (fractionX, y) ->
            val span = chart.maxY - chart.minY
            val fraction = if (span > 0f) ((y - chart.minY) / span).coerceIn(0f, 1f) else 0.5f
            PointF(x(fractionX), plot.bottom - plot.height() * fraction)
        }
        if (points.isEmpty()) return
        val accent = color(chart.colorRes)
        paint.color = accent
        val first = points.first()
        if (points.size == 1) {
            val radius = minOf(dp(2f), plot.width() / 2f)
            val cx = first.x.coerceIn(plot.left + radius, plot.right - radius)
            canvas.drawCircle(cx, first.y, radius, paint)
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
        val barWidth = minOf(dp(24f), slot - dp(2f)).coerceAtLeast(0f)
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

    private fun x(fraction: Float) = plot.left + plot.width() * fraction.coerceIn(0f, 1f)
    private fun dp(value: Float) = value * resources.displayMetrics.density
    private fun sp(value: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, value, resources.displayMetrics)
    private fun color(res: Int) = ContextCompat.getColor(context, res)
}
