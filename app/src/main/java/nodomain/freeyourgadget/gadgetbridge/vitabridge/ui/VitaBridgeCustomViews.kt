/*  Copyright (C) 2026 VitaBridge contributors

    This file is part of VitaBridge / Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.drawable.GradientDrawable
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.TextUtils
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.MetricAffectingSpan
import android.util.AttributeSet
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWeightTrendMath
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWeightTrendMath.Point
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWeightTrendMath.Reading
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeChartScrubMath.ScrubHit
import java.text.NumberFormat
import java.util.Locale
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

/**
 * Pure Health Connect heart-rate curve view for workout cards (Tab 2).
 * Smooth orange curve + soft vertical gradient wash + subtle horizontal dashed reference lines.
 */
class VitaBridgeHrCurveView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var samples: List<Float> = emptyList()
    private var durationMinutes: Int = 0
    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var downX = 0f
    private var downY = 0f
    private var horizontalScrubLocked = false
    private var verticalScrollRejected = false

    /** Set to false on compact list sparklines so taps and scrolls reach the card/list. */
    var scrubEnabled: Boolean = true
        set(value) {
            if (field == value) return
            field = value
            if (!value && activeHit != null) {
                activeHit = null
                horizontalScrubLocked = false
                verticalScrollRejected = false
                parent?.requestDisallowInterceptTouchEvent(false)
                invalidate()
            }
        }

    /** Active scrub target; exposed for tests and the overlay renderer. */
    internal var activeHit: ScrubHit? = null
        private set

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = ContextCompat.getColor(context, R.color.vb_hair)
        pathEffect = DashPathEffect(floatArrayOf(2f * density, 4f * density), 0f)
    }

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.9f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = ContextCompat.getColor(context, R.color.vb_orange)
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val crosshairPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = ContextCompat.getColor(context, R.color.vb_hair)
    }
    private val dotRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ContextCompat.getColor(context, R.color.vb_sheet)
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ContextCompat.getColor(context, R.color.vb_orange)
    }
    private val pillFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ContextCompat.getColor(context, R.color.vb_sheet)
    }
    private val pillStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = ContextCompat.getColor(context, R.color.vb_hair)
    }
    private val readoutPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = runCatching { ResourcesCompat.getFont(context, R.font.vb_num) }.getOrNull() ?: Typeface.DEFAULT
        color = ContextCompat.getColor(context, R.color.vb_ink)
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics)
    }

    private val linePath = Path()
    private val fillPath = Path()

    /** [durationMinutes] enables relative-time labels (e.g. "142 bpm · 18:30"). */
    @JvmOverloads
    fun setSamples(values: List<Float>, durationMinutes: Int = 0) {
        samples = values.filter { it.isFinite() }
        this.durationMinutes = durationMinutes
        activeHit = null
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!scrubEnabled || samples.size < 2 || width <= 0) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                horizontalScrubLocked = false
                verticalScrollRejected = false
                val hit = resolveScrubHit(event.x) ?: return false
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
                val hit = resolveScrubHit(event.x) ?: return false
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

    private fun resolveScrubHit(x: Float): ScrubHit? {
        val fractionX = (x / width).coerceIn(0f, 1f)
        val points = samples.mapIndexed { index, value -> index.toFloat() / (samples.size - 1).toFloat() to value }
        return VitaBridgeChartScrubMath.hitSmoothLine(points, fractionX)
    }

    /** Internal for tests: relative time at [fraction] of the workout, e.g. "18:30". */
    internal fun relativeTime(fraction: Float): String {
        if (durationMinutes <= 0) return ""
        val totalSeconds = (durationMinutes * 60 * fraction.coerceIn(0f, 1f)).toLong()
        return String.format(Locale.US, "%02d:%02d", totalSeconds / 60, totalSeconds % 60)
    }

    /** Internal for tests: readout text for a given sample index. */
    internal fun readout(index: Int): String {
        val value = samples.getOrNull(index) ?: return ""
        val bpm = if (value >= 10f) "%.0f".format(Locale.US, value) else "%.1f".format(Locale.US, value)
        val time = relativeTime(index.toFloat() / (samples.size - 1).toFloat().coerceAtLeast(1f))
        return listOfNotNull("$bpm bpm", time.takeIf { it.isNotEmpty() }).joinToString(" · ")
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        // Two subtle dashed guide lines
        canvas.drawLine(0f, h * 0.42f, w, h * 0.42f, gridPaint)
        canvas.drawLine(0f, h * 0.84f, w, h * 0.84f, gridPaint)

        if (samples.size < 2) return

        val minV = (samples.minOrNull() ?: 60f) - 6f
        val maxV = (samples.maxOrNull() ?: 160f) + 6f
        val span = (maxV - minV).coerceAtLeast(20f)
        val padTop = 3f * density
        val padBottom = 3f * density
        val drawH = (h - padTop - padBottom).coerceAtLeast(8f)

        linePath.reset()
        fillPath.reset()

        val stepX = w / (samples.size - 1).toFloat()
        samples.forEachIndexed { idx, v ->
            val x = idx * stepX
            val norm = ((v - minV) / span).coerceIn(0f, 1f)
            val y = padTop + (1f - norm) * drawH
            if (idx == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, h)
                fillPath.lineTo(x, y)
            } else {
                linePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
        }
        fillPath.lineTo(w, h)
        fillPath.close()

        val orange = ContextCompat.getColor(context, R.color.vb_orange)
        val topColor = (orange and 0x00FFFFFF) or 0x38000000
        val bottomColor = orange and 0x00FFFFFF
        fillPaint.shader = LinearGradient(0f, padTop, 0f, h, topColor, bottomColor, Shader.TileMode.CLAMP)

        canvas.drawPath(fillPath, fillPaint)
        canvas.drawPath(linePath, linePaint)
        activeHit?.let { drawScrubOverlay(canvas, it, w, h, minV, span, padTop, drawH) }
    }

    private fun drawScrubOverlay(
        canvas: Canvas, hit: ScrubHit, w: Float, h: Float,
        minV: Float, span: Float, padTop: Float, drawH: Float,
    ) {
        val anchorX = hit.fractionX * w
        val norm = ((hit.value ?: minV) - minV) / span
        val dotY = padTop + (1f - norm.coerceIn(0f, 1f)) * drawH
        canvas.drawLine(anchorX, 0f, anchorX, h, crosshairPaint)
        canvas.drawCircle(anchorX, dotY, 6f * density, dotRingPaint)
        canvas.drawCircle(anchorX, dotY, 4f * density, dotPaint)

        val text = readout(hit.index)
        val pillWidth = readoutPaint.measureText(text) + 20f * density
        val pillHeight = 28f * density
        val left = VitaBridgeChartScrubMath.clampTooltipLeft(anchorX, pillWidth, 0f, w)
        val top = 2f * density
        canvas.drawRoundRect(left, top, left + pillWidth, top + pillHeight, 99f * density, 99f * density, pillFillPaint)
        canvas.drawRoundRect(left, top, left + pillWidth, top + pillHeight, 99f * density, 99f * density, pillStrokePaint)
        val baseline = top + pillHeight / 2f - (readoutPaint.ascent() + readoutPaint.descent()) / 2f
        canvas.drawText(text, left + 10f * density, baseline, readoutPaint)
    }
}

