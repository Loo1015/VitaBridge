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
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.util.AttributeSet
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import androidx.documentfile.provider.DocumentFile
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.flexbox.FlexDirection
import com.google.android.flexbox.FlexWrap
import com.google.android.flexbox.FlexboxLayout
import com.google.android.material.card.MaterialCardView
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.discovery.DiscoveryActivityV2
import nodomain.freeyourgadget.gadgetbridge.databinding.FragmentVbWorkoutsBinding
import nodomain.freeyourgadget.gadgetbridge.vitabridge.AssembledWorkoutsResult
import nodomain.freeyourgadget.gadgetbridge.vitabridge.UnifiedWorkout
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSafExporter
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScheduler
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWorkoutAssembler
import nodomain.freeyourgadget.gadgetbridge.vitabridge.WeeklyWorkoutStats
import nodomain.freeyourgadget.gadgetbridge.vitabridge.WorkoutCategory
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.VitaBridgeImportedHistoryDb
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.ingest.ImportResult
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.ingest.ScanStatus
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.ingest.ScanSummary
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.ingest.VitaBridgeImportedWorkoutStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.ingest.VitaBridgeWorkoutInboxScanner
import java.text.NumberFormat
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** Case-insensitive substring match over title, source and notes (which include strength exercise names). */
internal fun matchesWorkoutSearchQuery(workout: UnifiedWorkout, query: String): Boolean {
    if (query.isBlank()) return true
    val needle = query.trim().lowercase()
    return listOf(workout.title, workout.sourceLabel, workout.notes.orEmpty())
        .any { it.lowercase().contains(needle) }
}

