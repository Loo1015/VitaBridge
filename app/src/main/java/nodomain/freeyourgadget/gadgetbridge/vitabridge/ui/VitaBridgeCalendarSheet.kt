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
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import nodomain.freeyourgadget.gadgetbridge.entities.BaseActivitySummaryDao
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.model.DailyTotals
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectClientProvider
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.VitaBridgeImportedHistoryArbiter
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.VitaBridgeImportedHistoryDb
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.ingest.VitaBridgeImportedWorkoutStore
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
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
 * - Compact sizing, quick "回到今天" pill, and single-tap-to-jump without redundant summary bar.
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
    @Volatile
    private var monthCache = java.util.concurrent.ConcurrentHashMap<YearMonth, MonthData>()

    /** Clears cached month dots after new workouts or step data arrive. */
    fun invalidateCache() {
        // A pre-invalidation query must not write its stale dots into the new cache.
        monthCache = java.util.concurrent.ConcurrentHashMap()
    }

    internal fun weekRowCount(month: YearMonth): Int {
        val firstGridDay = month.atDay(1).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val lastGridDay = month.atEndOfMonth().with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
        val days = java.time.temporal.ChronoUnit.DAYS.between(firstGridDay, lastGridDay) + 1L
        return (days / 7L).toInt().coerceIn(4, 6)
    }

    fun show(
        context: Context,
        scope: CoroutineScope,
        initialDate: LocalDate,
        mode: Mode,
        onDatePicked: (LocalDate) -> Unit
    ) {
        val dp = { v: Int -> VitaBridgeUiMode.dp(context, v) }
        val today = LocalDate.now()
        val currentMonth = YearMonth.from(today)

        var selectedDate = initialDate
        var displayedMonth = YearMonth.from(initialDate)
        var monthData: MonthData = monthCache[displayedMonth] ?: MonthData(emptyMap())

        var dialogRef: BottomSheetDialog? = null
        val locale = context.resources.configuration.locales[0] ?: Locale.getDefault()
        val monthFormatter = DateTimeFormatter.ofPattern(context.getString(R.string.vb_r2_tdy_cal_month_pattern), locale)
        val dayFormatter = DateTimeFormatter.ofPattern(context.getString(R.string.vb_r2_tdy_month_day_pattern), locale)
        val a11ySep = context.getString(R.string.vb_r2_tdy_a11y_sep)
        val todayPill = VitaBridgeButtons.inline(
            context,
            context.getString(R.string.vb_r2_tdy_cal_back_today),
            VitaBridgeButtons.Tone.TONAL,
        ) {
            onDatePicked(LocalDate.now())
            dialogRef?.dismiss()
        }
        // Compact 16dp gutter keeps the 7-column grid comfortable while sharing the exact drag
        // handle, rounded chrome and EXPANDED behavior of every other VitaBridge sheet.
        val sheet = VitaBridgeBottomSheet.create(
            context,
            title = context.getString(if (mode == Mode.DAY) R.string.vb_r2_tdy_cal_title_day else R.string.vb_r2_tdy_cal_title_week),
            headerTrailing = todayPill,
            horizontalPaddingDp = 16,
        )
        val dialog = sheet.dialog
        dialogRef = dialog
        val root = sheet.body

        // Month calendar card (Level.NESTED: 20dp radius, 1dp elevation inside the modal sheet)
        val (calendarCard, cardBox) = VitaBridgeSurfaces.cardContainer(context, VitaBridgeSurfaces.Level.NESTED)
        cardBox.setPadding(dp(10), dp(8), dp(10), dp(8))
        root.addView(calendarCard)

        // Month nav row
        fun monthNavButton(description: String, rotationDeg: Float): FrameLayout = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(36))
            isClickable = true
            isFocusable = true
            contentDescription = description
            VitaBridgeUiMode.applyRippleForeground(this, cornerRadiusDp = 99)
            ViewCompat.setAccessibilityDelegate(this, object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = Button::class.java.name
                }
            })
            addView(
                FrameLayout(context).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER)
                    setBackgroundResource(R.drawable.vb_bg_pill_sunk)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    addView(
                        VitaBridgeRows.chevron(context, marginStartDp = 0, tintRes = R.color.vb_ink).apply {
                            layoutParams = FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER)
                            if (rotationDeg != 0f) rotation = rotationDeg
                        }
                    )
                }
            )
        }
        val prevMonthBtn = monthNavButton(context.getString(R.string.vb_r2_tdy_cal_prev_month), 180f)
        val monthTitle = TextView(context).apply {
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
            gravity = Gravity.CENTER
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val nextMonthBtn = monthNavButton(context.getString(R.string.vb_r2_tdy_cal_next_month), 0f)
        cardBox.addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(4) }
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
                ).apply { bottomMargin = dp(2) }
                val weekdayResIds = listOf(
                    R.string.vb_r2_tdy_weekday_short_mon,
                    R.string.vb_r2_tdy_weekday_short_tue,
                    R.string.vb_r2_tdy_weekday_short_wed,
                    R.string.vb_r2_tdy_weekday_short_thu,
                    R.string.vb_r2_tdy_weekday_short_fri,
                    R.string.vb_r2_tdy_weekday_short_sat,
                    R.string.vb_r2_tdy_weekday_short_sun,
                )
                for (resId in weekdayResIds) {
                    addView(
                        TextView(context).apply {
                            text = context.getString(resId)
                            textSize = 12f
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

        // Legend row (centered with balanced spacing instead of left-aligned thirds)
        cardBox.addView(
            LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(6) }
                addView(legendItem(context, R.color.vb_teal, context.getString(R.string.vb_r2_tdy_cal_legend_goal), dp, endGapDp = 14))
                addView(legendItem(context, R.color.vb_orange, context.getString(R.string.vb_r2_tdy_cal_legend_workout), dp, endGapDp = 14))
                addView(legendItem(context, R.color.vb_today_pill_bg, context.getString(R.string.vb_r2_tdy_today), dp, endGapDp = 0))
            }
        )

        fun circleFill(fillRes: Int, strokeRes: Int?, strokePx: Int): GradientDrawable =
            GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(ContextCompat.getColor(context, fillRes))
                if (strokeRes != null && strokePx > 0) {
                    setStroke(strokePx, ContextCompat.getColor(context, strokeRes))
                }
            }

        fun dot(colorRes: Int): View = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(4), dp(4))
            setBackgroundResource(R.drawable.vb_bg_dot)
            background?.mutate()?.setTint(ContextCompat.getColor(context, colorRes))
        }

        lateinit var refreshMonth: () -> Unit

        fun renderGrid() {
            monthTitle.text = monthFormatter.format(displayedMonth)
            val atCurrentMonth = displayedMonth >= currentMonth
            nextMonthBtn.isEnabled = !atCurrentMonth
            nextMonthBtn.isClickable = !atCurrentMonth
            nextMonthBtn.isFocusable = !atCurrentMonth
            nextMonthBtn.alpha = if (atCurrentMonth) 0.32f else 1f

            gridBox.removeAllViews()
            val gridStart = displayedMonth.atDay(1).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            val selectedMonday = selectedDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            val rowCount = weekRowCount(displayedMonth)

            for (row in 0 until rowCount) {
                val rowStart = gridStart.plusWeeks(row.toLong())
                val weekHighlighted = mode == Mode.WEEK && rowStart == selectedMonday
                val rowView = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(36)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    if (weekHighlighted) {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp(10).toFloat()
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
                        minimumHeight = dp(36)
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
                        alpha = if (isFuture) 0.32f else 1f
                        this.isSelected = isSelected
                        isEnabled = !isFuture
                        isClickable = !isFuture
                        isFocusable = !isFuture
                        contentDescription = buildList {
                            add(dayFormatter.format(date))
                            if (isToday) add(context.getString(R.string.vb_r2_tdy_today))
                            if (isSelected) add(context.getString(R.string.vb_r2_tdy_selected))
                        }.joinToString(a11ySep)
                        if (!isFuture) {
                            setOnClickListener {
                                selectedDate = date
                                onDatePicked(date)
                                dialog.dismiss()
                            }
                        }
                    }

                    val numeral = TextView(context).apply {
                        text = date.dayOfMonth.toString()
                        textSize = 13f
                        gravity = Gravity.CENTER
                        includeFontPadding = false
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        setPadding(0, 0, 0, 0)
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
                        layoutParams = LinearLayout.LayoutParams(dp(26), dp(26))
                    }
                    cell.addView(numeral)

                    val dotsRow = LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            dp(5)
                        ).apply { topMargin = dp(2) }
                    }
                    if (info?.goalMet == true) dotsRow.addView(dot(R.color.vb_teal))
                    if (info?.hasWorkout == true) dotsRow.addView(dot(R.color.vb_orange))
                    cell.addView(dotsRow)

                    rowView.addView(cell)
                }
                gridBox.addView(rowView)
            }
        }

        refreshMonth = {
            val cache = monthCache
            val cached = cache[displayedMonth]
            if (cached != null) {
                monthData = cached
                renderGrid()
            } else {
                monthData = MonthData(emptyMap())
                renderGrid()
                val month = displayedMonth
                scope.launch {
                    // loadMonthData itself suspends while paging Health Connect on Dispatchers.IO;
                    // the enclosing scope is the caller's lifecycleScope, so leaving the
                    // fragment/activity cancels the work instead of leaking an IO thread.
                    val data = loadMonthData(context, month)
                    cache[month] = data
                    if (displayedMonth == month) {
                        if (monthCache === cache) {
                            monthData = data
                            renderGrid()
                        } else {
                            refreshMonth()
                        }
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

        // The shared shell already enforces STATE_EXPANDED through applyVitaBridgeBottomSheet.
        sheet.show()

        refreshMonth()
    }

    /**
     * Builds one month of calendar dots. Suspends (never blocks the caller) while the local DB
     * summaries and the Health Connect paged read run on [Dispatchers.IO]; the caller launches
     * this from its lifecycle scope, so leaving the screen cancels the work.
     */
    private suspend fun loadMonthData(context: Context, month: YearMonth): MonthData = try {
        withContext(Dispatchers.IO) {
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

            runCatching {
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
            }

            val historyDb = VitaBridgeImportedHistoryDb.getInstance(context)
            val hasImportedHistory = runCatching { historyDb.hasAnyData() }.getOrDefault(false)
            if (goal > 0 && hasImportedHistory) {
                val firstDay = month.atDay(1)
                val lastDay = minOf(month.atEndOfMonth(), today)
                if (!lastDay.isBefore(firstDay)) {
                    val hwDates = stepsByDay.entries
                        .filter { it.value > 0 }
                        .mapTo(HashSet()) { it.key.toString() }
                    val fallback = VitaBridgeImportedHistoryArbiter.selectDailyActivityFallback(
                        hwDates,
                        runCatching {
                            historyDb.queryDailyActivity(firstDay.toString(), lastDay.toString())
                        }.getOrDefault(emptyList()),
                    )
                    for ((dateStr, rec) in fallback) {
                        val day = runCatching { LocalDate.parse(dateStr) }.getOrNull() ?: continue
                        if ((stepsByDay[day] ?: 0) <= 0 && rec.steps > 0) {
                            stepsByDay[day] = rec.steps
                        }
                    }
                }
            }

            // Health Connect ExerciseSessionRecords are read on this IO dispatcher (never with
            // runBlocking): large datasets no longer block the caller or monopolize the HC client.
            // Results are merged back into the same day-count map with the original 15-minute
            // duplicate suppression against local workouts, then the caller re-renders on main.
            val gpxImportedStarts = runCatching {
                VitaBridgeImportedWorkoutStore.listInRange(context, startMs, endMs + 1L)
                    .map { it.startTimeMs }
            }.getOrDefault(emptyList())
            val hcStarts = readHealthConnectWorkoutStarts(context, startMs, endMs)
            val migratedWorkoutStarts = if (hasImportedHistory) {
                runCatching {
                    VitaBridgeImportedHistoryArbiter.arbitrateImportedWorkouts(
                        historyDb.queryWorkouts(startMs, endMs + 1L)
                    ).map { it.startMs }
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }
            val counts = VitaBridgeCalendarHcMerge.merge(
                localCounts = workoutCounts,
                localStarts = localWorkoutStartTimes,
                healthConnectStarts = gpxImportedStarts + hcStarts + migratedWorkoutStarts,
                zone = zone,
            )

            val days = (1..month.lengthOfMonth()).map { dayOffset ->
                val date = month.atDay(dayOffset)
                val steps = stepsByDay[date] ?: 0
                val count = counts[date] ?: 0
                DayInfo(
                    date = date,
                    steps = steps,
                    workoutCount = count,
                    goalMet = goal > 0 && steps >= goal,
                    hasWorkout = count > 0,
                )
            }.associateBy { it.date }
            MonthData(days)
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        MonthData(emptyMap())
    }

    /**
     * Best-effort, cancellable paged Health Connect read. Runs on [Dispatchers.IO], returns plain
     * epoch millis so no Android/HC type escapes into the pure merge helper. Any HC failure keeps
     * the already-collected local dots: the outer error handler never sees an HC exception.
     */
    private suspend fun readHealthConnectWorkoutStarts(
        context: Context,
        startMs: Long,
        endMs: Long,
    ): List<Long> = withContext(Dispatchers.IO) {
        try {
            val client = HealthConnectClientProvider.healthConnectInit(context) ?: return@withContext emptyList()
            val granted = client.permissionController.getGrantedPermissions()
            if (HealthPermission.getReadPermission(ExerciseSessionRecord::class) !in granted) {
                return@withContext emptyList()
            }
            val filter = TimeRangeFilter.between(
                Instant.ofEpochMilli(startMs),
                Instant.ofEpochMilli(endMs)
            )
            val starts = mutableListOf<Long>()
            var pageToken: String? = null
            do {
                // Leaving the owning screen cancels the lifecycle scope; stop at the next page.
                currentCoroutineContext().ensureActive()
                val resp = client.readRecords(
                    ReadRecordsRequest(
                        recordType = ExerciseSessionRecord::class,
                        timeRangeFilter = filter,
                        pageToken = pageToken
                    )
                )
                starts.addAll(resp.records.map { it.startTime.toEpochMilli() })
                pageToken = resp.pageToken
            } while (!pageToken.isNullOrBlank())
            starts
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun legendItem(
        context: Context,
        colorRes: Int,
        label: String,
        dp: (Int) -> Int,
        endGapDp: Int = 0,
    ): View = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            if (endGapDp > 0) marginEnd = dp(endGapDp)
        }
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
                textSize = 12f
                includeFontPadding = false
                setTextColor(ContextCompat.getColor(context, R.color.vb_ink3))
            }
        )
    }

}

/**
 * Pure JVM helper for folding Health Connect exercise-session start instants into a calendar
 * day-count map. Kept free of Android / Health Connect types so the duplicate-suppression rules
 * are unit-testable without a device.
 *
 * A session is ignored when its start is within [DUPLICATE_WINDOW_MS] of a local workout start
 * (the same workout synced both ways) or of an already-accepted HC session (the same session seen
 * twice while paging). Input need not be sorted.
 */
internal object VitaBridgeCalendarHcMerge {
    const val DUPLICATE_WINDOW_MS: Long = 15 * 60_000L

    fun merge(
        localCounts: Map<LocalDate, Int>,
        localStarts: List<Long>,
        healthConnectStarts: List<Long>,
        zone: ZoneId,
    ): Map<LocalDate, Int> {
        val counts = localCounts.toMutableMap()
        val acceptedStarts = localStarts.toMutableList()
        for (startMs in healthConnectStarts) {
            if (acceptedStarts.any { kotlin.math.abs(it - startMs) <= DUPLICATE_WINDOW_MS }) continue
            acceptedStarts.add(startMs)
            val day = Instant.ofEpochMilli(startMs).atZone(zone).toLocalDate()
            counts[day] = (counts[day] ?: 0) + 1
        }
        return counts
    }
}
