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
import android.graphics.RectF
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import nodomain.freeyourgadget.gadgetbridge.R

/**
 * 5-zone heart rate spectrum bar with aligned threshold labels beneath.
 */
class VitaBridgeHeartRateSpectrumView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    private var thresholds: IntArray = intArrayOf(95, 114, 133, 152, 171, 190)
    private var showMaxThresholdLabel: Boolean = true

    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rect = RectF()
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.vb_ink3)
        textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, resources.displayMetrics)
        fontFeatureSettings = "tnum"
        typeface = runCatching { ResourcesCompat.getFont(context, R.font.vb_num) }.getOrNull()
    }
    private val zoneColors = intArrayOf(
        ContextCompat.getColor(context, R.color.vb_kcal_rest),
        ContextCompat.getColor(context, R.color.vb_leaf),
        ContextCompat.getColor(context, R.color.vb_amber),
        ContextCompat.getColor(context, R.color.vb_orange),
        ContextCompat.getColor(context, R.color.vb_coral),
    )

    @JvmOverloads
    fun setThresholds(z1: Int, z2: Int, z3: Int, z4: Int, z5: Int, maxHr: Int, showMaxLabel: Boolean = true) {
        showMaxThresholdLabel = showMaxLabel
        val upper = if (showMaxLabel) {
            maxHr.coerceAtLeast(z5 + 1)
        } else {
            maxHr.coerceAtLeast(z5 + (z5 - z4).coerceAtLeast(10))
        }
        thresholds = intArrayOf(z1, z2, z3, z4, z5, upper)
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val fm = textPaint.fontMetrics
        val textH = (fm.descent - fm.ascent).toInt()
        val desiredW = suggestedMinimumWidth + paddingLeft + paddingRight
        val desiredH = paddingTop + VitaBridgeUiMode.dp(context, 10) + VitaBridgeUiMode.dp(context, 6) +
            textH + VitaBridgeUiMode.dp(context, 4) + paddingBottom
        setMeasuredDimension(
            resolveSize(desiredW, widthMeasureSpec),
            resolveSize(desiredH, heightMeasureSpec),
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val contentLeft = paddingLeft.toFloat()
        val contentRight = (width - paddingRight).toFloat()
        val contentTop = paddingTop.toFloat()
        val contentW = contentRight - contentLeft
        if (contentW <= 0f) return
        val barH = VitaBridgeUiMode.dp(context, 10).toFloat()
        val gap = VitaBridgeUiMode.dp(context, 2).toFloat()
        val radius = barH / 2f

        val minV = thresholds[0].toFloat()
        val maxV = thresholds[5].toFloat()
        val totalSpan = (maxV - minV).coerceAtLeast(1f)
        val usableW = (contentW - gap * 4f).coerceAtLeast(0f)

        var x = contentLeft
        for (i in 0 until 5) {
            val segSpan = (thresholds[i + 1] - thresholds[i]).coerceAtLeast(1).toFloat()
            val segW = (usableW * segSpan / totalSpan).coerceAtLeast(gap * 2f)
            val segLeft = x.coerceAtMost(contentRight)
            val right = if (i == 4) contentRight else (segLeft + segW).coerceIn(segLeft, contentRight)
            if (right > segLeft) {
                barPaint.color = zoneColors[i]
                rect.set(segLeft, contentTop, right, contentTop + barH)
                canvas.drawRoundRect(rect, radius, radius, barPaint)
            }
            x = (right + gap).coerceAtMost(contentRight)
        }

        val baseline = contentTop + barH + VitaBridgeUiMode.dp(context, 6).toFloat() - textPaint.fontMetrics.ascent
        val labelGap = VitaBridgeUiMode.dp(context, 4).toFloat()
        val lastLabelIdx = if (showMaxThresholdLabel) 5 else 4
        val maxLabelLeft = if (showMaxThresholdLabel) {
            contentRight - textPaint.measureText(thresholds[lastLabelIdx].toString())
        } else {
            Float.POSITIVE_INFINITY
        }
        textPaint.textAlign = Paint.Align.CENTER
        var lastLabelRight = Float.NEGATIVE_INFINITY
        for (i in 0..lastLabelIdx) {
            val label = thresholds[i].toString()
            val halfW = textPaint.measureText(label) * 0.5f
            val minCenter = contentLeft + halfW
            val maxCenter = (contentRight - halfW).coerceAtLeast(minCenter)
            val frac = ((thresholds[i] - minV) / totalSpan).coerceIn(0f, 1f)
            val center = when {
                i == 0 -> minCenter
                i == lastLabelIdx && showMaxThresholdLabel -> maxCenter
                else -> (contentLeft + frac * contentW).coerceIn(minCenter, maxCenter)
            }
            val drawLeft = center - halfW
            val drawRight = center + halfW
            val isEdge = i == 0 || (i == lastLabelIdx && showMaxThresholdLabel)
            if (!isEdge && (drawLeft < lastLabelRight + labelGap || drawRight > maxLabelLeft - labelGap)) continue
            canvas.drawText(label, center, baseline, textPaint)
            lastLabelRight = drawRight
        }
    }
}
