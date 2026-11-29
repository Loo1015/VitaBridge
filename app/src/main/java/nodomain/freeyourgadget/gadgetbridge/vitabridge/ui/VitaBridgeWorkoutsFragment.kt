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
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.google.android.material.card.MaterialCardView
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.launch
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.workouts.WorkoutDetailsActivity
import nodomain.freeyourgadget.gadgetbridge.databinding.FragmentVbWorkoutsBinding
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectWorkoutSync
import nodomain.freeyourgadget.gadgetbridge.vitabridge.AssembledWorkoutsResult
import nodomain.freeyourgadget.gadgetbridge.vitabridge.UnifiedWorkout
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWorkoutAssembler
import nodomain.freeyourgadget.gadgetbridge.vitabridge.WeeklyWorkoutStats
import nodomain.freeyourgadget.gadgetbridge.vitabridge.WorkoutCategory
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * VitaBridge Tab 2 ("运动"):
 * - Compact weekly overview card with 4 tabular metrics + 7-day Mon-Sun color-coded bars (no filter pills row)
 * - Reverse-chronological day-grouped single workout cards rendering strictly Health Connect standard fields
 *   and dynamic dataOrigin source badges (+ time-window band HR correlation)
 */
class VitaBridgeWorkoutsFragment : Fragment(), VitaBridgeScrollableTab {
    private var _binding: FragmentVbWorkoutsBinding? = null
    private val binding get() = _binding!!

    private var selectedCategory: WorkoutCategory? = null
    private var weekReferenceDate: LocalDate = LocalDate.now()
    private var lastResult: AssembledWorkoutsResult? = null
    private var receiverRegistered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            reloadData(silent = true)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val binding = FragmentVbWorkoutsBinding.inflate(inflater, container, false)
        _binding = binding

        VitaBridgeUiMode.applySystemTopPadding(binding.vbWorkoutsContent, extraTopDp = 8)

        binding.vbWorkoutsBtnCalendar.setOnClickListener { openWeekPicker() }
        binding.vbWorkoutsBtnFilter.setOnClickListener { openFilterDialog() }

        val filter = IntentFilter().apply {
            addAction(GBApplication.ACTION_NEW_DATA)
            addAction(HealthConnectWorkoutSync.ACTION_STATE_CHANGED)
        }
        LocalBroadcastManager.getInstance(requireContext()).registerReceiver(receiver, filter)
        receiverRegistered = true

