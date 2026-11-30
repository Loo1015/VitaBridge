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
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.Checkable
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceGroupAdapter
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import nodomain.freeyourgadget.gadgetbridge.R

/**
 * VitaBridge Preference Styler v2:
 * Globally upgrades all AndroidX PreferenceFragmentCompat secondary & tertiary screens
 * into calm paper/AMOLED canvas + grouped 20dp rounded cards with:
 * - Adapter-position group boundary calculation (zero scroll-time corner slicing)
 * - Per-row rounded background + outline clipping (zero square ripple bleed)
 * - Preserved disabled alpha (0.42f)
 * - Clean trailing chevrons on navigation/picker rows without switch/checkbox widgets
 * - Contrasting-surface stroke & AMOLED pure black compatibility
 */
object VitaBridgePreferenceStyler {

    private const val CHEVRON_TAG = "vb_pref_trailing_chevron"

    @JvmStatic
    fun apply(fragment: PreferenceFragmentCompat) {
        if (!VitaBridgeUiMode.isEnabled()) return
        val ctx = fragment.context ?: return
        val rv = runCatching { fragment.listView }.getOrNull() ?: return

        fragment.setDivider(null)
        fragment.setDividerHeight(0)

        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        rv.setBackgroundColor(VitaBridgeUiMode.canvasColor(ctx))
        rv.setPadding(dp(20), dp(8), dp(20), dp(36))
        rv.clipToPadding = false
        rv.clipChildren = false
        rv.isVerticalScrollBarEnabled = false
        rv.overScrollMode = View.OVER_SCROLL_NEVER
        VitaBridgeUiMode.disableClippingRecursively(rv)

        // Disable cross-fade change animations so toggling SwitchPreferenceCompat never
        // leaves recycled/transitioning rows in NO_POSITION with stale alpha or missing siblings.
        (rv.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false

        val tagKey = R.id.vb_pref_styler_tag
        if (rv.getTag(tagKey) == true) {
            restyleVisibleChildren(ctx, rv)
            return
        }
        rv.setTag(tagKey, true)

        rv.addItemDecoration(GroupedCardDecoration(ctx))
        rv.addOnChildAttachStateChangeListener(object : RecyclerView.OnChildAttachStateChangeListener {
            override fun onChildViewAttachedToWindow(view: View) {
                styleRow(ctx, rv, view)
            }

            override fun onChildViewDetachedFromWindow(view: View) = Unit
        })

        val restyleAll = Runnable { restyleVisibleChildren(ctx, rv) }
        rv.adapter?.registerAdapterDataObserver(object : RecyclerView.AdapterDataObserver() {
            override fun onChanged() { rv.post(restyleAll) }
            override fun onItemRangeChanged(positionStart: Int, itemCount: Int) { rv.post(restyleAll) }
            override fun onItemRangeChanged(positionStart: Int, itemCount: Int, payload: Any?) { rv.post(restyleAll) }
            override fun onItemRangeInserted(positionStart: Int, itemCount: Int) { rv.post(restyleAll) }
            override fun onItemRangeRemoved(positionStart: Int, itemCount: Int) { rv.post(restyleAll) }
            override fun onItemRangeMoved(fromPosition: Int, toPosition: Int, itemCount: Int) { rv.post(restyleAll) }
        })
    }

    private fun restyleVisibleChildren(ctx: Context, rv: RecyclerView) {
        for (i in 0 until rv.childCount) {
            val child = rv.getChildAt(i) ?: continue
            styleRow(ctx, rv, child)
        }
        rv.invalidateItemDecorations()
    }

    @Suppress("RestrictedApi")
    private fun isPositionCategory(rv: RecyclerView, position: Int): Boolean {
        val adapter = rv.adapter ?: return false
        if (position < 0 || position >= adapter.itemCount) return false
        if (adapter is PreferenceGroupAdapter) {
            return adapter.getItem(position) is PreferenceCategory
        }
        val vh = rv.findViewHolderForAdapterPosition(position)
        return vh != null && isCategoryHeaderView(vh.itemView)
    }

    private fun isCategoryHeaderView(view: View): Boolean {
        val widgetFrame = view.findViewById<View?>(android.R.id.widget_frame)
        return widgetFrame == null && !view.isClickable
    }

    private fun computeGroupFlags(rv: RecyclerView, position: Int): Pair<Boolean, Boolean> {
        val adapter = rv.adapter ?: return true to true
        val count = adapter.itemCount
        if (position < 0 || position >= count) return true to true
        val isStart = position == 0 || isPositionCategory(rv, position - 1)
        val isEnd = position == count - 1 || isPositionCategory(rv, position + 1)
        return isStart to isEnd
    }

    private fun styleRow(ctx: Context, rv: RecyclerView, view: View) {
        val pos = rv.getChildAdapterPosition(view)
        val isCategory = if (pos != RecyclerView.NO_POSITION) {
            isPositionCategory(rv, pos)
        } else {
            isCategoryHeaderView(view)
        }

        val title = view.findViewById<TextView?>(android.R.id.title)
        val summary = view.findViewById<TextView?>(android.R.id.summary)
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }

        if (isCategory) {
            view.background = null
            view.foreground = null
            view.elevation = 0f
            view.clipToOutline = false
            view.alpha = 1f
            view.findViewById<View?>(androidx.preference.R.id.icon_frame)?.visibility = View.GONE
            view.findViewById<View?>(android.R.id.icon_frame)?.visibility = View.GONE
            view.setPadding(dp(4), dp(16), dp(4), dp(8))
            (title?.parent as? View)?.let { parent ->
                if (parent !== view) {
                    parent.setPadding(0, 0, 0, 0)
                    (parent.layoutParams as? ViewGroup.MarginLayoutParams)?.apply {
                        marginStart = 0
                        marginEnd = 0
                    }
                }
            }
            title?.apply {
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                setPadding(0, 0, 0, 0)
                alpha = 1f
            }
            summary?.apply {
                textSize = 12f
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                setPadding(0, dp(3), 0, 0)
                alpha = 1f
            }
            removeTrailingChevron(view)
            return
        }

        // Regular preference row
        val (isStart, isEnd) = computeGroupFlags(rv, pos)
        val r = dp(20).toFloat()
        val topR = if (isStart) r else 0f
        val botR = if (isEnd) r else 0f
        val contrasting = VitaBridgeUiMode.isContrastingSurfaces(ctx)

        val bg = GradientDrawable().apply {
            setColor(ContextCompat.getColor(ctx, R.color.vb_sheet))
            cornerRadii = floatArrayOf(topR, topR, topR, topR, botR, botR, botR, botR)
            if (contrasting) {
                setStroke(dp(1).coerceAtLeast(1), ContextCompat.getColor(ctx, R.color.vb_hair))
            }
        }
        view.background = bg
        view.outlineProvider = ViewOutlineProvider.BACKGROUND
        view.clipToOutline = true
        view.elevation = dp(1).toFloat()
        view.setPadding(dp(16), dp(13), dp(14), dp(13))

        if (view.isClickable && view.isEnabled) {
            VitaBridgeUiMode.applyRippleForeground(view)
        } else {
            view.foreground = null
        }

        val enabled = view.isEnabled && (title?.isEnabled != false)
        val rowAlpha = if (enabled) 1f else 0.42f
        view.alpha = rowAlpha

        title?.apply {
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
        }
        summary?.apply {
            textSize = 12.5f
            setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
        }

        val widgetFrame = view.findViewById<ViewGroup?>(android.R.id.widget_frame)
        val hasInteractiveWidget = widgetFrame != null && hasCheckableOrControl(widgetFrame)
        if (view.isClickable && !hasInteractiveWidget && widgetFrame != null) {
            ensureTrailingChevron(ctx, widgetFrame)
        } else {
            removeTrailingChevron(view)
        }
    }