internal fun formatWorkoutHeartRateSummary(
    context: Context,
    average: Int?,
    maximum: Int?,
    highlightValues: Boolean = false,
): CharSequence = SpannableStringBuilder().apply {
    fun appendMetric(labelRes: Int, value: Int, colorRes: Int) {
        if (isNotEmpty()) append(" · ")
        append(context.getString(labelRes).trim()).append(' ')
        val start = length
        append(value.toString())
        if (highlightValues) {
            setSpan(
                ForegroundColorSpan(ContextCompat.getColor(context, colorRes)),
                start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
    }
    average?.let { appendMetric(R.string.vb_ui_s_8ca77201, it, R.color.vb_ink) }
    maximum?.let { appendMetric(R.string.vb_ui_s_32f35f37, it, R.color.vb_orange) }
    if (isNotEmpty()) append(" bpm")
}

internal fun FragmentVbWorkoutsBinding.renderWeeklyWorkoutTotals(stats: WeeklyWorkoutStats) {
    val ctx = root.context
    val numFmt = NumberFormat.getIntegerInstance(Locale.US)
    vbWkStatCount.text = buildValueWithUnit(
        ctx, stats.sessionCount.toString(), ctx.getString(R.string.vb_ui_s_793578ec).replace(' ', '\u00A0'),
    )
    vbWkStatDuration.text = String.format(Locale.US, "%d:%02d", stats.totalMinutes / 60, stats.totalMinutes % 60)
    vbWkStatKcal.text = buildValueWithUnit(ctx, numFmt.format(stats.totalCaloriesKcal), "\u00A0kcal")

    // Strength-only weeks can show average HR in place of distance.
    val avgHr = stats.avgHeartRateBpm
    when {
        stats.totalDistanceKm > 0.05 -> {
            vbWkStatDistCell.isVisible = true
            vbWkStatDistLabel.setText(R.string.vb_workouts_distance)
            vbWkStatDist.text = buildValueWithUnit(ctx, String.format(Locale.US, "%.1f", stats.totalDistanceKm), "\u00A0km")
        }
        avgHr != null -> {
            vbWkStatDistCell.isVisible = true
            vbWkStatDistLabel.setText(R.string.vb_ui_s_87c943d5)
            vbWkStatDist.text = buildValueWithUnit(ctx, avgHr.toString(), "\u00A0bpm")
        }
        else -> vbWkStatDistCell.isVisible = false
    }
}

private fun buildValueWithUnit(ctx: Context, value: String, unit: String, unitSizeSp: Int = 12): CharSequence {
    val sb = SpannableStringBuilder(value)
    if (unit.isNotEmpty()) {
        val start = sb.length
        sb.append(unit)
        sb.setSpan(AbsoluteSizeSpan(unitSizeSp, true), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(
            ForegroundColorSpan(ContextCompat.getColor(ctx, R.color.vb_ink3)),
            start,
            sb.length,
            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
        )
    }
    return sb
}

internal fun buildWorkoutFilterPanel(
    context: Context,
    selected: WorkoutCategory?,
    label: (WorkoutCategory?) -> String,
    onSelect: (WorkoutCategory?) -> Unit,
): MaterialCardView {
    val dp = { value: Int -> VitaBridgeUiMode.dp(context, value) }
    val teal = ContextCompat.getColor(context, R.color.vb_teal_ink)
    val rows = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(4), 0, dp(4))
    }
    (listOf(null) + WorkoutCategory.entries).forEachIndexed { index, category ->
        if (index > 0) rows.addView(VitaBridgeSurfaces.divider(context))
        val checked = category == selected
        val row = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(44)
            setPaddingRelative(dp(14), dp(6), dp(14), dp(6))
            isSelected = checked
            isFocusable = true
            if (checked) setBackgroundColor(ContextCompat.getColor(context, R.color.vb_teal_tint))
            VitaBridgeUiMode.applyRippleForeground(this)
            setOnClickListener { onSelect(category) }
        }
        row.addView(TextView(context).apply {
            text = label(category)
            textSize = 14f
            setTextColor(if (checked) teal else ContextCompat.getColor(context, R.color.vb_ink))
            if (checked) setTypeface(typeface, Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        if (checked) {
            row.addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_vb_check)
                setColorFilter(teal)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(18), dp(18)).apply { marginStart = dp(8) })
        }
        rows.addView(row, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
    return VitaBridgeSurfaces.card(context).apply {
        cardElevation = dp(8).toFloat()
        strokeWidth = dp(1)
        clipToOutline = true
        addView(ScrollView(context).apply { addView(rows) }, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    }
}

/**
 * VitaBridge Tab 2 ("运动"):
 * Shows a full-week overview above the reverse-chronological, filterable workout list.
 */
class VitaBridgeWorkoutsFragment : Fragment(), VitaBridgeScrollableTab {
    private var _binding: FragmentVbWorkoutsBinding? = null

    private var selectedCategory: WorkoutCategory? = null
    private var searchQuery: String = ""
    private var weekReferenceDate: LocalDate = LocalDate.now()
    private var lastResult: AssembledWorkoutsResult? = null
    private var loadJob: Job? = null
    private var inboxScanJob: Job? = null
    private var importJob: Job? = null
    private var latestImportedJumpJob: Job? = null
    private var filterSnackbar: Snackbar? = null

    private val openDocumentsLauncher = registerForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) importPickedDocuments(uris)
    }

    private val openTreeLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) handlePickedInboxTree(uri)
    }
    /** Programmatic host for the this-week vs last-week delta pills. */
    private var weeklyDeltaBadges: FlexboxLayout? = null
    private var searchBarHandle: VitaBridgeSearchBar.Handle? = null
    /** Cached vb_num typefaces to avoid repeated font resource lookups per workout card. */
    private var numTypefaceLoaded = false
    private var cachedNumTypeface: Typeface? = null
    private var cachedNumBoldTypeface: Typeface? = null
    /** Day header views by date, so the 7-day bar strip can scroll the list to its group. */
    private val dayHeaderViews = mutableMapOf<LocalDate, View>()

    private fun ensureNumTypefaces(ctx: Context) {
        if (numTypefaceLoaded) return
        val base = ResourcesCompat.getFont(ctx, R.font.vb_num)
        cachedNumTypeface = base
        cachedNumBoldTypeface = Typeface.create(base, Typeface.BOLD)
        numTypefaceLoaded = true
    }

    private fun numTypeface(ctx: Context): Typeface? {
        ensureNumTypefaces(ctx)
        return cachedNumTypeface
    }

    private fun numBoldTypeface(ctx: Context): Typeface? {
        ensureNumTypefaces(ctx)
        return cachedNumBoldTypeface
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val binding = FragmentVbWorkoutsBinding.inflate(inflater, container, false)
        _binding = binding

        // Main shell (main_content) draws the full-bleed paper/glow canvas from y=0 behind the status bar.
        binding.vbWorkoutsScroll.background = null
        VitaBridgeUiMode.applySystemTopPadding(binding.vbWorkoutsContent, extraTopDp = 8)
        VitaBridgeUiMode.applyRippleForeground(binding.vbWorkoutsBtnCalendar, cornerRadiusDp = 16)
        binding.vbWorkoutsFilterVisual.isDuplicateParentStateEnabled = true
        VitaBridgeUiMode.applyRippleForeground(binding.vbWorkoutsFilterVisual, cornerRadiusDp = 16)
        VitaBridgeUiMode.applyRippleForeground(binding.vbWkBtnPrevWeek)
        VitaBridgeUiMode.applyRippleForeground(binding.vbWkBtnNextWeek)

        binding.vbWorkoutsBtnCalendar.setOnClickListener { openWeekPicker() }
        binding.vbWorkoutsFilterPill.setOnClickListener { openFilterMenu(it) }
        attachHeaderImportAction(binding)
        renderFilter(binding)

        val search = VitaBridgeSearchBar.create(
            requireContext(),
            getString(R.string.vb_r2_dtl_workout_search_hint),
            bottomMarginDp = 0
        )
        binding.vbWorkoutsSearchHost.addView(search.card)
        searchBarHandle = search
        search.onQueryChanged { query ->
            searchQuery = query
            lastResult?.let(::renderWorkoutList)
        }

        binding.vbWkBtnPrevWeek.setOnClickListener { shiftWeek(-1) }
        binding.vbWkBtnNextWeek.setOnClickListener { shiftWeek(+1) }
        binding.vbWkWeekLabel.setOnClickListener {
            if (weekReferenceDate != LocalDate.now()) {
                weekReferenceDate = LocalDate.now()
                reloadData()
            }
        }

        binding.vbWkSummaryCard.onWeekSwipe = ::shiftWeek

        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                VitaBridgeWorkoutCache.invalidations.collect { reloadData() }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        triggerInboxAutoScan(force = false, showToastOnResult = false)
    }

    override fun onPause() {
        loadJob?.cancel()
        inboxScanJob?.cancel()
        latestImportedJumpJob?.cancel()
        dismissFilterSnackbar()
        super.onPause()
    }

    override fun onDestroyView() {
        loadJob?.cancel()
        loadJob = null
        inboxScanJob?.cancel()
        inboxScanJob = null
        importJob?.cancel()
        importJob = null
        latestImportedJumpJob?.cancel()
        latestImportedJumpJob = null
        dismissFilterSnackbar()
        dayHeaderViews.clear()
        weeklyDeltaBadges = null
        searchBarHandle = null
        searchQuery = ""
        lastResult = null
        _binding = null
        super.onDestroyView()
    }

    override fun onVitaBridgeTabReselected() {
        _binding?.vbWorkoutsScroll?.smoothScrollTo(0, 0)
    }

    private fun reloadData() {
        val binding = _binding ?: return
        val ctx = binding.root.context
        val appCtx = VitaBridgeTodaySnapshotLoader.localizedAppContext(ctx)
        val week = weekReferenceDate
        loadJob?.cancel()
        val cached = VitaBridgeWorkoutCache.peek(week, ctx)
        binding.vbWorkoutsProgress.isVisible = cached == null
        cached?.let { renderResult(it.result) }
        if (cached?.isFresh == true) return

        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            val result = VitaBridgeWorkoutCache.load(appCtx, week)
            binding.vbWorkoutsProgress.isVisible = false
            result?.let(::renderResult)
        }
    }

    private fun renderResult(result: AssembledWorkoutsResult) {
        if (lastResult === result) return
        lastResult = result
        renderWeeklySummary(result.weeklyStats)
        renderWorkoutList(result)
    }

    private fun renderWorkoutList(result: AssembledWorkoutsResult) {
        val binding = _binding ?: return
        val ctx = binding.root.context
        val category = selectedCategory
        val filtered = result.workouts.filter { workout ->
            (category == null || workout.category == category) &&
                matchesWorkoutSearchQuery(workout, searchQuery)
        }
        binding.vbWorkoutsListTitle.text = if (filtered.isEmpty()) {
            getString(R.string.vb_workouts_list_title)
        } else {
            getString(R.string.vb_workouts_list_title_count, filtered.size)
        }

        val container = binding.vbWorkoutsListContainer
        container.removeAllViews()
        dayHeaderViews.clear()
        latestImportedJumpJob?.cancel()

        binding.vbWorkoutsEmptyContainer.isVisible = filtered.isEmpty()
        binding.vbWorkoutsEmptyActions.removeAllViews()
        if (filtered.isEmpty()) {
            renderEmptyState(binding, result, category)
            return
        }

        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val grouped = filtered.groupBy {
            Instant.ofEpochMilli(it.startTimeMs).atZone(zone).toLocalDate()
        }

        // Boundary between the week shown in the summary card and any older records kept
        // in the list for context; a light label keeps the two zones legible.
        val weekMonday = result.weeklyStats.weekStart
        var insertedEarlierLabel = false

        var firstGroup = true
        for ((date, items) in grouped) {
            if (!insertedEarlierLabel && date.isBefore(weekMonday)) {
                container.addView(buildEarlierDivider(ctx))
                insertedEarlierLabel = true
            }
            val header = buildDayHeader(ctx, date, today, firstGroup)
            dayHeaderViews[date] = header
            container.addView(header)
            firstGroup = false
            for (workout in items) {
                container.addView(buildWorkoutCard(ctx, workout, zone))
            }
        }
    }

    private fun renderEmptyState(
        binding: FragmentVbWorkoutsBinding,
        result: AssembledWorkoutsResult,
        category: WorkoutCategory?
    ) {
        val actions = binding.vbWorkoutsEmptyActions
        val ctx = actions.context
        when {
            searchQuery.isNotBlank() -> {
                binding.vbWorkoutsEmptyTitle.text = getString(R.string.vb_workouts_empty_filter_title, searchQuery.trim())
                binding.vbWorkoutsEmpty.setText(R.string.vb_workouts_empty_period_detail)
                addEmptyAction(actions, R.string.vb_r2_dtl_clear_search) { clearSearch() }
            }
            category != null && result.workouts.isNotEmpty() -> {
                binding.vbWorkoutsEmptyTitle.text = getString(R.string.vb_workouts_empty_filter_title, categoryLabel(category))
                val otherCount = result.workouts.size
                binding.vbWorkoutsEmpty.text = resources.getQuantityString(
                    R.plurals.vb_workouts_empty_filter_detail, otherCount, otherCount
                )
                addEmptyAction(actions, R.string.vb_workouts_show_all_types) { selectCategory(null) }
            }
            !result.canReadExerciseSessions && GBApplication.app().deviceManager.devices.isEmpty() -> {
                binding.vbWorkoutsEmptyTitle.setText(R.string.vb_workouts_empty_setup_title)
                binding.vbWorkoutsEmpty.setText(R.string.vb_workouts_empty_setup_detail)
                addEmptyAction(actions, R.string.vb_cd_add_device) {
                    startActivity(Intent(ctx, DiscoveryActivityV2::class.java))
                }
                addEmptyAction(actions, R.string.vb_devices_stage_hc, primary = false) {
                    startActivity(Intent(ctx, VitaBridgeHealthConnectActivity::class.java))
                }
                maybeAppendLatestImportedWorkoutAction(binding)
            }
            else -> {
                binding.vbWorkoutsEmptyTitle.setText(R.string.vb_workouts_empty_period_title)
                binding.vbWorkoutsEmpty.setText(R.string.vb_workouts_empty_period_detail)
                addEmptyAction(actions, R.string.vb_workouts_sync_device) {
                    (activity as? VitaBridgeTabHost)?.navigateToVitaBridgeTab(VitaBridgeUiMode.TAB_DEVICES)
                }
                maybeAppendLatestImportedWorkoutAction(binding)
            }
        }
    }

    private fun maybeAppendLatestImportedWorkoutAction(binding: FragmentVbWorkoutsBinding) {
        val appCtx = binding.root.context.applicationContext ?: binding.root.context
        val displayedWeek = weekReferenceDate
        latestImportedJumpJob?.cancel()
        latestImportedJumpJob = viewLifecycleOwner.lifecycleScope.launch {
            val latestDate = withContext(Dispatchers.IO) {
                runCatching {
                    val historyDb = VitaBridgeImportedHistoryDb.getInstance(appCtx)
                    if (!historyDb.hasAnyData()) return@runCatching null
                    val latest = historyDb.queryLatestWorkout() ?: return@runCatching null
                    runCatching { LocalDate.parse(latest.localDate) }.getOrElse {
                        Instant.ofEpochMilli(latest.startMs).atZone(ZoneId.systemDefault()).toLocalDate()
                    }
                }.getOrNull()
            } ?: return@launch
            if (_binding !== binding || weekReferenceDate != displayedWeek || !binding.vbWorkoutsEmptyContainer.isVisible) {
                return@launch
            }
            addEmptyAction(
                binding.vbWorkoutsEmptyActions,
                getString(R.string.vb_workouts_jump_latest_imported, latestDate.toString()),
                primary = true,
            ) {
                weekReferenceDate = latestDate
                reloadData()
            }
        }
    }

    private fun addEmptyAction(
        actions: FlexboxLayout,
        labelRes: Int,
        primary: Boolean = true,
        onClick: () -> Unit
    ) = addEmptyAction(actions, actions.context.getText(labelRes), primary, onClick)

    private fun addEmptyAction(
        actions: FlexboxLayout,
        label: CharSequence,
        primary: Boolean = true,
        onClick: () -> Unit
    ) {
        val ctx = actions.context
        val dp = { value: Int -> VitaBridgeUiMode.dp(ctx, value) }
        actions.addView(VitaBridgeButtons.rowCapsule(
            ctx,
            label,
            tone = if (primary) VitaBridgeButtons.Tone.TONAL else VitaBridgeButtons.Tone.SECONDARY,
            horizontalPaddingDp = 16,
            onClick = onClick,
        ).apply {
            layoutParams = FlexboxLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(4)
                marginEnd = dp(4)
                bottomMargin = dp(8)
            }
        })
    }

    /** Smooth-scrolls the page so [date]'s day header lands just under the top inset. */
    private fun scrollToDayGroup(date: LocalDate) {
        val binding = _binding ?: return
        val header = dayHeaderViews[date]
        if (header == null) {
            val category = selectedCategory ?: return
            dismissFilterSnackbar()
            filterSnackbar = Snackbar.make(
                binding.root,
                getString(R.string.vb_workouts_day_filtered, weekdayLabel(date.dayOfWeek), categoryLabel(category)),
                Snackbar.LENGTH_LONG
            ).apply {
                activity?.findViewById<View>(R.id.bottom_nav_bar)?.let { setAnchorView(it) }
            }.setAction(R.string.vb_workouts_show_all) {
                selectCategory(null)
                scrollToDayGroup(date)
            }.also { it.show() }
            return
        }
        val scroll = binding.vbWorkoutsScroll
        header.doOnLayout {
            scroll.post {
                if (_binding !== binding || dayHeaderViews[date] !== header) return@post
                val headerY = IntArray(2).also { header.getLocationInWindow(it) }[1]
                val scrollY = IntArray(2).also { scroll.getLocationInWindow(it) }[1]
                val target = scroll.scrollY + (headerY - scrollY) - VitaBridgeUiMode.dp(scroll.context, 8)
                scroll.smoothScrollTo(0, target.coerceAtLeast(0))
            }
        }
    }

    private fun dismissFilterSnackbar() {
        filterSnackbar?.dismiss()
        filterSnackbar = null
    }

    private fun buildEarlierDivider(ctx: Context): View =
        LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = VitaBridgeUiMode.dp(ctx, 18) }
            addView(View(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(0, VitaBridgeUiMode.dp(ctx, 1), 1f)
                setBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_hair))
            })
            addView(TextView(ctx).apply {
                text = getString(R.string.vb_workouts_earlier_records)
                textSize = 12f
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                setPadding(VitaBridgeUiMode.dp(ctx, 10), 0, VitaBridgeUiMode.dp(ctx, 10), 0)
            })
            addView(View(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(0, VitaBridgeUiMode.dp(ctx, 1), 1f)
                setBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_hair))
            })
        }

    private fun renderWeeklySummary(stats: WeeklyWorkoutStats) {
        val binding = _binding ?: return
        val ctx = context ?: return
        val rangeStr = if (stats.weekStart.monthValue == stats.weekEnd.monthValue) {
            getString(
                R.string.vb_r2_dtl_week_range_same_month,
                stats.weekStart.monthValue,
                stats.weekStart.dayOfMonth,
                stats.weekEnd.dayOfMonth,
            )
        } else {
            getString(
                R.string.vb_r2_dtl_week_range_diff_month,
                stats.weekStart.monthValue,
                stats.weekStart.dayOfMonth,
                stats.weekEnd.monthValue,
                stats.weekEnd.dayOfMonth,
            )
        }
        // Quick week navigator label + next-button state
        val today = LocalDate.now()
        val weekStartMonday = stats.weekStart
        val todayMonday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val onCurrentWeek = !weekStartMonday.isBefore(todayMonday)
        binding.vbWkWeekLabel.text = when {
            onCurrentWeek -> getString(R.string.vb_r2_dtl_this_week_range, rangeStr)
            weekStartMonday == todayMonday.minusWeeks(1) -> getString(R.string.vb_r2_dtl_last_week_range, rangeStr)
            else -> rangeStr
        }
        binding.vbWkBtnNextWeek.isEnabled = !onCurrentWeek
        binding.vbWkBtnNextWeek.alpha = if (onCurrentWeek) 0.35f else 1f

        binding.renderWeeklyWorkoutTotals(stats)
        renderWeeklyDeltaBadges(stats)

        // 7-day Mon-Sun color-coded vertical bar strip
        val barsRow = binding.vbWkBarsRow
        barsRow.removeAllViews()
        val maxMins = max(30, stats.dailyBars.maxOfOrNull { it.durationMinutes } ?: 60)
        val barTrackH = VitaBridgeUiMode.dp(ctx, 28)
        val barW = VitaBridgeUiMode.dp(ctx, 18)

        for (dayBar in stats.dailyBars) {
            val isToday = dayBar.date == today
            val weekday = weekdayLabel(dayBar.dayOfWeek)
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                minimumHeight = VitaBridgeUiMode.dp(ctx, 48)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                if (dayBar.durationMinutes > 0) {
                    isFocusable = true
                    contentDescription = resources.getQuantityString(
                        R.plurals.vb_workouts_day_minutes,
                        dayBar.durationMinutes,
                        weekday,
                        dayBar.durationMinutes
                    )
                    VitaBridgeUiMode.applyRippleForeground(this, cornerRadiusDp = 8)
                    setOnClickListener { scrollToDayGroup(dayBar.date) }
                }
            }

            val track = FrameLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(barW, barTrackH).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                }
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
                text = weekday.removePrefix("周")
                if (dayBar.durationMinutes > 0) importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                textSize = 12f
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    topMargin = VitaBridgeUiMode.dp(ctx, 5)
                }
                gravity = Gravity.CENTER
                includeFontPadding = false
                setPadding(0, 0, 0, 0)
                setTextColor(ContextCompat.getColor(ctx, if (isToday) R.color.vb_ink else R.color.vb_ink3))
                setTypeface(null, if (isToday) Typeface.BOLD else Typeface.NORMAL)
            }

            col.addView(track)
            col.addView(label)
            barsRow.addView(col)
        }
    }

    /**
     * Direction A delta pills below the weekly KPIs. Hidden entirely when there is no
     * previous-week baseline or every delta is zero; numeric parts use the vb_num face.
     */
    private fun renderWeeklyDeltaBadges(stats: WeeklyWorkoutStats) {
        val ctx = context ?: return
        val binding = _binding ?: return
        val kpiRow = binding.vbWkStatCountCell.parent as? LinearLayout ?: return
        val cardBody = kpiRow.parent as? LinearLayout ?: return
        // Insert once directly after the KPI row; the card body is a vertical LinearLayout.
        val host = weeklyDeltaBadges ?: FlexboxLayout(ctx).apply {
            flexDirection = FlexDirection.ROW
            flexWrap = FlexWrap.WRAP
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = VitaBridgeUiMode.dp(ctx, 8) }
            cardBody.addView(this, cardBody.indexOfChild(kpiRow) + 1)
        }.also { weeklyDeltaBadges = it }
        host.removeAllViews()
        val items = listOfNotNull(
            stats.deltaWorkouts?.takeIf { it != 0 }?.let {
                getString(R.string.vb_r2_dtl_delta_workouts, signed(it)) to (it >= 0)
            },
            stats.deltaMinutes?.takeIf { it != 0 }?.let {
                getString(R.string.vb_r2_dtl_delta_minutes, signed(it)) to (it >= 0)
            },
            stats.deltaCalories?.takeIf { it != 0 }?.let {
                "${signed(it)} kcal" to (it >= 0)
            },
        )
        if (items.isEmpty()) {
            host.isVisible = false
            return
        }
        host.isVisible = true
        val numFont = numTypeface(ctx)
        for ((label, positive) in items) {
            host.addView(
                TextView(ctx).apply {
                    text = label
                    textSize = 12f
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    setTextColor(ContextCompat.getColor(ctx, if (positive) R.color.vb_leaf_ink else R.color.vb_ink3))
                    typeface = numFont
                    background = android.graphics.drawable.GradientDrawable().apply {
                        cornerRadius = VitaBridgeUiMode.dp(ctx, 99).toFloat()
                        setColor(ContextCompat.getColor(ctx, if (positive) R.color.vb_leaf_tint else R.color.vb_sunk))
                    }
                    setPadding(VitaBridgeUiMode.dp(ctx, 9), VitaBridgeUiMode.dp(ctx, 4), VitaBridgeUiMode.dp(ctx, 9), VitaBridgeUiMode.dp(ctx, 4))
                    layoutParams = FlexboxLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginEnd = VitaBridgeUiMode.dp(ctx, 6) }
                }
            )
        }
    }

    internal fun signed(value: Int): String {
        val formatted = NumberFormat.getIntegerInstance(Locale.US).format(value)
        return if (value > 0) "+$formatted" else formatted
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
        val wd = weekdayLabel(date.dayOfWeek)
        val text = if (date == today) {
            getString(R.string.vb_r2_dtl_today_weekday, wd)
        } else {
            getString(R.string.vb_r2_dtl_weekday_date, wd, date.monthValue, date.dayOfMonth)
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
        val numBold = numBoldTypeface(ctx)

        val card = VitaBridgeSurfaces.card(ctx, VitaBridgeSurfaces.Level.SURFACE, bottomMarginDp = 10).apply {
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
            getString(R.string.vb_r2_dtl_workout_time_duration, startStr, endStr, workout.durationMinutes)
        }
        titleCol.addView(
            TextView(ctx).apply {
                text = subText
                textSize = 12f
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
                        textSize = 12f
                        gravity = Gravity.CENTER
                        includeFontPadding = false
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                        setBackgroundResource(R.drawable.vb_bg_pill_sunk)
                        setPadding(dp(10), dp(5), dp(10), dp(5))
                    }
                )
            }
            !workout.isLocalDb && !workout.hrLinkedByTimeWindow -> {
                val isVendorMigration = workout.sourcePackage?.startsWith(
                    VitaBridgeWorkoutAssembler.VENDOR_MIGRATION_SOURCE_PREFIX
                ) == true
                header.addView(
                    buildSourcePlate(
                        ctx,
                        if (isVendorMigration) R.drawable.ic_vb_file else R.drawable.ic_vb_cloud,
                        getString(R.string.vb_workouts_from_source, workout.sourceLabel),
                        if (isVendorMigration) R.color.vb_teal_ink else R.color.vb_cloud,
                        if (isVendorMigration) R.drawable.vb_bg_pill_teal_tint else R.drawable.vb_bg_pill_cloud_tint
                    )
                )
            }
            else -> {
                header.addView(VitaBridgeRows.chevron(ctx, tintRes = R.color.vb_ink4))
            }
        }
        root.addView(header)

        // Source plates + pure HC HR curve when external workout has linked band HR or HR curve
        if (workout.hrLinkedByTimeWindow || workout.hrSeries.size >= 4) {
            if (!workout.isLocalDb) {
                // Restrained single-line attribution instead of two side-by-side colour pills:
                // "Open Gym · 手环心率已关联" with an ACTIVE lamp.
                val linkLine = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(10) }
                }
                linkLine.addView(
                    VitaBridgeStatusLampView(ctx).apply {
                        val linkedLabel = if (workout.hrLinkedByTimeWindow) {
                            getString(R.string.vb_workouts_hr_linked_suffix, workout.sourceLabel)
                        } else {
                            getString(R.string.vb_workouts_from_source, workout.sourceLabel)
                        }
                        bindState(
                            VitaBridgeStatusLampRules.resolveWorkoutLink(
                                hrLinkedByTimeWindow = workout.hrLinkedByTimeWindow,
                                hasExternalHrSeries = workout.hrSeries.size >= 4,
                            ),
                            linkedLabel,
                        )
                    }
                )
                root.addView(linkLine)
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
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
            )
            val hrSummary = formatWorkoutHeartRateSummary(ctx, workout.avgHeartRate, workout.maxHeartRate, highlightValues = true)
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
            val kcalStr = workout.activeCaloriesKcal?.let {
                getString(R.string.vb_r2_dtl_workout_active_kcal, it)
            } ?: getString(R.string.vb_r2_dtl_workout_duration_min, workout.durationMinutes)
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
                        text = requireContext().getString(R.string.vb_ui_s_af5be013)
                        textSize = 12f
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_teal_ink))
                    }
                )
            }
            root.addView(footer)
        } else {
            // Standard 4-column HC metrics row
            val metrics = buildList<Triple<String, String, String>> {
                workout.distanceMeters?.takeIf { it > 0.0 }?.let { d ->
                    add(Triple(requireContext().getString(R.string.vb_ui_s_b3480678), String.format(Locale.US, "%.2f", d / 1000.0), " km"))
                }
                if (workout.category == WorkoutCategory.RUNNING && workout.avgSpeedMps != null && workout.avgSpeedMps > 0.3) {
                    val secPerKm = (1000.0 / workout.avgSpeedMps).roundToInt()
                    val pace = String.format(Locale.US, "%d'%02d\"", secPerKm / 60, secPerKm % 60)
                    add(Triple(requireContext().getString(R.string.vb_ui_s_c76ad9f4), pace, " /km"))
                } else if (workout.avgSpeedMps != null && workout.avgSpeedMps > 0.3) {
                    add(Triple(requireContext().getString(R.string.vb_ui_s_1f7ed7aa), String.format(Locale.US, "%.1f", workout.avgSpeedMps * 3.6), " km/h"))
                }
                workout.elevationGainMeters?.takeIf { it >= 1.0 }?.let { e ->
                    add(Triple(requireContext().getString(R.string.vb_ui_s_0be13df1), e.roundToInt().toString(), " m"))
                }
                workout.avgHeartRate?.let { hr ->
                    add(Triple(requireContext().getString(R.string.vb_ui_s_87c943d5), hr.toString(), " bpm"))
                }
                workout.activeCaloriesKcal?.let { kcal ->
                    add(Triple(requireContext().getString(R.string.vb_ui_s_c77f5c7a), kcal.toString(), " kcal"))
                }
                if (size < 2) {
                    add(Triple(requireContext().getString(R.string.vb_ui_s_29d0552d), workout.durationMinutes.toString(), requireContext().getString(R.string.vb_ui_s_5b0acd18)))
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
                        textSize = 12f
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                    }
                )
                cell.addView(
                    TextView(ctx).apply {
                        text = buildValueWithUnit(ctx, value, unit, unitSizeSp = 12)
                        textSize = 18.5f
                        typeface = numBold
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
                    textSize = 12f
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    maxWidth = dp(148)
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

    private fun attachHeaderImportAction(binding: FragmentVbWorkoutsBinding) {
        val headerRow = binding.vbWorkoutsBtnCalendar.parent as? LinearLayout ?: return
        val ctx = headerRow.context
        val insertIndex = headerRow.indexOfChild(binding.vbWorkoutsBtnCalendar).coerceAtLeast(0)
        val importPill = VitaBridgeButtons.rowCapsule(
            ctx,
            getString(R.string.vb_import_button),
            tone = VitaBridgeButtons.Tone.SECONDARY,
            horizontalPaddingDp = 12,
            leadingIconRes = R.drawable.ic_vb_plus,
            onClick = { showImportActionSheet() },
        ).apply {
            contentDescription = getString(R.string.vb_import_cd_button)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginEnd = VitaBridgeUiMode.dp(ctx, 4)
            }
        }
        headerRow.addView(importPill, insertIndex)
    }

    private fun showImportActionSheet() {
        val ctx = context ?: return
        val prefs = VitaBridgePrefs(ctx)
        val uriStr = prefs.workoutInboxTreeUri
        val hasFolder = !uriStr.isNullOrBlank()
        val folderName = if (hasFolder) {
            prefs.workoutInboxDisplayName ?: VitaBridgeSafExporter.formatShortTarget(ctx, uriStr!!)
        } else {
            null
        }
        val hasPermission = if (hasFolder) {
            runCatching { VitaBridgeWorkoutInboxScanner.hasPersistedReadPermission(ctx, Uri.parse(uriStr)) }
                .getOrDefault(false)
        } else {
            false
        }

        val folderItem = when {
            !hasFolder -> VitaBridgeDialogs.ChoiceItem(
                getString(R.string.vb_import_folder_setup_title),
                getString(R.string.vb_import_folder_setup_sub),
            )
            !hasPermission -> VitaBridgeDialogs.ChoiceItem(
                getString(R.string.vb_import_folder_configured_title, folderName),
                getString(R.string.vb_import_folder_revoked_sub, folderName),
            )
            else -> VitaBridgeDialogs.ChoiceItem(
                getString(R.string.vb_import_folder_configured_title, folderName),
                getString(R.string.vb_import_folder_configured_sub),
            )
        }

        val items = listOf(
            VitaBridgeDialogs.ChoiceItem(
                getString(R.string.vb_import_pick_files_title),
                getString(R.string.vb_import_pick_files_sub),
            ),
            folderItem,
        )

        VitaBridgeDialogs.showActionList(
            ctx,
            getString(R.string.vb_import_sheet_title),
            items,
        ) { index ->
            when (index) {
                0 -> openDocumentsLauncher.launch(arrayOf("*/*"))
                1 -> {
                    if (!hasFolder) {
                        openTreeLauncher.launch(null)
                    } else {
                        showConfiguredInboxActions(folderName ?: "", hasPermission)
                    }
                }
            }
        }
    }

    private fun showConfiguredInboxActions(folderName: String, hasPermission: Boolean) {
        val ctx = context ?: return
        val actions = if (hasPermission) {
            listOf(
                VitaBridgeDialogs.ChoiceItem(
                    getString(R.string.vb_import_folder_scan_now),
                    getString(R.string.vb_import_folder_scan_now_sub, folderName),
                ),
                VitaBridgeDialogs.ChoiceItem(
                    getString(R.string.vb_import_folder_change),
                    getString(R.string.vb_import_folder_change_sub),
                ),
                VitaBridgeDialogs.ChoiceItem(
                    getString(R.string.vb_import_folder_disable),
                    getString(R.string.vb_import_folder_disable_sub),
                ),
            )
        } else {
            listOf(
                VitaBridgeDialogs.ChoiceItem(
                    getString(R.string.vb_import_folder_reselect),
                    getString(R.string.vb_import_folder_reselect_sub),
                ),
                VitaBridgeDialogs.ChoiceItem(
                    getString(R.string.vb_import_folder_disable),
                    getString(R.string.vb_import_folder_disable_sub),
                ),
            )
        }

        VitaBridgeDialogs.showActionList(
            ctx,
            getString(R.string.vb_import_folder_actions_title),
            actions,
        ) { index ->
            if (hasPermission) {
                when (index) {
                    0 -> triggerInboxAutoScan(force = true, showToastOnResult = true)
                    1 -> openTreeLauncher.launch(null)
                    2 -> disableInboxFolder()
                }
            } else {
                when (index) {
                    0 -> openTreeLauncher.launch(null)
                    1 -> disableInboxFolder()
                }
            }
        }
    }

    private fun handlePickedInboxTree(uri: Uri) {
        val ctx = context ?: return
        val resolver = ctx.contentResolver
        runCatching {
            resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val displayName = runCatching {
            DocumentFile.fromTreeUri(ctx, uri)?.name?.takeIf { it.isNotBlank() }
        }.getOrNull() ?: VitaBridgeSafExporter.formatShortTarget(ctx, uri.toString())

        val prefs = VitaBridgePrefs(ctx)
        prefs.workoutInboxTreeUri = uri.toString()
        prefs.workoutInboxDisplayName = displayName
        prefs.workoutInboxLastScanMs = 0L
        VitaBridgeScheduler.reschedulePeriodicSync(ctx)
        triggerInboxAutoScan(force = true, showToastOnResult = true)
    }

    private fun disableInboxFolder() {
        val ctx = context ?: return
        val prefs = VitaBridgePrefs(ctx)
        val uriStr = prefs.workoutInboxTreeUri
        if (!uriStr.isNullOrBlank()) {
            runCatching {
                ctx.contentResolver.releasePersistableUriPermission(
                    Uri.parse(uriStr),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            }
        }
        prefs.clearWorkoutInbox()
        VitaBridgeScheduler.reschedulePeriodicSync(ctx)
        Toast.makeText(ctx, getString(R.string.vb_import_folder_disabled_toast), Toast.LENGTH_SHORT).show()
    }

    private fun triggerInboxAutoScan(force: Boolean, showToastOnResult: Boolean) {
        val ctx = context ?: return
        val prefs = VitaBridgePrefs(ctx)
        if (prefs.workoutInboxTreeUri.isNullOrBlank()) return
        val appCtx = VitaBridgeTodaySnapshotLoader.localizedAppContext(ctx)
        inboxScanJob?.cancel()
        inboxScanJob = viewLifecycleOwner.lifecycleScope.launch {
            val summary = try {
                VitaBridgeWorkoutInboxScanner.scanNow(appCtx, force = force)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Throwable) {
                ScanSummary(ScanStatus.OK, errorCount = 1)
            }
            if (!isAdded) return@launch
            if (summary.importedCount > 0) {
                reloadData()
            }
            if (showToastOnResult) {
                val folderName = prefs.workoutInboxDisplayName
                    ?: prefs.workoutInboxTreeUri?.let { VitaBridgeSafExporter.formatShortTarget(appCtx, it) }
                    ?: ""
                val msg = when {
                    summary.status == ScanStatus.PERMISSION_REVOKED ->
                        getString(R.string.vb_import_scan_revoked)
                    summary.importedCount > 0 && summary.duplicateCount == 0 && summary.errorCount == 0 ->
                        getString(R.string.vb_import_toast_imported_many, summary.importedCount)
                    summary.importedCount == 0 && summary.duplicateCount == 0 && summary.errorCount == 0 ->
                        getString(R.string.vb_import_scan_up_to_date, folderName)
                    else ->
                        getString(
                            R.string.vb_import_toast_summary,
                            summary.importedCount,
                            summary.duplicateCount,
                            summary.errorCount,
                        )
                }
                Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun importPickedDocuments(uris: List<Uri>) {
        val ctx = context ?: return
        val appCtx = VitaBridgeTodaySnapshotLoader.localizedAppContext(ctx)
        importJob?.cancel()
        importJob = viewLifecycleOwner.lifecycleScope.launch {
            val counts = withContext(Dispatchers.IO) {
                var imported = 0
                var dup = 0
                var invalid = 0
                var firstTitle: String? = null
                for (uri in uris) {
                    try {
                        val name = resolvePickedFileName(appCtx, uri) ?: "workout"
                        val bytes = appCtx.contentResolver.openInputStream(uri)?.use { stream ->
                            VitaBridgeWorkoutInboxScanner.readBoundedBytes(stream, VitaBridgeImportedWorkoutStore.MAX_FILE_BYTES)
                        }
                        if (bytes == null || bytes.isEmpty()) {
                            invalid++
                            continue
                        }
                        when (val res = VitaBridgeImportedWorkoutStore.importBytes(appCtx, bytes, name)) {
                            is ImportResult.Imported -> {
                                imported++
                                if (firstTitle == null) firstTitle = res.record.title
                            }
                            is ImportResult.Duplicate -> dup++
                            is ImportResult.Invalid -> invalid++
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Throwable) {
                        invalid++
                    }
                }
                Triple(Triple(imported, dup, invalid), firstTitle, Unit)
            }
            if (!isAdded) return@launch
            val (triple, firstTitle, _) = counts
            val (imported, dup, invalid) = triple
            if (imported > 0) {
                reloadData()
            }
            val msg = when {
                imported == 1 && dup == 0 && invalid == 0 && !firstTitle.isNullOrBlank() ->
                    getString(R.string.vb_import_toast_imported_one, firstTitle)
                imported > 0 && dup == 0 && invalid == 0 ->
                    getString(R.string.vb_import_toast_imported_many, imported)
                imported == 0 && dup > 0 && invalid == 0 ->
                    getString(R.string.vb_import_toast_duplicate_only, dup)
                imported == 0 && dup == 0 && invalid > 0 ->
                    getString(R.string.vb_import_toast_invalid_only, invalid)
                else ->
                    getString(R.string.vb_import_toast_summary, imported, dup, invalid)
            }
            Toast.makeText(requireContext(), msg, Toast.LENGTH_LONG).show()
        }
    }

    private fun resolvePickedFileName(ctx: Context, uri: Uri): String? {
        runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = cursor.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
    }

    private fun shiftWeek(deltaWeeks: Long) {
        val today = LocalDate.now()
        val todayMonday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val selectedMonday = weekReferenceDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        when {
            deltaWeeks < 0 -> {
                weekReferenceDate = weekReferenceDate.plusWeeks(deltaWeeks)
            }
            deltaWeeks > 0 -> {
                if (!selectedMonday.isBefore(todayMonday)) return
                val next = weekReferenceDate.plusWeeks(deltaWeeks)
                weekReferenceDate = if (next.isAfter(today)) today else next
            }
            else -> return
        }
        dismissFilterSnackbar()
        reloadData()
    }

    private fun openWeekPicker() {
        VitaBridgeCalendarSheet.show(
            context = requireContext(),
            scope = viewLifecycleOwner.lifecycleScope,
            initialDate = weekReferenceDate,
            mode = VitaBridgeCalendarSheet.Mode.WEEK
        ) { picked ->
            weekReferenceDate = picked
            dismissFilterSnackbar()
            reloadData()
        }
    }

    private fun openFilterMenu(anchor: View) {
        val ctx = anchor.context
        val width = VitaBridgeUiMode.dp(ctx, minOf(224, ctx.resources.configuration.screenWidthDp - 32).coerceAtLeast(1))
        val popup = PopupWindow(width, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            isFocusable = true
            isOutsideTouchable = true
            setBackgroundDrawable(Color.TRANSPARENT.toDrawable())
            inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
        }
        val panel = buildWorkoutFilterPanel(ctx, selectedCategory, ::filterLabel) { category ->
            popup.dismiss()
            selectCategory(category)
        }
        val offset = VitaBridgeUiMode.dp(ctx, 4)
        panel.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(popup.getMaxAvailableHeight(anchor, offset), View.MeasureSpec.AT_MOST),
        )
        popup.contentView = panel
        popup.height = panel.measuredHeight
        popup.showAsDropDown(anchor, 0, offset, Gravity.END)
    }

    private fun selectCategory(category: WorkoutCategory?) {
        val binding = _binding ?: return
        if (selectedCategory == category) return
        selectedCategory = category
        dismissFilterSnackbar()
        renderFilter(binding)
        lastResult?.let(::renderWorkoutList)
    }

    private fun clearSearch() {
        searchBarHandle?.input?.text?.clear()
        searchQuery = ""
        lastResult?.let(::renderWorkoutList)
    }

    private fun renderFilter(binding: FragmentVbWorkoutsBinding) {
        val category = selectedCategory
        val label = filterLabel(category)
        val color = ContextCompat.getColor(binding.root.context, if (category == null) R.color.vb_ink2 else R.color.vb_teal_ink)
        binding.vbWorkoutsFilterText.text = label
        binding.vbWorkoutsFilterText.setTextColor(color)
        binding.vbWorkoutsFilterChevron.setColorFilter(color)
        VitaBridgeButtons.applySurface(
            binding.vbWorkoutsFilterVisual,
            if (category == null) VitaBridgeButtons.Tone.SECONDARY else VitaBridgeButtons.Tone.TONAL,
        )
        binding.vbWorkoutsFilterPill.contentDescription = getString(R.string.vb_workouts_filter_current, label)
    }

    private fun filterLabel(category: WorkoutCategory?): String =
        category?.let(::categoryLabel) ?: getString(R.string.vb_workouts_filter_all)

    private fun categoryLabel(cat: WorkoutCategory): String = when (cat) {
        WorkoutCategory.STRENGTH -> getString(R.string.vb_workouts_filter_strength)
        WorkoutCategory.RUNNING -> getString(R.string.vb_workouts_filter_run)
        WorkoutCategory.CYCLING -> getString(R.string.vb_workouts_filter_cycle)
        WorkoutCategory.WALKING -> getString(R.string.vb_workouts_filter_walk)
        WorkoutCategory.SWIMMING -> getString(R.string.vb_workouts_filter_swim)
        WorkoutCategory.OTHER -> getString(R.string.vb_workouts_filter_other)
    }

    private fun weekdayLabel(day: DayOfWeek): String {
        val locale = resources.configuration.locales[0]
        return if (locale.language == "zh") {
            "周${VitaBridgeTodayFragment.weekdayShort(day)}"
        } else {
            day.getDisplayName(TextStyle.SHORT, locale)
        }
    }

    private fun categoryAccentColor(cat: WorkoutCategory?): Int = when (cat) {
        WorkoutCategory.STRENGTH -> R.color.vb_orange
        WorkoutCategory.RUNNING -> R.color.vb_leaf
        WorkoutCategory.CYCLING -> R.color.vb_sky
        WorkoutCategory.WALKING -> R.color.vb_leaf
        WorkoutCategory.SWIMMING -> R.color.vb_sky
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
    }
}

/** Intercepts a horizontal drag while letting taps reach the week controls and day columns. */
class VitaBridgeWorkoutWeekCard(context: Context, attrs: AttributeSet) : MaterialCardView(context, attrs) {
    var onWeekSwipe: ((Long) -> Unit)? = null
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    // Week turns require a deliberate swipe beyond Android's drag slop.
    private val weekTurnDistance = max(touchSlop, VitaBridgeUiMode.dp(context, 48))
    private var startX = 0f
    private var startY = 0f
    private var tracking = false
    private var draggingHorizontally = false

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> beginTracking(event)
            MotionEvent.ACTION_MOVE -> if (detectHorizontalDrag(event)) return true
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> endTracking()
        }
        return super.onInterceptTouchEvent(event)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> detectHorizontalDrag(event)
            MotionEvent.ACTION_UP -> {
                val dx = event.x - startX
                if (tracking && draggingHorizontally && abs(dx) >= weekTurnDistance) {
                    onWeekSwipe?.invoke(if (dx > 0) -1L else 1L)
                }
                endTracking()
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> endTracking()
        }
        return true
    }

    private fun beginTracking(event: MotionEvent) {
        startX = event.x
        startY = event.y
        tracking = true
        draggingHorizontally = false
        // The outer ViewPager2 can claim the first horizontal move before the card sees it.
        parent.requestDisallowInterceptTouchEvent(true)
    }

    private fun endTracking() {
        tracking = false
        draggingHorizontally = false
        parent.requestDisallowInterceptTouchEvent(false)
    }

    private fun detectHorizontalDrag(event: MotionEvent): Boolean {
        if (!tracking || draggingHorizontally) return draggingHorizontally
        val dx = abs(event.x - startX)
        val dy = abs(event.y - startY)
        if (dx > touchSlop && dx > dy * 1.3f) {
            draggingHorizontally = true
            return true
        }
        if (dy > touchSlop) endTracking()
        return false
    }
}
