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

import android.app.Application
import android.content.Context
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.GridLayoutManager
import nodomain.freeyourgadget.gadgetbridge.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class, qualifiers = "mdpi")
class VitaBridgeStitchedModuleViewsTest {

    private fun ctx(): Context =
        ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.GadgetbridgeTheme)

    private fun sampleTiles(count: Int): List<StitchedTileUiModel> = (0 until count).map { idx ->
        StitchedTileUiModel(
            key = "tile_$idx",
            title = "Tile $idx",
            subtitle = "Sub $idx",
            iconRes = R.drawable.ic_vb_bell,
            progressFraction = if (idx == 2) 0.82f else null,
            trailingValue = if (idx == 2) "82%" else null,
        )
    }

    private fun noopCallbacks() = StitchedTileGridCallbacks(
        onClick = {},
        onRemove = {},
        onAdd = {},
        onMove = { _, _ -> true },
    )

    @Test
    fun threeTileGridUsesTopTwoBottomOneSpanLookupAndKeepsClippingEnabled() {
        val context = ctx()
        val colors = VitaBridgeDeviceSurfaceTheme.resolve(context, DeviceSurfaceCategory.WEARABLE)
        val grid = VitaBridgeStitchedModuleViews.buildStitchedTileGrid(
            context = context,
            tiles = sampleTiles(3),
            editing = false,
            maxSlots = 4,
            isLastSection = true,
            colors = colors,
            callbacks = noopCallbacks(),
        )
        assertNotNull(grid)
        grid!!
        assertTrue("RecyclerView must keep clipChildren enabled", grid.clipChildren)
        val lm = grid.layoutManager as GridLayoutManager
        assertEquals(2, lm.spanCount)
        assertEquals(1, lm.spanSizeLookup.getSpanSize(0))
        assertEquals(1, lm.spanSizeLookup.getSpanSize(1))
        assertEquals(2, lm.spanSizeLookup.getSpanSize(2))
        assertEquals(3, grid.adapter!!.itemCount)
    }

    @Test
    fun editModeRendersFourSlotsIncludingDashedAddSlot() {
        val context = ctx()
        val colors = VitaBridgeDeviceSurfaceTheme.resolve(context, DeviceSurfaceCategory.WEARABLE)
        val grid = VitaBridgeStitchedModuleViews.buildStitchedTileGrid(
            context = context,
            tiles = sampleTiles(3),
            editing = true,
            maxSlots = 4,
            isLastSection = true,
            colors = colors,
            callbacks = noopCallbacks(),
        )!!
        assertEquals(4, grid.adapter!!.itemCount)
        val lm = grid.layoutManager as GridLayoutManager
        assertEquals(1, lm.spanSizeLookup.getSpanSize(3))
    }

    @Test
    fun fiveTileGridAndSixSlotEditModeRenderCleanly() {
        val context = ctx()
        val colors = VitaBridgeDeviceSurfaceTheme.resolve(context, DeviceSurfaceCategory.WEARABLE)
        val fiveGrid = VitaBridgeStitchedModuleViews.buildStitchedTileGrid(
            context = context,
            tiles = sampleTiles(5),
            editing = false,
            maxSlots = 6,
            isLastSection = true,
            colors = colors,
            callbacks = noopCallbacks(),
        )!!
        val fiveLm = fiveGrid.layoutManager as GridLayoutManager
        assertEquals(5, fiveGrid.adapter!!.itemCount)
        assertEquals(2, fiveLm.spanSizeLookup.getSpanSize(4))

        val editSixGrid = VitaBridgeStitchedModuleViews.buildStitchedTileGrid(
            context = context,
            tiles = sampleTiles(4),
            editing = true,
            maxSlots = 6,
            isLastSection = true,
            colors = colors,
            callbacks = noopCallbacks(),
        )!!
        assertEquals(6, editSixGrid.adapter!!.itemCount)
    }

    @Test
    fun toggleGroupSegmentsCenterIconAndLabelHorizontally() {
        val context = ctx()
        val colors = VitaBridgeDeviceSurfaceTheme.resolve(context, DeviceSurfaceCategory.AUDIO)
        val card = VitaBridgeStitchedModuleViews.buildStitchedQuickControl(
            context = context,
            model = StitchedQuickControlUiModel.ToggleGroup(
                id = "mode",
                title = "Listening mode",
                iconRes = R.drawable.ic_vb_headphones,
                options = listOf(
                    StitchedQuickOptionUiModel("anc", "ANC", R.drawable.ic_vb_headphones),
                    StitchedQuickOptionUiModel("normal", "Normal", R.drawable.ic_vb_person),
                    StitchedQuickOptionUiModel("aware", "Aware", R.drawable.ic_vb_bell),
                ),
                selectedValue = "anc",
                currentLabel = "ANC",
                onSelect = {},
            ),
            colors = colors,
            corners = VitaBridgeStitchedGeometry.fullWidthBlockCorners(isLastInGroup = true),
        ) as LinearLayout
        val track = card.getChildAt(1) as LinearLayout
        assertEquals(3, track.childCount)
        for (i in 0 until track.childCount) {
            val seg = track.getChildAt(i) as LinearLayout
            val label = seg.getChildAt(1) as TextView
            assertEquals(ViewGroup.LayoutParams.WRAP_CONTENT, label.layoutParams.width)
            assertEquals(
                Gravity.CENTER_HORIZONTAL,
                label.gravity and Gravity.HORIZONTAL_GRAVITY_MASK,
            )
        }
    }

    @Test
    fun scaleSurfaceThemeUsesMineralSlateForHeaderAndTiles() {
        val context = ctx()
        val colors = VitaBridgeDeviceSurfaceTheme.resolve(context, DeviceSurfaceCategory.SCALE)
        assertEquals(ContextCompat.getColor(context, R.color.vb_dev_slate_header), colors.headerBg)
        assertEquals(ContextCompat.getColor(context, R.color.vb_dev_slate_piece), colors.pieceBg)
        assertEquals(ContextCompat.getColor(context, R.color.vb_dev_slate_orb), colors.orbBg)
    }

    @Test
    fun allDeviceCategoriesUnifyHeaderAndPieceSurfaceColor() {
        val context = ctx()
        for (category in DeviceSurfaceCategory.values()) {
            val colors = VitaBridgeDeviceSurfaceTheme.resolve(context, category)
            assertEquals("headerBg and pieceBg should match for $category", colors.headerBg, colors.pieceBg)
        }
    }

    @Test
    fun batteryIndicatorBlendsWithHeaderBackgroundAndStillOpensBatteryDetail() {
        val context = ctx()
        val colors = VitaBridgeDeviceSurfaceTheme.resolve(context, DeviceSurfaceCategory.WEARABLE)
        var batteryClicks = 0
        val header = VitaBridgeStitchedModuleViews.buildStitchedHeader(
            context = context,
            model = StitchedHeaderUiModel(
                title = "Honor Band 10",
                iconRes = VitaBridgeDeviceSurfaceTheme.iconResFor(null, isScale = false),
                showSpinner = false,
                lampKind = nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeStatusLampView.Kind.OK,
                lampText = "Connected",
                caption = "Synced now",
                rightAccessory = HeaderRightAccessory.BatteryIndicator(84) { batteryClicks++ },
                onClick = {},
            ),
            colors = colors,
            corners = VitaBridgeStitchedGeometry.fullWidthBlockCorners(isLastInGroup = false),
        )
        val right = header.getChildAt(header.childCount - 1) as LinearLayout
        val batteryHitArea = right.getChildAt(0)
        assertTrue("Battery indicator must blend with header background (no pill background)", batteryHitArea.background == null)
        assertTrue(batteryHitArea.isClickable)
        batteryHitArea.performClick()
        assertEquals(1, batteryClicks)
    }
}
