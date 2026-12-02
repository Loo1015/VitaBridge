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
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import android.text.InputType
import android.widget.EditText
import androidx.core.widget.NestedScrollView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import nodomain.freeyourgadget.gadgetbridge.activities.ConfigureAlarms
import nodomain.freeyourgadget.gadgetbridge.activities.DeviceDeleteActivity
import nodomain.freeyourgadget.gadgetbridge.activities.appmanager.AppManagerActivity
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.discovery.DiscoveryActivityV2
import nodomain.freeyourgadget.gadgetbridge.database.DBHelper
import nodomain.freeyourgadget.gadgetbridge.databinding.FragmentVbDevicesBinding
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceManager
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.RecordedDataTypes
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectClientProvider
import nodomain.freeyourgadget.gadgetbridge.vitabridge.SinkErrorKind
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthReader
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSafExporter
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScalePowerManager
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScheduler
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * VitaBridge Tab 3 ("设备"):
 * - Top 3-stage pipeline overview card (Sources -> Health Connect -> Outlets) with amber alert state
 * - Consolidated Card 1 ("我的设备"): always-on bands (single "同步" capsule) + dormant scales ("临时唤醒" capsule)
 * - Consolidated Card 2 ("数据出口"): HTTPS Webhook (amber warning + direct fix actions + log) & JSONL Auto-Export
 */
class VitaBridgeDevicesFragment : Fragment(), VitaBridgeScrollableTab {
    private var _binding: FragmentVbDevicesBinding? = null
    private val binding get() = _binding!!

    private var receiverRegistered = false
    private var grantedHcTypes: Int = -1
    private var hiddenSectionExpanded = false
    /** Per-address countdown jobs for scale temporary-wake pills; cancelled on destroy. */
    private val wakeCountdownJobs = mutableMapOf<String, kotlinx.coroutines.Job>()

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            renderAll()
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val binding = FragmentVbDevicesBinding.inflate(inflater, container, false)
        _binding = binding

        // Main shell (main_content) draws the full-bleed paper/glow canvas from y=0 behind the status bar.
        binding.vbDevicesScroll.background = null
        VitaBridgeUiMode.applySystemTopPadding(binding.vbDevicesContent, extraTopDp = 8)
        VitaBridgeUiMode.applyRippleForeground(binding.vbDevicesBtnAdd)

        binding.vbDevicesBtnAdd.setOnClickListener {
            startActivity(Intent(requireContext(), DiscoveryActivityV2::class.java))
        }
        binding.vbStageHc.setOnClickListener {
            startActivity(Intent(requireContext(), VitaBridgeHealthConnectActivity::class.java))
        }
        binding.vbStageSource.setOnClickListener {
            scrollToSectionAndPulse(binding.vbMyDevicesHeader, binding.vbDevicesCard)
        }
        binding.vbStageOutlet.setOnClickListener {
            startActivity(Intent(requireContext(), VitaBridgeDataOutletsActivity::class.java))
        }
        binding.vbDevicesConfigureLink.setOnClickListener {
            (activity as? VitaBridgeTabHost)?.navigateToVitaBridgeTab(VitaBridgeUiMode.TAB_SETTINGS)
        }
        binding.vbOutletWebhookSection.setOnClickListener {
            startActivity(
                VitaBridgeDataOutletsActivity.createIntent(requireContext(), VitaBridgeDataOutletsActivity.SECTION_WEBHOOK)
            )
        }
        binding.vbOutletWebhookLogBtn.setOnClickListener {
            VitaBridgeDeliveryLogSheet.show(requireContext())
        }
        binding.vbOutletJsonlSection.setOnClickListener {
            startActivity(
                VitaBridgeDataOutletsActivity.createIntent(requireContext(), VitaBridgeDataOutletsActivity.SECTION_FILE)
            )
        }

        val filter = IntentFilter().apply {
            addAction(DeviceManager.ACTION_DEVICES_CHANGED)
            addAction(GBDevice.ACTION_DEVICE_CHANGED)
            addAction(GBApplication.ACTION_NEW_DATA)
            addAction(VitaBridgeHealthStore.ACTION_HEALTH_UPDATED)
        }
        LocalBroadcastManager.getInstance(requireContext()).registerReceiver(receiver, filter)
        receiverRegistered = true

