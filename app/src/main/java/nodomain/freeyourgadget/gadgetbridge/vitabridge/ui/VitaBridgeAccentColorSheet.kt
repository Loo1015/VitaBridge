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
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import com.google.android.material.card.MaterialCardView
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.AccentColor
import nodomain.freeyourgadget.gadgetbridge.util.ui.swatch

/**
 * VitaBridge-styled BottomSheet accent color selector replacing the raw ColorPickerDialog.
 */
object VitaBridgeAccentColorSheet {

    fun interface OnColorSelected {
        fun onSelected(color: AccentColor)
    }

    /** A tick is only justified when the picked accent actually changes. */
    internal fun shouldTick(current: AccentColor, picked: AccentColor): Boolean = current != picked

    /** Screen-reader label that announces both the option and its selected state. */
    internal fun optionLabel(
        color: AccentColor,
        selected: Boolean,
        context: Context? = null,
    ): String {
        val colorLabel = labelFor(color, context)
        if (context != null) {
            val resId = if (selected) {
                R.string.vb_r2_hc_accent_option_selected
            } else {
                R.string.vb_r2_hc_accent_option_unselected
            }
            return context.getString(resId, colorLabel)
        }
        return if (selected) "${colorLabel}，已选中" else "${colorLabel}，点击选择"
    }

    /** Preview label that announces the accent in effect right now. */
    internal fun previewLabel(color: AccentColor, context: Context? = null): String {
        val colorLabel = labelFor(color, context)
        return if (context != null) {
            context.getString(R.string.vb_r2_hc_accent_preview, colorLabel)
        } else {
            "当前强调色：$colorLabel"
        }
    }

    /** Brand token for the default BLUE preset; other presets use their own swatch value. */
    private fun accentSwatch(context: Context, color: AccentColor, dark: Boolean): Int =
        if (color == AccentColor.BLUE) {
            ContextCompat.getColor(context, R.color.vb_teal)
        } else {
            color.swatch(dark)
        }

    /** Picks dark slate ink or white depending on which achieves higher contrast on [swatchInt]. */
    internal fun checkmarkTint(context: Context, swatchInt: Int): Int {
        val darkInk = ContextCompat.getColor(context, R.color.vb_on_accent)
        return if (ColorUtils.calculateContrast(darkInk, swatchInt) >= ColorUtils.calculateContrast(Color.WHITE, swatchInt)) {
            darkInk
        } else {
            Color.WHITE
        }
    }

