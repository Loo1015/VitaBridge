package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.app.Application
import android.content.Context
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.View
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricDailyRow
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricDetailRange
import nodomain.freeyourgadget.gadgetbridge.vitabridge.RowGoalState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class, qualifiers = "mdpi")
class VitaBridgePeriodTrendStripViewTest {
    private fun context(): Context = ContextThemeWrapper(RuntimeEnvironment.getApplication(), R.style.GadgetbridgeTheme)

    private fun row(date: LocalDate, fraction: Float = 0.5f, hasData: Boolean = true) = MetricDailyRow(
        date = date,
        datePrimary = "${date.monthValue}/${date.dayOfMonth}",
        dateSecondary = "",
        valueText = "1",
        unitText = "",
        barFraction = fraction,
        goalState = RowGoalState.NONE,
        accentColorRes = R.color.vb_teal,
        hasData = hasData,
    )

    private fun strip(
        rows: List<MetricDailyRow>,
        selected: LocalDate = LocalDate.of(2026, 1, 2),
        picks: MutableList<LocalDate> = mutableListOf(),
    ): Pair<VitaBridgePeriodTrendStripView, MutableList<LocalDate>> {
        val view = VitaBridgePeriodTrendStripView(context())
        // Give the view real dimensions so hitIndexForX operates on a known plot width.
        view.measure(
            View.MeasureSpec.makeMeasureSpec(300, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(70, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        view.setRows(rows, selected, MetricDetailRange.WEEK, onSelectDate = { picks += it })
        return view to picks
    }

    @Test
    fun rowsAreSortedAscendingByDate() {
        val (view, _) = strip(listOf(
            row(LocalDate.of(2026, 1, 3)),
            row(LocalDate.of(2026, 1, 1)),
            row(LocalDate.of(2026, 1, 2)),
        ))
        // Three slots across the plot: left maps to the earliest date, right to the latest.
        assertEquals(LocalDate.of(2026, 1, 1), view.hitDateForX(view.width / 6f))
        assertEquals(LocalDate.of(2026, 1, 3), view.hitDateForX(view.width * 5f / 6f))
    }

    @Test
    fun tapInvokesOnSelectDateWithTappedRowDate() {
        val (view, picks) = strip(listOf(
            row(LocalDate.of(2026, 1, 1)),
            row(LocalDate.of(2026, 1, 2)),
            row(LocalDate.of(2026, 1, 3)),
        ))
        val down = MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, view.width / 6f, 10f, 0)
        assertTrue("ACTION_DOWN must be consumed so ACTION_UP is delivered", view.dispatchTouchEvent(down))
        val up = MotionEvent.obtain(0, 1, MotionEvent.ACTION_UP, view.width / 6f, 10f, 0)
        assertTrue(view.dispatchTouchEvent(up))
        assertEquals(listOf(LocalDate.of(2026, 1, 1)), picks)
    }

    @Test
    fun emptyRowsReturnNullHitAndIgnoreTaps() {
        val (view, picks) = strip(emptyList())
        assertNull(view.hitIndexForX(view.width / 2f))
        assertFalse(view.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, view.width / 2f, 10f, 0)))
        view.dispatchTouchEvent(MotionEvent.obtain(0, 1, MotionEvent.ACTION_UP, view.width / 2f, 10f, 0))
        assertTrue(picks.isEmpty())
    }

    @Test
    fun singleRowMapsToItself() {
        val (view, picks) = strip(listOf(row(LocalDate.of(2026, 1, 2))))
        assertEquals(LocalDate.of(2026, 1, 2), view.hitDateForX(view.width / 2f))
        assertTrue(view.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, view.width / 2f, 10f, 0)))
        view.dispatchTouchEvent(MotionEvent.obtain(0, 1, MotionEvent.ACTION_UP, view.width / 2f, 10f, 0))
        assertEquals(listOf(LocalDate.of(2026, 1, 2)), picks)
    }

    private fun VitaBridgePeriodTrendStripView.hitDateForX(x: Float): LocalDate? {
        val index = hitIndexForX(x) ?: return null
        return renderedRows[index].date
    }
}
