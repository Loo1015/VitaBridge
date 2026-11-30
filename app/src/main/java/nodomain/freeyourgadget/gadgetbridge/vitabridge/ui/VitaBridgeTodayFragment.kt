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
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Typeface
import android.os.Bundle
import android.view.GestureDetector
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.widget.PopupMenu
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.snackbar.Snackbar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.DashboardHost
import nodomain.freeyourgadget.gadgetbridge.activities.dashboard.DashboardEvent
import nodomain.freeyourgadget.gadgetbridge.activities.dashboard.DashboardGridBinder
import nodomain.freeyourgadget.gadgetbridge.activities.dashboard.DashboardNoticesController
import nodomain.freeyourgadget.gadgetbridge.activities.dashboard.DashboardUiState
import nodomain.freeyourgadget.gadgetbridge.activities.dashboard.DashboardUndoAction
import nodomain.freeyourgadget.gadgetbridge.activities.dashboard.DashboardViewModel
import nodomain.freeyourgadget.gadgetbridge.activities.dashboard.GridDragController
import nodomain.freeyourgadget.gadgetbridge.activities.dashboard.WidgetGridLayout
import nodomain.freeyourgadget.gadgetbridge.activities.dashboard.WidgetInstanceSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.dashboard.WidgetPickerActivity
import nodomain.freeyourgadget.gadgetbridge.activities.dashboard.showVariantPreviews
import nodomain.freeyourgadget.gadgetbridge.activities.discovery.DiscoveryActivityV2
import nodomain.freeyourgadget.gadgetbridge.databinding.FragmentVbTodayBinding
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.model.DailyTotals
import nodomain.freeyourgadget.gadgetbridge.util.DateTimeUtils
import nodomain.freeyourgadget.gadgetbridge.util.kotlin.getDevice
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import nodomain.freeyourgadget.gadgetbridge.widgets.DashboardQuery
import nodomain.freeyourgadget.gadgetbridge.widgets.PlacedWidget
import nodomain.freeyourgadget.gadgetbridge.widgets.WidgetGrid
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

/**
 * VitaBridge Tab 1 ("今日"):
 * - Big date numeral + top-right calendar & edit mode round buttons
 * - Single-row transparent 7-day date strip (dark ink pill on active day + single teal dot)
 * - Native Gadgetbridge draggable customizable widget grid directly below date strip
 *   (no "我的小组件" heading / no "编辑网格" text; top-right pencil button enters edit mode)
 * - Single-line data transfer / bridge status pill at the very bottom
 */
class VitaBridgeTodayFragment : Fragment(), DashboardGridBinder.Callbacks, VitaBridgeScrollableTab {
    private var _binding: FragmentVbTodayBinding? = null
    private val binding get() = _binding!!

    private val viewModel: DashboardViewModel by viewModels { DashboardViewModel.Factory }
    private var binder: DashboardGridBinder? = null
    private lateinit var dragController: GridDragController
    private var noticesController: DashboardNoticesController? = null
    private var snackbar: Snackbar? = null
    private var lastItems: List<PlacedWidget> = emptyList()
    private var receiverRegistered = false
    private var isEditing = false
    private var goalMetDays: Set<LocalDate> = emptySet()
    private var loadedWeekMonday: LocalDate? = null
    private var weekSwipeDetector: GestureDetector? = null

