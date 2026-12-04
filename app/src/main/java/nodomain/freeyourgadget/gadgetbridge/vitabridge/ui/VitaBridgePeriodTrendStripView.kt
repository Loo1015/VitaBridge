package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricDailyRow
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricDetailRange
import java.time.LocalDate
import java.time.YearMonth

/**
 * Compact Direction A trend strip: rounded vertical bars for the period's days, with a dashed
 * goal line and tap-to-select-day. Time always flows left-to-right regardless of input order.
 */
class VitaBridgePeriodTrendStripView(context: Context) : View(context) {
    init {
        isClickable = true
    }

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val baselinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = color(R.color.vb_sunk)
    }
    private val goalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = color(R.color.vb_ink4)
        pathEffect = DashPathEffect(floatArrayOf(dp(3f), dp(3f)), 0f)
    }
    private val barPath = Path()
    private val plot = RectF()

    private var sortedRows: List<MetricDailyRow> = emptyList()
    private var selectedDate: LocalDate? = null
    private var range: MetricDetailRange = MetricDetailRange.WEEK
    private var goalFraction: Float? = null
    private var onSelectDate: (LocalDate) -> Unit = {}

    /** Rows are sorted ascending by date internally; selection highlights the matching day. */
    fun setRows(
        rows: List<MetricDailyRow>,
        selectedDate: LocalDate,
        range: MetricDetailRange,
        goalFraction: Float? = null,
        onSelectDate: (LocalDate) -> Unit,
    ) {
        this.sortedRows = rows.sortedBy { it.date }
        this.selectedDate = selectedDate
        this.range = range
        this.goalFraction = goalFraction
        this.onSelectDate = onSelectDate
        contentDescription = context.getString(R.string.vb_r2_dtl_period_trend_cd, sortedRows.size)
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            getDefaultSize(suggestedMinimumWidth, widthMeasureSpec),
            resolveSize(dp(PLOT_HEIGHT_DP + 8f).toInt(), heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (sortedRows.isEmpty()) return
        plot.set(
            paddingLeft.toFloat(), paddingTop.toFloat(),
            (width - paddingRight).toFloat(), (height - paddingBottom - dp(8f)).coerceAtLeast(paddingTop.toFloat()),
        )
        if (plot.width() <= 0f || plot.height() <= 0f) return

        val slot = plot.width() / sortedRows.size
        val barWidth = minOf(dp(10f), slot - dp(4f)).coerceAtLeast(dp(2f))
        val goal = goalFraction?.takeIf { it in 0.05f..0.98f }
        sortedRows.forEachIndexed { index, row ->
            val center = plot.left + (index + 0.5f) * slot
            val fraction = row.barFraction.coerceIn(0f, 1f)
            if (!row.hasData || fraction <= 0f) {
                canvas.drawRoundRect(
                    center - barWidth / 2f, plot.bottom - dp(2f), center + barWidth / 2f, plot.bottom,
                    dp(1f), dp(1f), baselinePaint,
                )
                return@forEachIndexed
            }
            val selected = if (range == MetricDetailRange.YEAR) {
                YearMonth.from(row.date) == YearMonth.from(selectedDate ?: return@forEachIndexed)
            } else {
                row.date == selectedDate
            }
            val accent = color(row.accentColorRes)
            barPaint.color = if (selected) accent else (accent and 0x00FFFFFF) or (0x73 shl 24)
            val barHeight = (plot.height() * fraction).coerceAtLeast(dp(3f))
            val radius = minOf(dp(3f), barWidth / 2f)
            barPath.rewind()
            barPath.addRoundRect(
                center - barWidth / 2f, plot.bottom - barHeight, center + barWidth / 2f, plot.bottom,
                floatArrayOf(radius, radius, radius, radius, 0f, 0f, 0f, 0f), Path.Direction.CW,
            )
            canvas.drawPath(barPath, barPaint)
        }

        if (goal != null) {
            val y = plot.bottom - plot.height() * goal
            canvas.drawLine(plot.left, y, plot.right, y, goalPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> return hitIndexForX(event.x) != null
            MotionEvent.ACTION_UP -> {
                val index = hitIndexForX(event.x) ?: return false
                onSelectDate(sortedRows[index].date)
                performClick()
                return true
            }
            else -> return super.onTouchEvent(event)
        }
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    /** Sorted rows as rendered; exposed for deterministic hit-mapping tests. */
    internal val renderedRows: List<MetricDailyRow> get() = sortedRows

    /** Maps an x coordinate in this view to the tapped bar slot, or null outside the plot. */
    internal fun hitIndexForX(x: Float): Int? {
        if (sortedRows.isEmpty()) return null
        val left = paddingLeft.toFloat()
        val right = (width - paddingRight).toFloat()
        if (right <= left || x < left || x >= right) return null
        val slot = (right - left) / sortedRows.size
        return ((x - left) / slot).toInt().coerceIn(0, sortedRows.lastIndex)
    }

    private fun dp(value: Float) = value * resources.displayMetrics.density
    private fun color(res: Int) = ContextCompat.getColor(context, res)

    private companion object {
        const val PLOT_HEIGHT_DP = 56f
    }
}
