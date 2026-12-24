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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices

/**
 * Pure geometry rules for the Devices page stitched micro-seam modules (`3dp` seam,
 * `22dp` outer corners, `6dp` inner touching corners).
 *
 * Tile rule (`上 2 下 1`): for any odd tile count in normal mode, the final tile spans
 * both columns and closes the bottom corners cleanly. In edit mode all [maxSlots] slots
 * render in a 2-column grid so dashed add slots always complete the bottom-right silhouette.
 */
object VitaBridgeStitchedGeometry {
    const val OUTER_RADIUS_DP = 22f
    const val INNER_RADIUS_DP = 6f
    const val SEAM_DP = 3
    const val MAX_TILE_SLOTS = 4

    data class StitchedCorners(
        val topLeftDp: Float,
        val topRightDp: Float,
        val bottomRightDp: Float,
        val bottomLeftDp: Float,
    ) {
        /** Returns Android `GradientDrawable.cornerRadii` order (TL, TR, BR, BL pairs). */
        fun toRadiiPx(density: Float): FloatArray = floatArrayOf(
            topLeftDp * density, topLeftDp * density,
            topRightDp * density, topRightDp * density,
            bottomRightDp * density, bottomRightDp * density,
            bottomLeftDp * density, bottomLeftDp * density,
        )
    }

    data class StitchedGridSlot(
        val span: Int,
        val corners: StitchedCorners,
    )

    val SOLO_CORNERS = StitchedCorners(OUTER_RADIUS_DP, OUTER_RADIUS_DP, OUTER_RADIUS_DP, OUTER_RADIUS_DP)
    val TOP_CORNERS = StitchedCorners(OUTER_RADIUS_DP, OUTER_RADIUS_DP, INNER_RADIUS_DP, INNER_RADIUS_DP)
    val MID_CORNERS = StitchedCorners(INNER_RADIUS_DP, INNER_RADIUS_DP, INNER_RADIUS_DP, INNER_RADIUS_DP)
    val BOTTOM_CORNERS = StitchedCorners(INNER_RADIUS_DP, INNER_RADIUS_DP, OUTER_RADIUS_DP, OUTER_RADIUS_DP)
    val BOTTOM_LEFT_CORNERS = StitchedCorners(INNER_RADIUS_DP, INNER_RADIUS_DP, INNER_RADIUS_DP, OUTER_RADIUS_DP)
    val BOTTOM_RIGHT_CORNERS = StitchedCorners(INNER_RADIUS_DP, INNER_RADIUS_DP, OUTER_RADIUS_DP, INNER_RADIUS_DP)

    fun headerCorners(hasContentBelow: Boolean): StitchedCorners =
        if (hasContentBelow) TOP_CORNERS else SOLO_CORNERS

    fun fullWidthBlockCorners(isLastInGroup: Boolean): StitchedCorners =
        if (isLastInGroup) BOTTOM_CORNERS else MID_CORNERS

    fun tileGridSlots(
        count: Int,
        editing: Boolean,
        maxSlots: Int = MAX_TILE_SLOTS,
        isLastSection: Boolean = true,
    ): List<StitchedGridSlot> {
        if (editing) {
            val total = maxSlots.coerceAtLeast(1)
            val rows = (total + 1) / 2
            return List(total) { index ->
                val row = index / 2
                val col = index % 2
                val isLastRow = row == rows - 1
                val isSingleInLastRow = isLastRow && (total % 2 == 1) && index == total - 1
                val span = if (isSingleInLastRow) 2 else 1
                val corners = when {
                    !isLastSection || !isLastRow -> MID_CORNERS
                    isSingleInLastRow -> BOTTOM_CORNERS
                    col == 0 -> BOTTOM_LEFT_CORNERS
                    else -> BOTTOM_RIGHT_CORNERS
                }
                StitchedGridSlot(span = span, corners = corners)
            }
        }

        if (count <= 0) return emptyList()
        val oddLast = count % 2 == 1
        val lastRowStart = if (oddLast) count - 1 else count - 2
        return List(count) { index ->
            val isSpanTwo = oddLast && index == count - 1
            val isLastRow = index >= lastRowStart
            val corners = when {
                !isLastSection || !isLastRow -> MID_CORNERS
                isSpanTwo -> BOTTOM_CORNERS
                (index - lastRowStart) == 0 -> BOTTOM_LEFT_CORNERS
                else -> BOTTOM_RIGHT_CORNERS
            }
            StitchedGridSlot(span = if (isSpanTwo) 2 else 1, corners = corners)
        }
    }
}
