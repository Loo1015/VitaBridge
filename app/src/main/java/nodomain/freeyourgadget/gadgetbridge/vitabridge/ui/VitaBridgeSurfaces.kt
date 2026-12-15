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
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import com.google.android.material.card.MaterialCardView
import nodomain.freeyourgadget.gadgetbridge.R

/**
 * Direction A single source of truth for content surfaces: cards, section labels, dividers and
 * quiet notice boxes. Screens compose these instead of hand-rolling `MaterialCardView` geometry,
 * so radius, elevation, stroke and ink stay identical across every page.
 */
object VitaBridgeSurfaces {
    const val CARD_RADIUS_DP = 20
    const val SURFACE_ELEVATION_DP = 2
    const val NESTED_ELEVATION_DP = 1
    const val SECTION_LABEL_SP = 13f
    const val NOTICE_SP = 12.5f
    const val DIVIDER_INSET_DP = 16

    enum class Level {
        /** Main page canvas card: 20dp radius, 2dp elevation. */
        SURFACE,

        /** Card nested inside a BottomSheetDialog: 20dp radius, 1dp elevation (no heavy double shadow). */
        NESTED,
    }

    @JvmStatic
    @JvmOverloads
    fun card(
        context: Context,
        level: Level = Level.SURFACE,
        topMarginDp: Int = 0,
        bottomMarginDp: Int = 0,
    ): MaterialCardView = MaterialCardView(context).apply {
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            if (topMarginDp > 0) topMargin = dp(context, topMarginDp)
            if (bottomMarginDp > 0) bottomMargin = dp(context, bottomMarginDp)
        }
        radius = dp(context, CARD_RADIUS_DP).toFloat()
        cardElevation = dp(
            context,
            if (level == Level.SURFACE) SURFACE_ELEVATION_DP else NESTED_ELEVATION_DP,
        ).toFloat()
        setCardBackgroundColor(ContextCompat.getColor(context, R.color.vb_sheet))
        strokeWidth = if (VitaBridgeUiMode.isContrastingSurfaces(context)) dp(context, 1) else 0
        setStrokeColor(ContextCompat.getColor(context, R.color.vb_hair))
    }

    /** Convenience helper returning `(card, verticalRows)` with `card.addView(rows)` already wired. */
    @JvmStatic
    @JvmOverloads
    fun cardContainer(
        context: Context,
        level: Level = Level.SURFACE,
        topMarginDp: Int = 0,
        bottomMarginDp: Int = 0,
    ): Pair<MaterialCardView, LinearLayout> {
        val card = card(context, level, topMarginDp, bottomMarginDp)
        val rows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        card.addView(rows, MATCH_PARENT, WRAP_CONTENT)
        return card to rows
    }

    /**
     * Non-scrolling vertical slot inside a clipped scroll viewport's content column
     * (e.g. [VitaBridgePageScaffold.newContent]) for dynamically swapped [card] views.
     * Disables child clipping on this wrapper alone so 2dp card shadows and 1dp strokes are
     * never sliced off while the enclosing scroll viewport stays strictly clipped.
     */
    @JvmStatic
    fun cardColumn(context: Context): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
    }

    /** Unified section label: 13sp bold `vb_ink2`, 2dp start inset, accessibility heading. */
    @JvmStatic
    @JvmOverloads
    fun sectionHeader(
        context: Context,
        title: CharSequence,
        topPaddingDp: Int = 14,
        bottomPaddingDp: Int = 8,
    ): TextView = TextView(context).apply {
        text = title
        textSize = SECTION_LABEL_SP
        setTypeface(null, Typeface.BOLD)
        setTextColor(ContextCompat.getColor(context, R.color.vb_ink2))
        setPadding(dp(context, 2), dp(context, topPaddingDp), 0, dp(context, bottomPaddingDp))
        ViewCompat.setAccessibilityHeading(this, true)
    }

    /** Unified 1dp hairline divider with a 16dp horizontal inset. */
    @JvmStatic
    @JvmOverloads
    fun divider(context: Context, horizontalInsetDp: Int = DIVIDER_INSET_DP): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(context, 1)).apply {
            marginStart = dp(context, horizontalInsetDp)
            marginEnd = dp(context, horizontalInsetDp)
        }
        setBackgroundColor(ContextCompat.getColor(context, R.color.vb_hair))
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    @JvmStatic
    @JvmOverloads
    fun addDivider(parent: LinearLayout, horizontalInsetDp: Int = DIVIDER_INSET_DP): View =
        divider(parent.context, horizontalInsetDp).also { parent.addView(it) }

    /**
     * Quiet Direction A notice box: `vb_sunk` fill, 16dp corners, 12.5sp `vb_ink2` body.
     * Used for formulas, footnotes and inline explanations inside cards.
     */
    @JvmStatic
    @JvmOverloads
    fun noticeBox(context: Context, text: CharSequence, topMarginDp: Int = 12): TextView = TextView(context).apply {
        this.text = text
        textSize = NOTICE_SP
        setTextColor(ContextCompat.getColor(context, R.color.vb_ink2))
        // 16dp rounded rectangle filled with the semantic sunk token (never a literal colour).
        background = GradientDrawable().apply {
            cornerRadius = dp(context, 16).toFloat()
            setColor(ContextCompat.getColor(context, R.color.vb_sunk))
        }
        setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 12))
        if (topMarginDp > 0) {
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(context, topMarginDp)
            }
        }
    }

    private fun dp(context: Context, value: Int): Int = VitaBridgeUiMode.dp(context, value)
}