/**
 * Horizontal 3-stage connector track rendered behind the 3 circular nodes on Tab 3 (Devices).
 * Left segment: solid spectrum gradient (Source -> Health Connect) + hollow teal midpoint dot.
 * Right segment: solid green when healthy, or amber dashed line when any outlet needs attention.
 */
class VitaBridgePipelineTrackView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private var outletWarning: Boolean = false
    private var outletActive: Boolean = true

    private val leftPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        strokeCap = Paint.Cap.ROUND
    }

    private val rightSolidPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        strokeCap = Paint.Cap.ROUND
        color = ContextCompat.getColor(context, R.color.vb_leaf)
    }

    private val rightWarnPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        strokeCap = Paint.Cap.ROUND
        color = ContextCompat.getColor(context, R.color.vb_amber)
        pathEffect = DashPathEffect(floatArrayOf(7f * density, 6f * density), 0f)
    }

    private val rightMutedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
        strokeCap = Paint.Cap.ROUND
        color = ContextCompat.getColor(context, R.color.vb_hair)
    }

    private val dotFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ContextCompat.getColor(context, R.color.vb_sheet)
    }

    private val dotStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = ContextCompat.getColor(context, R.color.vb_teal)
    }

    fun setState(hasWarning: Boolean, hasActiveOutlets: Boolean) {
        outletWarning = hasWarning
        outletActive = hasActiveOutlets
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val cy = height / 2f
        if (w <= 0f) return

        // Three node centers sit at 16.5%, 50%, 83.5% of card width
        val x1 = w * 0.165f + 22f * density
        val x2L = w * 0.50f - 22f * density
        val x2R = w * 0.50f + 22f * density
        val x3 = w * 0.835f - 22f * density

        if (x2L > x1) {
            leftPaint.shader = LinearGradient(
                x1, cy, x2L, cy,
                intArrayOf(
                    ContextCompat.getColor(context, R.color.vb_sky),
                    ContextCompat.getColor(context, R.color.vb_teal),
                    ContextCompat.getColor(context, R.color.vb_leaf)
                ),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawLine(x1, cy, x2L, cy, leftPaint)
            val mid = (x1 + x2L) / 2f
            val r = 3.5f * density
            canvas.drawCircle(mid, cy, r, dotFillPaint)
            canvas.drawCircle(mid, cy, r, dotStrokePaint)
        }

        if (x3 > x2R) {
            val paint = when {
                outletWarning -> rightWarnPaint
                outletActive -> rightSolidPaint
                else -> rightMutedPaint
            }
            canvas.drawLine(x2R, cy, x3, cy, paint)
        }
    }
}

/**
 * Compact 3-dot spectrum bridge indicator used on Tab 1 bottom transfer status pill.
 */
class VitaBridgeBridgeIndicatorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private var warning: Boolean = false

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.6f * density
        strokeCap = Paint.Cap.ROUND
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val centerDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ContextCompat.getColor(context, R.color.vb_sheet)
    }

    fun setWarning(hasWarning: Boolean) {
        warning = hasWarning
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val cy = height / 2f
        val r = 4f * density
        val x1 = r + 1f * density
        val x3 = w - r - 1f * density
        val x2 = (x1 + x3) / 2f

        val c1 = ContextCompat.getColor(context, R.color.vb_sky)
        val c2 = ContextCompat.getColor(context, R.color.vb_teal)
        val c3 = ContextCompat.getColor(context, if (warning) R.color.vb_amber else R.color.vb_leaf)

        linePaint.shader = LinearGradient(x1, cy, x3, cy, intArrayOf(c1, c2, c3), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        canvas.drawLine(x1, cy, x3, cy, linePaint)

        listOf(x1 to c1, x2 to c2, x3 to c3).forEach { (x, col) ->
            dotPaint.color = col
            canvas.drawCircle(x, cy, r, dotPaint)
            canvas.drawCircle(x, cy, 1.6f * density, centerDotPaint)
        }
    }
}

/**
 * Unified Direction-B status lamp (halo dot or amber triangle + concise label).
 * Metric cards pair this with concrete numeric values; system status bars pair it with state labels.
 */
