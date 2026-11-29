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
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.preference.PreferenceFragmentCompat
import androidx.recyclerview.widget.RecyclerView
import nodomain.freeyourgadget.gadgetbridge.R

/**
 * Globally upgrades legacy AndroidX PreferenceFragmentCompat secondary screens
 * in the VitaBridge flavor into unified calm paper (#F2F5F7) + grouped rounded-20dp
 * crisp white (#FFFFFF) card sheets with subtle inset hairlines and matching typography.
 *
 * Keeps upstream preference XMLs and activities completely untouched.
 */
object VitaBridgePreferenceStyler {

    @JvmStatic
    fun apply(fragment: PreferenceFragmentCompat) {
        if (!VitaBridgeUiMode.isEnabled()) return
        val ctx = fragment.context ?: return
        val rv = runCatching { fragment.listView }.getOrNull() ?: return

        fragment.setDivider(null)
        fragment.setDividerHeight(0)

        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        rv.setBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_paper))
        rv.setPadding(dp(16), dp(8), dp(16), dp(36))
        rv.clipToPadding = false
        rv.clipChildren = false
        VitaBridgeUiMode.disableClippingRecursively(rv)

        // Avoid adding duplicate decorations on view recreation
        val tagKey = R.id.vb_pref_styler_tag
        if (rv.getTag(tagKey) == true) return
        rv.setTag(tagKey, true)

        rv.addItemDecoration(GroupedCardDecoration(ctx))
        rv.addOnChildAttachStateChangeListener(object : RecyclerView.OnChildAttachStateChangeListener {
            override fun onChildViewAttachedToWindow(view: View) {
                styleRowTypography(ctx, view)
            }

            override fun onChildViewDetachedFromWindow(view: View) = Unit
        })
    }

    private fun isCategoryHeader(view: View): Boolean {
        // AndroidX PreferenceCategory has no widget_frame and is not clickable
        val widgetFrame = view.findViewById<View?>(android.R.id.widget_frame)
        return widgetFrame == null && !view.isClickable
    }

    private fun styleRowTypography(ctx: Context, view: View) {
        val title = view.findViewById<TextView?>(android.R.id.title)
        val summary = view.findViewById<TextView?>(android.R.id.summary)
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }

        if (isCategoryHeader(view)) {
            title?.apply {
                textSize = 13f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
            }
            view.setPadding(dp(4), dp(14), dp(4), dp(6))
        } else {
            title?.apply {
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
            }
            summary?.apply {
                textSize = 12.5f
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
            }
        }
    }

    private class GroupedCardDecoration(ctx: Context) : RecyclerView.ItemDecoration() {
        private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = ContextCompat.getColor(ctx, R.color.vb_sheet)
        }
        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = VitaBridgeUiMode.dp(ctx, 1).toFloat().coerceAtLeast(1f)
            color = ContextCompat.getColor(ctx, R.color.vb_hair)
        }
        private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = ContextCompat.getColor(ctx, R.color.vb_hair)
        }
        private val radius = VitaBridgeUiMode.dp(ctx, 20).toFloat()
        private val dividerInset = VitaBridgeUiMode.dp(ctx, 16).toFloat()
        private val dividerHeight = VitaBridgeUiMode.dp(ctx, 1).toFloat().coerceAtLeast(1f)
        private val groupGapBottom = VitaBridgeUiMode.dp(ctx, 10)
        private val rect = RectF()

        override fun getItemOffsets(
            outRect: Rect,
            view: View,
            parent: RecyclerView,
            state: RecyclerView.State
        ) {
            if (isCategoryHeader(view)) {
                outRect.set(0, VitaBridgeUiMode.dp(view.context, 4), 0, 0)
            } else {
                outRect.set(0, 0, 0, 0)
            }
        }

        override fun onDraw(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
            val childCount = parent.childCount
            if (childCount == 0) return

            val left = parent.paddingLeft.toFloat()
            val right = (parent.width - parent.paddingRight).toFloat()
            if (right <= left) return

            var i = 0
            while (i < childCount) {
                val child = parent.getChildAt(i)
                if (isCategoryHeader(child)) {
                    i++
                    continue
                }
                // Find contiguous run of regular preference rows
                val startIdx = i
                var endIdx = i
                while (endIdx + 1 < childCount && !isCategoryHeader(parent.getChildAt(endIdx + 1))) {
                    endIdx++
                }

                val firstView = parent.getChildAt(startIdx)
                val lastView = parent.getChildAt(endIdx)
                val top = firstView.top.toFloat()
                val bottom = lastView.bottom.toFloat()

                rect.set(left, top, right, bottom)
                c.drawRoundRect(rect, radius, radius, cardPaint)
                c.drawRoundRect(rect, radius, radius, borderPaint)

                // Inset hairline dividers between sibling rows inside the same card
                for (rowIdx in startIdx until endIdx) {
                    val rowView = parent.getChildAt(rowIdx)
                    val divY = rowView.bottom.toFloat()
                    c.drawRect(
                        left + dividerInset,
                        divY - dividerHeight * 0.5f,
                        right - dividerInset,
                        divY + dividerHeight * 0.5f,
                        dividerPaint
                    )
                }

                i = endIdx + 1
            }
        }
    }
}
