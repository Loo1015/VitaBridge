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
import android.content.ClipData
import android.content.ClipboardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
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
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.material.snackbar.Snackbar
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.discovery.DiscoveryActivityV2
import nodomain.freeyourgadget.gadgetbridge.databinding.FragmentVbTodayBinding
import nodomain.freeyourgadget.gadgetbridge.devices.RealtimeHeartRateMode
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.ActivitySample
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.model.DailyTotals
import nodomain.freeyourgadget.gadgetbridge.model.DeviceService
import nodomain.freeyourgadget.gadgetbridge.model.HeartRateSample
import nodomain.freeyourgadget.gadgetbridge.model.RecordedDataTypes
import nodomain.freeyourgadget.gadgetbridge.util.DateTimeUtils
import nodomain.freeyourgadget.gadgetbridge.util.SleepRangeUtils
import nodomain.freeyourgadget.gadgetbridge.vitabridge.CloudV1Session
import nodomain.freeyourgadget.gadgetbridge.vitabridge.DailyBriefInput
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeDailyBriefFormatter
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeLiveHeartRateController
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeLiveHeartRateController.LiveHrState
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeRestingHrEstimator
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSecretStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSleepDayAttribution
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeThrottledLiveHrTransport
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ImportedVitalMetric
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.VitaBridgeImportedHistoryArbiter
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.VitaBridgeImportedHistoryDb
import nodomain.freeyourgadget.gadgetbridge.widgets.WidgetActions
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayCardId
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure guard deciding whether `ACTION_DEVICE_CHANGED` should rebuild Today metric cards.
 * Initial live-HR state is [LiveHrState.IDLE], so rebuilding on every non-DISCONNECTED state
 * caused unnecessary full DOM teardown/flicker whenever unrelated device broadcasts arrived.
 */
internal fun shouldRebuildTodayCardsOnDeviceChanged(
    selectedDate: LocalDate,
    today: LocalDate,
    liveHrState: LiveHrState,
): Boolean = selectedDate == today && (
    liveHrState is LiveHrState.CONNECTING ||
        liveHrState is LiveHrState.STREAMING ||
        liveHrState is LiveHrState.DEVICE_MANAGED
)

internal data class Baseline14dDeltas(
    val sleepDeltaMinutes: Int? = null,
    val rhrDeltaBpm: Int? = null,
    val hrvDeltaMs: Int? = null,
) {
    val isEmpty: Boolean
        get() = sleepDeltaMinutes == null && rhrDeltaBpm == null && hrvDeltaMs == null
}

/**
 * Pure 14-day personal baseline delta calculator. Emits numeric deltas only (no subjective words).
 */
internal object VitaBridgeBaselineDeltaCalculator {
    const val WINDOW_DAYS = 14
    const val MIN_BASELINE_DAYS = 3

    fun computeDeltaInt(
        currentValue: Int?,
        baselineDailyValues: Collection<Int>,
        minDays: Int = MIN_BASELINE_DAYS,
    ): Int? {
        if (currentValue == null || currentValue <= 0) return null
        val valid = baselineDailyValues.filter { it > 0 }
        if (valid.size < minDays) return null
        return (currentValue - valid.average()).roundToInt()
    }

    fun compute(
        currentSleepMin: Int?,
        baselineSleepMin: Collection<Int>,
        currentRhr: Int?,
        baselineRhr: Collection<Int>,
        currentHrv: Int?,
        baselineHrv: Collection<Int>,
        minDays: Int = MIN_BASELINE_DAYS,
    ): Baseline14dDeltas = Baseline14dDeltas(
        sleepDeltaMinutes = computeDeltaInt(currentSleepMin, baselineSleepMin, minDays),
        rhrDeltaBpm = computeDeltaInt(currentRhr, baselineRhr, minDays),
        hrvDeltaMs = computeDeltaInt(currentHrv, baselineHrv, minDays),
    )

    fun formatSignedMinutes(deltaMinutes: Int): String {
        if (deltaMinutes == 0) return "0m"
        val sign = if (deltaMinutes > 0) "+" else "-"
        val total = abs(deltaMinutes)
        val hours = total / 60
        val mins = total % 60
        return when {
            hours > 0 && mins > 0 -> "$sign${hours}h${mins}m"
            hours > 0 -> "$sign${hours}h"
            else -> "$sign${mins}m"
        }
    }

    fun formatSignedInt(delta: Int): String = when {
        delta > 0 -> "+$delta"
        delta < 0 -> "$delta"
        else -> "0"
    }

    fun formatStripText(deltas: Baseline14dDeltas, context: Context? = null): String? {
        if (deltas.isEmpty) return null
        val parts = mutableListOf<String>()
        deltas.sleepDeltaMinutes?.let { d ->
            val formatted = formatSignedMinutes(d)
            parts += context?.getString(R.string.vb_ux_baseline_sleep_delta, formatted) ?: "Sleep $formatted"
        }
        deltas.rhrDeltaBpm?.let { d ->
            val formatted = formatSignedInt(d)
            parts += context?.getString(R.string.vb_ux_baseline_rhr_delta, formatted) ?: "RHR $formatted"
        }
        deltas.hrvDeltaMs?.let { d ->
            val formatted = formatSignedInt(d)
            parts += context?.getString(R.string.vb_ux_baseline_hrv_delta, formatted) ?: "HRV $formatted ms"
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
    }
}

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
    private var seenWeekGoalCacheGeneration: Long = weekGoalCacheGeneration
    private var loadedWeekMonday: LocalDate? = null
    private var snapshot: TodaySnapshot? = null
    private var loadJob: Job? = null
    private var weekGoalJob: Job? = null
    private var baselineJob: Job? = null
    private val baselineDeltaCache = HashMap<LocalDate, Baseline14dDeltas>()
    private var cachedSecretStore: VitaBridgeSecretStore? = null
    private var bridgePermissionJob: Job? = null
    private var bridgeHasReadPermission: Boolean? = null
    private var prefetchJob: Job? = null
    private var initialLoadTriggered = false
    private var receiverRegistered = false

    private data class InlineLiveHrHolder(
        val card: MaterialCardView,
        val lampView: VitaBridgeStatusLampView?,
        val valueView: TextView,
        val subtitleView: TextView,
        val barView: VitaBridgeSegmentedBarView,
        val pillLabel: TextView,
        val device: GBDevice,
        val mode: RealtimeHeartRateMode,
        val idleLampKind: VitaBridgeStatusLampView.Kind,
        val idleLampText: String?,
        val idleValue: CharSequence,
        val idleSubtitle: String,
        val snapshot: TodaySnapshot,
    )

    private var inlineLiveHr: InlineLiveHrHolder? = null
    private val liveHrHandler = Handler(Looper.getMainLooper())
    private fun serviceForInlineLiveHr() = inlineLiveHr?.device?.let { GBApplication.deviceService(it) }
        ?: GBApplication.deviceService()

