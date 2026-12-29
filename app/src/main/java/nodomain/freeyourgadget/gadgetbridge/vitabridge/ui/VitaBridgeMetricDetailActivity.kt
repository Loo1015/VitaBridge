package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.ViewCompat
import androidx.lifecycle.lifecycleScope
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.devices.RealtimeHeartRateMode
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService
import nodomain.freeyourgadget.gadgetbridge.model.HeartRateSample
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricDailyRow
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricDayDetail
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricDetailPayload
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricDetailRange
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricMiniChart
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricPeriodSummary
import nodomain.freeyourgadget.gadgetbridge.vitabridge.RowGoalState
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHrvQuickTestPersistence
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeMetricDetailRepository
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayCardId
import org.slf4j.LoggerFactory
import java.time.LocalDate
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import kotlin.math.abs

class VitaBridgeMetricDetailActivity : AppCompatActivity() {
    companion object {
        const val EXTRA_CARD_ID = "extra_card_id"
        const val EXTRA_DATE_EPOCH_DAY = "extra_date_epoch_day"
        private const val STATE_RANGE = "metric_detail_range"
        private val LOG = LoggerFactory.getLogger(VitaBridgeMetricDetailActivity::class.java)

        @JvmStatic
        fun createIntent(context: Context, cardId: TodayCardId, date: LocalDate = LocalDate.now()): Intent =
            Intent(context, VitaBridgeMetricDetailActivity::class.java)
                .putExtra(EXTRA_CARD_ID, cardId.name)
                .putExtra(EXTRA_DATE_EPOCH_DAY, date.toEpochDay())

        /**
         * Picks the most recent day with data other than the currently selected day, using only
         * the already-fetched [rows] (no additional DB queries).
         */
        @JvmStatic
        internal fun findLatestDayWithData(selectedDate: LocalDate, rows: List<MetricDailyRow>): LocalDate? =
            rows.filter { it.hasData && it.date != selectedDate }.maxByOrNull { it.date }?.date

        /**
         * Maps a horizontal swipe on the day-card header to a target day. Vertical drags, short
         * taps and swipes past today are rejected so scrolling and future dates stay untouched.
         */
        @JvmStatic
        internal fun chartHeightDp(chart: MetricMiniChart): Int = when {
            chart is MetricMiniChart.Empty -> 68
            chart is MetricMiniChart.SleepHypnogram -> 104
            chart is MetricMiniChart.SmoothLine && chart.showPeakLabels -> 104
            else -> 96
        }

        @JvmStatic
        internal fun resolveSwipeDayStep(
            dx: Float, dy: Float, minDistancePx: Float, selectedDate: LocalDate, today: LocalDate,
        ): LocalDate? {
            if (abs(dx) < minDistancePx || abs(dx) <= abs(dy) * 1.5f) return null
            return if (dx > 0f) {
                if (selectedDate > LocalDate.MIN) selectedDate.minusDays(1) else null
            } else {
                if (selectedDate < today) selectedDate.plusDays(1) else null
            }
        }
    }

    private lateinit var cardId: TodayCardId
    private lateinit var selectedDate: LocalDate
    private var range = MetricDetailRange.WEEK
    internal lateinit var cards: LinearLayout
    internal lateinit var liveHrContainer: LinearLayout
    internal lateinit var hrvQuickTestContainer: LinearLayout
    internal lateinit var dayContainer: LinearLayout
    internal lateinit var periodControlView: View
    internal lateinit var periodContainer: LinearLayout
    private var periodControl: VitaBridgeSegmentedControl.Handle? = null
    internal lateinit var dateStepper: VitaBridgeInlineDateStepper
    private var loadJob: Job? = null
    private var rendered: MetricDetailPayload? = null
    private var renderedDayKey: DayRenderKey? = null
    private var hasCompletedInitialResume = false
    private val numberFont by lazy {
        runCatching { ResourcesCompat.getFont(this, R.font.vb_num_bold) }.getOrNull()
    }
    private val repository = VitaBridgeMetricDetailRepository
    internal var liveHrBinder: VitaBridgeLiveHrCardBinder? = null
    internal var hrvQuickTestBinder: VitaBridgeHrvQuickTestCardBinder? = null

