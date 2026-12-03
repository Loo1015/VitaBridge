package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.content.Context
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import nodomain.freeyourgadget.gadgetbridge.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = android.app.Application::class, qualifiers = "mdpi")
class VitaBridgeHrCurveScrubTest {
    private fun context(): Context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.GadgetbridgeTheme)

    private fun curveView(values: List<Float>, durationMinutes: Int = 0): VitaBridgeHrCurveView {
        val view = VitaBridgeHrCurveView(context())
        view.layoutParams = FrameLayout.LayoutParams(240, 140)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(140, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, 240, 140)
        view.setSamples(values, durationMinutes)
        shadowOf(view).clearWasInvalidated()
        return view
    }

    private fun dispatch(view: VitaBridgeHrCurveView, action: Int, x: Float): Boolean {
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(now, now, action, x, 40f, 0)
        return try {
            view.onTouchEvent(event)
        } finally {
            event.recycle()
        }
    }

    @Test
    fun downAndMoveActivateScrubHitAndInvalidate() {
        val view = curveView(listOf(70f, 90f, 110f, 130f))
        assertTrue(dispatch(view, MotionEvent.ACTION_DOWN, 0f))
        val down = view.activeHit
        assertNotNull(down)
        assertEquals(0, down!!.index)
        assertEquals(70f, down.value ?: Float.NaN, 0.0001f)
        assertTrue(shadowOf(view).wasInvalidated())

        shadowOf(view).clearWasInvalidated()
        assertTrue(dispatch(view, MotionEvent.ACTION_MOVE, 160f))
        val moved = view.activeHit
        assertNotNull(moved)
        assertEquals(2, moved!!.index)
        assertTrue(shadowOf(view).wasInvalidated())
    }

    @Test
    fun upAndCancelClearScrubHitAndInvalidate() {
        val view = curveView(listOf(70f, 90f, 110f))
        assertTrue(dispatch(view, MotionEvent.ACTION_DOWN, 120f))
        assertNotNull(view.activeHit)
        shadowOf(view).clearWasInvalidated()

        assertTrue(dispatch(view, MotionEvent.ACTION_UP, 120f))
        assertNull(view.activeHit)
        assertTrue(shadowOf(view).wasInvalidated())

        assertTrue(dispatch(view, MotionEvent.ACTION_DOWN, 120f))
        assertNotNull(view.activeHit)
        shadowOf(view).clearWasInvalidated()
        assertTrue(dispatch(view, MotionEvent.ACTION_CANCEL, 120f))
        assertNull(view.activeHit)
        assertTrue(shadowOf(view).wasInvalidated())
    }

    @Test
    fun emptyAndSingleSampleIgnoreTouch() {
        val empty = curveView(emptyList())
        assertFalse(dispatch(empty, MotionEvent.ACTION_DOWN, 120f))
        assertNull(empty.activeHit)
        val single = curveView(listOf(80f))
        assertFalse(dispatch(single, MotionEvent.ACTION_DOWN, 120f))
        assertNull(single.activeHit)
    }

    @Test
    fun setSamplesClearsActiveScrubHit() {
        val view = curveView(listOf(70f, 90f, 110f))
        assertTrue(dispatch(view, MotionEvent.ACTION_DOWN, 120f))
        assertNotNull(view.activeHit)
        view.setSamples(listOf(75f, 95f, 115f))
        assertNull(view.activeHit)
    }

    @Test
    fun relativeTimeRequiresPositiveDuration() {
        val withoutDuration = curveView(listOf(70f, 100f, 130f))
        assertEquals("", withoutDuration.relativeTime(0.5f))
        assertEquals("130 bpm", withoutDuration.readout(2))

        val withDuration = curveView(listOf(70f, 100f, 130f, 150f), durationMinutes = 37)
        // 37 minutes = 2220 s; index 1 of 3 is one third through = 740 s = 12:20.
        assertEquals("12:20", withDuration.relativeTime(1f / 3f))
        assertEquals("100 bpm · 12:20", withDuration.readout(1))
        // Last sample maps to the full workout duration.
        assertEquals("37:00", withDuration.relativeTime(1f))
    }
}