        reloadData(silent = false)
        return binding.root
    }

    override fun onResume() {
        super.onResume()
        reloadData(silent = true)
    }

    override fun onDestroyView() {
        if (receiverRegistered) {
            LocalBroadcastManager.getInstance(requireContext()).unregisterReceiver(receiver)
            receiverRegistered = false
        }
        _binding = null
        super.onDestroyView()
    }

    override fun onVitaBridgeTabReselected() {
        _binding?.vbWorkoutsScroll?.smoothScrollTo(0, 0)
    }

    private fun reloadData(silent: Boolean) {
        val ctx = context ?: return
        if (!silent) {
            _binding?.vbWorkoutsProgress?.isVisible = true
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val result = VitaBridgeWorkoutAssembler.loadUnifiedWorkouts(
                context = ctx,
                lookbackDays = 45,
                weekReferenceDate = weekReferenceDate
            )
            lastResult = result
            _binding?.vbWorkoutsProgress?.isVisible = false
            render(result)
        }
    }

    private fun render(result: AssembledWorkoutsResult) {
        val binding = _binding ?: return
        val ctx = context ?: return

        renderWeeklySummary(result.weeklyStats)

        val filtered = result.workouts.filter { w ->
            selectedCategory == null || w.category == selectedCategory
        }

        binding.vbWorkoutsFilterIcon.setColorFilter(
            ContextCompat.getColor(
                ctx,
                if (selectedCategory != null) R.color.vb_teal_ink else R.color.vb_ink
            )
        )

        val container = binding.vbWorkoutsListContainer
        container.removeAllViews()

        if (filtered.isEmpty()) {
            binding.vbWorkoutsEmpty.isVisible = true
            return
        }
        binding.vbWorkoutsEmpty.isVisible = false

        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val grouped = filtered.groupBy {
            Instant.ofEpochMilli(it.startTimeMs).atZone(zone).toLocalDate()
        }

        var firstGroup = true
        for ((date, items) in grouped) {
            container.addView(buildDayHeader(ctx, date, today, firstGroup))
            firstGroup = false
            for (workout in items) {
                container.addView(buildWorkoutCard(ctx, workout, zone))
            }
        }
    }

    private fun renderWeeklySummary(stats: WeeklyWorkoutStats) {
        val binding = _binding ?: return
        val ctx = context ?: return
        val numFmt = NumberFormat.getIntegerInstance(Locale.US)

        val rangeStr = if (stats.weekStart.monthValue == stats.weekEnd.monthValue) {
            "${stats.weekStart.monthValue}月${stats.weekStart.dayOfMonth}日 – ${stats.weekEnd.dayOfMonth}日"
        } else {
            "${stats.weekStart.monthValue}月${stats.weekStart.dayOfMonth}日 – ${stats.weekEnd.monthValue}月${stats.weekEnd.dayOfMonth}日"
        }
        binding.vbWorkoutsWeekLabel.text = getString(R.string.vb_workouts_week_range, rangeStr)

        binding.vbWkStatCount.text = buildValueWithUnit(ctx, stats.sessionCount.toString(), " 次")
        val hrs = stats.totalMinutes / 60
        val mins = stats.totalMinutes % 60
        binding.vbWkStatDuration.text = String.format(Locale.US, "%d:%02d", hrs, mins)
        binding.vbWkStatKcal.text = buildValueWithUnit(ctx, numFmt.format(stats.totalCaloriesKcal), " kcal")
        binding.vbWkStatDist.text = buildValueWithUnit(ctx, String.format(Locale.US, "%.1f", stats.totalDistanceKm), " km")

        // 7-day Mon-Sun color-coded vertical bar strip
        val barsRow = binding.vbWkBarsRow
        barsRow.removeAllViews()
        val maxMins = max(30, stats.dailyBars.maxOfOrNull { it.durationMinutes } ?: 60)
        val today = LocalDate.now()
        val barTrackH = VitaBridgeUiMode.dp(ctx, 28)
        val barW = VitaBridgeUiMode.dp(ctx, 18)

        for (dayBar in stats.dailyBars) {
            val isToday = dayBar.date == today
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }

            val track = FrameLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(barW, barTrackH)
                setBackgroundResource(R.drawable.vb_bg_pill_sunk)
                background?.mutate()?.let { bg ->
                    (bg as? android.graphics.drawable.GradientDrawable)?.cornerRadius = VitaBridgeUiMode.dp(ctx, 5).toFloat()
                }
            }

            if (dayBar.durationMinutes > 0) {
                val fillH = ((dayBar.durationMinutes.toFloat() / maxMins.toFloat()) * barTrackH)
                    .roundToInt()
                    .coerceIn(VitaBridgeUiMode.dp(ctx, 8), barTrackH)
                val fill = View(ctx).apply {
                    layoutParams = FrameLayout.LayoutParams(barW, fillH, Gravity.BOTTOM)
                    val drawable = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = VitaBridgeUiMode.dp(ctx, 5).toFloat()
                        setColor(ContextCompat.getColor(ctx, categoryAccentColor(dayBar.dominantCategory)))
                    }
                    background = drawable
                }
                track.addView(fill)
            }

            val label = TextView(ctx).apply {
                text = VitaBridgeTodayFragment.weekdayShort(dayBar.dayOfWeek)
                textSize = 11f
                setPadding(0, VitaBridgeUiMode.dp(ctx, 5), 0, 0)
                setTextColor(ContextCompat.getColor(ctx, if (isToday) R.color.vb_ink else R.color.vb_ink3))
                setTypeface(null, if (isToday) Typeface.BOLD else Typeface.NORMAL)
            }

            col.addView(track)
            col.addView(label)
            barsRow.addView(col)
        }
    }

    private fun buildDayHeader(ctx: Context, date: LocalDate, today: LocalDate, isFirst: Boolean): View {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = VitaBridgeUiMode.dp(ctx, if (isFirst) 0 else 16)
                bottomMargin = VitaBridgeUiMode.dp(ctx, 8)
            }
        }
        val wd = VitaBridgeTodayFragment.weekdayShort(date.dayOfWeek)
        val text = if (date == today) {
            "今天 · 周$wd"
        } else {
            "周$wd · ${date.monthValue}月${date.dayOfMonth}日"
        }
        val tv = TextView(ctx).apply {
            this.text = text
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
        }
        val line = View(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(0, VitaBridgeUiMode.dp(ctx, 1), 1f).apply {
                marginStart = VitaBridgeUiMode.dp(ctx, 10)
            }
            setBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_hair))
        }
        row.addView(tv)
        row.addView(line)
        return row
    }

    private fun buildWorkoutCard(ctx: Context, workout: UnifiedWorkout, zone: ZoneId): View {
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        val numTypeface = ResourcesCompat.getFont(ctx, R.font.vb_num)

        val card = MaterialCardView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }
            radius = dp(22).toFloat()
            cardElevation = dp(2).toFloat()
            setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_sheet))
            strokeWidth = 0
            isClickable = true
            isFocusable = true
            setOnClickListener { openWorkoutDetail(workout) }
        }

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }

        // Top row: category squircle + title & time + right badge/chevron
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val tile = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = dp(13).toFloat()
                setColor(ContextCompat.getColor(ctx, categoryTintColor(workout.category)))
            }
        }
        tile.addView(
            ImageView(ctx).apply {
                layoutParams = FrameLayout.LayoutParams(dp(21), dp(21), Gravity.CENTER)
                setImageResource(categoryIconRes(workout.category))
                setColorFilter(ContextCompat.getColor(ctx, categoryAccentColor(workout.category)))
            }
        )

        val titleCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(12)
            }
        }
        titleCol.addView(
            TextView(ctx).apply {
                text = workout.title
                textSize = 16f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
            }
        )
        val startStr = TIME_FMT.format(Instant.ofEpochMilli(workout.startTimeMs).atZone(zone))
        val endStr = TIME_FMT.format(Instant.ofEpochMilli(workout.endTimeMs).atZone(zone))
        val subText = if (workout.isLocalDb) {
            "${workout.sourceLabel} · $startStr – $endStr"
        } else {
            "$startStr – $endStr · ${workout.durationMinutes} 分钟"
        }
        titleCol.addView(
            TextView(ctx).apply {
                text = subText
                textSize = 12.5f
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                setPadding(0, dp(2), 0, 0)
            }
        )

        header.addView(tile)
        header.addView(titleCol)

        when {
            workout.mergedSourceCount > 1 -> {
                header.addView(
                    TextView(ctx).apply {
                        text = getString(R.string.vb_workouts_merged, workout.mergedSourceCount)
                        textSize = 11f
                        gravity = Gravity.CENTER
                        includeFontPadding = false
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                        setBackgroundResource(R.drawable.vb_bg_pill_sunk)
                        setPadding(dp(10), dp(5), dp(10), dp(5))
                    }
                )
            }
            !workout.isLocalDb && !workout.hrLinkedByTimeWindow -> {
                header.addView(
                    buildSourcePlate(
                        ctx,
                        R.drawable.ic_vb_cloud,
                        getString(R.string.vb_workouts_from_source, workout.sourceLabel),
                        R.color.vb_cloud,
                        R.drawable.vb_bg_pill_cloud_tint
                    )
                )
            }
            else -> {
                header.addView(
                    ImageView(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(16), dp(16))
                        setImageResource(R.drawable.ic_vb_chev)
                        setColorFilter(ContextCompat.getColor(ctx, R.color.vb_ink4))
                    }
                )
            }
        }
        root.addView(header)

        // Source plates + pure HC HR curve when external workout has linked band HR or HR curve
        if (workout.hrLinkedByTimeWindow || workout.hrSeries.size >= 4) {
            if (!workout.isLocalDb) {
                val platesRow = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(10) }
                }
                platesRow.addView(
                    buildSourcePlate(
                        ctx,
                        R.drawable.ic_vb_cloud,
                        getString(R.string.vb_workouts_from_source, workout.sourceLabel),
                        R.color.vb_cloud,
                        R.drawable.vb_bg_pill_cloud_tint
                    )
                )
                if (workout.hrSourceLabel != null) {
                    platesRow.addView(
                        ImageView(ctx).apply {
                            layoutParams = LinearLayout.LayoutParams(dp(15), dp(15)).apply {
                                marginStart = dp(6)
                                marginEnd = dp(6)
                            }
                            setImageResource(R.drawable.ic_vb_link)
                            setColorFilter(ContextCompat.getColor(ctx, R.color.vb_ink3))
                        }
                    )
                    platesRow.addView(
                        buildSourcePlate(
                            ctx,
                            R.drawable.ic_vb_tab_devices,
                            getString(R.string.vb_workouts_hr_source, workout.hrSourceLabel),
                            R.color.vb_teal_ink,
                            R.drawable.vb_bg_pill_teal_tint
                        )
                    )
                }
                root.addView(platesRow)
            }

            // Pure HC Heart Rate curve header + sparkline (zero private exercise/rep labels)
            val hrHeader = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(12) }
            }
            hrHeader.addView(
                TextView(ctx).apply {
                    text = getString(R.string.vb_workouts_hr_curve)
                    textSize = 11f
                    setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
            )
            val hrSummary = SpannableStringBuilder()
            workout.avgHeartRate?.let {
                hrSummary.append("平均 ")
                val s = hrSummary.length
                hrSummary.append(it.toString())
                hrSummary.setSpan(ForegroundColorSpan(ContextCompat.getColor(ctx, R.color.vb_ink)), s, hrSummary.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            workout.maxHeartRate?.let {
                hrSummary.append("   最高 ")
                val s = hrSummary.length
                hrSummary.append(it.toString())
                hrSummary.setSpan(ForegroundColorSpan(ContextCompat.getColor(ctx, R.color.vb_orange)), s, hrSummary.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            if (hrSummary.isNotEmpty()) hrSummary.append(" bpm")
            hrHeader.addView(
                TextView(ctx).apply {
                    text = hrSummary
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                }
            )
            root.addView(hrHeader)

            if (workout.hrSeries.size >= 2) {
                root.addView(
                    VitaBridgeHrCurveView(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)).apply {
                            topMargin = dp(4)
                        }
                        setSamples(workout.hrSeries)
                    }
                )
            }

            root.addView(
                View(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                        topMargin = dp(10)
                        bottomMargin = dp(8)
                    }
                    setBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_hair))
                }
            )

            val footer = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val kcalStr = workout.activeCaloriesKcal?.let { "活动消耗 $it kcal" } ?: "时长 ${workout.durationMinutes} 分钟"
            footer.addView(
                TextView(ctx).apply {
                    text = kcalStr
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
            )
            if (workout.hrLinkedByTimeWindow) {
                footer.addView(
                    TextView(ctx).apply {
                        text = getString(R.string.vb_workouts_hr_linked)
                        textSize = 11f
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_teal_ink))
                    }
                )
            }
            root.addView(footer)
        } else {
            // Standard 4-column HC metrics row
            val metrics = buildList<Triple<String, String, String>> {
                workout.distanceMeters?.takeIf { it > 0.0 }?.let { d ->
                    add(Triple("距离", String.format(Locale.US, "%.2f", d / 1000.0), " km"))
                }
                if (workout.category == WorkoutCategory.RUNNING && workout.avgSpeedMps != null && workout.avgSpeedMps > 0.3) {
                    val secPerKm = (1000.0 / workout.avgSpeedMps).roundToInt()
                    val pace = String.format(Locale.US, "%d'%02d\"", secPerKm / 60, secPerKm % 60)
                    add(Triple("配速", pace, " /km"))
                } else if (workout.avgSpeedMps != null && workout.avgSpeedMps > 0.3) {
                    add(Triple("均速", String.format(Locale.US, "%.1f", workout.avgSpeedMps * 3.6), " km/h"))
                }
                workout.elevationGainMeters?.takeIf { it >= 1.0 }?.let { e ->
                    add(Triple("爬升", e.roundToInt().toString(), " m"))
                }
                workout.avgHeartRate?.let { hr ->
                    add(Triple("平均心率", hr.toString(), " bpm"))
                }
                workout.activeCaloriesKcal?.let { kcal ->
                    add(Triple("消耗", kcal.toString(), " kcal"))
                }
                if (size < 2) {
                    add(Triple("时长", workout.durationMinutes.toString(), " 分钟"))
                }
            }.take(4)

            val metricsRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(12) }
            }
            for ((label, value, unit) in metrics) {
                val cell = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                cell.addView(
                    TextView(ctx).apply {
                        text = label
                        textSize = 10.5f
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                    }
                )
                cell.addView(
                    TextView(ctx).apply {
                        text = buildValueWithUnit(ctx, value, unit, unitSizeSp = 11)
                        textSize = 18.5f
                        typeface = Typeface.create(numTypeface, Typeface.BOLD)
                        fontFeatureSettings = "tnum"
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
                        setPadding(0, dp(2), 0, 0)
                    }
                )
                metricsRow.addView(cell)
            }
            root.addView(metricsRow)
        }

        card.addView(root)
        return card
    }

    private fun buildSourcePlate(
        ctx: Context,
        iconRes: Int,
        label: String,
        iconColorRes: Int,
        bgRes: Int
    ): View {
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundResource(bgRes)
            setPadding(dp(9), dp(5), dp(11), dp(5))
            addView(
                ImageView(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(13), dp(13))
                    setImageResource(iconRes)
                    setColorFilter(ContextCompat.getColor(ctx, iconColorRes))
                }
            )
            addView(
                TextView(ctx).apply {
                    text = label
                    textSize = 11.5f
                    gravity = Gravity.CENTER_VERTICAL
                    includeFontPadding = false
                    setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                    setPadding(dp(5), 0, 0, 0)
                }
            )
        }
    }

    private fun openWorkoutDetail(workout: UnifiedWorkout) {
        startActivity(VitaBridgeWorkoutDetailActivity.createIntent(requireContext(), workout))
    }

    private fun openWeekPicker() {
        val initialMs = weekReferenceDate.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        val picker = MaterialDatePicker.Builder.datePicker()
            .setSelection(initialMs)
            .build()
        picker.addOnPositiveButtonClickListener { utcMs ->
            weekReferenceDate = Instant.ofEpochMilli(utcMs).atZone(ZoneOffset.UTC).toLocalDate()
            reloadData(silent = false)
        }
        picker.show(childFragmentManager, "vb_week_picker")
    }

    private fun openFilterDialog() {
        val ctx = requireContext()
        val options = arrayOf(
            getString(R.string.vb_workouts_filter_all),
            getString(R.string.vb_workouts_filter_strength),
            getString(R.string.vb_workouts_filter_run),
            getString(R.string.vb_workouts_filter_cycle),
            getString(R.string.vb_workouts_filter_other)
        )
        val categories = listOf(
            null,
            WorkoutCategory.STRENGTH,
            WorkoutCategory.RUNNING,
            WorkoutCategory.CYCLING,
            WorkoutCategory.OTHER
        )
        val currentIdx = categories.indexOf(selectedCategory).coerceAtLeast(0)
        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.vb_workouts_filter_title)
            .setSingleChoiceItems(options, currentIdx) { dialog, which ->
                selectedCategory = categories[which]
                lastResult?.let { render(it) }
                dialog.dismiss()
            }
            .show()
    }

    private fun buildValueWithUnit(ctx: Context, value: String, unit: String, unitSizeSp: Int = 11): CharSequence {
        val sb = SpannableStringBuilder(value)
        if (unit.isNotEmpty()) {
            val start = sb.length
            sb.append(unit)
            sb.setSpan(AbsoluteSizeSpan(unitSizeSp, true), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(
                ForegroundColorSpan(ContextCompat.getColor(ctx, R.color.vb_ink3)),
                start,
                sb.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        return sb
    }

    private fun categoryAccentColor(cat: WorkoutCategory?): Int = when (cat) {
        WorkoutCategory.STRENGTH -> R.color.vb_orange
        WorkoutCategory.RUNNING -> R.color.vb_leaf
        WorkoutCategory.CYCLING -> R.color.vb_sky
        else -> R.color.vb_teal
    }

    private fun categoryTintColor(cat: WorkoutCategory): Int = when (cat) {
        WorkoutCategory.STRENGTH -> R.color.vb_orange_tint
        WorkoutCategory.RUNNING -> R.color.vb_leaf_tint
        WorkoutCategory.CYCLING -> R.color.vb_sky_tint
        else -> R.color.vb_teal_tint
    }

    private fun categoryIconRes(cat: WorkoutCategory): Int = when (cat) {
        WorkoutCategory.STRENGTH -> R.drawable.ic_vb_tab_workouts
        WorkoutCategory.RUNNING -> R.drawable.ic_vb_run
        WorkoutCategory.CYCLING -> R.drawable.ic_vb_bike
        else -> R.drawable.ic_vb_tab_today
    }

    companion object {
        private val TIME_FMT = DateTimeFormatter.ofPattern("HH:mm")
        private val DATE_TIME_FMT = DateTimeFormatter.ofPattern("M月d日 HH:mm")
    }
}
