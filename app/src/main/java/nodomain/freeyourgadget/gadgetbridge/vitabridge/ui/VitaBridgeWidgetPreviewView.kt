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
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import androidx.core.content.ContextCompat
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.capabilities.widgets.WidgetLayout

/**
 * Miniature brand-neutral wearable screen silhouette previewing any [WidgetLayout] grid.
 */
class VitaBridgeWidgetPreviewView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    data class CellSpec(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
    )

    private var layout: WidgetLayout = WidgetLayout.TOP_2_BOT_1
    private var filledFlags: List<Boolean>? = null
    private val rect = RectF()

    private val density = context.resources.displayMetrics.density
    private val bezelRadius = 10f * density
    private val bezelInset = 4f * density
    private val cellRadius = 3f * density

    private val bezelFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ContextCompat.getColor(context, R.color.vb_sunk)
    }
    private val bezelStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = ContextCompat.getColor(context, R.color.vb_hair)
    }
    private val filledPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = ContextCompat.getColor(context, R.color.vb_teal_tint)
    }
    private val filledStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = ContextCompat.getColor(context, R.color.vb_teal_ink)
    }
    private val emptyStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
        color = ContextCompat.getColor(context, R.color.vb_hair)
        pathEffect = DashPathEffect(floatArrayOf(3f * density, 2f * density), 0f)
    }

    @JvmOverloads
    fun bind(layout: WidgetLayout, filledFlags: List<Boolean>? = null) {
        this.layout = layout
        this.filledFlags = filledFlags
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val strokeHalf = bezelStroke.strokeWidth / 2f
        rect.set(strokeHalf, strokeHalf, w - strokeHalf, h - strokeHalf)
        canvas.drawRoundRect(rect, bezelRadius, bezelRadius, bezelFill)
        canvas.drawRoundRect(rect, bezelRadius, bezelRadius, bezelStroke)

        val innerL = bezelInset
        val innerT = bezelInset
        val innerW = (w - bezelInset * 2f).coerceAtLeast(1f)
        val innerH = (h - bezelInset * 2f).coerceAtLeast(1f)

        val cells = layoutCellRects(layout)
        val flags = filledFlags
        cells.forEachIndexed { index, cell ->
            rect.set(
                innerL + cell.left * innerW,
                innerT + cell.top * innerH,
                innerL + cell.right * innerW,
                innerT + cell.bottom * innerH,
            )
            val isFilled = flags == null || flags.getOrElse(index) { false }
            if (isFilled) {
                canvas.drawRoundRect(rect, cellRadius, cellRadius, filledPaint)
                canvas.drawRoundRect(rect, cellRadius, cellRadius, filledStroke)
            } else {
                canvas.drawRoundRect(rect, cellRadius, cellRadius, emptyStroke)
            }
        }
    }

    companion object {
        private const val GAP = 0.08f

        @JvmStatic
        fun layoutCellRects(layout: WidgetLayout): List<CellSpec> {
            val g = GAP
            val halfW = (1f - g) / 2f
            val halfH = (1f - g) / 2f
            val thirdH = (1f - g * 2f) / 3f
            val twoThirdsH = thirdH * 2f + g

            return when (layout) {
                WidgetLayout.TOP_1_BOT_2 -> listOf(
                    CellSpec(0f, 0f, 1f, halfH),
                    CellSpec(0f, halfH + g, halfW, 1f),
                    CellSpec(halfW + g, halfH + g, 1f, 1f),
                )
                WidgetLayout.TOP_2_BOT_1 -> listOf(
                    CellSpec(0f, 0f, halfW, halfH),
                    CellSpec(halfW + g, 0f, 1f, halfH),
                    CellSpec(0f, halfH + g, 1f, 1f),
                )
                WidgetLayout.TOP_2_BOT_2 -> listOf(
                    CellSpec(0f, 0f, halfW, halfH),
                    CellSpec(halfW + g, 0f, 1f, halfH),
                    CellSpec(0f, halfH + g, halfW, 1f),
                    CellSpec(halfW + g, halfH + g, 1f, 1f),
                )
                WidgetLayout.TWO_BY_TWO_SINGLE,
                WidgetLayout.ONE_BY_TWO_SINGLE,
                WidgetLayout.TWO_BY_THREE_SINGLE -> listOf(
                    CellSpec(0f, 0f, 1f, 1f),
                )
                WidgetLayout.TWO -> listOf(
                    CellSpec(0f, 0f, 1f, halfH),
                    CellSpec(0f, halfH + g, 1f, 1f),
                )
                WidgetLayout.TOP_2_BOT_2X2 -> listOf(
                    CellSpec(0f, 0f, halfW, thirdH),
                    CellSpec(halfW + g, 0f, 1f, thirdH),
                    CellSpec(0f, thirdH + g, 1f, 1f),
                )
                WidgetLayout.TOP_2X2_BOT_2 -> listOf(
                    CellSpec(0f, 0f, 1f, twoThirdsH),
                    CellSpec(0f, twoThirdsH + g, halfW, 1f),
                    CellSpec(halfW + g, twoThirdsH + g, 1f, 1f),
                )
                WidgetLayout.TOP_1_BOT_2X2 -> listOf(
                    CellSpec(0f, 0f, 1f, thirdH),
                    CellSpec(0f, thirdH + g, 1f, 1f),
                )
                WidgetLayout.TOP_2X2_BOT_1 -> listOf(
                    CellSpec(0f, 0f, 1f, twoThirdsH),
                    CellSpec(0f, twoThirdsH + g, 1f, 1f),
                )
            }
        }
    }
}
