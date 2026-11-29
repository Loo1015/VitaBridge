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
import android.view.Gravity
import android.view.LayoutInflater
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
import kotlinx.coroutines.launch
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.DashboardHost
import nodomain.freeyourgadget.gadgetbridge.activities.dashboard.DashboardCalendarActivity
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
import nodomain.freeyourgadget.gadgetbridge.activities.preferences.HealthConnectPreferencesActivity
import nodomain.freeyourgadget.gadgetbridge.databinding.FragmentVbTodayBinding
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

    private val pickWidget = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode != Activity.RESULT_OK || data == null) return@registerForActivityResult
        val typeId = data.getStringExtra(WidgetPickerActivity.EXTRA_TYPE_ID) ?: return@registerForActivityResult
        val variantId = data.getStringExtra(WidgetPickerActivity.EXTRA_VARIANT_ID) ?: return@registerForActivityResult
        viewModel.onWidgetPicked(typeId, variantId)
    }

    private val calendarLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val timeMillis = result.data!!.getLongExtra(DashboardCalendarActivity.EXTRA_TIMESTAMP, 0)
            if (timeMillis != 0L) {
                viewModel.onDaySelected(timeMillis)
            }
        }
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

        VitaBridgeUiMode.applySystemTopPadding(binding.vbTodayContent, extraTopDp = 8)

        ViewCompat.setOnApplyWindowInsetsListener(binding.vbTodayEditBar) { bar, insets ->
            bar.updatePadding(bottom = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom)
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
            val intent = Intent(requireActivity(), DashboardCalendarActivity::class.java)
            val date = viewModel.uiState.value.date
            intent.putExtra(
                DashboardCalendarActivity.EXTRA_TIMESTAMP,
                date.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            )
            calendarLauncher.launch(intent)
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
            binding.vbTodayGreeting.text = getString(R.string.vb_return_today, "周$weekdayZh")
            binding.vbTodayGreeting.setTextColor(ContextCompat.getColor(requireContext(), R.color.vb_teal_ink))
        }
    }

    private fun renderWeekStrip(selectedDate: LocalDate) {
        val binding = _binding ?: return
        val strip = binding.vbTodayWeekStrip
        strip.removeAllViews()

        val ctx = requireContext()
        val today = LocalDate.now()
        val monday = selectedDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val numTypeface = ResourcesCompat.getFont(ctx, R.font.vb_num)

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
                if (!isFuture) {
                    setOnClickListener {
                        val ts = day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
                        viewModel.onDaySelected(ts)
                    }
                }
            }

            val wdTv = TextView(ctx).apply {
                text = if (isToday) "今" else weekdayShort(day.dayOfWeek)
                textSize = 11f
                gravity = Gravity.CENTER
                includeFontPadding = false
                setTypeface(null, if (isToday) Typeface.BOLD else Typeface.NORMAL)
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
                visibility = if (isFuture) View.INVISIBLE else View.VISIBLE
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
                    val code = wh.httpCode?.let { "HTTP $it" } ?: wh.errorKind.name
                    "出口 · Webhook $code"
                } else {
                    "出口 · JSONL ${saf.errorKind.name}"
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
                binding.vbTodayBridgeDetail.text = getString(R.string.vb_bridge_setup_detail, 1)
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
            "① Health Connect 统一授权",
            "② 配对手环或体脂秤",
            "③ 配置数据出口（Webhook / JSONL）"
        )
        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.vb_bridge_setup_title)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> startActivity(Intent(ctx, HealthConnectPreferencesActivity::class.java))
                    1 -> startActivity(Intent(ctx, DiscoveryActivityV2::class.java))
                    2 -> (activity as? VitaBridgeTabHost)?.navigateToVitaBridgeTab(VitaBridgeUiMode.TAB_SETTINGS)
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
            .setTitle(R.string.workout_template_discard_title)
            .setPositiveButton(R.string.workout_template_discard) { _, _ ->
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
        val instanceId = item.instance.instanceId
        val popup = PopupMenu(requireContext(), button)
        popup.inflate(R.menu.dashboard_widget_edit_menu)
        popup.menu.findItem(R.id.dashboard_widget_variant).isVisible = item.widget.variants.size > 1
        popup.setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                R.id.dashboard_widget_variant -> showVariantSheet(item)
                R.id.dashboard_widget_settings -> viewModel.onOpenSettings(instanceId)
                R.id.dashboard_widget_duplicate -> viewModel.onDuplicate(instanceId)
                R.id.dashboard_widget_delete -> viewModel.onDelete(instanceId)
                else -> return@setOnMenuItemClickListener false
            }
            true
        }
        popup.show()
    }

    override fun onMove(item: PlacedWidget, offset: Int) {
        viewModel.onMove(item.instance.instanceId, offset)
    }

    @SuppressLint("InflateParams")
    private fun showVariantSheet(item: PlacedWidget) {
        val sheet = BottomSheetDialog(requireContext())
        val view = layoutInflater.inflate(R.layout.dashboard_widget_edit_sheet, null)
        view.findViewById<TextView>(R.id.dashboard_edit_title).text = item.widget.displayName(requireContext())
        val variants = view.findViewById<WidgetGridLayout>(R.id.dashboard_edit_variants)
        showVariantPreviews(variants, item.widget, item.variant.id) { variant ->
            viewModel.onVariantSelected(item.instance.instanceId, variant.id)
            sheet.dismiss()
        }
        sheet.setContentView(view)
        sheet.behavior.maxWidth = resources.displayMetrics.widthPixels
        sheet.behavior.skipCollapsed = true
        sheet.behavior.state = BottomSheetBehavior.STATE_EXPANDED
        sheet.show()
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
