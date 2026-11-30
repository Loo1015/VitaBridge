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
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.runBlocking
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummaryDao
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.model.DailyTotals
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectClientProvider
import java.text.NumberFormat
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.Date
import java.util.GregorianCalendar
import java.util.Locale

/**
 * VitaBridge unified calendar BottomSheet used by both Tab 1 ("今日", [Mode.DAY]) and
 * Tab 2 ("运动", [Mode.WEEK]):
 * - Calm paper / white-card aesthetic matching the VitaBridge v2 design.
 * - Month grid with per-day goal / workout indicator dots, cached per [YearMonth].
 * - [Mode.WEEK] softly highlights the selected Mon-Sun week row.
 * - Quick "回到今天" pill, double-tap-to-confirm, and a bottom focused-day summary bar.
 */
object VitaBridgeCalendarSheet {

    enum class Mode { DAY, WEEK }

    private data class DayInfo(
        val date: LocalDate,
        val steps: Int,
        val workoutCount: Int,
        val goalMet: Boolean,
        val hasWorkout: Boolean,
    )

    private data class MonthData(val days: Map<LocalDate, DayInfo>)

    /** Cached per displayed month so flipping months is instant. */
    private val monthCache = mutableMapOf<YearMonth, MonthData>()

    fun show(
        context: Context,
        scope: CoroutineScope,
        initialDate: LocalDate,
        mode: Mode,
        onDatePicked: (LocalDate) -> Unit
    ) {
        val dp = { v: Int -> VitaBridgeUiMode.dp(context, v) }
        val numFmt = NumberFormat.getIntegerInstance(Locale.US)
        val today = LocalDate.now()
        val currentMonth = YearMonth.from(today)

        var selectedDate = initialDate
        var displayedMonth = YearMonth.from(initialDate)
        var monthData: MonthData = monthCache[displayedMonth] ?: MonthData(emptyMap())

        val dialog = BottomSheetDialog(context)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(20), dp(12), dp(20), dp(24))
        }

        // Drag handle
        root.addView(
            View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(38), dp(4)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    bottomMargin = dp(14)
                }
                setBackgroundResource(R.drawable.vb_bg_pill_sunk_outline)
            }
        )

        // Header: title + "回到今天" pill
        root.addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(14) }

                addView(
                    TextView(context).apply {
                        text = if (mode == Mode.DAY) "选择日期" else "选择运动日期"
                        textSize = 20f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                )

                addView(
                    TextView(context).apply {
                        text = "回到今天"
                        textSize = 12.5f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(context, R.color.vb_teal_ink))
                        gravity = Gravity.CENTER
                        includeFontPadding = false
                        setBackgroundResource(R.drawable.vb_bg_pill_teal_tint)
                        setPadding(dp(13), dp(7), dp(13), dp(7))
                        isClickable = true
                        isFocusable = true
                        setOnClickListener {
                            onDatePicked(LocalDate.now())
                            dialog.dismiss()
                        }
                    }
                )
            }
        )

        // Month calendar card
        val calendarCard = MaterialCardView(context).apply {
            radius = dp(20).toFloat()
            cardElevation = dp(2).toFloat()
            setCardBackgroundColor(ContextCompat.getColor(context, R.color.vb_sheet))
            strokeWidth = 0
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val cardBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(12))
        }
        calendarCard.addView(cardBox)
        root.addView(calendarCard)

        // Month nav row
        val prevMonthBtn = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
            setBackgroundResource(R.drawable.vb_bg_pill_sunk)
            isClickable = true
            isFocusable = true
            addView(
                ImageView(context).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER)
                    setImageResource(R.drawable.ic_vb_chev)
                    rotation = 180f
                    setColorFilter(ContextCompat.getColor(context, R.color.vb_ink))
                }
            )
        }
        val monthTitle = TextView(context).apply {
            textSize = 16f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
            gravity = Gravity.CENTER
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val nextMonthBtn = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30))
            setBackgroundResource(R.drawable.vb_bg_pill_sunk)
            isClickable = true
            isFocusable = true
            addView(
                ImageView(context).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER)
                    setImageResource(R.drawable.ic_vb_chev)
                    setColorFilter(ContextCompat.getColor(context, R.color.vb_ink))
                }
            )
        }
        cardBox.addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
                addView(prevMonthBtn)
                addView(monthTitle)
                addView(nextMonthBtn)
            }
        )

        // Weekday header row
        cardBox.addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(4) }
                for (label in listOf("一", "二", "三", "四", "五", "六", "日")) {
                    addView(
                        TextView(context).apply {
                            text = label
                            textSize = 11.5f
                            gravity = Gravity.CENTER
                            includeFontPadding = false
                            setTextColor(ContextCompat.getColor(context, R.color.vb_ink3))
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        }
                    )
                }
            }
        )

        // 6 x 7 month grid container
        val gridBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        cardBox.addView(gridBox)

        // Legend row
        cardBox.addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
                addView(legendItem(context, R.color.vb_teal, "步数达标", dp))
                addView(legendItem(context, R.color.vb_orange, "有运动记录", dp))
                addView(legendItem(context, R.color.vb_today_pill_bg, "今天", dp))
            }
        )

        // Bottom quick-summary + confirm bar
        val summaryCard = MaterialCardView(context).apply {
            radius = dp(20).toFloat()
            cardElevation = dp(2).toFloat()
            setCardBackgroundColor(ContextCompat.getColor(context, R.color.vb_sheet))
            strokeWidth = 0
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(16) }
        }
        val summaryBox = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
        }
        summaryCard.addView(summaryBox)
        val summaryText = TextView(context).apply {
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val summaryDetail = TextView(context).apply {
            textSize = 11.5f
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink3))
            setPadding(0, dp(3), 0, 0)
        }
        val summaryCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            addView(summaryText)
            addView(summaryDetail)
        }
        val confirmBtn = TextView(context).apply {
            text = if (mode == Mode.DAY) "查看当日" else "查看该周"
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, android.R.color.white))
            gravity = Gravity.CENTER
            includeFontPadding = false
            setBackgroundResource(R.drawable.vb_bg_pill_teal_solid)
            setPadding(dp(18), dp(11), dp(18), dp(11))
            isClickable = true
            isFocusable = true
            setOnClickListener {
                onDatePicked(selectedDate)
                dialog.dismiss()
            }
        }
        summaryBox.addView(summaryCol)
        summaryBox.addView(confirmBtn)
        root.addView(summaryCard)

        fun renderSummary() {
            summaryText.text = "${selectedDate.monthValue} 月 ${selectedDate.dayOfMonth} 日 · 周${weekdayZh(selectedDate.dayOfWeek)}"
            val info = monthData.days[selectedDate]
            val parts = mutableListOf<String>()
            if (info != null && info.steps > 0) parts.add("${numFmt.format(info.steps)} 步")
            if (info != null && info.workoutCount > 0) parts.add("${info.workoutCount} 次运动")
            summaryDetail.text = if (parts.isEmpty()) "暂无记录" else parts.joinToString(" · ")
        }

        fun circleFill(fillRes: Int, strokeRes: Int?, strokePx: Int): GradientDrawable =
            GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ContextCompat.getColor(context, fillRes))
                if (strokeRes != null && strokePx > 0) {
                    setStroke(strokePx, ContextCompat.getColor(context, strokeRes))
                }
            }

        fun dot(colorRes: Int): View = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(5), dp(5))
            setBackgroundResource(R.drawable.vb_bg_dot)
            background?.mutate()?.setTint(ContextCompat.getColor(context, colorRes))
        }

        lateinit var refreshMonth: () -> Unit

        fun renderGrid() {
            monthTitle.text = "${displayedMonth.year}年${displayedMonth.monthValue}月"
            val atCurrentMonth = displayedMonth >= currentMonth
            nextMonthBtn.isEnabled = !atCurrentMonth
            nextMonthBtn.alpha = if (atCurrentMonth) 0.32f else 1f

            gridBox.removeAllViews()
            val gridStart = displayedMonth.atDay(1).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            val selectedMonday = selectedDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

            for (row in 0 until 6) {
                val rowStart = gridStart.plusWeeks(row.toLong())
                val weekHighlighted = mode == Mode.WEEK && rowStart == selectedMonday
                val rowView = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        dp(50)
                    )
                    if (weekHighlighted) {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp(12).toFloat()
                            setColor(ContextCompat.getColor(context, R.color.vb_teal_tint))
                            alpha = (0.45f * 255).toInt()
                        }
                    }
                }

                for (col in 0 until 7) {
                    val date = rowStart.plusDays(col.toLong())
                    val inMonth = YearMonth.from(date) == displayedMonth
                    val isFuture = date.isAfter(today)
                    val isToday = date == today
                    val isSelected = date == selectedDate
                    val info = monthData.days[date]

                    val cell = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                        alpha = if (isFuture) 0.32f else 1f
                        isClickable = !isFuture
                        isFocusable = !isFuture
                        if (!isFuture) {
                            setOnClickListener {
                                val alreadySelected = date == selectedDate
                                selectedDate = date
                                if (YearMonth.from(date) != displayedMonth) {
                                    displayedMonth = YearMonth.from(date)
                                    refreshMonth()
                                } else {
                                    renderGrid()
                                }
                                renderSummary()
                                if (alreadySelected) {
                                    onDatePicked(date)
                                    dialog.dismiss()
                                }
                            }
                        }
                    }

                    val numeral = TextView(context).apply {
                        text = date.dayOfMonth.toString()
                        textSize = 14f
                        gravity = Gravity.CENTER
                        includeFontPadding = false
                        setPadding(0, dp(2), 0, dp(2))
                        when {
                            isToday -> {
                                background = circleFill(R.color.vb_today_pill_bg, null, 0)
                                setTextColor(ContextCompat.getColor(context, R.color.vb_today_pill_day))
                                setTypeface(null, Typeface.BOLD)
                            }
                            isSelected -> {
                                background = circleFill(
                                    R.color.vb_teal_tint,
                                    R.color.vb_teal_ink,
                                    (1.5f * context.resources.displayMetrics.density).toInt().coerceAtLeast(1)
                                )
                                setTextColor(ContextCompat.getColor(context, R.color.vb_teal_ink))
                                setTypeface(null, Typeface.BOLD)
                            }
                            else -> {
                                setTextColor(
                                    ContextCompat.getColor(
                                        context,
                                        if (inMonth) R.color.vb_ink else R.color.vb_ink4
                                    )
                                )
                                setTypeface(null, Typeface.NORMAL)
                            }
                        }
                        layoutParams = LinearLayout.LayoutParams(dp(34), dp(34))
                    }
                    cell.addView(numeral)

                    val dotsRow = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(2) }
                    }
                    if (info?.goalMet == true) dotsRow.addView(dot(R.color.vb_teal))
                    if (info?.hasWorkout == true) dotsRow.addView(dot(R.color.vb_orange))
                    cell.addView(dotsRow)

                    rowView.addView(cell)
                }
                gridBox.addView(rowView)
            }
            renderSummary()
        }

        refreshMonth = {
            val cached = monthCache[displayedMonth]
            if (cached != null) {
                monthData = cached
                renderGrid()
            } else {
                monthData = MonthData(emptyMap())
                renderGrid()
                val month = displayedMonth
                scope.launch {
                    val data = withContext(Dispatchers.IO) { loadMonthData(context, month) }
                    monthCache[month] = data
                    if (displayedMonth == month) {
                        monthData = data
                        renderGrid()
                    }
                }
            }
        }

        prevMonthBtn.setOnClickListener {
            displayedMonth = displayedMonth.minusMonths(1)
            refreshMonth()
        }
        nextMonthBtn.setOnClickListener {
            if (displayedMonth < currentMonth) {
                displayedMonth = displayedMonth.plusMonths(1)
                refreshMonth()
            }
        }

        VitaBridgeUiMode.applyVitaBridgeBottomSheet(dialog, root)
        dialog.behavior.skipCollapsed = true
        dialog.show()
        dialog.behavior.state = BottomSheetBehavior.STATE_EXPANDED

        refreshMonth()
    }

    private fun loadMonthData(context: Context, month: YearMonth): MonthData = runCatching {
        val goal = ActivityUser().stepsGoal
        val devices = GBApplication.app().deviceManager.devices
            .filter { it.deviceCoordinator.supportsStepCounter(it) }
        val zone = ZoneId.systemDefault()
        val startMs = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val endMs = month.atEndOfMonth().atTime(LocalTime.MAX).atZone(zone).toInstant().toEpochMilli()
        val today = LocalDate.now()

        val workoutCounts = mutableMapOf<LocalDate, Int>()
        val localWorkoutStartTimes = mutableListOf<Long>()
        val stepsByDay = mutableMapOf<LocalDate, Int>()

        GBApplication.acquireDbReadOnly().use { db ->
            db.daoSession.baseActivitySummaryDao.queryBuilder()
                .where(
                    BaseActivitySummaryDao.Properties.StartTime.ge(Date(startMs)),
                    BaseActivitySummaryDao.Properties.StartTime.le(Date(endMs))
                )
                .list()
                .forEach { summary ->
                    summary.startTime?.time?.let { ms ->
                        localWorkoutStartTimes.add(ms)
                        val day = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
                        workoutCounts[day] = (workoutCounts[day] ?: 0) + 1
                    }
                }

            if (goal > 0 && devices.isNotEmpty()) {
                for (dayOffset in 1..month.lengthOfMonth()) {
                    val day = month.atDay(dayOffset)
                    if (day.isAfter(today)) continue
                    val cal = GregorianCalendar.getInstance()
                    cal.timeInMillis = day.atTime(LocalTime.MAX).atZone(zone).toInstant().toEpochMilli()
                    val steps = devices.sumOf { dev ->
                        DailyTotals.getDailyTotalsForDevice(dev, cal, db).steps.toInt()
                    }
                    stepsByDay[day] = steps
                }
            }
        }

        // Also query Health Connect ExerciseSessionRecords (best-effort) so external workouts show orange dots.
        runCatching {
            val client = HealthConnectClientProvider.healthConnectInit(context)
            if (client != null) {
                runBlocking {
                    val granted = client.permissionController.getGrantedPermissions()
                    if (HealthPermission.getReadPermission(ExerciseSessionRecord::class) in granted) {
                        val filter = TimeRangeFilter.between(
                            Instant.ofEpochMilli(startMs),
                            Instant.ofEpochMilli(endMs)
                        )
                        var pageToken: String? = null
                        do {
                            val resp = client.readRecords(
                                ReadRecordsRequest(
                                    recordType = ExerciseSessionRecord::class,
                                    timeRangeFilter = filter,
                                    pageToken = pageToken
                                )
                            )
                            for (session in resp.records) {
                                val startEpoch = session.startTime.toEpochMilli()
                                val dupLocal = localWorkoutStartTimes.any { kotlin.math.abs(it - startEpoch) <= 15 * 60_000L }
                                if (!dupLocal) {
                                    val day = session.startTime.atZone(zone).toLocalDate()
                                    workoutCounts[day] = (workoutCounts[day] ?: 0) + 1
                                }
                            }
                            pageToken = resp.pageToken
                        } while (!pageToken.isNullOrBlank())
                    }
                }
            }
        }

        val days = (1..month.lengthOfMonth()).map { dayOffset ->
            val date = month.atDay(dayOffset)
            val steps = stepsByDay[date] ?: 0
            val count = workoutCounts[date] ?: 0
            DayInfo(
                date = date,
                steps = steps,
                workoutCount = count,
                goalMet = goal > 0 && steps >= goal,
                hasWorkout = count > 0,
            )
        }.associateBy { it.date }
        MonthData(days)
    }.getOrDefault(MonthData(emptyMap()))

    private fun legendItem(
        context: Context,
        colorRes: Int,
        label: String,
        dp: (Int) -> Int
    ): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        addView(
            View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(6), dp(6)).apply {
                    marginEnd = dp(5)
                }
                setBackgroundResource(R.drawable.vb_bg_dot)
                background?.mutate()?.setTint(ContextCompat.getColor(context, colorRes))
            }
        )
        addView(
            TextView(context).apply {
                text = label
                textSize = 10.5f
                includeFontPadding = false
                setTextColor(ContextCompat.getColor(context, R.color.vb_ink3))
            }
        )
    }

    private fun weekdayZh(dow: DayOfWeek): String = when (dow) {
        DayOfWeek.MONDAY -> "一"
        DayOfWeek.TUESDAY -> "二"
        DayOfWeek.WEDNESDAY -> "三"
        DayOfWeek.THURSDAY -> "四"
        DayOfWeek.FRIDAY -> "五"
        DayOfWeek.SATURDAY -> "六"
        DayOfWeek.SUNDAY -> "日"
    }
}
