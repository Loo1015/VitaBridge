/*  Copyright (C) 2026 VitaBridge contributors

    This file is part of VitaBridge / Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.vitabridge.BmrMethod
import nodomain.freeyourgadget.gadgetbridge.vitabridge.MetricDetailRange
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBodyCalibration
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCalorieEstimator
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeEnergyPeriodMath
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeEnergyPeriodMath.Day
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeMetricDetailRepository
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWorkoutAssembler
import nodomain.freeyourgadget.gadgetbridge.widgets.DashboardQuery
import nodomain.freeyourgadget.gadgetbridge.widgets.WidgetDataScope
import nodomain.freeyourgadget.gadgetbridge.widgets.impl.CaloriesWidget
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.Month
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/**
 * Dedicated Template-A 2nd-level screen for VitaBridge Daily Energy Expenditure.
 *
 * Uses the exact same date-switching mental model as [VitaBridgeMetricDetailActivity]:
 * 1. Top date stepper bar (< M月d日 周X > + calendar picker) + swipeable hero card.
 * 2. Pinned selected-day detail card (BMR / NEAT / Workout stacked breakdown).
 * 3. Unified 3-segment period control (Week | Month | Year).
 * 4. Week: 7-day interactive stacked column chart + summary + methodology note.
 *    Month / Year: period total, stats, breakdown, clickable trend buckets + methodology note.
 */
class VitaBridgeEnergyDetailActivity : AppCompatActivity() {

