package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.content.Context
import android.graphics.Paint
import android.os.SystemClock
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricMiniChart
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
class VitaBridgeMetricMiniChartTouchTest {
    private fun context(): Context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.GadgetbridgeTheme)

    private fun chartView(chart: MetricMiniChart): VitaBridgeMetricMiniChartView {
        val view = VitaBridgeMetricMiniChartView(context())
        view.layoutParams = FrameLayout.LayoutParams(240, 140)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(140, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, 240, 140)
        view.setChart(chart)
        shadowOf(view).clearWasInvalidated()
        return view
    }

    private fun dispatchResult(view: VitaBridgeMetricMiniChartView, action: Int, x: Float): Boolean {
        val now = SystemClock.uptimeMillis()
        val event = MotionEvent.obtain(now, now, action, x, 40f, 0)
        return try {
            view.onTouchEvent(event)
        } finally {
            event.recycle()
        }
    }

    @Test
    fun smoothLineDownAndMoveResolveScrubHitAndInvalidate() {
        val view = chartView(MetricMiniChart.SmoothLine(
            listOf(0f to 60f, 0.5f to 80f, 1f to 70f), listOf("00", "12", "24"), 0, 50f, 90f,
            unit = "bpm", startEpochSec = 1_000L, endEpochSec = 2_000L,
        ))
        assertTrue(dispatchResult(view, MotionEvent.ACTION_DOWN, 120f))
        val down = view.activeHit
        assertNotNull(down)
        assertEquals(1, down!!.index)
        assertEquals(0.5f, down.fractionX, 0.0001f)
        assertEquals(80f, down.value ?: Float.NaN, 0.0001f)
        assertTrue(shadowOf(view).wasInvalidated())

        shadowOf(view).clearWasInvalidated()
        assertTrue(dispatchResult(view, MotionEvent.ACTION_MOVE, 220f))
        val moved = view.activeHit
        assertNotNull(moved)
        assertEquals(2, moved!!.index)
        assertTrue(shadowOf(view).wasInvalidated())
    }

    @Test
    fun roundedBarsDownResolvesSlotHitAndUpClearsIt() {
        val view = chartView(MetricMiniChart.RoundedBars(
            listOf(100f, 200f, 300f, 400f), listOf("00", "06", "12", "18"), 0, 400f,
            unit = "步", slotLabels = listOf("00:00", "06:00", "12:00", "18:00"),
        ))
        assertTrue(dispatchResult(view, MotionEvent.ACTION_DOWN, 30f))
        val hit = view.activeHit
        assertNotNull(hit)
        assertEquals(0, hit!!.index)
        assertEquals(0.125f, hit.fractionX, 0.0001f)
        assertEquals(100f, hit.value ?: Float.NaN, 0.0001f)
        assertTrue(shadowOf(view).wasInvalidated())

        shadowOf(view).clearWasInvalidated()
        assertTrue(dispatchResult(view, MotionEvent.ACTION_UP, 30f))
        assertNull(view.activeHit)
        assertTrue(shadowOf(view).wasInvalidated())
    }

    @Test
    fun sleepHypnogramDownResolvesStageHitAndCancelClearsIt() {
        val view = chartView(MetricMiniChart.SleepHypnogram(
            listOf(
                MetricMiniChart.SleepBlock(0f, 0.5f, 0, 1_000L, 2_000L),
                MetricMiniChart.SleepBlock(0.5f, 1f, 2, 2_000L, 3_000L),
            ),
            listOf("22:00", "23:00", "00:00"),
            startEpochSec = 1_000L, endEpochSec = 3_000L,
        ))
        assertTrue(dispatchResult(view, MotionEvent.ACTION_DOWN, 200f))
        val hit = view.activeHit
        assertNotNull(hit)
        assertEquals(1, hit!!.index)
        assertEquals(2, hit.lane)
        assertEquals(0.5f, hit.startFraction ?: Float.NaN, 0.0001f)
        assertEquals(1f, hit.endFraction ?: Float.NaN, 0.0001f)
        assertTrue(shadowOf(view).wasInvalidated())

        shadowOf(view).clearWasInvalidated()
        assertTrue(dispatchResult(view, MotionEvent.ACTION_CANCEL, 200f))
        assertNull(view.activeHit)
        assertTrue(shadowOf(view).wasInvalidated())
    }

    @Test
    fun emptyChartIgnoresTouchAndReturnsFalse() {
        val view = chartView(MetricMiniChart.Empty("暂无记录"))
        assertFalse(dispatchResult(view, MotionEvent.ACTION_DOWN, 120f))
        assertFalse(dispatchResult(view, MotionEvent.ACTION_MOVE, 120f))
        assertNull(view.activeHit)
    }

    @Test
    fun setChartClearsAnyActiveScrubHit() {
        val view = chartView(MetricMiniChart.SmoothLine(
            listOf(0f to 60f, 1f to 80f), listOf("00", "24"), 0, 50f, 90f,
        ))
        assertTrue(dispatchResult(view, MotionEvent.ACTION_DOWN, 120f))
        assertNotNull(view.activeHit)
        view.setChart(MetricMiniChart.SmoothLine(
            listOf(0f to 65f, 1f to 85f), listOf("00", "24"), 0, 50f, 90f,
        ))
        assertNull(view.activeHit)
    }

    @Test
    fun allTextPaintsMeetTwelveSpMinimumAndAllSubtypesExposeContentDescription() {
        val min12SpPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP, 12f, context().resources.displayMetrics,
        )
        val view = chartView(MetricMiniChart.SmoothLine(
            listOf(0f to 60f, 0.5f to 80f, 1f to 70f), listOf("00", "12", "24"), 0, 50f, 90f,
            unit = "bpm",
        ))
        for (fieldName in listOf("labels", "emptyLabel", "readout", "peakLabel")) {
            val field = VitaBridgeMetricMiniChartView::class.java.getDeclaredField(fieldName)
            field.isAccessible = true
            val paint = field.get(view) as Paint
            assertTrue("$fieldName textSize ${paint.textSize} < $min12SpPx", paint.textSize >= min12SpPx)
        }

        val lineDesc = view.contentDescription?.toString()
        assertNotNull(lineDesc)
        assertTrue(lineDesc!!.isNotBlank())

        view.setChart(MetricMiniChart.RoundedBars(
            listOf(100f, 200f, 300f), listOf("00", "12", "24"), 0, 400f, unit = "steps",
        ))
        val barsDesc = view.contentDescription?.toString()
        assertNotNull(barsDesc)
        assertTrue(barsDesc!!.isNotBlank())

        view.setChart(MetricMiniChart.SleepHypnogram(
            listOf(
                MetricMiniChart.SleepBlock(0f, 0.5f, 2),
                MetricMiniChart.SleepBlock(0.5f, 1f, 3),
            ),
            listOf("22:30", "02:30", "06:30"),
        ))
        val sleepDesc = view.contentDescription?.toString()
        assertNotNull(sleepDesc)
        assertTrue(sleepDesc!!.contains("22:30") && sleepDesc.contains("06:30"))
    }
}
