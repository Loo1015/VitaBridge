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
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.bottomsheet.BottomSheetDialog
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

    @JvmStatic
    fun show(
        context: Context,
        dark: Boolean,
        current: AccentColor,
        listener: OnColorSelected
    ) {
        val dp = { v: Int -> VitaBridgeUiMode.dp(context, v) }
        val available = AccentColor.entries.filter { it.isAvailable(dark) }
        val dialog = BottomSheetDialog(context)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, dp(12), 0, dp(26))
        }

        // Drag handle
        root.addView(
            View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(38), dp(4)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    bottomMargin = dp(14)
                }
                setBackgroundResource(R.drawable.vb_bg_pill_sunk_outline)
            }
        )

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), 0, dp(20), 0)
        }
        root.addView(header)
        header.addView(
            TextView(context).apply {
                text = "选择主题强调色"
                textSize = 20f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
            }
        )
        header.addView(
            TextView(context).apply {
                text = "关闭「跟随壁纸动态色彩」后生效 · 医疗青为默认品牌色"
                textSize = 12.5f
                setTextColor(ContextCompat.getColor(context, R.color.vb_ink3))
                setPadding(0, dp(4), 0, dp(16))
            }
        )

        val gridBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            // Phase 3 shadow audit: keep the card gutter inside the full-width scroll viewport.
            setPadding(dp(20), dp(4), dp(20), dp(4))
        }
        available.chunked(3).forEachIndexed { rowIdx, rowColors ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
                clipToPadding = false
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
                val isSelected = color == current
                val swatchInt = if (color == AccentColor.BLUE) {
                    ContextCompat.getColor(context, R.color.vb_teal)
                } else {
                    color.swatch(dark)
                }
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
                    setOnClickListener {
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
                                setColorFilter(if (color == AccentColor.WHITE) Color.BLACK else Color.WHITE)
                            }
                        )
                    }
                }
                inner.addView(dot)
                inner.addView(
                    TextView(context).apply {
                        text = labelFor(color)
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
        val gridScroll = NestedScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipChildren = true
            clipToPadding = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            addView(gridBox)
        }
        root.addView(gridScroll)

        VitaBridgeUiMode.applyVitaBridgeBottomSheet(dialog, root)
        dialog.show()
    }

    @JvmStatic
    fun labelFor(color: AccentColor): String = when (color) {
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
