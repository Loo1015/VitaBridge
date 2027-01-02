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
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.StateListDrawable
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import nodomain.freeyourgadget.gadgetbridge.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class, qualifiers = "mdpi")
class VitaBridgeMotionAndPressFeedbackTest {

    private fun ctx(): Context =
        ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.GadgetbridgeTheme)

    @Test
    fun applyRippleForegroundInstallsRestrainedStateListInsteadOfRipple() {
        val view = View(ctx())
        VitaBridgeUiMode.applyRippleForeground(view, 12)
        assertTrue(view.foreground is StateListDrawable)
        assertFalse(view.foreground is RippleDrawable)
    }

    @Test
    fun quietPressDrawableSupportsAsymmetricCorners() {
        val view = View(ctx())
        VitaBridgeUiMode.applyQuietPressForeground(view, 20f, 20f, 0f, 0f)
        assertTrue(view.foreground is StateListDrawable)
        assertFalse(view.foreground is RippleDrawable)
    }

    @Test
    fun rowsRippleHelperReturnsQuietStateListDrawable() {
        val drawable = VitaBridgeRows.ripple(ctx(), 8)
        assertTrue(drawable is StateListDrawable)
        assertFalse(drawable is RippleDrawable)
    }

    @Test
    fun toggleExpandUpdatesVisibilityAndArrowRotationCleanly() {
        val context = ctx()
        val parent = LinearLayout(context)
        val body = View(context).apply { visibility = View.GONE }
        val arrow = ImageView(context).apply { rotation = 90f }
        parent.addView(body)

        VitaBridgeMotion.toggleExpand(body, expanded = true, arrow = arrow)
        assertEquals(View.VISIBLE, body.visibility)
        assertEquals(270f, arrow.rotation, 0.01f)
        assertEquals(1f, body.alpha, 0.01f)

        // Rapid double toggle back to collapsed recovers cleanly
        VitaBridgeMotion.toggleExpand(body, expanded = false, arrow = arrow)
        assertEquals(View.GONE, body.visibility)
        assertEquals(90f, arrow.rotation, 0.01f)
        assertEquals(1f, body.alpha, 0.01f)
    }
}