        renderAll()
        loadHcPermissionsCount()
        return binding.root
    }

    override fun onResume() {
        super.onResume()
        renderAll()
        loadHcPermissionsCount()
    }

    override fun onDestroyView() {
        cancelWakeCountdowns()
        if (receiverRegistered) {
            LocalBroadcastManager.getInstance(requireContext()).unregisterReceiver(receiver)
            receiverRegistered = false
        }
        _binding = null
        super.onDestroyView()
    }

    override fun onVitaBridgeTabReselected() {
        _binding?.vbDevicesScroll?.smoothScrollTo(0, 0)
    }

    private fun loadHcPermissionsCount() {
        val ctx = context ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val count = withContext(Dispatchers.IO) {
                try {
                    val client = HealthConnectClientProvider.healthConnectInit(ctx) ?: return@withContext -1
                    val granted = client.permissionController.getGrantedPermissions()
                    VitaBridgeHealthReader.SUPPORTED_RECORD_TYPES.count { type ->
                        androidx.health.connect.client.permission.HealthPermission.getReadPermission(type) in granted
                    }
                } catch (_: Exception) {
                    -1
                }
            }
            grantedHcTypes = count
            renderPipelineCard()
        }
    }

    private fun renderAll() {
        if (_binding == null || context == null) return
        renderPipelineCard()
        renderMyDevicesCard()
        renderOutletsCard()
        (activity as? VitaBridgeTabHost)?.refreshVitaBridgeBadge()
    }

    private fun renderPipelineCard() {
        val binding = _binding ?: return
        val ctx = context ?: return
        val devices = GBApplication.app().deviceManager.devices
        val prefs = VitaBridgePrefs(ctx)
        val store = VitaBridgeHealthStore(ctx)

        val whActive = prefs.webhookEnabled && prefs.webhookUrl.isNotBlank()
        val safActive = prefs.safEnabled && prefs.safTreeUri.isNotBlank()
        val outletCount = (if (whActive) 1 else 0) + (if (safActive) 1 else 0)
        val warnCount = store.countActionNeededSinks(prefs)

        binding.vbDevicesSubtitle.text = getString(R.string.vb_devices_subtitle, devices.size, outletCount)
        binding.vbStageSourceSub.text = getString(R.string.vb_devices_online_count, devices.size)
        binding.vbStageHcSub.text = if (grantedHcTypes > 0) {
            getString(R.string.vb_devices_hc_granted, grantedHcTypes)
        } else {
            getString(R.string.vb_devices_hc_ungranted)
        }

        val hasWarning = warnCount > 0
        binding.vbPipelineTrack.setState(hasWarning = hasWarning, hasActiveOutlets = outletCount > 0)
        binding.vbStageOutletDot.isVisible = hasWarning
        if (hasWarning) {
            binding.vbStageOutletDot.background?.mutate()?.setTint(ContextCompat.getColor(ctx, R.color.vb_amber))
            binding.vbStageOutletCircle.setBackgroundResource(R.drawable.vb_bg_pill_amber_tint)
            binding.vbStageOutletIcon.setColorFilter(ContextCompat.getColor(ctx, R.color.vb_amber_ink))
            binding.vbStageOutletSub.text = getString(R.string.vb_devices_outlet_warn, warnCount)
            binding.vbStageOutletSub.setTextColor(ContextCompat.getColor(ctx, R.color.vb_amber_ink))
        } else {
            binding.vbStageOutletCircle.setBackgroundResource(R.drawable.vb_bg_pill_cloud_tint)
            binding.vbStageOutletIcon.setColorFilter(ContextCompat.getColor(ctx, R.color.vb_cloud))
            binding.vbStageOutletSub.text = if (outletCount > 0) {
                getString(R.string.vb_devices_outlet_ok)
            } else {
                getString(R.string.vb_devices_outlet_none)
            }
            binding.vbStageOutletSub.setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
        }
    }

    /**
     * Drives the in-place "监听中 mm:ss" countdown for a temporarily-awake scale. Ticks every
     * second, restoring the idle pill once the real power-manager deadline passes.
     */
    private fun startWakeCountdown(address: String, label: TextView) {
        if (address.isBlank()) return
        wakeCountdownJobs[address]?.cancel()
        wakeCountdownJobs[address] = viewLifecycleOwner.lifecycleScope.launch {
            while (true) {
                val remaining = VitaBridgeScalePowerManager.temporaryWakeRemainingMs(address)
                if (remaining <= 0L) {
                    wakeCountdownJobs.remove(address)
                    renderMyDevicesCard()
                    break
                }
                val totalSec = (remaining + 999L) / 1000L
                val clock = String.format(Locale.US, "%02d:%02d", totalSec / 60, totalSec % 60)
                label.text = requireContext().getString(R.string.vb_scale_listening_count, clock)
                kotlinx.coroutines.delay(1000L)
            }
        }
    }

    private fun cancelWakeCountdowns() {
        wakeCountdownJobs.values.forEach { it.cancel() }
        wakeCountdownJobs.clear()
    }

    private fun renderMyDevicesCard() {
        val binding = _binding ?: return
        val ctx = context ?: return
        val container = binding.vbDevicesCardContainer
        container.removeAllViews()
        // Any wake pill from the previous render is detached; stop its ticker before rebuilding.
        cancelWakeCountdowns()

        val prefs = VitaBridgePrefs(ctx)
        val devices = GBApplication.app().deviceManager.devices
        val alwaysOn = mutableListOf<GBDevice>()
        val dormantScales = mutableListOf<GBDevice>()
        for (dev in devices) {
            val kind = runCatching { dev.deviceCoordinator.getDeviceKind(dev) }
                .getOrDefault(DeviceCoordinator.DeviceKind.UNKNOWN)
            if (kind == DeviceCoordinator.DeviceKind.SCALE) {
                dormantScales.add(dev)
            } else {
                alwaysOn.add(dev)
            }
        }

        val orderedAll = alwaysOn + dormantScales
        val visibleDevices = orderedAll.filterNot { prefs.isDeviceHidden(it.address) }
        val hiddenDevices = orderedAll.filter { prefs.isDeviceHidden(it.address) }

        val mixSummary = when {
            alwaysOn.isNotEmpty() && dormantScales.isNotEmpty() ->
                "${alwaysOn.size} 台穿戴 · ${dormantScales.size} 台体脂秤"
            alwaysOn.isNotEmpty() -> "${alwaysOn.size} 台穿戴设备"
            dormantScales.isNotEmpty() -> "${dormantScales.size} 台体脂秤"
            else -> ""
        }
        val summaryText = when {
            orderedAll.isEmpty() -> ""
            visibleDevices.isEmpty() -> requireContext().getString(R.string.vb_ui_s_9350212a)
            hiddenDevices.isEmpty() -> mixSummary
            else -> "$mixSummary · 已隐藏 ${hiddenDevices.size} 台"
        }
        binding.vbDevicesSectionSummary.text = summaryText

        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        if (orderedAll.isEmpty()) {
            container.addView(
                TextView(ctx).apply {
                    text = getString(R.string.vb_devices_empty)
                    textSize = 13f
                    setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                    gravity = Gravity.CENTER
                    setPadding(dp(20), dp(26), dp(20), dp(26))
                    setOnClickListener {
                        startActivity(Intent(ctx, DiscoveryActivityV2::class.java))
                    }
                }
            )
            return
        }

        val store = VitaBridgeHealthStore(ctx)
        visibleDevices.forEachIndexed { idx, dev ->
            val isScale = dev in dormantScales
            container.addView(
                if (isScale) buildScaleRow(ctx, dev, store) else buildAlwaysOnRow(ctx, dev)
            )
            if (idx < visibleDevices.lastIndex || hiddenDevices.isNotEmpty()) {
                container.addView(
                    View(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            VitaBridgeUiMode.dp(ctx, 1)
                        ).apply {
                            marginStart = VitaBridgeUiMode.dp(ctx, 16)
                            marginEnd = VitaBridgeUiMode.dp(ctx, 16)
                        }
                        setBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_hair))
                    }
                )
            }
        }

        if (hiddenDevices.isEmpty()) return

        // Collapsible hidden-devices footer row
        val footer = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(dp(14), dp(11), dp(14), dp(11))
            setOnClickListener {
                hiddenSectionExpanded = !hiddenSectionExpanded
                renderMyDevicesCard()
            }
        }
        footer.addView(
            TextView(ctx).apply {
                text = "已隐藏 ${hiddenDevices.size} 台设备"
                textSize = 12f
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
        )
        footer.addView(
            TextView(ctx).apply {
                text = if (hiddenSectionExpanded) requireContext().getString(R.string.vb_ui_s_5d581564) else requireContext().getString(R.string.vb_ui_s_b0e24833)
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_teal_ink))
            }
        )
        container.addView(footer)

        if (hiddenSectionExpanded) {
            hiddenDevices.forEach { dev ->
                container.addView(buildHiddenDeviceRow(ctx, dev, prefs))
            }
        }
    }

    private fun buildHiddenDeviceRow(ctx: Context, dev: GBDevice, prefs: VitaBridgePrefs): View {
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            alpha = 0.72f
            setPadding(dp(14), dp(8), dp(14), dp(8))
        }
        row.addView(
            TextView(ctx).apply {
                text = dev.aliasOrName
                textSize = 13.5f
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
        )
        row.addView(
            TextView(ctx).apply {
                text = when {
                    dev.isInitialized -> requireContext().getString(R.string.vb_ui_s_65fe35c4)
                    dev.isConnecting || dev.isInitializing -> requireContext().getString(R.string.vb_ui_s_9d02d121)
                    else -> requireContext().getString(R.string.vb_ui_s_5fce4fb2)
                }
                textSize = 12f
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                setPadding(0, 0, dp(10), 0)
            }
        )
        row.addView(
            TextView(ctx).apply {
                text = requireContext().getString(R.string.vb_ui_s_cd2b69b9)
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_teal_ink))
                setBackgroundResource(R.drawable.vb_bg_pill_teal_tint)
                setPadding(dp(10), dp(4), dp(10), dp(4))
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    prefs.unhideDevice(dev.address)
                    GB.toast(ctx, "已恢复显示 ${dev.aliasOrName}", Toast.LENGTH_SHORT, GB.INFO)
                    renderAll()
                }
            }
        )
        return row
    }

    private fun buildAlwaysOnRow(ctx: Context, device: GBDevice): View {
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(dp(14), dp(15), dp(14), dp(15))
            setOnClickListener { showDeviceControlSheet(device, isScale = false) }
        }

        // Device squircle (with optional spinning ring while connecting/syncing)
        val showSpinner = device.isBusy ||
            device.isConnecting ||
            device.isInitializing ||
            device.state == GBDevice.State.CONNECTED ||
            device.state == GBDevice.State.AUTHENTICATING
        val tile = buildDeviceIconTile(
            ctx,
            iconRes = R.drawable.ic_vb_tab_devices,
            iconTintRes = R.color.vb_ink,
            showSpinner = showSpinner
        )

        // Middle column: clean full-width title + status & inline battery
        val mid = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(11)
                marginEnd = dp(8)
            }
        }

        mid.addView(
            TextView(ctx).apply {
                text = device.aliasOrName
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
        )

        val statusRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        val busyTask = device.busyTask
        // Unified Direction-B lamp: OK = connected, ACTIVE = syncing/connecting, WARN = offline.
        val (lampKind, baseStatus) = when {
            device.isBusy -> VitaBridgeStatusLampView.Kind.ACTIVE to
                if (!busyTask.isNullOrBlank()) busyTask else getString(R.string.vb_devices_syncing)
            device.isInitialized -> VitaBridgeStatusLampView.Kind.OK to getString(R.string.vb_devices_connected)
            device.isConnecting ||
                device.isInitializing ||
                device.state == GBDevice.State.CONNECTED ||
                device.state == GBDevice.State.AUTHENTICATING ->
                VitaBridgeStatusLampView.Kind.ACTIVE to getString(R.string.vb_devices_connecting)
            device.state == GBDevice.State.WAITING_FOR_RECONNECT ||
                device.state == GBDevice.State.WAITING_FOR_SCAN ->
                VitaBridgeStatusLampView.Kind.ACTIVE to getString(R.string.vb_devices_waiting_reconnect)
            else -> VitaBridgeStatusLampView.Kind.WARN to getString(R.string.vb_devices_disconnected)
        }
        val battery = device.getBatteryLevel(0)
        val statusText = if (battery in 0..100) "$baseStatus · $battery%" else baseStatus
        statusRow.addView(
            VitaBridgeStatusLampView(ctx).apply { setLamp(lampKind, statusText) }
        )
        mid.addView(statusRow)

        // Compact "同步" capsule (shows 同步中 + blocks duplicate taps while busy)
        val syncPill = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.vb_bg_pill_teal_tint)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32))
            setPadding(dp(11), 0, dp(12), 0)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                if (device.isBusy) return@setOnClickListener
                if (device.isInitialized) {
                    GBApplication.deviceService(device).onFetchRecordedData(RecordedDataTypes.TYPE_SYNC)
                    GB.toast(ctx, "正在同步 ${device.aliasOrName}…", Toast.LENGTH_SHORT, GB.INFO)
                } else {
                    GBApplication.deviceService(device).connect()
                    GB.toast(ctx, "正在连接 ${device.aliasOrName}…", Toast.LENGTH_SHORT, GB.INFO)
                }
            }
        }
        syncPill.addView(
            ImageView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp(13), dp(13))
                setImageResource(R.drawable.ic_vb_sync)
                setColorFilter(ContextCompat.getColor(ctx, R.color.vb_teal_ink))
            }
        )
        syncPill.addView(
            TextView(ctx).apply {
                text = if (device.isBusy) getString(R.string.vb_devices_syncing_now)
                else getString(R.string.vb_devices_action_sync)
                textSize = 12f
                includeFontPadding = false
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_teal_ink))
                setPadding(dp(4), 0, 0, 0)
            }
        )

        // Direct 1-tap Settings gear button
        val settingsBtn = buildDirectSettingsButton(ctx, device)

        row.addView(tile)
        row.addView(mid)
        row.addView(syncPill)
        row.addView(settingsBtn)
        return row
    }

    private fun buildScaleRow(ctx: Context, device: GBDevice, store: VitaBridgeHealthStore): View {
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        val numTypeface = ResourcesCompat.getFont(ctx, R.font.vb_num)
        val snap = store.getScaleWeighIn(device.address.orEmpty())

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(dp(14), dp(15), dp(14), dp(15))
            setOnClickListener { showDeviceControlSheet(device, isScale = true) }
        }

        // Device squircle (with spinning ring only while actively connecting/initializing,
        // NOT during passive WAITING_FOR_SCAN standby in ALWAYS_LISTEN mode)
        val scaleShowSpinner = device.isConnecting ||
            device.isInitializing ||
            device.state == GBDevice.State.CONNECTED ||
            device.state == GBDevice.State.AUTHENTICATING
        val tile = buildDeviceIconTile(
            ctx,
            iconRes = R.drawable.ic_vb_scale,
            iconTintRes = R.color.vb_ink2,
            showSpinner = scaleShowSpinner
        )

        val mid = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(11)
                marginEnd = dp(8)
            }
        }

        val titleRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(
            TextView(ctx).apply {
                text = device.aliasOrName
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
        )
        if (snap != null && snap.weightKg > 0f) {
            titleRow.addView(
                TextView(ctx).apply {
                    text = String.format(Locale.US, "%.1f kg", snap.weightKg)
                    textSize = 13f
                    typeface = Typeface.create(numTypeface, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                    setPadding(dp(7), 0, 0, 0)
                }
            )
        }

        val scalePolicy = VitaBridgeScalePowerManager.loadPolicy(ctx)
        val isTempAwake = VitaBridgeScalePowerManager.isTemporarilyAwake(device.address.orEmpty())

        val dormantRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        // Live device state first: scales actively connecting during weigh-in wake
        // must show 连接中…/已连接 instead of the dormant standby label.
        val liveLamp: Pair<VitaBridgeStatusLampView.Kind, String>? = when {
            device.isInitialized -> VitaBridgeStatusLampView.Kind.OK to
                (if (device.isBusy) requireContext().getString(R.string.vb_ui_s_f917c048) else requireContext().getString(R.string.vb_ui_s_65fe35c4))
            device.isConnecting ||
                device.isInitializing ||
                device.state == GBDevice.State.CONNECTED ||
                device.state == GBDevice.State.AUTHENTICATING ->
                VitaBridgeStatusLampView.Kind.ACTIVE to getString(R.string.vb_devices_connecting)
            else -> null
        }
        if (liveLamp != null) {
            val (lampKind, statusLabel) = liveLamp
            dormantRow.addView(
                VitaBridgeStatusLampView(ctx).apply { setLamp(lampKind, statusLabel) }
            )
        } else {
            val powerStatus = VitaBridgeScalePowerManager.formatShortStatus(scalePolicy, isTempAwake)
            val dormantLabel = if (snap != null && snap.timestampMs > 0L) {
                val t = TIME_FMT.format(Instant.ofEpochMilli(snap.timestampMs).atZone(ZoneId.systemDefault()))
                "$powerStatus · $t 称重"
            } else {
                powerStatus
            }
            // Dormant scale: OFF while idle, ACTIVE while a temporary wake window is open.
            dormantRow.addView(
                VitaBridgeStatusLampView(ctx).apply {
                    setLamp(
                        if (isTempAwake) VitaBridgeStatusLampView.Kind.ACTIVE
                        else VitaBridgeStatusLampView.Kind.OFF,
                        dormantLabel,
                    )
                }
            )
        }

        val hintTv = TextView(ctx).apply {
            text = if (snap != null && snap.fieldsWritten > 0) {
                "上次同步 ${snap.fieldsWritten} 项体成分至 Health Connect"
            } else {
                getString(R.string.vb_devices_dormant_hint)
            }
            textSize = 12f
            setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
            setPadding(0, dp(2), 0, 0)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }

        mid.addView(titleRow)
        mid.addView(dormantRow)
        mid.addView(hintTv)

        // Compact "唤醒" capsule; while a temporary wake is open it stays in place and
        // becomes a live countdown pill (● 监听中 02:45) driven by a 1s coroutine.
        val wakePill = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundResource(if (isTempAwake) R.drawable.vb_bg_pill_teal_tint else R.drawable.vb_bg_pill_sunk_outline)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32))
            setPadding(dp(10), 0, dp(11), 0)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                VitaBridgeScalePowerManager.triggerTemporaryWake(ctx, device)
                GB.toast(ctx, "已临时唤醒 ${device.aliasOrName} 3 分钟，请上秤测量", Toast.LENGTH_SHORT, GB.INFO)
                renderMyDevicesCard()
            }
        }
        VitaBridgeUiMode.applyRippleForeground(wakePill)
        val wakeLabel = TextView(ctx).apply {
            textSize = 12f
            includeFontPadding = false
            setTypeface(null, Typeface.BOLD)
            setPadding(dp(4), 0, 0, 0)
        }
        if (isTempAwake) {
            val address = device.address.orEmpty()
            wakePill.addView(
                View(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(7), dp(7))
                    setBackgroundResource(R.drawable.vb_bg_dot)
                    background?.mutate()?.setTint(ContextCompat.getColor(ctx, R.color.vb_teal))
                }
            )
            wakeLabel.setTextColor(ContextCompat.getColor(ctx, R.color.vb_teal_ink))
            wakePill.addView(wakeLabel)
            startWakeCountdown(address, wakeLabel)
        } else {
            wakePill.addView(
                ImageView(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(12), dp(12))
                    setImageResource(R.drawable.ic_vb_bolt)
                    setColorFilter(ContextCompat.getColor(ctx, R.color.vb_ink2))
                }
            )
            wakeLabel.setText(R.string.vb_ui_s_105a3885)
            wakeLabel.setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
            wakePill.addView(wakeLabel)
        }

        // Direct 1-tap Settings gear button
        val settingsBtn = buildDirectSettingsButton(ctx, device)

        row.addView(tile)
        row.addView(mid)
        row.addView(wakePill)
        row.addView(settingsBtn)
        return row
    }

    /**
     * 44dp squircle device icon tile; when [showSpinner] an indeterminate ring (44dp,
     * teal) wraps the outer perimeter while the 20dp icon stays centered.
     */
    private fun buildDeviceIconTile(
        ctx: Context,
        iconRes: Int,
        iconTintRes: Int,
        showSpinner: Boolean
    ): FrameLayout {
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        val tile = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            setBackgroundResource(R.drawable.vb_bg_tile_15)
        }
        tile.addView(
            ImageView(ctx).apply {
                layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
                setImageResource(iconRes)
                setColorFilter(ContextCompat.getColor(ctx, iconTintRes))
            }
        )
        if (showSpinner) {
            tile.addView(
                android.widget.ProgressBar(ctx).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(44), dp(44))
                    indeterminateTintList =
                        android.content.res.ColorStateList.valueOf(
                            ContextCompat.getColor(ctx, R.color.vb_teal)
                        )
                    isIndeterminate = true
                }
            )
        }
        return tile
    }

    private fun buildDirectSettingsButton(ctx: Context, device: GBDevice): View {
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        return FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply {
                marginStart = dp(2)
            }
            isClickable = true
            isFocusable = true
            contentDescription = requireContext().getString(R.string.vb_ui_s_7667ec84)
            VitaBridgeUiMode.applyRippleForeground(this, cornerRadiusDp = 22)
            setOnClickListener { openDeviceSettings(ctx, device) }
            addView(
                FrameLayout(ctx).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(34), dp(34), Gravity.CENTER)
                    setBackgroundResource(R.drawable.vb_bg_pill_sunk_outline)
                    addView(
                        ImageView(ctx).apply {
                            layoutParams = FrameLayout.LayoutParams(dp(16), dp(16), Gravity.CENTER)
                            setImageResource(R.drawable.ic_vb_tab_settings)
                            setColorFilter(ContextCompat.getColor(ctx, R.color.vb_ink2))
                        }
                    )
                }
            )
        }
    }

    private fun renderOutletsCard() {
        val binding = _binding ?: return
        val ctx = context ?: return
        val prefs = VitaBridgePrefs(ctx)
        val store = VitaBridgeHealthStore(ctx)
        val wh = store.getSinkHealth(VitaBridgePrefs.SINK_WEBHOOK)
        val saf = store.getSinkHealth(VitaBridgePrefs.SINK_SAF)

        val whActive = prefs.webhookEnabled && prefs.webhookUrl.isNotBlank()
        val whWarn = whActive && wh.needsAttention

        // Card amber border & warm top wash when Webhook needs attention
        if (whWarn) {
            binding.vbOutletsCard.strokeColor = ContextCompat.getColor(ctx, R.color.vb_amber_border)
            binding.vbOutletWebhookSection.setBackgroundResource(R.drawable.vb_bg_amber_top_wash)
            binding.vbOutletDivider.setBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_amber_hair))
        } else {
            binding.vbOutletsCard.strokeColor = Color.TRANSPARENT
            binding.vbOutletWebhookSection.background = null
            binding.vbOutletDivider.setBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_hair))
        }

        // Webhook status + fix actions. The unified lamp carries state colour; in the
        // warning state "立即重试" is the single primary emphasis and the deeper fixes
        // (更新配置 / 查看日志) demote to outlined / text buttons.
        when {
            !whActive -> {
                binding.vbOutletWebhookLamp.setLamp(
                    VitaBridgeStatusLampView.Kind.OFF,
                    getString(R.string.vb_outlet_status_off),
                )
                binding.vbOutletWebhookStatus.isVisible = false
                binding.vbOutletWebhookMeta.isVisible = false
                binding.vbOutletWebhookPrimaryBtn.isVisible = false
                binding.vbOutletWebhookRetryBtn.isVisible = false
            }
            whWarn -> {
                binding.vbOutletWebhookLamp.setLamp(
                    VitaBridgeStatusLampView.Kind.WARN,
                    getString(R.string.vb_outlet_status_warn),
                )
                val errPrefix = wh.httpCode?.let { "HTTP $it · " }.orEmpty()
                val errHint = when (wh.errorKind) {
                    SinkErrorKind.AUTH -> requireContext().getString(R.string.vb_ui_s_4d726c80)
                    SinkErrorKind.HC_PERMISSION -> requireContext().getString(R.string.vb_ui_s_649a59b6)
                    SinkErrorKind.NETWORK -> requireContext().getString(R.string.vb_ui_s_4b077644)
                    SinkErrorKind.SERVER -> requireContext().getString(R.string.vb_ui_s_489d611a)
                    else -> wh.lastMessage.ifBlank { requireContext().getString(R.string.vb_ui_s_eb6e8f87) }
                }
                binding.vbOutletWebhookStatus.isVisible = true
                binding.vbOutletWebhookStatus.text = "$errPrefix$errHint"
                binding.vbOutletWebhookStatus.setTextColor(ContextCompat.getColor(ctx, R.color.vb_amber_ink))

                val lastOk = if (wh.lastSuccessMs > 0L) {
                    TIME_FMT.format(Instant.ofEpochMilli(wh.lastSuccessMs).atZone(ZoneId.systemDefault()))
                } else {
                    "--"
                }
                binding.vbOutletWebhookMeta.isVisible = true
                binding.vbOutletWebhookMeta.text = "上次成功 $lastOk · 待推送 ${wh.pendingCount} 条 · 已重试 ${wh.consecutiveFailures} 次"

                // Primary: one-tap retry, the single emphasised pill.
                binding.vbOutletWebhookPrimaryBtn.isVisible = true
                binding.vbOutletWebhookPrimaryIcon.setImageResource(R.drawable.ic_vb_sync)
                binding.vbOutletWebhookPrimaryText.setText(R.string.vb_outlet_retry_now)
                binding.vbOutletWebhookPrimaryBtn.setOnClickListener { triggerSyncNow(ctx) }

                // Secondary: the deeper fix (token / HC permission), outlined and quiet.
                binding.vbOutletWebhookRetryBtn.isVisible = true
                (binding.vbOutletWebhookRetryBtn.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                    lp.marginStart = VitaBridgeUiMode.dp(ctx, 8)
                    binding.vbOutletWebhookRetryBtn.layoutParams = lp
                }
                when (wh.errorKind) {
                    SinkErrorKind.HC_PERMISSION -> {
                        binding.vbOutletWebhookRetryBtn.setText(R.string.vb_outlet_reauth_hc)
                        binding.vbOutletWebhookRetryBtn.setOnClickListener {
                            startActivity(Intent(ctx, VitaBridgeHealthConnectActivity::class.java))
                        }
                    }
                    SinkErrorKind.AUTH, SinkErrorKind.CONFIG -> {
                        binding.vbOutletWebhookRetryBtn.setText(R.string.vb_outlet_update_token)
                        binding.vbOutletWebhookRetryBtn.setOnClickListener {
                            startActivity(
                                VitaBridgeDataOutletsActivity.createIntent(ctx, VitaBridgeDataOutletsActivity.SECTION_WEBHOOK)
                            )
                        }
                    }
                    else -> {
                        binding.vbOutletWebhookRetryBtn.setText(R.string.vb_outlet_update_config)
                        binding.vbOutletWebhookRetryBtn.setOnClickListener {
                            startActivity(
                                VitaBridgeDataOutletsActivity.createIntent(ctx, VitaBridgeDataOutletsActivity.SECTION_WEBHOOK)
                            )
                        }
                    }
                }
            }
            else -> {
                binding.vbOutletWebhookLamp.setLamp(
                    VitaBridgeStatusLampView.Kind.OK,
                    getString(R.string.vb_outlet_status_ok),
                )
                val okText = if (wh.lastSuccessMs > 0L) {
                    val t = TIME_FMT.format(Instant.ofEpochMilli(wh.lastSuccessMs).atZone(ZoneId.systemDefault()))
                    "$t 推送 ${wh.lastRecordCount} 条"
                } else {
                    "已就绪 · 每 ${VitaBridgeUiMode.formatIntervalMinutes(prefs.webhookIntervalMinutes)}推送"
                }
                binding.vbOutletWebhookStatus.isVisible = true
                binding.vbOutletWebhookStatus.text = okText
                binding.vbOutletWebhookStatus.setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                binding.vbOutletWebhookMeta.isVisible = false
                binding.vbOutletWebhookPrimaryBtn.isVisible = false
                binding.vbOutletWebhookRetryBtn.isVisible = true
                (binding.vbOutletWebhookRetryBtn.layoutParams as? ViewGroup.MarginLayoutParams)?.let { lp ->
                    lp.marginStart = 0
                    binding.vbOutletWebhookRetryBtn.layoutParams = lp
                }
                binding.vbOutletWebhookRetryBtn.text = requireContext().getString(R.string.vb_ui_s_4d904865)
                binding.vbOutletWebhookRetryBtn.setOnClickListener { triggerSyncNow(ctx) }
            }
        }

        // JSONL row
        val safActive = prefs.safEnabled && prefs.safTreeUri.isNotBlank()
        val safWarn = safActive && saf.needsAttention
        val targetLabel = VitaBridgeSafExporter.formatShortTarget(ctx, prefs.safTreeUri)

        when {
            !safActive -> {
                binding.vbOutletJsonlLamp.setLamp(
                    VitaBridgeStatusLampView.Kind.OFF,
                    getString(R.string.vb_outlet_status_off),
                )
                binding.vbOutletJsonlStatus.text = ""
                binding.vbOutletJsonlNext.text = ""
            }
            safWarn -> {
                binding.vbOutletJsonlLamp.setLamp(
                    VitaBridgeStatusLampView.Kind.WARN,
                    getString(R.string.vb_outlet_status_warn),
                )
                binding.vbOutletJsonlStatus.text = saf.lastMessage.ifBlank { "导出目录可能已失效" }
                binding.vbOutletJsonlStatus.setTextColor(ContextCompat.getColor(ctx, R.color.vb_amber_ink))
                binding.vbOutletJsonlNext.text = getString(R.string.vb_outlet_pick_file)
                binding.vbOutletJsonlNext.setTextColor(ContextCompat.getColor(ctx, R.color.vb_teal_ink))
            }
            else -> {
                binding.vbOutletJsonlLamp.setLamp(
                    VitaBridgeStatusLampView.Kind.OK,
                    getString(R.string.vb_outlet_status_ok),
                )
                binding.vbOutletJsonlStatus.setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                binding.vbOutletJsonlNext.setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                val isTreeTarget = prefs.safTreeUri.isNotBlank() &&
                    android.provider.DocumentsContract.isTreeUri(Uri.parse(prefs.safTreeUri))
                val retentionLabel = if (isTreeTarget) requireContext().getString(R.string.vb_ui_s_cf29ce3e) else requireContext().getString(R.string.vb_ui_s_0a832ba1)
                if (saf.lastSuccessMs > 0L) {
                    val t = TIME_FMT.format(Instant.ofEpochMilli(saf.lastSuccessMs).atZone(ZoneId.systemDefault()))
                    binding.vbOutletJsonlStatus.text = "$t 写入 ${saf.lastRecordCount} 条 · $targetLabel（$retentionLabel）"
                    val nextMs = saf.lastSuccessMs + prefs.safIntervalMinutes * 60_000L
                    val nextStr = TIME_FMT.format(Instant.ofEpochMilli(nextMs).atZone(ZoneId.systemDefault()))
                    binding.vbOutletJsonlNext.text = getString(R.string.vb_outlet_next_run, nextStr)
                } else {
                    binding.vbOutletJsonlStatus.text = "$targetLabel（$retentionLabel）"
                    binding.vbOutletJsonlNext.text = "每 ${VitaBridgeUiMode.formatIntervalMinutes(prefs.safIntervalMinutes)}"
                }
            }
        }
    }

    private fun triggerSyncNow(ctx: Context) {
        VitaBridgeScheduler.triggerOneTimeSync(ctx, delaySeconds = 0)
        GB.toast(ctx, requireContext().getString(R.string.vb_ui_s_bf73f85c), Toast.LENGTH_SHORT, GB.INFO)
    }

    private fun showDeviceControlSheet(device: GBDevice, isScale: Boolean) {
        val ctx = requireContext()
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        val dialog = BottomSheetDialog(ctx)

        val root = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(20), dp(12), dp(20), dp(34))
        }

        // Drag handle
        root.addView(
            View(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp(38), dp(4)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    bottomMargin = dp(16)
                }
                setBackgroundResource(R.drawable.vb_bg_pill_sunk_outline)
            }
        )

        // Header: icon tile + device name + status/battery/firmware
        val header = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16) }
        }
        header.addView(
            FrameLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp(48), dp(48))
                setBackgroundResource(R.drawable.vb_bg_tile_15)
                addView(
                    ImageView(ctx).apply {
                        layoutParams = FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER)
                        setImageResource(if (isScale) R.drawable.ic_vb_scale else R.drawable.ic_vb_tab_devices)
                        setColorFilter(ContextCompat.getColor(ctx, R.color.vb_ink))
                    }
                )
            }
        )
        val headerText = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(12)
            }
        }
        headerText.addView(
            TextView(ctx).apply {
                text = device.aliasOrName
                textSize = 18f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
        )
        val battery = device.getBatteryLevel(0)
        val stateDesc = buildString {
            append(
                when {
                    isScale -> {
                        val policy = VitaBridgeScalePowerManager.loadPolicy(ctx)
                        val awake = VitaBridgeScalePowerManager.isTemporarilyAwake(device.address.orEmpty())
                        "体脂秤 · ${VitaBridgeScalePowerManager.formatShortStatus(policy, awake)}"
                    }
                    device.isInitialized -> requireContext().getString(R.string.vb_ui_s_65fe35c4)
                    device.isConnecting -> requireContext().getString(R.string.vb_ui_s_9d02d121)
                    else -> requireContext().getString(R.string.vb_ui_s_f2f3e980)
                }
            )
            if (!isScale && battery in 0..100) append(" · 电量 $battery%")
            if (!device.firmwareVersion.isNullOrBlank()) append(" · v${device.firmwareVersion}")
        }
        headerText.addView(
            TextView(ctx).apply {
                text = stateDesc
                textSize = 12f
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                setPadding(0, dp(3), 0, 0)
            }
        )
        header.addView(headerText)
        root.addView(header)

        // Hero Primary Entry Card: Device Settings (1-tap, prominent)
        val settingsCard = MaterialCardView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
            radius = dp(18).toFloat()
            cardElevation = dp(2).toFloat()
            setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_sheet))
            strokeWidth = 0
            isClickable = true
            isFocusable = true
            setOnClickListener {
                dialog.dismiss()
                openDeviceSettings(ctx, device)
            }
        }
        val settingsRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(15), dp(16), dp(15))
        }
        settingsRow.addView(
            FrameLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
                setBackgroundResource(R.drawable.vb_bg_pill_teal_tint)
                addView(
                    ImageView(ctx).apply {
                        layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
                        setImageResource(R.drawable.ic_vb_tab_settings)
                        setColorFilter(ContextCompat.getColor(ctx, R.color.vb_teal_ink))
                    }
                )
            }
        )
        settingsRow.addView(
            LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(12)
                    marginEnd = dp(8)
                }
                addView(
                    TextView(ctx).apply {
                        text = requireContext().getString(R.string.vb_ui_s_5ec65f12)
                        textSize = 15.5f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
                    }
                )
                addView(
                    TextView(ctx).apply {
                        text = if (isScale) {
                            requireContext().getString(R.string.vb_ui_s_0aa11942)
                        } else {
                            requireContext().getString(R.string.vb_ui_s_859501dc)
                        }
                        textSize = 12f
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                        setPadding(0, dp(2), 0, 0)
                    }
                )
            }
        )
        settingsRow.addView(
            ImageView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp(16), dp(16))
                setImageResource(R.drawable.ic_vb_chev)
                setColorFilter(ContextCompat.getColor(ctx, R.color.vb_ink4))
            }
        )
        settingsCard.addView(settingsRow)
        root.addView(settingsCard)

        // Hide / unhide action row: folding is list-UI only; background connection & sync unaffected
        val prefs = VitaBridgePrefs(ctx)
        val isHidden = prefs.isDeviceHidden(device.address)
        val hideCard = MaterialCardView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
            radius = dp(18).toFloat()
            cardElevation = dp(1).toFloat()
            setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_sheet))
            strokeWidth = 0
            isClickable = true
            isFocusable = true
            setOnClickListener {
                dialog.dismiss()
                if (isHidden) {
                    prefs.unhideDevice(device.address)
                    GB.toast(ctx, "已恢复显示 ${device.aliasOrName}", Toast.LENGTH_SHORT, GB.INFO)
                } else {
                    prefs.hideDevice(device.address)
                    GB.toast(ctx, "已在设备列表隐藏 ${device.aliasOrName}", Toast.LENGTH_SHORT, GB.INFO)
                }
                renderAll()
            }
        }
        val hideRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(13), dp(16), dp(13))
        }
        hideRow.addView(
            FrameLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
                setBackgroundResource(R.drawable.vb_bg_pill_sunk_outline)
                addView(
                    ImageView(ctx).apply {
                        layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
                        setImageResource(if (isHidden) R.drawable.ic_vb_check else R.drawable.ic_vb_moon)
                        setColorFilter(ContextCompat.getColor(ctx, R.color.vb_ink2))
                    }
                )
            }
        )
        hideRow.addView(
            LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(12)
                    marginEnd = dp(8)
                }
                addView(
                    TextView(ctx).apply {
                        text = if (isHidden) requireContext().getString(R.string.vb_ui_s_cd2b69b9) else requireContext().getString(R.string.vb_ui_s_4b6c370a)
                        textSize = 14.5f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
                    }
                )
                addView(
                    TextView(ctx).apply {
                        text = requireContext().getString(R.string.vb_ui_s_3a36c41a)
                        textSize = 12f
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                        setPadding(0, dp(2), 0, 0)
                    }
                )
            }
        )
        hideCard.addView(hideRow)
        root.addView(hideCard)

        // Quick Actions 2-column grid
        data class QuickTile(
            val iconRes: Int,
            val title: String,
            val subtitle: String,
            val highlight: Boolean = false,
            val onClick: () -> Unit
        )

        val supportsAlarms = runCatching {
            device.deviceCoordinator.getAlarmSlotCount(device) > 0
        }.getOrDefault(false)
        val supportsApps = runCatching {
            device.deviceCoordinator.supportsAppsManagement(device)
        }.getOrDefault(false)

        val tiles = if (isScale) {
            listOf(
                QuickTile(
                    iconRes = R.drawable.ic_vb_bolt,
                    title = requireContext().getString(R.string.vb_ui_s_aeb42de0),
                    subtitle = requireContext().getString(R.string.vb_ui_s_dbcd9e74),
                    highlight = true
                ) {
                    dialog.dismiss()
                    VitaBridgeScalePowerManager.triggerTemporaryWake(ctx, device)
                    GB.toast(ctx, "已临时唤醒 ${device.aliasOrName} 3 分钟，请上秤测量", Toast.LENGTH_SHORT, GB.INFO)
                    renderMyDevicesCard()
                },
                QuickTile(
                    iconRes = R.drawable.ic_vb_moon,
                    title = requireContext().getString(R.string.vb_ui_s_7a9bdff5),
                    subtitle = requireContext().getString(R.string.vb_ui_s_a488b646)
                ) {
                    dialog.dismiss()
                    startActivity(
                        VitaBridgeSettingsGroupActivity.createIntent(ctx, VitaBridgeSettingsGroupActivity.MODE_SCALE_POWER)
                    )
                }
            )
        } else {
            val bonded = nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBluetoothBondHelper
                .isSystemBonded(ctx, device.address)
            listOf(
                QuickTile(
                    iconRes = R.drawable.ic_vb_sync,
                    title = if (device.isInitialized) requireContext().getString(R.string.vb_ui_s_4a6a350b) else requireContext().getString(R.string.vb_ui_s_aa6f706b),
                    subtitle = if (device.isInitialized) requireContext().getString(R.string.vb_ui_s_cebf9f95) else requireContext().getString(R.string.vb_ui_s_e124cb81),
                    highlight = true
                ) {
                    dialog.dismiss()
                    if (device.isInitialized) {
                        GBApplication.deviceService(device).onFetchRecordedData(RecordedDataTypes.TYPE_SYNC)
                        GB.toast(ctx, "正在同步 ${device.aliasOrName}…", Toast.LENGTH_SHORT, GB.INFO)
                    } else {
                        GBApplication.deviceService(device).connect()
                        GB.toast(ctx, "正在连接 ${device.aliasOrName}…", Toast.LENGTH_SHORT, GB.INFO)
                    }
                },
                QuickTile(
                    iconRes = R.drawable.ic_vb_link,
                    title = if (device.isConnected) requireContext().getString(R.string.vb_ui_s_eb724612) else requireContext().getString(R.string.vb_ui_s_bac95e1e),
                    subtitle = if (device.isConnected) requireContext().getString(R.string.vb_ui_s_a9c53500) else requireContext().getString(R.string.vb_ui_s_4dce6acf)
                ) {
                    dialog.dismiss()
                    if (device.isConnected) {
                        GBApplication.deviceService(device).disconnect()
                    } else {
                        GBApplication.deviceService(device).connect()
                    }
                },
                QuickTile(
                    iconRes = R.drawable.ic_vb_bell,
                    title = requireContext().getString(R.string.vb_ui_s_3e392c40),
                    subtitle = requireContext().getString(R.string.vb_ui_s_c94b8625)
                ) {
                    dialog.dismiss()
                    GBApplication.deviceService(device).onFindDevice(true)
                    GB.toast(ctx, requireContext().getString(R.string.vb_ui_s_779058a3), Toast.LENGTH_SHORT, GB.INFO)
                },
                if (!bonded) {
                    QuickTile(
                        iconRes = R.drawable.ic_vb_check,
                        title = requireContext().getString(R.string.vb_ui_s_d85c3557),
                        subtitle = requireContext().getString(R.string.vb_ui_s_3009434c)
                    ) {
                        dialog.dismiss()
                        val res = nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBluetoothBondHelper
                            .requestSystemBondManually(ctx, device)
                        val msg = when (res) {
                            nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBluetoothBondHelper.BondTriggerResult.ALREADY_BONDED ->
                                requireContext().getString(R.string.vb_ui_s_23df1523)
                            nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBluetoothBondHelper.BondTriggerResult.STARTED ->
                                requireContext().getString(R.string.vb_ui_s_55b5f8f0)
                            nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBluetoothBondHelper.BondTriggerResult.MISSING_PERMISSION ->
                                requireContext().getString(R.string.vb_ui_s_a3d5088a)
                            else -> requireContext().getString(R.string.vb_ui_s_f6e8a13a)
                        }
                        GB.toast(ctx, msg, Toast.LENGTH_LONG, GB.INFO)
                    }
                } else {
                    QuickTile(
                        iconRes = R.drawable.ic_vb_send,
                        title = requireContext().getString(R.string.vb_ui_s_86f70cf2),
                        subtitle = requireContext().getString(R.string.vb_ui_s_d7a73254)
                    ) {
                        dialog.dismiss()
                        startActivity(
                            VitaBridgeSettingsGroupActivity.createIntent(ctx, VitaBridgeSettingsGroupActivity.MODE_NOTIFICATIONS)
                        )
                    }
                }
            ) + buildList {
                if (supportsAlarms) {
                    add(
                        QuickTile(
                            iconRes = R.drawable.ic_vb_bell,
                            title = requireContext().getString(R.string.vb_ui_s_01e1eaed),
                            subtitle = requireContext().getString(R.string.vb_ui_s_1ddf42b2)
                        ) {
                            dialog.dismiss()
                            startActivity(
                                Intent(ctx, ConfigureAlarms::class.java).apply {
                                    putExtra(GBDevice.EXTRA_DEVICE, device)
                                }
                            )
                        }
                    )
                }
                val hasWatchfacePage = nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWatchfaces.supportsAnyWatchface(device)
                if (hasWatchfacePage) {
                    add(QuickTile(R.drawable.ic_vb_palette, "表盘", "导入和管理设备表盘") {
                        dialog.dismiss()
                        startActivity(VitaBridgeWatchfaceActivity.intent(ctx, device.address, false))
                    })
                }
                if (supportsApps) {
                    add(
                        QuickTile(
                            iconRes = R.drawable.ic_vb_palette,
                            title = if (hasWatchfacePage) "应用与文件安装" else requireContext().getString(R.string.vb_ui_s_f687f3e1),
                            subtitle = if (hasWatchfacePage) "管理设备应用或安装其他文件" else requireContext().getString(R.string.vb_ui_s_7d96d633)
                        ) {
                            dialog.dismiss()
                            startActivity(
                                Intent(ctx, AppManagerActivity::class.java).apply {
                                    putExtra(GBDevice.EXTRA_DEVICE, device)
                                }
                            )
                        }
                    )
                }
            }
        }

        tiles.chunked(2).forEachIndexed { rowIdx, pair ->
            val gridRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
                clipToPadding = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (rowIdx > 0) topMargin = dp(10)
                }
            }
            pair.forEachIndexed { colIdx, item ->
                val card = MaterialCardView(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (colIdx == 0 && pair.size > 1) marginEnd = dp(10)
                    }
                    radius = dp(16).toFloat()
                    cardElevation = dp(1).toFloat()
                    setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_sheet))
                    strokeWidth = 0
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { item.onClick() }
                }
                val inner = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(14), dp(14), dp(14), dp(14))
                }
                inner.addView(
                    FrameLayout(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply {
                            bottomMargin = dp(10)
                        }
                        setBackgroundResource(
                            if (item.highlight) R.drawable.vb_bg_pill_teal_tint else R.drawable.vb_bg_tile_15
                        )
                        addView(
                            ImageView(ctx).apply {
                                layoutParams = FrameLayout.LayoutParams(dp(17), dp(17), Gravity.CENTER)
                                setImageResource(item.iconRes)
                                setColorFilter(
                                    ContextCompat.getColor(
                                        ctx,
                                        if (item.highlight) R.color.vb_teal_ink else R.color.vb_ink2
                                    )
                                )
                            }
                        )
                    }
                )
                inner.addView(
                    TextView(ctx).apply {
                        text = item.title
                        textSize = 14f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    }
                )
                inner.addView(
                    TextView(ctx).apply {
                        text = item.subtitle
                        textSize = 12f
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                        setPadding(0, dp(2), 0, 0)
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    }
                )
                card.addView(inner)
                gridRow.addView(card)
            }
            root.addView(gridRow)
        }

        // Device info / rename + destructive unpair card
        val mgmtCard = MaterialCardView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
            radius = dp(18).toFloat()
            cardElevation = dp(1).toFloat()
            setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_sheet))
            strokeWidth = 0
        }
        val mgmtBox = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

        // Row 1: Device name & info
        val infoRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(dp(16), dp(14), dp(16), dp(14))
            VitaBridgeUiMode.applyRippleForeground(this)
            setOnClickListener {
                dialog.dismiss()
                showDeviceInfoAndRenameDialog(ctx, device)
            }
        }
        infoRow.addView(
            LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                addView(
                    TextView(ctx).apply {
                        text = requireContext().getString(R.string.vb_ui_s_cf4fd81a)
                        textSize = 14.5f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
                    }
                )
                addView(
                    TextView(ctx).apply {
                        text = requireContext().getString(R.string.vb_ui_s_7ec57a52)
                        textSize = 12f
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                        setPadding(0, dp(2), 0, 0)
                    }
                )
            }
        )
        infoRow.addView(
            ImageView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp(16), dp(16))
                setImageResource(R.drawable.ic_vb_chev)
                setColorFilter(ContextCompat.getColor(ctx, R.color.vb_ink4))
            }
        )
        mgmtBox.addView(infoRow)

        mgmtBox.addView(
            View(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                    marginStart = dp(16)
                    marginEnd = dp(16)
                }
                setBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_hair))
            }
        )

        // Row 2: Destructive Remove / Unpair
        val removeRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(dp(16), dp(14), dp(16), dp(14))
            VitaBridgeUiMode.applyRippleForeground(this)
            setOnClickListener {
                dialog.dismiss()
                confirmRemoveDevice(ctx, device)
            }
        }
        removeRow.addView(
            LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                addView(
                    TextView(ctx).apply {
                        text = requireContext().getString(R.string.vb_ui_s_bbb0bad4)
                        textSize = 14.5f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_coral))
                    }
                )
                addView(
                    TextView(ctx).apply {
                        text = requireContext().getString(R.string.vb_ui_s_a5ab2602)
                        textSize = 12f
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                        setPadding(0, dp(2), 0, 0)
                    }
                )
            }
        )
        mgmtBox.addView(removeRow)
        mgmtCard.addView(mgmtBox)
        root.addView(mgmtCard)

        val scroller = NestedScrollView(ctx).apply {
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(root)
        }
        VitaBridgeUiMode.applyVitaBridgeBottomSheet(dialog, scroller)
        dialog.show()
    }

    private fun showDeviceInfoAndRenameDialog(ctx: Context, device: GBDevice) {
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        val container = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val infoLines = buildList {
            add("原始名称：${device.name ?: "未知"}")
            add("MAC 地址：${device.address ?: "未知"}")
            if (!device.firmwareVersion.isNullOrBlank()) add("固件版本：${device.firmwareVersion}")
            if (!device.model.isNullOrBlank()) add("硬件版本：${device.model}")
            val bat = device.getBatteryLevel(0)
            if (bat in 0..100) add("当前电量：$bat%")
        }
        container.addView(
            TextView(ctx).apply {
                text = infoLines.joinToString("\n")
                textSize = 13f
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                setLineSpacing(dp(3).toFloat(), 1f)
            }
        )
        val input = EditText(ctx).apply {
            inputType = InputType.TYPE_CLASS_TEXT
            hint = requireContext().getString(R.string.vb_ui_s_0fd1d392)
            setText(device.alias.orEmpty())
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
        }
        container.addView(input)

        MaterialAlertDialogBuilder(ctx)
            .setTitle(requireContext().getString(R.string.vb_ui_s_cf4fd81a))
            .setView(container)
            .setPositiveButton(requireContext().getString(R.string.vb_ui_s_056421f9)) { _, _ ->
                val newAlias = input.text?.toString()?.trim().orEmpty()
                try {
                    GBApplication.acquireDB().use { dbHandler ->
                        val session = dbHandler.daoSession
                        val dbDevice = DBHelper.getDevice(device, session)
                        dbDevice.alias = newAlias
                        dbDevice.update()
                        device.alias = newAlias
                    }
                    GB.toast(ctx, requireContext().getString(R.string.vb_ui_s_0fdde09c), Toast.LENGTH_SHORT, GB.INFO)
                } catch (ex: Exception) {
                    GB.toast(ctx, "更新名称失败：${ex.localizedMessage}", Toast.LENGTH_LONG, GB.ERROR, ex)
                } finally {
                    LocalBroadcastManager.getInstance(ctx)
                        .sendBroadcast(Intent(DeviceManager.ACTION_REFRESH_DEVICELIST))
                    renderAll()
                }
            }
            .setNegativeButton(requireContext().getString(R.string.vb_ui_s_6c14bd7f), null)
            .show()
    }

    private fun confirmRemoveDevice(ctx: Context, device: GBDevice) {
        MaterialAlertDialogBuilder(ctx)
            .setTitle(requireContext().getString(R.string.vb_ui_s_111c777f))
            .setMessage("确定要从 VitaBridge 移除“${device.aliasOrName}”吗？已写入 Health Connect 的历史健康数据不会被删除。")
            .setPositiveButton(requireContext().getString(R.string.vb_ui_s_2f752c00)) { _, _ ->
                val intent = Intent(ctx, DeviceDeleteActivity::class.java).apply {
                    putExtra(DeviceDeleteActivity.EXTRA_DEVICE, device)
                    putExtra(DeviceDeleteActivity.EXTRA_DELETE_FILES, false)
                }
                startActivity(intent)
            }
            .setNegativeButton(requireContext().getString(R.string.vb_ui_s_4d0b4688), null)
            .show()
    }

    private fun openDeviceSettings(ctx: Context, device: GBDevice) {
        DeviceSettingsActivity.start(ctx, device)
    }

    /**
     * Smooth-scrolls the devices page to [header] and briefly pulses [card] (alpha dip +
     * stroke flash) so the user instantly sees the section the pipeline stage pointed at.
     */
    private fun scrollToSectionAndPulse(header: View, card: MaterialCardView) {
        val binding = _binding ?: return
        val ctx = context ?: return
        binding.vbDevicesScroll.post {
            if (_binding == null) return@post
            val target = (header.top - VitaBridgeUiMode.dp(ctx, 8))
                .coerceAtLeast(0)
            binding.vbDevicesScroll.smoothScrollTo(0, target)
            val origAlpha = card.alpha
            val origStroke = card.strokeColor
            val teal = ContextCompat.getColor(ctx, R.color.vb_teal)
            card.animate()
                .alpha(0.55f)
                .setDuration(120L)
                .withEndAction {
                    card.strokeColor = teal
                    card.animate()
                        .alpha(origAlpha)
                        .setDuration(420L)
                        .withEndAction {
                            if (_binding != null) card.strokeColor = origStroke
                        }
                        .start()
                }
                .start()
        }
    }

    companion object {
        private val TIME_FMT = DateTimeFormatter.ofPattern("HH:mm")
    }
}