    private val pickWidget = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode != Activity.RESULT_OK || data == null) return@registerForActivityResult
        val typeId = data.getStringExtra(WidgetPickerActivity.EXTRA_TYPE_ID) ?: return@registerForActivityResult
        val variantId = data.getStringExtra(WidgetPickerActivity.EXTRA_VARIANT_ID) ?: return@registerForActivityResult
        viewModel.onWidgetPicked(typeId, variantId)
    }

    private val widgetSettingsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        viewModel.onSettingsClosed()
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                GBApplication.ACTION_NEW_DATA -> {
                    intent.getDevice()?.let(viewModel::onNewData)
                    renderBridgeStatus()
                    loadWeekGoalMetDays(viewModel.uiState.value.date, force = true)
                }
                VitaBridgeHealthStore.ACTION_HEALTH_UPDATED -> {
                    renderBridgeStatus()
                    (activity as? VitaBridgeTabHost)?.refreshVitaBridgeBadge()
                }
            }
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val binding = FragmentVbTodayBinding.inflate(inflater, container, false)
        _binding = binding
        lastItems = emptyList()

        VitaBridgeUiMode.applyPaperOrBlackBackground(binding.root)
        VitaBridgeUiMode.applySystemTopPadding(binding.vbTodayContent, extraTopDp = 8)
        VitaBridgeUiMode.applyRippleForeground(binding.vbTodayBtnCalendar)
        VitaBridgeUiMode.applyRippleForeground(binding.vbTodayBtnEdit)
        migrateDefaultEnergyWidgetOnce(requireContext())

        val editBarBaseBottom = VitaBridgeUiMode.dp(requireContext(), 12)
        ViewCompat.setOnApplyWindowInsetsListener(binding.vbTodayEditBar) { bar, insets ->
            bar.updatePadding(bottom = editBarBaseBottom + insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom)
            insets
        }

        noticesController = DashboardNoticesController(
            requireContext(),
            binding.vbTodayNotices,
            onRestoreClassicDesign = viewModel::onRestoreClassicDesign,
            onEdit = ::enterEditMode,
            onAddWidgets = { address ->
                pickWidget.launch(
                    Intent(requireContext(), WidgetPickerActivity::class.java)
                        .putExtra(WidgetPickerActivity.EXTRA_NEW_DEVICE, address)
                )
            },
            onDismissMigration = viewModel::onDismissMigrationNotice,
            onDismissNewWidgets = viewModel::onDismissNewWidgetsNotice,
        )

        binder = DashboardGridBinder(binding.vbTodayWidgetGrid).apply {
            callbacks = this@VitaBridgeTodayFragment
            columns = WidgetGrid.columnsForWidth(resources.configuration.screenWidthDp)
        }
        dragController = GridDragController(
            binding.vbTodayWidgetGrid,
            binding.vbTodayScroll,
            binder!!
        ) { arrangement ->
            viewModel.onArrange(arrangement)
        }

        binding.vbTodayBtnCalendar.setOnClickListener {
            VitaBridgeCalendarSheet.show(
                context = requireContext(),
                scope = viewLifecycleOwner.lifecycleScope,
                initialDate = viewModel.uiState.value.date,
                mode = VitaBridgeCalendarSheet.Mode.DAY
            ) { picked ->
                val ts = picked.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                viewModel.onDaySelected(ts)
            }
        }

        binding.vbTodayBtnPrevWeek.setOnClickListener { shiftSelectedWeek(-1) }
        binding.vbTodayBtnNextWeek.setOnClickListener { shiftSelectedWeek(+1) }

        val weekSwipe = GestureDetector(requireContext(), object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(
                e1: MotionEvent?,
                e2: MotionEvent,
                velocityX: Float,
                velocityY: Float
            ): Boolean {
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
        binding.vbTodayWeekStrip.setOnTouchListener { _, event ->
            weekSwipe.onTouchEvent(event)
            false
        }

        binding.vbTodayBtnEdit.setOnClickListener {
            if (isEditing) exitEditMode(commit = true) else enterEditMode()
        }

        binding.vbTodayAddWidgetSlot.setOnClickListener {
            viewModel.onAddWidgetClicked()
        }

        binding.vbTodayEditDiscard.setOnClickListener { confirmDiscardEdits() }
        binding.vbTodayEditAdd.setOnClickListener { viewModel.onAddWidgetClicked() }
        binding.vbTodayEditDone.setOnClickListener { exitEditMode(commit = true) }

        binding.vbTodayGreeting.setOnClickListener {
            if (!viewModel.uiState.value.isToday) {
                jumpToToday()
            }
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

        observeViewModel()
        viewModel.onColumnsChanged(binder!!.columns)
        renderBridgeStatus()

        val filter = IntentFilter().apply {
            addAction(GBApplication.ACTION_NEW_DATA)
            addAction(VitaBridgeHealthStore.ACTION_HEALTH_UPDATED)
        }
        LocalBroadcastManager.getInstance(requireContext()).registerReceiver(receiver, filter)
        receiverRegistered = true

        return binding.root
    }

    override fun onResume() {
        super.onResume()
        if (viewModel.consumeStartEditingRequest()) {
            enterEditMode()
        }
        renderBridgeStatus()
        loadWeekGoalMetDays(viewModel.uiState.value.date)
    }

    override fun onDestroyView() {
        if (isEditing && !requireActivity().isChangingConfigurations) {
            exitEditMode(commit = true)
        }
        if (receiverRegistered) {
            LocalBroadcastManager.getInstance(requireContext()).unregisterReceiver(receiver)
            receiverRegistered = false
        }
        noticesController = null
        binder = null
        _binding = null
        super.onDestroyView()
    }

    private fun observeViewModel() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.uiState.collect { state -> render(state) }
                }
                launch {
                    viewModel.events.collect { event -> handleEvent(event) }
                }
            }
        }
    }

    private fun render(state: DashboardUiState) {
        val binding = _binding ?: return
        val binder = binder ?: return
        binder.cardsEnabled = state.settings.cardsEnabled
        binder.dashboardShowAllDevices = state.settings.showAllDevices
        binder.dashboardDeviceList = state.settings.deviceAddresses
        binder.timestamp = DashboardQuery.forDay(state.date).timeTo

        val items = state.items.map { it.placed }
        if (items != lastItems) {
            lastItems = items
            binder.submitItems(items)
        }
        binder.submitStates(state.items.associate { it.instanceId to it.state })

        renderDateHeader(state.date, state.isToday)
        renderWeekStrip(state.date)
        noticesController?.submit(state.notices)

        val editingNow = state.editState != null
        binding.vbTodayEditDiscard.isEnabled = state.editState?.canDiscard == true
        binder.editing = editingNow
        if (editingNow != isEditing) {
            applyEditUi(editingNow)
        }
    }

    private fun renderDateHeader(date: LocalDate, isToday: Boolean) {
        val binding = _binding ?: return
        binding.vbTodayDayNum.text = date.dayOfMonth.toString()
        val weekdayZh = weekdayShort(date.dayOfWeek)
        binding.vbTodayMonthWeekday.text = "${date.monthValue}月 · 周$weekdayZh"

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
            binding.vbTodayGreeting.text = requireContext().getString(R.string.vb_ui_s_cd8e8be0)
            binding.vbTodayGreeting.setTextColor(ContextCompat.getColor(requireContext(), R.color.vb_teal_ink))
        }
    }

    /**
     * Async loads, per day of the week containing [selectedDate], whether the total daily steps
     * reached the user's goal. Mirrors WidgetDataScope.stepsTotal() so the dot matches the
     * Steps widget count exactly. Caches by week Monday; refresh on ACTION_NEW_DATA / onResume
     * / week change.
     */
    private fun loadWeekGoalMetDays(selectedDate: LocalDate, force: Boolean = false) {
        val monday = selectedDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        if (!force && loadedWeekMonday == monday) return
        val previousMonday = loadedWeekMonday
        loadedWeekMonday = monday
        viewLifecycleOwner.lifecycleScope.launch {
            val met = withContext(Dispatchers.IO) {
                runCatching {
                    val goal = ActivityUser().stepsGoal
                    if (goal <= 0) return@runCatching emptySet<LocalDate>()
                    val devices = GBApplication.app().deviceManager.devices
                        .filter { it.deviceCoordinator.supportsStepCounter(it) }
                    val zone = ZoneId.systemDefault()
                    val today = LocalDate.now(zone)
                    val queryDays = (0..6).map { monday.plusDays(it.toLong()) }.filter { !it.isAfter(today) }
                    if (queryDays.isEmpty() || devices.isEmpty()) return@runCatching emptySet<LocalDate>()
                    GBApplication.acquireDbReadOnly().use { db ->
                        queryDays.mapNotNull { day ->
                            val cal = java.util.GregorianCalendar.getInstance()
                            cal.timeInMillis = day.atTime(java.time.LocalTime.MAX).atZone(zone).toInstant().toEpochMilli()
                            val steps = devices.sumOf { dev ->
                                DailyTotals.getDailyTotalsForDevice(dev, cal, db).steps.toInt()
                            }
                            if (steps >= goal) day else null
                        }.toSet()
                    }
                }.getOrDefault(emptySet())
            }
            // Only apply if the displayed week didn't change while loading.
            if (previousMonday == null || loadedWeekMonday == monday) {
                goalMetDays = met
                if (_binding != null && viewModel.uiState.value.date.let {
                        it.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                    } == monday
                ) {
                    renderWeekStrip(viewModel.uiState.value.date)
                }
            }
        }
    }

    private fun shiftSelectedWeek(deltaWeeks: Long) {
        val today = LocalDate.now()
        val current = viewModel.uiState.value.date
        val currentMonday = current.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val todayMonday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

        val target: LocalDate = when {
            deltaWeeks < 0 -> {
                if (currentMonday == todayMonday) {
                    currentMonday.minusDays(1)
                } else {
                    val shifted = current.plusWeeks(deltaWeeks)
                    if (shifted.isAfter(today)) today else shifted
                }
            }
            deltaWeeks > 0 -> {
                if (!currentMonday.isBefore(todayMonday)) return
                val shifted = current.plusWeeks(deltaWeeks)
                if (shifted.isAfter(today)) today else shifted
            }
            else -> return
        }
        viewModel.onDaySelected(target.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli())
    }

    private fun renderWeekStrip(selectedDate: LocalDate) {
        val binding = _binding ?: return
        val strip = binding.vbTodayWeekStrip
        strip.removeAllViews()

        val ctx = requireContext()
        val today = LocalDate.now()
        val monday = selectedDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val numTypeface = ResourcesCompat.getFont(ctx, R.font.vb_num)

        val todayMonday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val canGoNext = monday < todayMonday
        binding.vbTodayBtnNextWeek.isEnabled = canGoNext
        binding.vbTodayBtnNextWeek.alpha = if (canGoNext) 1f else 0.25f

        if (loadedWeekMonday != monday) {
            loadWeekGoalMetDays(selectedDate)
        }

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
                setOnTouchListener { _, ev ->
                    weekSwipeDetector?.onTouchEvent(ev) == true
                }
                if (!isFuture) {
                    setOnClickListener {
                        val ts = day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                        viewModel.onDaySelected(ts)
                    }
                }
            }

            val wdTv = TextView(ctx).apply {
                text = if (isToday) requireContext().getString(R.string.vb_ui_s_d2130d70) else weekdayShort(day.dayOfWeek)
                textSize = 11f
                gravity = Gravity.CENTER
                includeFontPadding = false
                setTypeface(null, if (isToday || isSelected) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(
                    ContextCompat.getColor(
                        ctx,
                        when {
                            isSelected && isToday -> R.color.vb_today_pill_dot
                            isToday -> R.color.vb_teal_ink
                            isSelected -> R.color.vb_teal_ink
                            else -> R.color.vb_ink3
                        }
                    )
                )
            }

            val dayTv = TextView(ctx).apply {
                text = day.dayOfMonth.toString()
                textSize = 20f
                gravity = Gravity.CENTER
                typeface = Typeface.create(numTypeface, Typeface.BOLD)
                fontFeatureSettings = "tnum"
                includeFontPadding = false
                setPadding(0, VitaBridgeUiMode.dp(ctx, 3), 0, 0)
                setTextColor(
                    ContextCompat.getColor(
                        ctx,
                        when {
                            isSelected && isToday -> R.color.vb_today_pill_day
                            isSelected -> R.color.vb_teal_ink
                            isToday -> R.color.vb_teal_ink
                            else -> R.color.vb_ink
                        }
                    )
                )
            }

            val dotSize = VitaBridgeUiMode.dp(ctx, if (isToday) 6 else 5)
            val dotView = View(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dotSize, dotSize).apply {
                    topMargin = VitaBridgeUiMode.dp(ctx, 4)
                }
                setBackgroundResource(R.drawable.vb_bg_dot)
                background?.mutate()?.setTint(
                    ContextCompat.getColor(
                        ctx,
                        when {
                            isSelected && isToday -> R.color.vb_today_pill_dot
                            else -> R.color.vb_teal
                        }
                    )
                )
                visibility = if (!isFuture && day in goalMetDays) View.VISIBLE else View.INVISIBLE
            }

            col.addView(wdTv)
            col.addView(dayTv)
            col.addView(dotView)
            strip.addView(col)
        }
    }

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
                binding.vbTodayBridgeIndicator.setWarning(true)
                binding.vbTodayBridgeCard.strokeColor = ContextCompat.getColor(ctx, R.color.vb_amber_border)
                binding.vbTodayBridgeCard.setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_amber_wash))
                binding.vbTodayBridgeTitle.setText(R.string.vb_bridge_warn_title)
                binding.vbTodayBridgeTitle.setTextColor(ContextCompat.getColor(ctx, R.color.vb_amber_ink))
                val issueText = if (whActive && wh.needsAttention) {
                    val code = wh.httpCode?.let { "HTTP $it" } ?: VitaBridgeUiMode.formatSinkErrorKind(wh.errorKind)
                    "出口 · Webhook $code"
                } else {
                    "出口 · JSONL ${VitaBridgeUiMode.formatSinkErrorKind(saf.errorKind)}"
                }
                binding.vbTodayBridgeDetail.text = issueText
                binding.vbTodayBridgeDetail.setTextColor(ContextCompat.getColor(ctx, R.color.vb_amber_ink))
            }
            devices.isEmpty() && !whActive && !safActive -> {
                binding.vbTodayBridgeIndicator.setWarning(false)
                binding.vbTodayBridgeCard.strokeColor = android.graphics.Color.TRANSPARENT
                binding.vbTodayBridgeCard.setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_sheet))
                binding.vbTodayBridgeTitle.setText(R.string.vb_bridge_setup_title)
                binding.vbTodayBridgeTitle.setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
                val doneSteps = (if (devices.isNotEmpty()) 1 else 0) + (if (whActive || safActive) 1 else 0)
                binding.vbTodayBridgeDetail.text = "已完成 $doneSteps / 3 项 ›"
                binding.vbTodayBridgeDetail.setTextColor(ContextCompat.getColor(ctx, R.color.vb_teal_ink))
            }
            else -> {
                binding.vbTodayBridgeIndicator.setWarning(false)
                binding.vbTodayBridgeCard.strokeColor = android.graphics.Color.TRANSPARENT
                binding.vbTodayBridgeCard.setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_sheet))
                binding.vbTodayBridgeTitle.setText(R.string.vb_bridge_ok_title)
                binding.vbTodayBridgeTitle.setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))

                val latestSuccess = listOfNotNull(
                    wh.takeIf { whActive && it.lastSuccessMs > 0L },
                    saf.takeIf { safActive && it.lastSuccessMs > 0L }
                ).maxByOrNull { it.lastSuccessMs }

                if (latestSuccess != null) {
                    val timeStr = TIME_FMT.format(
                        Instant.ofEpochMilli(latestSuccess.lastSuccessMs).atZone(ZoneId.systemDefault())
                    )
                    binding.vbTodayBridgeDetail.text = getString(
                        R.string.vb_bridge_ok_detail,
                        timeStr,
                        latestSuccess.lastRecordCount
                    )
                    binding.vbTodayBridgeDetail.setTextColor(ContextCompat.getColor(ctx, R.color.vb_leaf_ink))
                } else {
                    binding.vbTodayBridgeDetail.setText(R.string.vb_bridge_idle_detail)
                    binding.vbTodayBridgeDetail.setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                }
            }
        }
    }

    private fun showQuickSetupDialog() {
        val ctx = requireContext()
        val items = arrayOf(
            requireContext().getString(R.string.vb_ui_s_a23ad6c9),
            requireContext().getString(R.string.vb_ui_s_d2e1dc34),
            requireContext().getString(R.string.vb_ui_s_bf6bc6f6)
        )
        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.vb_bridge_setup_title)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> startActivity(Intent(ctx, VitaBridgeHealthConnectActivity::class.java))
                    1 -> startActivity(Intent(ctx, DiscoveryActivityV2::class.java))
                    2 -> startActivity(Intent(ctx, VitaBridgeDataOutletsActivity::class.java))
                }
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun enterEditMode() {
        viewModel.onStartEditing()
        applyEditUi(true)
    }

    private fun exitEditMode(commit: Boolean) {
        if (commit) {
            viewModel.onFinishEditing()
        } else {
            viewModel.onDiscardEditing()
        }
        applyEditUi(false)
    }

    private fun applyEditUi(editing: Boolean) {
        isEditing = editing
        val binding = _binding ?: return
        binding.vbTodayEditBar.isVisible = editing
        binding.vbTodayAddWidgetSlot.isVisible = !editing
        binding.vbTodayBridgeCard.isVisible = !editing
        binding.vbTodayBtnCalendar.isVisible = !editing
        (activity as? DashboardHost)?.onDashboardEditingChanged(editing)
    }

    private fun confirmDiscardEdits() {
        MaterialAlertDialogBuilder(requireContext())
            .setTitle(requireContext().getString(R.string.vb_ui_s_34182ef3))
            .setPositiveButton(requireContext().getString(R.string.vb_ui_s_b8a81b7a)) { _, _ ->
                exitEditMode(commit = false)
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun handleEvent(event: DashboardEvent) {
        if (_binding == null) return
        when (event) {
            is DashboardEvent.WidgetAdded -> {
                binding.vbTodayWidgetGrid.post {
                    if (_binding == null) return@post
                    binder?.cardOf(event.instanceId)?.doOnLayout { card ->
                        binding.vbTodayScroll.smoothScrollTo(0, binding.vbTodayWidgetGrid.top + card.top)
                    }
                    binder?.highlight(event.instanceId)
                }
            }
            DashboardEvent.OpenWidgetPicker -> {
                pickWidget.launch(Intent(requireContext(), WidgetPickerActivity::class.java))
            }
            DashboardEvent.NoWidgetsAvailable -> {
                MaterialAlertDialogBuilder(requireContext())
                    .setTitle(R.string.widgets_add_widget)
                    .setMessage(R.string.no_supported_devices_found)
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
            is DashboardEvent.ShowUndo -> showUndo(event.action)
            is DashboardEvent.OpenWidgetSettings -> widgetSettingsLauncher.launch(
                WidgetInstanceSettingsActivity.createIntent(requireContext(), event.columns, event.instance)
            )
        }
    }

    private fun showUndo(action: DashboardUndoAction) {
        if (_binding == null) return
        val message = when (action) {
            DashboardUndoAction.DELETE_WIDGET -> R.string.widgets_deleted
            DashboardUndoAction.RESTORE_CLASSIC_DESIGN -> R.string.dashboard_notice_design_restored
        }
        snackbar?.dismiss()
        snackbar = Snackbar.make(requireView(), message, Snackbar.LENGTH_LONG)
            .setAction(R.string.undo) {
                when (action) {
                    DashboardUndoAction.DELETE_WIDGET -> viewModel.onUndoDelete()
                    DashboardUndoAction.RESTORE_CLASSIC_DESIGN -> viewModel.onUndoRestoreClassicDesign()
                }
            }
            .apply {
                if (action == DashboardUndoAction.DELETE_WIDGET && binding.vbTodayEditBar.isVisible) {
                    anchorView = binding.vbTodayEditBar
                }
                show()
            }
    }

    private fun jumpToToday() {
        val ts = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        viewModel.onDaySelected(ts)
    }

    override fun onVitaBridgeTabReselected() {
        _binding?.vbTodayScroll?.smoothScrollTo(0, 0)
        if (!viewModel.uiState.value.isToday) {
            jumpToToday()
        }
    }

    override fun onLongPress(item: PlacedWidget, card: View) {
        enterEditMode()
        dragController.start(card)
    }

    override fun onEditClick(item: PlacedWidget, button: View) {
        showWidgetActionSheet(item)
    }

    override fun onMove(item: PlacedWidget, offset: Int) {
        viewModel.onMove(item.instance.instanceId, offset)
    }

    private fun showWidgetActionSheet(item: PlacedWidget) {
        val ctx = requireContext()
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        val instanceId = item.instance.instanceId
        val dialog = BottomSheetDialog(ctx)

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(20), dp(12), dp(20), dp(30))
        }

        // Drag handle
        root.addView(
            View(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp(38), dp(4)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    bottomMargin = dp(14)
                }
                setBackgroundResource(R.drawable.vb_bg_pill_sunk_outline)
            }
        )

        root.addView(
            TextView(ctx).apply {
                text = item.widget.displayName(ctx)
                textSize = 19f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
            }
        )
        root.addView(
            TextView(ctx).apply {
                text = requireContext().getString(R.string.vb_ui_s_545cb027)
                textSize = 12.5f
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                setPadding(0, dp(3), 0, dp(14))
            }
        )

        // Quick inline controls: one-tap size/variant pills + quick move up/down reorder
        if (item.widget.variants.size > 1) {
            val variantRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }
            item.widget.variants.take(4).forEachIndexed { vIdx, variant ->
                val isCurrent = variant.id == item.variant.id
                val label = ctx.getString(variant.name)
                variantRow.addView(
                    TextView(ctx).apply {
                        text = label
                        textSize = 12f
                        maxLines = 1
                        gravity = Gravity.CENTER
                        includeFontPadding = false
                        setTypeface(null, if (isCurrent) Typeface.BOLD else Typeface.NORMAL)
                        setTextColor(
                            ContextCompat.getColor(
                                ctx,
                                if (isCurrent) R.color.vb_teal_ink else R.color.vb_ink2
                            )
                        )
                        setBackgroundResource(
                            if (isCurrent) R.drawable.vb_bg_pill_teal_tint else R.drawable.vb_bg_tile_12
                        )
                        setPadding(dp(8), dp(9), dp(8), dp(9))
                        isClickable = true
                        isFocusable = true
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (vIdx > 0) marginStart = dp(6)
                        }
                        setOnClickListener {
                            viewModel.onVariantSelected(instanceId, variant.id)
                            dialog.dismiss()
                        }
                    }
                )
            }
            root.addView(variantRow)
        }

        val reorderRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        listOf("前移一位" to -1, "后移一位" to 1).forEachIndexed { rIdx, (label, delta) ->
            reorderRow.addView(
                TextView(ctx).apply {
                    text = label
                    textSize = 12.5f
                    maxLines = 1
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                    setBackgroundResource(R.drawable.vb_bg_tile_12)
                    setPadding(dp(10), dp(10), dp(10), dp(10))
                    isClickable = true
                    isFocusable = true
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (rIdx > 0) marginStart = dp(8)
                    }
                    setOnClickListener {
                        viewModel.onMove(instanceId, delta)
                        dialog.dismiss()
                    }
                }
            )
        }
        root.addView(reorderRow)

        data class SheetAction(
            val title: String,
            val subtitle: String,
            val iconRes: Int,
            val destructive: Boolean = false,
            val onClick: () -> Unit
        )

        val actions = buildList {
            if (item.widget.variants.size > 1) {
                add(
                    SheetAction(
                        title = requireContext().getString(R.string.vb_ui_s_59b52bcc),
                        subtitle = requireContext().getString(R.string.vb_ui_s_71903a56),
                        iconRes = R.drawable.ic_vb_palette
                    ) {
                        dialog.dismiss()
                        showVariantSheet(item)
                    }
                )
            }
            add(
                SheetAction(
                    title = requireContext().getString(R.string.vb_ui_s_c86158a8),
                    subtitle = requireContext().getString(R.string.vb_ui_s_61cbc8fb),
                    iconRes = R.drawable.ic_vb_tab_settings
                ) {
                    dialog.dismiss()
                    viewModel.onOpenSettings(instanceId)
                }
            )
            add(
                SheetAction(
                    title = requireContext().getString(R.string.vb_ui_s_ec4e49f4),
                    subtitle = requireContext().getString(R.string.vb_ui_s_a8a3365e),
                    iconRes = R.drawable.ic_vb_plus
                ) {
                    dialog.dismiss()
                    viewModel.onDuplicate(instanceId)
                }
            )
            add(
                SheetAction(
                    title = requireContext().getString(R.string.vb_ui_s_13d6f709),
                    subtitle = requireContext().getString(R.string.vb_ui_s_d747e0b0),
                    iconRes = R.drawable.ic_vb_trash,
                    destructive = true
                ) {
                    dialog.dismiss()
                    viewModel.onDelete(instanceId)
                }
            )
        }

        val card = com.google.android.material.card.MaterialCardView(ctx).apply {
            radius = dp(20).toFloat()
            cardElevation = dp(2).toFloat()
            setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_sheet))
            strokeWidth = 0
        }
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        actions.forEachIndexed { idx, act ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                setPadding(dp(16), dp(14), dp(16), dp(14))
                setOnClickListener { act.onClick() }
            }
            val iconWrap = android.widget.FrameLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
                setBackgroundResource(
                    if (act.destructive) R.drawable.vb_bg_pill_amber_tint else R.drawable.vb_bg_tile_12
                )
                addView(
                    android.widget.ImageView(ctx).apply {
                        layoutParams = android.widget.FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
                        setImageResource(act.iconRes)
                        setColorFilter(
                            ContextCompat.getColor(
                                ctx,
                                if (act.destructive) R.color.vb_amber_ink else R.color.vb_ink2
                            )
                        )
                    }
                )
            }
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(12)
                }
                addView(
                    TextView(ctx).apply {
                        text = act.title
                        textSize = 15f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(
                            ContextCompat.getColor(
                                ctx,
                                if (act.destructive) R.color.vb_amber_ink else R.color.vb_ink
                            )
                        )
                    }
                )
                addView(
                    TextView(ctx).apply {
                        text = act.subtitle
                        textSize = 12f
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                        setPadding(0, dp(2), 0, 0)
                    }
                )
            }
            row.addView(iconWrap)
            row.addView(col)
            box.addView(row)
            if (idx < actions.lastIndex) {
                box.addView(
                    View(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                            marginStart = dp(64)
                            marginEnd = dp(16)
                        }
                        setBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_hair))
                    }
                )
            }
        }
        card.addView(box)
        root.addView(card)

        VitaBridgeUiMode.applyVitaBridgeBottomSheet(dialog, root)
        dialog.show()
    }

    @SuppressLint("InflateParams")
    private fun showVariantSheet(item: PlacedWidget) {
        val ctx = requireContext()
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        val sheet = BottomSheetDialog(ctx)
        val view = layoutInflater.inflate(R.layout.dashboard_widget_edit_sheet, null)
        view.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        view.setPadding(dp(16), dp(14), dp(16), dp(28))
        view.findViewById<TextView>(R.id.dashboard_edit_title)?.apply {
            text = "${item.widget.displayName(ctx)} · 选择样式"
            textSize = 18f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
        }
        val variants = view.findViewById<WidgetGridLayout>(R.id.dashboard_edit_variants)
        showVariantPreviews(variants, item.widget, item.variant.id) { variant ->
            viewModel.onVariantSelected(item.instance.instanceId, variant.id)
            sheet.dismiss()
        }
        VitaBridgeUiMode.applyVitaBridgeBottomSheet(sheet, view)
        sheet.show()
    }

    private fun migrateDefaultEnergyWidgetOnce(ctx: Context) {
        val prefs = androidx.preference.PreferenceManager.getDefaultSharedPreferences(ctx)
        if (prefs.getBoolean(PREF_MIGRATED_ENERGY_V1, false)) return
        prefs.edit().putBoolean(PREF_MIGRATED_ENERGY_V1, true).apply()

        val layouts = nodomain.freeyourgadget.gadgetbridge.widgets.WidgetLayoutStore.storedLayouts()
        if (layouts.isEmpty()) return

        val energyId = VitaBridgeDailyEnergyWidget.id
        val legacyCalorieIds = setOf("calories", "activecalories")
        var changed = false
        val updated = layouts.mapValues { (_, placements) ->
            if (placements.any { it.instance.typeId == energyId }) {
                placements
            } else {
                changed = true
                val filtered = placements.filterNot { it.instance.typeId in legacyCalorieIds }.toMutableList()
                val energyPlacement = nodomain.freeyourgadget.gadgetbridge.widgets.WidgetPlacement(
                    nodomain.freeyourgadget.gadgetbridge.widgets.WidgetInstance(energyId, energyId),
                    nodomain.freeyourgadget.gadgetbridge.widgets.WidgetVariant.WIDE.id,
                    0
                )
                val insertAt = filtered.size.coerceAtMost(2)
                filtered.add(insertAt, energyPlacement)
                filtered
            }
        }
        if (changed) {
            nodomain.freeyourgadget.gadgetbridge.widgets.WidgetLayoutStore.replaceLayouts(updated)
        }
    }

    companion object {
        private const val PREF_MIGRATED_ENERGY_V1 = "vitabridge_migrated_energy_widget_v1"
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
