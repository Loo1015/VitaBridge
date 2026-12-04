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
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.activities.charts.ActivityChartsActivity
import nodomain.freeyourgadget.gadgetbridge.devices.RealtimeHeartRateMode
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricDailyRow
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricDayDetail
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricDetailPayload
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricDetailRange
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricPeriodSummary
import nodomain.freeyourgadget.gadgetbridge.vitabridge.RowGoalState
import nodomain.freeyourgadget.gadgetbridge.vitabridge.HrDeadbandPreset
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeDeviceCapabilityRouter
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeMetricDetailRepository
import nodomain.freeyourgadget.gadgetbridge.vitabridge.getHrDeadbandPreset
import nodomain.freeyourgadget.gadgetbridge.vitabridge.setHrDeadbandPreset
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayCardId
import org.slf4j.LoggerFactory
import java.time.LocalDate
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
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
    private lateinit var cards: LinearLayout
    private lateinit var dateLabel: TextView
    private lateinit var nextDay: ImageButton
    private var loadJob: Job? = null
    private var rendered: MetricDetailPayload? = null
    private val numberFont by lazy {
        runCatching { ResourcesCompat.getFont(this, R.font.vb_num_bold) }.getOrNull()
    }
    private val repository = VitaBridgeMetricDetailRepository
    private var liveHrBinder: VitaBridgeLiveHrCardBinder? = null
    private val liveHrReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            val binder = liveHrBinder ?: return
            when (intent.action) {
                DeviceService.ACTION_REALTIME_SAMPLES -> {
                    val sample = intent.getSerializableExtra(DeviceService.EXTRA_REALTIME_SAMPLE)
                    if (sample is ActivitySample) {
                        val bpm = sample.heartRate
                        if (bpm > 0) binder.onHeartRateSample(bpm)
                    }
                }
                GBDevice.ACTION_DEVICE_CHANGED -> {
                    val device = intent.getParcelableExtra<GBDevice>(GBDevice.EXTRA_DEVICE)
                    if (device != null && device.state != GBDevice.State.CONNECTED && device.address == binder.device?.address) {
                        binder.hide()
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

        val nativeChartButton = VitaBridgePageScaffold.buildIconButton(this, R.drawable.ic_vb_chart, "高级图表") {
            openUpstreamCharts()
        }.apply {
            visibility = if (repository.upstreamRouteFor(cardId) == null) View.GONE else View.VISIBLE
        }
        val scaffold = VitaBridgePageScaffold.attach(this, repository.pageTitleFor(cardId), trailing = nativeChartButton)
        scaffold.content.addView(controlBar(), params(top = 0, bottom = 12))
        cards = column()
        scaffold.content.addView(cards, params())
        updateDateStepper()

        LocalBroadcastManager.getInstance(this).registerReceiver(refreshReceiver, IntentFilter().apply {
            addAction(GBApplication.ACTION_NEW_DATA)
            addAction(VitaBridgeHealthStore.ACTION_HEALTH_UPDATED)
        })
        LocalBroadcastManager.getInstance(this).registerReceiver(liveHrReceiver, IntentFilter().apply {
            addAction(DeviceService.ACTION_REALTIME_SAMPLES)
            addAction(GBDevice.ACTION_DEVICE_CHANGED)
        })
        reload()
    }

    override fun onResume() {
        super.onResume()
        updateDateStepper()
    }

    override fun onPause() {
        liveHrBinder?.onPause()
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
        super.onDestroy()
    }

    private fun controlBar() = row().apply {
        clipChildren = false
        clipToPadding = false
        val segmented = VitaBridgeSegmentedControl.build(
            this@VitaBridgeMetricDetailActivity, listOf("周", "月", "年"), range.ordinal,
            minSegmentHeightDp = 32, fillWidth = true,
        ) { index ->
            val selected = MetricDetailRange.entries[index]
            if (range != selected) {
                range = selected
                reload()
            }
        }
        // Each segment needs room for its one-character label on a 320dp screen.
        segmented.segments.forEach { it.setPadding(dp(4), 0, dp(4), 0) }
        addView(segmented.root, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })

        val stepper = row().apply {
            background = rounded(R.color.vb_sheet, 99)
            elevation = dp(2).toFloat()
            addView(dateArrow(R.drawable.ic_chevron_1, "前一天") {
                if (selectedDate > LocalDate.MIN) selectDate(selectedDate.minusDays(1))
            }, LinearLayout.LayoutParams(dp(34), MATCH_PARENT))
            dateLabel = label("", 12f, R.color.vb_ink, bold = true).apply {
                minWidth = dp(64)
                gravity = Gravity.CENTER
                maxLines = 1
            }
            addView(dateLabel, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
            nextDay = dateArrow(R.drawable.ic_chevron_1_right, "后一天") { selectDate(selectedDate.plusDays(1)) }
            addView(nextDay, LinearLayout.LayoutParams(dp(34), MATCH_PARENT))
        }
        addView(stepper, LinearLayout.LayoutParams(WRAP_CONTENT, dp(36)))

        val calendar = VitaBridgePageScaffold.buildIconButton(
            this@VitaBridgeMetricDetailActivity, R.drawable.ic_vb_cal, getString(R.string.vb_cd_show_calendar),
            visualSizeDp = 36, touchSizeDp = 44, iconSizeDp = 17,
        ) {
            VitaBridgeCalendarSheet.show(
                this@VitaBridgeMetricDetailActivity, lifecycleScope, selectedDate, VitaBridgeCalendarSheet.Mode.DAY,
            ) { picked -> selectDate(picked) }
        }
        addView(calendar, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = dp(4) })
    }

    private fun dateArrow(icon: Int, description: String, action: () -> Unit) = ImageButton(this).apply {
        contentDescription = description
        background = null
        VitaBridgeUiMode.applyRippleForeground(this, 99)
        scaleType = ImageView.ScaleType.CENTER_INSIDE
        setPadding(dp(10), dp(10), dp(10), dp(10))
        setImageResource(icon)
        setColorFilter(color(R.color.vb_ink2))
        setOnClickListener { action() }
    }

    private fun selectDate(date: LocalDate) {
        val clamped = minOf(date, LocalDate.now())
        if (selectedDate == clamped) return
        selectedDate = clamped
        updateDateStepper()
        reload()
    }

    private fun updateDateStepper() {
        val weekday = "一二三四五六日"[selectedDate.dayOfWeek.value - 1]
        dateLabel.text = "${selectedDate.monthValue}/${selectedDate.dayOfMonth} 周$weekday"
        nextDay.isEnabled = selectedDate < LocalDate.now()
        nextDay.alpha = if (nextDay.isEnabled) 1f else 0.28f
    }

    private fun reload(forceRefresh: Boolean = false) {
        loadJob?.cancel()
        val date = selectedDate
        val requestedRange = range
        val cached = repository.peekCached(cardId, date, requestedRange)
        val current = rendered?.takeIf { it.selectedDate == date && it.range == requestedRange }
        if (cached != null) {
            render(cached)
            if (!forceRefresh) return
        } else if (rendered == null) {
            showMessage(R.string.loading)
        }

        loadJob = lifecycleScope.launch {
            try {
                val payload = repository.load(this@VitaBridgeMetricDetailActivity, cardId, date, requestedRange, forceRefresh)
                ensureActive()
                render(payload)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (exception: Exception) {
                LOG.warn("Unable to load metric detail for {}", cardId, exception)
                if (cached == null && current == null) showMessage(R.string.statistics_load_failed)
            }
        }
    }

    private fun showMessage(message: Int) {
        rendered = null
        cards.removeAllViews()
        attachLiveHrCard()
        addCard(label(getText(message), 12f, R.color.vb_ink3), 16, 16)
    }

    /** Attaches the live HR strip at the top when viewing HR with a supported connected device. */
    private fun attachLiveHrCard() {
        liveHrBinder?.dispose()
        liveHrBinder = null
        if (cardId != TodayCardId.HR) return
        val device = VitaBridgeLiveHrCardBinder.selectDevice(GBApplication.app().deviceManager.devices) ?: return
        val mode = device.deviceCoordinator.getRealtimeHeartRateMode(device)
        if (mode == RealtimeHeartRateMode.UNSUPPORTED) return
        val binder = VitaBridgeLiveHrCardBinder(this)
        liveHrBinder = binder
        cards.addView(VitaBridgeSurfaces.card(this).apply {
            setContentPadding(dp(16), dp(16), dp(16), dp(16))
            addView(binder.view)
        }, 0)
        binder.bind(device, mode)
    }

    private fun render(payload: MetricDetailPayload) {
        rendered = payload
        cards.removeAllViews()
        attachLiveHrCard()
        val latestWithData = findLatestDayWithData(payload.selectedDate, payload.rows)
        addCard(buildDay(payload, latestWithData), 16, 16)
        cards.addView(sectionHeader(payload.periodSummary.sectionTitle, payload.periodSummary.spanLabel), params(14, 6))
        addCard(buildSummary(payload), 16, 16)
        cards.addView(sectionHeader(payload.rowsSectionTitle, "点某天查看"), params(14, 6))
        addCard(buildDailyRows(payload), 14, 6)
    }

    private fun buildSleepNaps(payload: MetricDetailPayload) = column().apply {
        val zone = ZoneId.systemDefault()
        val sameDay = DateTimeFormatter.ofPattern("HH:mm")
        val otherDay = DateTimeFormatter.ofPattern("M/d HH:mm")
        fun time(millis: Long): String {
            val dateTime = Instant.ofEpochMilli(millis).atZone(zone)
            return dateTime.format(if (dateTime.toLocalDate() == payload.selectedDate) sameDay else otherDay)
        }
        payload.sleepNaps.forEachIndexed { index, nap ->
            if (index > 0) line(top = 10, bottom = 10)
            addView(row().apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(column().apply {
                    addView(number("${time(nap.startMillis)}–${time(nap.endMillis)}", 16f))
                    nap.source?.let { addView(label(it, 12f, R.color.vb_ink3), params(top = 3)) }
                }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                val duration = if (nap.durationMinutes == 0) "< 1" else nap.durationMinutes.toString()
                addView(valueWithUnit(duration, "分钟", 17f, 12f, gap = 4, unitBottom = 1))
            })
        }
    }

    private fun buildDay(payload: MetricDetailPayload, latestWithData: LocalDate?) = column().apply {
        val detail = payload.dayDetail
        val date = if (detail.day == LocalDate.now()) "今天" else "${detail.day.monthValue} 月 ${detail.day.dayOfMonth} 日"
        val dayHeader = column().apply {
            addView(labelPair(detail.metricLabel, date, 12.5f))
            addView(row().apply {
                gravity = Gravity.BOTTOM
                addView(valueWithUnit(detail.heroValue, detail.heroUnit, 48f, 13f, gap = 5, unitBottom = 5),
                    LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                detail.deltaText?.let { delta ->
                    val ink = if (detail.deltaPositive) R.color.vb_leaf_ink else R.color.vb_amber_ink
                    val tint = if (detail.deltaPositive) R.color.vb_leaf_tint else R.color.vb_amber_tint
                    addView(label(delta, 12f, ink, bold = true).apply {
                        background = rounded(tint, 99)
                        setPadding(dp(9), dp(4), dp(9), dp(4))
                    }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        marginStart = dp(6)
                    })
                }
            }, params(top = 10))
            addView(VitaBridgeStatusLampView(this@VitaBridgeMetricDetailActivity).apply {
                setLamp(detail.lampKind, detail.lampText)
            }, params(top = 9))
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
        addView(VitaBridgeMetricMiniChartView(this@VitaBridgeMetricDetailActivity).apply {
            setChart(detail.miniChart)
        }, params(top = 12, height = dp(140)))

        if (payload.cardId == TodayCardId.SLEEP && payload.sleepNaps.isNotEmpty()) {
            line(top = 12, bottom = 10)
            addView(label("零星小睡", 12.5f, R.color.vb_ink2, bold = true))
            addView(buildSleepNaps(payload), params(top = 8))
        }

        if (cardId == TodayCardId.HR && detail.hasData) {
            val currentPreset = getHrDeadbandPreset(this@VitaBridgeMetricDetailActivity)
            val labels = HrDeadbandPreset.entries.map { it.label }
            addView(
                VitaBridgeSegmentedControl.build(
                    this@VitaBridgeMetricDetailActivity,
                    labels,
                    currentPreset.ordinal,
                    minSegmentHeightDp = 28,
                    fillWidth = false,
                ) { index ->
                    val selected = HrDeadbandPreset.entries[index]
                    setHrDeadbandPreset(this@VitaBridgeMetricDetailActivity, selected)
                    repository.invalidateCache()
                    reload(forceRefresh = true)
                }.root,
                params(top = 8),
            )
        }

        if (!detail.hasData && latestWithData != null) {
            addView(
                VitaBridgeButtons.rowCapsule(
                    this@VitaBridgeMetricDetailActivity,
                    "查看最近有数据日 (${latestWithData.monthValue}/${latestWithData.dayOfMonth})",
                    tone = VitaBridgeButtons.Tone.TONAL,
                    onClick = { selectDate(latestWithData) },
                ),
                params(top = 10),
            )
        }

        if (detail.stats.isNotEmpty()) {
            line(top = 13, bottom = 12)
            addView(row().apply {
                gravity = Gravity.TOP
                detail.stats.forEachIndexed { index, stat ->
                    addView(column().apply {
                        addView(number(stat.value, 17f))
                        addView(label(stat.label, 12f, R.color.vb_ink3))
                    }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                        if (index > 0) marginStart = dp(8)
                    })
                }
            }, params())
        }
    }

    private fun buildSummary(payload: MetricDetailPayload) = column().apply {
        val summary = payload.periodSummary
        if (payload.rows.size >= 2) {
            addView(VitaBridgePeriodTrendStripView(this@VitaBridgeMetricDetailActivity).apply {
                setRows(payload.rows, payload.selectedDate, payload.range, onSelectDate = { selectDate(it) })
            }, params(bottom = 10))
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

    private fun openUpstreamCharts() {
        val (tab, title) = repository.upstreamRouteFor(cardId) ?: return
        val device: GBDevice? = VitaBridgeDeviceCapabilityRouter.selectChartDevice(
            GBApplication.app().deviceManager.devices,
            cardId,
        ) { it.getDeviceCoordinator() }
        if (device == null) {
            VitaBridgeDialogs.showConfirm(
                this, title = null, message = getText(R.string.no_supported_devices_found),
                positiveLabel = getText(android.R.string.ok), negativeLabel = null,
            ) {}
            return
        }
        startActivity(Intent(this, ActivityChartsActivity::class.java).apply {
            putExtra(GBDevice.EXTRA_DEVICE, device)
            putExtra(ActivityChartsActivity.EXTRA_SINGLE_FRAGMENT_NAME, tab)
            putExtra(ActivityChartsActivity.EXTRA_ACTIONBAR_TITLE, getString(title))
            putExtra(ActivityChartsActivity.EXTRA_TIMESTAMP, selectedDate.atStartOfDay(ZoneId.systemDefault()).toEpochSecond().toInt())
        })
    }

    private fun addCard(view: View, horizontal: Int, vertical: Int) {
        cards.addView(VitaBridgeSurfaces.card(this, VitaBridgeSurfaces.Level.SURFACE).apply {
            setContentPadding(dp(horizontal), dp(vertical), dp(horizontal), dp(vertical))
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

    private fun number(value: String, size: Float) = label(value, size, R.color.vb_ink).apply {
        typeface = numberFont
        includeFontPadding = false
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

    private fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun params(top: Int = 0, bottom: Int = 0, height: Int = WRAP_CONTENT) =
        LinearLayout.LayoutParams(MATCH_PARENT, height).apply {
            topMargin = dp(top)
            bottomMargin = dp(bottom)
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