    private fun hasCheckableOrControl(group: ViewGroup): Boolean {
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            if (child.tag == CHEVRON_TAG) continue
            if (child.visibility == View.VISIBLE && (child is Checkable || child is ViewGroup)) {
                return true
            }
        }
        return false
    }

    private fun ensureTrailingChevron(ctx: Context, widgetFrame: ViewGroup) {
        widgetFrame.visibility = View.VISIBLE
        val existing = widgetFrame.findViewWithTag<View?>(CHEVRON_TAG)
        if (existing != null) {
            existing.visibility = View.VISIBLE
            return
        }
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        val chev = ImageView(ctx).apply {
            tag = CHEVRON_TAG
            layoutParams = LinearLayout.LayoutParams(dp(16), dp(16)).apply {
                gravity = Gravity.CENTER_VERTICAL
                marginStart = dp(8)
            }
            setImageResource(R.drawable.ic_vb_chev)
            setColorFilter(ContextCompat.getColor(ctx, R.color.vb_ink4))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        widgetFrame.addView(chev)
    }

    private fun removeTrailingChevron(view: View) {
        val existing = view.findViewWithTag<View?>(CHEVRON_TAG) ?: return
        (existing.parent as? ViewGroup)?.removeView(existing)
    }

    private class GroupedCardDecoration(ctx: Context) : RecyclerView.ItemDecoration() {
        private val dividerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = ContextCompat.getColor(ctx, R.color.vb_hair)
        }
        private val dividerInset = VitaBridgeUiMode.dp(ctx, 16).toFloat()
        private val dividerHeight = VitaBridgeUiMode.dp(ctx, 1).toFloat().coerceAtLeast(1f)
        private val groupGapBottom = VitaBridgeUiMode.dp(ctx, 12)

        override fun getItemOffsets(
            outRect: Rect,
            view: View,
            parent: RecyclerView,
            state: RecyclerView.State
        ) {
            val pos = parent.getChildAdapterPosition(view)
            if (pos == RecyclerView.NO_POSITION) {
                outRect.set(0, 0, 0, 0)
                return
            }
            if (isPositionCategory(parent, pos)) {
                outRect.set(0, VitaBridgeUiMode.dp(view.context, 4), 0, 0)
                return
            }
            val (_, isEnd) = computeGroupFlags(parent, pos)
            outRect.set(0, 0, 0, if (isEnd) groupGapBottom else 0)
        }

        override fun onDrawOver(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
            val childCount = parent.childCount
            if (childCount == 0) return

            val left = parent.paddingLeft.toFloat()
            val right = (parent.width - parent.paddingRight).toFloat()
            if (right <= left) return

            for (i in 0 until childCount) {
                val child = parent.getChildAt(i)
                val pos = parent.getChildAdapterPosition(child)
                if (pos == RecyclerView.NO_POSITION) continue
                if (isPositionCategory(parent, pos)) continue

                // Re-sync corners in case dataset changed without re-attach
                val (_, isEnd) = computeGroupFlags(parent, pos)
                if (!isEnd) {
                    val divY = child.bottom.toFloat()
                    c.drawRect(
                        left + dividerInset,
                        divY - dividerHeight,
                        right - dividerInset,
                        divY,
                        dividerPaint
                    )
                }
            }
        }
    }
}
