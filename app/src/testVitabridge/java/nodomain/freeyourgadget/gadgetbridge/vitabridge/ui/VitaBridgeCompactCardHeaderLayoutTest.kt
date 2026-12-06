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
import android.view.View
import android.view.View.MeasureSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = VitaBridgeCanvasColorTest.ThemeTestApplication::class, qualifiers = "mdpi")
class VitaBridgeCompactCardHeaderLayoutTest {

    private val ctx: Context
        get() = RuntimeEnvironment.getApplication()

    private class FixedView(context: Context, private val naturalW: Int, private val naturalH: Int) : View(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = when (MeasureSpec.getMode(widthMeasureSpec)) {
                MeasureSpec.EXACTLY -> MeasureSpec.getSize(widthMeasureSpec)
                MeasureSpec.AT_MOST -> minOf(naturalW, MeasureSpec.getSize(widthMeasureSpec))
                else -> naturalW
            }
            val h = when (MeasureSpec.getMode(heightMeasureSpec)) {
                MeasureSpec.EXACTLY -> MeasureSpec.getSize(heightMeasureSpec)
                MeasureSpec.AT_MOST -> minOf(naturalH, MeasureSpec.getSize(heightMeasureSpec))
                else -> naturalH
            }
            setMeasuredDimension(w, h)
        }
    }

    @Test
    fun staysSingleLineWhenTitleAndLampFit() {
        val header = CompactCardHeaderLayout(ctx, horizontalGapPx = 6, verticalGapPx = 4)
        val title = FixedView(ctx, naturalW = 50, naturalH = 18)
        val lamp = FixedView(ctx, naturalW = 52, naturalH = 16)
        header.addView(title)
        header.addView(lamp)

        header.measure(
            MeasureSpec.makeMeasureSpec(130, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
        )
        header.layout(0, 0, header.measuredWidth, header.measuredHeight)

        assertFalse("Expected single-line layout when 50 + 6 + 52 <= 130", header.isWrapped)
        assertEquals(18, header.measuredHeight)
        assertEquals(0, title.left)
        assertEquals(50, title.right)
        assertEquals(130 - 52, lamp.left)
        assertEquals(130, lamp.right)
    }

    @Test
    fun wrapsLampBelowTitleWhenThreeDigitActiveKcalWouldSqueezeTitle() {
        val header = CompactCardHeaderLayout(ctx, horizontalGapPx = 6, verticalGapPx = 4)
        // Simulates half-width "综合热量" (~70dp with icon) + "活动 350" (~69dp) inside 129dp card width.
        val title = FixedView(ctx, naturalW = 70, naturalH = 18)
        val lamp = FixedView(ctx, naturalW = 69, naturalH = 16)
        header.addView(title)
        header.addView(lamp)

        header.measure(
            MeasureSpec.makeMeasureSpec(129, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
        )
        header.layout(0, 0, header.measuredWidth, header.measuredHeight)

        assertTrue("Expected lamp to wrap below title when 70 + 6 + 69 > 129", header.isWrapped)
        assertEquals(18 + 4 + 16, header.measuredHeight)
        assertEquals("Title must retain full natural width without truncation", 70, title.measuredWidth)
        assertEquals("Lamp must retain full natural width without truncation", 69, lamp.measuredWidth)
        assertEquals(0, title.left)
        assertEquals(0, title.top)
        assertEquals(0, lamp.left)
        assertEquals(18 + 4, lamp.top)
    }

    @Test
    fun ignoresGoneLampAndStaysSingleLine() {
        val header = CompactCardHeaderLayout(ctx, horizontalGapPx = 6, verticalGapPx = 4)
        val title = FixedView(ctx, naturalW = 90, naturalH = 18)
        val lamp = FixedView(ctx, naturalW = 80, naturalH = 16).apply { visibility = View.GONE }
        header.addView(title)
        header.addView(lamp)

        header.measure(
            MeasureSpec.makeMeasureSpec(120, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED),
        )
        header.layout(0, 0, header.measuredWidth, header.measuredHeight)

        assertFalse(header.isWrapped)
        assertEquals(18, header.measuredHeight)
        assertEquals(90, title.measuredWidth)
    }
}