    private data class DayRenderKey(
        val dayDetail: MetricDayDetail,
        val sleepNaps: List<nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricSleepNap>,
        val latestWithData: LocalDate?,
    )
    private val liveHrReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                DeviceService.ACTION_REALTIME_SAMPLES -> {
                    val binder = liveHrBinder ?: return
                    val extraDev = intent.getParcelableExtra<GBDevice>(GBDevice.EXTRA_DEVICE)
                    val boundAddress = binder.device?.address
                    if (extraDev != null && boundAddress != null && extraDev.address != boundAddress) {
                        return
                    }
                    val sample = intent.getSerializableExtra(DeviceService.EXTRA_REALTIME_SAMPLE)
                    val bpm = when (sample) {
                        is ActivitySample -> sample.heartRate
                        is HeartRateSample -> sample.heartRate
                        else -> 0
                    }
                    if (bpm > 0) binder.onHeartRateSample(bpm)
                }
                DeviceService.ACTION_REALTIME_RRI_SAMPLES -> {
                    val binder = hrvQuickTestBinder ?: return
                    val extraDev = intent.getParcelableExtra<GBDevice>(GBDevice.EXTRA_DEVICE)
                    val boundAddress = binder.device?.address
                    if (extraDev != null && boundAddress != null && extraDev.address != boundAddress) {
                        return
                    }
                    val rriMs = intent.getIntArrayExtra(DeviceService.EXTRA_RRI_MS_ARRAY) ?: return
                    val sqi = intent.getIntArrayExtra(DeviceService.EXTRA_SQI_ARRAY)
                    if (rriMs.isNotEmpty()) {
                        binder.onRriSamples(rriMs, sqi)
                    }
                }
                GBDevice.ACTION_DEVICE_CHANGED -> {
                    val device = intent.getParcelableExtra<GBDevice>(GBDevice.EXTRA_DEVICE) ?: return
                    val connected = device.state == GBDevice.State.INITIALIZED ||
                        device.state == GBDevice.State.CONNECTED
                    if (cardId == TodayCardId.HR) {
                        val binder = liveHrBinder
                        if (binder != null && device.address == binder.device?.address && !connected) {
                            binder.onDeviceDisconnected()
                            if (!binder.isDisconnected) {
                                ensureLiveHrCardAttached()
                            }
                        } else if (connected) {
                            ensureLiveHrCardAttached()
                        }
                    }
                    if (cardId == TodayCardId.HRV) {
                        val binder = hrvQuickTestBinder
                        if (binder != null && device.address == binder.device?.address && !connected) {
                            binder.onDeviceDisconnected()
                            if (!binder.isDisconnected) {
                                ensureHrvQuickTestCardAttached()
                            }
                        } else if (connected) {
                            ensureHrvQuickTestCardAttached()
                        }
                    }
                }
            }
        }
    }
    private val refreshReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            repository.invalidateCache()
            reload(forceRefresh = true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)

        cardId = TodayCardId.entries.firstOrNull { it.name == intent.getStringExtra(EXTRA_CARD_ID) }
            ?: TodayCardId.STEPS
        val today = LocalDate.now()
        val epochDay = savedInstanceState?.getLong(EXTRA_DATE_EPOCH_DAY)
            ?: intent.getLongExtra(EXTRA_DATE_EPOCH_DAY, today.toEpochDay())
        selectedDate = LocalDate.ofEpochDay(epochDay.coerceIn(LocalDate.MIN.toEpochDay(), today.toEpochDay()))
        range = MetricDetailRange.entries.getOrNull(savedInstanceState?.getInt(STATE_RANGE) ?: 0)
            ?: MetricDetailRange.WEEK

        val calendarBtn = VitaBridgePageScaffold.buildIconButton(
            this, R.drawable.ic_vb_cal, getString(R.string.vb_cd_show_calendar),
        ) {
            VitaBridgeCalendarSheet.show(
                this, lifecycleScope, selectedDate, VitaBridgeCalendarSheet.Mode.DAY,
            ) { picked -> selectDate(picked) }
        }
        val scaffold = VitaBridgePageScaffold.attach(this, repository.pageTitleFor(cardId, this), trailing = calendarBtn)
        dateStepper = VitaBridgeInlineDateStepper(
            this,
            onPrevDay = { if (selectedDate > LocalDate.MIN) selectDate(selectedDate.minusDays(1)) },
            onNextDay = { selectDate(selectedDate.plusDays(1)) },
        )
        cards = VitaBridgeSurfaces.cardColumn(this)
        liveHrContainer = VitaBridgeSurfaces.cardColumn(this)
        hrvQuickTestContainer = VitaBridgeSurfaces.cardColumn(this)
        dayContainer = VitaBridgeSurfaces.cardColumn(this)
        val segmented = buildPeriodSegmentedControl()
        periodControl = segmented
        periodControlView = segmented.root
        periodContainer = VitaBridgeSurfaces.cardColumn(this)
        // Golden layout rule: Today / selected-day preview card ALWAYS stays on top;
        // compact live HR or 60s HRV sampling strip sits directly below the day card.
        cards.addView(dayContainer, params())
        if (cardId == TodayCardId.HRV) {
            cards.addView(hrvQuickTestContainer, params())
        } else {
            cards.addView(liveHrContainer, params())
        }
        cards.addView(periodControlView, params(top = 14, bottom = 2))
        cards.addView(periodContainer, params())
        scaffold.content.addView(cards, params())
        ensureLiveHrCardAttached()
        ensureHrvQuickTestCardAttached()
        updateDateStepper()

        LocalBroadcastManager.getInstance(this).registerReceiver(refreshReceiver, IntentFilter().apply {
            addAction(GBApplication.ACTION_NEW_DATA)
            addAction(VitaBridgeHealthStore.ACTION_HEALTH_UPDATED)
        })
        LocalBroadcastManager.getInstance(this).registerReceiver(liveHrReceiver, IntentFilter().apply {
            addAction(DeviceService.ACTION_REALTIME_SAMPLES)
            addAction(DeviceService.ACTION_REALTIME_RRI_SAMPLES)
            addAction(GBDevice.ACTION_DEVICE_CHANGED)
        })
        reload()
    }

    override fun onResume() {
        super.onResume()
        updateDateStepper()
        ensureLiveHrCardAttached()
        ensureHrvQuickTestCardAttached()
        if (hasCompletedInitialResume) {
            val isToday = selectedDate == LocalDate.now()
            val cacheMissing = repository.peekCached(cardId, selectedDate, range, this) == null
            if (isToday || cacheMissing) {
                reload(forceRefresh = true)
            }
        } else {
            hasCompletedInitialResume = true
        }
    }

    override fun onPause() {
        liveHrBinder?.onPause()
        hrvQuickTestBinder?.onPause()
        super.onPause()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putLong(EXTRA_DATE_EPOCH_DAY, selectedDate.toEpochDay())
        outState.putInt(STATE_RANGE, range.ordinal)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        LocalBroadcastManager.getInstance(this).unregisterReceiver(refreshReceiver)
        LocalBroadcastManager.getInstance(this).unregisterReceiver(liveHrReceiver)
        liveHrBinder?.dispose()
        liveHrBinder = null
        hrvQuickTestBinder?.dispose()
        hrvQuickTestBinder = null
        super.onDestroy()
    }

    private fun buildPeriodSegmentedControl(): VitaBridgeSegmentedControl.Handle {
        val segmented = VitaBridgeSegmentedControl.build(
            this@VitaBridgeMetricDetailActivity,
            listOf(
                getString(R.string.vb_r2_dtl_seg_week),
                getString(R.string.vb_r2_dtl_seg_month),
                getString(R.string.vb_r2_dtl_seg_year),
            ),
            range.ordinal,
            minSegmentHeightDp = 32,
            fillWidth = true,
        ) { index ->
            val selected = MetricDetailRange.entries[index]
            if (range != selected) {
                range = selected
                reload()
            }
        }
        segmented.segments.forEach { it.setPadding(dp(4), 0, dp(4), 0) }
        return segmented
    }

    private fun selectDate(date: LocalDate) {
        val clamped = minOf(date, LocalDate.now())
        if (selectedDate == clamped) return
        selectedDate = clamped
        updateDateStepper()
        reload()
    }

    private fun updateDateStepper() {
        dateStepper.bind(selectedDate, LocalDate.now())
    }

    private fun reload(forceRefresh: Boolean = false) {
        loadJob?.cancel()
        val date = selectedDate
        val requestedRange = range
        val cached = repository.peekCached(cardId, date, requestedRange, this)
        val current = rendered?.takeIf { it.selectedDate == date && it.range == requestedRange }
        if (cached != null) {
            if (cached != rendered) render(cached)
            if (!forceRefresh) return
        } else if (rendered == null) {
            showMessage(R.string.loading)
        }

        loadJob = lifecycleScope.launch {
            try {
                val payload = repository.load(this@VitaBridgeMetricDetailActivity, cardId, date, requestedRange, forceRefresh)
                ensureActive()
                if (payload != rendered) render(payload)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (exception: Exception) {
                LOG.warn("Unable to load metric detail for {}", cardId, exception)
                if (cached == null && current == null && rendered == null) showMessage(R.string.statistics_load_failed)
            }
        }
    }

    private fun showMessage(message: Int) {
        rendered = null
        renderedDayKey = null
        dayContainer.removeAllViews()
        periodContainer.removeAllViews()
        periodControlView.visibility = View.GONE
        ensureLiveHrCardAttached()
        ensureHrvQuickTestCardAttached()
        val cardPad = resources.getDimensionPixelSize(R.dimen.vb_detail_card_padding)
        dateStepper.detachFromParent()
        val placeholder = column().apply {
            addView(row().apply {
                addView(label(repository.pageTitleFor(cardId, this@VitaBridgeMetricDetailActivity), 12.5f, R.color.vb_ink2, bold = true),
                    LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(dateStepper, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            })
            addView(label(getText(message), 12f, R.color.vb_ink3), params(top = 10))
        }
        addCardPx(dayContainer, placeholder, cardPad, cardPad)
    }

    /**
     * Keeps the live HR card pinned inside [liveHrContainer] without disposing or recreating
     * [liveHrBinder] across date or period (week/month/year) switches.
     */
    private fun ensureLiveHrCardAttached() {
        if (cardId != TodayCardId.HR) return
        val device = VitaBridgeLiveHrCardBinder.selectDevice(GBApplication.app().deviceManager.devices)
        val mode = device?.let { it.deviceCoordinator.getRealtimeHeartRateMode(it) } ?: RealtimeHeartRateMode.UNSUPPORTED
        if (device == null || mode == RealtimeHeartRateMode.UNSUPPORTED) {
            val existing = liveHrBinder
            if (existing != null && existing.isDisconnected) {
                return
            }
            existing?.dispose()
            liveHrBinder = null
            liveHrContainer.removeAllViews()
            return
        }
        val existing = liveHrBinder
        if (existing != null && existing.device?.address == device.address && liveHrContainer.childCount > 0) {
            if (existing.isDisconnected) {
                existing.bind(device, mode)
            }
            return
        }
        existing?.dispose()
        liveHrContainer.removeAllViews()
        val binder = VitaBridgeLiveHrCardBinder(
            this,
            onOpenHrvQuickTest = {
                startActivity(createIntent(this, TodayCardId.HRV, LocalDate.now()))
            },
        )
        liveHrBinder = binder
        val cardPad = resources.getDimensionPixelSize(R.dimen.vb_detail_card_padding)
        liveHrContainer.addView(
            VitaBridgeSurfaces.card(this).apply {
                setContentPadding(cardPad, dp(12), cardPad, dp(12))
                addView(binder.view)
            },
            params(top = 12),
        )
        binder.bind(device, mode)
    }

    /**
     * Keeps the 60-second HRV Quick Test card pinned inside [hrvQuickTestContainer] when viewing
     * [TodayCardId.HRV] with a connected device supporting realtime RRI streaming.
     */
    private fun ensureHrvQuickTestCardAttached() {
        if (cardId != TodayCardId.HRV) return
        val device = VitaBridgeHrvQuickTestCardBinder.selectDevice(GBApplication.app().deviceManager.devices)
        if (device == null) {
            val existing = hrvQuickTestBinder
            if (existing != null && existing.isDisconnected) {
                return
            }
            existing?.dispose()
            hrvQuickTestBinder = null
            hrvQuickTestContainer.removeAllViews()
            return
        }
        val existing = hrvQuickTestBinder
        if (existing != null && existing.device?.address == device.address && hrvQuickTestContainer.childCount > 0) {
            if (existing.isDisconnected) {
                existing.bind(device)
            }
            return
        }
        existing?.dispose()
        hrvQuickTestContainer.removeAllViews()
        val appCtx = applicationContext
        val binder = VitaBridgeHrvQuickTestCardBinder(this) { completedDevice, result ->
            lifecycleScope.launch {
                val saved = withContext(Dispatchers.IO + NonCancellable) {
                    VitaBridgeHrvQuickTestPersistence.persistResult(appCtx, completedDevice, result)
                }
                if (!isDestroyed && !isFinishing) {
                    hrvQuickTestBinder?.markSaved(saved)
                }
            }
        }
        hrvQuickTestBinder = binder
        val cardPad = resources.getDimensionPixelSize(R.dimen.vb_detail_card_padding)
        hrvQuickTestContainer.addView(
            VitaBridgeSurfaces.card(this).apply {
                setContentPadding(cardPad, cardPad, cardPad, cardPad)
                addView(binder.view)
            },
            params(top = 12),
        )
        binder.bind(device)
    }

    internal fun render(payload: MetricDetailPayload) {
        rendered = payload
        ensureLiveHrCardAttached()
        ensureHrvQuickTestCardAttached()
        val cardPad = resources.getDimensionPixelSize(R.dimen.vb_detail_card_padding)
        val latestWithData = if (payload.dayDetail.hasData) null else findLatestDayWithData(payload.selectedDate, payload.rows)
        val nextDayKey = DayRenderKey(payload.dayDetail, payload.sleepNaps, latestWithData)
        if (nextDayKey != renderedDayKey || dayContainer.childCount == 0) {
            renderedDayKey = nextDayKey
            dayContainer.removeAllViews()
            addCardPx(dayContainer, buildDay(payload, latestWithData), cardPad, cardPad)
        }
        periodControlView.visibility = View.VISIBLE
        periodContainer.removeAllViews()
        periodContainer.addView(sectionHeader(payload.periodSummary.sectionTitle, payload.periodSummary.spanLabel), params(10, 6))
        addCardPx(periodContainer, buildSummary(payload), cardPad, cardPad)
        periodContainer.addView(sectionHeader(payload.rowsSectionTitle, getString(R.string.vb_r2_dtl_tap_day_to_view)), params(14, 6))
        addCard(periodContainer, buildDailyRows(payload), 14, 6)
    }

    private fun buildSleepNaps(payload: MetricDetailPayload) = column().apply {
        val zone = ZoneId.systemDefault()
        val sameDay = DateTimeFormatter.ofPattern("HH:mm")
        val otherDay = DateTimeFormatter.ofPattern("M/d HH:mm")
        fun time(millis: Long): String {
            val dateTime = Instant.ofEpochMilli(millis).atZone(zone)
            return dateTime.format(if (dateTime.toLocalDate() == payload.selectedDate) sameDay else otherDay)
        }
        val sectionGap = resources.getDimensionPixelSize(R.dimen.vb_detail_section_gap)
        payload.sleepNaps.forEachIndexed { index, nap ->
            if (index > 0) linePx(top = sectionGap, bottom = sectionGap)
            addView(row().apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(column().apply {
                    addView(number("${time(nap.startMillis)}–${time(nap.endMillis)}", 16f))
                    nap.source?.let { addView(label(it, 12f, R.color.vb_ink3), params(top = 3)) }
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                val duration = if (nap.durationMinutes == 0) "< 1" else nap.durationMinutes.toString()
                addView(valueWithUnit(duration, getString(R.string.vb_r2_dtl_unit_min), 17f, 12f, gap = 4, unitBottom = 1))
            })
        }
    }

    private fun buildDay(payload: MetricDetailPayload, latestWithData: LocalDate?) = column().apply {
        val detail = payload.dayDetail
        val sectionGap = resources.getDimensionPixelSize(R.dimen.vb_detail_section_gap)
        val date = if (detail.day == LocalDate.now()) {
            getString(R.string.vb_r2_dtl_today)
        } else {
            getString(R.string.vb_r2_dtl_month_day_spaced, detail.day.monthValue, detail.day.dayOfMonth)
        }
        val dayHeader = column().apply {
            dateStepper.detachFromParent()
            dateStepper.bind(detail.day, LocalDate.now())
            addView(row().apply {
                addView(label(detail.metricLabel, 12.5f, R.color.vb_ink2, bold = true), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                addView(dateStepper, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            })
            addView(row().apply {
                gravity = Gravity.BOTTOM
                addView(
                    valueWithUnitPx(
                        detail.heroValue, detail.heroUnit,
                        resources.getDimension(R.dimen.vb_detail_hero_size), 13f, gap = 5, unitBottom = 5,
                    ),
                    LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
                )
                detail.deltaText?.let { delta ->
                    val ink = if (detail.deltaPositive) R.color.vb_leaf_ink else R.color.vb_amber_ink
                    val tint = if (detail.deltaPositive) R.color.vb_leaf_tint else R.color.vb_amber_tint
                    addView(labelPx(delta, resources.getDimension(R.dimen.vb_detail_delta_text), ink, bold = true).apply {
                        background = rounded(tint, 99)
                        setPadding(dp(9), dp(4), dp(9), dp(4))
                    }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        marginStart = dp(6)
                    })
                }
            }, paramsPx(top = sectionGap))
            addView(VitaBridgeStatusLampView(this@VitaBridgeMetricDetailActivity).apply {
                setLamp(detail.lampKind, detail.lampText)
            }, params(top = 6))
        }
        var downX = 0f
        var downY = 0f
        dayHeader.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val touchSlop = ViewConfiguration.get(this@VitaBridgeMetricDetailActivity).scaledTouchSlop.toFloat()
                    val targetDate = resolveSwipeDayStep(
                        event.x - downX, event.y - downY, touchSlop, selectedDate, LocalDate.now(),
                    )
                    if (targetDate != null) selectDate(targetDate)
                    false
                }
                else -> false
            }
        }
        addView(dayHeader)
        val chart = VitaBridgeMetricMiniChartView(this@VitaBridgeMetricDetailActivity).apply {
            setChart(detail.miniChart)
        }

        addView(chart, params(top = 8, height = dp(chartHeightDp(detail.miniChart))))

        if (!detail.hasData && latestWithData != null) {
            addView(
                VitaBridgeButtons.rowCapsule(
                    this@VitaBridgeMetricDetailActivity,
                    getString(R.string.vb_r2_dtl_jump_latest_data_day, latestWithData.monthValue, latestWithData.dayOfMonth),
                    tone = VitaBridgeButtons.Tone.TONAL,
                    onClick = { selectDate(latestWithData) },
                ),
                paramsPx(top = sectionGap),
            )
        }

        if (detail.stats.isNotEmpty()) {
            line(top = 10, bottom = 10)
            addView(row().apply {
                gravity = Gravity.TOP
                detail.stats.forEachIndexed { index, stat ->
                    addView(column().apply {
                        addView(number(stat.value, 17f))
                        addView(labelPx(stat.label, resources.getDimension(R.dimen.vb_detail_stat_label), R.color.vb_ink3))
                    }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                        if (index > 0) marginStart = dp(8)
                    })
                }
            }, params())
        }

        if (payload.cardId == TodayCardId.SLEEP && payload.sleepNaps.isNotEmpty()) {
            line(top = 12, bottom = sectionGap)
            addView(label(getString(R.string.vb_r2_dtl_naps), 12.5f, R.color.vb_ink2, bold = true))
            addView(buildSleepNaps(payload), params(top = 8))
        }
    }

    private fun buildSummary(payload: MetricDetailPayload) = column().apply {
        val summary = payload.periodSummary
        if (payload.rows.size >= 2) {
            val sectionGap = resources.getDimensionPixelSize(R.dimen.vb_detail_section_gap)
            addView(VitaBridgePeriodTrendStripView(this@VitaBridgeMetricDetailActivity).apply {
                setRows(payload.rows, payload.selectedDate, payload.range, onSelectDate = { selectDate(it) })
            }, paramsPx(bottom = sectionGap))
        }
        repeat(2) { gridRow ->
            if (gridRow > 0) line()
            addView(row().apply {
                gravity = Gravity.TOP
                repeat(2) { gridColumn ->
                    if (gridColumn > 0) {
                        addView(View(this@VitaBridgeMetricDetailActivity).apply { setBackgroundColor(color(R.color.vb_hair)) },
                            LinearLayout.LayoutParams(dp(1), MATCH_PARENT))
                    }
                    val cell = summary.kpis.getOrNull(gridRow * 2 + gridColumn)
                    addView(column().apply {
                        setPadding(
                            if (gridColumn == 1) dp(13) else 0,
                            dp(if (gridRow == 0) 2 else 14),
                            if (gridColumn == 0) dp(13) else 0,
                            dp(14),
                        )
                        if (cell != null) {
                            addView(label(cell.label, 12f, R.color.vb_ink3))
                            addView(valueWithUnit(cell.value, cell.unit, 27f, 12f), params(top = 3))
                        }
                    }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                }
            }, params())
        }
        line(top = 14, bottom = 12)
        val verdict = SpannableStringBuilder().append(summary.verdictPrefix)
        val start = verdict.length
        verdict.append(summary.verdictHighlight)
        if (start < verdict.length) {
            verdict.setSpan(StyleSpan(Typeface.BOLD), start, verdict.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            verdict.setSpan(ForegroundColorSpan(color(R.color.vb_ink)), start, verdict.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        verdict.append(summary.verdictSuffix)
        addView(label(verdict, 12.5f, R.color.vb_ink2))
    }

    private fun buildDailyRows(payload: MetricDetailPayload) = column().apply {
        var previousSelected = false
        payload.rows.forEachIndexed { index, item ->
            val selected = if (payload.range == MetricDetailRange.YEAR) {
                YearMonth.from(item.date) == YearMonth.from(payload.selectedDate)
            } else {
                item.date == payload.selectedDate
            }
            if (index > 0 && !selected && !previousSelected) line()
            addView(buildDailyRow(item, selected), params())
            previousSelected = selected
        }
    }

    private fun buildDailyRow(item: MetricDailyRow, selected: Boolean) = row().apply {
        minimumHeight = dp(46)
        isSelected = selected
        isFocusable = true
        background = ripple(if (selected) R.color.vb_teal_tint else R.color.vb_sheet, 10)
        setPadding(dp(2), 0, dp(2), 0)
        setOnClickListener { selectDate(item.date) }
        addView(row().apply {
            minimumWidth = dp(68)
            addView(label(item.datePrimary, 12f, R.color.vb_ink, bold = true))
            addView(label(item.dateSecondary, 12f, R.color.vb_ink3), LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                marginStart = dp(4)
            })
        })
        addView(VitaBridgeSegmentedBarView(this@VitaBridgeMetricDetailActivity).apply {
            setProgress(item.barFraction, item.accentColorRes)
        }, LinearLayout.LayoutParams(0, dp(5), 1f).apply {
            marginStart = dp(10)
            marginEnd = dp(10)
        })
        addView(valueWithUnit(item.valueText, item.unitText, 15f, 12f).apply {
            minimumWidth = dp(62)
            gravity = Gravity.END or Gravity.BOTTOM
        })
        val dotColor = when (item.goalState) {
            RowGoalState.OK -> R.color.vb_leaf
            RowGoalState.WARN -> R.color.vb_amber
            RowGoalState.NONE -> R.color.vb_sunk
        }
        addView(View(this@VitaBridgeMetricDetailActivity).apply {
            setBackgroundResource(R.drawable.vb_bg_dot)
            backgroundTintList = ColorStateList.valueOf(color(dotColor))
        }, LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginStart = dp(8) })
    }

    private fun addCard(target: LinearLayout, view: View, horizontal: Int, vertical: Int) {
        addCardPx(target, view, dp(horizontal), dp(vertical))
    }

    private fun addCardPx(target: LinearLayout, view: View, horizontalPx: Int, verticalPx: Int) {
        target.addView(VitaBridgeSurfaces.card(this, VitaBridgeSurfaces.Level.SURFACE).apply {
            setContentPadding(horizontalPx, verticalPx, horizontalPx, verticalPx)
            addView(view)
        })
    }

    private fun sectionHeader(title: String, span: String) = labelPair(title, span, 13f).apply {
        setPadding(dp(4), 0, dp(4), 0)
        ViewCompat.setAccessibilityHeading(getChildAt(0), true)
    }

    private fun labelPair(title: String, trailing: String, titleSize: Float) = row().apply {
        addView(label(title, titleSize, R.color.vb_ink2, bold = true), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        addView(label(trailing, 12f, R.color.vb_ink3))
    }

    private fun valueWithUnit(value: String, unit: String, valueSize: Float, unitSize: Float, gap: Int = 2, unitBottom: Int = 0) =
        row().apply {
            gravity = Gravity.BOTTOM
            addView(number(value, valueSize))
            if (unit.isNotEmpty()) {
                addView(label(unit, unitSize, R.color.vb_ink3).apply {
                    includeFontPadding = false
                    setPadding(0, 0, 0, dp(unitBottom))
                }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(gap) })
            }
        }

    private fun valueWithUnitPx(value: String, unit: String, valueSizePx: Float, unitSize: Float, gap: Int = 2, unitBottom: Int = 0) =
        row().apply {
            gravity = Gravity.BOTTOM
            addView(number(value, 0f).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_PX, valueSizePx)
            })
            if (unit.isNotEmpty()) {
                addView(label(unit, unitSize, R.color.vb_ink3).apply {
                    includeFontPadding = false
                    setPadding(0, 0, 0, dp(unitBottom))
                }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(gap) })
            }
        }

    private fun number(value: String, size: Float) = label(value, size, R.color.vb_ink).apply {
        typeface = numberFont
        includeFontPadding = false
    }

    private fun labelPx(value: CharSequence, sizePx: Float, colorRes: Int, bold: Boolean = false) = TextView(this).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_PX, sizePx)
        setTextColor(color(colorRes))
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun label(value: CharSequence, size: Float, colorRes: Int, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color(colorRes))
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun LinearLayout.line(top: Int = 0, bottom: Int = 0) {
        addView(VitaBridgeSurfaces.divider(this@VitaBridgeMetricDetailActivity, 0), params(top, bottom, dp(1)))
    }

    private fun LinearLayout.linePx(top: Int = 0, bottom: Int = 0) {
        addView(VitaBridgeSurfaces.divider(this@VitaBridgeMetricDetailActivity, 0), paramsPx(top, bottom, dp(1)))
    }

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun params(top: Int = 0, bottom: Int = 0, height: Int = WRAP_CONTENT) =
        paramsPx(dp(top), dp(bottom), height)

    private fun paramsPx(top: Int = 0, bottom: Int = 0, height: Int = WRAP_CONTENT) =
        LinearLayout.LayoutParams(MATCH_PARENT, height).apply {
            topMargin = top
            bottomMargin = bottom
        }

    private fun ripple(background: Int, radius: Int) =
        RippleDrawable(ColorStateList.valueOf(color(R.color.vb_teal_glow)), rounded(background, radius), null)

    private fun rounded(background: Int, radius: Int) = GradientDrawable().apply {
        setColor(color(background))
        cornerRadius = dp(radius).toFloat()
    }

    private fun dp(value: Int) = VitaBridgeUiMode.dp(this, value)
    private fun color(res: Int) = ContextCompat.getColor(this, res)
}

