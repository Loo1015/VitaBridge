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
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import android.view.Gravity
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import nodomain.freeyourgadget.gadgetbridge.R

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
    private val density = resources.displayMetrics.density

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

    private val linePath = Path()
    private val fillPath = Path()

    fun setSamples(values: List<Float>) {
        samples = values
        invalidate()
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
        color = 0xFF1FC8C0.toInt()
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
                    0xFF1FC8C0.toInt(),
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

    data class Stat(val value: CharSequence, val label: CharSequence, val accentColorRes: Int? = null)

    private val dp = { v: Int -> VitaBridgeUiMode.dp(context, v) }
    private val title: TextView
    private val meta: TextView
    private val hero: TextView
    private val delta: TextView
    private val lamp: VitaBridgeStatusLampView
    private val tagsRow: LinearLayout
    private val statsRow: LinearLayout

    init {
        orientation = VERTICAL
        background = GradientDrawable().apply {
            setColor(ContextCompat.getColor(context, R.color.vb_sheet))
            cornerRadius = dp(20).toFloat()
        }
        setPadding(dp(16), dp(15), dp(16), dp(15))
        elevation = dp(2).toFloat()

        val head = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        title = TextView(context).apply {
            textSize = 12.5f
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink2))
            maxLines = 1
        }
        meta = TextView(context).apply {
            textSize = 11.5f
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
            setPadding(0, dp(9), 0, 0)
        }
        hero = TextView(context).apply {
            setTextAppearance(R.style.TextAppearance_VitaBridge_Num)
            textSize = 44f
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
            includeFontPadding = false
            maxLines = 1
        }
        delta = TextView(context).apply {
            textSize = 11.5f
            gravity = Gravity.END
            maxLines = 1
            setPadding(dp(6), 0, 0, 0)
        }
        heroRow.addView(hero, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        heroRow.addView(delta, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(heroRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        lamp = VitaBridgeStatusLampView(context)
        addView(lamp, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        tagsRow = LinearLayout(context).apply { orientation = HORIZONTAL }
        addView(tagsRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(6) })

        statsRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            setPadding(0, dp(11), 0, 0)
        }
        addView(statsRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12) })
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
        hero.text = if (heroUnit.isNullOrBlank()) heroValue else "$heroValue ${heroUnit}"
        if (deltaText.isNullOrBlank()) {
            delta.visibility = GONE
        } else {
            delta.visibility = VISIBLE
            delta.text = deltaText
            delta.setTextColor(ContextCompat.getColor(context,
                if (deltaPositive) R.color.vb_leaf_ink else R.color.vb_amber_ink))
        }
        if (lampState == null || lampState.second.isBlank()) {
            lamp.visibility = GONE
        } else {
            lamp.visibility = VISIBLE
            lamp.setLamp(lampState.first, lampState.second)
        }
        tagsRow.removeAllViews()
        tags.forEach { t ->
            val tag = TextView(context).apply {
                text = t
                textSize = 11.5f
                setTextColor(ContextCompat.getColor(context, R.color.vb_sky))
                setPadding(dp(8), dp(3), dp(8), dp(3))
                background = GradientDrawable().apply {
                    setColor(ContextCompat.getColor(context, R.color.vb_sky_tint))
                    cornerRadius = dp(8).toFloat()
                }
            }
            tagsRow.addView(tag, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { rightMargin = dp(5) })
        }
        statsRow.removeAllViews()
        stats.take(4).forEachIndexed { idx, st ->
            val cell = LinearLayout(context).apply { orientation = VERTICAL }
            val v = TextView(context).apply {
                text = st.value
                setTextAppearance(R.style.TextAppearance_VitaBridge_Num)
                textSize = 17f
                setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
                maxLines = 1
            }
            val l = TextView(context).apply {
                text = st.label
                textSize = 11.5f
                setTextColor(ContextCompat.getColor(context, R.color.vb_ink3))
                maxLines = 1
            }
            cell.addView(v, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            cell.addView(l, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(3) })
            statsRow.addView(cell, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx > 0) leftMargin = dp(4)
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

    private val dp = { v: Int -> VitaBridgeUiMode.dp(context, v) }
    private val avg: TextView
    private val change: TextView

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(2), dp(4), dp(2), dp(6))
        avg = TextView(context).apply {
            textSize = 11.5f
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink2))
            maxLines = 1
        }
        change = TextView(context).apply {
            textSize = 11.5f
            maxLines = 1
            setPadding(dp(6), 0, 0, 0)
        }
        addView(avg, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(change, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
    }

    fun setContent(avgText: CharSequence, changeText: CharSequence? = null, positive: Boolean = true) {
        avg.text = avgText
        if (changeText.isNullOrBlank()) {
            change.visibility = GONE
        } else {
            change.visibility = VISIBLE
            change.text = changeText
            change.setTextColor(ContextCompat.getColor(context,
                if (positive) R.color.vb_leaf_ink else R.color.vb_amber_ink))
        }
    }
}