class VitaBridgeStatusLampView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : android.widget.LinearLayout(context, attrs, defStyleAttr) {

    enum class Kind { OK, ACTIVE, WARN, OFF, IDLE }

    private val density = resources.displayMetrics.density
    private val glyph: LampGlyphView
    private val label: android.widget.TextView

    init {
        orientation = HORIZONTAL
        gravity = android.view.Gravity.CENTER_VERTICAL
        glyph = LampGlyphView(context).apply {
            val size = (14f * density).toInt()
            layoutParams = LayoutParams(size, size).apply {
                marginEnd = (4f * density).toInt()
            }
        }
        label = android.widget.TextView(context).apply {
            textSize = 12f
            includeFontPadding = false
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            fontFeatureSettings = "tnum"
        }
        addView(glyph)
        addView(label)
        setLamp(Kind.OK, "")
    }

    fun setLamp(kind: Kind, text: CharSequence, bold: Boolean = false) {
        glyph.kind = kind
        glyph.invalidate()
        label.text = text
        val textColorRes = when (kind) {
            Kind.WARN -> R.color.vb_amber_ink
            Kind.OFF, Kind.IDLE -> R.color.vb_ink3
            Kind.OK, Kind.ACTIVE -> R.color.vb_ink2
        }
        label.setTextColor(ContextCompat.getColor(context, textColorRes))
        label.setTypeface(null, if (bold || kind == Kind.WARN) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
        visibility = if (text.isBlank()) GONE else VISIBLE
    }

    private class LampGlyphView(context: Context) : View(context) {
        var kind: Kind = Kind.OK
        private val density = resources.displayMetrics.density
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val triPath = Path()

        override fun onDraw(canvas: Canvas) {
            val cx = width / 2f
            val cy = height / 2f
            if (kind == Kind.WARN) {
                val halfW = 4.5f * density
                val halfH = 4f * density
                fillPaint.color = ContextCompat.getColor(context, R.color.vb_amber_tint)
                canvas.drawCircle(cx, cy, 6.5f * density, fillPaint)
                triPath.reset()
                triPath.moveTo(cx, cy - halfH)
                triPath.lineTo(cx - halfW, cy + halfH)
                triPath.lineTo(cx + halfW, cy + halfH)
                triPath.close()
                fillPaint.color = ContextCompat.getColor(context, R.color.vb_amber)
                canvas.drawPath(triPath, fillPaint)
            } else {
                val (coreRes, haloRes) = when (kind) {
                    Kind.OK -> R.color.vb_leaf to R.color.vb_leaf_tint
                    Kind.ACTIVE -> R.color.vb_teal to R.color.vb_teal_tint
                    Kind.OFF, Kind.IDLE -> R.color.vb_ink4 to R.color.vb_sunk
                    Kind.WARN -> R.color.vb_amber to R.color.vb_amber_tint
                }
                fillPaint.color = ContextCompat.getColor(context, haloRes)
                canvas.drawCircle(cx, cy, 6.2f * density, fillPaint)
                fillPaint.color = ContextCompat.getColor(context, coreRes)
                canvas.drawCircle(cx, cy, 3.4f * density, fillPaint)
            }
        }
    }
}

/**
 * Slim 5dp semantic bar used at the bottom of Today compact cards:
 * supports single progress, multi-segment breakdown (sleep stages / resting vs active kcal),
 * or a range marker segment (intraday heart rate span).
 */
class VitaBridgeSegmentedBarView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    data class Segment(val weight: Float, val colorRes: Int, val alpha: Int = 255)

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rect = android.graphics.RectF()
    private var segments: List<Segment> = emptyList()
    private var rangeStart: Float = -1f
    private var rangeEnd: Float = -1f
    private var rangeColorRes: Int = R.color.vb_coral

    init {
        if (contentDescription.isNullOrEmpty()) {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }

    fun setProgress(fraction: Float, colorRes: Int) {
        val f = fraction.coerceIn(0f, 1f)
        rangeStart = -1f
        segments = if (f <= 0f) emptyList() else listOf(Segment(f, colorRes))
        invalidate()
    }

    fun setSegments(items: List<Segment>) {
        rangeStart = -1f
        segments = items.filter { it.weight > 0f }
        invalidate()
    }

    fun setRange(startFraction: Float, endFraction: Float, colorRes: Int) {
        segments = emptyList()
        rangeStart = startFraction.coerceIn(0f, 0.92f)
        rangeEnd = endFraction.coerceIn(rangeStart + 0.08f, 1f)
        rangeColorRes = colorRes
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val r = h / 2f

        paint.color = ContextCompat.getColor(context, R.color.vb_sunk)
        paint.alpha = 255
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, r, r, paint)

        if (rangeStart >= 0f) {
            paint.color = ContextCompat.getColor(context, rangeColorRes)
            paint.alpha = 255
            rect.set(w * rangeStart, 0f, w * rangeEnd, h)
            canvas.drawRoundRect(rect, r, r, paint)
            return
        }

        if (segments.isEmpty()) return
        if (segments.size == 1) {
            val seg = segments.first()
            val fillW = (w * seg.weight.coerceIn(0f, 1f)).coerceAtLeast(h)
            paint.color = ContextCompat.getColor(context, seg.colorRes)
            paint.alpha = seg.alpha
            rect.set(0f, 0f, fillW, h)
            canvas.drawRoundRect(rect, r, r, paint)
            return
        }

        val total = segments.sumOf { it.weight.toDouble() }.toFloat().coerceAtLeast(0.001f)
        val gap = 1.5f * density
        val usableW = (w - gap * (segments.size - 1)).coerceAtLeast(1f)
        var x = 0f
        segments.forEach { seg ->
            val sw = (usableW * (seg.weight / total)).coerceAtLeast(2f * density)
            paint.color = ContextCompat.getColor(context, seg.colorRes)
            paint.alpha = seg.alpha
            rect.set(x, 0f, (x + sw).coerceAtMost(w), h)
            canvas.drawRoundRect(rect, 2f * density, 2f * density, paint)
            x += sw + gap
        }
    }
}

