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
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.appcompat.widget.AppCompatRadioButton
import androidx.core.content.ContextCompat
import nodomain.freeyourgadget.gadgetbridge.R

/**
 * Direction A single source of truth for segmented pickers and tab switchers.
 *
 * One track geometry (`vb_sunk` fill, 14dp corners, 4dp inset) and one active thumb (`vb_sheet`
 * fill, 10dp corners, 1dp elevation, `vb_teal_ink` bold 13sp) for every segmented control, whether
 * it is a compact inline settings row, a full-width tab switcher or the Welcome theme picker.
 *
 * Two flavours share those exact tokens:
 * - [build] renders plain [TextView] segments for immediate-effect pickers / tab switchers.
 * - [buildRadioGroup] renders a [RadioGroup] of [AppCompatRadioButton]s so native single-choice
 *   semantics (and Robolectric-friendly `check()`) behave exactly as before.
 *
 * Large-font users never get crushed labels: both builders stack segments vertically when
 * `fontScale >= 1.5` and the caller allows it.
 */
object VitaBridgeSegmentedControl {
    const val TRACK_RADIUS_DP = 14
    const val THUMB_RADIUS_DP = 10
    const val TRACK_PADDING_DP = 4
    const val SEGMENT_TEXT_SP = 13f
    const val SEGMENT_PADDING_HORIZONTAL_DP = 10
    const val DEFAULT_SEGMENT_MIN_HEIGHT_DP = 40
    const val RADIO_SEGMENT_MIN_HEIGHT_DP = 48
    const val LARGE_FONT_SCALE = 1.5f

    /** Handle for a [build] track; [setSelectedIndex] moves the thumb without firing the callback. */
    data class Handle(
        val root: LinearLayout,
        val segments: List<TextView>,
        val setSelectedIndex: (Int) -> Unit,
    )

    /** Handle for a [buildRadioGroup] track; [selectSilently] never echoes `onSelected`. */
    data class RadioHandle(
        val root: RadioGroup,
        val segmentIds: List<Int>,
        val selectSilently: (Int) -> Unit,
    )

    @JvmStatic
    @JvmOverloads
    fun build(
        context: Context,
        labels: List<CharSequence>,
        selectedIndex: Int,
        minSegmentHeightDp: Int = DEFAULT_SEGMENT_MIN_HEIGHT_DP,
        allowVerticalOnLargeFont: Boolean = false,
        fillWidth: Boolean = false,
        onSelected: (Int) -> Unit,
    ): Handle {
        val vertical = allowVerticalOnLargeFont && isLargeFont(context)
        val stretch = fillWidth || vertical
        val segments = mutableListOf<TextView>()

        fun applySelection(index: Int) {
            // -1 (or any out-of-range index) means "nothing selected", e.g. a stored free-form value
            // that is not one of the presets yet. The track still renders and stays clickable.
            segments.forEachIndexed { i, segment ->
                val selected = i == index
                segment.isSelected = selected
                segment.elevation = if (selected) dp(context, 1).toFloat() else 0f
                segment.background = if (selected) {
                    roundedFill(context, R.color.vb_sheet, THUMB_RADIUS_DP)
                } else {
                    null
                }
                segment.setTextColor(
                    ContextCompat.getColor(
                        context,
                        if (selected) R.color.vb_teal_ink else R.color.vb_ink2,
                    ),
                )
            }
        }

        val track = LinearLayout(context).apply {
            orientation = if (vertical) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            background = roundedFill(context, R.color.vb_sunk, TRACK_RADIUS_DP)
            setPadding(
                dp(context, TRACK_PADDING_DP),
                dp(context, TRACK_PADDING_DP),
                dp(context, TRACK_PADDING_DP),
                dp(context, TRACK_PADDING_DP),
            )
            // The active thumb carries a 1dp elevation; nothing may clip its shadow.
            clipChildren = false
            clipToPadding = false
        }
        labels.forEachIndexed { index, label ->
            val segment = TextView(context).apply {
                text = label
                textSize = SEGMENT_TEXT_SP
                setTypeface(null, Typeface.BOLD)
                gravity = Gravity.CENTER
                includeFontPadding = false
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                minimumHeight = dp(context, minSegmentHeightDp)
                setPadding(
                    dp(context, SEGMENT_PADDING_HORIZONTAL_DP),
                    0,
                    dp(context, SEGMENT_PADDING_HORIZONTAL_DP),
                    0,
                )
                isClickable = true
                isFocusable = true
                contentDescription = label
                layoutParams = when {
                    vertical -> LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
                    // fillWidth spreads a full-width tab switcher evenly across the track;
                    // the compact inline variant keeps natural label widths.
                    stretch -> LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
                    else -> LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT)
                }
                VitaBridgeUiMode.applyRippleForeground(this, THUMB_RADIUS_DP)
                setOnClickListener {
                    applySelection(index)
                    onSelected(index)
                }
            }
            segments += segment
            track.addView(segment)
        }
        applySelection(if (selectedIndex in labels.indices) selectedIndex else -1)