    @JvmStatic
    fun show(
        context: Context,
        dark: Boolean,
        current: AccentColor,
        listener: OnColorSelected
    ) {
        val dp = { v: Int -> VitaBridgeUiMode.dp(context, v) }
        val available = AccentColor.entries.filter { it.isAvailable(dark) }
        var selected = current
        val sheet = VitaBridgeBottomSheet.create(
            context,
            title = context.getString(R.string.vb_r2_hc_accent_sheet_title),
            subtitle = context.getString(R.string.vb_r2_hc_accent_sheet_subtitle),
            scrollable = true,
        )
        val dialog = sheet.dialog

        val gridBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            // The shell already supplies the 20dp sheet gutter; this column only adds the card's
            // own vertical breathing room inside the clipped scroll viewport.
            setPadding(0, dp(4), 0, dp(4))
        }
        // P3-03: a live preview of the current accent, rendered with VitaBridge theme tokens only.
        val previewFill = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(99).toFloat()
            setColor(accentSwatch(context, current, dark))
        }
        val previewBar = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(8))
            background = previewFill
            contentDescription = previewLabel(current, context)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
        }
        gridBox.addView(previewBar)
        available.chunked(3).forEachIndexed { rowIdx, rowColors ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (rowIdx > 0) topMargin = dp(10)
                }
            }
            for (colIdx in 0 until 3) {
                val color = rowColors.getOrNull(colIdx)
                if (color == null) {
                    row.addView(
                        View(context).apply {
                            layoutParams = LinearLayout.LayoutParams(0, 1, 1f).apply {
                                if (colIdx < 2) marginEnd = dp(10)
                            }
                        }
                    )
                    continue
                }
                val isSelected = color == selected
                val swatchInt = accentSwatch(context, color, dark)
                // ALLOWLISTED: compact 2-column swatch tile. A 16dp radius keeps the small square tile
                // from looking like a squircle; the 20dp content-card radius reads wrong at this size.
                // See VitaBridgeDesignSystemGuardTest.noScreenHandRollsMaterialCardView.
                val card = MaterialCardView(context).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (colIdx < 2) marginEnd = dp(10)
                    }
                    radius = dp(16).toFloat()
                    cardElevation = dp(1).toFloat()
                    setCardBackgroundColor(ContextCompat.getColor(context, R.color.vb_sheet))
                    strokeWidth = if (isSelected) dp(2) else 0
                    strokeColor = if (isSelected) swatchInt else Color.TRANSPARENT
                    isClickable = true
                    isFocusable = true
                    this.isSelected = isSelected
                    contentDescription = optionLabel(color, isSelected, context)
                    setOnClickListener { view ->
                        if (shouldTick(selected, color)) {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        selected = color
                        previewFill.setColor(accentSwatch(context, color, dark))
                        previewBar.contentDescription = previewLabel(color, context)
                        dialog.dismiss()
                        listener.onSelected(color)
                    }
                }
                val inner = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(8), dp(12), dp(8), dp(12))
                }
                val dot = FrameLayout(context).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                        bottomMargin = dp(8)
                    }
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(swatchInt)
                        if (color == AccentColor.WHITE) {
                            setStroke(dp(1), ContextCompat.getColor(context, R.color.vb_hair))
                        }
                    }
                    if (isSelected) {
                        addView(
                            ImageView(context).apply {
                                layoutParams = FrameLayout.LayoutParams(dp(17), dp(17), Gravity.CENTER)
                                setImageResource(R.drawable.ic_vb_check)
                                setColorFilter(checkmarkTint(context, swatchInt))
                            }
                        )
                    }
                }
                inner.addView(dot)
                inner.addView(
                    TextView(context).apply {
                        text = labelFor(color, context)
                        textSize = 12f
                        setTypeface(null, if (isSelected) Typeface.BOLD else Typeface.NORMAL)
                        setTextColor(
                            ContextCompat.getColor(
                                context,
                                if (isSelected) R.color.vb_ink else R.color.vb_ink2
                            )
                        )
                        maxLines = 1
                    }
                )
                card.addView(inner)
                row.addView(card)
            }
            gridBox.addView(row)
        }
        // The shared shell owns the single clipped scroll viewport for this sheet.
        sheet.body.addView(gridBox, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

        sheet.show()
    }

    @JvmStatic
    @JvmOverloads
    fun labelFor(color: AccentColor, context: Context? = null): String {
        if (context != null) {
            return context.getString(labelResFor(color))
        }
        return when (color) {
            AccentColor.BLUE -> "医疗青（默认）"
            AccentColor.TEAL -> "松石青"
            AccentColor.CYAN -> "晴空蓝"
            AccentColor.GREEN -> "森林绿"
            AccentColor.LIME -> "青柠绿"
            AccentColor.AMBER -> "琥珀金"
            AccentColor.ORANGE -> "活力橙"
            AccentColor.CORAL -> "珊瑚橙"
            AccentColor.RED -> "朱砂红"
            AccentColor.PINK -> "玫瑰粉"
            AccentColor.VIOLET -> "紫罗兰"
            AccentColor.INDIGO -> "深靛蓝"
            AccentColor.WHITE -> "极简白"
        }
    }

    private fun labelResFor(color: AccentColor): Int = when (color) {
        AccentColor.BLUE -> R.string.vb_r2_hc_accent_blue
        AccentColor.TEAL -> R.string.vb_r2_hc_accent_teal
        AccentColor.CYAN -> R.string.vb_r2_hc_accent_cyan
        AccentColor.GREEN -> R.string.vb_r2_hc_accent_green
        AccentColor.LIME -> R.string.vb_r2_hc_accent_lime
        AccentColor.AMBER -> R.string.vb_r2_hc_accent_amber
        AccentColor.ORANGE -> R.string.vb_r2_hc_accent_orange
        AccentColor.CORAL -> R.string.vb_r2_hc_accent_coral
        AccentColor.RED -> R.string.vb_r2_hc_accent_red
        AccentColor.PINK -> R.string.vb_r2_hc_accent_pink
        AccentColor.VIOLET -> R.string.vb_r2_hc_accent_violet
        AccentColor.INDIGO -> R.string.vb_r2_hc_accent_indigo
        AccentColor.WHITE -> R.string.vb_r2_hc_accent_white
    }
}