    private val liveHrController = VitaBridgeLiveHeartRateController(
        nowMs = { System.currentTimeMillis() },
        transport = VitaBridgeThrottledLiveHrTransport(
            nowMs = { System.currentTimeMillis() },
            onSetRealtimeEnabled = { enabled ->
                serviceForInlineLiveHr().onEnableRealtimeHeartRateMeasurement(enabled)
            },
            onRequestOneShot = {
                serviceForInlineLiveHr().onHeartRateTest()
            },
        ),
    )
    private val liveHrTicker = object : Runnable {
        override fun run() {
            liveHrController.onTick()
            renderInlineLiveHrState()
            val st = liveHrController.state
            if (st is LiveHrState.CONNECTING || st is LiveHrState.STREAMING) {
                liveHrHandler.postDelayed(this, 1_000L)
            }
        }
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                GBApplication.ACTION_NEW_DATA -> {
                    VitaBridgeCalendarSheet.invalidateCache()
                    VitaBridgeTodaySnapshotLoader.invalidateCache()
                    nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeMetricDetailRepository.invalidateCache()
                    weekGoalMetCache.clear()
                    baselineDeltaCache.clear()
                    loadWeekGoalMetDays(selectedDate, force = true)
                    refreshSnapshot(forceRefresh = true)
                }
                VitaBridgeHealthStore.ACTION_HEALTH_UPDATED -> {
                    VitaBridgeCalendarSheet.invalidateCache()
                    VitaBridgeTodaySnapshotLoader.invalidateCache()
                    nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeMetricDetailRepository.invalidateCache()
                    baselineDeltaCache.clear()
                    renderBridgeStatus()
                    (activity as? VitaBridgeTabHost)?.refreshVitaBridgeBadge()
                    refreshSnapshot(forceRefresh = true)
                }
                GBDevice.ACTION_DEVICE_CHANGED -> {
                    renderBridgeStatus()
                    val boundAddress = inlineLiveHr?.device?.address
                    val changed = intent.getParcelableExtra<GBDevice>(GBDevice.EXTRA_DEVICE)
                    val boundDisconnected = boundAddress != null && changed?.address == boundAddress &&
                        changed.state != GBDevice.State.INITIALIZED &&
                        changed.state != GBDevice.State.CONNECTED
                    val boundReconnected = boundAddress != null && changed?.address == boundAddress &&
                        (changed.state == GBDevice.State.INITIALIZED || changed.state == GBDevice.State.CONNECTED)
                    if (boundDisconnected) {
                        liveHrHandler.removeCallbacks(liveHrTicker)
                        liveHrController.onConnectionChanged(false)
                        renderInlineLiveHrState()
                    } else if (boundReconnected && liveHrController.state is LiveHrState.DISCONNECTED) {
                        inlineLiveHr?.let { liveHrController.bindDevice(it.mode, isConnected = true) }
                        renderInlineLiveHrState()
                    }
                    if (shouldRebuildTodayCardsOnDeviceChanged(selectedDate, LocalDate.now(), liveHrController.state)) {
                        snapshot?.takeIf { it.day == selectedDate }?.let(::renderCards)
                    }
                }
                DeviceService.ACTION_REALTIME_SAMPLES -> {
                    if (inlineLiveHr != null) {
                        val extraDev = intent.getParcelableExtra<GBDevice>(GBDevice.EXTRA_DEVICE)
                        val boundAddress = inlineLiveHr?.device?.address
                        if (extraDev != null && boundAddress != null && extraDev.address != boundAddress) {
                            return
                        }
                        val sample = intent.getSerializableExtra(DeviceService.EXTRA_REALTIME_SAMPLE)
                        val bpm = when (sample) {
                            is ActivitySample -> sample.heartRate
                            is HeartRateSample -> sample.heartRate
                            else -> 0
                        }
                        if (bpm > 0) {
                            liveHrController.onHeartRateSample(bpm)
                            renderInlineLiveHrState()
                        }
                    }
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
        VitaBridgeUiMode.applyRippleForeground(binding.vbTodayBtnCalendar, cornerRadiusDp = 99)
        VitaBridgeUiMode.applyRippleForeground(binding.vbTodayBtnEdit, cornerRadiusDp = 99)

        ensurePresetInitialized()

        binding.vbTodaySwipeRefresh.setColorSchemeResources(R.color.vb_teal, R.color.vb_teal_deep)
        binding.vbTodaySwipeRefresh.setProgressBackgroundColorSchemeResource(R.color.vb_sheet)
        ViewCompat.setOnApplyWindowInsetsListener(binding.vbTodaySwipeRefresh) { view, insets ->
            val top = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            val ctx = view.context
            binding.vbTodaySwipeRefresh.setProgressViewOffset(
                false,
                top + VitaBridgeUiMode.dp(ctx, 8),
                top + VitaBridgeUiMode.dp(ctx, 56),
            )
            insets
        }
        binding.vbTodaySwipeRefresh.setOnRefreshListener {
            triggerPullToSync()
        }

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
            selectDate(LocalDate.now())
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
            when {
                VitaBridgeHealthStore(ctx).hasAnyActionNeeded(prefs) ->
                    requestHealthConnect.launch(VitaBridgeDataOutletsActivity.createIntent(ctx))
                devices.isEmpty() && !prefs.hasAnyActiveSink() -> showQuickSetupDialog()
                else -> (activity as? VitaBridgeTabHost)?.navigateToVitaBridgeTab(VitaBridgeUiMode.TAB_DEVICES)
            }
        }

        binding.vbTodayDateHeader.onHorizontalSwipe = ::shiftSelectedDay
        binding.vbTodayWeekBar.onHorizontalSwipe = ::shiftSelectedWeek

        val filter = IntentFilter().apply {
            addAction(GBApplication.ACTION_NEW_DATA)
            addAction(VitaBridgeHealthStore.ACTION_HEALTH_UPDATED)
            addAction(GBDevice.ACTION_DEVICE_CHANGED)
            addAction(DeviceService.ACTION_REALTIME_SAMPLES)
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
        if (bridgeHasReadPermission != null) refreshBridgePermissionStatus()
        renderHint()
        loadWeekGoalMetDays(selectedDate)
        refreshSnapshot(forceRefresh = (selectedDate == LocalDate.now()))
    }

    override fun onPause() {
        stopInlineLiveHr()
        super.onPause()
    }

    override fun onDestroyView() {
        stopInlineLiveHr()
        inlineLiveHr = null
        loadJob?.cancel()
        weekGoalJob?.cancel()
        baselineJob?.cancel()
        baselineJob = null
        baselineDeltaCache.clear()
        bridgePermissionJob?.cancel()
        prefetchJob?.cancel()
        bridgePermissionJob = null
        bridgeHasReadPermission = null
        snapshot = null
        loadedWeekMonday = null
        _binding?.vbTodaySwipeRefresh?.isRefreshing = false
        if (receiverRegistered) {
            LocalBroadcastManager.getInstance(requireContext()).unregisterReceiver(receiver)
            receiverRegistered = false
        }
        _binding = null
        super.onDestroyView()
    }

    // ---------------- Preset / data ----------------

    private fun ensurePresetInitialized() {
        val ctx = requireContext()
        val prefs = VitaBridgePrefs(ctx)
        if (prefs.readTodayLayout().first.isNotEmpty()) return
        viewLifecycleOwner.lifecycleScope.launch {
            val preset = VitaBridgeTodayLayoutEngine.resolveInitialPreset(
                hasScaleDevice = withContext(Dispatchers.IO) { hasScaleDevice() },
                hasRecentStrengthWorkout = hasRecentStrengthWorkout(ctx),
            )
            if (prefs.todayPreset.isNotEmpty()) return@launch
            prefs.todayPreset = VitaBridgeTodayLayoutEngine.prefValue(preset)
            renderHint()
            snapshot?.takeIf { it.day == selectedDate }?.let(::renderCards)
        }
    }

    private fun triggerPullToSync() {
        val devices = runCatching { GBApplication.app().deviceManager.devices }.getOrDefault(emptyList())
        for (dev in devices) {
            if (dev.isInitialized && !dev.isBusy) {
                runCatching {
                    GBApplication.deviceService(dev).onFetchRecordedData(RecordedDataTypes.TYPE_SYNC)
                }
            }
        }
        VitaBridgeCalendarSheet.invalidateCache()
        VitaBridgeTodaySnapshotLoader.invalidateCache()
        nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeMetricDetailRepository.invalidateCache()
        weekGoalMetCache.clear()
        baselineDeltaCache.clear()
        renderBridgeStatus()
        loadWeekGoalMetDays(selectedDate, force = true)
        refreshSnapshot(forceRefresh = true)
    }

    private fun refreshSnapshot(forceRefresh: Boolean = false) {
        val binding = _binding ?: return
        val context = requireContext()
        val day = selectedDate
        val cached = VitaBridgeTodaySnapshotLoader.peekCached(day)
        if (cached != null) {
            binding.vbTodayProgress.isVisible = false
            binding.vbTodayCardsContainer.alpha = 1f
            binding.vbTodayCardsContainer.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            if (snapshot != cached.snapshot) {
                snapshot = cached.snapshot
                renderCards(cached.snapshot)
                renderBaselineStrip(cached.snapshot)
            }
            if (!forceRefresh && cached.isFresh) {
                binding.vbTodaySwipeRefresh.isRefreshing = false
                loadJob?.cancel()
                scheduleAdjacentPrefetch(day)
                return
            }
        }

        loadJob?.cancel()
        val loadingDate = snapshot?.day != day
        binding.vbTodayProgress.isVisible = loadingDate && !binding.vbTodaySwipeRefresh.isRefreshing
        binding.vbTodayCardsContainer.alpha = if (loadingDate) 0.55f else 1f
        binding.vbTodayCardsContainer.importantForAccessibility =
            if (loadingDate) View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            else View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
        loadJob = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val loaded = try {
                    withContext(Dispatchers.IO) {
                        VitaBridgeTodaySnapshotLoader.load(context, day, forceRefresh = forceRefresh)
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null
                }
                if (day != selectedDate || _binding !== binding) return@launch
                if (loaded != null) {
                    if (loaded != snapshot) {
                        snapshot = loaded
                        renderCards(loaded)
                    }
                    renderBaselineStrip(loaded)
                    scheduleAdjacentPrefetch(day)
                } else if (loadingDate) {
                    snapshot = null
                    baselineJob?.cancel()
                    binding.vbTodayBaselineStrip.isVisible = false
                    binding.vbTodayCardsContainer.removeAllViews()
                    binding.vbTodayCardsContainer.addView(
                        todayMessage(
                            getString(R.string.vb_today_empty_load_error),
                            getString(R.string.vb_today_empty_retry) to { refreshSnapshot(forceRefresh = true) },
                        )
                    )
                }
                binding.vbTodayProgress.isVisible = false
                binding.vbTodayCardsContainer.alpha = 1f
                binding.vbTodayCardsContainer.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            } finally {
                if (_binding === binding) {
                    binding.vbTodaySwipeRefresh.isRefreshing = false
                }
            }
        }
    }

    private fun renderBaselineStrip(s: TodaySnapshot) {
        val binding = _binding ?: return
        val ctx = context ?: return
        if (s.sleep == null && s.hr == null && s.hrv == null) {
            baselineJob?.cancel()
            binding.vbTodayBaselineStrip.isVisible = false
            return
        }
        baselineDeltaCache[s.day]?.let { cached ->
            applyBaselineStrip(cached, ctx)
            return
        }
        val day = s.day
        val currentSleep = s.sleep?.totalMinutes
        val currentRhr = s.hr?.resting
        val currentHrv = s.hrv?.let { if (it.lastNight > 0) it.lastNight else it.weeklyAverage }
        val appCtx = ctx.applicationContext ?: ctx
        baselineJob?.cancel()
        baselineJob = viewLifecycleOwner.lifecycleScope.launch {
            val deltas = withContext(Dispatchers.IO) {
                loadBaseline14dDeltas(appCtx, day, currentSleep, currentRhr, currentHrv)
            }
            if (day != selectedDate || _binding !== binding) return@launch
            baselineDeltaCache[day] = deltas
            applyBaselineStrip(deltas, ctx)
        }
    }

    private fun applyBaselineStrip(deltas: Baseline14dDeltas, ctx: Context) {
        val binding = _binding ?: return
        val text = VitaBridgeBaselineDeltaCalculator.formatStripText(deltas, ctx)
        if (text.isNullOrBlank()) {
            binding.vbTodayBaselineStrip.isVisible = false
        } else {
            binding.vbTodayBaselineStrip.isVisible = true
            binding.vbTodayBaselineDeltas.text = text
        }
    }

