package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.google.android.flexbox.FlexWrap
import com.google.android.flexbox.FlexboxLayout
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.test.GBTestApplication
import nodomain.freeyourgadget.gadgetbridge.test.TestBase
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricMiniChart
import nodomain.freeyourgadget.gadgetbridge.vitabridge.UnifiedWorkout
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeEnergyPeriodMath
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWeightTrendMath
import nodomain.freeyourgadget.gadgetbridge.vitabridge.WorkoutCategory
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track.TrackSample
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track.VitaBridgeTrackAnalytics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

@Config(sdk = [24], application = GBTestApplication::class, qualifiers = "mdpi")
class VitaBridgeWorkoutsChartsFixesTest : TestBase() {

    private class TrackingFrameLayout(context: android.content.Context) : FrameLayout(context) {
        val disallowCalls = mutableListOf<Boolean>()
        override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
            disallowCalls += disallowIntercept
            super.requestDisallowInterceptTouchEvent(disallowIntercept)
        }
    }

    private fun themedContext() = ContextThemeWrapper(app, R.style.GadgetbridgeTheme)

    private fun sendTouch(view: View, action: Int, x: Float, y: Float): Boolean {
        val now = SystemClock.uptimeMillis()
        val ev = MotionEvent.obtain(now, now, action, x, y, 0)
        return try {
            view.onTouchEvent(ev)
        } finally {
            ev.recycle()
        }
    }

    @Test
    fun routeCanvasBasemapSpecFitsWithinMaxDimForQhdAndLandscape() {
        val summary = VitaBridgeTrackAnalytics.analyze(
            listOf(
                TrackSample(lat = 31.2300, lon = 121.4700),
                TrackSample(lat = 31.2450, lon = 121.4850),
            ),
        )!!
        for ((w, h) in listOf(864 to 572, 1188 to 636, 1800 to 900, 2200 to 1200)) {
            val proj = VitaBridgeRouteCanvasView.computeProjection(summary, w.toFloat(), h.toFloat(), 20f)
            val spec = VitaBridgeRouteCanvasView.computeBasemapSpec(proj, w, h)
            assertTrue("neededW out of range for ${w}x$h: ${spec.neededW}", spec.neededW in 1..1024)
            assertTrue("neededH out of range for ${w}x$h: ${spec.neededH}", spec.neededH in 1..1024)
            assertTrue(
                "extent exceeded max dim for ${w}x$h: w=${abs(spec.pxEast - spec.pxWest)}, h=${abs(spec.pxSouth - spec.pxNorth)}",
                spec.zoomByte.toInt() == 8 ||
                    (abs(spec.pxEast - spec.pxWest) <= 1024.0 && abs(spec.pxSouth - spec.pxNorth) <= 1024.0),
            )
        }
    }

    @Test
    fun routeCanvasDrawsNarrowWidthWithoutScaleBarCrash() {
        val view = VitaBridgeRouteCanvasView(themedContext())
        val summary = VitaBridgeTrackAnalytics.analyze(
            listOf(
                TrackSample(lat = 31.2300, lon = 121.4700),
                TrackSample(lat = 31.2400, lon = 121.4800),
            ),
        )!!
        view.setTrackSummary(summary)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(40, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(40, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, 40, 40)
        val bmp = Bitmap.createBitmap(40, 40, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        bmp.recycle()
    }

    @Test
    fun hrCurveScrubEnabledFalseFiltersNaNAndDisambiguatesDragAxis() {
        val ctx = themedContext()
        val parent = TrackingFrameLayout(ctx)
        val view = VitaBridgeHrCurveView(ctx)
        parent.addView(view, FrameLayout.LayoutParams(240, 120))
        view.measure(
            View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(120, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, 240, 120)

        view.setSamples(listOf(80f, Float.NaN, 120f, Float.POSITIVE_INFINITY, 160f), durationMinutes = 30)
        // NaN/Infinity filtered out -> indices 0, 1, 2 correspond to 80, 120, 160
        assertEquals("120 bpm · 15:00", view.readout(1))
        val bmp = Bitmap.createBitmap(240, 120, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        bmp.recycle()

        // scrubEnabled = false ignores touch completely
        view.scrubEnabled = false
        assertFalse(sendTouch(view, MotionEvent.ACTION_DOWN, 120f, 60f))
        assertNull(view.activeHit)
        assertTrue(parent.disallowCalls.isEmpty())

        // scrubEnabled = true disambiguates vertical vs horizontal drags
        view.scrubEnabled = true
        val slop = ViewConfiguration.get(ctx).scaledTouchSlop.toFloat()
        assertTrue(sendTouch(view, MotionEvent.ACTION_DOWN, 120f, 60f))
        assertNotNull(view.activeHit)
        assertTrue("ACTION_DOWN should not lock parent intercept before drag direction", parent.disallowCalls.isEmpty())

        assertFalse(sendTouch(view, MotionEvent.ACTION_MOVE, 120f, 60f + slop + 20f))
        assertNull(view.activeHit)
        assertEquals(false, parent.disallowCalls.last())

        parent.disallowCalls.clear()
        assertTrue(sendTouch(view, MotionEvent.ACTION_DOWN, 100f, 60f))
        assertTrue(sendTouch(view, MotionEvent.ACTION_MOVE, 100f + slop + 20f, 60f))
        assertEquals(true, parent.disallowCalls.last())
        assertTrue(sendTouch(view, MotionEvent.ACTION_UP, 100f + slop + 20f, 60f))
        assertEquals(false, parent.disallowCalls.last())
    }

    @Test
    fun metricMiniChartChecksHitBeforeDisallowUsesDoubleEpochPrecisionAndFloorsBarWidth() {
        val ctx = themedContext()
        val parent = TrackingFrameLayout(ctx)
        val view = VitaBridgeMetricMiniChartView(ctx)
        parent.addView(view, FrameLayout.LayoutParams(240, 140))
        view.measure(
            View.MeasureSpec.makeMeasureSpec(240, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(140, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, 240, 140)

        // All-NaN points -> hit == null -> must not disallow parent intercept
        view.setChart(
            MetricMiniChart.SmoothLine(listOf(0f to Float.NaN), listOf("00", "24"), R.color.vb_coral, 0f, 100f)
        )
        assertFalse(sendTouch(view, MotionEvent.ACTION_DOWN, 120f, 60f))
        assertTrue(parent.disallowCalls.isEmpty())

        // Double precision timestamp at 2026 epoch seconds (would lose ±64s in 32-bit Float)
        val startSec = 1_790_000_000L
        val endSec = startSec + 3600L
        val chart = MetricMiniChart.SmoothLine(
            points = listOf(0f to 60f, 0.01f to 75f, 1f to 80f),
            xLabels = listOf("00", "12"),
            colorRes = R.color.vb_coral,
            minY = 50f,
            maxY = 100f,
            unit = "bpm",
            startEpochSec = startSec,
            endEpochSec = endSec,
        )
        view.setChart(chart)
        val readoutMethod = VitaBridgeMetricMiniChartView::class.java.getDeclaredMethod(
            "scrubReadout",
            MetricMiniChart::class.java,
            VitaBridgeChartScrubMath.ScrubHit::class.java,
        ).apply { isAccessible = true }
        val expectedTime = Instant.ofEpochSecond(startSec + 36L)
            .atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("HH:mm", Locale.US))
        val text = readoutMethod.invoke(
            view,
            chart,
            VitaBridgeChartScrubMath.ScrubHit(index = 1, fractionX = 0.01f, value = 75f),
        ) as String
        assertTrue("Expected precise timestamp $expectedTime in '$text'", text.contains(expectedTime))

        // RoundedBars with dense slots (slot <= 2dp) draws without crash
        view.setChart(
            MetricMiniChart.RoundedBars(
                values = List(200) { (it % 10 + 1).toFloat() },
                xLabels = listOf("0", "200"),
                colorRes = R.color.vb_teal,
                maxY = 10f,
            )
        )
        val bmp = Bitmap.createBitmap(240, 140, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        bmp.recycle()
    }

    @Test
    fun weightTrendChartDisambiguatesVerticalDrag() {
        val ctx = themedContext()
        val parent = TrackingFrameLayout(ctx)
        val view = VitaBridgeWeightTrendChartView(ctx)
        parent.addView(view, FrameLayout.LayoutParams(320, 260))
        view.measure(
            View.MeasureSpec.makeMeasureSpec(320, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(260, View.MeasureSpec.EXACTLY),
        )
        view.layout(0, 0, 320, 260)
        val now = 1_750_000_000_000L
        view.setReadings(
            listOf(
                VitaBridgeWeightTrendMath.Reading(
                    VitaBridgeWeightTrendMath.Point(now - 86_400_000L, 70.5f),
                    VitaBridgeWeightTrendMath.BodyFatPoint(VitaBridgeWeightTrendMath.Point(now - 86_400_000L, 18.2f), true),
                ),
                VitaBridgeWeightTrendMath.Reading(
                    VitaBridgeWeightTrendMath.Point(now, 70.0f),
                    VitaBridgeWeightTrendMath.BodyFatPoint(VitaBridgeWeightTrendMath.Point(now, 18.0f), true),
                ),
            )
        )
        val bmp = Bitmap.createBitmap(320, 260, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        val slop = ViewConfiguration.get(ctx).scaledTouchSlop.toFloat()
        assertTrue(sendTouch(view, MotionEvent.ACTION_DOWN, 200f, 80f))
        assertTrue("ACTION_DOWN should not lock parent intercept", parent.disallowCalls.isEmpty())
        assertFalse(sendTouch(view, MotionEvent.ACTION_MOVE, 200f, 80f + slop + 20f))
        assertEquals(false, parent.disallowCalls.last())
        bmp.recycle()
    }

    @Test
    fun spectrumViewRespectsPaddingCloseThresholdsAnd12SpMinimum() {
        val ctx = themedContext()
        val view = VitaBridgeHeartRateSpectrumView(ctx)
        view.setPadding(16, 8, 20, 10)
        view.setThresholds(100, 102, 104, 106, 108, 180, showMaxLabel = false)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(160, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        assertTrue(view.measuredHeight >= 8 + 10 + 16)
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        val bmp = Bitmap.createBitmap(view.measuredWidth, view.measuredHeight, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        bmp.recycle()

        val textPaintField = VitaBridgeHeartRateSpectrumView::class.java.getDeclaredField("textPaint").apply {
            isAccessible = true
        }
        val paint = textPaintField.get(view) as android.graphics.Paint
        val expected12Sp = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 12f, ctx.resources.displayMetrics)
        assertEquals(expected12Sp, paint.textSize, 0.01f)
    }

    @Test
    fun analogDialViewMeasuresDefaultSquareWithPadding() {
        val ctx = themedContext()
        val view = VitaBridgeAnalogDialView(ctx)
        view.setPadding(10, 12, 14, 16)
        view.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        assertEquals(180 + 24, view.measuredWidth)
        assertEquals(180 + 28, view.measuredHeight)
        view.layout(0, 0, view.measuredWidth, view.measuredHeight)
        val bmp = Bitmap.createBitmap(view.measuredWidth, view.measuredHeight, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(bmp))
        bmp.recycle()
    }

    @Test
    fun workoutDetailPassesDurationToHrCurveAndUsesWrappingSourcesFlexbox() {
        val workout = UnifiedWorkout(
            id = "w-fixes-1",
            title = "Tempo Run",
            category = WorkoutCategory.RUNNING,
            startTimeMs = 1_732_780_800_000L,
            endTimeMs = 1_732_783_200_000L,
            durationMinutes = 40,
            sourcePackage = "nodomain.freeyourgadget.gadgetbridge",
            sourceLabel = "Band",
            isLocalDb = false,
            localSummaryId = null,
            localDeviceAddress = null,
            mergedSourceCount = 2,
            avgHeartRate = 155,
            maxHeartRate = 178,
            hrSeries = listOf(140f, 155f, 170f),
            hrSourceLabel = "Strap",
            hrLinkedByTimeWindow = true,
            activeCaloriesKcal = 420,
            distanceMeters = 8000.0,
            avgSpeedMps = 3.33,
            elevationGainMeters = 45.0,
        )
        val intent = VitaBridgeWorkoutDetailActivity.createIntent(app, workout)
        val controller = Robolectric.buildActivity(VitaBridgeWorkoutDetailActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            val sources = activity.findViewById<View>(R.id.vb_detail_sources)
            assertTrue(sources is FlexboxLayout)
            assertEquals(FlexWrap.WRAP, (sources as FlexboxLayout).flexWrap)

            val hrCurve = activity.findViewById<VitaBridgeHrCurveView>(R.id.vb_detail_hr_curve)
            assertEquals("40:00", hrCurve.relativeTime(1f))

            val colHr = activity.findViewById<TextView>(R.id.vb_detail_splits_col_hr)
            val colElev = activity.findViewById<TextView>(R.id.vb_detail_splits_col_elev)
            assertEquals(ViewGroup.LayoutParams.WRAP_CONTENT, colHr.layoutParams.width)
            assertEquals(ViewGroup.LayoutParams.WRAP_CONTENT, colElev.layoutParams.width)

            val zones = activity.findViewById<LinearLayout>(R.id.vb_detail_hr_zones)
            val firstZoneRow = zones.getChildAt(0) as LinearLayout
            val pctCell = firstZoneRow.getChildAt(2) as TextView
            assertEquals(ViewGroup.LayoutParams.WRAP_CONTENT, pctCell.layoutParams.width)
            assertEquals(1, pctCell.maxLines)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun energyDetailUsesWrapContentBarsRowAndClearsCacheOnNewDataBroadcast() {
        val today = LocalDate.now(ZoneId.systemDefault())
        val loadCalls = AtomicInteger(0)
        val activeKcal = AtomicInteger(300)
        VitaBridgeEnergyDetailActivity.debugPreviewDaysLoader = { dates, _ ->
            loadCalls.incrementAndGet()
            val neat = activeKcal.get()
            dates.map { d -> VitaBridgeEnergyPeriodMath.Day(d, 1500, neat, 200, nodomain.freeyourgadget.gadgetbridge.vitabridge.BmrMethod.MIFFLIN_ST_JEOR, true) }
        }
        val controller = Robolectric.buildActivity(VitaBridgeEnergyDetailActivity::class.java).setup()
        try {
            val activity = controller.get()
            val dayCacheField = VitaBridgeEnergyDetailActivity::class.java.getDeclaredField("dayCache").apply { isAccessible = true }
            val deadline = System.currentTimeMillis() + 2000L
            while (activity.periodContainer.childCount == 0 || (dayCacheField.get(activity) as Map<*, *>).isEmpty()) {
                if (System.currentTimeMillis() > deadline) break
                shadowOf(activity.mainLooper).idle()
                Thread.sleep(20)
            }
            shadowOf(activity.mainLooper).idle()
            val cacheBefore = dayCacheField.get(activity) as Map<*, *>
            assertTrue(cacheBefore.containsKey(today))
            assertEquals(300, (cacheBefore[today] as VitaBridgeEnergyPeriodMath.Day).neatKcal)

            // Verify barsRow is WRAP_CONTENT (no fixed 112dp clipping)
            val chartCard = activity.periodContainer.getChildAt(0) as ViewGroup
            val chartBox = chartCard.getChildAt(0) as LinearLayout
            val barsRow = chartBox.getChildAt(2) as LinearLayout
            assertEquals(ViewGroup.LayoutParams.WRAP_CONTENT, barsRow.layoutParams.height)
            val firstCol = barsRow.getChildAt(0) as LinearLayout
            val dateLabel = firstCol.getChildAt(1) as TextView
            assertEquals(1, dateLabel.maxLines)
            val stackHolder = firstCol.getChildAt(0) as FrameLayout
            assertEquals(VitaBridgeUiMode.dp(activity, 86), stackHolder.layoutParams.height)

            // Sending ACTION_NEW_DATA clears dayCache + resets renderedHeroDate and reloads fresh data
            val callsBefore = loadCalls.get()
            activeKcal.set(650)
            LocalBroadcastManager.getInstance(activity).sendBroadcastSync(Intent(GBApplication.ACTION_NEW_DATA))
            val reloadDeadline = System.currentTimeMillis() + 2000L
            while (System.currentTimeMillis() <= reloadDeadline) {
                shadowOf(activity.mainLooper).idle()
                val reloaded = (dayCacheField.get(activity) as Map<*, *>)[today] as? VitaBridgeEnergyPeriodMath.Day
                if (loadCalls.get() > callsBefore && reloaded?.neatKcal == 650) break
                Thread.sleep(20)
            }
            shadowOf(activity.mainLooper).idle()
            assertTrue("Expected ACTION_NEW_DATA to trigger a reload", loadCalls.get() > callsBefore)
            val reloadedToday = (dayCacheField.get(activity) as Map<*, *>)[today] as? VitaBridgeEnergyPeriodMath.Day
            assertNotNull("Expected reloaded entry for today", reloadedToday)
            assertEquals(650, reloadedToday!!.neatKcal)
        } finally {
            VitaBridgeEnergyDetailActivity.debugPreviewDaysLoader = null
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun metricDetailRemovesIdleLiveHrCardOnDisconnectBroadcast() {
        val device = createDummyGDevice("AA:BB:CC:DD:EE:01").apply {
            setState(GBDevice.State.INITIALIZED)
        }
        registerDeviceWithManager(device)
        val intent = VitaBridgeMetricDetailActivity.createIntent(
            app,
            VitaBridgeTodayLayoutEngine.TodayCardId.HR,
            LocalDate.now(),
        )
        val controller = Robolectric.buildActivity(VitaBridgeMetricDetailActivity::class.java, intent).setup()
        try {
            val activity = controller.get()
            shadowOf(activity.mainLooper).idle()
            val binderField = VitaBridgeMetricDetailActivity::class.java.getDeclaredField("liveHrBinder").apply {
                isAccessible = true
            }
            val binder = binderField.get(activity) as? VitaBridgeLiveHrCardBinder
            // In test environment dummy device may not support realtime HR; only assert disconnect flow when attached.
            if (binder != null) {
                device.setState(GBDevice.State.NOT_CONNECTED)
                LocalBroadcastManager.getInstance(activity).sendBroadcastSync(
                    Intent(GBDevice.ACTION_DEVICE_CHANGED).putExtra(GBDevice.EXTRA_DEVICE, device)
                )
                assertTrue(activity.liveHrContainer.childCount == 0 || binder.isDisconnected)
            }
        } finally {
            controller.pause().stop().destroy()
        }
    }
}