/**
 * Compact smooth sparkline with soft fill and endpoint ring for the Today Weight wide card.
 */
class VitaBridgeMiniSparkView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private var points: List<Float> = emptyList()
    private val density = resources.displayMetrics.density
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val dotBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val linePath = Path()
    private val fillPath = Path()
    private var colorRes: Int = R.color.vb_teal

    init {
        if (contentDescription.isNullOrEmpty()) {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }

    fun setPoints(values: List<Float>, accentColorRes: Int = R.color.vb_teal) {
        points = values
        colorRes = accentColorRes
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || points.size < 2) return

        val pad = 4f * density
        val minV = (points.minOrNull() ?: 0f) - 0.2f
        val maxV = (points.maxOrNull() ?: 1f) + 0.2f
        val span = (maxV - minV).coerceAtLeast(0.4f)
        val stepX = (w - pad * 2f) / (points.size - 1).toFloat()

        linePath.reset()
        fillPath.reset()
        var lastX = pad
        var lastY = h / 2f
        points.forEachIndexed { i, v ->
            val x = pad + i * stepX
            val norm = ((v - minV) / span).coerceIn(0f, 1f)
            val y = pad + (1f - norm) * (h - pad * 2f)
            if (i == 0) {
                linePath.moveTo(x, y)
                fillPath.moveTo(x, h)
                fillPath.lineTo(x, y)
            } else {
                linePath.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
            lastX = x
            lastY = y
        }
        fillPath.lineTo(lastX, h)
        fillPath.close()

        val accent = ContextCompat.getColor(context, colorRes)
        linePaint.color = accent
        fillPaint.shader = LinearGradient(
            0f, pad, 0f, h,
            (accent and 0x00FFFFFF) or 0x38000000,
            accent and 0x00FFFFFF,
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(fillPath, fillPaint)
        canvas.drawPath(linePath, linePaint)

        dotBgPaint.color = ContextCompat.getColor(context, R.color.vb_sheet)
        canvas.drawCircle(lastX, lastY, 3.2f * density, dotBgPaint)
        canvas.drawCircle(lastX, lastY, 3.2f * density, linePaint)
    }
}

/**
 * Compact 4-ring daily goals graphic for the Today Goals wide card (Steps / Distance / Active / Sleep).
 */
class VitaBridgeCompactGoalRingsView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    data class Ring(val fraction: Float, val colorRes: Int)

    private val density = resources.displayMetrics.density
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val arcPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val bounds = android.graphics.RectF()
    private var rings: List<Ring> = emptyList()

    init {
        if (contentDescription.isNullOrEmpty()) {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }

    fun setRings(items: List<Ring>) {
        rings = items.take(4)
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val size = minOf(width, height).toFloat()
        if (size <= 0f || rings.isEmpty()) return
        val cx = width / 2f
        val cy = height / 2f
        val stroke = 5.2f * density
        val gap = 2.6f * density
        trackPaint.strokeWidth = stroke
        trackPaint.color = ContextCompat.getColor(context, R.color.vb_sunk)
        arcPaint.strokeWidth = stroke

        rings.forEachIndexed { idx, ring ->
            val radius = (size / 2f) - stroke / 2f - idx * (stroke + gap)
            if (radius <= stroke * 0.6f) return@forEachIndexed
            bounds.set(cx - radius, cy - radius, cx + radius, cy + radius)
            canvas.drawCircle(cx, cy, radius, trackPaint)
            val sweep = 360f * ring.fraction.coerceIn(0f, 1f)
            if (sweep > 0.5f) {
                arcPaint.color = ContextCompat.getColor(context, ring.colorRes)
                canvas.drawArc(bounds, -90f, sweep, false, arcPaint)
            }
        }
    }
}

/**
 * Detail-page hero card: label + meta, big number + unit + delta, status lamp,
 * source tags, and a hairline-separated stat row. Presentation only — no data
 * loading and no chart. Mirrors the W5 "单次精读卡" in docs/_proto_a/.
 */
class VitaBridgeDetailCardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    data class Stat(
        val value: CharSequence,
        val label: CharSequence,
        val accentColorRes: Int? = null,
        val weight: Float = 1f,
    )

    private val dp = { v: Int -> VitaBridgeUiMode.dp(context, v) }
    private val headRow: LinearLayout
    private val title: TextView
    private val meta: TextView
    private var metaControl: View? = null
    private val hero: TextView
    private val delta: TextView
    private val lamp: VitaBridgeStatusLampView
    private val tagsRow: LinearLayout
    private val statsRow: LinearLayout
    private val statsDivider: View

    init {
        orientation = VERTICAL
        val sectionGap = resources.getDimensionPixelSize(R.dimen.vb_detail_section_gap)
        background = GradientDrawable().apply {
            setColor(ContextCompat.getColor(context, R.color.vb_sheet))
            cornerRadius = resources.getDimension(R.dimen.vb_detail_card_radius)
            if (VitaBridgeUiMode.isContrastingSurfaces(context)) {
                setStroke(dp(1), ContextCompat.getColor(context, R.color.vb_hair))
            }
        }
        val padding = resources.getDimensionPixelSize(R.dimen.vb_detail_card_padding)
        setPadding(padding, padding, padding, padding)
        elevation = dp(2).toFloat()

        val head = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headRow = head
        title = TextView(context).apply {
            textSize = 12.5f
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink2))
            maxLines = 1
        }
        meta = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.vb_detail_stat_label))
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink3))
            gravity = Gravity.END
            maxLines = 1
        }
        head.addView(title, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        head.addView(meta, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(head, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val heroRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.BOTTOM
            setPadding(0, sectionGap, 0, 0)
        }
        hero = TextView(context).apply {
            setTextAppearance(R.style.TextAppearance_VitaBridge_Num)
            setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.vb_detail_hero_size))
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
            includeFontPadding = false
            maxLines = 1
        }
        delta = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.vb_detail_delta_text))
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            includeFontPadding = false
            maxLines = 1
            setPadding(dp(9), dp(4), dp(9), dp(4))
        }
        heroRow.addView(hero, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        heroRow.addView(Space(context), LayoutParams(0, 1, 1f))
        heroRow.addView(delta, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_VERTICAL
            marginStart = dp(6)
        })
        addView(heroRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        lamp = VitaBridgeStatusLampView(context)
        addView(lamp, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        tagsRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            visibility = GONE
        }
        addView(tagsRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })

        statsDivider = View(context).apply {
            setBackgroundColor(ContextCompat.getColor(context, R.color.vb_hair))
            visibility = GONE
        }
        addView(statsDivider, LayoutParams(LayoutParams.MATCH_PARENT, dp(1)).apply { topMargin = sectionGap })
        statsRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            visibility = GONE
        }
        addView(statsRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = sectionGap })
    }

    fun setMetaControl(view: View?) {
        if (metaControl === view) {
            meta.visibility = if (view != null) GONE else VISIBLE
            return
        }
        metaControl?.let { headRow.removeView(it) }
        metaControl = view
        if (view != null) {
            (view.parent as? android.view.ViewGroup)?.removeView(view)
            meta.visibility = GONE
            headRow.addView(view, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        } else {
            meta.visibility = VISIBLE
        }
    }

    fun setContent(
        label: CharSequence,
        meta: CharSequence? = null,
        heroValue: CharSequence,
        heroUnit: CharSequence? = null,
        deltaText: CharSequence? = null,
        deltaPositive: Boolean = true,
        lampState: Pair<VitaBridgeStatusLampView.Kind, CharSequence>? = null,
        tags: List<CharSequence> = emptyList(),
        stats: List<Stat> = emptyList(),
    ) {
        title.text = label
        this.meta.text = meta ?: ""
        hero.text = if (heroUnit.isNullOrBlank()) heroValue else SpannableStringBuilder(heroValue).apply {
            val unitStart = length
            append(" ").append(heroUnit)
            val unitSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16f, resources.displayMetrics)
            val flags = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            setSpan(AbsoluteSizeSpan(unitSize.toInt()), unitStart, length, flags)
            setSpan(ForegroundColorSpan(ContextCompat.getColor(context, R.color.vb_ink3)), unitStart, length, flags)
            setSpan(object : MetricAffectingSpan() {
                override fun updateMeasureState(paint: TextPaint) { paint.typeface = Typeface.DEFAULT }
                override fun updateDrawState(paint: TextPaint) { paint.typeface = Typeface.DEFAULT }
            }, unitStart, length, flags)
        }
        if (deltaText.isNullOrBlank()) {
            delta.visibility = GONE
        } else {
            delta.visibility = VISIBLE
            delta.text = deltaText
            delta.setTextColor(ContextCompat.getColor(context,
                if (deltaPositive) R.color.vb_leaf_ink else R.color.vb_amber_ink))
            delta.background = GradientDrawable().apply {
                setColor(ContextCompat.getColor(context,
                    if (deltaPositive) R.color.vb_leaf_tint else R.color.vb_amber_tint))
                cornerRadius = dp(99).toFloat()
            }
        }
        if (lampState == null || lampState.second.isBlank()) {
            lamp.visibility = GONE
        } else {
            lamp.visibility = VISIBLE
            lamp.setLamp(lampState.first, lampState.second)
        }
        tagsRow.visibility = if (tags.isEmpty()) GONE else VISIBLE
        tagsRow.removeAllViews()
        tags.forEach { t ->
            val tag = TextView(context).apply {
                text = t
                setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.vb_detail_stat_label))
                setTextColor(ContextCompat.getColor(context, R.color.vb_sky))
                setPadding(dp(8), dp(3), dp(8), dp(3))
                background = GradientDrawable().apply {
                    setColor(ContextCompat.getColor(context, R.color.vb_sky_tint))
                    cornerRadius = dp(8).toFloat()
                }
            }
            tagsRow.addView(tag, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(5) })
        }
        statsRow.visibility = if (stats.isEmpty()) GONE else VISIBLE
        statsDivider.visibility = statsRow.visibility
        statsRow.removeAllViews()
        stats.take(4).forEachIndexed { idx, st ->
            val cell = LinearLayout(context).apply { orientation = VERTICAL }
            val v = TextView(context).apply {
                text = st.value
                setTextAppearance(R.style.TextAppearance_VitaBridge_Num)
                textSize = 17f
                setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            val l = TextView(context).apply {
                text = st.label
                setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.vb_detail_stat_label))
                setTextColor(ContextCompat.getColor(context, R.color.vb_ink3))
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            cell.addView(v, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            cell.addView(l, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(3) })
            statsRow.addView(cell, LayoutParams(0, LayoutParams.WRAP_CONTENT, st.weight).apply {
                if (idx > 0) marginStart = dp(8)
            })
        }
    }
}

