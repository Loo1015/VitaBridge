package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.TextView
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.card.MaterialCardView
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
            val dateText = VitaBridgeInlineDateStepper.formatDate(activity, today, today)
            assertEquals(dateText, activity.dateStepper.dateLabel.text.toString())
            // Calendar icon button lives symmetrically in the top AppBarLayout, not in a standalone bar
            val calMatches = ArrayList<View>()
            activity.window.decorView.findViewsWithText(
                calMatches,
                activity.getString(R.string.vb_cd_show_calendar),
                View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION,
            )
            assertEquals(1, calMatches.size)
            var p = calMatches.single().parent
            var insideAppBar = false
            while (p != null) {
                if (p is AppBarLayout) {
                    insideAppBar = true
                    break
                }
                p = p.parent
            }
            assertTrue("Calendar button must live in the top AppBarLayout", insideAppBar)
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

    @Test
    fun periodControlSitsBelowDayCardAndPeriodSwitchDoesNotRebuildDayCard() {
        val today = LocalDate.now()
        withActivity(TodayCardId.HR, today) { activity ->
            // Day preview card ALWAYS sits at index 0; compact live HR strip sits directly below it.
            assertEquals(activity.dayContainer, activity.cards.getChildAt(0))
            assertEquals(activity.liveHrContainer, activity.cards.getChildAt(1))
            assertEquals(activity.periodControlView, activity.cards.getChildAt(2))
            assertEquals(activity.periodContainer, activity.cards.getChildAt(3))

            val dayDetail = MetricDayDetail(
                day = today,
                metricLabel = "Heart rate",
                heroValue = "72",
                heroUnit = "bpm",
                deltaText = null,
                deltaPositive = true,
                lampKind = VitaBridgeStatusLampView.Kind.OK,
                lampText = "Resting 58 bpm",
                miniChart = MetricMiniChart.Empty("No records"),
                stats = listOf(MetricStatCell("58", "Rest")),
                hasData = true,
            )
            val weekPayload = MetricDetailPayload(
                cardId = TodayCardId.HR,
                pageTitle = "HR details",
                selectedDate = today,
                range = MetricDetailRange.WEEK,
                dayDetail = dayDetail,
                periodSummary = MetricPeriodSummary("Weekly", "7d", listOf(MetricKpiCell("Avg", "70", "bpm")), "", "", ""),
                rowsSectionTitle = "Daily",
                rows = listOf(row(today, hasData = true)),
                upstreamChartTab = null,
                upstreamTitleRes = 0,
            )
            val monthPayload = weekPayload.copy(
                range = MetricDetailRange.MONTH,
                periodSummary = MetricPeriodSummary("Monthly", "30d", listOf(MetricKpiCell("Avg", "69", "bpm")), "", "", ""),
            )

            activity.render(weekPayload)
            val initialDayCard = activity.dayContainer.getChildAt(0)
            val initialPeriodSummaryHeader = activity.periodContainer.getChildAt(0)

            activity.render(monthPayload)
            org.junit.Assert.assertSame(
                "Switching WEEK -> MONTH must keep the exact top day card instance",
                initialDayCard,
                activity.dayContainer.getChildAt(0),
            )
            org.junit.Assert.assertNotSame(
                "Switching WEEK -> MONTH must re-render the lower period container",
                initialPeriodSummaryHeader,
                activity.periodContainer.getChildAt(0),
            )
        }
    }

    @Test
    fun everyCardInDetailScreensHasUnclippedAncestorsUpToClippedScrollViewport() {
        val today = LocalDate.now()
        val liveDevice = createDummyGDevice("00:11:22:33:44:55").apply {
            setState(nodomain.freeyourgadget.gadgetbridge.impl.GBDevice.State.INITIALIZED)
        }
        registerDeviceWithManager(liveDevice)

        withActivity(TodayCardId.HR, today) { activity ->
            val payload = MetricDetailPayload(
                cardId = TodayCardId.HR,
                pageTitle = "Heart rate",
                selectedDate = today,
                range = MetricDetailRange.WEEK,
                dayDetail = MetricDayDetail(
                    day = today,
                    metricLabel = "Heart rate",
                    heroValue = "72",
                    heroUnit = "bpm",
                    deltaText = null,
                    deltaPositive = true,
                    lampKind = VitaBridgeStatusLampView.Kind.OK,
                    lampText = "58 bpm · Resting",
                    miniChart = MetricMiniChart.Empty("No records"),
                    stats = listOf(MetricStatCell("58", "Rest")),
                    hasData = true,
                ),
                periodSummary = MetricPeriodSummary("Weekly", "7d", listOf(MetricKpiCell("Avg", "70", "bpm")), "", "", ""),
                rowsSectionTitle = "Daily",
                rows = listOf(row(today, hasData = true)),
                upstreamChartTab = null,
                upstreamTitleRes = 0,
            )
            activity.render(payload)

            val cards = collectCards(activity.window.decorView)
            assertTrue("Expected Day + Live HR + Period Summary + Daily Breakdown cards (>= 4), found ${cards.size}", cards.size >= 4)
            assertEveryCardHasUnclippedAncestorsToClippedScrollView("VitaBridgeMetricDetailActivity(HR)", cards)
        }

        // Verify Weight & Energy detail screens never re-introduce clipping card slots either.
        val weightCtrl = Robolectric.buildActivity(VitaBridgeWeightDetailActivity::class.java).setup()
        try {
            assertFalse("Weight contentRoot must not clip cards", weightCtrl.get().contentRoot.clipChildren)
            assertFalse("Weight latestContainer must not clip cards", weightCtrl.get().latestContainer.clipChildren)
            assertFalse("Weight calibrationContainer must not clip cards", weightCtrl.get().calibrationContainer.clipChildren)
            assertFalse("Weight periodContainer must not clip cards", weightCtrl.get().periodContainer.clipChildren)
        } finally {
            weightCtrl.pause().stop().destroy()
        }

        val energyCtrl = Robolectric.buildActivity(VitaBridgeEnergyDetailActivity::class.java).setup()
        try {
            assertFalse("Energy dayContainer must not clip cards", energyCtrl.get().dayContainer.clipChildren)
            assertFalse("Energy periodContainer must not clip cards", energyCtrl.get().periodContainer.clipChildren)
        } finally {
            energyCtrl.pause().stop().destroy()
        }
    }

    @Test
    fun chartHeightDpTightensDensityWhilePreservingPeakAndSleepReadability() {
        assertEquals(68, VitaBridgeMetricDetailActivity.chartHeightDp(MetricMiniChart.Empty("No records")))
        assertEquals(
            96,
            VitaBridgeMetricDetailActivity.chartHeightDp(
                MetricMiniChart.RoundedBars(listOf(1f, 2f), emptyList(), R.color.vb_teal, 2f),
            ),
        )
        assertEquals(
            96,
            VitaBridgeMetricDetailActivity.chartHeightDp(
                MetricMiniChart.SmoothLine(listOf(0f to 96f, 1f to 98f), emptyList(), R.color.vb_sky, 90f, 100f),
            ),
        )
        assertEquals(
            104,
            VitaBridgeMetricDetailActivity.chartHeightDp(
                MetricMiniChart.SmoothLine(
                    listOf(0f to 60f, 1f to 90f), emptyList(), R.color.vb_coral, 50f, 100f, showPeakLabels = true,
                ),
            ),
        )
        assertEquals(
            104,
            VitaBridgeMetricDetailActivity.chartHeightDp(
                MetricMiniChart.SleepHypnogram(emptyList(), emptyList()),
            ),
        )
    }

    @Test
    fun deviceSyncTrackerInvalidatesMetricDetailCacheOnNewDataBroadcast() {
        val tracker = nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeDeviceSyncTracker(app)
        tracker.onReceive(app, android.content.Intent(nodomain.freeyourgadget.gadgetbridge.GBApplication.ACTION_NEW_DATA))
        assertNull(
            nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeMetricDetailRepository.peekCached(
                TodayCardId.HR,
                LocalDate.now(),
                MetricDetailRange.WEEK,
                app,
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

    private fun collectCards(root: View): List<MaterialCardView> {
        val result = mutableListOf<MaterialCardView>()
        if (root is MaterialCardView) result += root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                result += collectCards(root.getChildAt(i))
            }
        }
        return result
    }

    private fun assertEveryCardHasUnclippedAncestorsToClippedScrollView(screen: String, cards: List<MaterialCardView>) {
        for (card in cards) {
            var parent = card.parent as? ViewGroup
            var reachedScroll = false
            while (parent != null) {
                if (parent is NestedScrollView) {
                    assertTrue("$screen scroll viewport must keep clipChildren=true", parent.clipChildren)
                    assertTrue("$screen scroll viewport must keep clipToPadding=true", parent.clipToPadding)
                    reachedScroll = true
                    break
                }
                assertFalse(
                    "$screen card ancestor ${parent.javaClass.simpleName} clips children and would slice card shadows/strokes",
                    parent.clipChildren,
                )
                assertFalse(
                    "$screen card ancestor ${parent.javaClass.simpleName} clips padding and would slice card shadows/strokes",
                    parent.clipToPadding,
                )
                parent = parent.parent as? ViewGroup
            }
            assertTrue("$screen card must live inside a clipped NestedScrollView", reachedScroll)
        }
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