    internal lateinit var dayContainer: LinearLayout
    internal lateinit var periodControlView: View
    internal lateinit var periodContainer: LinearLayout
    internal lateinit var dateStepper: VitaBridgeInlineDateStepper
    internal var periodControl: VitaBridgeSegmentedControl.Handle? = null
    private var days: List<Day> = emptyList()
    private val dayCache = mutableMapOf<LocalDate, Day>()
    private var dayCacheCalibration: VitaBridgeBodyCalibration.StoredCalibration? = null
    private lateinit var selectedDate: LocalDate
    private var renderedHeroDate: LocalDate? = null
    private var renderedHeroTotal: Int = -1
    private var range = MetricDetailRange.WEEK
    private var loadJob: Job? = null
    private var hasCompletedInitialResume = false
    private val numFmt = NumberFormat.getIntegerInstance(Locale.US)
    private val mdFmt = DateTimeFormatter.ofPattern("M/d", Locale.US)
    private val refreshReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            dayCache.clear()
            renderedHeroDate = null
            loadPeriod(ZoneId.systemDefault())
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)

        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val savedEpochDay = savedInstanceState?.getLong(EXTRA_DATE_EPOCH_DAY)
        val initialDay = if (savedEpochDay != null) {
            LocalDate.ofEpochDay(savedEpochDay.coerceIn(LocalDate.MIN.toEpochDay(), today.toEpochDay()))
        } else {
            val targetEpochSec = intent.getIntExtra(EXTRA_TIMESTAMP_SEC, 0)
            if (targetEpochSec > 0) {
                Instant.ofEpochSecond(targetEpochSec.toLong()).atZone(zone).toLocalDate()
            } else {
                today
            }
        }
        selectedDate = minOf(initialDay, today)

        val calendarBtn = VitaBridgePageScaffold.buildIconButton(
            this,
            R.drawable.ic_vb_cal,
            getString(R.string.vb_cd_show_calendar),
        ) {
            VitaBridgeCalendarSheet.show(
                this,
                lifecycleScope,
                selectedDate,
                VitaBridgeCalendarSheet.Mode.DAY,
            ) { picked -> selectDate(picked) }
        }
        val page = VitaBridgePageScaffold.attach(
            this,
            getString(R.string.vb_r2_dtl_energy_title),
            trailing = calendarBtn,
        ).content
        range = MetricDetailRange.entries.getOrNull(savedInstanceState?.getInt(STATE_RANGE) ?: 0)
            ?: MetricDetailRange.WEEK

        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        dateStepper = VitaBridgeInlineDateStepper(
            this,
            onPrevDay = { if (selectedDate > LocalDate.MIN) selectDate(selectedDate.minusDays(1)) },
            onNextDay = { selectDate(selectedDate.plusDays(1)) },
        )

        dayContainer = VitaBridgeSurfaces.cardColumn(this)
        val segmented = VitaBridgeSegmentedControl.build(
            this,
            vitaBridgePeriodLabels(this),
            range.ordinal,
            minSegmentHeightDp = 32,
            fillWidth = true,
        ) { index ->
            val next = MetricDetailRange.entries[index]
            if (range != next) {
                range = next
                loadPeriod(zone)
            }
        }
        segmented.segments.forEach { it.setPadding(dp(4), 0, dp(4), 0) }
        periodControl = segmented
        periodControlView = segmented.root
        periodContainer = VitaBridgeSurfaces.cardColumn(this)

        page.addView(dayContainer, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        page.addView(periodControlView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = dp(14)
        })
        page.addView(periodContainer, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = dp(12)
        })

        updateDateStepper()
        renderPlaceholderHeroCard()
        LocalBroadcastManager.getInstance(this).registerReceiver(
            refreshReceiver,
            IntentFilter().apply {
                addAction(GBApplication.ACTION_NEW_DATA)
                addAction(VitaBridgeHealthStore.ACTION_HEALTH_UPDATED)
            },
        )
        loadPeriod(zone)
    }

    override fun onResume() {
        super.onResume()
        updateDateStepper()
        val zone = ZoneId.systemDefault()
        val calibrationChanged = dayCacheCalibration != VitaBridgeBodyCalibration.load(this)
        if (calibrationChanged) {
            dayCache.clear()
            renderedHeroDate = null
            loadPeriod(zone)
        } else if (hasCompletedInitialResume) {
            dayCache.remove(LocalDate.now(zone))
            renderedHeroDate = null
            loadPeriod(zone)
        }
        hasCompletedInitialResume = true
    }

    override fun onDestroy() {
        LocalBroadcastManager.getInstance(this).unregisterReceiver(refreshReceiver)
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putLong(EXTRA_DATE_EPOCH_DAY, selectedDate.toEpochDay())
        outState.putInt(STATE_RANGE, range.ordinal)
        super.onSaveInstanceState(outState)
    }

    private fun renderPlaceholderHeroCard() {
        dayContainer.removeAllViews()
        dateStepper.detachFromParent()
        val card = VitaBridgeDetailCardView(this).apply {
            setContent(
                label = getString(R.string.vb_r2_dtl_energy_day_total),
                heroValue = "--",
                heroUnit = "kcal",
            )
            setMetaControl(dateStepper)
        }
        dayContainer.addView(card, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    private fun selectDate(date: LocalDate) {
        val zone = ZoneId.systemDefault()
        val clamped = minOf(date, LocalDate.now(zone))
        if (selectedDate == clamped) return
        selectedDate = clamped
        updateDateStepper()
        loadPeriod(zone)
    }

    private fun updateDateStepper() {
        dateStepper.bind(selectedDate, LocalDate.now())
    }

    private fun renderMessage(message: String) {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        periodContainer.removeAllViews()
        periodContainer.addView(
            TextView(this).apply {
                text = message
                textSize = 13f
                setTextColor(ContextCompat.getColor(this@VitaBridgeEnergyDetailActivity, R.color.vb_ink3))
                setPadding(dp(4), dp(24), dp(4), dp(24))
            }
        )
    }

    private fun loadPeriod(zone: ZoneId) {
        loadJob?.cancel()
        val calibration = VitaBridgeBodyCalibration.load(this)
        if (dayCacheCalibration != calibration) {
            dayCache.clear()
            dayCacheCalibration = calibration
        }
        val today = LocalDate.now(zone)
        val window = if (range == MetricDetailRange.WEEK) {
            VitaBridgeMetricDetailRepository.periodWindow(selectedDate, today, MetricDetailRange.WEEK)
        } else {
            VitaBridgeEnergyPeriodMath.start(selectedDate, range)..selectedDate
        }
        val dates = generateSequence(window.start) { it.plusDays(1) }
            .takeWhile { it <= window.endInclusive }
            .toList()
        val heroDay = selectedDate
        val needDates = (dates + listOf(heroDay, heroDay.minusDays(1))).distinct().sorted()
        val missing = needDates.filterNot(dayCache::containsKey)
        if (missing.isNotEmpty()) renderMessage(getString(R.string.vb_r2_dtl_energy_loading))
        loadJob = lifecycleScope.launch {
            try {
                if (missing.isNotEmpty()) {
                    val loaded = withContext(Dispatchers.IO) { readDays(missing, zone) }
                    dayCache.putAll(loaded.associateBy { it.date })
                }
                days = dates.map(dayCache::getValue)
                ensureHeroDayCard(dayCache[heroDay], dayCache[heroDay.minusDays(1)])
                if (range == MetricDetailRange.WEEK) {
                    renderWeekPanel()
                } else {
                    renderPeriod(range)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                renderMessage(getString(R.string.vb_r2_dtl_energy_error))
            }
        }
    }

    private suspend fun readDays(dates: List<LocalDate>, zone: ZoneId): List<Day> {
        debugPreviewDaysLoader?.invoke(dates, zone)?.let { return it }
        val ctx = applicationContext
        val today = LocalDate.now(zone)
        val allWorkouts = VitaBridgeWorkoutAssembler.loadUnifiedWorkouts(
            context = ctx,
            zoneId = zone,
            weekReferenceDate = dates.last(),
            dateRange = dates.first()..dates.last(),
            includeOverlappingStart = true,
        ).workouts
        val devices = GBApplication.app().deviceManager.devices
        return dates.map { date ->
            kotlin.coroutines.coroutineContext.ensureActive()
            val profile = VitaBridgeCalorieEstimator.loadUserProfileForDate(ctx, date, zone)
            val scope = WidgetDataScope(DashboardQuery.forDay(date), devices)
            val hourlyBand = CaloriesWidget.hourlyKcal(scope)
            val dayWorkouts = VitaBridgeWorkoutAssembler.workoutsOverlappingDay(allWorkouts, date, zone)
            val elapsedMinutes = if (date == today) {
                val now = LocalTime.now(zone)
                now.hour * 60 + now.minute
            } else {
                1440
            }
            val estimate = VitaBridgeCalorieEstimator.estimateDailyEnergy(
                date = date,
                profile = profile,
                elapsedMinutesOfDay = elapsedMinutes,
                hourlyBandActiveKcal = hourlyBand,
                dayWorkouts = dayWorkouts,
                zoneId = zone,
            )
            Day(
                date,
                estimate.restingKcal,
                estimate.neatKcal,
                estimate.workoutKcal,
                estimate.bmrMethod,
                hourlyBand.any { it > 0 } || dayWorkouts.isNotEmpty(),
            )
        }
    }

    private fun renderPeriod(currentRange: MetricDetailRange) {
        periodContainer.removeAllViews()
        val summary = VitaBridgeEnergyPeriodMath.summarize(days) ?: return
        val dp = { value: Int -> VitaBridgeUiMode.dp(this, value) }
        val dates = "${days.first().date.format(mdFmt)} – ${days.last().date.format(mdFmt)}"
        periodContainer.addView(VitaBridgeDetailCardView(this).apply {
            setContent(
                label = getString(R.string.vb_r2_dtl_energy_period_total),
                meta = dates,
                heroValue = numFmt.format(summary.totalKcal),
                heroUnit = "kcal",
            )
        })
        fun card(title: String, rows: LinearLayout.() -> Unit) {
            periodContainer.addView(makeCard(topMarginDp = 12).apply {
                addView(LinearLayout(this@VitaBridgeEnergyDetailActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(16), dp(10), dp(16), dp(10))
                    addView(TextView(context).apply {
                        text = title
                        textSize = 14f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
                        setPadding(0, dp(4), 0, dp(4))
                    })
                    rows()
                })
            })
        }
        card(getString(R.string.vb_r2_dtl_energy_period_stats)) {
            addPeriodRow(getString(R.string.vb_r2_dtl_energy_avg_daily), "${numFmt.format(summary.averageKcal)} kcal")
            addPeriodRow(
                getString(R.string.vb_r2_dtl_energy_high_date, summary.highest.date.format(mdFmt)),
                "${numFmt.format(summary.highest.totalKcal)} kcal",
            )
            addPeriodRow(
                getString(R.string.vb_r2_dtl_energy_low_date, summary.lowest.date.format(mdFmt)),
                "${numFmt.format(summary.lowest.totalKcal)} kcal",
            )
            addPeriodRow(
                getString(R.string.vb_r2_dtl_energy_covered_days),
                getString(R.string.vb_r2_dtl_energy_covered_val, summary.coveredDays, days.size),
            )
        }
        card(getString(R.string.vb_r2_dtl_energy_breakdown)) {
            addPeriodRow(getString(R.string.vb_r2_dtl_energy_bmr), "${numFmt.format(summary.restingKcal)} kcal")
            addPeriodRow(getString(R.string.vb_r2_dtl_energy_neat), "${numFmt.format(summary.neatKcal)} kcal")
            addPeriodRow(getString(R.string.vb_r2_dtl_energy_workout), "${numFmt.format(summary.workoutKcal)} kcal")
        }
        val buckets = when (currentRange) {
            MetricDetailRange.WEEK -> days.map { listOf(it) }
            MetricDetailRange.MONTH -> days.chunked(7)
            MetricDetailRange.YEAR -> days.groupBy { it.date.month }.values.toList()
        }
        val locale = resources.configuration.locales[0]
        card(getString(R.string.vb_r2_dtl_energy_trend_daily)) {
            for (bucket in buckets) {
                val label = when (currentRange) {
                    MetricDetailRange.WEEK -> bucket.first().date.format(mdFmt)
                    MetricDetailRange.MONTH -> "${bucket.first().date.format(mdFmt)} – ${bucket.last().date.format(mdFmt)}"
                    MetricDetailRange.YEAR -> if (locale.language == "zh") {
                        "${bucket.first().date.monthValue} 月"
                    } else {
                        Month.of(bucket.first().date.monthValue).getDisplayName(TextStyle.SHORT, locale)
                    }
                }
                val average = requireNotNull(VitaBridgeEnergyPeriodMath.summarize(bucket)).averageKcal
                val rowIdx = childCount
                addPeriodRow(label, "${numFmt.format(average)} kcal")
                getChildAt(rowIdx)?.apply {
                    isClickable = true
                    isFocusable = true
                    VitaBridgeUiMode.applyRippleForeground(this, 8)
                    setOnClickListener { selectDate(bucket.last().date) }
                }
            }
        }
        dayCache[selectedDate]?.let { addMethodologyCard(it) }
    }

    private fun ensureHeroDayCard(selected: Day?, prev: Day?) {
        if (selected == null) return
        if (renderedHeroDate == selected.date && renderedHeroTotal == selected.totalKcal && dayContainer.childCount > 0) {
            return
        }
        renderedHeroDate = selected.date
        renderedHeroTotal = selected.totalKcal
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        dayContainer.removeAllViews()
        dateStepper.detachFromParent()
        dateStepper.bind(selected.date, LocalDate.now())

        val dayDelta = if (prev != null) selected.totalKcal - prev.totalKcal else null
        val detailCard = VitaBridgeDetailCardView(this).apply {
            val workoutPct = if (selected.totalKcal > 0) selected.workoutKcal * 100 / selected.totalKcal else 0
            setContent(
                label = getString(R.string.vb_r2_dtl_energy_day_total),
                heroValue = numFmt.format(selected.totalKcal),
                heroUnit = "kcal",
                deltaText = dayDelta?.let {
                    getString(
                        R.string.vb_r2_dtl_energy_delta_prev,
                        if (it <= 0) "↓" else "↑",
                        numFmt.format(kotlin.math.abs(it)),
                    )
                },
                deltaPositive = dayDelta == null || dayDelta >= 0,
                lampState = VitaBridgeStatusLampView.Kind.ACTIVE to getString(
                    R.string.vb_r2_dtl_energy_workout_lamp,
                    numFmt.format(selected.workoutKcal),
                    workoutPct,
                ),
                stats = listOf(
                    VitaBridgeDetailCardView.Stat(numFmt.format(selected.restingKcal), getString(R.string.vb_r2_dtl_energy_stat_bmr)),
                    VitaBridgeDetailCardView.Stat(numFmt.format(selected.neatKcal), getString(R.string.vb_r2_dtl_energy_stat_neat)),
                    VitaBridgeDetailCardView.Stat(numFmt.format(selected.workoutKcal), getString(R.string.vb_r2_dtl_energy_stat_workout)),
                    VitaBridgeDetailCardView.Stat(
                        if (selected.totalKcal > 0) "${selected.restingKcal * 100 / selected.totalKcal}%" else "--",
                        getString(R.string.vb_r2_dtl_energy_stat_bmr_pct),
                    ),
                ),
            )
            setMetaControl(dateStepper)
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        }
        var downX = 0f
        var downY = 0f
        detailCard.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    true
                }
                MotionEvent.ACTION_UP -> {
                    val touchSlop = ViewConfiguration.get(this@VitaBridgeEnergyDetailActivity).scaledTouchSlop.toFloat()
                    val targetDate = VitaBridgeMetricDetailActivity.resolveSwipeDayStep(
                        event.x - downX,
                        event.y - downY,
                        touchSlop,
                        selectedDate,
                        LocalDate.now(),
                    )
                    if (targetDate != null) selectDate(targetDate)
                    false
                }
                else -> false
            }
        }
        dayContainer.addView(detailCard)

        if (selected.totalKcal > 0) {
            val barTotalSafe = selected.totalKcal.toFloat()
            val barRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(10)).apply {
                    topMargin = dp(10)
                }
                background = GradientDrawable().apply {
                    cornerRadius = dp(5).toFloat()
                    setColor(ContextCompat.getColor(this@VitaBridgeEnergyDetailActivity, R.color.vb_sunk))
                }
                clipToOutline = true
            }
            fun addBarSeg(kcal: Int, colorRes: Int) {
                if (kcal <= 0) return
                barRow.addView(
                    View(this).apply {
                        layoutParams = LinearLayout.LayoutParams(0, MATCH_PARENT, kcal / barTotalSafe)
                        setBackgroundColor(ContextCompat.getColor(this@VitaBridgeEnergyDetailActivity, colorRes))
                    }
                )
            }
            addBarSeg(selected.restingKcal, R.color.vb_sky)
            addBarSeg(selected.neatKcal, R.color.vb_teal)
            addBarSeg(selected.workoutKcal, R.color.vb_orange)
            dayContainer.addView(barRow)
        }
    }

    private fun renderWeekPanel() {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        periodContainer.removeAllViews()
        val selected = dayCache[selectedDate] ?: days.lastOrNull() ?: return
        ensureHeroDayCard(selected, dayCache[selected.date.minusDays(1)])

        // 1. 7-Day Interactive Stacked Bar Chart Card (compact height)
        val chartCard = makeCard(topMarginDp = 0)
        val chartBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val avgTotal = if (days.isNotEmpty()) days.sumOf { it.totalKcal } / days.size else 0
        val avgWorkout = if (days.isNotEmpty()) days.sumOf { it.workoutKcal } / days.size else 0
        chartBox.addView(VitaBridgeConclusionView(this).apply {
            setContent(
                avgText = getString(R.string.vb_r2_dtl_energy_7d_avg, numFmt.format(avgTotal)),
                changeText = getString(R.string.vb_r2_dtl_energy_7d_workout, numFmt.format(avgWorkout)),
                positive = true,
            )
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        })
        chartBox.addView(
            TextView(this).apply {
                text = getString(R.string.vb_r2_dtl_energy_bars_hint)
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@VitaBridgeEnergyDetailActivity, R.color.vb_ink3))
                setPadding(0, 0, 0, dp(10))
            }
        )
        val maxTotal = (days.maxOfOrNull { it.totalKcal } ?: 2000).coerceAtLeast(1000)
        val barsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        }
        val maxBarPx = dp(80)
        val stackContainerPx = dp(86)
        days.forEach { item ->
            val isSel = item.date == selectedDate
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                isClickable = true
                isFocusable = true
                isSelected = isSel
                contentDescription = getString(
                    if (isSel) R.string.vb_r2_dtl_energy_bar_cd_selected else R.string.vb_r2_dtl_energy_bar_cd,
                    item.date.format(mdFmt),
                    numFmt.format(item.totalKcal),
                )
                layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
                VitaBridgeUiMode.applyRippleForeground(this)
                setOnClickListener { selectDate(item.date) }
            }
            val stackHolder = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(22), stackContainerPx)
            }
            val stack = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.BOTTOM
                alpha = if (isSel) 1f else 0.65f
                layoutParams = FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM)
            }
            fun segH(v: Int): Int = ((v.toFloat() / maxTotal.toFloat()) * maxBarPx).toInt().coerceAtLeast(if (v > 0) dp(3) else 0)
            if (item.workoutKcal > 0) {
                stack.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, segH(item.workoutKcal))
                    setBackgroundColor(ContextCompat.getColor(this@VitaBridgeEnergyDetailActivity, R.color.vb_orange))
                })
            }
            if (item.neatKcal > 0) {
                stack.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, segH(item.neatKcal))
                    setBackgroundColor(ContextCompat.getColor(this@VitaBridgeEnergyDetailActivity, R.color.vb_teal))
                })
            }
            if (item.restingKcal > 0) {
                stack.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, segH(item.restingKcal))
                    setBackgroundColor(ContextCompat.getColor(this@VitaBridgeEnergyDetailActivity, R.color.vb_sky))
                })
            }
            stackHolder.addView(stack)
            col.addView(stackHolder)
            col.addView(
                TextView(this).apply {
                    text = item.date.format(mdFmt)
                    textSize = 12f
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setTypeface(null, if (isSel) Typeface.BOLD else Typeface.NORMAL)
                    setTextColor(
                        ContextCompat.getColor(
                            this@VitaBridgeEnergyDetailActivity,
                            if (isSel) R.color.vb_ink else R.color.vb_ink3,
                        )
                    )
                    setPadding(0, dp(6), 0, 0)
                }
            )
            barsRow.addView(col)
        }
        chartBox.addView(barsRow)
        chartCard.addView(chartBox)
        periodContainer.addView(chartCard)

        // 2. Week summary & breakdown card
        VitaBridgeEnergyPeriodMath.summarize(days)?.let { summary ->
            periodContainer.addView(makeCard(topMarginDp = 12).apply {
                addView(LinearLayout(this@VitaBridgeEnergyDetailActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(16), dp(10), dp(16), dp(10))
                    addView(TextView(context).apply {
                        text = getString(R.string.vb_r2_dtl_energy_period_stats)
                        textSize = 14f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
                        setPadding(0, dp(4), 0, dp(4))
                    })
                    addPeriodRow(
                        getString(R.string.vb_r2_dtl_energy_period_total),
                        "${numFmt.format(summary.totalKcal)} kcal",
                    )
                    addPeriodRow(
                        getString(R.string.vb_r2_dtl_energy_high_date, summary.highest.date.format(mdFmt)),
                        "${numFmt.format(summary.highest.totalKcal)} kcal",
                    )
                    addPeriodRow(
                        getString(R.string.vb_r2_dtl_energy_low_date, summary.lowest.date.format(mdFmt)),
                        "${numFmt.format(summary.lowest.totalKcal)} kcal",
                    )
                    addPeriodRow(
                        getString(R.string.vb_r2_dtl_energy_covered_days),
                        getString(R.string.vb_r2_dtl_energy_covered_val, summary.coveredDays, days.size),
                    )
                })
            })
        }

        // 3. Methodology & Data Source Card
        addMethodologyCard(selected)
    }

    private fun addMethodologyCard(selected: Day) {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val infoCard = makeCard(topMarginDp = 12)
        val infoBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        val bmrName = getString(
            if (selected.bmrMethod == BmrMethod.KATCH_MCARDLE) R.string.vb_r2_dtl_energy_bmr_katch
            else R.string.vb_r2_dtl_energy_bmr_mifflin,
        )
        infoBox.addView(
            TextView(this).apply {
                text = getString(R.string.vb_r2_dtl_energy_methodology_title)
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@VitaBridgeEnergyDetailActivity, R.color.vb_ink))
            }
        )
        infoBox.addView(
            TextView(this).apply {
                text = getString(R.string.vb_r2_dtl_energy_methodology_body, bmrName)
                textSize = 12.5f
                setLineSpacing(dp(3).toFloat(), 1f)
                setTextColor(ContextCompat.getColor(this@VitaBridgeEnergyDetailActivity, R.color.vb_ink2))
                setPadding(0, dp(6), 0, 0)
            }
        )
        infoCard.addView(infoBox)
        periodContainer.addView(infoCard)
    }

    private fun makeCard(topMarginDp: Int = 0): MaterialCardView =
        VitaBridgeSurfaces.card(this, VitaBridgeSurfaces.Level.SURFACE, topMarginDp = topMarginDp)

    companion object {
        private const val STATE_RANGE = "energy_range"
        private const val EXTRA_DATE_EPOCH_DAY = "extra_date_epoch_day"
        private const val EXTRA_TIMESTAMP_SEC = "extra_timestamp_sec"

        /** Optional debug-only preview days provider; always null in release builds. */
        @Volatile
        internal var debugPreviewDaysLoader: ((List<LocalDate>, ZoneId) -> List<Day>?)? = null

        @JvmStatic
        fun createIntent(context: Context, timestampSec: Int = 0): Intent =
            Intent(context, VitaBridgeEnergyDetailActivity::class.java).apply {
                putExtra(EXTRA_TIMESTAMP_SEC, timestampSec)
            }
    }
}
