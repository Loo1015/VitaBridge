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
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import nodomain.freeyourgadget.gadgetbridge.R

/**
 * Direction A single source of truth for programmatic filter chip strips.
 *
 * Mirrors `Widget.VitaBridge.NotificationFilter`: a 32dp full-pill visual inside a 48dp touch
 * target, 13sp Bold, 14dp horizontal padding and 8dp spacing. Selection is expressed only through
 * semantic tokens — selected is `vb_bg_pill_teal_solid` + `vb_on_accent`, unselected is
 * `vb_bg_pill_white_outline` + `vb_ink2` — so no call site ever hard-codes white on brand teal.
 *
 * Used by the supported-devices category strip; XML chip groups keep using the matching
 * `Widget.VitaBridge.NotificationFilter` style.
 */
object VitaBridgeFilterChips {
    const val PILL_RADIUS_DP = 99
    const val VISUAL_HEIGHT_DP = 32
    const val TOUCH_TARGET_DP = 48
    const val SPACING_DP = 8
    const val PADDING_HORIZONTAL_DP = 14
    const val TEXT_SP = 13f

    // Resource ids are not compile-time constants under non-transitive R classes, so these stay
    // `val` (a `const val` would fold to 0 and throw NotFoundException at runtime).
    @DrawableRes
    private val SELECTED_BG = R.drawable.vb_bg_pill_teal_solid
    @DrawableRes
    private val UNSELECTED_BG = R.drawable.vb_bg_pill_white_outline

    /**
     * A horizontal strip of filter chips.
     *
     * [setSelectedIndex] restyles the chips without firing `onSelected`, so a screen that stores
     * its filter elsewhere can sync the strip silently (no callback echo).
     */
    data class Handle(
        val root: LinearLayout,
        val chips: List<FrameLayout>,
        val labels: List<TextView>,
        val setSelectedIndex: (Int) -> Unit,
    )

    @JvmStatic
    @JvmOverloads
    fun build(
        context: Context,
        labels: List<CharSequence>,
        selectedIndex: Int,
        spacingDp: Int = SPACING_DP,
        onSelected: (Int) -> Unit,
    ): Handle {
        val chipRows = mutableListOf<FrameLayout>()
        val labelViews = mutableListOf<TextView>()

        fun applySelection(index: Int) {
            chipRows.forEachIndexed { i, chip ->
                val selected = i == index
                chip.isSelected = selected
                // Paint the pill background on the 32dp visual pill, NOT the 48dp touch wrapper.
                val pill = labelViews[i]
                pill.setBackgroundResource(if (selected) SELECTED_BG else UNSELECTED_BG)
                pill.setTextColor(
                    ContextCompat.getColor(
                        context,
                        if (selected) R.color.vb_on_accent else R.color.vb_ink2,
                    ),
                )
            }
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // The 48dp touch wrappers are taller than the 32dp pills; nothing may clip the
            // horizontal-scroll host's ripple or the ripple halo around each pill.
            clipChildren = false
            clipToPadding = false
        }

        labels.forEachIndexed { index, label ->
            val pill = TextView(context).apply {
                text = label
                textSize = TEXT_SP
                setTypeface(null, android.graphics.Typeface.BOLD)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                gravity = Gravity.CENTER
                includeFontPadding = false
                minWidth = 0
                minimumWidth = 0
                minHeight = dp(context, VISUAL_HEIGHT_DP)
                minimumHeight = dp(context, VISUAL_HEIGHT_DP)
                setPadding(dp(context, PADDING_HORIZONTAL_DP), 0, dp(context, PADDING_HORIZONTAL_DP), 0)
                isClickable = false
                isFocusable = false
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            val chip = object : FrameLayout(context) {
                override fun getAccessibilityClassName(): CharSequence = Button::class.java.name
            }.apply {
                minimumHeight = dp(context, TOUCH_TARGET_DP)
                minimumWidth = dp(context, TOUCH_TARGET_DP)
                isClickable = true
                isFocusable = true
                isEnabled = true
                contentDescription = label
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    dp(context, TOUCH_TARGET_DP),
                ).apply {
                    if (chipRows.isNotEmpty()) marginStart = dp(context, spacingDp)
                }
                addView(
                    pill,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        dp(context, VISUAL_HEIGHT_DP),
                        Gravity.CENTER,
                    ),
                )
                VitaBridgeUiMode.applyRippleForeground(this, PILL_RADIUS_DP)
                setOnClickListener {
                    applySelection(index)
                    onSelected(index)
                }
            }
            chipRows += chip
            labelViews += pill
            root.addView(chip)
        }
        applySelection(if (selectedIndex in labels.indices) selectedIndex else -1)

        return Handle(root, chipRows, labelViews, ::applySelection)
    }

    /** Resolves the visual pill of a chip produced by [build]. */
    @JvmStatic
    fun pillOf(chip: View): TextView = requireNotNull(chip as? ViewGroup) {
        "View is not a VitaBridgeFilterChips chip"
    }.getChildAt(0) as TextView

    private fun dp(context: Context, value: Int): Int = VitaBridgeUiMode.dp(context, value)
}
