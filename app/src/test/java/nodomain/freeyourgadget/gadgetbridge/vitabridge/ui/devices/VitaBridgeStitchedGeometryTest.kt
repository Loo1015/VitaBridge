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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VitaBridgeStitchedGeometryTest {

    @Test
    fun headerAndFullWidthBlockCornersFollowSeamRules() {
        assertEquals(VitaBridgeStitchedGeometry.SOLO_CORNERS, VitaBridgeStitchedGeometry.headerCorners(hasContentBelow = false))
        assertEquals(VitaBridgeStitchedGeometry.TOP_CORNERS, VitaBridgeStitchedGeometry.headerCorners(hasContentBelow = true))
        assertEquals(VitaBridgeStitchedGeometry.BOTTOM_CORNERS, VitaBridgeStitchedGeometry.fullWidthBlockCorners(isLastInGroup = true))
        assertEquals(VitaBridgeStitchedGeometry.MID_CORNERS, VitaBridgeStitchedGeometry.fullWidthBlockCorners(isLastInGroup = false))
    }

    @Test
    fun zeroTilesProducesEmptySlotList() {
        assertTrue(VitaBridgeStitchedGeometry.tileGridSlots(count = 0, editing = false).isEmpty())
    }

    @Test
    fun oneTileSpansFullWidthAndClosesBottomCorners() {
        val slots = VitaBridgeStitchedGeometry.tileGridSlots(count = 1, editing = false)
        assertEquals(1, slots.size)
        assertEquals(2, slots[0].span)
        assertEquals(VitaBridgeStitchedGeometry.BOTTOM_CORNERS, slots[0].corners)
    }

    @Test
    fun twoTilesAreSymmetricWithOuterBottomCorners() {
        val slots = VitaBridgeStitchedGeometry.tileGridSlots(count = 2, editing = false)
        assertEquals(listOf(1, 1), slots.map { it.span })
        assertEquals(VitaBridgeStitchedGeometry.BOTTOM_LEFT_CORNERS, slots[0].corners)
        assertEquals(VitaBridgeStitchedGeometry.BOTTOM_RIGHT_CORNERS, slots[1].corners)
    }

    @Test
    fun threeTilesUseTopTwoBottomOneRule() {
        val slots = VitaBridgeStitchedGeometry.tileGridSlots(count = 3, editing = false)
        assertEquals(listOf(1, 1, 2), slots.map { it.span })
        assertEquals(VitaBridgeStitchedGeometry.MID_CORNERS, slots[0].corners)
        assertEquals(VitaBridgeStitchedGeometry.MID_CORNERS, slots[1].corners)
        assertEquals(VitaBridgeStitchedGeometry.BOTTOM_CORNERS, slots[2].corners)
    }

    @Test
    fun fourTilesProduceStandardTwoByTwoStitchedGrid() {
        val slots = VitaBridgeStitchedGeometry.tileGridSlots(count = 4, editing = false)
        assertEquals(listOf(1, 1, 1, 1), slots.map { it.span })
        assertEquals(VitaBridgeStitchedGeometry.MID_CORNERS, slots[0].corners)
        assertEquals(VitaBridgeStitchedGeometry.MID_CORNERS, slots[1].corners)
        assertEquals(VitaBridgeStitchedGeometry.BOTTOM_LEFT_CORNERS, slots[2].corners)
        assertEquals(VitaBridgeStitchedGeometry.BOTTOM_RIGHT_CORNERS, slots[3].corners)
    }

    @Test
    fun editModeAlwaysClosesAllFourSlotsInTwoByTwo() {
        val slots = VitaBridgeStitchedGeometry.tileGridSlots(count = 3, editing = true, maxSlots = 4)
        assertEquals(4, slots.size)
        assertEquals(listOf(1, 1, 1, 1), slots.map { it.span })
        assertEquals(VitaBridgeStitchedGeometry.BOTTOM_LEFT_CORNERS, slots[2].corners)
        assertEquals(VitaBridgeStitchedGeometry.BOTTOM_RIGHT_CORNERS, slots[3].corners)
    }

    @Test
    fun fiveAndSixTilesFollowTwoColumnStitchedRules() {
        assertEquals(6, VitaBridgeStitchedGeometry.MAX_TILE_SLOTS)

        val five = VitaBridgeStitchedGeometry.tileGridSlots(count = 5, editing = false)
        assertEquals(listOf(1, 1, 1, 1, 2), five.map { it.span })
        assertEquals(VitaBridgeStitchedGeometry.BOTTOM_CORNERS, five[4].corners)

        val six = VitaBridgeStitchedGeometry.tileGridSlots(count = 6, editing = false)
        assertEquals(listOf(1, 1, 1, 1, 1, 1), six.map { it.span })
        assertEquals(VitaBridgeStitchedGeometry.BOTTOM_LEFT_CORNERS, six[4].corners)
        assertEquals(VitaBridgeStitchedGeometry.BOTTOM_RIGHT_CORNERS, six[5].corners)

        val editSix = VitaBridgeStitchedGeometry.tileGridSlots(count = 4, editing = true)
        assertEquals(6, editSix.size)
        assertEquals(listOf(1, 1, 1, 1, 1, 1), editSix.map { it.span })
        assertEquals(VitaBridgeStitchedGeometry.BOTTOM_LEFT_CORNERS, editSix[4].corners)
        assertEquals(VitaBridgeStitchedGeometry.BOTTOM_RIGHT_CORNERS, editSix[5].corners)
    }

    @Test
    fun nonLastSectionKeepsAllTileCornersInner() {
        val slots = VitaBridgeStitchedGeometry.tileGridSlots(count = 2, editing = false, isLastSection = false)
        assertEquals(VitaBridgeStitchedGeometry.MID_CORNERS, slots[0].corners)
        assertEquals(VitaBridgeStitchedGeometry.MID_CORNERS, slots[1].corners)
    }

    @Test
    fun toRadiiPxScalesAllEightValuesInAndroidOrder() {
        val radii = VitaBridgeStitchedGeometry.BOTTOM_RIGHT_CORNERS.toRadiiPx(2f)
        assertEquals(
            listOf(12f, 12f, 12f, 12f, 44f, 44f, 12f, 12f),
            radii.toList(),
        )
    }
}