/**
 * One-line trend conclusion: period average + change + range.
 * Mirrors the "月均 70.2 kg -0.6 kg 环比" line in docs/_proto_a/.
 */
class VitaBridgeConclusionView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : LinearLayout(context, attrs, defStyleAttr) {

    private val avg = conclusionText()
    private val change = conclusionText()

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        visibility = GONE
        val dp = { v: Int -> VitaBridgeUiMode.dp(context, v) }
        setPadding(dp(2), dp(4), dp(2), dp(6))
        addView(avg, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(change, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(6)
        })
    }

    private fun conclusionText() = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_PX, resources.getDimension(R.dimen.vb_detail_delta_text))
        fontFeatureSettings = "tnum"
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    fun setContent(avgText: CharSequence?, changeText: CharSequence? = null, positive: Boolean = true) {
        avg.text = avgText
        change.text = changeText
        avg.visibility = if (avgText.isNullOrBlank()) GONE else VISIBLE
        change.visibility = if (changeText.isNullOrBlank()) GONE else VISIBLE
        avg.setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
        val changeColor = when {
            avg.visibility == GONE -> R.color.vb_ink2
            positive -> R.color.vb_leaf_ink
            else -> R.color.vb_amber_ink
        }
        change.setTextColor(ContextCompat.getColor(context, changeColor))
        visibility = if (avg.visibility == GONE && change.visibility == GONE) GONE else VISIBLE
    }

    companion object {
        @JvmStatic
        @JvmOverloads
        fun bind(root: View?, avgText: CharSequence?, changeText: CharSequence? = null, positive: Boolean = true) {
            root?.findViewById<VitaBridgeConclusionView>(R.id.vb_detail_conclusion)
                ?.setContent(avgText, changeText, positive)
        }

        @JvmStatic
        fun clear(root: View?) = bind(root, null)
    }
}

