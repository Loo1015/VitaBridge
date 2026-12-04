package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.TextView
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.appbar.AppBarLayout
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.test.GBTestApplication
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricDailyRow
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricDayDetail
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricDetailPayload
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricDetailRange
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricKpiCell
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricMiniChart
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricPeriodSummary
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricStatCell
import nodomain.freeyourgadget.gadgetbridge.vitabridge.RowGoalState
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayCardId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.format.TextStyle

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
            val locale = activity.resources.configuration.locales[0]
            val weekday = if (locale.language == "zh") {
                "周${"一二三四五六日"[today.dayOfWeek.value - 1]}"
            } else {
                today.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)
            }
            val dateText = activity.getString(R.string.vb_r2_dtl_stepper_date, today.monthValue, today.dayOfMonth, weekday)
            val matches = ArrayList<View>()
            activity.window.decorView.findViewsWithText(matches, dateText, View.FIND_VIEWS_WITH_TEXT)
            assertTrue(matches.isNotEmpty())
        }
    }

    @Test
    fun heroCardReadsUnifiedDetailDimenTokensAndTintedDeltaPill() {
        val today = LocalDate.now()
        withActivity(TodayCardId.STEPS, today) { activity ->
            val payload = MetricDetailPayload(
                cardId = TodayCardId.STEPS,
                pageTitle = "Steps details",
                selectedDate = today,
                range = MetricDetailRange.WEEK,
                dayDetail = MetricDayDetail(
                    day = today,
                    metricLabel = "Steps",
                    heroValue = "8,420",
                    heroUnit = "steps",
                    deltaText = "+320 vs yesterday",
                    deltaPositive = true,
                    lampKind = VitaBridgeStatusLampView.Kind.OK,
                    lampText = "Goal 8,000 · Reached",
                    miniChart = MetricMiniChart.Empty("No records"),
                    stats = listOf(MetricStatCell("5.8", "km")),
                    hasData = true,
                ),
                periodSummary = MetricPeriodSummary(
                    sectionTitle = "Weekly summary",
                    spanLabel = "Last 7 days",
                    kpis = listOf(MetricKpiCell("Total", "8,420", "steps")),
                    verdictPrefix = "",
                    verdictHighlight = "1",
                    verdictSuffix = " day",
                ),
                rowsSectionTitle = "Daily breakdown",
                rows = listOf(row(today, hasData = true)),
                upstreamChartTab = null,
                upstreamTitleRes = 0,
            )
            activity.render(payload)

            val heroMatches = ArrayList<View>()
            activity.window.decorView.findViewsWithText(heroMatches, "8,420", View.FIND_VIEWS_WITH_TEXT)
            val heroView = heroMatches.filterIsInstance<TextView>().first { it.text.toString() == "8,420" }
            assertEquals(activity.resources.getDimension(R.dimen.vb_detail_hero_size), heroView.textSize, 0.01f)

            val deltaMatches = ArrayList<View>()
            activity.window.decorView.findViewsWithText(deltaMatches, "+320 vs yesterday", View.FIND_VIEWS_WITH_TEXT)
            val deltaView = deltaMatches.single() as TextView
            assertEquals(activity.resources.getDimension(R.dimen.vb_detail_delta_text), deltaView.textSize, 0.01f)
            assertEquals(Typeface.BOLD, deltaView.typeface.style and Typeface.BOLD)
            val pillBg = deltaView.background as GradientDrawable
            assertEquals(
                ColorStateList.valueOf(ContextCompat.getColor(activity, R.color.vb_leaf_tint)),
                pillBg.color,
            )
            assertEquals(99f * activity.resources.displayMetrics.density, pillBg.cornerRadius, 0.01f)

            val statMatches = ArrayList<View>()
            activity.window.decorView.findViewsWithText(statMatches, "km", View.FIND_VIEWS_WITH_TEXT)
            val statLabel = statMatches.filterIsInstance<TextView>().single()
            assertEquals(activity.resources.getDimension(R.dimen.vb_detail_stat_label), statLabel.textSize, 0.01f)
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

    @Test
    fun swipeRightStepsToPreviousDay() {
        val selected = LocalDate.of(2026, 1, 10)
        assertEquals(
            LocalDate.of(2026, 1, 9),
            VitaBridgeMetricDetailActivity.resolveSwipeDayStep(80f, 2f, 40f, selected, LocalDate.of(2026, 1, 12)),
        )
    }

    @Test
    fun swipeLeftBeforeTodayStepsToNextDay() {
        val selected = LocalDate.of(2026, 1, 10)
        assertEquals(
            LocalDate.of(2026, 1, 11),
            VitaBridgeMetricDetailActivity.resolveSwipeDayStep(-80f, 2f, 40f, selected, LocalDate.of(2026, 1, 12)),
        )
    }

    @Test
    fun swipeLeftOnTodayDoesNotStepIntoFuture() {
        val today = LocalDate.of(2026, 1, 12)
        assertNull(VitaBridgeMetricDetailActivity.resolveSwipeDayStep(-80f, 2f, 40f, today, today))
    }

    @Test
    fun verticalDragIsNotTreatedAsDayStep() {
        val selected = LocalDate.of(2026, 1, 10)
        assertNull(VitaBridgeMetricDetailActivity.resolveSwipeDayStep(20f, -80f, 10f, selected, LocalDate.of(2026, 1, 12)))
    }

    @Test
    fun shortTapIsNotTreatedAsDayStep() {
        val selected = LocalDate.of(2026, 1, 10)
        assertNull(VitaBridgeMetricDetailActivity.resolveSwipeDayStep(20f, 2f, 40f, selected, LocalDate.of(2026, 1, 12)))
    }

    @Test
    fun findLatestDayWithDataSkipsSelectedAndPicksLatest() {
        val selected = LocalDate.of(2026, 1, 10)
        val rows = listOf(
            row(selected, hasData = true),
            row(LocalDate.of(2026, 1, 5), hasData = true),
            row(LocalDate.of(2026, 1, 8), hasData = true),
            row(LocalDate.of(2026, 1, 9), hasData = false),
        )
        assertEquals(LocalDate.of(2026, 1, 8), VitaBridgeMetricDetailActivity.findLatestDayWithData(selected, rows))
    }

    @Test
    fun findLatestDayWithDataIgnoresSelectedDateAsOnlyDataDay() {
        val selected = LocalDate.of(2026, 1, 10)
        val rows = listOf(
            row(selected, hasData = true),
            row(LocalDate.of(2026, 1, 9), hasData = false),
        )
        assertNull(VitaBridgeMetricDetailActivity.findLatestDayWithData(selected, rows))
    }

    @Test
    fun findLatestDayWithDataReturnsNullForEmptyOrDataLessRows() {
        val selected = LocalDate.of(2026, 1, 10)
        assertNull(VitaBridgeMetricDetailActivity.findLatestDayWithData(selected, emptyList()))
        assertNull(
            VitaBridgeMetricDetailActivity.findLatestDayWithData(
                selected,
                listOf(row(LocalDate.of(2026, 1, 8), hasData = false)),
            ),
        )
    }

    private fun row(date: LocalDate, hasData: Boolean) = MetricDailyRow(
        date = date,
        datePrimary = "${date.monthValue}/${date.dayOfMonth}",
        dateSecondary = "",
        valueText = "0",
        unitText = "",
        barFraction = 0f,
        goalState = RowGoalState.NONE,
        accentColorRes = R.color.vb_sunk,
        hasData = hasData,
    )

    private fun nextDay(activity: VitaBridgeMetricDetailActivity): ImageButton {
        val matches = ArrayList<View>()
        activity.window.decorView.findViewsWithText(
            matches,
            activity.getString(R.string.vb_r2_dtl_next_day),
            View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION,
        )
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