        return Handle(track, segments, ::applySelection)
    }

    @JvmStatic
    @JvmOverloads
    fun buildRadioGroup(
        context: Context,
        labels: List<CharSequence>,
        selectedIndex: Int,
        minSegmentHeightDp: Int = RADIO_SEGMENT_MIN_HEIGHT_DP,
        allowVerticalOnLargeFont: Boolean = true,
        onSelected: (Int) -> Unit,
    ): RadioHandle {
        val vertical = allowVerticalOnLargeFont && isLargeFont(context)
        val checkedStates = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        val checkedColors = intArrayOf(
            ContextCompat.getColor(context, R.color.vb_teal_ink),
            ContextCompat.getColor(context, R.color.vb_ink2),
        )
        val group = RadioGroup(context).apply {
            orientation = if (vertical) RadioGroup.VERTICAL else RadioGroup.HORIZONTAL
            background = roundedFill(context, R.color.vb_sunk, TRACK_RADIUS_DP)
            setPadding(
                dp(context, TRACK_PADDING_DP),
                dp(context, TRACK_PADDING_DP),
                dp(context, TRACK_PADDING_DP),
                dp(context, TRACK_PADDING_DP),
            )
            clipChildren = false
            clipToPadding = false
        }
        val ids = labels.map { label ->
            val id = View.generateViewId()
            val segment = AppCompatRadioButton(context).apply {
                this.id = id
                text = label
                // The shared track draws the thumb; a compound button drawable would double it.
                buttonDrawable = null
                isSaveEnabled = false
                gravity = Gravity.CENTER
                minWidth = 0
                minimumWidth = 0
                minimumHeight = dp(context, minSegmentHeightDp)
                setPadding(
                    dp(context, SEGMENT_PADDING_HORIZONTAL_DP),
                    dp(context, 6),
                    dp(context, SEGMENT_PADDING_HORIZONTAL_DP),
                    dp(context, 6),
                )
                textSize = SEGMENT_TEXT_SP
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(ColorStateList(checkedStates, checkedColors))
                background = StateListDrawable().apply {
                    addState(
                        checkedStates[0],
                        roundedFill(context, R.color.vb_sheet, THUMB_RADIUS_DP),
                    )
                    addState(checkedStates[1], roundedColor(Color.TRANSPARENT, context, THUMB_RADIUS_DP))
                }
                VitaBridgeUiMode.applyRippleForeground(this, THUMB_RADIUS_DP)
                isClickable = true
                isFocusable = true
            }
            group.addView(
                segment,
                if (vertical) {
                    RadioGroup.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
                } else {
                    RadioGroup.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, 1f)
                },
            )
            id
        }

        // `check()` echoes through onCheckedChanged; a silent sync must never be reported back as
        // a user selection (Welcome keeps its "displaying must not overwrite the stored theme" rule).
        var silentSyncs = 0
        fun selectSilently(index: Int) {
            if (index !in ids.indices) return
            silentSyncs++
            try {
                group.check(ids[index])
            } finally {
                silentSyncs--
            }
        }
        group.setOnCheckedChangeListener { _, checkedId ->
            if (silentSyncs > 0) return@setOnCheckedChangeListener
            val index = ids.indexOf(checkedId)
            if (index >= 0) onSelected(index)
        }
        selectSilently(selectedIndex)

        return RadioHandle(group, ids, ::selectSilently)
    }

    private fun isLargeFont(context: Context): Boolean =
        context.resources.configuration.fontScale >= LARGE_FONT_SCALE

    private fun roundedFill(context: Context, @ColorRes colorRes: Int, radiusDp: Int): GradientDrawable =
        roundedColor(ContextCompat.getColor(context, colorRes), context, radiusDp)

    private fun roundedColor(color: Int, context: Context, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = dp(context, radiusDp).toFloat()
            setColor(color)
        }

    private fun dp(context: Context, value: Int): Int = VitaBridgeUiMode.dp(context, value)
}
