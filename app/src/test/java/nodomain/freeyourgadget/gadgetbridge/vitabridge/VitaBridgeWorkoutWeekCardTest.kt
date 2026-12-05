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
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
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

    private val zone = ZoneId.of("UTC")

    private fun workout(day: LocalDate, minutes: Int, calories: Int): UnifiedWorkout {
        val start = day.atTime(10, 0).atZone(zone).toInstant()
        return UnifiedWorkout(
            id = "$day-$minutes-$calories",
            title = "Workout",
            category = WorkoutCategory.RUNNING,
            startTimeMs = start.toEpochMilli(),
            endTimeMs = start.plusSeconds(minutes * 60L).toEpochMilli(),
            durationMinutes = minutes,
            sourcePackage = null,
            sourceLabel = "Test",
            isLocalDb = true,
            localSummaryId = null,
            localDeviceAddress = null,
            mergedSourceCount = 1,
            avgHeartRate = null,
            maxHeartRate = null,
            hrSeries = emptyList(),
            hrSourceLabel = null,
            hrLinkedByTimeWindow = false,
            activeCaloriesKcal = calories,
            distanceMeters = null,
            avgSpeedMps = null,
            elevationGainMeters = null
        )
    }

    @Test
    fun weeklyStatsComputePositiveAndNegativeDeltasAgainstPreviousWeek() {
        val week = LocalDate.of(2026, 12, 7) // Monday
        val previous = week.minusDays(7)
        val current = listOf(
            workout(week, 45, 300),
            workout(week.plusDays(1), 30, 200)
        )
        val lastWeek = listOf(
            workout(previous, 60, 400),
            workout(previous.plusDays(2), 30, 200),
            workout(previous.plusDays(3), 15, 100)
        )

        val more = VitaBridgeWorkoutAssembler.computeWeeklyStats(current + lastWeek, zone, week)
        assertEquals(3, more.prevWeekWorkouts)
        assertEquals(105, more.prevWeekMinutes)
        assertEquals(700, more.prevWeekCalories)
        assertEquals(-1, more.deltaWorkouts)
        assertEquals(-30, more.deltaMinutes)
        assertEquals(-200, more.deltaCalories)

        val less = VitaBridgeWorkoutAssembler.computeWeeklyStats(lastWeek, zone, week)
        assertEquals(0, less.sessionCount)
        assertEquals(3, less.prevWeekWorkouts)
        assertEquals(-3, less.deltaWorkouts)
        assertEquals(-105, less.deltaMinutes)
        assertEquals(-700, less.deltaCalories)

        val biggerCurrent = listOf(
            workout(week, 45, 300),
            workout(week.plusDays(1), 30, 200),
            workout(week.plusDays(2), 60, 500),
            workout(week.plusDays(3), 20, 100)
        )
        val positive = VitaBridgeWorkoutAssembler.computeWeeklyStats(biggerCurrent + lastWeek, zone, week)
        assertEquals(1, positive.deltaWorkouts)
        assertEquals(50, positive.deltaMinutes)
        assertEquals(400, positive.deltaCalories)
    }

    @Test
    fun weeklyStatsHideDeltasWhenPreviousWeekHasNoWorkouts() {
        val week = LocalDate.of(2026, 12, 7)
        val stats = VitaBridgeWorkoutAssembler.computeWeeklyStats(
            listOf(workout(week, 45, 300)), zone, week
        )
        assertEquals(0, stats.prevWeekWorkouts)
        assertEquals(0, stats.prevWeekMinutes)
        assertEquals(0, stats.prevWeekCalories)
        assertEquals(null, stats.deltaWorkouts)
        assertEquals(null, stats.deltaMinutes)
        assertEquals(null, stats.deltaCalories)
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
