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
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import nodomain.freeyourgadget.gadgetbridge.R
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * Real-time vector analog watch dial for mechanical hand calibration screens.
 * Adapts automatically to Light, Dark, and AMOLED VitaBridge tokens.
 */
class VitaBridgeAnalogDialView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var hour12: Int = 12
    private var minute: Int = 0
    private var second: Int? = 0
    private var singleHandMode: Boolean = false
    private var singleHandAngleDeg: Float = 0f

    private val facePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val minorTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val majorTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val hourHandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val minuteHandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val secondHandPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val pivotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    init {
        applyPalette()
    }

    private fun applyPalette() {
        val ctx = context
        val dp = { v: Float -> v * resources.displayMetrics.density }
        facePaint.color = ContextCompat.getColor(ctx, R.color.vb_sunk)
        ringPaint.color = ContextCompat.getColor(ctx, R.color.vb_hair)
        ringPaint.strokeWidth = dp(2f)
        minorTickPaint.color = ContextCompat.getColor(ctx, R.color.vb_ink4)
        minorTickPaint.strokeWidth = dp(1.2f)
        majorTickPaint.color = ContextCompat.getColor(ctx, R.color.vb_ink)
        majorTickPaint.strokeWidth = dp(2.4f)
        hourHandPaint.color = ContextCompat.getColor(ctx, R.color.vb_ink)
        hourHandPaint.strokeWidth = dp(5f)
        minuteHandPaint.color = ContextCompat.getColor(ctx, R.color.vb_ink)
        minuteHandPaint.strokeWidth = dp(3.2f)
        secondHandPaint.color = ContextCompat.getColor(ctx, R.color.vb_coral)
        secondHandPaint.strokeWidth = dp(1.8f)
        pivotPaint.color = ContextCompat.getColor(ctx, R.color.vb_ink)
    }

    fun setTime(hour12: Int, minute: Int, second: Int?) {
        this.singleHandMode = false
        this.hour12 = hour12
        this.minute = minute
        this.second = second
        invalidate()
    }

    fun setSingleHandAngle(degrees: Float) {
        this.singleHandMode = true
        this.singleHandAngleDeg = ((degrees % 360f) + 360f) % 360f
        invalidate()
    }

    fun getSingleHandAngle(): Float = singleHandAngleDeg

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val defaultPx = (DEFAULT_DIAL_SIZE_DP * resources.displayMetrics.density).toInt()
        val desiredW = maxOf(suggestedMinimumWidth, defaultPx + paddingLeft + paddingRight)
        val desiredH = maxOf(suggestedMinimumHeight, defaultPx + paddingTop + paddingBottom)
        setMeasuredDimension(
            resolveSize(desiredW, widthMeasureSpec),
            resolveSize(desiredH, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val density = resources.displayMetrics.density
        val contentW = (width - paddingLeft - paddingRight).toFloat()
        val contentH = (height - paddingTop - paddingBottom).toFloat()
        if (contentW <= 0f || contentH <= 0f) return
        val cx = paddingLeft + contentW / 2f
        val cy = paddingTop + contentH / 2f
        val outerR = min(contentW, contentH) / 2f - ringPaint.strokeWidth - 2f * density
        if (outerR <= 0f) return

        canvas.drawCircle(cx, cy, outerR, facePaint)
        canvas.drawCircle(cx, cy, outerR, ringPaint)

        val tickOuter = outerR - 8f * resources.displayMetrics.density
        for (i in 0 until 60) {
            val isMajor = i % 5 == 0
            val len = (if (isMajor) 12f else 6f) * resources.displayMetrics.density
            val rad = Math.toRadians((i * 6 - 90).toDouble())
            val cosA = cos(rad).toFloat()
            val sinA = sin(rad).toFloat()
            val startR = tickOuter - len
            canvas.drawLine(
                cx + startR * cosA,
                cy + startR * sinA,
                cx + tickOuter * cosA,
                cy + tickOuter * sinA,
                if (isMajor) majorTickPaint else minorTickPaint,
            )
        }

        if (singleHandMode) {
            drawHand(canvas, cx, cy, tickOuter * 0.72f, 0f, singleHandAngleDeg, hourHandPaint)
        } else {
            val hDeg = (((hour12 % 12) + minute / 60f) * 30f)
            val mDeg = minute * 6f
            drawHand(canvas, cx, cy, tickOuter * 0.52f, 0f, hDeg, hourHandPaint)
            drawHand(canvas, cx, cy, tickOuter * 0.76f, 0f, mDeg, minuteHandPaint)
            val s = second
            if (s != null) {
                drawHand(
                    canvas,
                    cx,
                    cy,
                    tickOuter * 0.82f,
                    12f * resources.displayMetrics.density,
                    s * 6f,
                    secondHandPaint,
                )
            }
        }

        canvas.drawCircle(cx, cy, 5f * resources.displayMetrics.density, pivotPaint)
    }

    private fun drawHand(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        length: Float,
        tail: Float,
        degreesFromTop: Float,
        paint: Paint,
    ) {
        val rad = Math.toRadians((degreesFromTop - 90f).toDouble())
        val cosA = cos(rad).toFloat()
        val sinA = sin(rad).toFloat()
        canvas.drawLine(
            cx - tail * cosA,
            cy - tail * sinA,
            cx + length * cosA,
            cy + length * sinA,
            paint,
        )
    }

    companion object {
        private const val DEFAULT_DIAL_SIZE_DP = 180f
    }
}