/** Two independent vertical scales plotted against the same weigh-in timestamps. */
internal class VitaBridgeWeightTrendChartView(context: Context) : View(context) {
    private val weightColor = ContextCompat.getColor(context, R.color.vb_leaf)
    private val fatColor = ContextCompat.getColor(context, R.color.vb_sky)
    private val sheet = ContextCompat.getColor(context, R.color.vb_sheet)
    private val hair = ContextCompat.getColor(context, R.color.vb_hair)
    private val ink = ContextCompat.getColor(context, R.color.vb_ink3)
    private val tooltipInk = ContextCompat.getColor(context, R.color.vb_ink)
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private var downX = 0f
    private var downY = 0f
    private var horizontalScrubLocked = false
    private var verticalScrollRejected = false
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val labels = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ink
        textSize = resources.getDimension(R.dimen.vb_detail_stat_label)
        fontFeatureSettings = "tnum"
    }
    private val numberFormat = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }
    private val dateFormat = DateTimeFormatter.ofPattern("M/d").withZone(ZoneId.systemDefault())
    private val scrubDateFormat = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        .withZone(ZoneId.systemDefault())
    private val weightLabel = context.getString(R.string.vb_detail_weight_axis)
    private val fatLabel = context.getString(R.string.vb_detail_fat_axis)
    private val measuredLabel = context.getString(R.string.vb_detail_fat_measured)
    private val carriedLabel = context.getString(R.string.vb_detail_fat_carried)
    private val emptyLabel = context.getString(R.string.vb_detail_fat_empty)
    private val labelHeight = labels.descent() - labels.ascent()
    private val legendWidth = labels.measureText(measuredLabel) + labels.measureText(carriedLabel) + dp(35)

    private var weights = emptyList<Point>()
    private var weightTrend = emptyList<Point>()
    private var fat = VitaBridgeWeightTrendMath.bodyFat(emptyList())
    private var readings = emptyList<Reading>()
    private val scrubBounds = RectF()
    private var activeReading: Reading? = null

    private var window: LongRange? = null

    fun setReadings(readings: List<Reading>, window: LongRange? = null) {
        this.window = window
        stopScrubbing()
        scrubBounds.setEmpty()
        this.readings = readings
        weights = readings.map { it.weight }
        weightTrend = VitaBridgeWeightTrendMath.smooth(weights)
        fat = VitaBridgeWeightTrendMath.bodyFat(readings.mapNotNull { it.bodyFat })
        contentDescription = weights.firstOrNull()?.let { first ->
            val weightSummary = context.getString(
                R.string.vb_detail_weight_chart_description,
                numberFormat.format(first.value), numberFormat.format(weights.last().value),
            )
            val fatSummary = if (fat.measured.isEmpty()) emptyLabel else context.getString(
                R.string.vb_detail_fat_chart_description,
                numberFormat.format(fat.measured.first().value), numberFormat.format(fat.measured.last().value),
                fat.measured.size, fat.carried.size,
            )
            "$weightSummary $fatSummary"
        }
        invalidate()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (!scrubBounds.contains(event.x, event.y)) return false
                downX = event.x
                downY = event.y
                horizontalScrubLocked = false
                verticalScrollRejected = false
                updateScrub(event.x)
                if (activeReading == null) return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (verticalScrollRejected || activeReading == null) return false
                if (!horizontalScrubLocked) {
                    val dx = abs(event.x - downX)
                    val dy = abs(event.y - downY)
                    if (dy > touchSlop && dy > dx) {
                        verticalScrollRejected = true
                        stopScrubbing()
                        return false
                    }
                    if (dx > touchSlop && dx >= dy) {
                        horizontalScrubLocked = true
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                }
                updateScrub(event.x)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> return stopScrubbing()
            MotionEvent.ACTION_POINTER_UP -> {
                if (event.actionIndex == 0) return stopScrubbing()
            }
        }
        return activeReading != null
    }

    private fun updateScrub(touchX: Float) {
        val fraction = (touchX - scrubBounds.left) / scrubBounds.width()
        val reading = VitaBridgeWeightTrendMath.scrubReading(readings, fraction, window) ?: return
        if (activeReading != reading) {
            activeReading = reading
            invalidate()
        }
    }

    private fun stopScrubbing(): Boolean {
        horizontalScrubLocked = false
        verticalScrollRejected = false
        if (activeReading == null) return false
        activeReading = null
        parent?.requestDisallowInterceptTouchEvent(false)
        invalidate()
        return true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        stopScrubbing()
        scrubBounds.setEmpty()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val availableWidth = resolveSize(dp(280).toInt(), widthMeasureSpec)
        val height = dp(156) + labelHeight * if (legendOnSeparateLine(availableWidth)) 4 else 3
        setMeasuredDimension(availableWidth, resolveSize(ceil(height).toInt(), heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val first = weights.firstOrNull() ?: return
        val start = window?.first ?: first.timestampMs
        val end = window?.last ?: weights.last().timestampMs
        val weightScale = scale(weights, 0.6f)
        val fatScale = if (fat.measured.isNotEmpty()) scale(fat.measured + fat.carried, 0.5f) else null
        val gutter = listOfNotNull(weightScale, fatScale).maxOf {
            maxOf(labels.measureText(numberFormat.format(it.min)), labels.measureText(numberFormat.format(it.max)))
        } + dp(10)
        val right = width - dp(6)
        if (right <= gutter) return

        val weightTop = labelHeight + dp(10)
        val weightPanel = RectF(gutter, weightTop, right, weightTop + dp(74))
        val fatHeader = weightPanel.bottom + dp(18)
        val separateLegend = legendOnSeparateLine(width)
        val fatTop = fatHeader - labels.ascent() + dp(5) + if (separateLegend) labelHeight else 0f
        val fatPanel = RectF(gutter, fatTop, right, height - labelHeight - dp(13))
        scrubBounds.set(gutter, weightTop, right, maxOf(weightPanel.bottom, fatPanel.bottom))
        val x: (Long) -> Float = { time ->
            gutter + VitaBridgeWeightTrendMath.timeFraction(time, start, end) * weightPanel.width()
        }

        canvas.drawText(weightLabel, 0f, -labels.ascent(), labels)
        drawScale(canvas, weightPanel, weightScale, showMiddle = true)
        val weightPosition: (Point) -> PointF = { PointF(x(it.timestampMs), weightScale.y(it.value, weightPanel)) }
        drawTrend(canvas, weightTrend.map(weightPosition), weightPanel, weightColor, dp(2.8f), 255, fill = true)
        weights.forEach { drawDot(canvas, weightPosition(it), dp(2.6f), weightColor, alpha = 97) }
        drawDot(canvas, weightPosition(weights.last()), dp(4.5f), weightColor, hollow = true)

        canvas.drawText(fatLabel, 0f, fatHeader, labels)
        drawLegend(canvas, if (separateLegend) fatHeader + labelHeight else fatHeader, separateLegend)
        if (fatScale == null) {
            canvas.drawText(
                TextUtils.ellipsize(emptyLabel, TextPaint(labels), width.toFloat(), TextUtils.TruncateAt.END).toString(),
                maxOf(0f, (width - labels.measureText(emptyLabel)) / 2),
                fatPanel.centerY() - (labels.ascent() + labels.descent()) / 2, labels,
            )
        } else {
            drawScale(canvas, fatPanel, fatScale, showMiddle = false)
            val position: (Point) -> PointF = { PointF(x(it.timestampMs), fatScale.y(it.value, fatPanel)) }
            drawTrend(canvas, fat.trend.map(position), fatPanel, fatColor, dp(2f), 140)
            fat.carried.forEach { drawDot(canvas, position(it), dp(3.6f), fatColor, hollow = true) }
            fat.measured.forEach { drawDot(canvas, position(it), dp(3.6f), fatColor) }
        }

        drawDates(canvas, start, end, weightPanel, height - dp(5) - labels.descent())

        activeReading?.let { reading ->
            val weightDot = weightPosition(reading.weight)
            paint.color = ink
            paint.strokeWidth = dp(1)
            canvas.drawLine(weightDot.x, weightPanel.top, weightDot.x, weightPanel.bottom, paint)
            drawDot(canvas, weightDot, dp(5), weightColor, hollow = true)
            if (fatScale != null) {
                paint.color = ink
                paint.strokeWidth = dp(1)
                canvas.drawLine(weightDot.x, fatPanel.top, weightDot.x, fatPanel.bottom, paint)
                reading.bodyFat?.let { bodyFat ->
                    val fatDot = PointF(weightDot.x, fatScale.y(bodyFat.point.value, fatPanel))
                    drawDot(canvas, fatDot, dp(5), fatColor, hollow = !bodyFat.isMeasured)
                }
            }
            drawScrubReadout(canvas, reading, weightDot, weightPanel)
        }
    }

    private fun drawScrubReadout(canvas: Canvas, reading: Reading, dot: PointF, panel: RectF) {
        val fatValue = reading.bodyFat?.let {
            val value = "${numberFormat.format(it.point.value)}%"
            if (it.isMeasured) value else "$value · $carriedLabel"
        }
        val lines = listOfNotNull(
            scrubDateFormat.format(Instant.ofEpochMilli(reading.weight.timestampMs)),
            "${numberFormat.format(reading.weight.value)} kg",
            fatValue,
        )
        val pad = dp(6)
        val boxWidth = (lines.maxOf { labels.measureText(it) } + pad * 2).coerceAtMost(width.toFloat())
        val boxHeight = labelHeight * lines.size + pad * 2
        val left = VitaBridgeChartScrubMath.clampTooltipLeft(dot.x, boxWidth, 0f, width.toFloat())
        val maxTop = (height - boxHeight).coerceAtLeast(0f)
        val top = (if (dot.y < panel.centerY()) panel.bottom - boxHeight else panel.top).coerceIn(0f, maxTop)
        paint.style = Paint.Style.FILL
        paint.color = sheet
        canvas.drawRoundRect(left, top, left + boxWidth, top + boxHeight, pad, pad, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(1)
        paint.color = hair
        canvas.drawRoundRect(left, top, left + boxWidth, top + boxHeight, pad, pad, paint)
        paint.style = Paint.Style.FILL
        val previousLabelColor = labels.color
        labels.color = tooltipInk
        lines.forEachIndexed { index, line ->
            val text = TextUtils.ellipsize(line, TextPaint(labels), maxOf(0f, boxWidth - pad * 2), TextUtils.TruncateAt.END)
            canvas.drawText(text.toString(), left + pad, top + pad - labels.ascent() + index * labelHeight, labels)
        }
        labels.color = previousLabelColor
    }

    private fun drawLegend(canvas: Canvas, baseline: Float, separateLine: Boolean) {
        var x = if (separateLine) 0f else width - legendWidth
        val y = baseline + (labels.ascent() + labels.descent()) / 2
        for ((label, hollow) in listOf(measuredLabel to false, carriedLabel to true)) {
            drawDot(canvas, PointF(x + dp(4), y), dp(3.6f), fatColor, hollow = hollow)
            canvas.drawText(label, x + dp(11), baseline, labels)
            x += labels.measureText(label) + dp(19)
        }
    }

    private fun drawDates(canvas: Canvas, start: Long, end: Long, panel: RectF, baseline: Float) {
        val first = dateFormat.format(Instant.ofEpochMilli(start))
        val middle = dateFormat.format(Instant.ofEpochMilli(start + (end - start) / 2))
        val last = dateFormat.format(Instant.ofEpochMilli(end))
        val middleLeft = panel.centerX() - labels.measureText(middle) / 2
        if (first == last) {
            canvas.drawText(middle, middleLeft, baseline, labels)
            return
        }
        val lastLeft = panel.right - labels.measureText(last)
        canvas.drawText(first, panel.left, baseline, labels)
        canvas.drawText(last, lastLeft, baseline, labels)
        if (middle != first && middle != last && middleLeft > panel.left + labels.measureText(first) + dp(4)
            && middleLeft + labels.measureText(middle) + dp(4) < lastLeft
        ) {
            canvas.drawText(middle, middleLeft, baseline, labels)
        }
    }

    private fun drawScale(canvas: Canvas, panel: RectF, scale: Scale, showMiddle: Boolean) {
        val ticks = if (showMiddle) listOf(scale.max, (scale.min + scale.max) / 2, scale.min)
        else listOf(scale.max, scale.min)
        paint.color = hair
        paint.strokeWidth = dp(1)
        for (tick in ticks) {
            val y = scale.y(tick, panel)
            canvas.drawLine(panel.left, y, panel.right, y, paint)
            canvas.drawText(numberFormat.format(tick), 0f, y - (labels.ascent() + labels.descent()) / 2, labels)
        }
    }

    private fun drawTrend(
        canvas: Canvas,
        points: List<PointF>,
        panel: RectF,
        color: Int,
        stroke: Float,
        alpha: Int,
        fill: Boolean = false,
    ) {
        if (points.size < 2) return
        val first = points.first()
        val last = points.last()
        val curve = Path().apply {
            moveTo(first.x, first.y)
            for (index in 0 until points.lastIndex) {
                val a = points[index]
                val b = points[index + 1]
                // Keep the curve inside each pair's time and value bounds.
                val mid = (a.x + b.x) / 2
                cubicTo(mid, a.y, mid, b.y, b.x, b.y)
            }
        }
        if (fill) {
            val area = Path(curve).apply {
                lineTo(last.x, panel.bottom)
                lineTo(first.x, panel.bottom)
                close()
            }
            paint.style = Paint.Style.FILL
            paint.alpha = 255
            paint.shader = LinearGradient(
                0f, panel.top, 0f, panel.bottom,
                ColorUtils.setAlphaComponent(color, 42), ColorUtils.setAlphaComponent(color, 0),
                Shader.TileMode.CLAMP,
            )
            canvas.drawPath(area, paint)
            paint.shader = null
        }
        paint.color = color
        paint.alpha = alpha
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = stroke
        paint.strokeCap = Paint.Cap.ROUND
        canvas.drawPath(curve, paint)
        paint.style = Paint.Style.FILL
    }

    private fun drawDot(canvas: Canvas, point: PointF, radius: Float, color: Int, hollow: Boolean = false, alpha: Int = 255) {
        paint.color = if (hollow) sheet else color
        paint.alpha = alpha
        canvas.drawCircle(point.x, point.y, radius, paint)
        if (hollow) {
            paint.color = color
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = dp(1.5f)
            canvas.drawCircle(point.x, point.y, radius, paint)
            paint.style = Paint.Style.FILL
        }
    }

    private data class Scale(val min: Float, val max: Float) {
        fun y(value: Float, panel: RectF) = panel.top + (max - value) / (max - min) * panel.height()
    }

    private fun scale(points: List<Point>, padding: Float) = Scale(
        floor(points.minOf { it.value } - padding),
        ceil(points.maxOf { it.value } + padding),
    )

    private fun legendOnSeparateLine(width: Int) = labels.measureText(fatLabel) + dp(12) + legendWidth > width

    private fun dp(value: Number) = value.toFloat() * resources.displayMetrics.density
}
