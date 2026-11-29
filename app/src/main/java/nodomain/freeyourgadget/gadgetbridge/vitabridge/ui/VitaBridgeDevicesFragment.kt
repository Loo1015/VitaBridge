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
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.devicesettings.DeviceSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.activities.discovery.DiscoveryActivityV2
import nodomain.freeyourgadget.gadgetbridge.activities.preferences.HealthConnectPreferencesActivity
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
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSafExportSettingsActivity
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScheduler
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSettingsActivity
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

        VitaBridgeUiMode.applySystemTopPadding(binding.vbDevicesContent, extraTopDp = 8)

        binding.vbDevicesBtnAdd.setOnClickListener {
            startActivity(Intent(requireContext(), DiscoveryActivityV2::class.java))
        }
        binding.vbStageHc.setOnClickListener {
            startActivity(Intent(requireContext(), HealthConnectPreferencesActivity::class.java))
        }
        binding.vbDevicesConfigureLink.setOnClickListener {
            (activity as? VitaBridgeTabHost)?.navigateToVitaBridgeTab(VitaBridgeUiMode.TAB_SETTINGS)
        }
        binding.vbOutletWebhookLogBtn.setOnClickListener { showDeliveryLogDialog() }
        binding.vbOutletJsonlSection.setOnClickListener {
            startActivity(Intent(requireContext(), VitaBridgeSafExportSettingsActivity::class.java))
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

    private fun renderMyDevicesCard() {
        val binding = _binding ?: return
        val ctx = context ?: return
        val container = binding.vbDevicesCardContainer
        container.removeAllViews()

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

        binding.vbDevicesSectionSummary.text = getString(
            R.string.vb_devices_section_summary,
            alwaysOn.size,
            dormantScales.size
        )

        val ordered = alwaysOn + dormantScales
        if (ordered.isEmpty()) {
            val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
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
        ordered.forEachIndexed { idx, dev ->
            val isScale = dev in dormantScales
            container.addView(
                if (isScale) buildScaleRow(ctx, dev, store) else buildAlwaysOnRow(ctx, dev)
            )
            if (idx < ordered.lastIndex) {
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

        // Device squircle
        val tile = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            setBackgroundResource(R.drawable.vb_bg_tile_15)
        }
        tile.addView(
            ImageView(ctx).apply {
                layoutParams = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
                setImageResource(R.drawable.ic_vb_tab_devices)
                setColorFilter(ContextCompat.getColor(ctx, R.color.vb_ink))
            }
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
        val (dotColor, baseStatus) = when {
            device.isInitialized -> R.color.vb_leaf to getString(R.string.vb_devices_connected)
            device.isConnecting -> R.color.vb_teal to getString(R.string.vb_devices_connecting)
            else -> R.color.vb_amber to getString(R.string.vb_devices_disconnected)
        }
        val battery = device.getBatteryLevel(0)
        val statusText = if (battery in 0..100) "$baseStatus · $battery%" else baseStatus
        statusRow.addView(
            View(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(6) }
                setBackgroundResource(R.drawable.vb_bg_dot)
                background?.mutate()?.setTint(ContextCompat.getColor(ctx, dotColor))
            }
        )
        statusRow.addView(
            TextView(ctx).apply {
                text = statusText
                textSize = 12f
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
        )
        mid.addView(statusRow)

        // Compact "同步" capsule
        val syncPill = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.vb_bg_pill_teal_tint)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32))
            setPadding(dp(11), 0, dp(12), 0)
            isClickable = true
            isFocusable = true
            setOnClickListener {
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
                text = getString(R.string.vb_devices_action_sync)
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

        val tile = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            setBackgroundResource(R.drawable.vb_bg_tile_15)
        }
        tile.addView(
            ImageView(ctx).apply {
                layoutParams = FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER)
                setImageResource(R.drawable.ic_vb_scale)
                setColorFilter(ContextCompat.getColor(ctx, R.color.vb_ink2))
            }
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

        val dormantRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) }
        }
        dormantRow.addView(
            ImageView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp(12), dp(12)).apply { marginEnd = dp(5) }
                setImageResource(R.drawable.ic_vb_moon)
                setColorFilter(ContextCompat.getColor(ctx, R.color.vb_dormant_moon))
            }
        )
        val dormantLabel = if (snap != null && snap.timestampMs > 0L) {
            val t = TIME_FMT.format(Instant.ofEpochMilli(snap.timestampMs).atZone(ZoneId.systemDefault()))
            "${getString(R.string.vb_devices_dormant)} · $t 称重"
        } else {
            getString(R.string.vb_devices_dormant)
        }
        dormantRow.addView(
            TextView(ctx).apply {
                text = dormantLabel
                textSize = 12f
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
        )

        val hintTv = TextView(ctx).apply {
            text = if (snap != null && snap.fieldsWritten > 0) {
                "${getString(R.string.vb_devices_dormant_hint)} · ${snap.fieldsWritten} 项已写入 HC"
            } else {
                getString(R.string.vb_devices_dormant_hint)
            }
            textSize = 11f
            setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
            setPadding(0, dp(2), 0, 0)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }

        mid.addView(titleRow)
        mid.addView(dormantRow)
        mid.addView(hintTv)

        // Compact "唤醒" capsule
        val wakePill = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.vb_bg_pill_sunk_outline)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32))
            setPadding(dp(10), 0, dp(11), 0)
            isClickable = true
            isFocusable = true
            setOnClickListener {
                GBApplication.deviceService(device).connect()
                GB.toast(ctx, "已临时唤醒 ${device.aliasOrName}，请上秤测量", Toast.LENGTH_SHORT, GB.INFO)
            }
        }
        wakePill.addView(
            ImageView(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp(12), dp(12))
                setImageResource(R.drawable.ic_vb_bolt)
                setColorFilter(ContextCompat.getColor(ctx, R.color.vb_ink2))
            }
        )
        wakePill.addView(
            TextView(ctx).apply {
                text = "唤醒"
                textSize = 12f
                includeFontPadding = false
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
                setPadding(dp(4), 0, 0, 0)
            }
        )

        // Direct 1-tap Settings gear button
        val settingsBtn = buildDirectSettingsButton(ctx, device)

        row.addView(tile)
        row.addView(mid)
        row.addView(wakePill)
        row.addView(settingsBtn)
        return row
    }

    private fun buildDirectSettingsButton(ctx: Context, device: GBDevice): View {
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        return FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32)).apply {
                marginStart = dp(7)
            }
            setBackgroundResource(R.drawable.vb_bg_pill_sunk_outline)
            isClickable = true
            isFocusable = true
            contentDescription = "设备设置"
            setOnClickListener { openDeviceSettings(ctx, device) }
            addView(
                ImageView(ctx).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(15), dp(15), Gravity.CENTER)
                    setImageResource(R.drawable.ic_vb_tab_settings)
                    setColorFilter(ContextCompat.getColor(ctx, R.color.vb_ink2))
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

        // Webhook status + fix actions
        binding.vbOutletWebhookBadge.isVisible = whWarn
        when {
            !whActive -> {
                binding.vbOutletWebhookStatus.setText(R.string.vb_outlet_not_enabled)
                binding.vbOutletWebhookStatus.setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                binding.vbOutletWebhookMeta.isVisible = false
                binding.vbOutletWebhookPrimaryBtn.isVisible = false
                binding.vbOutletWebhookRetryBtn.isVisible = false
            }
            whWarn -> {
                val errPrefix = wh.httpCode?.let { "HTTP $it · " }.orEmpty()
                val errHint = when (wh.errorKind) {
                    SinkErrorKind.AUTH -> "令牌可能已失效"
                    SinkErrorKind.HC_PERMISSION -> "缺少 Health Connect 读取权限"
                    SinkErrorKind.NETWORK -> "网络连接失败"
                    SinkErrorKind.SERVER -> "服务端暂时不可用"
                    else -> wh.lastMessage.ifBlank { "推送失败" }
                }
                binding.vbOutletWebhookStatus.text = "$errPrefix$errHint"
                binding.vbOutletWebhookStatus.setTextColor(ContextCompat.getColor(ctx, R.color.vb_amber_ink))

                val lastOk = if (wh.lastSuccessMs > 0L) {
                    TIME_FMT.format(Instant.ofEpochMilli(wh.lastSuccessMs).atZone(ZoneId.systemDefault()))
                } else {
                    "--"
                }
                binding.vbOutletWebhookMeta.isVisible = true
                binding.vbOutletWebhookMeta.text = "上次成功 $lastOk · 待推送 ${wh.pendingCount} 条 · 已重试 ${wh.consecutiveFailures} 次"

                binding.vbOutletWebhookPrimaryBtn.isVisible = true
                binding.vbOutletWebhookRetryBtn.isVisible = true
                when (wh.errorKind) {
                    SinkErrorKind.AUTH, SinkErrorKind.CONFIG -> {
                        binding.vbOutletWebhookPrimaryIcon.setImageResource(R.drawable.ic_vb_key)
                        binding.vbOutletWebhookPrimaryText.setText(R.string.vb_outlet_update_token)
                        binding.vbOutletWebhookPrimaryBtn.setOnClickListener {
                            startActivity(Intent(ctx, VitaBridgeSettingsActivity::class.java))
                        }
                    }
                    SinkErrorKind.HC_PERMISSION -> {
                        binding.vbOutletWebhookPrimaryIcon.setImageResource(R.drawable.ic_vb_hc)
                        binding.vbOutletWebhookPrimaryText.setText(R.string.vb_outlet_reauth_hc)
                        binding.vbOutletWebhookPrimaryBtn.setOnClickListener {
                            startActivity(Intent(ctx, HealthConnectPreferencesActivity::class.java))
                        }
                    }
                    else -> {
                        binding.vbOutletWebhookPrimaryIcon.setImageResource(R.drawable.ic_vb_sync)
                        binding.vbOutletWebhookPrimaryText.setText(R.string.vb_outlet_retry_now)
                        binding.vbOutletWebhookPrimaryBtn.setOnClickListener { triggerSyncNow(ctx) }
                    }
                }
                binding.vbOutletWebhookRetryBtn.setOnClickListener { triggerSyncNow(ctx) }
            }
            else -> {
                val okText = if (wh.lastSuccessMs > 0L) {
                    val t = TIME_FMT.format(Instant.ofEpochMilli(wh.lastSuccessMs).atZone(ZoneId.systemDefault()))
                    "正常 · $t 推送 ${wh.lastRecordCount} 条"
                } else {
                    "已就绪 · 每 ${prefs.webhookIntervalMinutes} 分钟推送"
                }
                binding.vbOutletWebhookStatus.text = okText
                binding.vbOutletWebhookStatus.setTextColor(ContextCompat.getColor(ctx, R.color.vb_leaf_ink))
                binding.vbOutletWebhookMeta.isVisible = false
                binding.vbOutletWebhookPrimaryBtn.isVisible = false
                binding.vbOutletWebhookRetryBtn.isVisible = true
                binding.vbOutletWebhookRetryBtn.text = "立即推送"
                binding.vbOutletWebhookRetryBtn.setOnClickListener { triggerSyncNow(ctx) }
            }
        }

        // JSONL row
        val safActive = prefs.safEnabled && prefs.safTreeUri.isNotBlank()
        val safWarn = safActive && saf.needsAttention
        val targetLabel = extractShortSafTarget(prefs.safTreeUri)

        when {
            !safActive -> {
                binding.vbOutletJsonlDot.background?.mutate()?.setTint(ContextCompat.getColor(ctx, R.color.vb_ink4))
                binding.vbOutletJsonlStatus.setText(R.string.vb_outlet_not_enabled)
                binding.vbOutletJsonlNext.text = ""
            }
            safWarn -> {
                binding.vbOutletJsonlDot.background?.mutate()?.setTint(ContextCompat.getColor(ctx, R.color.vb_amber))
                binding.vbOutletJsonlStatus.text = "需处理 · ${saf.lastMessage.ifBlank { "导出路径可能已失效" }}"
                binding.vbOutletJsonlStatus.setTextColor(ContextCompat.getColor(ctx, R.color.vb_amber_ink))
                binding.vbOutletJsonlNext.text = getString(R.string.vb_outlet_pick_file)
                binding.vbOutletJsonlNext.setTextColor(ContextCompat.getColor(ctx, R.color.vb_teal_ink))
            }
            else -> {
                binding.vbOutletJsonlDot.background?.mutate()?.setTint(ContextCompat.getColor(ctx, R.color.vb_leaf))
                binding.vbOutletJsonlStatus.setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink2))
                binding.vbOutletJsonlNext.setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                val isTreeTarget = prefs.safTreeUri.isNotBlank() &&
                    android.provider.DocumentsContract.isTreeUri(Uri.parse(prefs.safTreeUri))
                val retentionLabel = when {
                    isTreeTarget -> "按日分文件"
                    prefs.safMaxLines <= 0 -> "永久追加"
                    else -> "滚动 ${prefs.safMaxLines} 条"
                }
                if (saf.lastSuccessMs > 0L) {
                    val t = TIME_FMT.format(Instant.ofEpochMilli(saf.lastSuccessMs).atZone(ZoneId.systemDefault()))
                    binding.vbOutletJsonlStatus.text = "正常 · $t 写入 ${saf.lastRecordCount} 条 · $targetLabel（$retentionLabel）"
                    val nextMs = saf.lastSuccessMs + prefs.safIntervalMinutes * 60_000L
                    val nextStr = TIME_FMT.format(Instant.ofEpochMilli(nextMs).atZone(ZoneId.systemDefault()))
                    binding.vbOutletJsonlNext.text = getString(R.string.vb_outlet_next_run, nextStr)
                } else {
                    binding.vbOutletJsonlStatus.text = "正常 · $targetLabel（$retentionLabel）"
                    binding.vbOutletJsonlNext.text = "每 ${prefs.safIntervalMinutes} 分"
                }
            }
        }
    }

    private fun triggerSyncNow(ctx: Context) {
        VitaBridgeScheduler.triggerOneTimeSync(ctx, delaySeconds = 0)
        GB.toast(ctx, "已触发一次健康数据同步", Toast.LENGTH_SHORT, GB.INFO)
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
                    isScale -> "休眠型传感器 · 上秤自动唤醒"
                    device.isInitialized -> "已连接"
                    device.isConnecting -> "连接中…"
                    else -> "未连接"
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
                        text = "设备专属设置"
                        textSize = 15.5f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
                    }
                )
                addView(
                    TextView(ctx).apply {
                        text = if (isScale) {
                            "称重单位、用户资料、唤醒与省电参数"
                        } else {
                            "健康监测、抬腕亮屏、表盘、震动与连接参数"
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

        // Quick Actions 2-column grid
        data class QuickTile(
            val iconRes: Int,
            val title: String,
            val subtitle: String,
            val highlight: Boolean = false,
            val onClick: () -> Unit
        )

        val tiles = if (isScale) {
            listOf(
                QuickTile(
                    iconRes = R.drawable.ic_vb_bolt,
                    title = "临时唤醒称重",
                    subtitle = "立即连接并等待上秤",
                    highlight = true
                ) {
                    dialog.dismiss()
                    GBApplication.deviceService(device).connect()
                    GB.toast(ctx, "已临时唤醒 ${device.aliasOrName}，请上秤测量", Toast.LENGTH_SHORT, GB.INFO)
                },
                QuickTile(
                    iconRes = R.drawable.ic_vb_moon,
                    title = "省电与重连策略",
                    subtitle = "按时段监听 / 称重后休眠"
                ) {
                    dialog.dismiss()
                    startActivity(
                        VitaBridgeSettingsGroupActivity.createIntent(ctx, VitaBridgeSettingsGroupActivity.MODE_CONNECTION)
                    )
                }
            )
        } else {
            val bonded = nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBluetoothBondHelper
                .isSystemBonded(ctx, device.address)
            listOf(
                QuickTile(
                    iconRes = R.drawable.ic_vb_sync,
                    title = if (device.isInitialized) "立即同步数据" else "连接设备",
                    subtitle = if (device.isInitialized) "拉取步数、心率与睡眠" else "手动发起 BLE 连接",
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
                    title = if (device.isConnected) "断开连接" else "重新连接",
                    subtitle = if (device.isConnected) "暂停当前蓝牙会话" else "尝试重新握手连接"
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
                    title = "查找设备",
                    subtitle = "让手环/手表震动提醒位置"
                ) {
                    dialog.dismiss()
                    GBApplication.deviceService(device).onFindDevice(true)
                    GB.toast(ctx, "已发送查找指令", Toast.LENGTH_SHORT, GB.INFO)
                },
                if (!bonded) {
                    QuickTile(
                        iconRes = R.drawable.ic_vb_check,
                        title = "系统蓝牙配对显示",
                        subtitle = "发起 BLE 系统绑定"
                    ) {
                        dialog.dismiss()
                        val res = nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBluetoothBondHelper
                            .requestSystemBondManually(ctx, device)
                        val msg = when (res) {
                            nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBluetoothBondHelper.BondTriggerResult.ALREADY_BONDED ->
                                "该设备已在系统蓝牙列表中显示"
                            nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBluetoothBondHelper.BondTriggerResult.STARTED ->
                                "已发起系统蓝牙 LE 配对，请确认系统弹窗或设备提示"
                            nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeBluetoothBondHelper.BondTriggerResult.MISSING_PERMISSION ->
                                "缺少蓝牙连接权限"
                            else -> "发起系统配对未成功，请唤醒设备屏幕后重试"
                        }
                        GB.toast(ctx, msg, Toast.LENGTH_LONG, GB.INFO)
                    }
                } else {
                    QuickTile(
                        iconRes = R.drawable.ic_vb_send,
                        title = "通知推送规则",
                        subtitle = "应用白名单、来电与勿扰时段"
                    ) {
                        dialog.dismiss()
                        startActivity(
                            VitaBridgeSettingsGroupActivity.createIntent(ctx, VitaBridgeSettingsGroupActivity.MODE_NOTIFICATIONS)
                        )
                    }
                }
            )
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
                        textSize = 11.5f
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

        VitaBridgeUiMode.applyVitaBridgeBottomSheet(dialog, root)
        dialog.show()
    }

    private fun openDeviceSettings(ctx: Context, device: GBDevice) {
        DeviceSettingsActivity.start(ctx, device)
    }

    private fun showDeliveryLogDialog() {
        val ctx = requireContext()
        val logs = VitaBridgeHealthStore(ctx).getDeliveryLog()
        if (logs.isEmpty()) {
            MaterialAlertDialogBuilder(ctx)
                .setTitle(R.string.vb_outlet_log_title)
                .setMessage(R.string.vb_outlet_log_empty)
                .setPositiveButton(android.R.string.ok, null)
                .show()
            return
        }
        val zone = ZoneId.systemDefault()
        val lines = logs.take(25).map { entry ->
            val ts = LOG_TIME_FMT.format(Instant.ofEpochMilli(entry.timestampMs).atZone(zone))
            val mark = if (entry.success) "✓" else "!"
            val target = if (entry.sinkId == VitaBridgePrefs.SINK_WEBHOOK) "Webhook" else "JSONL"
            val tag = entry.eventType ?: entry.kind
            "$mark $ts [$target/$tag] (${entry.recordCount}条) ${entry.message}"
        }
        MaterialAlertDialogBuilder(ctx)
            .setTitle(R.string.vb_outlet_log_title)
            .setItems(lines.toTypedArray(), null)
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    private fun extractShortSafTarget(uriStr: String): String {
        if (uriStr.isBlank()) return "本机文件"
        val decoded = runCatching { Uri.decode(uriStr) }.getOrDefault(uriStr)
        return when {
            decoded.contains("google.android.apps.docs", ignoreCase = true) -> "Google 云盘"
            decoded.contains("vitabridge-export.jsonl", ignoreCase = true) -> "vitabridge-export.jsonl"
            else -> decoded.substringAfterLast('/').substringAfterLast(':').take(24).ifBlank { "本机文件" }
        }
    }

    companion object {
        private val TIME_FMT = DateTimeFormatter.ofPattern("HH:mm")
        private val LOG_TIME_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm")
    }
}
