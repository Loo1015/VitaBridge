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

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.GestureDetector
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.charts.ActivityChartsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.discovery.DiscoveryActivityV2
import nodomain.freeyourgadget.gadgetbridge.databinding.FragmentVbTodayBinding
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.model.DailyTotals
import nodomain.freeyourgadget.gadgetbridge.util.DateTimeUtils
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import nodomain.freeyourgadget.gadgetbridge.widgets.WidgetActions
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayCardId
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/**
 * VitaBridge Tab 1 ("今日"): curated fixed cards (no widget grid), three audience presets,
 * date header, 7-day week strip, hint pill, and bottom sync status lamp.
 */
class VitaBridgeTodayFragment : Fragment(), VitaBridgeScrollableTab {
    private var _binding: FragmentVbTodayBinding? = null
    private val binding get() = _binding!!

    private var selectedDate: LocalDate = LocalDate.now()
    private var goalMetDays: Set<LocalDate> = emptySet()
    private val weekGoalMetCache = HashMap<LocalDate, Set<LocalDate>>()
    private var loadedWeekMonday: LocalDate? = null
    private var weekSwipeDetector: GestureDetector? = null
    private var snapshot: TodaySnapshot? = null
    private var loadJob: Job? = null
    private var prefetchJob: Job? = null
    private var initialLoadTriggered = false
    private var receiverRegistered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                GBApplication.ACTION_NEW_DATA -> {
                    VitaBridgeTodaySnapshotLoader.invalidateCache()
                    weekGoalMetCache.clear()
                    loadWeekGoalMetDays(selectedDate, force = true)
                    refreshSnapshot(forceRefresh = true)
                }
                VitaBridgeHealthStore.ACTION_HEALTH_UPDATED -> {
                    VitaBridgeTodaySnapshotLoader.invalidateCache()
                    renderBridgeStatus()
                    (activity as? VitaBridgeTabHost)?.refreshVitaBridgeBadge()
                    refreshSnapshot(forceRefresh = true)
                }
            }
        }
    }

    private val requestHealthConnect = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        VitaBridgeTodaySnapshotLoader.invalidateCache()
        refreshSnapshot(forceRefresh = true)
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val binding = FragmentVbTodayBinding.inflate(inflater, container, false)
        _binding = binding

        // Main shell (main_content) draws the full-bleed paper/glow canvas from y=0 behind the status bar.
        binding.root.background = null
        VitaBridgeUiMode.applySystemTopPadding(binding.vbTodayContent, extraTopDp = 8)
        VitaBridgeUiMode.applyRippleForeground(binding.vbTodayBtnCalendar)
        VitaBridgeUiMode.applyRippleForeground(binding.vbTodayBtnEdit)

        ensurePresetInitialized()

        binding.vbTodayBtnCalendar.setOnClickListener {
            VitaBridgeCalendarSheet.show(
                context = requireContext(),
                scope = viewLifecycleOwner.lifecycleScope,
                initialDate = selectedDate,
                mode = VitaBridgeCalendarSheet.Mode.DAY,
            ) { picked -> selectDate(picked) }
        }
        binding.vbTodayBtnPrevWeek.setOnClickListener { shiftSelectedWeek(-1) }
        binding.vbTodayBtnNextWeek.setOnClickListener { shiftSelectedWeek(+1) }
        binding.vbTodayBtnEdit.setOnClickListener { openManagerSheet() }
        binding.vbTodayGreeting.setOnClickListener {
            if (selectedDate != LocalDate.now()) selectDate(LocalDate.now())
        }
        binding.vbTodayPresetHintText.setOnClickListener { openManagerSheet(showHintDismiss = true) }
        binding.vbTodayPresetHintClose.setOnClickListener {
            VitaBridgePrefs(requireContext()).todayPresetHintDismissed = true
            binding.vbTodayPresetHint.isVisible = false
        }
        binding.vbTodayBridgeCard.setOnClickListener {
            val ctx = requireContext()
            val prefs = VitaBridgePrefs(ctx)
            val devices = GBApplication.app().deviceManager.devices
            if (devices.isEmpty() && !prefs.hasAnyActiveSink()) {
                showQuickSetupDialog()
            } else {
                (activity as? VitaBridgeTabHost)?.navigateToVitaBridgeTab(VitaBridgeUiMode.TAB_DEVICES)
            }
        }

        val weekSwipe = GestureDetector(requireContext(), object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                val start = e1 ?: return false
                val dx = e2.x - start.x
                val dy = e2.y - start.y
                if (dx > 80 && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.3) {
                    shiftSelectedWeek(-1)
                    return true
                }
                if (dx < -80 && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.3) {
                    shiftSelectedWeek(+1)
                    return true
                }
                return false
            }
        })
        weekSwipeDetector = weekSwipe
        binding.vbTodayWeekStrip.setOnTouchListener { _, event -> weekSwipe.onTouchEvent(event); false }

        val filter = IntentFilter().apply {
            addAction(GBApplication.ACTION_NEW_DATA)
            addAction(VitaBridgeHealthStore.ACTION_HEALTH_UPDATED)
        }
        LocalBroadcastManager.getInstance(requireContext()).registerReceiver(receiver, filter)
        receiverRegistered = true

        // Cold start: paint the header/strip/status/hint immediately so the XML placeholder
        // numeral ("29") and blank month never flash before the first snapshot arrives.
        renderDateHeader(selectedDate)
        renderWeekStrip(selectedDate)
        renderBridgeStatus()
        renderHint()
        initialLoadTriggered = true
        loadWeekGoalMetDays(selectedDate)
        refreshSnapshot(forceRefresh = false)
        return binding.root
    }

    override fun onResume() {
        super.onResume()
        if (initialLoadTriggered) {
            initialLoadTriggered = false
            return
        }
        // Recompute on resume so a cross-midnight return, settings edit, or date change is reflected.
        renderDateHeader(selectedDate)
        renderWeekStrip(selectedDate)
        renderBridgeStatus()
        renderHint()
        loadWeekGoalMetDays(selectedDate)
        refreshSnapshot(forceRefresh = (selectedDate == LocalDate.now()))
    }

    override fun onDestroyView() {
        loadJob?.cancel()
        prefetchJob?.cancel()
        if (receiverRegistered) {
            LocalBroadcastManager.getInstance(requireContext()).unregisterReceiver(receiver)
            receiverRegistered = false
        }
        weekSwipeDetector = null
        _binding = null
        super.onDestroyView()
    }

    // ---------------- Preset / data ----------------

    private fun ensurePresetInitialized() {
        val prefs = VitaBridgePrefs(requireContext())
        if (prefs.todayPreset.isNotEmpty()) return
        viewLifecycleOwner.lifecycleScope.launch {
            val preset = VitaBridgeTodayLayoutEngine.resolveInitialPreset(
                hasScaleDevice = withContext(Dispatchers.IO) { hasScaleDevice() },
                hasRecentStrengthWorkout = withContext(Dispatchers.IO) { hasRecentStrengthWorkout(requireContext()) },
            )
            prefs.todayPreset = when (preset) {
                VitaBridgeTodayLayoutEngine.TodayPreset.GYM -> "gym"
                VitaBridgeTodayLayoutEngine.TodayPreset.WALKER -> "walker"
                VitaBridgeTodayLayoutEngine.TodayPreset.RECOVERY -> "recovery"
            }
            refreshSnapshot()
        }
    }

    private fun refreshSnapshot(forceRefresh: Boolean = false) {
        val day = selectedDate
        val cached = VitaBridgeTodaySnapshotLoader.peekCached(day)
        if (cached != null && _binding != null) {
            binding.vbTodayCardsContainer.alpha = 1f
            if (snapshot != cached.snapshot) {
                snapshot = cached.snapshot
                renderCards(cached.snapshot)
            }
            if (!forceRefresh && cached.isFresh) {
                loadJob?.cancel()
                scheduleAdjacentPrefetch(day)
                return
            }
        } else if (_binding != null && snapshot != null) {
            // Subtle tactile loading cue on cold cache miss without flashing blank layout.
            binding.vbTodayCardsContainer.alpha = 0.72f
        }

        loadJob?.cancel()
        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching {
                    VitaBridgeTodaySnapshotLoader.load(requireContext(), day, forceRefresh = forceRefresh)
                }.getOrNull()
            }
            if (day == selectedDate && _binding != null) {
                binding.vbTodayCardsContainer.alpha = 1f
                if (loaded != null && loaded != snapshot) {
                    snapshot = loaded
                    renderCards(loaded)
                }
                scheduleAdjacentPrefetch(day)
            }
        }
    }

    private fun scheduleAdjacentPrefetch(anchorDay: LocalDate) {
        val appCtx = context?.applicationContext ?: return
        val today = LocalDate.now()
        val monday = anchorDay.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val targets = linkedSetOf<LocalDate>().apply {
            add(anchorDay.minusDays(1))
            if (anchorDay.plusDays(1) <= today) add(anchorDay.plusDays(1))
            add(anchorDay.minusDays(2))
            for (offset in 6 downTo 0) {
                val d = monday.plusDays(offset.toLong())
                if (!d.isAfter(today)) add(d)
            }
            remove(anchorDay)
        }
        if (targets.isEmpty()) return

        prefetchJob?.cancel()
        prefetchJob = viewLifecycleOwner.lifecycleScope.launch(Dispatchers.IO) {
            for (target in targets) {
                yield()
                VitaBridgeTodaySnapshotLoader.prefetch(appCtx, target)
            }
        }
    }

    private fun selectDate(day: LocalDate) {
        if (day == selectedDate) return
        selectedDate = day
        renderDateHeader(day)
        renderWeekStrip(day)
        refreshSnapshot()
    }

    // ---------------- Header / week strip ----------------

    private fun renderDateHeader(date: LocalDate) {
        val binding = _binding ?: return
        binding.vbTodayDayNum.text = date.dayOfMonth.toString()
        binding.vbTodayMonthWeekday.text = "${date.monthValue}月 · 周${weekdayShort(date.dayOfWeek)}"
        val isToday = date == LocalDate.now()
        if (isToday) {
            val hour = LocalTime.now().hour
            val res = when {
                hour < 12 -> R.string.vb_greeting_morning
                hour < 18 -> R.string.vb_greeting_afternoon
                else -> R.string.vb_greeting_evening
            }
            binding.vbTodayGreeting.setText(res)
            binding.vbTodayGreeting.setTextColor(ContextCompat.getColor(requireContext(), R.color.vb_ink3))
        } else {
            binding.vbTodayGreeting.text = getString(R.string.vb_ui_s_cd8e8be0)
            binding.vbTodayGreeting.setTextColor(ContextCompat.getColor(requireContext(), R.color.vb_teal_ink))
        }
    }

    private fun shiftSelectedWeek(deltaWeeks: Long) {
        val today = LocalDate.now()
        val currentMonday = selectedDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val todayMonday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val target: LocalDate = when {
            deltaWeeks < 0 -> if (currentMonday == todayMonday) {
                currentMonday.minusDays(1)
            } else {
                val shifted = selectedDate.plusWeeks(deltaWeeks)
                if (shifted.isAfter(today)) today else shifted
            }
            deltaWeeks > 0 -> {
                if (!currentMonday.isBefore(todayMonday)) return
                val shifted = selectedDate.plusWeeks(deltaWeeks)
                if (shifted.isAfter(today)) today else shifted
            }
            else -> return
        }
        selectDate(target)
    }

    private fun renderWeekStrip(selectedDate: LocalDate) {
        val binding = _binding ?: return
        val strip = binding.vbTodayWeekStrip
        strip.removeAllViews()
        val ctx = requireContext()
        val today = LocalDate.now()
        val monday = selectedDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val numTypeface = ResourcesCompat.getFont(ctx, R.font.vb_num)
        val canGoNext = monday < today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        binding.vbTodayBtnNextWeek.isEnabled = canGoNext
        binding.vbTodayBtnNextWeek.alpha = if (canGoNext) 1f else 0.25f

        if (loadedWeekMonday != monday) loadWeekGoalMetDays(selectedDate, redrawIfCached = false)

        for (i in 0..6) {
            val day = monday.plusDays(i.toLong())
            val isSelected = day == selectedDate
            val isToday = day == today
            val isFuture = day.isAfter(today)
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, VitaBridgeUiMode.dp(ctx, 66), 1f).apply {
                    marginStart = VitaBridgeUiMode.dp(ctx, 2)
                    marginEnd = VitaBridgeUiMode.dp(ctx, 2)
                }
                setPadding(0, VitaBridgeUiMode.dp(ctx, 6), 0, VitaBridgeUiMode.dp(ctx, 6))
                when {
                    isSelected && isToday -> setBackgroundResource(R.drawable.vb_bg_today_pill)
                    isSelected -> setBackgroundResource(R.drawable.vb_bg_selected_day_pill)
                    isToday -> setBackgroundResource(R.drawable.vb_bg_today_ring)
                    else -> background = null
                }
                isClickable = !isFuture
                isFocusable = !isFuture
                alpha = if (isFuture) 0.42f else 1f
                setOnTouchListener { _, ev -> weekSwipeDetector?.onTouchEvent(ev) == true }
                if (!isFuture) setOnClickListener { selectDate(day) }
            }
            col.addView(TextView(ctx).apply {
                text = if (isToday) getString(R.string.vb_ui_s_d2130d70) else weekdayShort(day.dayOfWeek)
                textSize = 12f
                gravity = Gravity.CENTER
                includeFontPadding = false
                setTypeface(null, if (isToday || isSelected) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(ContextCompat.getColor(ctx, when {
                    isSelected && isToday -> R.color.vb_today_pill_dot
                    isToday || isSelected -> R.color.vb_teal_ink
                    else -> R.color.vb_ink3
                }))
            })
            col.addView(TextView(ctx).apply {
                text = day.dayOfMonth.toString()
                textSize = 20f
                gravity = Gravity.CENTER
                typeface = Typeface.create(numTypeface, Typeface.BOLD)
                fontFeatureSettings = "tnum"
                includeFontPadding = false
                setPadding(0, VitaBridgeUiMode.dp(ctx, 3), 0, 0)
                setTextColor(ContextCompat.getColor(ctx, when {
                    isSelected && isToday -> R.color.vb_today_pill_day
                    isToday || isSelected -> R.color.vb_teal_ink
                    else -> R.color.vb_ink
                }))
            })
            val dotSize = VitaBridgeUiMode.dp(ctx, if (isToday) 6 else 5)
            col.addView(View(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                    topMargin = VitaBridgeUiMode.dp(ctx, 4)
                }
                setBackgroundResource(R.drawable.vb_bg_dot)
                background?.mutate()?.setTint(ContextCompat.getColor(ctx,
                    if (isSelected && isToday) R.color.vb_today_pill_dot else R.color.vb_teal))
                visibility = if (!isFuture && day in goalMetDays) View.VISIBLE else View.INVISIBLE
            })
            strip.addView(col)
        }
    }

    private fun loadWeekGoalMetDays(
        selectedDate: LocalDate,
        force: Boolean = false,
        redrawIfCached: Boolean = true,
    ) {
        val monday = selectedDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        if (!force && loadedWeekMonday == monday) return
        loadedWeekMonday = monday
        if (!force) {
            val cachedWeek = weekGoalMetCache[monday]
            if (cachedWeek != null) {
                goalMetDays = cachedWeek
                if (redrawIfCached && _binding != null) renderWeekStrip(this.selectedDate)
                return
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            val met = withContext(Dispatchers.IO) {
                runCatching {
                    val goal = ActivityUser().stepsGoal
                    if (goal <= 0) return@runCatching emptySet<LocalDate>()
                    val devices = GBApplication.app().deviceManager.devices
                        .filter { it.deviceCoordinator.supportsStepCounter(it) }
                    val zone = ZoneId.systemDefault()
                    val today = LocalDate.now(zone)
                    val days = (0..6).map { monday.plusDays(it.toLong()) }.filter { !it.isAfter(today) }
                    if (days.isEmpty() || devices.isEmpty()) return@runCatching emptySet<LocalDate>()
                    GBApplication.acquireDbReadOnly().use { db ->
                        days.mapNotNull { day ->
                            val cal = java.util.GregorianCalendar.getInstance()
                            cal.timeInMillis = day.atTime(LocalTime.MAX).atZone(zone).toInstant().toEpochMilli()
                            val steps = devices.sumOf { dev ->
                                DailyTotals.getDailyStepsForDevice(dev, cal, db).toInt()
                            }
                            if (steps >= goal) day else null
                        }.toSet()
                    }
                }.getOrDefault(emptySet())
            }
            weekGoalMetCache[monday] = met
            goalMetDays = met
            if (_binding != null && this@VitaBridgeTodayFragment.selectedDate
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) == monday
            ) {
                renderWeekStrip(this@VitaBridgeTodayFragment.selectedDate)
            }
        }
    }

    // ---------------- Cards ----------------

    private fun renderCards(snapshot: TodaySnapshot) {
        val binding = _binding ?: return
        val ctx = requireContext()
        val container = binding.vbTodayCardsContainer
        container.removeAllViews()
        container.clipChildren = false
        container.clipToPadding = false

        val prefs = VitaBridgePrefs(ctx)
        val preset = VitaBridgeTodayLayoutEngine.presetFromPrefValue(prefs.todayPreset)
        val storedOrder = prefs.todayCardOrder.mapNotNull {
            runCatching { VitaBridgeTodayLayoutEngine.TodayCardId.valueOf(it) }.getOrNull()
        }
        val activeOrdered = when {
            prefs.todayPreset == "custom" -> storedOrder
            storedOrder.isNotEmpty() -> storedOrder
            preset != null -> preset.enabled
            else -> VitaBridgeTodayLayoutEngine.TodayPreset.WALKER.enabled
        }

        // Keep every enabled daily metric card in its exact fixed template slot across all days
        // so switching between Today and Yesterday never mutates card pairings or widths.
        // Only the full-width event card (WORKOUT) hides when there is no workout on that day.
        val visibleIds = activeOrdered.filter { id ->
            id != TodayCardId.WORKOUT || id in snapshot.availableIds
        }.toSet()

        val rows = VitaBridgeTodayLayoutEngine.buildRows(
            activeOrdered,
            visibleIds,
        )
        if (rows.isEmpty()) {
            container.addView(emptyState(ctx))
            return
        }
        rows.forEachIndexed { idx, row ->
            when (row) {
                is VitaBridgeTodayLayoutEngine.TodayRow.Pair -> {
                    val rowView = LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        clipChildren = false
                        clipToPadding = false
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { if (idx > 0) topMargin = VitaBridgeUiMode.dp(ctx, 10) }
                    }
                    val left = compactCard(ctx, row.left, snapshot, isFullWidth = false)
                    val right = compactCard(ctx, row.right, snapshot, isFullWidth = false)
                    rowView.addView(left.apply {
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
                    })
                    rowView.addView(right.apply {
                        layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                            marginStart = VitaBridgeUiMode.dp(ctx, 10)
                        }
                    })
                    container.addView(rowView)
                }
                is VitaBridgeTodayLayoutEngine.TodayRow.Wide -> {
                    container.addView(wideCard(ctx, row.id, snapshot).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { if (idx > 0) topMargin = VitaBridgeUiMode.dp(ctx, 10) }
                    })
                }
            }
        }
    }

    private fun emptyState(ctx: Context): View = TextView(ctx).apply {
        text = "今日暂无可用指标"
        textSize = 13f
        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
        gravity = Gravity.CENTER
        setPadding(0, VitaBridgeUiMode.dp(ctx, 36), 0, VitaBridgeUiMode.dp(ctx, 36))
    }

    private data class CompactCardSpec(
        val title: String,
        val valueSpannable: CharSequence,
        val lampText: String?,
        val subtitle: String,
        val hasData: Boolean = true,
    )

    private fun placeholderSpec(ctx: Context, title: String): CompactCardSpec = CompactCardSpec(
        title = title,
        valueSpannable = styledValueUnit(ctx, "--", ""),
        lampText = null,
        subtitle = "当日暂无记录",
        hasData = false,
    )

    private fun compactCard(
        ctx: Context,
        id: VitaBridgeTodayLayoutEngine.TodayCardId,
        s: TodaySnapshot,
        isFullWidth: Boolean = false,
    ): View {
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        val E = VitaBridgeTodayLayoutEngine
        val spec = when (id) {
            TodayCardId.KCAL -> {
                val k = s.kcal
                if (k == null) placeholderSpec(ctx, "综合热量") else CompactCardSpec(
                    title = "综合热量",
                    valueSpannable = styledValueUnit(ctx, E.formatCount(k.total), "kcal"),
                    lampText = E.kcalLamp(k.active),
                    subtitle = "休息 ${E.formatCount(k.resting)} · 占比 ${E.formatPercentFraction(k.active / k.total.coerceAtLeast(1).toFloat())}",
                )
            }
            TodayCardId.HR -> {
                val h = s.hr
                if (h == null) placeholderSpec(ctx, "心率") else CompactCardSpec(
                    title = "心率",
                    valueSpannable = styledValueUnit(ctx, "${h.latest}", "bpm"),
                    lampText = E.hrLamp(h.resting),
                    subtitle = "区间 ${h.min}–${h.max} bpm",
                )
            }
            TodayCardId.HRV -> {
                val h = s.hrv
                if (h == null) placeholderSpec(ctx, "HRV") else CompactCardSpec(
                    title = "HRV",
                    valueSpannable = styledValueUnit(ctx, "${h.weeklyAverage}", "ms"),
                    lampText = E.hrvLamp(h.lastNight - h.weeklyAverage),
                    subtitle = "昨夜 ${h.lastNight} ms",
                )
            }
            TodayCardId.STEPS -> {
                val st = s.steps
                if (st == null) placeholderSpec(ctx, "步数") else {
                    val remaining = (st.goal - st.total).coerceAtLeast(0)
                    val sub = if (remaining > 0) {
                        "目标 ${E.formatCount(st.goal)} · 还差 ${E.formatCount(remaining)}"
                    } else {
                        "目标 ${E.formatCount(st.goal)} · 超出 ${E.formatCount(st.total - st.goal)}"
                    }
                    CompactCardSpec(
                        title = "步数",
                        valueSpannable = styledValueUnit(ctx, E.formatCount(st.total), ""),
                        lampText = E.stepsLamp(st.total / st.goal.coerceAtLeast(1).toFloat()),
                        subtitle = sub,
                    )
                }
            }
            TodayCardId.DISTANCE -> {
                val d = s.distance
                if (d == null) placeholderSpec(ctx, "步行距离") else {
                    val km = d.meters / 1000f
                    val goalKm = d.goalMeters / 1000f
                    val pct = E.formatPercentFraction(d.meters / d.goalMeters.coerceAtLeast(1).toFloat())
                    CompactCardSpec(
                        title = "步行距离",
                        valueSpannable = styledValueUnit(ctx, E.formatDecimal(km), "km"),
                        lampText = if (km >= goalKm && goalKm > 0f) E.distanceLamp(km - goalKm) else pct,
                        subtitle = "目标 ${E.formatDecimal(goalKm)} km · $pct",
                    )
                }
            }
            TodayCardId.ACTIVE_TIME -> {
                val a = s.activeTime
                if (a == null) placeholderSpec(ctx, "活动时长") else {
                    val pct = E.formatPercentFraction(a.minutes / a.goalMinutes.coerceAtLeast(1).toFloat())
                    CompactCardSpec(
                        title = "活动时长",
                        valueSpannable = styledValueUnit(ctx, "${a.minutes}", "分"),
                        lampText = if (a.goalMinutes > 0) pct else E.activeTimeLamp(a.minutes),
                        subtitle = "目标 ${a.goalMinutes} 分",
                    )
                }
            }
            TodayCardId.STRESS -> {
                val st = s.stress
                if (st == null) placeholderSpec(ctx, "压力") else {
                    val nonZero = st.hourly?.filter { it > 0f }.orEmpty()
                    val sub = if (nonZero.isNotEmpty()) {
                        "全天波动 ${nonZero.min().toInt()}–${nonZero.max().toInt()}"
                    } else {
                        "当日压力"
                    }
                    CompactCardSpec(
                        title = "压力",
                        valueSpannable = styledValueUnit(ctx, "${st.value}", "分"),
                        lampText = E.stressLamp(st.value),
                        subtitle = sub,
                    )
                }
            }
            TodayCardId.SPO2 -> {
                val sp = s.spo2
                if (sp == null) placeholderSpec(ctx, "血氧") else CompactCardSpec(
                    title = "血氧",
                    valueSpannable = styledValueUnit(ctx, "${sp.latest}", "%"),
                    lampText = E.spo2Lamp(sp.lowest),
                    subtitle = "最低 ${sp.lowest}%",
                )
            }
            else -> return missingCard(ctx, id)
        }

        val lampKind = lampKindFor(id, s)
        val card = MaterialCardView(ctx).apply {
            radius = dp(if (isFullWidth) 20 else 18).toFloat()
            cardElevation = dp(2).toFloat()
            setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_sheet))
            strokeWidth = 0
            isClickable = true
            isFocusable = true
            setOnClickListener { openDetail(id, s) }
        }
        val inner = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(if (isFullWidth) 15 else 13), dp(13), dp(if (isFullWidth) 15 else 13), dp(12))
        }

        // Top row: [15dp icon + title (weight 1f)] on left, [StatusLampView] flush right
        inner.addView(LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            )
            addView(ImageView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(5) }
                setImageResource(cardIconRes(id))
                setColorFilter(ContextCompat.getColor(ctx, R.color.vb_ink3))
            })
            addView(TextView(ctx).apply {
                text = spec.title
                textSize = 12.5f
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(4)
                }
            })
            spec.lampText?.let { lamp ->
                addView(VitaBridgeStatusLampView(ctx).apply {
                    setLamp(lampKind, lamp)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                })
            }
        })

        // Big numeral + smaller muted unit
        inner.addView(TextView(ctx).apply {
            text = spec.valueSpannable
            typeface = ResourcesCompat.getFont(ctx, R.font.vb_num_bold)
            fontFeatureSettings = "tnum"
            setTextColor(ContextCompat.getColor(ctx, if (spec.hasData) R.color.vb_ink else R.color.vb_ink3))
            includeFontPadding = false
            maxLines = 1
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        })

        // Secondary metric subtitle
        inner.addView(TextView(ctx).apply {
            text = spec.subtitle
            textSize = 12f
            setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        })

        // Bottom 5dp semantic segmented/progress bar
        inner.addView(VitaBridgeSegmentedBarView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(5)
            ).apply { topMargin = dp(9) }
            if (spec.hasData) {
                configureBar(id, s, this)
            } else {
                setProgress(0f, R.color.vb_sunk)
            }
        })

        card.addView(inner)
        return card
    }

    private fun wideCard(ctx: Context, id: VitaBridgeTodayLayoutEngine.TodayCardId, s: TodaySnapshot): View {
        // Odd trailing compact card promoted to full width by the layout engine
        if (!id.defaultWide) {
            return compactCard(ctx, id, s, isFullWidth = true)
        }
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        val card = MaterialCardView(ctx).apply {
            radius = dp(20).toFloat()
            cardElevation = dp(2).toFloat()
            setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_sheet))
            strokeWidth = 0
            isClickable = true
            isFocusable = true
            setOnClickListener { openDetail(id, s) }
        }
        val inner = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(15), dp(14), dp(15), dp(13))
        }
        when (id) {
            TodayCardId.SLEEP -> {
                val sl = s.sleep
                // Header: [icon + 睡眠 + score badge right beside title] on left, [bedtime – wake time] flush right
                inner.addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    addView(ImageView(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(6) }
                        setImageResource(R.drawable.ic_vb_moon)
                        setColorFilter(ContextCompat.getColor(ctx, R.color.vb_ink3))
                    })
                    addView(TextView(ctx).apply {
                        text = "睡眠"
                        textSize = 12.5f
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                        includeFontPadding = false
                    })
                    if (sl != null && sl.score > 0) {
                        addView(VitaBridgeStatusLampView(ctx).apply {
                            setLamp(VitaBridgeStatusLampView.Kind.OK, VitaBridgeTodayLayoutEngine.sleepLamp(sl.score))
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                            ).apply { marginStart = dp(8) }
                        })
                    }
                    addView(View(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
                    })
                    if (sl != null && sl.startEpochMs != null && sl.endEpochMs != null) {
                        val zone = ZoneId.systemDefault()
                        val startStr = TIME_FMT.format(Instant.ofEpochMilli(sl.startEpochMs).atZone(zone))
                        val endStr = TIME_FMT.format(Instant.ofEpochMilli(sl.endEpochMs).atZone(zone))
                        addView(TextView(ctx).apply {
                            text = "$startStr – $endStr"
                            textSize = 12.5f
                            setTypeface(null, Typeface.BOLD)
                            fontFeatureSettings = "tnum"
                            setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                            includeFontPadding = false
                        })
                    }
                })

                if (sl == null) {
                    inner.addView(TextView(ctx).apply {
                        text = styledValueUnit(ctx, "--", "")
                        typeface = ResourcesCompat.getFont(ctx, R.font.vb_num_bold)
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                        includeFontPadding = false
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(8) }
                    })
                    inner.addView(TextView(ctx).apply {
                        text = "当日暂无睡眠记录"
                        textSize = 12f
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                        includeFontPadding = false
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(4) }
                    })
                    inner.addView(VitaBridgeSegmentedBarView(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(6)
                        ).apply { topMargin = dp(10) }
                        setProgress(0f, R.color.vb_sunk)
                    })
                } else {
                    // Hero duration on left + awake episode count & duration on right
                    val awakeText = when {
                        sl.awakeCount > 0 && sl.awakeMinutes > 0 -> "清醒 ${sl.awakeCount} 次 · ${minutesLabel(sl.awakeMinutes)}"
                        sl.awakeCount > 0 -> "清醒 ${sl.awakeCount} 次"
                        sl.awakeMinutes > 0 -> "清醒 ${minutesLabel(sl.awakeMinutes)}"
                        else -> "全程未醒"
                    }
                    inner.addView(LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.BOTTOM
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(8) }
                        addView(TextView(ctx).apply {
                            text = styledHoursMinutes(ctx, sl.totalMinutes / 60, sl.totalMinutes % 60)
                            typeface = ResourcesCompat.getFont(ctx, R.font.vb_num_bold)
                            fontFeatureSettings = "tnum"
                            setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
                            includeFontPadding = false
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        })
                        addView(TextView(ctx).apply {
                            text = awakeText
                            textSize = 12f
                            setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                            includeFontPadding = false
                            setPadding(0, 0, 0, dp(4))
                        })
                    })

                    // 4-stage full-width breakdown row: 深睡 · 浅睡 · REM · 清醒
                    val stageItems = listOf(
                        Triple("深睡", sl.deepMinutes, R.color.vb_stage_deep),
                        Triple("浅睡", sl.lightMinutes, R.color.vb_stage_light),
                        Triple("REM", sl.remMinutes, R.color.vb_stage_rem),
                        Triple("清醒", sl.awakeMinutes, R.color.vb_stage_awake),
                    )
                    inner.addView(LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(10) }
                        stageItems.forEachIndexed { idx, (stageLabel, mins, colorRes) ->
                            addView(LinearLayout(ctx).apply {
                                orientation = LinearLayout.VERTICAL
                                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                                    if (idx > 0) marginStart = dp(6)
                                }
                                addView(LinearLayout(ctx).apply {
                                    orientation = LinearLayout.HORIZONTAL
                                    gravity = Gravity.CENTER_VERTICAL
                                    addView(View(ctx).apply {
                                        layoutParams = LinearLayout.LayoutParams(dp(6), dp(6)).apply { marginEnd = dp(4) }
                                        background = GradientDrawable().apply {
                                            shape = GradientDrawable.OVAL
                                            setColor(ContextCompat.getColor(ctx, colorRes))
                                        }
                                    })
                                    addView(TextView(ctx).apply {
                                        text = stageLabel
                                        textSize = 12f
                                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                                        includeFontPadding = false
                                    })
                                })
                                addView(TextView(ctx).apply {
                                    text = if (mins > 0) minutesLabel(mins) else "0 分"
                                    textSize = 12.5f
                                    setTypeface(null, Typeface.BOLD)
                                    fontFeatureSettings = "tnum"
                                    setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                                    includeFontPadding = false
                                    setPadding(dp(10), dp(2), 0, 0)
                                })
                            })
                        }
                    })

                    // Bottom 6dp 4-color segmented bar
                    inner.addView(VitaBridgeSegmentedBarView(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(6)
                        ).apply { topMargin = dp(10) }
                        configureBar(TodayCardId.SLEEP, s, this)
                    })
                }
            }
            TodayCardId.WEIGHT -> {
                val w = s.weight
                if (w == null) {
                    inner.addView(LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        addView(ImageView(ctx).apply {
                            layoutParams = LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(6) }
                            setImageResource(R.drawable.ic_vb_scale)
                            setColorFilter(ContextCompat.getColor(ctx, R.color.vb_ink3))
                        })
                        addView(TextView(ctx).apply {
                            text = "体重与体成分"
                            textSize = 12.5f
                            setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                            includeFontPadding = false
                        })
                    })
                    inner.addView(TextView(ctx).apply {
                        text = styledValueUnit(ctx, "--", "kg")
                        typeface = ResourcesCompat.getFont(ctx, R.font.vb_num_bold)
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                        includeFontPadding = false
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(8) }
                    })
                    inner.addView(TextView(ctx).apply {
                        text = "暂无近期称重记录"
                        textSize = 12f
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                        includeFontPadding = false
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(4) }
                    })
                } else {
                val timeLabel = formatWeighTime(w.timestampMs)
                // Header: icon + title left, real weigh-in time right
                inner.addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    addView(ImageView(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(6) }
                        setImageResource(R.drawable.ic_vb_scale)
                        setColorFilter(ContextCompat.getColor(ctx, R.color.vb_ink3))
                    })
                    addView(TextView(ctx).apply {
                        text = "体重与体成分"
                        textSize = 12.5f
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                        includeFontPadding = false
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    addView(TextView(ctx).apply {
                        text = timeLabel
                        textSize = 12f
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                        includeFontPadding = false
                    })
                })

                val main = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(8) }
                }
                val leftCol = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
                leftCol.addView(TextView(ctx).apply {
                    text = styledValueUnit(ctx, VitaBridgeTodayLayoutEngine.formatDecimal(w.weightKg), "kg")
                    typeface = ResourcesCompat.getFont(ctx, R.font.vb_num_bold)
                    fontFeatureSettings = "tnum"
                    setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
                    includeFontPadding = false
                })
                w.delta7dKg?.let { delta ->
                    leftCol.addView(VitaBridgeStatusLampView(ctx).apply {
                        setLamp(VitaBridgeStatusLampView.Kind.OK, VitaBridgeTodayLayoutEngine.weightLamp(delta))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(5) }
                    })
                }
                main.addView(leftCol)

                main.addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(14)
                        marginEnd = dp(8)
                    }
                    addView(metaLine(ctx, "体脂", w.bodyFatPercent?.let {
                        String.format(Locale.US, "%.1f%%", it)
                    } ?: "--"))
                    addView(metaLine(ctx, "肌肉", w.muscleMassKg?.let {
                        String.format(Locale.US, "%.1f kg", it)
                    } ?: "--").apply {
                        (layoutParams as? LinearLayout.LayoutParams)?.topMargin = dp(3)
                    })
                })
                if (w.sparkPoints.size >= 2) {
                    main.addView(VitaBridgeMiniSparkView(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(96), dp(36))
                        setPoints(w.sparkPoints)
                    })
                }
                inner.addView(main)
                }
            }
            TodayCardId.WORKOUT -> {
                val w = s.workout ?: return missingCard(ctx, id)
                val row = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                }
                // Left 38dp rounded icon squircle (amber for strength/gym, leaf green for walk/cardio)
                val iconTile = FrameLayout(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
                    background = GradientDrawable().apply {
                        cornerRadius = dp(13).toFloat()
                        setColor(ContextCompat.getColor(ctx, if (w.isStrength) R.color.vb_amber_tint else R.color.vb_leaf_tint))
                    }
                }
                iconTile.addView(ImageView(ctx).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(19), dp(19), Gravity.CENTER)
                    setImageResource(if (w.isStrength) R.drawable.ic_vb_tab_workouts else R.drawable.ic_vb_run)
                    setColorFilter(ContextCompat.getColor(ctx, if (w.isStrength) R.color.vb_amber_ink else R.color.vb_leaf_ink))
                })

                // Middle title + meta
                val midCol = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(11)
                        marginEnd = dp(8)
                    }
                }
                midCol.addView(TextView(ctx).apply {
                    text = w.title
                    textSize = 14f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                })
                midCol.addView(TextView(ctx).apply {
                    text = w.meta
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(0, dp(2), 0, 0)
                })

                // Right kcal + source
                val rightCol = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.END
                }
                w.calories?.let { cal ->
                    rightCol.addView(TextView(ctx).apply {
                        text = styledValueUnit(ctx, VitaBridgeTodayLayoutEngine.formatCount(cal), "kcal", valueSp = 18f, unitSp = 11.5f)
                        typeface = ResourcesCompat.getFont(ctx, R.font.vb_num_bold)
                        fontFeatureSettings = "tnum"
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
                        includeFontPadding = false
                    })
                }
                rightCol.addView(TextView(ctx).apply {
                    text = w.source
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                    maxLines = 1
                    setPadding(0, dp(2), 0, 0)
                })

                row.addView(iconTile)
                row.addView(midCol)
                row.addView(rightCol)
                inner.addView(row)
            }
            TodayCardId.GOALS -> {
                val g = s.goals
                if (g == null) {
                    inner.addView(LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        addView(ImageView(ctx).apply {
                            layoutParams = LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(6) }
                            setImageResource(R.drawable.ic_done_all)
                            setColorFilter(ContextCompat.getColor(ctx, R.color.vb_ink3))
                        })
                        addView(TextView(ctx).apply {
                            text = "今日目标"
                            textSize = 12.5f
                            setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                            includeFontPadding = false
                        })
                    })
                    inner.addView(TextView(ctx).apply {
                        text = "当日暂无目标数据"
                        textSize = 12f
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                        includeFontPadding = false
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(8) }
                    })
                } else {
                // Header: icon + 今日目标 on left, [连续 N 天 pill + numeric lamp] flush right
                inner.addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                    addView(ImageView(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(15), dp(15)).apply { marginEnd = dp(6) }
                        setImageResource(R.drawable.ic_done_all)
                        setColorFilter(ContextCompat.getColor(ctx, R.color.vb_ink3))
                    })
                    addView(TextView(ctx).apply {
                        text = "今日目标"
                        textSize = 12.5f
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                        includeFontPadding = false
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    if (g.streakDays > 0) {
                        addView(TextView(ctx).apply {
                            text = "连续 ${g.streakDays} 天"
                            textSize = 12f
                            setTypeface(null, Typeface.BOLD)
                            setTextColor(ContextCompat.getColor(ctx, R.color.vb_teal_ink))
                            includeFontPadding = false
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                            ).apply { marginEnd = dp(8) }
                            background = GradientDrawable().apply {
                                cornerRadius = dp(99).toFloat()
                                setColor(ContextCompat.getColor(ctx, R.color.vb_teal_tint))
                            }
                            setPadding(dp(8), dp(2), dp(8), dp(2))
                        })
                    }
                    val goalLampKind = if (g.metCount >= g.totalCount && g.totalCount > 0) {
                        VitaBridgeStatusLampView.Kind.OK
                    } else {
                        VitaBridgeStatusLampView.Kind.ACTIVE
                    }
                    addView(VitaBridgeStatusLampView(ctx).apply {
                        setLamp(goalLampKind, VitaBridgeTodayLayoutEngine.goalsLamp(g.metCount, g.totalCount))
                    })
                })

                val body = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(10) }
                }
                body.addView(VitaBridgeCompactGoalRingsView(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(84), dp(84))
                    setRings(g.items.map { VitaBridgeCompactGoalRingsView.Ring(it.fraction, it.colorRes) })
                })
                val rows = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(16)
                    }
                }
                val numBold = ResourcesCompat.getFont(ctx, R.font.vb_num_bold)
                g.items.forEachIndexed { idx, item ->
                    rows.addView(LinearLayout(ctx).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { if (idx > 0) topMargin = dp(5) }
                        addView(View(ctx).apply {
                            layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(6) }
                            background = GradientDrawable().apply {
                                cornerRadius = dp(2).toFloat()
                                setColor(ContextCompat.getColor(ctx, item.colorRes))
                            }
                        })
                        addView(TextView(ctx).apply {
                            text = item.label
                            textSize = 12f
                            setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                            includeFontPadding = false
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        })
                        addView(TextView(ctx).apply {
                            text = item.valueText
                            textSize = 16f
                            typeface = numBold
                            fontFeatureSettings = "tnum"
                            setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
                            includeFontPadding = false
                        })
                        if (item.targetText.isNotEmpty()) {
                            addView(TextView(ctx).apply {
                                text = item.targetText
                                textSize = 12f
                                fontFeatureSettings = "tnum"
                                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                                includeFontPadding = false
                                setPadding(dp(2), 0, 0, 0)
                            })
                        }
                    })
                }
                body.addView(rows)
                inner.addView(body)
                }
            }
            else -> return missingCard(ctx, id)
        }
        card.addView(inner)
        return card
    }

    private fun cardIconRes(id: TodayCardId): Int = when (id) {
        TodayCardId.KCAL -> R.drawable.ic_calories
        TodayCardId.HR -> R.drawable.ic_vb_heart
        TodayCardId.SLEEP -> R.drawable.ic_vb_moon
        TodayCardId.HRV -> R.drawable.ic_vb_chart
        TodayCardId.STEPS -> R.drawable.ic_steps
        TodayCardId.DISTANCE -> R.drawable.ic_distance
        TodayCardId.ACTIVE_TIME -> R.drawable.ic_timer
        TodayCardId.STRESS -> R.drawable.ic_stress
        TodayCardId.SPO2 -> R.drawable.ic_spo2
        TodayCardId.GOALS -> R.drawable.ic_done_all
        TodayCardId.WEIGHT -> R.drawable.ic_vb_scale
        TodayCardId.WORKOUT -> R.drawable.ic_vb_tab_workouts
    }

    private fun styledValueUnit(
        ctx: Context,
        value: String,
        unit: String,
        valueSp: Float = 31f,
        unitSp: Float = 12f,
    ): CharSequence {
        val sb = SpannableStringBuilder(value)
        sb.setSpan(AbsoluteSizeSpan(valueSp.toInt(), true), 0, value.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        if (unit.isNotBlank()) {
            val start = sb.length
            sb.append(" ").append(unit)
            sb.setSpan(AbsoluteSizeSpan(unitSp.toInt(), true), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(StyleSpan(Typeface.NORMAL), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            sb.setSpan(
                ForegroundColorSpan(ContextCompat.getColor(ctx, R.color.vb_ink3)),
                start,
                sb.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
        return sb
    }

    private fun styledHoursMinutes(ctx: Context, hours: Int, minutes: Int): CharSequence {
        val hStr = hours.toString()
        val mStr = String.format(Locale.US, "%02d", minutes)
        val sb = SpannableStringBuilder()
        sb.append(hStr)
        sb.setSpan(AbsoluteSizeSpan(31, true), 0, hStr.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        val unitStart = sb.length
        sb.append("h")
        sb.setSpan(AbsoluteSizeSpan(13, true), unitStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(StyleSpan(Typeface.NORMAL), unitStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(
            ForegroundColorSpan(ContextCompat.getColor(ctx, R.color.vb_ink3)),
            unitStart,
            sb.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
        val minStart = sb.length
        sb.append(mStr)
        sb.setSpan(AbsoluteSizeSpan(31, true), minStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return sb
    }

    private fun formatWeighTime(timestampMs: Long): String {
        if (timestampMs <= 0L) return "体脂秤"
        val zone = ZoneId.systemDefault()
        val zdt = Instant.ofEpochMilli(timestampMs).atZone(zone)
        val hhmm = String.format(Locale.US, "%02d:%02d", zdt.hour, zdt.minute)
        val today = LocalDate.now(zone)
        val dayPrefix = when (zdt.toLocalDate()) {
            today -> if (zdt.hour < 12) "今晨 " else "今日 "
            today.minusDays(1) -> "昨日 "
            else -> "${zdt.monthValue}/${zdt.dayOfMonth} "
        }
        return "$dayPrefix$hhmm · 体脂秤"
    }

    private fun metaLine(ctx: Context, label: String, value: String): TextView = TextView(ctx).apply {
        val sb = SpannableStringBuilder(label).append(" ")
        val valStart = sb.length
        sb.append(value)
        sb.setSpan(StyleSpan(Typeface.BOLD), valStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(
            ForegroundColorSpan(ContextCompat.getColor(ctx, R.color.vb_ink2)),
            valStart,
            sb.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
        text = sb
        textSize = 12f
        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
        includeFontPadding = false
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    private fun minutesLabel(minutes: Int): String =
        if (minutes >= 60) "${minutes / 60}h ${String.format(Locale.US, "%02d", minutes % 60)}m"
        else "$minutes 分"

    private fun missingCard(ctx: Context, id: VitaBridgeTodayLayoutEngine.TodayCardId): View =
        TextView(ctx).apply { visibility = View.GONE }

    private fun lampKindFor(
        id: VitaBridgeTodayLayoutEngine.TodayCardId,
        s: TodaySnapshot,
    ): VitaBridgeStatusLampView.Kind = when (id) {
        TodayCardId.KCAL -> VitaBridgeStatusLampView.Kind.ACTIVE
        TodayCardId.STEPS -> {
            val st = s.steps
            if (st != null && st.goal > 0 && st.total >= st.goal) VitaBridgeStatusLampView.Kind.OK
            else VitaBridgeStatusLampView.Kind.ACTIVE
        }
        TodayCardId.DISTANCE -> {
            val d = s.distance
            if (d != null && d.goalMeters > 0 && d.meters >= d.goalMeters) VitaBridgeStatusLampView.Kind.OK
            else VitaBridgeStatusLampView.Kind.ACTIVE
        }
        TodayCardId.ACTIVE_TIME -> {
            val a = s.activeTime
            if (a != null && a.goalMinutes > 0 && a.minutes >= a.goalMinutes) VitaBridgeStatusLampView.Kind.OK
            else VitaBridgeStatusLampView.Kind.ACTIVE
        }
        else -> VitaBridgeStatusLampView.Kind.OK
    }

    private fun configureBar(id: VitaBridgeTodayLayoutEngine.TodayCardId, s: TodaySnapshot,
        bar: VitaBridgeSegmentedBarView) {
        when (id) {
            VitaBridgeTodayLayoutEngine.TodayCardId.KCAL -> {
                val k = s.kcal ?: return
                bar.setSegments(listOf(
                    VitaBridgeSegmentedBarView.Segment(k.resting.toFloat(), R.color.vb_kcal_rest, alpha = 200),
                    VitaBridgeSegmentedBarView.Segment(k.active.toFloat(), R.color.vb_coral),
                ))
            }
            VitaBridgeTodayLayoutEngine.TodayCardId.SLEEP -> {
                val sl = s.sleep ?: return
                bar.setSegments(listOf(
                    VitaBridgeSegmentedBarView.Segment(sl.deepMinutes.toFloat(), R.color.vb_stage_deep),
                    VitaBridgeSegmentedBarView.Segment(sl.lightMinutes.toFloat(), R.color.vb_stage_light),
                    VitaBridgeSegmentedBarView.Segment(sl.remMinutes.toFloat(), R.color.vb_stage_rem),
                    VitaBridgeSegmentedBarView.Segment(sl.awakeMinutes.toFloat(), R.color.vb_stage_awake),
                ))
            }
            VitaBridgeTodayLayoutEngine.TodayCardId.HR -> {
                val h = s.hr ?: return
                val start = ((h.min - 40f) / 140f).coerceIn(0.06f, 0.45f)
                val end = ((h.max - 40f) / 140f).coerceIn(start + 0.14f, 0.96f)
                bar.setRange(start, end, R.color.vb_coral)
            }
            VitaBridgeTodayLayoutEngine.TodayCardId.HRV -> {
                val h = s.hrv ?: return
                bar.setProgress((h.weeklyAverage / 100f).coerceIn(0f, 1f), R.color.vb_leaf)
            }
            VitaBridgeTodayLayoutEngine.TodayCardId.STEPS -> {
                val st = s.steps ?: return
                bar.setProgress(st.total / st.goal.coerceAtLeast(1).toFloat(), R.color.vb_teal)
            }
            VitaBridgeTodayLayoutEngine.TodayCardId.DISTANCE -> {
                val d = s.distance ?: return
                bar.setProgress(d.meters / d.goalMeters.coerceAtLeast(1), R.color.vb_distance)
            }
            VitaBridgeTodayLayoutEngine.TodayCardId.ACTIVE_TIME -> {
                val a = s.activeTime ?: return
                bar.setProgress(a.minutes / a.goalMinutes.coerceAtLeast(1).toFloat(), R.color.vb_violet)
            }
            VitaBridgeTodayLayoutEngine.TodayCardId.STRESS -> {
                val st = s.stress ?: return
                bar.setProgress(st.value / 100f, R.color.vb_leaf)
            }
            VitaBridgeTodayLayoutEngine.TodayCardId.SPO2 -> {
                val sp = s.spo2 ?: return
                bar.setProgress((sp.latest - 90) / 10f, R.color.vb_sky)
            }
            else -> bar.setProgress(0f, R.color.vb_sunk)
        }
    }

    // ---------------- Navigation ----------------

    private fun openDetail(id: VitaBridgeTodayLayoutEngine.TodayCardId, s: TodaySnapshot) {
        val ctx = requireContext()
        val ts = selectedDate.atStartOfDay(ZoneId.systemDefault()).toEpochSecond().toInt()
        when (id) {
            VitaBridgeTodayLayoutEngine.TodayCardId.KCAL ->
                startActivity(VitaBridgeEnergyDetailActivity.createIntent(ctx, ts))
            VitaBridgeTodayLayoutEngine.TodayCardId.WEIGHT ->
                startActivity(VitaBridgeWeightDetailActivity.createIntent(ctx))
            TodayCardId.WORKOUT ->
                s.workout?.raw?.let { startActivity(VitaBridgeWorkoutDetailActivity.createIntent(ctx, it)) }
            else -> openChart(ctx, id, ts)
        }
    }

    private fun openChart(ctx: Context, id: VitaBridgeTodayLayoutEngine.TodayCardId, ts: Int) {
        val (tab, label) = when (id) {
            VitaBridgeTodayLayoutEngine.TodayCardId.HR -> "heartrate" to R.string.menuitem_hr
            VitaBridgeTodayLayoutEngine.TodayCardId.SLEEP -> "sleep" to R.string.menuitem_sleep
            VitaBridgeTodayLayoutEngine.TodayCardId.HRV -> "hrvstatus" to R.string.hrv
            VitaBridgeTodayLayoutEngine.TodayCardId.STEPS,
            VitaBridgeTodayLayoutEngine.TodayCardId.DISTANCE -> "stepsweek" to R.string.steps
            VitaBridgeTodayLayoutEngine.TodayCardId.ACTIVE_TIME -> "activity" to R.string.activity_list_summary_active_time
            VitaBridgeTodayLayoutEngine.TodayCardId.STRESS -> "stress" to R.string.menuitem_stress
            VitaBridgeTodayLayoutEngine.TodayCardId.SPO2 -> "spo2" to R.string.pref_header_spo2
            VitaBridgeTodayLayoutEngine.TodayCardId.GOALS -> "activity" to R.string.widget_goals_title
            else -> return
        }
        val device = snapshot?.devices?.firstOrNull() ?: GBApplication.app().deviceManager.devices.firstOrNull()
        if (device == null) {
            MaterialAlertDialogBuilder(ctx)
                .setMessage(R.string.no_supported_devices_found)
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }
        val intent = Intent(ctx, ActivityChartsActivity::class.java).apply {
            putExtra(GBDevice.EXTRA_DEVICE, device)
            putExtra(ActivityChartsActivity.EXTRA_SINGLE_FRAGMENT_NAME, tab)
            putExtra(ActivityChartsActivity.EXTRA_ACTIONBAR_TITLE, ctx.getString(label))
            putExtra(ActivityChartsActivity.EXTRA_TIMESTAMP, ts)
        }
        ctx.startActivity(intent)
    }

    // ---------------- Bottom status / hint ----------------

    private fun renderBridgeStatus() {
        val binding = _binding ?: return
        val ctx = context ?: return
        val prefs = VitaBridgePrefs(ctx)
        val store = VitaBridgeHealthStore(ctx)
        val devices = GBApplication.app().deviceManager.devices
        val wh = store.getSinkHealth(VitaBridgePrefs.SINK_WEBHOOK)
        val saf = store.getSinkHealth(VitaBridgePrefs.SINK_SAF)
        val whActive = prefs.webhookEnabled && prefs.webhookUrl.isNotBlank()
        val safActive = prefs.safEnabled && prefs.safTreeUri.isNotBlank()
        val warnCount = store.countActionNeededSinks(prefs)

        when {
            warnCount > 0 -> {
                binding.vbTodayBridgeLamp.setLamp(VitaBridgeStatusLampView.Kind.WARN, "需处理")
                binding.vbTodayBridgeCard.strokeColor = ContextCompat.getColor(ctx, R.color.vb_amber_border)
                binding.vbTodayBridgeCard.setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_amber_wash))
                val code = if (whActive && wh.needsAttention) {
                    wh.httpCode?.let { "HTTP $it" } ?: VitaBridgeUiMode.formatSinkErrorKind(wh.errorKind)
                } else {
                    VitaBridgeUiMode.formatSinkErrorKind(saf.errorKind)
                }
                binding.vbTodayBridgeDetail.text = "出口 · $code"
                binding.vbTodayBridgeDetail.setTextColor(ContextCompat.getColor(ctx, R.color.vb_amber_ink))
            }
            devices.isEmpty() && !whActive && !safActive -> {
                binding.vbTodayBridgeLamp.setLamp(VitaBridgeStatusLampView.Kind.OFF, "待设置")
                binding.vbTodayBridgeCard.strokeColor = Color.TRANSPARENT
                binding.vbTodayBridgeCard.setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_sheet))
                val done = (if (devices.isNotEmpty()) 1 else 0) + (if (whActive || safActive) 1 else 0)
                binding.vbTodayBridgeDetail.text = "已完成 $done / 3 项 ›"
                binding.vbTodayBridgeDetail.setTextColor(ContextCompat.getColor(ctx, R.color.vb_teal_ink))
            }
            else -> {
                binding.vbTodayBridgeLamp.setLamp(VitaBridgeStatusLampView.Kind.OK, "同步正常")
                binding.vbTodayBridgeCard.strokeColor = Color.TRANSPARENT
                binding.vbTodayBridgeCard.setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_sheet))
                val latest = listOfNotNull(
                    wh.takeIf { whActive && it.lastSuccessMs > 0L },
                    saf.takeIf { safActive && it.lastSuccessMs > 0L },
                ).maxByOrNull { it.lastSuccessMs }
                if (latest != null) {
                    val time = TIME_FMT.format(Instant.ofEpochMilli(latest.lastSuccessMs)
                        .atZone(ZoneId.systemDefault()))
                    binding.vbTodayBridgeDetail.text = getString(R.string.vb_bridge_ok_detail, time, latest.lastRecordCount)
                    binding.vbTodayBridgeDetail.setTextColor(ContextCompat.getColor(ctx, R.color.vb_leaf_ink))
                } else {
                    binding.vbTodayBridgeDetail.setText(R.string.vb_bridge_idle_detail)
                    binding.vbTodayBridgeDetail.setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                }
            }
        }
    }

    private fun renderHint() {
        val binding = _binding ?: return
        val prefs = VitaBridgePrefs(requireContext())
        binding.vbTodayPresetHint.isVisible = !prefs.todayPresetHintDismissed &&
            prefs.todayCardOrder.isEmpty()
        binding.vbTodayPresetHintText.setText(
            when (prefs.todayPreset) {
                "gym" -> "可切换首页视图 · 健身 · 体成分 ›"
                "recovery" -> "可切换首页视图 · 睡眠 · 恢复 ›"
                else -> "可切换首页视图 · 日常散步党 ›"
            }
        )
    }

    private fun openManagerSheet(showHintDismiss: Boolean = false) {
        if (showHintDismiss) {
            VitaBridgePrefs(requireContext()).todayPresetHintDismissed = true
            _binding?.vbTodayPresetHint?.isVisible = false
        }
        VitaBridgeTodayManagerSheet.show(requireContext()) {
            renderHint()
            snapshot?.let { renderCards(it) }
            refreshSnapshot()
        }
    }

    private fun showQuickSetupDialog() {
        val ctx = requireContext()
        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.vb_bridge_setup_title)
            .setItems(arrayOf("连接 Health Connect", "发现新设备", "数据出口设置")) { _, which ->
                when (which) {
                    0 -> requestHealthConnect.launch(Intent(ctx, VitaBridgeHealthConnectActivity::class.java))
                    1 -> requestHealthConnect.launch(Intent(ctx, DiscoveryActivityV2::class.java))
                    2 -> requestHealthConnect.launch(Intent(ctx, VitaBridgeDataOutletsActivity::class.java))
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    override fun onVitaBridgeTabReselected() {
        _binding?.vbTodayScroll?.smoothScrollTo(0, 0)
        if (selectedDate != LocalDate.now()) selectDate(LocalDate.now())
    }

    companion object {
        private val TIME_FMT = DateTimeFormatter.ofPattern("HH:mm")

        fun weekdayShort(dow: DayOfWeek): String = when (dow) {
            DayOfWeek.MONDAY -> "一"
            DayOfWeek.TUESDAY -> "二"
            DayOfWeek.WEDNESDAY -> "三"
            DayOfWeek.THURSDAY -> "四"
            DayOfWeek.FRIDAY -> "五"
            DayOfWeek.SATURDAY -> "六"
            DayOfWeek.SUNDAY -> "日"
        }
    }
}