    private fun loadBaseline14dDeltas(
        appCtx: Context,
        day: LocalDate,
        currentSleepMin: Int?,
        currentRhr: Int?,
        currentHrv: Int?,
    ): Baseline14dDeltas = runCatching {
        val zone = ZoneId.systemDefault()
        val windowStart = day.minusDays(VitaBridgeBaselineDeltaCalculator.WINDOW_DAYS.toLong())
        val windowEnd = day.minusDays(1L)
        val fromSec = windowStart.atStartOfDay(zone).toEpochSecond()
        val toSec = windowEnd.plusDays(1L).atStartOfDay(zone).toEpochSecond() - 1L
        val fromMs = fromSec * 1000L
        val toMs = toSec * 1000L + 999L
        val devices = GBApplication.app().deviceManager.devices
        val sleepByDay = HashMap<LocalDate, MutableList<Int>>()
        val rhrByDay = HashMap<LocalDate, Pair<Long, Int>>()
        val hrvSummaryByDay = HashMap<LocalDate, Pair<Long, Int>>()
        val hrvRawByDay = HashMap<LocalDate, MutableList<Double>>()
        val sleepMode = SleepRangeUtils.getMode()
        val sleepFromSec = windowStart.minusDays(1L).atStartOfDay(zone).toEpochSecond().toInt()
        val sleepToSec = day.atStartOfDay(zone).toEpochSecond().toInt()

        if (devices.isNotEmpty()) {
            runCatching {
                GBApplication.acquireDbReadOnly().use { db ->
                    val dao = db.daoSession
                    for (dev in devices) {
                        val coord = dev.deviceCoordinator
                        if (currentSleepMin != null && coord.supportsSleepMeasurement(dev)) {
                            val sessions = runCatching {
                                coord.getSleepSessionProvider(dev, dao)
                                    .getSleepSessionsEndingIn(sleepFromSec, sleepToSec)
                            }.getOrDefault(emptyList())
                            val devMinutes = HashMap<LocalDate, Long>()
                            for (session in sessions) {
                                val attrDay = VitaBridgeSleepDayAttribution.attributedDate(session, sleepMode, zone)
                                if (attrDay < windowStart || attrDay > windowEnd) continue
                                val durMin = session.totalSleepDuration / 60L
                                if (durMin > 0L) {
                                    devMinutes[attrDay] = (devMinutes[attrDay] ?: 0L) + durMin
                                }
                            }
                            for ((d, mins) in devMinutes) {
                                if (mins > 0L) sleepByDay.getOrPut(d) { mutableListOf() }.add(mins.toInt())
                            }
                        }
                        if (currentRhr != null && coord.supportsHeartRateRestingMeasurement(dev)) {
                            val samples = runCatching {
                                coord.getHeartRateRestingSampleProvider(dev, dao)?.getAllSamples(fromMs, toMs)
                            }.getOrNull().orEmpty()
                            for (sample in samples) {
                                val v = sample.heartRate
                                if (!VitaBridgeRestingHrEstimator.isValid(v)) continue
                                val sampleDay = Instant.ofEpochMilli(sample.timestamp).atZone(zone).toLocalDate()
                                if (sampleDay < windowStart || sampleDay > windowEnd) continue
                                val prev = rhrByDay[sampleDay]
                                if (prev == null || sample.timestamp >= prev.first) {
                                    rhrByDay[sampleDay] = sample.timestamp to v
                                }
                            }
                        }
                        if (currentHrv != null) {
                            if (coord.supportsHrvMeasurement(dev)) {
                                val summaries = runCatching {
                                    coord.getHrvSummarySampleProvider(dev, dao)?.getAllSamples(fromMs, toMs)
                                }.getOrNull().orEmpty()
                                for (s in summaries) {
                                    val v = s.lastNightAverage?.takeIf { it in 1..200 } ?: continue
                                    val sampleDay = Instant.ofEpochMilli(s.timestamp).atZone(zone).toLocalDate()
                                    if (sampleDay < windowStart || sampleDay > windowEnd) continue
                                    val prev = hrvSummaryByDay[sampleDay]
                                    if (prev == null || s.timestamp >= prev.first) {
                                        hrvSummaryByDay[sampleDay] = s.timestamp to v
                                    }
                                }
                            }
                            val rawSamples = runCatching {
                                coord.getHrvValueSampleProvider(dev, dao)?.getAllSamples(fromMs, toMs)
                            }.getOrNull().orEmpty()
                            for (s in rawSamples) {
                                val v = s.value.toDouble()
                                if (!v.isFinite() || v !in 1.0..200.0) continue
                                val sampleDay = Instant.ofEpochMilli(s.timestamp).atZone(zone).toLocalDate()
                                if (sampleDay < windowStart || sampleDay > windowEnd) continue
                                hrvRawByDay.getOrPut(sampleDay) { mutableListOf() }.add(v)
                            }
                        }
                    }
                }
            }
        }

        val historyDb = runCatching { VitaBridgeImportedHistoryDb.getInstance(appCtx) }.getOrNull()
        val hasImported = historyDb?.let { runCatching { it.hasAnyData() }.getOrDefault(false) } ?: false
        if (hasImported && historyDb != null) {
            val fromStr = windowStart.toString()
            val toStr = windowEnd.toString()
            if (currentSleepMin != null) {
                val hwDates = sleepByDay.keys.mapTo(HashSet()) { it.toString() }
                val fallbackSleep = VitaBridgeImportedHistoryArbiter.selectSleepFallbackByDate(
                    hwDates,
                    runCatching { historyDb.querySleep(fromStr, toStr) }.getOrDefault(emptyList()),
                )
                for ((dateStr, records) in fallbackSleep) {
                    val parsedDay = runCatching { LocalDate.parse(dateStr) }.getOrNull() ?: continue
                    val total = records.sumOf { maxOf(it.deepMinutes + it.lightMinutes + it.remMinutes, it.totalMinutes) }
                    if (total > 0) sleepByDay.getOrPut(parsedDay) { mutableListOf() }.add(total)
                }
            }
            if (currentRhr != null) {
                val hwDates = rhrByDay.keys.mapTo(HashSet()) { it.toString() }
                val fallbackVitals = VitaBridgeImportedHistoryArbiter.selectVitalDailyFallback(
                    hwDates,
                    runCatching { historyDb.queryVitalDaily(fromStr, toStr, ImportedVitalMetric.RESTING_HR) }.getOrDefault(emptyList()),
                )
                for ((pair, rec) in fallbackVitals) {
                    val parsedDay = runCatching { LocalDate.parse(pair.first) }.getOrNull() ?: continue
                    if (VitaBridgeRestingHrEstimator.isValid(rec.latestValue) && parsedDay !in rhrByDay) {
                        rhrByDay[parsedDay] = 0L to rec.latestValue
                    }
                }
            }
        }

        val baselineSleep = sleepByDay.values.map { list -> list.average().roundToInt() }.filter { it > 0 }
        val baselineRhr = rhrByDay.values.map { it.second }.filter { it > 0 }
        val baselineHrv = buildList {
            var cursor = windowStart
            while (!cursor.isAfter(windowEnd)) {
                val v = hrvSummaryByDay[cursor]?.second
                    ?: hrvRawByDay[cursor]?.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
                if (v != null && v > 0) add(v)
                cursor = cursor.plusDays(1L)
            }
        }

        VitaBridgeBaselineDeltaCalculator.compute(
            currentSleepMin = currentSleepMin,
            baselineSleepMin = baselineSleep,
            currentRhr = currentRhr,
            baselineRhr = baselineRhr,
            currentHrv = currentHrv,
            baselineHrv = baselineHrv,
        )
    }.getOrDefault(Baseline14dDeltas())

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
        if (day != LocalDate.now()) stopInlineLiveHr()
        selectedDate = day
        renderDateHeader(day)
        renderWeekStrip(day)
        refreshSnapshot()
    }

    private fun selectTriggerableLiveHrDevice(): Pair<GBDevice, RealtimeHeartRateMode>? {
        val devices = runCatching { GBApplication.app().deviceManager.devices }.getOrDefault(emptyList())
        val dev = VitaBridgeLiveHrCardBinder.selectDevice(devices) ?: return null
        val mode = dev.deviceCoordinator.getRealtimeHeartRateMode(dev)
        return if (mode == RealtimeHeartRateMode.CONTINUOUS_STREAM || mode == RealtimeHeartRateMode.ONE_SHOT) {
            dev to mode
        } else {
            null
        }
    }

    private fun toggleInlineLiveHr() {
        val holder = inlineLiveHr ?: return
        val st = liveHrController.state
        if (st is LiveHrState.CONNECTING || st is LiveHrState.STREAMING) {
            stopInlineLiveHr()
        } else {
            val liveConnected = holder.device.state == GBDevice.State.INITIALIZED ||
                holder.device.state == GBDevice.State.CONNECTED
            liveHrController.bindDevice(holder.mode, isConnected = liveConnected)
            liveHrController.start()
            liveHrHandler.removeCallbacks(liveHrTicker)
            val newState = liveHrController.state
            if (newState is LiveHrState.CONNECTING || newState is LiveHrState.STREAMING) {
                liveHrHandler.postDelayed(liveHrTicker, 1_000L)
            }
            renderInlineLiveHrState()
        }
    }

    private fun stopInlineLiveHr() {
        liveHrHandler.removeCallbacks(liveHrTicker)
        val st = liveHrController.state
        if (st is LiveHrState.CONNECTING || st is LiveHrState.STREAMING) {
            liveHrController.stop()
        }
        renderInlineLiveHrState()
    }

    private fun renderInlineLiveHrState() {
        val holder = inlineLiveHr ?: return
        val ctx = context ?: return
        val st = liveHrController.state
        val active = st is LiveHrState.CONNECTING || st is LiveHrState.STREAMING
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        if (active) {
            holder.card.strokeWidth = dp(1)
            holder.card.strokeColor = ContextCompat.getColor(ctx, R.color.vb_teal)
            holder.lampView?.setLamp(
                VitaBridgeStatusLampView.Kind.ACTIVE,
                ctx.getString(R.string.vb_r2_tdy_hr_live_lamp),
            )
            holder.pillLabel.text = ctx.getString(R.string.vb_r2_tdy_hr_live_stop)
            holder.pillLabel.setBackgroundResource(R.drawable.vb_bg_pill_coral_tint)
            holder.pillLabel.setTextColor(ContextCompat.getColor(ctx, R.color.vb_coral))
            val stats = (st as? LiveHrState.STREAMING)?.stats
            if (stats != null && stats.currentBpm > 0) {
                holder.valueView.text = styledValueUnit(ctx, "${stats.currentBpm}", "bpm")
                holder.subtitleView.text = ctx.getString(
                    R.string.vb_r2_tdy_hr_live_session,
                    stats.minBpm,
                    stats.maxBpm,
                )
                holder.barView.setProgress(((stats.currentBpm - 45) / 110f).coerceIn(0.15f, 1f), R.color.vb_teal)
            } else {
                holder.subtitleView.text = ctx.getString(R.string.vb_r2_tdy_hr_live_waiting)
            }
        } else {
            val defaultStroke = if (VitaBridgeUiMode.isContrastingSurfaces(ctx)) dp(1) else 0
            holder.card.strokeWidth = defaultStroke
            holder.card.strokeColor = ContextCompat.getColor(ctx, R.color.vb_hair)
            holder.pillLabel.text = ctx.getString(R.string.vb_r2_tdy_hr_live_btn)
            holder.pillLabel.setBackgroundResource(R.drawable.vb_bg_pill_teal_tint)
            holder.pillLabel.setTextColor(ContextCompat.getColor(ctx, R.color.vb_teal_ink))
            when (st) {
                is LiveHrState.TIMED_OUT -> {
                    holder.lampView?.setLamp(
                        VitaBridgeStatusLampView.Kind.WARN,
                        ctx.getString(R.string.vb_r2_dtl_live_hr_timeout),
                    )
                    holder.valueView.text = holder.idleValue
                    holder.subtitleView.text = ctx.getString(R.string.vb_r2_tdy_hr_live_timeout)
                }
                is LiveHrState.DISCONNECTED -> {
                    holder.lampView?.setLamp(
                        VitaBridgeStatusLampView.Kind.OFF,
                        ctx.getString(R.string.vb_r2_dtl_live_hr_disconnected),
                    )
                    holder.valueView.text = holder.idleValue
                    holder.subtitleView.text = ctx.getString(R.string.vb_r2_dtl_live_hr_disconnected)
                }
                is LiveHrState.ONE_SHOT_DONE -> {
                    val doneBpm = st.stats.currentBpm.takeIf { it > 0 }
                    holder.lampView?.setLamp(
                        VitaBridgeStatusLampView.Kind.OK,
                        ctx.getString(R.string.vb_r2_dtl_live_hr_done),
                    )
                    holder.valueView.text = if (doneBpm != null) styledValueUnit(ctx, "$doneBpm", "bpm") else holder.idleValue
                    holder.subtitleView.text = holder.idleSubtitle
                }
                else -> {
                    holder.idleLampText?.let { holder.lampView?.setLamp(holder.idleLampKind, it) }
                    holder.valueView.text = holder.idleValue
                    holder.subtitleView.text = holder.idleSubtitle
                }
            }
            configureBar(TodayCardId.HR, holder.snapshot, holder.barView)
        }
    }

    // ---------------- Header / week strip ----------------

    private fun renderDateHeader(date: LocalDate) {
        val binding = _binding ?: return
        val ctx = requireContext()
        val locale = ctx.resources.configuration.locales[0] ?: Locale.getDefault()
        val monthLabel = date.month.getDisplayName(TextStyle.SHORT, locale)
        binding.vbTodayDayNum.text = date.dayOfMonth.toString()
        binding.vbTodayMonthWeekday.text = ctx.getString(
            R.string.vb_r2_tdy_month_weekday,
            monthLabel,
            weekdayHeader(date.dayOfWeek, ctx),
        )
        val isToday = date == LocalDate.now()
        binding.vbTodayGreeting.apply {
            isClickable = !isToday
            isFocusable = !isToday
            val padding = if (isToday) 0 else VitaBridgeUiMode.dp(context, 8)
            setPaddingRelative(0, padding, padding, padding)
        }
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

    private fun shiftSelectedDay(deltaDays: Long) {
        val target = minOf(selectedDate.plusDays(deltaDays), LocalDate.now())
        if (target != selectedDate) selectDate(target)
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

        val locale = ctx.resources.configuration.locales[0] ?: Locale.getDefault()
        val dayFormatter = DateTimeFormatter.ofPattern(ctx.getString(R.string.vb_r2_tdy_month_day_pattern), locale)
        val a11ySep = ctx.getString(R.string.vb_r2_tdy_a11y_sep)

        for (i in 0..6) {
            val day = monday.plusDays(i.toLong())
            val isSelected = day == selectedDate
            val isToday = day == today
            val isFuture = day.isAfter(today)
            val goalMet = !isFuture && day in goalMetDays
            val col = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(0, VitaBridgeUiMode.dp(ctx, 66), 1f).apply {
                    marginStart = VitaBridgeUiMode.dp(ctx, 1)
                    marginEnd = VitaBridgeUiMode.dp(ctx, 1)
                }
                setPadding(VitaBridgeUiMode.dp(ctx, 1), VitaBridgeUiMode.dp(ctx, 6), VitaBridgeUiMode.dp(ctx, 1), VitaBridgeUiMode.dp(ctx, 6))
                when {
                    isSelected -> setBackgroundResource(R.drawable.vb_bg_today_pill)
                    isToday -> setBackgroundResource(R.drawable.vb_bg_today_ring)
                    else -> background = null
                }
                isClickable = !isFuture
                isFocusable = !isFuture
                isEnabled = !isFuture
                this.isSelected = isSelected
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                contentDescription = buildList {
                    add(
                        ctx.getString(
                            R.string.vb_r2_tdy_a11y_day_with_wd,
                            dayFormatter.format(day),
                            weekdayHeader(day.dayOfWeek, ctx),
                        )
                    )
                    if (isToday) add(ctx.getString(R.string.vb_r2_tdy_today))
                    if (isSelected) add(ctx.getString(R.string.vb_r2_tdy_selected))
                    if (goalMet) add(ctx.getString(R.string.vb_r2_tdy_steps_goal_met))
                }.joinToString(a11ySep)
                alpha = if (isFuture) 0.42f else 1f
                if (!isFuture) setOnClickListener { selectDate(day) }
            }
            col.addView(TextView(ctx).apply {
                text = if (isToday) getString(R.string.vb_ui_s_d2130d70) else weekdayShort(day.dayOfWeek, ctx)
                textSize = 12f
                maxLines = 1
                isSingleLine = true
                ellipsize = TextUtils.TruncateAt.END
                letterSpacing = -0.02f
                gravity = Gravity.CENTER
                includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
                setTypeface(null, if (isToday || isSelected) Typeface.BOLD else Typeface.NORMAL)
                setTextColor(ContextCompat.getColor(ctx, when {
                    isSelected -> R.color.vb_today_pill_dot
                    isToday -> R.color.vb_teal_ink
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
                    isSelected -> R.color.vb_today_pill_day
                    isToday -> R.color.vb_teal_ink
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
                    if (isSelected) R.color.vb_today_pill_dot else R.color.vb_teal))
                visibility = if (goalMet) View.VISIBLE else View.INVISIBLE
            })
            strip.addView(col)
        }
    }

    private fun loadWeekGoalMetDays(
        selectedDate: LocalDate,
        force: Boolean = false,
        redrawIfCached: Boolean = true,
    ) {
        val currentGen = weekGoalCacheGeneration
        val invalidated = seenWeekGoalCacheGeneration != currentGen
        if (invalidated) {
            seenWeekGoalCacheGeneration = currentGen
            weekGoalMetCache.clear()
            loadedWeekMonday = null
        }
        val monday = selectedDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        if (!force && !invalidated && loadedWeekMonday == monday) return
        if (loadedWeekMonday != monday) goalMetDays = emptySet()
        loadedWeekMonday = monday
        weekGoalJob?.cancel()
        if (!force && !invalidated) {
            val cachedWeek = weekGoalMetCache[monday]
            if (cachedWeek != null) {
                goalMetDays = cachedWeek
                if (redrawIfCached && _binding != null) renderWeekStrip(this.selectedDate)
                return
            }
        }
        val appCtx = context?.applicationContext
        weekGoalJob = viewLifecycleOwner.lifecycleScope.launch {
            val met = withContext(Dispatchers.IO) {
                runCatching {
                    val goal = ActivityUser().stepsGoal
                    if (goal <= 0) return@runCatching emptySet<LocalDate>()
                    val devices = GBApplication.app().deviceManager.devices
                        .filter { it.deviceCoordinator.supportsStepCounter(it) }
                    val zone = ZoneId.systemDefault()
                    val today = LocalDate.now(zone)
                    val days = (0..6).map { monday.plusDays(it.toLong()) }.filter { !it.isAfter(today) }
                    if (days.isEmpty()) return@runCatching emptySet<LocalDate>()

                    val resolvedCtx = appCtx ?: runCatching { GBApplication.getContext() }.getOrNull()
                    val historyDb = resolvedCtx?.let { VitaBridgeImportedHistoryDb.getInstance(it) }
                    val hasImported = historyDb?.let { runCatching { it.hasAnyData() }.getOrDefault(false) } ?: false
                    if (devices.isEmpty() && !hasImported) return@runCatching emptySet<LocalDate>()

                    val stepsByDay = HashMap<LocalDate, Int>(days.size)
                    if (devices.isNotEmpty()) {
                        runCatching {
                            GBApplication.acquireDbReadOnly().use { db ->
                                for (day in days) {
                                    val cal = java.util.GregorianCalendar.getInstance()
                                    cal.timeInMillis = day.atTime(LocalTime.MAX).atZone(zone).toInstant().toEpochMilli()
                                    val steps = devices.sumOf { dev ->
                                        DailyTotals.getDailyStepsForDevice(dev, cal, db).toInt()
                                    }
                                    if (steps > 0) stepsByDay[day] = steps
                                }
                            }
                        }
                    }

                    if (hasImported && historyDb != null) {
                        val hwDates = stepsByDay.keys.mapTo(HashSet()) { it.toString() }
                        val fromStr = days.first().toString()
                        val toStr = days.last().toString()
                        val fallback = VitaBridgeImportedHistoryArbiter.selectDailyActivityFallback(
                            hwDates,
                            runCatching { historyDb.queryDailyActivity(fromStr, toStr) }.getOrDefault(emptyList()),
                        )
                        for (day in days) {
                            if ((stepsByDay[day] ?: 0) <= 0) {
                                fallback[day.toString()]?.steps?.takeIf { it > 0 }?.let { stepsByDay[day] = it }
                            }
                        }
                    }

                    days.filter { (stepsByDay[it] ?: 0) >= goal }.toSet()
                }.getOrDefault(emptySet())
            }
            if (seenWeekGoalCacheGeneration == weekGoalCacheGeneration) {
                weekGoalMetCache[monday] = met
            }
            if (_binding != null && this@VitaBridgeTodayFragment.selectedDate
                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)) == monday
            ) {
                goalMetDays = met
                renderWeekStrip(this@VitaBridgeTodayFragment.selectedDate)
            }
        }
    }

    // ---------------- Cards ----------------

    private fun renderCards(snapshot: TodaySnapshot) {
        val binding = _binding ?: return
        val ctx = requireContext()
        val container = binding.vbTodayCardsContainer
        inlineLiveHr = null
        container.removeAllViews()
        container.clipChildren = false
        container.clipToPadding = false

        val (selection, plans) = VitaBridgePrefs(ctx).readTodayLayout()
        val layout = VitaBridgeTodayLayoutEngine.resolveCardLayout(selection, plans)
        val activeOrdered = layout.orderedEnabledIds

        // Keep the Today tab compact by hiding cards with no data for the selected day.
        val visibleIds = snapshot.availableIds

        val rows = VitaBridgeTodayLayoutEngine.buildRows(
            activeOrdered,
            visibleIds,
        )
        if (rows.isEmpty()) {
            container.addView(emptyState(activeOrdered.isEmpty(), snapshot.devices.isNotEmpty()))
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
        container.addView(briefActions(snapshot, layout.order, layout.enabled intersect visibleIds))
    }

    private fun briefActions(
        snapshot: TodaySnapshot,
        order: List<TodayCardId>,
        enabled: Set<TodayCardId>,
    ): View {
        val ctx = requireContext()
        val brief = VitaBridgeDailyBriefFormatter.format(dailyBriefInput(ctx, snapshot), order, enabled, ctx)
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, VitaBridgeUiMode.dp(ctx, 16), 0, 0)
            addView(VitaBridgeButtons.rowCapsule(
                ctx,
                ctx.getString(R.string.vb_r2_tdy_copy_brief),
                tone = VitaBridgeButtons.Tone.TONAL,
                onClick = {
                    copyBriefToClipboard(ctx, brief)
                    Snackbar.make(binding.root, ctx.getString(R.string.vb_r2_tdy_brief_copied), Snackbar.LENGTH_SHORT)
                        .setAction(ctx.getString(R.string.vb_r2_tdy_share)) { shareText(ctx, brief) }
                        .show()
                },
            ), LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
            addView(VitaBridgeButtons.rowCapsule(
                ctx,
                ctx.getString(R.string.vb_r2_tdy_share_brief),
                tone = VitaBridgeButtons.Tone.SECONDARY,
                onClick = { shareText(ctx, brief) },
            ), LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = VitaBridgeUiMode.dp(ctx, 8) })
        }
    }

    private fun dailyBriefInput(ctx: Context, s: TodaySnapshot) = DailyBriefInput(
        date = s.day,
        steps = s.steps?.total,
        sleepText = s.sleep?.let { ctx.getString(R.string.vb_r2_tdy_sleep_duration_text, it.totalMinutes / 60, it.totalMinutes % 60) },
        restingHr = s.hr?.resting,
        averageHr = s.hr?.avg,
        maxHr = s.hr?.max,
        minHr = s.hr?.min,
        spo2Percent = s.spo2?.latest,
        stressScore = s.stress?.value,
        activeKcal = s.kcal?.active,
        totalKcal = s.kcal?.total,
        restingKcal = s.kcal?.resting,
        workoutSummary = s.workout?.let { "${it.title} · ${it.meta}" },
    )

    private fun copyBriefToClipboard(ctx: Context, brief: String) {
        val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText(ctx.getString(R.string.vb_r2_tdy_brief_clip_label), brief))
    }

    private fun shareText(ctx: Context, brief: String) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, brief)
        }
        runCatching { ctx.startActivity(Intent.createChooser(intent, ctx.getString(R.string.vb_r2_tdy_share_brief_chooser))) }
    }

    private fun emptyState(allHidden: Boolean, hasDevices: Boolean): View {
        val ctx = requireContext()
        fun guarded(action: () -> Unit): () -> Unit = { if (!binding.vbTodayProgress.isVisible) action() }
        val manage = ctx.getString(R.string.vb_today_empty_manage) to guarded { openManagerSheet() }
        return when {
            allHidden -> buildEmptyStateCard(
                ctx,
                R.drawable.ic_vb_tab_today,
                ctx.getString(R.string.vb_today_empty_all_hidden_title),
                ctx.getString(R.string.vb_today_empty_all_hidden_subtitle),
                manage,
            )
            !hasDevices -> buildEmptyStateCard(
                ctx,
                R.drawable.ic_vb_tab_today,
                ctx.getString(R.string.vb_today_empty_no_devices_title),
                ctx.getString(R.string.vb_today_empty_no_devices_subtitle),
                ctx.getString(R.string.vb_today_empty_add_device) to guarded { requestHealthConnect.launch(Intent(ctx, DiscoveryActivityV2::class.java)) },
                ctx.getString(R.string.vb_today_empty_health_connect) to guarded { requestHealthConnect.launch(Intent(ctx, VitaBridgeHealthConnectActivity::class.java)) },
            )
            else -> buildEmptyStateCard(
                ctx,
                R.drawable.ic_vb_tab_today,
                ctx.getString(R.string.vb_today_empty_no_data_title),
                ctx.getString(R.string.vb_today_empty_no_data_subtitle),
                ctx.getString(R.string.vb_today_empty_sync) to guarded { (activity as? VitaBridgeTabHost)?.navigateToVitaBridgeTab(VitaBridgeUiMode.TAB_DEVICES) },
                manage,
            )
        }
    }

    private fun todayMessage(message: String, vararg actions: Pair<String, () -> Unit>): View =
        buildEmptyStateCard(
            requireContext(),
            R.drawable.ic_vb_tab_today,
            message,
            "",
            *actions.map { (label, action) -> label to { if (!binding.vbTodayProgress.isVisible) action() } }.toTypedArray(),
        )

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
        subtitle = ctx.getString(R.string.vb_r2_tdy_no_record_day),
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
                val title = ctx.getString(R.string.vb_r2_tdy_card_kcal)
                if (k == null) placeholderSpec(ctx, title) else CompactCardSpec(
                    title = title,
                    valueSpannable = styledValueUnit(ctx, E.formatCount(k.total), "kcal"),
                    lampText = E.kcalLamp(k.active, ctx),
                    subtitle = ctx.getString(
                        R.string.vb_r2_tdy_kcal_sub,
                        E.formatCount(k.resting),
                        E.formatPercentFraction(k.active / k.total.coerceAtLeast(1).toFloat()),
                    ),
                )
            }
            TodayCardId.HR -> {
                val h = s.hr
                val title = ctx.getString(R.string.vb_r2_tdy_card_hr)
                if (h == null) placeholderSpec(ctx, title) else CompactCardSpec(
                    title = title,
                    valueSpannable = styledValueUnit(ctx, "${h.latest}", "bpm"),
                    lampText = E.hrLamp(h.resting, ctx),
                    subtitle = ctx.getString(R.string.vb_r2_tdy_hr_sub, h.min, h.max),
                )
            }
            TodayCardId.HRV -> {
                val h = s.hrv
                val title = ctx.getString(R.string.vb_r2_tdy_card_hrv)
                if (h == null) placeholderSpec(ctx, title) else {
                    val primary = if (h.weeklyAverage > 0) h.weeklyAverage else h.lastNight
                    val lamp = if (h.weeklyAverage > 0 && h.lastNight > 0) {
                        E.hrvLamp(h.lastNight - h.weeklyAverage)
                    } else {
                        "$primary ms"
                    }
                    val sub = if (h.lastNight > 0) {
                        ctx.getString(R.string.vb_r2_tdy_hrv_sub, h.lastNight)
                    } else {
                        ctx.getString(R.string.vb_r2_tdy_desc_hrv)
                    }
                    CompactCardSpec(
                        title = title,
                        valueSpannable = styledValueUnit(ctx, "$primary", "ms"),
                        lampText = lamp,
                        subtitle = sub,
                    )
                }
            }
            TodayCardId.STEPS -> {
                val st = s.steps
                val title = ctx.getString(R.string.vb_r2_tdy_card_steps)
                if (st == null) placeholderSpec(ctx, title) else {
                    val remaining = (st.goal - st.total).coerceAtLeast(0)
                    val sub = if (remaining > 0) {
                        ctx.getString(
                            R.string.vb_r2_tdy_steps_sub_remaining,
                            E.formatCount(st.goal),
                            E.formatCount(remaining),
                        )
                    } else {
                        ctx.getString(
                            R.string.vb_r2_tdy_steps_sub_exceeded,
                            E.formatCount(st.goal),
                            E.formatCount(st.total - st.goal),
                        )
                    }
                    CompactCardSpec(
                        title = title,
                        valueSpannable = styledValueUnit(ctx, E.formatCount(st.total), ""),
                        lampText = E.stepsLamp(st.total / st.goal.coerceAtLeast(1).toFloat()),
                        subtitle = sub,
                    )
                }
            }
            TodayCardId.DISTANCE -> {
                val d = s.distance
                val title = ctx.getString(R.string.vb_r2_tdy_card_distance)
                if (d == null) placeholderSpec(ctx, title) else {
                    val km = d.meters / 1000f
                    val goalKm = d.goalMeters / 1000f
                    val pct = E.formatPercentFraction(d.meters / d.goalMeters.coerceAtLeast(1).toFloat())
                    CompactCardSpec(
                        title = title,
                        valueSpannable = styledValueUnit(ctx, E.formatDecimal(km), "km"),
                        lampText = if (km >= goalKm && goalKm > 0f) E.distanceLamp(km - goalKm) else pct,
                        subtitle = ctx.getString(R.string.vb_r2_tdy_distance_sub, E.formatDecimal(goalKm), pct),
                    )
                }
            }
            TodayCardId.ACTIVE_TIME -> {
                val a = s.activeTime
                val title = ctx.getString(R.string.vb_r2_tdy_card_active_time)
                if (a == null) placeholderSpec(ctx, title) else {
                    val pct = E.formatPercentFraction(a.minutes / a.goalMinutes.coerceAtLeast(1).toFloat())
                    CompactCardSpec(
                        title = title,
                        valueSpannable = styledValueUnit(ctx, "${a.minutes}", ctx.getString(R.string.vb_r2_tdy_unit_min)),
                        lampText = if (a.goalMinutes > 0) pct else E.activeTimeLamp(a.minutes, ctx),
                        subtitle = ctx.getString(R.string.vb_r2_tdy_active_time_sub, a.goalMinutes),
                    )
                }
            }
            TodayCardId.STRESS -> {
                val st = s.stress
                val title = ctx.getString(R.string.vb_r2_tdy_card_stress)
                if (st == null) placeholderSpec(ctx, title) else {
                    val nonZero = st.hourly?.filter { it > 0f }.orEmpty()
                    val sub = if (nonZero.isNotEmpty()) {
                        ctx.getString(R.string.vb_r2_tdy_stress_sub_range, nonZero.min().toInt(), nonZero.max().toInt())
                    } else {
                        ctx.getString(R.string.vb_r2_tdy_stress_sub_day)
                    }
                    CompactCardSpec(
                        title = title,
                        valueSpannable = styledValueUnit(ctx, "${st.value}", ctx.getString(R.string.vb_r2_tdy_unit_pts)),
                        lampText = E.stressLamp(st.value, ctx),
                        subtitle = sub,
                    )
                }
            }
            TodayCardId.SPO2 -> {
                val sp = s.spo2
                val title = ctx.getString(R.string.vb_r2_tdy_card_spo2)
                if (sp == null) placeholderSpec(ctx, title) else CompactCardSpec(
                    title = title,
                    valueSpannable = styledValueUnit(ctx, "${sp.latest}", "%"),
                    lampText = E.spo2Lamp(sp.lowest, ctx),
                    subtitle = ctx.getString(R.string.vb_r2_tdy_spo2_sub, sp.lowest),
                )
            }
            else -> return missingCard(ctx, id)
        }

        val lampState = lampStateFor(id, s)
        val card = VitaBridgeSurfaces.card(ctx, VitaBridgeSurfaces.Level.SURFACE).apply {
            isClickable = true
            isFocusable = true
            setOnClickListener { openDetail(id, s) }
        }
        val inner = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(if (isFullWidth) 15 else 13), dp(13), dp(if (isFullWidth) 15 else 13), dp(12))
        }

        // Top row: [15dp icon + title (weight 1f)] on left, [StatusLampView] flush right
        var lampView: VitaBridgeStatusLampView? = null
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
                lampView = VitaBridgeStatusLampView(ctx).apply {
                    setLamp(lampState.toViewKind(), lamp)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                }
                addView(lampView)
            }
        })

        // Big numeral + smaller muted unit (Option A: inline live HR pill on the right when supported)
        val liveHrTarget = if (id == TodayCardId.HR && s.day == LocalDate.now()) {
            selectTriggerableLiveHrDevice()
        } else {
            null
        }
        val valueView = TextView(ctx).apply {
            text = spec.valueSpannable
            typeface = ResourcesCompat.getFont(ctx, R.font.vb_num_bold)
            fontFeatureSettings = "tnum"
            setTextColor(ContextCompat.getColor(ctx, if (spec.hasData) R.color.vb_ink else R.color.vb_ink3))
            includeFontPadding = false
            maxLines = 1
        }
        var livePillLabel: TextView? = null
        if (liveHrTarget != null) {
            inner.addView(LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isBaselineAligned = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(4) }
                addView(valueView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(4)
                })
                val pillText = TextView(ctx).apply {
                    text = ctx.getString(R.string.vb_r2_tdy_hr_live_btn)
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    maxLines = 1
                    includeFontPadding = false
                    gravity = Gravity.CENTER
                    setTextColor(ContextCompat.getColor(ctx, R.color.vb_teal_ink))
                    setBackgroundResource(R.drawable.vb_bg_pill_teal_tint)
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    minHeight = dp(28)
                }
                livePillLabel = pillText
                // 48dp minimum touch height wrapper so tapping live HR never triggers card detail navigation.
                addView(FrameLayout(ctx).apply {
                    minimumHeight = dp(48)
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { toggleInlineLiveHr() }
                    addView(pillText, FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.CENTER_VERTICAL or Gravity.END,
                    ))
                }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            })
        } else {
            inner.addView(valueView, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) })
        }

        // Secondary metric subtitle
        val subtitleView = TextView(ctx).apply {
            text = spec.subtitle
            textSize = 12f
            setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            includeFontPadding = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = if (liveHrTarget != null) dp(2) else dp(6) }
        }
        inner.addView(subtitleView)

        // Bottom 5dp semantic segmented/progress bar
        val barView = VitaBridgeSegmentedBarView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(5)
            ).apply { topMargin = dp(9) }
            if (spec.hasData) {
                configureBar(id, s, this)
            } else {
                setProgress(0f, R.color.vb_sunk)
            }
        }
        inner.addView(barView)

        if (liveHrTarget != null && livePillLabel != null) {
            inlineLiveHr = InlineLiveHrHolder(
                card = card,
                lampView = lampView,
                valueView = valueView,
                subtitleView = subtitleView,
                barView = barView,
                pillLabel = livePillLabel!!,
                device = liveHrTarget.first,
                mode = liveHrTarget.second,
                idleLampKind = lampState.toViewKind(),
                idleLampText = spec.lampText,
                idleValue = spec.valueSpannable,
                idleSubtitle = spec.subtitle,
                snapshot = s,
            )
            renderInlineLiveHrState()
        }

        card.addView(inner)
        return card
    }

    private fun wideCard(ctx: Context, id: VitaBridgeTodayLayoutEngine.TodayCardId, s: TodaySnapshot): View {
        // Odd trailing compact card promoted to full width by the layout engine
        if (!id.defaultWide) {
            return compactCard(ctx, id, s, isFullWidth = true)
        }
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        val card = VitaBridgeSurfaces.card(ctx, VitaBridgeSurfaces.Level.SURFACE).apply {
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
                        text = ctx.getString(R.string.vb_r2_tdy_card_sleep)
                        textSize = 12.5f
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                        includeFontPadding = false
                    })
                    if (sl != null && sl.score > 0) {
                        addView(VitaBridgeStatusLampView(ctx).apply {
                            setLamp(lampStateFor(TodayCardId.SLEEP, s).toViewKind(), VitaBridgeTodayLayoutEngine.sleepLamp(sl.score, ctx))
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

                if (sl == null && s.napCount == 0) {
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
                        text = ctx.getString(R.string.vb_r2_tdy_sleep_empty)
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
                } else if (sl != null) {
                    // Hero duration on left + awake episode count & duration on right
                    val hasSleepStages = sl.deepMinutes + sl.lightMinutes + sl.remMinutes > 0
                    val awakeText = when {
                        sl.awakeCount > 0 && sl.awakeMinutes > 0 ->
                            ctx.getString(R.string.vb_r2_tdy_sleep_awake_count_dur, sl.awakeCount, minutesLabel(ctx, sl.awakeMinutes))
                        sl.awakeCount > 0 ->
                            ctx.getString(R.string.vb_r2_tdy_sleep_awake_count, sl.awakeCount)
                        sl.awakeMinutes > 0 ->
                            ctx.getString(R.string.vb_r2_tdy_sleep_awake_dur, minutesLabel(ctx, sl.awakeMinutes))
                        hasSleepStages -> ctx.getString(R.string.vb_r2_tdy_sleep_no_awake)
                        else -> null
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
                        if (awakeText != null) addView(TextView(ctx).apply {
                            text = awakeText
                            textSize = 12f
                            setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                            includeFontPadding = false
                            setPadding(0, 0, 0, dp(4))
                        })
                    })

                    // 4-stage full-width breakdown row: 深睡 · 浅睡 · REM · 清醒
                    val stageItems = listOf(
                        Triple(ctx.getString(R.string.vb_r2_tdy_sleep_deep), sl.deepMinutes, R.color.vb_stage_deep),
                        Triple(ctx.getString(R.string.vb_r2_tdy_sleep_light), sl.lightMinutes, R.color.vb_stage_light),
                        Triple("REM", sl.remMinutes, R.color.vb_stage_rem),
                        Triple(ctx.getString(R.string.vb_r2_tdy_sleep_awake), sl.awakeMinutes, R.color.vb_stage_awake),
                    )
                    if (hasSleepStages) inner.addView(LinearLayout(ctx).apply {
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
                                    text = minutesLabel(ctx, mins.coerceAtLeast(0))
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
                    if (hasSleepStages) inner.addView(VitaBridgeSegmentedBarView(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(6)
                        ).apply { topMargin = dp(10) }
                        configureBar(TodayCardId.SLEEP, s, this)
                    })
                }
                if (s.napCount > 0) {
                    inner.addView(TextView(ctx).apply {
                        val duration = if (s.napMinutes == 0) "< 1" else s.napMinutes.toString()
                        text = ctx.getString(R.string.vb_r2_tdy_sleep_nap, s.napCount, duration)
                        textSize = 12f
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                        includeFontPadding = false
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { topMargin = dp(10) }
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
                            text = ctx.getString(R.string.vb_r2_tdy_card_weight)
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
                        text = ctx.getString(R.string.vb_r2_tdy_weight_empty)
                        textSize = 12f
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                        includeFontPadding = false
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { topMargin = dp(4) }
                    })
                } else {
                val timeLabel = formatWeighTime(w.timestampMs, s.day, context = ctx)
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
                        text = ctx.getString(R.string.vb_r2_tdy_card_weight)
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
                        setLamp(lampStateFor(TodayCardId.WEIGHT, s).toViewKind(), VitaBridgeTodayLayoutEngine.weightLamp(delta))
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
                    addView(metaLine(ctx, ctx.getString(R.string.vb_r2_tdy_body_fat), w.bodyFatPercent?.let {
                        String.format(Locale.US, "%.1f%%", it)
                    } ?: "--"))
                    addView(metaLine(ctx, ctx.getString(R.string.vb_r2_tdy_muscle), w.muscleMassKg?.let {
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
                        text = styledValueUnit(ctx, VitaBridgeTodayLayoutEngine.formatCount(cal), "kcal", valueSp = 18f, unitSp = 12f)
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
                            text = ctx.getString(R.string.vb_r2_tdy_card_goals)
                            textSize = 12.5f
                            setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                            includeFontPadding = false
                        })
                    })
                    inner.addView(TextView(ctx).apply {
                        text = ctx.getString(R.string.vb_r2_tdy_goals_empty)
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
                        text = ctx.getString(R.string.vb_r2_tdy_card_goals)
                        textSize = 12.5f
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                        includeFontPadding = false
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    })
                    if (g.streakDays > 0) {
                        addView(TextView(ctx).apply {
                            text = ctx.getString(R.string.vb_r2_tdy_goals_streak, g.streakDays)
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
                        setLamp(goalLampKind, VitaBridgeTodayLayoutEngine.goalsLamp(g.metCount, g.totalCount, ctx))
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

    private fun formatWeighTime(
        timestampMs: Long,
        selectedDate: LocalDate = this.selectedDate,
        context: Context? = null,
    ): String = Companion.formatWeighTime(timestampMs, selectedDate, context = context)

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

    private fun minutesLabel(ctx: Context, minutes: Int): String =
        if (minutes >= 60) "${minutes / 60}h ${String.format(Locale.US, "%02d", minutes % 60)}m"
        else ctx.getString(R.string.vb_r2_tdy_unit_min_value, minutes)

    private fun missingCard(ctx: Context, id: VitaBridgeTodayLayoutEngine.TodayCardId): View =
        TextView(ctx).apply { visibility = View.GONE }

    /**
     * Metric-card lamp state, resolved by the shared rules so 0 / missing values read as a calm
     * grey OFF instead of a fake glowing teal or green.
     */
    private fun lampStateFor(
        id: VitaBridgeTodayLayoutEngine.TodayCardId,
        s: TodaySnapshot,
    ): LampState = when (id) {
        TodayCardId.KCAL -> {
            val k = s.kcal
            metricState(
                hasData = k != null && k.total > 0,
                valuePositive = (k?.total ?: 0) > 0,
                hasGoal = false,
                goalReached = false,
                category = MetricCategory.CUMULATIVE,
            )
        }
        TodayCardId.STEPS -> {
            val st = s.steps
            metricState(
                hasData = st != null,
                valuePositive = (st?.total ?: 0) > 0,
                hasGoal = (st?.goal ?: 0) > 0,
                goalReached = st != null && st.goal > 0 && st.total >= st.goal,
            )
        }
        TodayCardId.DISTANCE -> {
            val d = s.distance
            metricState(
                hasData = d != null,
                valuePositive = (d?.meters ?: 0f) > 0f,
                hasGoal = (d?.goalMeters ?: 0) > 0,
                goalReached = d != null && d.goalMeters > 0 && d.meters >= d.goalMeters,
            )
        }
        TodayCardId.ACTIVE_TIME -> {
            val a = s.activeTime
            metricState(
                hasData = a != null,
                valuePositive = (a?.minutes ?: 0) > 0,
                hasGoal = (a?.goalMinutes ?: 0) > 0,
                goalReached = a != null && a.goalMinutes > 0 && a.minutes >= a.goalMinutes,
            )
        }
        TodayCardId.HR -> {
            val h = s.hr
            metricState(hasData = h != null, valuePositive = (h?.latest ?: 0) > 0, goalReached = false, hasGoal = false)
        }
        TodayCardId.SLEEP -> {
            val sl = s.sleep
            metricState(hasData = sl != null, valuePositive = (sl?.totalMinutes ?: 0) > 0, goalReached = false, hasGoal = false)
        }
        TodayCardId.HRV -> {
            val h = s.hrv
            metricState(
                hasData = h != null,
                valuePositive = (h?.weeklyAverage ?: 0) > 0 || (h?.lastNight ?: 0) > 0,
                goalReached = false,
                hasGoal = false,
            )
        }
        TodayCardId.STRESS -> {
            val st = s.stress
            metricState(hasData = st != null, valuePositive = (st?.value ?: 0) > 0, goalReached = false, hasGoal = false)
        }
        TodayCardId.SPO2 -> {
            val sp = s.spo2
            metricState(hasData = sp != null, valuePositive = (sp?.latest ?: 0) > 0, goalReached = false, hasGoal = false)
        }
        TodayCardId.WEIGHT -> {
            val w = s.weight
            metricState(hasData = w != null, valuePositive = (w?.weightKg ?: 0f) > 0f, goalReached = false, hasGoal = false)
        }
        TodayCardId.GOALS, TodayCardId.WORKOUT -> LampState.OK
    }

    private fun metricState(
        hasData: Boolean,
        valuePositive: Boolean,
        goalReached: Boolean,
        hasGoal: Boolean,
        category: MetricCategory = MetricCategory.MEASUREMENT,
    ): LampState = VitaBridgeStatusLampRules.resolveTodayMetric(
        hasData = hasData,
        valuePositive = valuePositive,
        goalReached = goalReached,
        hasGoal = hasGoal,
        category = category,
    )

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
                val primary = if (h.weeklyAverage > 0) h.weeklyAverage else h.lastNight
                bar.setProgress((primary / 100f).coerceIn(0f, 1f), R.color.vb_leaf)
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
        if (s.day != selectedDate) return
        val ctx = requireContext()
        val ts = selectedDate.atStartOfDay(ZoneId.systemDefault()).toEpochSecond().toInt()
        when (id) {
            VitaBridgeTodayLayoutEngine.TodayCardId.KCAL ->
                startActivity(VitaBridgeEnergyDetailActivity.createIntent(ctx, ts))
            VitaBridgeTodayLayoutEngine.TodayCardId.WEIGHT ->
                startActivity(VitaBridgeWeightDetailActivity.createIntent(ctx))
            TodayCardId.WORKOUT ->
                s.workout?.raw?.let { startActivity(VitaBridgeWorkoutDetailActivity.createIntent(ctx, it)) }
            else -> startActivity(VitaBridgeMetricDetailActivity.createIntent(ctx, id, selectedDate))
        }
    }

    // ---------------- Bottom status / hint ----------------

    private fun readCloudSession(ctx: Context): CloudV1Session? = runCatching {
        val store = cachedSecretStore ?: VitaBridgeSecretStore(ctx.applicationContext).also {
            cachedSecretStore = it
        }
        store.cloudV1Session()
    }.getOrNull()

    private fun renderBridgeStatus() {
        val binding = _binding ?: return
        val ctx = context ?: return
        val prefs = VitaBridgePrefs(ctx)
        val store = VitaBridgeHealthStore(ctx)
        val devices = GBApplication.app().deviceManager.devices
        if (devices.isEmpty()) {
            binding.vbTodayBridgeCard.isVisible = false
            return
        }
        binding.vbTodayBridgeCard.isVisible = true
        val cloudSession = readCloudSession(ctx)
        val cloud = store.getSinkHealth(VitaBridgePrefs.SINK_CLOUD)
        val wh = store.getSinkHealth(VitaBridgePrefs.SINK_WEBHOOK)
        val saf = store.getSinkHealth(VitaBridgePrefs.SINK_SAF)
        val cloudActive = prefs.cloudEnabled && cloudSession != null
        val whActive = prefs.webhookEnabled && prefs.webhookUrl.isNotBlank()
        val safActive = prefs.safEnabled && prefs.safTreeUri.isNotBlank()
        val warnCount = store.countActionNeededSinks(prefs)
        val hasUnconfiguredEnabledOutlet =
            (prefs.cloudEnabled && cloudSession == null) ||
                (prefs.webhookEnabled && prefs.webhookUrl.isBlank()) ||
                (prefs.safEnabled && prefs.safTreeUri.isBlank())
        val setupProgress = listOf(devices.isNotEmpty(), bridgeHasReadPermission == true, cloudActive || whActive || safActive)
        val decision = VitaBridgeStatusLampRules.resolveTodayBridge(
            hasDevices = devices.isNotEmpty(),
            webhookActive = whActive,
            safActive = safActive,
            warnCount = warnCount,
            hasUnconfiguredEnabledOutlet = hasUnconfiguredEnabledOutlet,
            cloudActive = cloudActive,
        )
        val lamp = binding.vbTodayBridgeLamp

        when (decision.state) {
            LampState.WARN -> {
                lamp.bind(decision, bold = true)
                binding.vbTodayBridgeCard.strokeColor = ContextCompat.getColor(ctx, R.color.vb_amber_border)
                binding.vbTodayBridgeCard.setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_amber_wash))
                if (warnCount > 0) {
                    val code = when {
                        cloudActive && cloud.needsAttention ->
                            cloud.httpCode?.let { "HTTP $it" } ?: VitaBridgeUiMode.formatSinkErrorKind(cloud.errorKind)
                        whActive && wh.needsAttention ->
                            wh.httpCode?.let { "HTTP $it" } ?: VitaBridgeUiMode.formatSinkErrorKind(wh.errorKind)
                        else -> VitaBridgeUiMode.formatSinkErrorKind(saf.errorKind)
                    }
                    binding.vbTodayBridgeDetail.text = ctx.getString(R.string.vb_r2_tdy_outlet_error_prefix, code)
                } else {
                    binding.vbTodayBridgeDetail.text = getString(R.string.vb_lamp_unconfigured_detail)
                }
                binding.vbTodayBridgeDetail.setTextColor(ContextCompat.getColor(ctx, R.color.vb_amber_ink))
            }
            LampState.OFF -> {
                lamp.bind(decision)
                binding.vbTodayBridgeCard.strokeColor = Color.TRANSPARENT
                binding.vbTodayBridgeCard.setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_sheet))
                if (decision.label == LampLabel.SETUP_PENDING) {
                    binding.vbTodayBridgeDetail.text = if (bridgeHasReadPermission == null) {
                        refreshBridgePermissionStatus()
                        getString(R.string.vb_settings_bridge_checking)
                    } else {
                        getString(R.string.vb_settings_bridge_progress, setupProgress.count { it })
                    }
                    binding.vbTodayBridgeDetail.setTextColor(ContextCompat.getColor(ctx, R.color.vb_teal_ink))
                } else {
                    // Devices paired but outlets are switched off: keep it calm and grey,
                    // never the false green status.
                    binding.vbTodayBridgeDetail.setText(
                        if (devices.any { it.isConnected }) R.string.vb_lamp_outlets_off_detail
                        else R.string.vb_lamp_outlets_off_paired_detail
                    )
                    binding.vbTodayBridgeDetail.setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                }
            }
            LampState.OK, LampState.ACTIVE -> {
                lamp.bind(decision)
                binding.vbTodayBridgeCard.strokeColor = Color.TRANSPARENT
                binding.vbTodayBridgeCard.setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_sheet))
                val latest = listOfNotNull(
                    cloud.takeIf { cloudActive && it.lastSuccessMs > 0L },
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

    private fun refreshBridgePermissionStatus() {
        val ctx = context ?: return
        if (bridgePermissionJob?.isActive == true ||
            GBApplication.app().deviceManager.devices.isNotEmpty() ||
            VitaBridgePrefs(ctx).hasAnyActiveSink()
        ) return
        bridgePermissionJob = viewLifecycleOwner.lifecycleScope.launch {
            bridgeHasReadPermission = VitaBridgeHealthConnectUiHelper.readPermissionCount(ctx) > 0
            renderBridgeStatus()
        }
    }

    private fun renderHint() {
        val binding = _binding ?: return
        val ctx = requireContext()
        val prefs = VitaBridgePrefs(ctx)
        val (selection, plans) = prefs.readTodayLayout()
        val label = VitaBridgeTodayManagerSheet.selectionLabel(selection, plans, ctx)
        binding.vbTodayPresetHint.isVisible = !prefs.todayPresetHintDismissed
        binding.vbTodayPresetHintText.text = ctx.getString(R.string.vb_r2_tdy_preset_hint, label)
    }

    private fun openManagerSheet(showHintDismiss: Boolean = false) {
        if (showHintDismiss) {
            VitaBridgePrefs(requireContext()).todayPresetHintDismissed = true
            _binding?.vbTodayPresetHint?.isVisible = false
        }
        VitaBridgeTodayManagerSheet.show(requireContext(), snapshot?.takeIf { it.day == selectedDate }?.availableIds) {
            renderHint()
            val current = snapshot?.takeIf { it.day == selectedDate }
            if (current != null) renderCards(current) else refreshSnapshot()
        }
    }

    private fun showQuickSetupDialog() {
        val ctx = requireContext()
        VitaBridgeDialogs.showActionList(
            ctx,
            getText(R.string.vb_bridge_setup_title),
            listOf(
                ctx.getString(R.string.vb_r2_tdy_setup_hc),
                ctx.getString(R.string.vb_r2_tdy_setup_device),
                ctx.getString(R.string.vb_r2_tdy_setup_outlets),
            ).map { VitaBridgeDialogs.ChoiceItem(it) },
        ) { which ->
            when (which) {
                0 -> requestHealthConnect.launch(Intent(ctx, VitaBridgeHealthConnectActivity::class.java))
                1 -> requestHealthConnect.launch(Intent(ctx, DiscoveryActivityV2::class.java))
                2 -> requestHealthConnect.launch(Intent(ctx, VitaBridgeDataOutletsActivity::class.java))
            }
        }
    }

    override fun onVitaBridgeTabReselected() {
        _binding?.vbTodayScroll?.smoothScrollTo(0, 0)
        if (selectedDate != LocalDate.now()) selectDate(LocalDate.now())
    }

    companion object {
        /**
         * Direction A centered-icon empty state, shared by all three Today empty states and
         * directly testable. The card uses the shared 20dp surface so it matches every other page.
         */
        internal fun buildEmptyStateCard(
            ctx: Context,
            iconRes: Int,
            title: String,
            subtitle: String,
            vararg actions: Pair<String, () -> Unit>,
        ): View {
            fun dp(value: Int) = VitaBridgeUiMode.dp(ctx, value)
            return VitaBridgeSurfaces.card(ctx, VitaBridgeSurfaces.Level.SURFACE).apply {
                addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    setPadding(dp(20), dp(28), dp(20), dp(28))
                    addView(FrameLayout(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply {
                            gravity = Gravity.CENTER_HORIZONTAL
                        }
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL
                            setColor(ContextCompat.getColor(ctx, R.color.vb_teal_tint))
                        }
                        addView(ImageView(ctx).apply {
                            layoutParams = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
                            setImageResource(iconRes)
                            setColorFilter(ContextCompat.getColor(ctx, R.color.vb_teal_ink))
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        })
                    })
                    addView(TextView(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { topMargin = dp(14) }
                        text = title
                        textSize = 15f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
                        gravity = Gravity.CENTER
                    })
                    addView(TextView(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { topMargin = dp(6) }
                        text = subtitle
                        textSize = 13f
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                        gravity = Gravity.CENTER
                    })
                    addView(LinearLayout(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(18) }
                        gravity = Gravity.CENTER
                        actions.forEachIndexed { index, (label, action) ->
                            addView(VitaBridgeButtons.rowCapsule(
                                ctx,
                                label,
                                tone = VitaBridgeButtons.Tone.TONAL,
                                onClick = action,
                            ), LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                            ).apply { if (index > 0) marginStart = dp(8) })
                        }
                    })
                })
            }
        }

        private val TIME_FMT = DateTimeFormatter.ofPattern("HH:mm")

        internal fun formatWeighTime(
            timestampMs: Long,
            selectedDate: LocalDate,
            zone: ZoneId = ZoneId.systemDefault(),
            today: LocalDate = LocalDate.now(zone),
            context: Context? = null,
        ): String {
            val scaleLabel = context?.getString(R.string.vb_r2_tdy_scale_label) ?: "体脂秤"
            if (timestampMs <= 0L) return scaleLabel
            val zdt = Instant.ofEpochMilli(timestampMs).atZone(zone)
            val hhmm = String.format(Locale.US, "%02d:%02d", zdt.hour, zdt.minute)
            val sampleDate = zdt.toLocalDate()
            val isToday = selectedDate == today
            if (context == null) {
                val dayPrefix = when {
                    sampleDate == selectedDate && isToday -> if (zdt.hour < 12) "今晨 " else "今日 "
                    sampleDate == selectedDate -> ""
                    sampleDate == selectedDate.minusDays(1) && isToday -> "昨日 "
                    else -> "${zdt.monthValue}月${zdt.dayOfMonth}日 "
                }
                return "$dayPrefix$hhmm · $scaleLabel"
            }
            val locale = context.resources.configuration.locales[0] ?: Locale.getDefault()
            val dayPrefix = when {
                sampleDate == selectedDate && isToday ->
                    context.getString(if (zdt.hour < 12) R.string.vb_r2_tdy_weigh_morning else R.string.vb_r2_tdy_weigh_today)
                sampleDate == selectedDate -> null
                sampleDate == selectedDate.minusDays(1) && isToday ->
                    context.getString(R.string.vb_r2_tdy_weigh_yesterday)
                else ->
                    DateTimeFormatter.ofPattern(context.getString(R.string.vb_r2_tdy_month_day_pattern), locale).format(sampleDate)
            }
            return if (dayPrefix == null) {
                context.getString(R.string.vb_r2_tdy_weigh_time_bare, hhmm, scaleLabel)
            } else {
                context.getString(R.string.vb_r2_tdy_weigh_time_prefixed, dayPrefix, hhmm, scaleLabel)
            }
        }

        fun weekdayHeader(dow: DayOfWeek, context: Context? = null): String {
            if (context != null) {
                val res = when (dow) {
                    DayOfWeek.MONDAY -> R.string.vb_r2_tdy_weekday_header_mon
                    DayOfWeek.TUESDAY -> R.string.vb_r2_tdy_weekday_header_tue
                    DayOfWeek.WEDNESDAY -> R.string.vb_r2_tdy_weekday_header_wed
                    DayOfWeek.THURSDAY -> R.string.vb_r2_tdy_weekday_header_thu
                    DayOfWeek.FRIDAY -> R.string.vb_r2_tdy_weekday_header_fri
                    DayOfWeek.SATURDAY -> R.string.vb_r2_tdy_weekday_header_sat
                    DayOfWeek.SUNDAY -> R.string.vb_r2_tdy_weekday_header_sun
                }
                return context.getString(res)
            }
            return "周${weekdayShort(dow)}"
        }

        fun weekdayShort(dow: DayOfWeek, context: Context? = null): String {
            if (context != null) {
                val res = when (dow) {
                    DayOfWeek.MONDAY -> R.string.vb_r2_tdy_weekday_short_mon
                    DayOfWeek.TUESDAY -> R.string.vb_r2_tdy_weekday_short_tue
                    DayOfWeek.WEDNESDAY -> R.string.vb_r2_tdy_weekday_short_wed
                    DayOfWeek.THURSDAY -> R.string.vb_r2_tdy_weekday_short_thu
                    DayOfWeek.FRIDAY -> R.string.vb_r2_tdy_weekday_short_fri
                    DayOfWeek.SATURDAY -> R.string.vb_r2_tdy_weekday_short_sat
                    DayOfWeek.SUNDAY -> R.string.vb_r2_tdy_weekday_short_sun
                }
                return context.getString(res)
            }
            return when (dow) {
                DayOfWeek.MONDAY -> "一"
                DayOfWeek.TUESDAY -> "二"
                DayOfWeek.WEDNESDAY -> "三"
                DayOfWeek.THURSDAY -> "四"
                DayOfWeek.FRIDAY -> "五"
                DayOfWeek.SATURDAY -> "六"
                DayOfWeek.SUNDAY -> "日"
            }
        }

        @Volatile
        private var weekGoalCacheGeneration: Long = 0L

        fun invalidateWeekGoalCache() {
            weekGoalCacheGeneration++
        }
    }
}

