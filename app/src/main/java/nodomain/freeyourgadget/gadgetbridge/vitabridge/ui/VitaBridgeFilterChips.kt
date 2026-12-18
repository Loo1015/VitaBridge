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
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** A single-select strip using the same row capsules as standalone actions. */
object VitaBridgeFilterChips {
    const val SPACING_DP = 8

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
                VitaBridgeButtons.applyTone(
                    labelViews[i],
                    if (selected) VitaBridgeButtons.Tone.PRIMARY else VitaBridgeButtons.Tone.SECONDARY,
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
            val chip = VitaBridgeButtons.rowCapsule(
                context, label, VitaBridgeButtons.Tone.SECONDARY,
                onClick = {
                    applySelection(index)
                    onSelected(index)
                },
            )
            chip.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                if (index > 0) marginStart = VitaBridgeUiMode.dp(context, spacingDp)
            }
            chipRows += chip
            labelViews += pillOf(chip)
            root.addView(chip)
        }
        applySelection(if (selectedIndex in labels.indices) selectedIndex else -1)

        return Handle(root, chipRows, labelViews, ::applySelection)
    }

    /** Resolves the visual pill of a chip produced by [build]. */
    @JvmStatic
    fun pillOf(chip: View): TextView = VitaBridgeButtons.pillOf(chip)
}
