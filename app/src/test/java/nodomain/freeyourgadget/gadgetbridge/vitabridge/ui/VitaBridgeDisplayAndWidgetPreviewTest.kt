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

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.ContextThemeWrapper
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.capabilities.widgets.WidgetLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class, qualifiers = "mdpi")
class VitaBridgeDisplayAndWidgetPreviewTest {

    private fun ctx(): Context =
        ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.GadgetbridgeTheme)

    @Test
    fun resolveIconMapsCommonKeysAndLabelsBrandNeutrally() {
        assertEquals(R.drawable.ic_vb_heart, VitaBridgeDisplayItemIcons.resolveIcon("heart_rate", "Heart rate"))
        assertEquals(R.drawable.ic_vb_heart, VitaBridgeDisplayItemIcons.resolveIcon(null, "心率"))
        assertEquals(R.drawable.ic_vb_moon, VitaBridgeDisplayItemIcons.resolveIcon("sleep", "Sleep"))
        assertEquals(R.drawable.ic_vb_run, VitaBridgeDisplayItemIcons.resolveIcon("workout", "运动"))
        assertEquals(R.drawable.ic_vb_bell, VitaBridgeDisplayItemIcons.resolveIcon("alarm", "闹钟"))
        assertEquals(R.drawable.ic_vb_cal, VitaBridgeDisplayItemIcons.resolveIcon("calendar", "日历"))
        assertEquals(R.drawable.ic_vb_battery, VitaBridgeDisplayItemIcons.resolveIcon("battery", "电量"))
        assertEquals(R.drawable.ic_vb_cloud, VitaBridgeDisplayItemIcons.resolveIcon("weather", "天气"))
        assertEquals(R.drawable.ic_dashboard, VitaBridgeDisplayItemIcons.resolveIcon("unknown_xyz", "Custom Item"))
    }

    @Test
    fun layoutCellRectsCoverEveryWidgetLayoutWithinNormalizedBounds() {
        for (layout in WidgetLayout.entries) {
            val cells = VitaBridgeWidgetPreviewView.layoutCellRects(layout)
            assertEquals("Cell count mismatch for $layout", layout.widgetTypes.size, cells.size)
            for (cell in cells) {
                assertTrue("left out of bounds for $layout: $cell", cell.left >= 0f && cell.left < cell.right)
                assertTrue("right out of bounds for $layout: $cell", cell.right <= 1.0001f)
                assertTrue("top out of bounds for $layout: $cell", cell.top >= 0f && cell.top < cell.bottom)
                assertTrue("bottom out of bounds for $layout: $cell", cell.bottom <= 1.0001f)
            }
        }
    }

    @Test
    fun previewViewDrawsEveryLayoutWithFilledAndEmptyFlags() {
        val view = VitaBridgeWidgetPreviewView(ctx())
        val bitmap = Bitmap.createBitmap(44, 58, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        for (layout in WidgetLayout.entries) {
            view.measure(
                android.view.View.MeasureSpec.makeMeasureSpec(44, android.view.View.MeasureSpec.EXACTLY),
                android.view.View.MeasureSpec.makeMeasureSpec(58, android.view.View.MeasureSpec.EXACTLY),
            )
            view.layout(0, 0, 44, 58)
            view.bind(layout, null)
            view.draw(canvas)

            val partial = List(layout.widgetTypes.size) { it == 0 }
            view.bind(layout, partial)
            view.draw(canvas)
        }
    }
}