/**
 * Intercepts horizontal swipes on Today's header & week strip before the outer ViewPager2 can
 * steal them, while preserving normal taps on day tiles and action buttons as well as vertical
 * scrolling of the parent NestedScrollView.
 */
class VitaBridgeSwipeableHeaderLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {
    var onHorizontalSwipe: ((Long) -> Unit)? = null
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val swipeDistance = maxOf(touchSlop, VitaBridgeUiMode.dp(context, 48))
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

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> beginTracking(event)
            MotionEvent.ACTION_MOVE -> detectHorizontalDrag(event)
            MotionEvent.ACTION_UP -> {
                val dx = event.x - startX
                if (tracking && draggingHorizontally && kotlin.math.abs(dx) >= swipeDistance) {
                    onHorizontalSwipe?.invoke(if (dx > 0f) -1L else 1L)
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
        // Claim horizontal motion ahead of the outer tab ViewPager2.
        parent?.requestDisallowInterceptTouchEvent(true)
    }

    private fun endTracking() {
        tracking = false
        draggingHorizontally = false
        parent?.requestDisallowInterceptTouchEvent(false)
    }

    private fun detectHorizontalDrag(event: MotionEvent): Boolean {
        if (!tracking || draggingHorizontally) return draggingHorizontally
        val dx = kotlin.math.abs(event.x - startX)
        val dy = kotlin.math.abs(event.y - startY)
        if (dx > touchSlop && dx > dy * 1.3f) {
            draggingHorizontally = true
            return true
        }
        if (dy > touchSlop) endTracking()
        return false
    }
}
