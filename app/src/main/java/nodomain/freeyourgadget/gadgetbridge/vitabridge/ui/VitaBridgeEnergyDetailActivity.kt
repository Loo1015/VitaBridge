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

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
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
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeEnergyPeriodMath
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeEnergyPeriodMath.Day
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeCalorieEstimator
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBodyCalibration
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
 * Replaces the legacy single-device picker fallback when tapping [VitaBridgeDailyEnergyWidget].
 * Shows:
 * 1. Selected day's total expenditure + BMR / NEAT / Workout stacked bar.
 * 2. 7-day stacked column comparison (tap any bar to inspect that day).
 * 3. Transparent formula and multi-source deduplication note.
 * 4. Cycle through calendar week, month and year summaries through the selected date.
 */
class VitaBridgeEnergyDetailActivity : AppCompatActivity() {

    internal lateinit var dayContainer: LinearLayout
    internal lateinit var periodControlView: View
    internal lateinit var periodContainer: LinearLayout
    private var days: List<Day> = emptyList()
    private val dayCache = mutableMapOf<LocalDate, Day>()
    private var dayCacheCalibration: VitaBridgeBodyCalibration.StoredCalibration? = null
    private lateinit var periodEnd: LocalDate
    private var selectedDate: LocalDate? = null
    private var renderedHeroDate: LocalDate? = null
    private var renderedHeroTotal: Int = -1
    private var selectedIndex = 6
    private var tab = 0
    private var loadJob: Job? = null
    private val numFmt = NumberFormat.getIntegerInstance(Locale.US)
    private val mdFmt = DateTimeFormatter.ofPattern("M/d", Locale.US)

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)

        // Page skeleton (collapsing 20sp header + clipped scroll viewport) comes from the scaffold.
        val page = VitaBridgePageScaffold.attach(this, getString(R.string.vb_r2_dtl_energy_title)).content
        tab = savedInstanceState?.getInt(STATE_TAB)?.coerceIn(0, 3) ?: 0

        val targetEpochSec = intent.getIntExtra(EXTRA_TIMESTAMP_SEC, 0)
        val zone = ZoneId.systemDefault()
        val endDay = if (targetEpochSec > 0) {
            Instant.ofEpochSecond(targetEpochSec.toLong()).atZone(zone).toLocalDate()
        } else {
            LocalDate.now(zone)
        }

        val today = LocalDate.now(zone)
        val end = minOf(endDay, today)
        periodEnd = end
        selectedDate = end
        val dayLabel = getString(if (end == today) R.string.vb_r2_dtl_today else R.string.vb_r2_dtl_energy_day)
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        dayContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        periodControlView = VitaBridgeSegmentedControl.build(
            this, listOf(dayLabel) + vitaBridgePeriodLabels(this), tab,
            allowVerticalOnLargeFont = true, fillWidth = true,
        ) { index ->
            if (tab != index) {
                tab = index
                loadPeriod(end, zone)
            }
        }.root
        periodContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        page.addView(dayContainer, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ))
        page.addView(periodControlView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(14) })
        page.addView(periodContainer, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(12) })
        loadPeriod(end, zone)
    }

    override fun onResume() {
        super.onResume()
        if (dayCacheCalibration != VitaBridgeBodyCalibration.load(this)) {
            loadPeriod(periodEnd, ZoneId.systemDefault())
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(STATE_TAB, tab)
        super.onSaveInstanceState(outState)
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

    private fun loadPeriod(end: LocalDate, zone: ZoneId) {
        loadJob?.cancel()
        val calibration = VitaBridgeBodyCalibration.load(this)
        if (dayCacheCalibration != calibration) {
            dayCache.clear()
            dayCacheCalibration = calibration
        }
        val range = MetricDetailRange.entries.getOrNull(tab - 1)
        val start = range?.let { VitaBridgeEnergyPeriodMath.start(end, it) } ?: end.minusDays(6)
        val dates = generateSequence(start) { it.plusDays(1) }.takeWhile { it <= end }.toList()
        val heroDay = selectedDate ?: end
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
                if (range == null) {
                    selectedIndex = days.indexOfFirst { it.date == heroDay }.takeIf { it >= 0 } ?: days.lastIndex
                    renderSevenDayPanel()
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
            Day(date, estimate.restingKcal, estimate.neatKcal, estimate.workoutKcal,
                estimate.bmrMethod, hourlyBand.any { it > 0 } || dayWorkouts.isNotEmpty())
        }
    }

    private fun renderPeriod(range: MetricDetailRange) {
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
        val buckets = when (range) {
            MetricDetailRange.WEEK -> days.map { listOf(it) }
            MetricDetailRange.MONTH -> days.chunked(7)
            MetricDetailRange.YEAR -> days.groupBy { it.date.month }.values.toList()
        }
        val locale = resources.configuration.locales[0]
        card(getString(R.string.vb_r2_dtl_energy_trend_daily)) {
            for (bucket in buckets) {
                val label = when (range) {
                    MetricDetailRange.WEEK -> bucket.first().date.format(mdFmt)
                    MetricDetailRange.MONTH -> "${bucket.first().date.format(mdFmt)} – ${bucket.last().date.format(mdFmt)}"
                    MetricDetailRange.YEAR -> if (locale.language == "zh") {
                        "${bucket.first().date.monthValue} 月"
                    } else {
                        Month.of(bucket.first().date.monthValue).getDisplayName(TextStyle.SHORT, locale)
                    }
                }
                val average = requireNotNull(VitaBridgeEnergyPeriodMath.summarize(bucket)).averageKcal
                addPeriodRow(label, "${numFmt.format(average)} kcal")
            }
        }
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

        // 1. Selected day — W5 精读卡 (B1 VitaBridgeDetailCardView), pinned above period selector.
        val dayDelta = if (prev != null) selected.totalKcal - prev.totalKcal else null
        val detailCard = VitaBridgeDetailCardView(this).apply {
            val workoutPct = if (selected.totalKcal > 0) selected.workoutKcal * 100 / selected.totalKcal else 0
            setContent(
                label = getString(R.string.vb_r2_dtl_energy_day_total),
                meta = getString(R.string.vb_r2_dtl_energy_meta, selected.date.format(mdFmt)),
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
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        dayContainer.addView(detailCard)

        if (selected.totalKcal > 0) {
            val barTotalSafe = selected.totalKcal.toFloat()
            val barRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(10)
                ).apply { topMargin = dp(10) }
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
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, kcal / barTotalSafe)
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

    private fun renderSevenDayPanel() {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        periodContainer.removeAllViews()
        val selected = days.getOrNull(selectedIndex) ?: return
        ensureHeroDayCard(selected, dayCache[selected.date.minusDays(1)] ?: days.getOrNull(selectedIndex - 1))

        // 2. 7-Day Stacked Bar Chart Card
        val chartCard = makeCard(topMarginDp = 0)
        val chartBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        // W5 one-line conclusion above the 7-day bars
        val avgTotal = if (days.isNotEmpty()) days.sumOf { it.totalKcal } / days.size else 0
        val avgWorkout = if (days.isNotEmpty()) days.sumOf { it.workoutKcal } / days.size else 0
        chartBox.addView(VitaBridgeConclusionView(this).apply {
            setContent(
                avgText = getString(R.string.vb_r2_dtl_energy_7d_avg, numFmt.format(avgTotal)),
                changeText = getString(R.string.vb_r2_dtl_energy_7d_workout, numFmt.format(avgWorkout)),
                positive = true,
            )
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        chartBox.addView(
            TextView(this).apply {
                text = getString(R.string.vb_r2_dtl_energy_bars_hint)
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@VitaBridgeEnergyDetailActivity, R.color.vb_ink3))
                setPadding(0, 0, 0, dp(12))
            }
        )
        val maxTotal = (days.maxOfOrNull { it.totalKcal } ?: 2000).coerceAtLeast(1000)
        val barsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(140))
        }
        val maxBarPx = dp(104)
        days.forEachIndexed { idx, item ->
            val isSel = idx == selectedIndex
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
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                VitaBridgeUiMode.applyRippleForeground(this)
                setOnClickListener {
                    selectedIndex = idx
                    selectedDate = item.date
                    renderSevenDayPanel()
                }
            }
            val stack = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.BOTTOM
                alpha = if (isSel) 1f else 0.65f
                layoutParams = LinearLayout.LayoutParams(dp(22), ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            fun segH(v: Int): Int = ((v.toFloat() / maxTotal.toFloat()) * maxBarPx).toInt().coerceAtLeast(if (v > 0) dp(3) else 0)
            if (item.workoutKcal > 0) {
                stack.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, segH(item.workoutKcal))
                    setBackgroundColor(ContextCompat.getColor(this@VitaBridgeEnergyDetailActivity, R.color.vb_orange))
                })
            }
            if (item.neatKcal > 0) {
                stack.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, segH(item.neatKcal))
                    setBackgroundColor(ContextCompat.getColor(this@VitaBridgeEnergyDetailActivity, R.color.vb_teal))
                })
            }
            if (item.restingKcal > 0) {
                stack.addView(View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, segH(item.restingKcal))
                    setBackgroundColor(ContextCompat.getColor(this@VitaBridgeEnergyDetailActivity, R.color.vb_sky))
                })
            }
            col.addView(stack)
            col.addView(
                TextView(this).apply {
                    text = item.date.format(mdFmt)
                    textSize = 12f
                    setTypeface(null, if (isSel) Typeface.BOLD else Typeface.NORMAL)
                    setTextColor(
                        ContextCompat.getColor(
                            this@VitaBridgeEnergyDetailActivity,
                            if (isSel) R.color.vb_ink else R.color.vb_ink3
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

        // 3. Methodology & Data Source Card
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
        private const val STATE_TAB = "energy_tab"
        private const val EXTRA_TIMESTAMP_SEC = "extra_timestamp_sec"

        @JvmStatic
        fun createIntent(context: Context, timestampSec: Int = 0): Intent =
            Intent(context, VitaBridgeEnergyDetailActivity::class.java).apply {
                putExtra(EXTRA_TIMESTAMP_SEC, timestampSec)
            }
    }
}
