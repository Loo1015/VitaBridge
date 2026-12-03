package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.widget.NestedScrollView
import com.google.android.material.appbar.AppBarLayout
import nodomain.freeyourgadget.gadgetbridge.test.GBTestApplication
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayCardId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import java.time.LocalDate

@Config(sdk = [24], application = GBTestApplication::class)
class VitaBridgeMetricDetailActivityTest : TestBase() {
    @Test
    fun createIntentIncludesMetricAndEpochDay() {
        val date = LocalDate.of(2026, 1, 25)
        val intent = VitaBridgeMetricDetailActivity.createIntent(app, TodayCardId.HR, date)

        assertEquals(VitaBridgeMetricDetailActivity::class.java.name, intent.component?.className)
        assertEquals(TodayCardId.HR.name, intent.getStringExtra(VitaBridgeMetricDetailActivity.EXTRA_CARD_ID))
        assertEquals(date.toEpochDay(), intent.getLongExtra(VitaBridgeMetricDetailActivity.EXTRA_DATE_EPOCH_DAY, -1L))
    }

    @Test
    fun detailMountsTheSharedScaffoldWithNoPairedDevices() {
        assertTrue(app.deviceManager.devices.isEmpty())
        val today = LocalDate.now()
        for (cardId in listOf(TodayCardId.STEPS, TodayCardId.HR, TodayCardId.SLEEP, TodayCardId.SPO2)) {
            withActivity(cardId, today) { activity ->
                val content = activity.findViewById<FrameLayout>(android.R.id.content)
                val root = content.getChildAt(0) as CoordinatorLayout
                assertTrue(root.getChildAt(0) is AppBarLayout)
                assertTrue(root.getChildAt(1) is NestedScrollView)
            }
        }
    }

    @Test
    fun futureDateClampsToTodayAndDisablesNextDay() {
        val today = LocalDate.now()
        withActivity(TodayCardId.STEPS, today.plusDays(1)) { activity ->
            assertFalse(nextDay(activity).isEnabled)
            val dateText = "${today.monthValue}/${today.dayOfMonth} 周${"一二三四五六日"[today.dayOfWeek.value - 1]}"
            val matches = ArrayList<View>()
            activity.window.decorView.findViewsWithText(matches, dateText, View.FIND_VIEWS_WITH_TEXT)
            assertTrue(matches.isNotEmpty())
        }
    }

    @Test
    fun nextDayIsEnabledYesterdayAndStopsAtToday() {
        withActivity(TodayCardId.STEPS, LocalDate.now().minusDays(1)) { activity ->
            val button = nextDay(activity)
            assertTrue(button.isEnabled)
            button.performClick()
            assertFalse(button.isEnabled)
        }
    }

    private fun nextDay(activity: VitaBridgeMetricDetailActivity): ImageButton {
        val matches = ArrayList<View>()
        activity.window.decorView.findViewsWithText(matches, "后一天", View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION)
        return matches.single() as ImageButton
    }

    private fun withActivity(cardId: TodayCardId, date: LocalDate, check: (VitaBridgeMetricDetailActivity) -> Unit) {
        val intent = VitaBridgeMetricDetailActivity.createIntent(app, cardId, date)
        val controller = Robolectric.buildActivity(VitaBridgeMetricDetailActivity::class.java, intent).setup()
        try {
            check(controller.get())
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
