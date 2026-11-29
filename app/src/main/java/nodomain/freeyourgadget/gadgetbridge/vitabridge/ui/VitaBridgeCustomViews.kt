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
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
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
