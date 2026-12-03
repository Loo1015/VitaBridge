package nodomain.freeyourgadget.gadgetbridge.vitabridge

import android.app.Activity
import android.app.Application
import android.content.Context
import android.graphics.Rect
import android.os.Looper
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.LinearLayout
import androidx.core.widget.NestedScrollView
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeWorkoutWeekCard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class)
class VitaBridgeWorkoutWeekCardTest {
    private lateinit var pager: HorizontalPagerParent
    private lateinit var scroll: NestedScrollView
    private lateinit var day: View
    private val shifts = mutableListOf<Long>()
    private var dayClicks = 0

    @Before
    fun setUp() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val ctx = ContextThemeWrapper(activity, R.style.GadgetbridgeTheme)
        pager = HorizontalPagerParent(ctx)
        scroll = LayoutInflater.from(ctx).inflate(R.layout.fragment_vb_workouts, pager, false) as NestedScrollView
        pager.addView(scroll)
        activity.setContentView(pager)
        scroll.findViewById<VitaBridgeWorkoutWeekCard>(R.id.vb_wk_summary_card).onWeekSwipe = { shifts.add(it) }
        day = View(ctx).apply { setOnClickListener { dayClicks++ } }
        scroll.findViewById<LinearLayout>(R.id.vb_wk_bars_row)
            .addView(day, LinearLayout.LayoutParams(48, 48))
        scroll.findViewById<LinearLayout>(R.id.vb_workouts_content)
            .addView(View(ctx), LinearLayout.LayoutParams(1, 1000))
        pager.measure(
            View.MeasureSpec.makeMeasureSpec(600, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY)
        )
        pager.layout(0, 0, 600, 400)
    }

    @Test
    fun dayTapReachesTheColumn() {
        gestureFromDay(0 to 0)
        assertEquals(1, dayClicks)
        assertTrue(shifts.isEmpty())
    }

    @Test
    fun horizontalDragTurnsTheWeekWithoutClickingTheColumnOrPagingTheTab() {
        gestureFromDay(32 to 0, 110 to 0, 115 to 0)
        assertEquals(listOf(-1L), shifts)
        assertEquals(0, dayClicks)
        assertEquals(0, pager.horizontalInterceptions)
    }

    @Test
    fun verticalDragReturnsControlToTheScrollView() {
        gestureFromDay(0 to -32, 0 to -65, 0 to -100, 0 to -120)
        assertTrue(scroll.scrollY > 0)
        assertEquals(0, dayClicks)
        assertTrue(shifts.isEmpty())
    }

    private fun gestureFromDay(vararg offsets: Pair<Int, Int>) {
        val bounds = Rect(0, 0, day.width, day.height)
        pager.offsetDescendantRectToMyCoords(day, bounds)
        val downTime = SystemClock.uptimeMillis()
        fun dispatch(action: Int, offset: Pair<Int, Int>, time: Long) {
            val event = MotionEvent.obtain(
                downTime, time, action,
                (bounds.centerX() + offset.first).toFloat(),
                (bounds.centerY() + offset.second).toFloat(),
                0
            )
            pager.dispatchTouchEvent(event)
            event.recycle()
        }
        dispatch(MotionEvent.ACTION_DOWN, 0 to 0, downTime)
        offsets.dropLast(1).forEachIndexed { index, offset ->
            dispatch(MotionEvent.ACTION_MOVE, offset, downTime + (index + 1) * 30L)
        }
        dispatch(MotionEvent.ACTION_UP, offsets.last(), downTime + offsets.size * 30L)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private class HorizontalPagerParent(context: Context) : FrameLayout(context) {
        var horizontalInterceptions = 0
            private set
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private var startX = 0f
        private var startY = 0f

        override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.x
                    startY = event.y
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = kotlin.math.abs(event.x - startX)
                    val dy = kotlin.math.abs(event.y - startY)
                    if (dx > touchSlop && dx > dy) {
                        horizontalInterceptions++
                        return true
                    }
                }
            }
            return false
        }
    }
}
